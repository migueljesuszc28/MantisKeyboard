package com.example.mantiskeyboard.data.repository

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.example.mantiskeyboard.data.model.CredentialItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Bóveda de credenciales cifrada directamente con Android Keystore + AES-256-GCM.
 * Migra de forma transparente los datos legados de EncryptedSharedPreferences la primera vez que se accede.
 */
object CredentialsManager {

    private const val TAG = "CredentialsManager"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "mantis_credentials_aes256_v1"
    private const val VAULT_FILENAME = "credentials_vault.enc"
    private const val LEGACY_PREFS_FILENAME = "secure_credentials_prefs"
    private const val GCM_TAG_BITS = 128
    private const val MAX_CSV_RECORD_CHARS = 65_536
    private val VAULT_MAGIC = "MANTISVAULT1".toByteArray(Charsets.US_ASCII)

    private val vaultLock = Any()

    // Solo para pruebas unitarias JVM donde AndroidKeyStore no existe. En producción siempre es null.
    @androidx.annotation.VisibleForTesting
    @Volatile
    internal var testSecretKeyOverride: SecretKey? = null

    private fun getOrCreateSecretKey(): SecretKey {
        testSecretKeyOverride?.let { return it }
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            keyGen.generateKey()
        } catch (e: Exception) {
            throw SecurityException("No se pudo inicializar AndroidKeyStore para credenciales", e)
        }
    }

    private fun encryptBytes(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        val out = ByteArray(VAULT_MAGIC.size + 1 + iv.size + ciphertext.size)
        System.arraycopy(VAULT_MAGIC, 0, out, 0, VAULT_MAGIC.size)
        out[VAULT_MAGIC.size] = iv.size.toByte()
        System.arraycopy(iv, 0, out, VAULT_MAGIC.size + 1, iv.size)
        System.arraycopy(ciphertext, 0, out, VAULT_MAGIC.size + 1 + iv.size, ciphertext.size)
        return out
    }

    private fun decryptBytes(encoded: ByteArray): ByteArray {
        if (encoded.size <= VAULT_MAGIC.size + 1) {
            throw SecurityException("Archivo de bóveda corrupto o truncado")
        }
        for (i in VAULT_MAGIC.indices) {
            if (encoded[i] != VAULT_MAGIC[i]) {
                throw SecurityException("Cabecera de bóveda inválida")
            }
        }
        val ivLen = encoded[VAULT_MAGIC.size].toInt() and 0xFF
        val ivStart = VAULT_MAGIC.size + 1
        val cipherStart = ivStart + ivLen
        if (ivLen < 12 || cipherStart >= encoded.size) {
            throw SecurityException("IV de bóveda inválido")
        }
        val iv = encoded.copyOfRange(ivStart, cipherStart)
        val ciphertext = encoded.copyOfRange(cipherStart, encoded.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun getVaultFile(context: Context): File {
        val appCtx = context.applicationContext ?: context
        return File(appCtx.filesDir, VAULT_FILENAME)
    }

    private fun getLegacyPrefsXmlFile(context: Context): File {
        val appCtx = context.applicationContext ?: context
        return File(appCtx.applicationInfo.dataDir, "shared_prefs/$LEGACY_PREFS_FILENAME.xml")
    }

    @Suppress("DEPRECATION")
    private fun readLegacyEncryptedPrefsIfPresent(context: Context): List<CredentialItem>? {
        val appCtx = context.applicationContext ?: context
        val legacyFile = getLegacyPrefsXmlFile(appCtx)
        if (!legacyFile.exists()) return null
        return try {
            val masterKey = androidx.security.crypto.MasterKey.Builder(
                appCtx,
                androidx.security.crypto.MasterKey.DEFAULT_MASTER_KEY_ALIAS
            )
                .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                .build()
            val prefs = androidx.security.crypto.EncryptedSharedPreferences.create(
                appCtx,
                LEGACY_PREFS_FILENAME,
                masterKey,
                androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            val items = prefs.all.values
                .filterIsInstance<String>()
                .mapNotNull { raw ->
                    try {
                        ThemeUtils.json.decodeFromString<CredentialItem>(raw)
                    } catch (_: Exception) {
                        null
                    }
                }
            items
        } catch (e: Exception) {
            Log.w(TAG, "No se pudieron leer credenciales legadas para migración: ${e.message}")
            null
        }
    }

    private fun loadMapLocked(context: Context): LinkedHashMap<String, CredentialItem> {
        val vaultFile = getVaultFile(context)
        if (!vaultFile.exists()) {
            val legacyItems = readLegacyEncryptedPrefsIfPresent(context)
            if (legacyItems != null) {
                val migrated = LinkedHashMap<String, CredentialItem>()
                legacyItems.forEach { migrated[it.id] = it }
                persistMapLocked(context, migrated)
                try {
                    val appCtx = context.applicationContext ?: context
                    appCtx.deleteSharedPreferences(LEGACY_PREFS_FILENAME)
                } catch (_: Exception) {}
                return migrated
            }
            return LinkedHashMap()
        }

        val encrypted = vaultFile.readBytes()
        if (encrypted.isEmpty()) return LinkedHashMap()
        val jsonText = decryptBytes(encrypted).toString(Charsets.UTF_8)
        val list = ThemeUtils.json.decodeFromString<List<CredentialItem>>(jsonText)
        val map = LinkedHashMap<String, CredentialItem>(list.size)
        list.forEach { map[it.id] = it }
        return map
    }

    private fun persistMapLocked(context: Context, map: Map<String, CredentialItem>) {
        val vaultFile = getVaultFile(context)
        val tempFile = File(vaultFile.parentFile, "$VAULT_FILENAME.tmp")
        val jsonBytes = ThemeUtils.json.encodeToString(map.values.toList()).toByteArray(Charsets.UTF_8)
        val encrypted = encryptBytes(jsonBytes)
        tempFile.writeBytes(encrypted)
        if (!tempFile.renameTo(vaultFile)) {
            tempFile.copyTo(vaultFile, overwrite = true)
            tempFile.delete()
        }
    }

    suspend fun saveCredential(context: Context, item: CredentialItem) = withContext(Dispatchers.IO) {
        synchronized(vaultLock) {
            val map = loadMapLocked(context)
            map[item.id] = item
            persistMapLocked(context, map)
        }
    }

    suspend fun saveCredentialsBatch(context: Context, items: List<CredentialItem>) = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext
        synchronized(vaultLock) {
            val map = loadMapLocked(context)
            for (item in items) {
                map[item.id] = item
            }
            persistMapLocked(context, map)
        }
    }

    suspend fun getCredential(context: Context, id: String): CredentialItem? = withContext(Dispatchers.IO) {
        synchronized(vaultLock) {
            loadMapLocked(context)[id]
        }
    }

    suspend fun deleteCredential(context: Context, id: String) = withContext(Dispatchers.IO) {
        synchronized(vaultLock) {
            val map = loadMapLocked(context)
            if (map.remove(id) != null) {
                persistMapLocked(context, map)
            }
        }
    }

    suspend fun getAllCredentials(context: Context): List<CredentialItem> = withContext(Dispatchers.IO) {
        synchronized(vaultLock) {
            loadMapLocked(context).values
                .sortedWith(compareBy({ it.title.lowercase(Locale.ROOT) }, { it.username.lowercase(Locale.ROOT) }))
        }
    }

    private fun readNextCsvRecord(reader: BufferedReader): String? {
        val firstLine = reader.readLine() ?: return null
        val sb = StringBuilder(firstLine)
        var inQuotes = false
        var i = 0
        while (true) {
            while (i < sb.length) {
                if (sb[i] == '"') {
                    if (inQuotes && i + 1 < sb.length && sb[i + 1] == '"') {
                        i += 2
                        continue
                    }
                    inQuotes = !inQuotes
                }
                i++
            }
            if (!inQuotes) break
            // Limitar el tamaño de registro multilínea para evitar OOM en CSV con comillas sin cerrar
            if (sb.length >= MAX_CSV_RECORD_CHARS) break
            val nextLine = reader.readLine() ?: break
            val remaining = (MAX_CSV_RECORD_CHARS - sb.length).coerceAtLeast(0)
            if (remaining == 0) break
            sb.append('\n')
            if (nextLine.length > remaining) {
                sb.append(nextLine, 0, remaining)
                break
            }
            sb.append(nextLine)
            i++
        }
        return sb.toString()
    }

    private fun parseCsvRecord(record: String): List<String> {
        val result = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < record.length) {
            val c = record[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < record.length && record[i + 1] == '"') {
                        sb.append('"')
                        i += 2
                        continue
                    }
                    inQuotes = !inQuotes
                }
                c == ',' && !inQuotes -> {
                    result.add(sb.toString())
                    sb.clear()
                }
                else -> sb.append(c)
            }
            i++
        }
        result.add(sb.toString())
        return result
    }

    private fun extractDomain(url: String): String {
        return try {
            val clean = url.removePrefix("https://").removePrefix("http://").removePrefix("www.")
            clean.substringBefore("/").substringBefore("?")
        } catch (_: Exception) {
            url
        }
    }

    private val REQUIRE_BIOMETRIC_KEYBOARD_KEY = booleanPreferencesKey("require_biometric_keyboard")

    private val _isKeyboardUnlocked = MutableStateFlow(false)
    val isKeyboardUnlocked: StateFlow<Boolean> = _isKeyboardUnlocked.asStateFlow()

    fun setKeyboardUnlocked(unlocked: Boolean) {
        _isKeyboardUnlocked.value = unlocked
    }

    fun getRequireBiometricKeyboardFlow(context: Context): Flow<Boolean> {
        val dataStore = ThemeUtils.getDataStore(context)
        return dataStore.data.map { it[REQUIRE_BIOMETRIC_KEYBOARD_KEY] ?: false }
    }

    suspend fun setRequireBiometricKeyboard(context: Context, enabled: Boolean) {
        val dataStore = ThemeUtils.getDataStore(context)
        dataStore.edit { it[REQUIRE_BIOMETRIC_KEYBOARD_KEY] = enabled }
    }

    suspend fun importFromCsv(context: Context, uri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        try {
            var importedCount = 0
            synchronized(vaultLock) {
                val map = loadMapLocked(context)
                val existingKeys = map.values.map {
                    "${it.title.lowercase(Locale.ROOT).trim()}|${it.username.lowercase(Locale.ROOT).trim()}"
                }.toMutableSet()

                context.contentResolver.openInputStream(uri)?.use { inputStream ->
                    BufferedReader(InputStreamReader(inputStream)).use { reader ->
                        val firstRecord = readNextCsvRecord(reader)?.removePrefix("\uFEFF")
                            ?: return@use

                        val header = firstRecord.lowercase(Locale.ROOT)
                        val isHeader = header.contains("name") ||
                            header.contains("url") ||
                            header.contains("username") ||
                            header.contains("password")

                        var currentRecord: String? = if (isHeader) readNextCsvRecord(reader) else firstRecord
                        while (currentRecord != null) {
                            if (currentRecord.isNotBlank()) {
                                val parts = parseCsvRecord(currentRecord)

                                // Google Chrome format: name, url, username, password (4 columns)
                                // Generic format: title, username, password (3 columns)
                                val title: String
                                val username: String
                                val password: String

                                if (parts.size >= 4) {
                                    val rawName = parts[0].trim().ifBlank { extractDomain(parts[1].trim()) }
                                    title = rawName.ifBlank { "Sitio web" }
                                    username = parts[2].trim()
                                    password = parts[3]
                                } else if (parts.size >= 3) {
                                    title = parts[0].trim()
                                    username = parts[1].trim()
                                    password = parts[2]
                                } else {
                                    currentRecord = readNextCsvRecord(reader)
                                    continue
                                }

                                if (title.isEmpty() && username.isEmpty() && password.isEmpty()) {
                                    currentRecord = readNextCsvRecord(reader)
                                    continue
                                }

                                val lookupKey = "${title.lowercase(Locale.ROOT)}|${username.lowercase(Locale.ROOT)}"
                                if (!existingKeys.contains(lookupKey)) {
                                    existingKeys.add(lookupKey)
                                    val item = CredentialItem(
                                        title = title,
                                        username = username,
                                        password = password
                                    )
                                    map[item.id] = item
                                    importedCount++
                                }
                            }
                            currentRecord = readNextCsvRecord(reader)
                        }
                    }
                }
                if (importedCount > 0) {
                    persistMapLocked(context, map)
                }
            }
            Result.success(importedCount)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
