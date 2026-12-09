@file:Suppress("DEPRECATION")

package com.example.mantiskeyboard.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.core.content.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.example.mantiskeyboard.data.model.CredentialItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Locale

object CredentialsManager {

    private const val PREFS_FILENAME = "secure_credentials_prefs"

    @Volatile
    private var cachedPrefs: SharedPreferences? = null

    @Suppress("DEPRECATION")
    private fun getPrefs(context: Context): SharedPreferences {
        cachedPrefs?.let { return it }
        synchronized(this) {
            cachedPrefs?.let { return it }
            val appCtx = context.applicationContext ?: context
            val prefs = try {
                createEncryptedPrefs(appCtx)
            } catch (_: Exception) {
                // Reintentar una vez antes de fallar sin degradar a texto plano
                try {
                    createEncryptedPrefs(appCtx)
                } catch (e: Exception) {
                    throw SecurityException("No se pudo inicializar el almacenamiento cifrado de credenciales", e)
                }
            }
            cachedPrefs = prefs
            return prefs
        }
    }

    private fun createEncryptedPrefs(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context, MasterKey.DEFAULT_MASTER_KEY_ALIAS)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        return EncryptedSharedPreferences.create(
            context,
            PREFS_FILENAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    suspend fun saveCredential(context: Context, item: CredentialItem) = withContext(Dispatchers.IO) {
        val prefs = getPrefs(context)
        prefs.edit { putString(item.id, ThemeUtils.json.encodeToString(item)) }
    }

    suspend fun getCredential(context: Context, id: String): CredentialItem? = withContext(Dispatchers.IO) {
        val prefs = getPrefs(context)
        prefs.getString(id, null)?.let {
            try {
                ThemeUtils.json.decodeFromString<CredentialItem>(it)
            } catch (_: Exception) {
                null
            }
        }
    }

    suspend fun deleteCredential(context: Context, id: String) = withContext(Dispatchers.IO) {
        val prefs = getPrefs(context)
        prefs.edit { remove(id) }
    }

    suspend fun getAllCredentials(context: Context): List<CredentialItem> = withContext(Dispatchers.IO) {
        val prefs = getPrefs(context)
        prefs.all.values
            .filterIsInstance<String>()
            .mapNotNull {
                try {
                    ThemeUtils.json.decodeFromString<CredentialItem>(it)
                } catch (_: Exception) {
                    null
                }
            }
            .sortedWith(compareBy({ it.title.lowercase(Locale.ROOT) }, { it.username.lowercase(Locale.ROOT) }))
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
            val nextLine = reader.readLine() ?: break
            sb.append('\n').append(nextLine)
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
            val existingList = getAllCredentials(context)
            val existingKeys = existingList.map {
                "${it.title.lowercase(Locale.ROOT).trim()}|${it.username.lowercase(Locale.ROOT).trim()}"
            }.toMutableSet()

            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                BufferedReader(InputStreamReader(inputStream)).use { reader ->
                    val firstRecord = readNextCsvRecord(reader)?.removePrefix("\uFEFF")
                        ?: return@use Result.success(0)

                    val header = firstRecord.lowercase(Locale.ROOT)
                    val isHeader = header.contains("name") ||
                        header.contains("url") ||
                        header.contains("username") ||
                        header.contains("password")

                    val prefs = getPrefs(context)
                    prefs.edit {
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
                                    putString(item.id, ThemeUtils.json.encodeToString(item))
                                    importedCount++
                                }
                            }
                            currentRecord = readNextCsvRecord(reader)
                        }
                    }
                }
            }
            Result.success(importedCount)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
