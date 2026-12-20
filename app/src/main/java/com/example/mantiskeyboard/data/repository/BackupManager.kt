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
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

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
    private const val MAX_ENTRY_BYTES = 32L * 1024L * 1024L
    private const val MAX_TOTAL_BYTES = 128L * 1024L * 1024L
    private const val MAX_BACKUP_ENTRIES = 2048

    private val ALLOWED_PREFERENCE_KEYS = setOf(
        ThemeUtils.APP_THEME.name,
        ThemeUtils.APP_LANGUAGE.name,
        ThemeUtils.KEYBOARD_THEME.name,
        ThemeUtils.CUSTOM_THEMES.name,
        ThemeUtils.KEYBOARD_LANGUAGE.name,
        ThemeUtils.SECONDARY_LANGUAGE.name,
        ThemeUtils.MULTILINGUAL_ENABLED.name,
        ThemeUtils.KEYBOARD_LAYOUT_TYPE.name,
        ThemeUtils.SHOW_NUMBER_ROW.name,
        ThemeUtils.NUMBER_ROW_MODE.name,
        ThemeUtils.CLIPBOARD_HISTORY.name,
        ThemeUtils.RECENT_EMOJIS.name,
        ThemeUtils.KEYBOARD_VIBRATION.name,
        ThemeUtils.KEYBOARD_VIBRATION_INTENSITY.name,
        ThemeUtils.KEYBOARD_SOUND.name,
        ThemeUtils.KEYBOARD_SOUND_VOLUME.name,
        ThemeUtils.KEYBOARD_SOUND_PROFILE.name,
        ThemeUtils.KEYBOARD_HEIGHT.name,
        ThemeUtils.KEYBOARD_KEY_SIZE.name,
        ThemeUtils.HEX_KEY_SIZE.name,
        ThemeUtils.QWERTY_KEY_SIZE.name,
        ThemeUtils.HEX_KEY_CORNER_RADIUS.name,
        ThemeUtils.QWERTY_KEY_CORNER_RADIUS.name,
        ThemeUtils.HEX_POPUP_SCALE.name,
        ThemeUtils.QWERTY_POPUP_SCALE.name,
        ThemeUtils.KEYBOARD_BOTTOM_OFFSET.name,
        ThemeUtils.RESET_ON_CLOSE.name,
        ThemeUtils.CLIPBOARD_AUTO_DELETE.name,
        ThemeUtils.CLIPBOARD_EXPIRY_HOURS.name,
        ThemeUtils.AUTO_COPY_SCREENSHOTS.name,
        ThemeUtils.AUTO_CAPITALIZE.name,
        ThemeUtils.AUTO_CORRECT.name,
        ThemeUtils.GESTURE_TYPING_ENABLED.name,
        ThemeUtils.N_SWIPE_ENYE_ENABLED.name,
        ThemeUtils.SPACEBAR_CURSOR_CONTROL.name,
        ThemeUtils.DOUBLE_SPACE_PERIOD.name,
        ThemeUtils.UNDO_CORRECTION_ON_BACKSPACE.name,
        ThemeUtils.SHOW_KEY_POPUP.name,
        ThemeUtils.KEY_BOUNCE_ANIMATION.name,
        ThemeUtils.SHOW_LONG_PRESS_INDICATORS.name,
        ThemeUtils.POPUP_SCALE.name,
        ThemeUtils.LONG_PRESS_DURATION.name,
        ThemeUtils.GLASS_GLOBAL_ENABLED.name,
        ThemeUtils.GLASS_STYLE.name,
        ThemeUtils.GLASS_BLUR_RADIUS.name,
        ThemeUtils.GLASS_VIBRANCY.name,
        ThemeUtils.GLASS_LENS_HEIGHT.name,
        ThemeUtils.GLASS_LENS_AMOUNT.name,
        ThemeUtils.GLASS_SURFACE_OPACITY.name,
        ThemeUtils.GLASS_PREVIOUS_LIQUID_OPACITY.name,
        ThemeUtils.GLASS_DEPTH_EFFECT.name,
        ThemeUtils.GLASS_CHROMATIC_ABERRATION.name,
        ThemeUtils.CUSTOM_FONT_PATH.name,
        ThemeUtils.FLOATING_KEYBOARD_ENABLED.name,
        ThemeUtils.FLOATING_KEYBOARD_X.name,
        ThemeUtils.FLOATING_KEYBOARD_Y.name,
        ThemeUtils.FLOATING_KEYBOARD_SCALE.name,
        ThemeUtils.AUTO_FLOATING_IN_MULTIWINDOW.name,
        ThemeUtils.AUTO_FLOATING_IN_LANDSCAPE.name,
        ThemeUtils.SPLIT_KEYBOARD_ENABLED.name,
        ThemeUtils.FUNCTIONS_PANEL_ORDER.name,
        ThemeUtils.SUGGESTIONS_BAR_SHORTCUTS.name,
        "require_biometric_keyboard"
    )

    private fun isAllowedPreferenceKey(keyName: String): Boolean {
        return keyName in ALLOWED_PREFERENCE_KEYS || keyName.startsWith("sticky_emoji_")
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

    suspend fun exportBackup(context: Context, destinationUri: Uri): Result<BackupExportSummary> = withContext(Dispatchers.IO) {
        try {
            var credentialsCount = 0
            var fontsCount = 0
            var themesCount = 0
            var preferencesCount = 0
            var hasUserDict = false
            var hasLearnedNgrams = false

            val outputStream = context.contentResolver.openOutputStream(destinationUri)
                ?: return@withContext Result.failure(IOException("No se pudo abrir el stream de salida para exportar"))

            ZipOutputStream(BufferedOutputStream(outputStream)).use { zipOut ->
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
                                    zipOut.putNextEntry(ZipEntry(entryName))
                                    imageFile.inputStream().use { input -> input.copyTo(zipOut) }
                                    zipOut.closeEntry()
                                    exportedTheme = theme.copy(backgroundImageUri = "theme_images/${imageFile.name}")
                                } else {
                                    // Intentar leer InputStream directamente si es Content Uri
                                    context.contentResolver.openInputStream(uri)?.use { input ->
                                        val fileName = "keyboard_bg_${theme.id}.jpg"
                                        zipOut.putNextEntry(ZipEntry("$THEME_IMAGES_DIR_ENTRY$fileName"))
                                        input.copyTo(zipOut)
                                        zipOut.closeEntry()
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
                val header = ByteArray(4)
                val read = input.read(header)
                read == 4 &&
                    header[0] == 0x50.toByte() &&
                    header[1] == 0x4B.toByte() &&
                    header[2] == 0x03.toByte() &&
                    header[3] == 0x04.toByte()
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    suspend fun importBackup(context: Context, sourceUri: Uri): Result<BackupImportSummary> = withContext(Dispatchers.IO) {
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

            var credentialsFailed = false
            var themesFailed = false
            var prefsFailed = false

            val inputStream = context.contentResolver.openInputStream(sourceUri)
                ?: return@withContext Result.failure(IOException("No se pudo abrir el stream de lectura de la copia de seguridad"))

            // 1. Primera pasada: streaming directo a disco para binarios/diccionarios y buffering acotado para JSON
            val byteEntries = mutableMapOf<String, ByteArray>()
            var totalUncompressedBytes = 0L
            var entryCount = 0

            ZipInputStream(BufferedInputStream(inputStream)).use { zipIn ->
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
                    credentials.forEach { item ->
                        CredentialsManager.saveCredential(context, item)
                        credentialsCount++
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error restaurando credenciales", e)
                    credentialsFailed = true
                }
            }

            // 3. Restaurar Temas Personalizados
            byteEntries[CUSTOM_THEMES_ENTRY]?.let { bytes ->
                try {
                    val themesJson = String(bytes, Charsets.UTF_8)
                    val themes = ThemeUtils.json.decodeFromString<List<KeyboardTheme>>(themesJson)
                    themes.forEach { theme ->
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
                        ThemeUtils.saveCustomTheme(context, restoredTheme)
                        themesCount++
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error restaurando temas personalizados", e)
                    themesFailed = true
                }
            }

            // 4. Restaurar Preferencias de DataStore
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
                                    keyName.startsWith("sticky_emoji_")
                                ) {
                                    if (element is JsonPrimitive) {
                                        transientEntries.add(keyName to element)
                                    }
                                    return@forEach
                                }

                                when (element) {
                                    is JsonPrimitive -> {
                                        when {
                                            element.isString -> editPrefs[stringPreferencesKey(keyName)] = element.content
                                            element.booleanOrNull != null -> editPrefs[booleanPreferencesKey(keyName)] = element.boolean
                                            element.intOrNull != null -> editPrefs[intPreferencesKey(keyName)] = element.int
                                            element.longOrNull != null -> editPrefs[longPreferencesKey(keyName)] = element.long
                                            element.floatOrNull != null -> editPrefs[floatPreferencesKey(keyName)] = element.float
                                        }
                                    }
                                    else -> {}
                                }
                            }
                        }
                        if (transientEntries.isNotEmpty()) {
                            ThemeUtils.getTransientDataStore(context).edit { transientEdit ->
                                transientEntries.forEach { (keyName, element) ->
                                    when {
                                        element.isString -> transientEdit[stringPreferencesKey(keyName)] = element.content
                                        element.booleanOrNull != null -> transientEdit[booleanPreferencesKey(keyName)] = element.boolean
                                        element.intOrNull != null -> transientEdit[intPreferencesKey(keyName)] = element.int
                                        element.longOrNull != null -> transientEdit[longPreferencesKey(keyName)] = element.long
                                        element.floatOrNull != null -> transientEdit[floatPreferencesKey(keyName)] = element.float
                                    }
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
        }
    }
}
