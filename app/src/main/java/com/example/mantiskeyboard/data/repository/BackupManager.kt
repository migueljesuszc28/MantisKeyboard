package com.example.mantiskeyboard.data.repository

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import android.provider.OpenableColumns
import com.example.mantiskeyboard.data.model.CredentialItem
import com.example.mantiskeyboard.di.KeyboardModule
import com.example.mantiskeyboard.ui.settings.fontselector.FontManager
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.*
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupPasswordRequiredException : IOException("Se requiere contraseña para restaurar esta copia cifrada")
class BackupWrongPasswordException : IOException("Contraseña incorrecta o archivo de respaldo dañado")

data class BackupExportSummary(
    val credentialsCount: Int,
    val fontsCount: Int,
    val themesCount: Int,
    val preferencesCount: Int,
    val hasUserDict: Boolean,
    val hasLearnedNgrams: Boolean
)

data class BackupImportSummary(
    val credentialsCount: Int,
    val fontsCount: Int,
    val themesCount: Int,
    val preferencesRestored: Boolean,
    val userDictRestored: Boolean,
    val ngramsRestored: Boolean
)

object BackupManager {

    private const val TAG = "BackupManager"
    private const val CREDENTIALS_ENTRY = "credentials.json"
    private const val FONTS_DIR_ENTRY = "fonts/"
    private const val CUSTOM_THEMES_ENTRY = "custom_themes.json"
    private const val THEME_IMAGES_DIR_ENTRY = "theme_images/"
    private const val PREFERENCES_ENTRY = "preferences.json"
    private const val USER_DICT_ENTRY = "user_dict.txt"
    private const val LEARNED_NGRAMS_ENTRY = "learned_ngrams.json"
    private const val TEXT_SHORTCUTS_ENTRY = TextShortcutsManager.SHORTCUTS_FILENAME
    private const val MAX_ENTRY_BYTES = 32L * 1024L * 1024L
    private const val MAX_TOTAL_BYTES = 128L * 1024L * 1024L
    private const val MAX_BACKUP_ENTRIES = 2048
    private val ENCRYPTED_MAGIC = "MANTISENC1".toByteArray(Charsets.US_ASCII)
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val PBKDF2_ITERATIONS = 120_000

    private fun deriveBackupKey(password: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
        return try {
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun matchesMagic(bytes: ByteArray, readLen: Int): Boolean {
        if (readLen < ENCRYPTED_MAGIC.size) return false
        for (i in ENCRYPTED_MAGIC.indices) {
            if (bytes[i] != ENCRYPTED_MAGIC[i]) return false
        }
        return true
    }

    fun isEncryptedBackup(context: Context, uri: Uri): Boolean {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val header = ByteArray(ENCRYPTED_MAGIC.size)
                val read = input.read(header)
                matchesMagic(header, read)
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private val REQUIRE_BIOMETRIC_KEYBOARD_KEY = booleanPreferencesKey("require_biometric_keyboard")

    private val ALLOWED_PREFERENCE_KEYS: Map<String, androidx.datastore.preferences.core.Preferences.Key<*>> = listOf(
        ThemeUtils.APP_THEME,
        ThemeUtils.APP_LANGUAGE,
        ThemeUtils.KEYBOARD_THEME,
        ThemeUtils.AUTO_DAY_NIGHT_THEME_ENABLED,
        ThemeUtils.DAY_THEME_ID,
        ThemeUtils.NIGHT_THEME_ID,
        ThemeUtils.CUSTOM_THEMES,
        ThemeUtils.KEYBOARD_LANGUAGE,
        ThemeUtils.SECONDARY_LANGUAGE,
        ThemeUtils.MULTILINGUAL_ENABLED,
        ThemeUtils.KEYBOARD_LAYOUT_TYPE,
        ThemeUtils.SHOW_NUMBER_ROW,
        ThemeUtils.NUMBER_ROW_MODE,
        ThemeUtils.CLIPBOARD_HISTORY,
        ThemeUtils.RECENT_EMOJIS,
        ThemeUtils.RECENT_SYMBOLS,
        ThemeUtils.KEYBOARD_VIBRATION,
        ThemeUtils.KEYBOARD_VIBRATION_INTENSITY,
        ThemeUtils.KEYBOARD_SOUND,
        ThemeUtils.KEYBOARD_SOUND_VOLUME,
        ThemeUtils.KEYBOARD_SOUND_PROFILE,
        ThemeUtils.KEYBOARD_HEIGHT,
        ThemeUtils.KEYBOARD_KEY_SIZE,
        ThemeUtils.HEX_KEY_SIZE,
        ThemeUtils.QWERTY_KEY_SIZE,
        ThemeUtils.HEX_KEY_CORNER_RADIUS,
        ThemeUtils.QWERTY_KEY_CORNER_RADIUS,
        ThemeUtils.HEX_POPUP_SCALE,
        ThemeUtils.QWERTY_POPUP_SCALE,
        ThemeUtils.KEYBOARD_BOTTOM_OFFSET,
        ThemeUtils.RESET_ON_CLOSE,
        ThemeUtils.CLIPBOARD_AUTO_DELETE,
        ThemeUtils.CLIPBOARD_EXPIRY_HOURS,
        ThemeUtils.AUTO_COPY_SCREENSHOTS,
        ThemeUtils.AUTO_CAPITALIZE,
        ThemeUtils.AUTO_CORRECT,
        ThemeUtils.GESTURE_TYPING_ENABLED,
        ThemeUtils.N_SWIPE_ENYE_ENABLED,
        ThemeUtils.SPACEBAR_CURSOR_CONTROL,
        ThemeUtils.DOUBLE_SPACE_PERIOD,
        ThemeUtils.UNDO_CORRECTION_ON_BACKSPACE,
        ThemeUtils.SHOW_KEY_POPUP,
        ThemeUtils.KEY_BOUNCE_ANIMATION,
        ThemeUtils.SHOW_LONG_PRESS_INDICATORS,
        ThemeUtils.POPUP_SCALE,
        ThemeUtils.LONG_PRESS_DURATION,
        ThemeUtils.GLASS_GLOBAL_ENABLED,
        ThemeUtils.GLASS_STYLE,
        ThemeUtils.GLASS_BLUR_RADIUS,
        ThemeUtils.GLASS_VIBRANCY,
        ThemeUtils.GLASS_LENS_HEIGHT,
        ThemeUtils.GLASS_LENS_AMOUNT,
        ThemeUtils.GLASS_SURFACE_OPACITY,
        ThemeUtils.GLASS_PREVIOUS_LIQUID_OPACITY,
        ThemeUtils.GLASS_DEPTH_EFFECT,
        ThemeUtils.GLASS_CHROMATIC_ABERRATION,
        ThemeUtils.GLASS_GYROSCOPE_HIGHLIGHT,
        ThemeUtils.GLASS_GYROSCOPE_SURFACE_SHEEN,
        ThemeUtils.CUSTOM_FONT_PATH,
        ThemeUtils.FLOATING_KEYBOARD_ENABLED,
        ThemeUtils.FLOATING_KEYBOARD_X,
        ThemeUtils.FLOATING_KEYBOARD_Y,
        ThemeUtils.FLOATING_KEYBOARD_SCALE,
        ThemeUtils.AUTO_FLOATING_IN_MULTIWINDOW,
        ThemeUtils.AUTO_FLOATING_IN_LANDSCAPE,
        ThemeUtils.SPLIT_KEYBOARD_ENABLED,
        ThemeUtils.ONE_HANDED_MODE,
        ThemeUtils.FUNCTIONS_PANEL_ORDER,
        ThemeUtils.SUGGESTIONS_BAR_SHORTCUTS,
        REQUIRE_BIOMETRIC_KEYBOARD_KEY
    ).associateBy { it.name }

    private fun isAllowedPreferenceKey(keyName: String): Boolean {
        return keyName in ALLOWED_PREFERENCE_KEYS || keyName.startsWith("sticky_emoji_")
    }

    @Suppress("UNCHECKED_CAST")
    internal fun applyTypedPreference(
        editPrefs: androidx.datastore.preferences.core.MutablePreferences,
        keyName: String,
        element: JsonPrimitive
    ) {
        if (keyName.startsWith("sticky_emoji_")) {
            if (element.isString) {
                editPrefs[stringPreferencesKey(keyName)] = element.content
            }
            return
        }
        val typedKey = ALLOWED_PREFERENCE_KEYS[keyName] ?: return
        when (typedKey) {
            ThemeUtils.APP_THEME,
            ThemeUtils.APP_LANGUAGE,
            ThemeUtils.KEYBOARD_THEME,
            ThemeUtils.DAY_THEME_ID,
            ThemeUtils.NIGHT_THEME_ID,
            ThemeUtils.CUSTOM_THEMES,
            ThemeUtils.KEYBOARD_LANGUAGE,
            ThemeUtils.SECONDARY_LANGUAGE,
            ThemeUtils.KEYBOARD_LAYOUT_TYPE,
            ThemeUtils.NUMBER_ROW_MODE,
            ThemeUtils.CLIPBOARD_HISTORY,
            ThemeUtils.RECENT_EMOJIS,
            ThemeUtils.RECENT_SYMBOLS,
            ThemeUtils.KEYBOARD_SOUND_PROFILE,
            ThemeUtils.GLASS_STYLE,
            ThemeUtils.CUSTOM_FONT_PATH,
            ThemeUtils.ONE_HANDED_MODE,
            ThemeUtils.FUNCTIONS_PANEL_ORDER,
            ThemeUtils.SUGGESTIONS_BAR_SHORTCUTS -> {
                if (element.isString) {
                    editPrefs[typedKey as androidx.datastore.preferences.core.Preferences.Key<String>] = element.content
                }
            }
            ThemeUtils.AUTO_DAY_NIGHT_THEME_ENABLED,
            ThemeUtils.MULTILINGUAL_ENABLED,
            ThemeUtils.SHOW_NUMBER_ROW,
            ThemeUtils.KEYBOARD_VIBRATION,
            ThemeUtils.KEYBOARD_SOUND,
            ThemeUtils.RESET_ON_CLOSE,
            ThemeUtils.CLIPBOARD_AUTO_DELETE,
            ThemeUtils.AUTO_COPY_SCREENSHOTS,
            ThemeUtils.AUTO_CAPITALIZE,
            ThemeUtils.AUTO_CORRECT,
            ThemeUtils.GESTURE_TYPING_ENABLED,
            ThemeUtils.N_SWIPE_ENYE_ENABLED,
            ThemeUtils.SPACEBAR_CURSOR_CONTROL,
            ThemeUtils.DOUBLE_SPACE_PERIOD,
            ThemeUtils.UNDO_CORRECTION_ON_BACKSPACE,
            ThemeUtils.SHOW_KEY_POPUP,
            ThemeUtils.KEY_BOUNCE_ANIMATION,
            ThemeUtils.SHOW_LONG_PRESS_INDICATORS,
            ThemeUtils.GLASS_GLOBAL_ENABLED,
            ThemeUtils.GLASS_DEPTH_EFFECT,
            ThemeUtils.GLASS_CHROMATIC_ABERRATION,
            ThemeUtils.GLASS_GYROSCOPE_HIGHLIGHT,
            ThemeUtils.GLASS_GYROSCOPE_SURFACE_SHEEN,
            ThemeUtils.FLOATING_KEYBOARD_ENABLED,
            ThemeUtils.AUTO_FLOATING_IN_MULTIWINDOW,
            ThemeUtils.AUTO_FLOATING_IN_LANDSCAPE,
            ThemeUtils.SPLIT_KEYBOARD_ENABLED,
            REQUIRE_BIOMETRIC_KEYBOARD_KEY -> {
                element.booleanOrNull?.let {
                    editPrefs[typedKey as androidx.datastore.preferences.core.Preferences.Key<Boolean>] = it
                }
            }
            ThemeUtils.KEYBOARD_VIBRATION_INTENSITY,
            ThemeUtils.KEYBOARD_SOUND_VOLUME,
            ThemeUtils.KEYBOARD_HEIGHT,
            ThemeUtils.KEYBOARD_KEY_SIZE,
            ThemeUtils.HEX_KEY_SIZE,
            ThemeUtils.QWERTY_KEY_SIZE,
            ThemeUtils.HEX_KEY_CORNER_RADIUS,
            ThemeUtils.QWERTY_KEY_CORNER_RADIUS,
            ThemeUtils.HEX_POPUP_SCALE,
            ThemeUtils.QWERTY_POPUP_SCALE,
            ThemeUtils.KEYBOARD_BOTTOM_OFFSET,
            ThemeUtils.CLIPBOARD_EXPIRY_HOURS,
            ThemeUtils.POPUP_SCALE,
            ThemeUtils.LONG_PRESS_DURATION -> {
                element.intOrNull?.let {
                    editPrefs[typedKey as androidx.datastore.preferences.core.Preferences.Key<Int>] = it
                }
            }
            ThemeUtils.GLASS_BLUR_RADIUS,
            ThemeUtils.GLASS_VIBRANCY,
            ThemeUtils.GLASS_LENS_HEIGHT,
            ThemeUtils.GLASS_LENS_AMOUNT,
            ThemeUtils.GLASS_SURFACE_OPACITY,
            ThemeUtils.GLASS_PREVIOUS_LIQUID_OPACITY,
            ThemeUtils.FLOATING_KEYBOARD_X,
            ThemeUtils.FLOATING_KEYBOARD_Y,
            ThemeUtils.FLOATING_KEYBOARD_SCALE -> {
                element.floatOrNull?.let {
                    editPrefs[typedKey as androidx.datastore.preferences.core.Preferences.Key<Float>] = it
                }
            }
        }
    }

    private fun readBoundedEntryBytes(input: InputStream, remainingTotalBytes: Long): ByteArray {
        val maxAllowed = minOf(MAX_ENTRY_BYTES, remainingTotalBytes)
        val baos = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var entryTotal = 0L
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            entryTotal += read
            if (entryTotal > maxAllowed) {
                throw IOException("El archivo de respaldo excede el tamaño máximo permitido")
            }
            baos.write(buffer, 0, read)
        }
        return baos.toByteArray()
    }

    private fun copyBoundedToFile(input: InputStream, destFile: File, remainingTotalBytes: Long): Long {
        val maxAllowed = minOf(MAX_ENTRY_BYTES, remainingTotalBytes)
        val buffer = ByteArray(8192)
        var entryTotal = 0L
        var completed = false
        try {
            FileOutputStream(destFile).use { out ->
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    entryTotal += read
                    if (entryTotal > maxAllowed) {
                        throw IOException("El archivo de respaldo excede el tamaño máximo permitido")
                    }
                    out.write(buffer, 0, read)
                }
            }
            completed = true
            return entryTotal
        } finally {
            if (!completed) {
                destFile.delete()
            }
        }
    }

    suspend fun exportBackup(
        context: Context,
        destinationUri: Uri,
        password: String? = null
    ): Result<BackupExportSummary> = withContext(Dispatchers.IO) {
        try {
            var credentialsCount = 0
            var fontsCount = 0
            var themesCount = 0
            var preferencesCount = 0
            var hasUserDict = false
            var hasLearnedNgrams = false

            val rawOutputStream = context.contentResolver.openOutputStream(destinationUri)
                ?: return@withContext Result.failure(IOException("No se pudo abrir el stream de salida para exportar"))

            val targetStream: OutputStream = try {
                val bufferedOut = BufferedOutputStream(rawOutputStream)
                if (!password.isNullOrEmpty()) {
                    val random = SecureRandom()
                    val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
                    val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
                    val key = deriveBackupKey(password, salt)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                        init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                    }
                    bufferedOut.write(ENCRYPTED_MAGIC)
                    bufferedOut.write(salt)
                    bufferedOut.write(iv)
                    CipherOutputStream(bufferedOut, cipher)
                } else {
                    bufferedOut
                }
            } catch (e: Exception) {
                try { rawOutputStream.close() } catch (_: Exception) {}
                throw e
            }

            ZipOutputStream(targetStream).use { zipOut ->
                // 1. Exportar Credenciales
                try {
                    val credentials = CredentialsManager.getAllCredentials(context)
                    credentialsCount = credentials.size
                    val credsJson = ThemeUtils.json.encodeToString(credentials)
                    zipOut.putNextEntry(ZipEntry(CREDENTIALS_ENTRY))
                    zipOut.write(credsJson.toByteArray(Charsets.UTF_8))
                    zipOut.closeEntry()
                } catch (e: Exception) {
                    Log.e(TAG, "Error exportando credenciales", e)
                }

                // 2. Exportar Fuentes Personalizadas
                try {
                    val fontFiles = FontManager.listCustomFonts(context)
                    fontFiles.forEach { fontFile ->
                        if (fontFile.exists() && fontFile.isFile) {
                            zipOut.putNextEntry(ZipEntry("$FONTS_DIR_ENTRY${fontFile.name}"))
                            fontFile.inputStream().use { input -> input.copyTo(zipOut) }
                            zipOut.closeEntry()
                            fontsCount++
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error exportando fuentes", e)
                }

                // 3. Exportar Temas Creados e Imágenes de Fondo Locales
                try {
                    val customThemes = ThemeUtils.getAllThemes(context).filter { it.id.startsWith("custom_") }
                    themesCount = customThemes.size
                    val exportedThemes = mutableListOf<KeyboardTheme>()
                    val addedImageEntries = mutableSetOf<String>()

                    customThemes.forEach { theme ->
                        var exportedTheme = theme
                        theme.backgroundImageUri?.let { bgUriStr ->
                            try {
                                val uri = bgUriStr.toUri()
                                val imageFile = if (uri.scheme == "file") {
                                    File(uri.path ?: "")
                                } else {
                                    // Intentar resolver por nombre o en filesDir
                                    val fileName = uri.lastPathSegment ?: "keyboard_bg_${theme.id}.jpg"
                                    File(context.filesDir, fileName)
                                }

                                if (imageFile.exists() && imageFile.isFile) {
                                    val entryName = "$THEME_IMAGES_DIR_ENTRY${imageFile.name}"
                                    if (addedImageEntries.add(entryName)) {
                                        zipOut.putNextEntry(ZipEntry(entryName))
                                        imageFile.inputStream().use { input -> input.copyTo(zipOut) }
                                        zipOut.closeEntry()
                                    }
                                    exportedTheme = theme.copy(backgroundImageUri = "theme_images/${imageFile.name}")
                                } else {
                                    // Intentar leer InputStream directamente si es Content Uri
                                    context.contentResolver.openInputStream(uri)?.use { input ->
                                        val fileName = "keyboard_bg_${theme.id}.jpg"
                                        val entryName = "$THEME_IMAGES_DIR_ENTRY$fileName"
                                        if (addedImageEntries.add(entryName)) {
                                            zipOut.putNextEntry(ZipEntry(entryName))
                                            input.copyTo(zipOut)
                                            zipOut.closeEntry()
                                        }
                                        exportedTheme = theme.copy(backgroundImageUri = "theme_images/$fileName")
                                    }
                                }
                            } catch (e: Exception) {
                                Log.e(TAG, "Error exportando imagen de tema ${theme.id}", e)
                            }
                        }
                        exportedThemes.add(exportedTheme)
                    }

                    val themesJson = ThemeUtils.json.encodeToString(exportedThemes)
                    zipOut.putNextEntry(ZipEntry(CUSTOM_THEMES_ENTRY))
                    zipOut.write(themesJson.toByteArray(Charsets.UTF_8))
                    zipOut.closeEntry()
                } catch (e: Exception) {
                    Log.e(TAG, "Error exportando temas", e)
                }

                // 4. Exportar Preferencias de DataStore (configuración + datos transitorios)
                try {
                    ThemeUtils.ensureTransientDataMigrated(context)
                    val prefsMap = LinkedHashMap<androidx.datastore.preferences.core.Preferences.Key<*>, Any>()
                    prefsMap.putAll(ThemeUtils.getDataStore(context).data.first().asMap())
                    prefsMap.putAll(ThemeUtils.getTransientDataStore(context).data.first().asMap())
                    val prefsJsonObject = buildJsonObject {
                        prefsMap.forEach { (key, value) ->
                            when (value) {
                                is String -> put(key.name, value)
                                is Boolean -> put(key.name, value)
                                is Int -> put(key.name, value)
                                is Float -> put(key.name, value)
                                is Long -> put(key.name, value)
                            }
                            preferencesCount++
                        }
                    }

                    val prefsJson = ThemeUtils.json.encodeToString(prefsJsonObject)
                    zipOut.putNextEntry(ZipEntry(PREFERENCES_ENTRY))
                    zipOut.write(prefsJson.toByteArray(Charsets.UTF_8))
                    zipOut.closeEntry()
                } catch (e: Exception) {
                    Log.e(TAG, "Error exportando preferencias", e)
                }

                // 5. Exportar Diccionario de Usuario y Patrones Aprendidos
                try {
                    val userDictFile = File(context.filesDir, "user_dict.txt")
                    if (userDictFile.exists() && userDictFile.isFile) {
                        zipOut.putNextEntry(ZipEntry(USER_DICT_ENTRY))
                        userDictFile.inputStream().use { input -> input.copyTo(zipOut) }
                        zipOut.closeEntry()
                        hasUserDict = true
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error exportando user_dict.txt", e)
                }

                try {
                    val learnedNgramsFile = File(context.filesDir, "learned_ngrams.json")
                    if (learnedNgramsFile.exists() && learnedNgramsFile.isFile) {
                        zipOut.putNextEntry(ZipEntry(LEARNED_NGRAMS_ENTRY))
                        learnedNgramsFile.inputStream().use { input -> input.copyTo(zipOut) }
                        zipOut.closeEntry()
                        hasLearnedNgrams = true
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error exportando learned_ngrams.json", e)
                }

                try {
                    val shortcutsFile = File(context.filesDir, TEXT_SHORTCUTS_ENTRY)
                    if (shortcutsFile.exists() && shortcutsFile.isFile) {
                        zipOut.putNextEntry(ZipEntry(TEXT_SHORTCUTS_ENTRY))
                        shortcutsFile.inputStream().use { input -> input.copyTo(zipOut) }
                        zipOut.closeEntry()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error exportando text_shortcuts.json", e)
                }
            }

            Result.success(
                BackupExportSummary(
                    credentialsCount = credentialsCount,
                    fontsCount = fontsCount,
                    themesCount = themesCount,
                    preferencesCount = preferencesCount,
                    hasUserDict = hasUserDict,
                    hasLearnedNgrams = hasLearnedNgrams
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error durante exportación de backup", e)
            Result.failure(e)
        }
    }

    fun getFileName(context: Context, uri: Uri): String? {
        var fileName: String? = null
        if (uri.scheme == "content") {
            try {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index != -1) {
                            fileName = cursor.getString(index)
                        }
                    }
                }
            } catch (_: Exception) {}
        }
        if (fileName == null) {
            fileName = uri.path?.substringAfterLast('/')
        }
        return fileName
    }

    fun isMantisDataFile(context: Context, uri: Uri): Boolean {
        val fileName = getFileName(context, uri)
        if (fileName != null) {
            return fileName.endsWith(".mantisdata", ignoreCase = true)
        }
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val header = ByteArray(ENCRYPTED_MAGIC.size)
                val read = input.read(header)
                val isZip = read >= 4 &&
                    header[0] == 0x50.toByte() &&
                    header[1] == 0x4B.toByte() &&
                    header[2] == 0x03.toByte() &&
                    header[3] == 0x04.toByte()
                isZip || matchesMagic(header, read)
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun readExact(input: InputStream, size: Int): ByteArray {
        val buf = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val read = input.read(buf, offset, size - offset)
            if (read == -1) throw IOException("Archivo de respaldo cifrado truncado")
            offset += read
        }
        return buf
    }

    private fun decryptToTempZip(context: Context, encryptedStream: InputStream, password: String): File {
        val salt = readExact(encryptedStream, SALT_BYTES)
        val iv = readExact(encryptedStream, IV_BYTES)
        val key = deriveBackupKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        }
        val tempZip = File.createTempFile("mantis_restore_", ".zip", context.cacheDir)
        var succeeded = false
        try {
            FileOutputStream(tempZip).use { out ->
                val buffer = ByteArray(8192)
                var totalRead = 0L
                while (true) {
                    val read = encryptedStream.read(buffer)
                    if (read == -1) break
                    totalRead += read
                    if (totalRead > MAX_TOTAL_BYTES) {
                        throw IOException("El archivo cifrado excede el tamaño máximo permitido")
                    }
                    val decryptedChunk = cipher.update(buffer, 0, read)
                    if (decryptedChunk != null && decryptedChunk.isNotEmpty()) {
                        out.write(decryptedChunk)
                    }
                }
                val finalChunk = try {
                    cipher.doFinal()
                } catch (_: AEADBadTagException) {
                    throw BackupWrongPasswordException()
                }
                if (finalChunk != null && finalChunk.isNotEmpty()) {
                    out.write(finalChunk)
                }
            }
            succeeded = true
            return tempZip
        } finally {
            if (!succeeded) {
                tempZip.delete()
            }
        }
    }

    suspend fun importBackup(
        context: Context,
        sourceUri: Uri,
        password: String? = null
    ): Result<BackupImportSummary> = withContext(Dispatchers.IO) {
        var decryptedTempZip: File? = null
        try {
            if (!isMantisDataFile(context, sourceUri)) {
                return@withContext Result.failure(IllegalArgumentException("El archivo seleccionado no tiene la extensión .mantisdata"))
            }

            var credentialsCount = 0
            var fontsCount = 0
            var themesCount = 0
            var preferencesRestored = false
            var userDictRestored = false
            var ngramsRestored = false
            var shortcutsRestored = false

            var credentialsFailed = false
            var themesFailed = false
            var prefsFailed = false

            val rawInputStream = context.contentResolver.openInputStream(sourceUri)
                ?: return@withContext Result.failure(IOException("No se pudo abrir el stream de lectura de la copia de seguridad"))

            val zipSourceStream: InputStream = try {
                val pushback = PushbackInputStream(BufferedInputStream(rawInputStream), ENCRYPTED_MAGIC.size)
                val header = ByteArray(ENCRYPTED_MAGIC.size)
                val read = pushback.read(header)
                if (matchesMagic(header, read)) {
                    if (password.isNullOrEmpty()) {
                        pushback.close()
                        return@withContext Result.failure(BackupPasswordRequiredException())
                    }
                    decryptedTempZip = pushback.use { stream ->
                        decryptToTempZip(context, stream, password)
                    }
                    BufferedInputStream(FileInputStream(decryptedTempZip))
                } else {
                    if (read > 0) {
                        pushback.unread(header, 0, read)
                    }
                    pushback
                }
            } catch (e: Exception) {
                try { rawInputStream.close() } catch (_: Exception) {}
                throw e
            }

            // 1. Primera pasada: streaming directo a disco para binarios/diccionarios y buffering acotado para JSON
            val byteEntries = mutableMapOf<String, ByteArray>()
            var totalUncompressedBytes = 0L
            var entryCount = 0

            ZipInputStream(zipSourceStream).use { zipIn ->
                var entry = zipIn.nextEntry
                while (entry != null) {
                    entryCount++
                    if (entryCount > MAX_BACKUP_ENTRIES) {
                        throw IOException("El archivo de respaldo excede el número máximo de entradas")
                    }
                    val entryName = entry.name
                    if (!entry.isDirectory) {
                        val remaining = (MAX_TOTAL_BYTES - totalUncompressedBytes).coerceAtLeast(0L)

                        if (entryName.startsWith(FONTS_DIR_ENTRY)) {
                            val fontName = entryName.substringAfterLast("/").substringAfterLast("\\")
                            if (fontName.isNotBlank() && !fontName.startsWith(".")) {
                                val fontsDir = FontManager.getCustomFontsDir(context)
                                fontsDir.mkdirs()
                                val destFile = File(fontsDir, fontName)
                                if (destFile.canonicalPath.startsWith(fontsDir.canonicalPath + File.separator)) {
                                    totalUncompressedBytes += copyBoundedToFile(zipIn, destFile, remaining)
                                    fontsCount++
                                }
                            }
                        } else if (entryName.startsWith(THEME_IMAGES_DIR_ENTRY)) {
                            val imageName = entryName.substringAfterLast("/").substringAfterLast("\\")
                            if (imageName.isNotBlank() && !imageName.startsWith(".")) {
                                val targetDir = context.filesDir
                                val destFile = File(targetDir, imageName)
                                if (destFile.canonicalPath.startsWith(targetDir.canonicalPath + File.separator)) {
                                    totalUncompressedBytes += copyBoundedToFile(zipIn, destFile, remaining)
                                }
                            }
                        } else if (entryName == USER_DICT_ENTRY) {
                            val destFile = File(context.filesDir, USER_DICT_ENTRY)
                            totalUncompressedBytes += copyBoundedToFile(zipIn, destFile, remaining)
                            userDictRestored = true
                        } else if (entryName == LEARNED_NGRAMS_ENTRY) {
                            val destFile = File(context.filesDir, LEARNED_NGRAMS_ENTRY)
                            totalUncompressedBytes += copyBoundedToFile(zipIn, destFile, remaining)
                            ngramsRestored = true
                        } else if (entryName == TEXT_SHORTCUTS_ENTRY) {
                            val destFile = File(context.filesDir, TEXT_SHORTCUTS_ENTRY)
                            totalUncompressedBytes += copyBoundedToFile(zipIn, destFile, remaining)
                            shortcutsRestored = true
                        } else if (entryName == CREDENTIALS_ENTRY || entryName == CUSTOM_THEMES_ENTRY || entryName == PREFERENCES_ENTRY) {
                            val bytes = readBoundedEntryBytes(zipIn, remaining)
                            totalUncompressedBytes += bytes.size
                            byteEntries[entryName] = bytes
                        }
                    }
                    zipIn.closeEntry()
                    entry = zipIn.nextEntry
                }
            }

            // 2. Restaurar Credenciales
            byteEntries[CREDENTIALS_ENTRY]?.let { bytes ->
                try {
                    val credsJson = String(bytes, Charsets.UTF_8)
                    val credentials = ThemeUtils.json.decodeFromString<List<CredentialItem>>(credsJson)
                    if (credentials.isNotEmpty()) {
                        CredentialsManager.saveCredentialsBatch(context, credentials)
                        credentialsCount = credentials.size
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error restaurando credenciales", e)
                    credentialsFailed = true
                }
            }

            // 3. Restaurar Temas Personalizados en lote (evita borrar imágenes de temas 2..N)
            byteEntries[CUSTOM_THEMES_ENTRY]?.let { bytes ->
                try {
                    val themesJson = String(bytes, Charsets.UTF_8)
                    val themes = ThemeUtils.json.decodeFromString<List<KeyboardTheme>>(themesJson)
                    val restoredThemes = themes.map { theme ->
                        var restoredTheme = theme
                        theme.backgroundImageUri?.let { bgUriStr ->
                            if (bgUriStr.startsWith("theme_images/")) {
                                val imageName = bgUriStr.substringAfterLast("/")
                                val localFile = File(context.filesDir, imageName)
                                if (localFile.exists()) {
                                    restoredTheme = theme.copy(backgroundImageUri = Uri.fromFile(localFile).toString())
                                }
                            }
                        }
                        restoredTheme
                    }
                    ThemeUtils.saveCustomThemesBatch(context, restoredThemes)
                    themesCount = restoredThemes.size
                } catch (e: Exception) {
                    Log.e(TAG, "Error restaurando temas personalizados", e)
                    themesFailed = true
                }
            }

            // 4. Restaurar Preferencias de DataStore con registro tipado exacto
            byteEntries[PREFERENCES_ENTRY]?.let { bytes ->
                try {
                    val prefsJson = String(bytes, Charsets.UTF_8)
                    val jsonElement = ThemeUtils.json.parseToJsonElement(prefsJson)
                    if (jsonElement is JsonObject) {
                        val transientEntries = mutableListOf<Pair<String, JsonPrimitive>>()
                        ThemeUtils.getDataStore(context).edit { editPrefs ->
                            jsonElement.forEach { (keyName, element) ->
                                if (!isAllowedPreferenceKey(keyName) || keyName == ThemeUtils.CUSTOM_THEMES.name) {
                                    return@forEach
                                }

                                if (keyName == ThemeUtils.CLIPBOARD_HISTORY.name ||
                                    keyName == ThemeUtils.RECENT_EMOJIS.name ||
                                    keyName == ThemeUtils.RECENT_SYMBOLS.name ||
                                    keyName.startsWith("sticky_emoji_")
                                ) {
                                    if (element is JsonPrimitive) {
                                        transientEntries.add(keyName to element)
                                    }
                                    return@forEach
                                }

                                if (element is JsonPrimitive) {
                                    applyTypedPreference(editPrefs, keyName, element)
                                }
                            }
                        }
                        if (transientEntries.isNotEmpty()) {
                            ThemeUtils.getTransientDataStore(context).edit { transientEdit ->
                                transientEntries.forEach { (keyName, element) ->
                                    applyTypedPreference(transientEdit, keyName, element)
                                }
                            }
                        }
                        preferencesRestored = true
                    } else {
                        prefsFailed = true
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error restaurando preferencias", e)
                    prefsFailed = true
                }
            }

            if (credentialsFailed || themesFailed || prefsFailed) {
                val failedParts = buildList {
                    if (credentialsFailed) add("credenciales")
                    if (themesFailed) add("temas")
                    if (prefsFailed) add("preferencias")
                }.joinToString(", ")
                return@withContext Result.failure(IOException("Error restaurando secciones del respaldo: $failedParts"))
            }

            // 5. Notificar recarga a componentes singleton en memoria
            if (userDictRestored || ngramsRestored) {
                try {
                    val engine = EntryPointAccessors.fromApplication(
                        context.applicationContext,
                        KeyboardModule.PredictionEngineEntryPoint::class.java
                    ).predictionEngine()
                    engine.reloadUserDataFromDisk(
                        reloadUserDict = userDictRestored,
                        reloadNgrams = ngramsRestored
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Error recargando datos de usuario tras restaurar", e)
                }
            }

            if (shortcutsRestored) {
                try {
                    TextShortcutsManager.reloadFromDisk(context)
                } catch (e: Exception) {
                    Log.e(TAG, "Error recargando atajos de texto tras restaurar", e)
                }
            }

            ThemeUtils.warmUpCaches(context)
            ThemeUtils.notifyDynamicColorsChanged()

            Result.success(
                BackupImportSummary(
                    credentialsCount = credentialsCount,
                    fontsCount = fontsCount,
                    themesCount = themesCount,
                    preferencesRestored = preferencesRestored,
                    userDictRestored = userDictRestored,
                    ngramsRestored = ngramsRestored
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error durante importación de backup", e)
            Result.failure(e)
        } finally {
            decryptedTempZip?.delete()
        }
    }
}
