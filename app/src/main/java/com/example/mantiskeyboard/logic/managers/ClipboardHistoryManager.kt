package com.example.mantiskeyboard.logic.managers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.graphics.scale
import androidx.datastore.preferences.core.edit
import com.example.mantiskeyboard.data.repository.ThemeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

@Serializable
data class ClipboardItem(
    val text: String = "",
    val imageUri: String? = null,
    val mimeType: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val isPinned: Boolean = false,
    val sourceUri: String? = null,
    val mediaStoreId: Long? = null,
) {
    val isImage: Boolean get() = !imageUri.isNullOrEmpty()
}

object ClipboardHistoryManager {
    private const val MAX_ITEM_TEXT_LENGTH = 8_000
    private const val MAX_HISTORY_ITEMS = 50

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    private var historyCache: Pair<String, List<ClipboardItem>>? = null

    private fun decodeHistoryCached(jsonString: String?): List<ClipboardItem> {
        if (jsonString.isNullOrEmpty()) return emptyList()
        historyCache?.let { (cachedJson, cachedList) ->
            if (cachedJson == jsonString) return cachedList
        }
        return try {
            val decoded = json.decodeFromString<List<ClipboardItem>>(jsonString)
            historyCache = jsonString to decoded
            decoded
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun sanitizeItemText(text: String): String {
        return if (text.length > MAX_ITEM_TEXT_LENGTH) text.substring(0, MAX_ITEM_TEXT_LENGTH) else text
    }

    suspend fun getHistoryRaw(context: Context): List<ClipboardItem> {
        ThemeUtils.ensureTransientDataMigrated(context)
        val prefs = ThemeUtils.getTransientDataStore(context).data.first()
        return decodeHistoryCached(prefs[ThemeUtils.CLIPBOARD_HISTORY])
    }

    fun getHistoryFlow(context: Context): Flow<List<ClipboardItem>> = flow {
        ThemeUtils.ensureTransientDataMigrated(context)
        val historyJsonFlow = ThemeUtils.getTransientDataStore(context).data
            .map { it[ThemeUtils.CLIPBOARD_HISTORY] }
            .distinctUntilChanged()
        val retentionConfigFlow = ThemeUtils.getDataStore(context).data
            .map { (it[ThemeUtils.CLIPBOARD_AUTO_DELETE] ?: true) to (it[ThemeUtils.CLIPBOARD_EXPIRY_HOURS] ?: "1") }
            .distinctUntilChanged()
        emitAll(
            combine(
                historyJsonFlow,
                retentionConfigFlow
            ) { jsonString, (autoDelete, expiryHoursStr) ->
                if (jsonString == null) return@combine emptyList()
                val fullList = decodeHistoryCached(jsonString)
                if (!autoDelete) {
                    fullList
                } else {
                    val expiryHours = expiryHoursStr.replace(',', '.').toDoubleOrNull() ?: 1.0
                    val expiryMillis = (expiryHours * 3600000).toLong()
                    val now = System.currentTimeMillis()
                    fullList.filter { it.isPinned || (now - it.timestamp) < expiryMillis }
                }
            }
        )
    }

    suspend fun getHistory(context: Context): List<ClipboardItem> = withContext(Dispatchers.IO) {
        getHistoryFlow(context).first()
    }

    suspend fun saveHistory(context: Context, history: List<ClipboardItem>) {
        ThemeUtils.ensureTransientDataMigrated(context)
        ThemeUtils.getTransientDataStore(context).edit { prefs ->
            val jsonString = json.encodeToString(history)
            historyCache = jsonString to history
            prefs[ThemeUtils.CLIPBOARD_HISTORY] = jsonString
        }
    }

    private const val MAX_CACHED_IMAGE_DIM = 1600
    private const val MAX_RAW_CLIP_IMAGE_BYTES = 16L * 1024L * 1024L

    fun saveImageToCache(context: Context, sourceUri: Uri, mimeType: String): Uri? {
        var destFile: File? = null
        return try {
            val imagesDir = File(context.filesDir, "clipboard_images")
            if (!imagesDir.exists()) imagesDir.mkdirs()

            val lowerMime = mimeType.lowercase()
            val isGif = lowerMime == "image/gif"
            val ext = when (lowerMime) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                else -> "jpg"
            }
            val fileName = "clip_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.$ext"
            val targetFile = File(imagesDir, fileName)
            destFile = targetFile

            var handled = false
            if (!isGif) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(sourceUri)?.use { input ->
                    BitmapFactory.decodeStream(input, null, bounds)
                }
                val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                if (maxDim > MAX_CACHED_IMAGE_DIM) {
                    var sampleSize = 1
                    while (maxDim / (sampleSize * 2) >= MAX_CACHED_IMAGE_DIM) {
                        sampleSize *= 2
                    }
                    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                    val decoded = context.contentResolver.openInputStream(sourceUri)?.use { input ->
                        BitmapFactory.decodeStream(input, null, decodeOpts)
                    }
                    if (decoded != null) {
                        val decodedMax = maxOf(decoded.width, decoded.height)
                        val finalBmp = if (decodedMax > MAX_CACHED_IMAGE_DIM) {
                            val ratio = MAX_CACHED_IMAGE_DIM.toFloat() / decodedMax.toFloat()
                            val w = (decoded.width * ratio).toInt().coerceAtLeast(1)
                            val h = (decoded.height * ratio).toInt().coerceAtLeast(1)
                            decoded.scale(w, h, true).also {
                                if (it !== decoded) decoded.recycle()
                            }
                        } else {
                            decoded
                        }
                        try {
                            val format = when (lowerMime) {
                                "image/png" -> Bitmap.CompressFormat.PNG
                                "image/webp" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    Bitmap.CompressFormat.WEBP_LOSSY
                                } else {
                                    @Suppress("DEPRECATION")
                                    Bitmap.CompressFormat.WEBP
                                }
                                else -> Bitmap.CompressFormat.JPEG
                            }
                            FileOutputStream(targetFile).use { output ->
                                finalBmp.compress(format, 90, output)
                            }
                            handled = true
                        } finally {
                            finalBmp.recycle()
                        }
                    }
                }
            }

            if (!handled) {
                var bytesCopied = 0L
                var exceededLimit = false
                context.contentResolver.openInputStream(sourceUri)?.use { input ->
                    FileOutputStream(targetFile).use { output ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            bytesCopied += read
                            if (bytesCopied > MAX_RAW_CLIP_IMAGE_BYTES) {
                                exceededLimit = true
                                break
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
                if (exceededLimit || bytesCopied <= 0L) {
                    targetFile.delete()
                    return null
                }
            }

            if (!targetFile.exists() || targetFile.length() <= 0L) {
                targetFile.delete()
                return null
            }

            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                targetFile
            )
        } catch (e: Exception) {
            destFile?.delete()
            android.util.Log.e("ClipboardHistory", "Error saving image to cache from $sourceUri", e)
            null
        }
    }

    suspend fun addItem(
        context: Context,
        text: String,
        timestamp: Long = System.currentTimeMillis(),
        fromUserCopy: Boolean = true
    ) {
        if (text.isBlank()) return
        val cappedText = sanitizeItemText(text)
        ThemeUtils.ensureTransientDataMigrated(context)
        val settingsPrefs = ThemeUtils.getDataStore(context).data.first()
        val autoDelete = settingsPrefs[ThemeUtils.CLIPBOARD_AUTO_DELETE] ?: true
        val expiryHoursStr = settingsPrefs[ThemeUtils.CLIPBOARD_EXPIRY_HOURS] ?: "1"
        val expiryMillis = ((expiryHoursStr.replace(',', '.').toDoubleOrNull() ?: 1.0) * 3600000).toLong()
        val filesToDelete = mutableListOf<String>()
        val now = System.currentTimeMillis()

        ThemeUtils.getTransientDataStore(context).edit { prefs ->
            val currentHistory = decodeHistoryCached(prefs[ThemeUtils.CLIPBOARD_HISTORY]).toMutableList()
            val trimmedNew = cappedText.trim()
            val existingIndex = currentHistory.indexOfFirst { !it.isImage && it.text.trim() == trimmedNew }
            val shouldInsert = existingIndex != 0 && (existingIndex == -1 || fromUserCopy)

            if (shouldInsert) {
                val wasPinned = if (existingIndex != -1) currentHistory[existingIndex].isPinned else false
                if (existingIndex != -1) {
                    currentHistory.removeAt(existingIndex)
                }
                currentHistory.add(0, ClipboardItem(text = cappedText, isPinned = wasPinned, timestamp = timestamp))
            }

            val cleaned = pruneAndDeduplicate(currentHistory, autoDelete, expiryMillis, now, filesToDelete)
            if (shouldInsert || cleaned.size != currentHistory.size) {
                val encoded = json.encodeToString(cleaned)
                historyCache = encoded to cleaned
                prefs[ThemeUtils.CLIPBOARD_HISTORY] = encoded
            }
        }
        filesToDelete.forEach { deleteLocalImageFile(context, it) }
    }

    suspend fun addImageItem(
        context: Context,
        imageUri: Uri,
        mimeType: String,
        caption: String = "",
        sourceUri: Uri? = null,
        mediaStoreId: Long? = null
    ): Boolean {
        val uriString = imageUri.toString()
        val srcString = sourceUri?.toString()
        val now = System.currentTimeMillis()
        var added = false
        var shouldDeleteRejectedUri = false
        ThemeUtils.ensureTransientDataMigrated(context)
        val settingsPrefs = ThemeUtils.getDataStore(context).data.first()
        val autoDelete = settingsPrefs[ThemeUtils.CLIPBOARD_AUTO_DELETE] ?: true
        val expiryHoursStr = settingsPrefs[ThemeUtils.CLIPBOARD_EXPIRY_HOURS] ?: "1"
        val expiryMillis = ((expiryHoursStr.replace(',', '.').toDoubleOrNull() ?: 1.0) * 3600000).toLong()
        val filesToDelete = mutableListOf<String>()

        ThemeUtils.getTransientDataStore(context).edit { prefs ->
            val currentHistory = decodeHistoryCached(prefs[ThemeUtils.CLIPBOARD_HISTORY]).toMutableList()

            val first = currentHistory.firstOrNull()
            val isSameTop = first != null && first.isImage && (
                first.imageUri == uriString ||
                    (srcString != null && first.sourceUri == srcString) ||
                    (mediaStoreId != null && mediaStoreId != 0L && first.mediaStoreId == mediaStoreId) ||
                    ((now - first.timestamp) < 5000L && first.text == caption && caption == "Captura de pantalla")
                )

            if (!isSameTop) {
                val existingIndex = currentHistory.indexOfFirst {
                    it.isImage && (
                        it.imageUri == uriString ||
                            (srcString != null && it.sourceUri == srcString) ||
                            (mediaStoreId != null && mediaStoreId != 0L && it.mediaStoreId == mediaStoreId)
                        )
                }
                val wasPinned = if (existingIndex != -1) currentHistory[existingIndex].isPinned else false

                if (existingIndex != -1) {
                    val oldItem = currentHistory.removeAt(existingIndex)
                    if (oldItem.imageUri != uriString && !oldItem.imageUri.isNullOrEmpty()) {
                        filesToDelete.add(oldItem.imageUri)
                    }
                }

                val newItem = ClipboardItem(
                    text = caption,
                    imageUri = uriString,
                    mimeType = mimeType,
                    timestamp = now,
                    isPinned = wasPinned,
                    sourceUri = srcString,
                    mediaStoreId = mediaStoreId
                )
                currentHistory.add(0, newItem)
                added = true
            } else if (first.imageUri != uriString) {
                // El archivo recién copiado a caché fue rechazado como duplicado: eliminarlo para evitar huérfanos
                shouldDeleteRejectedUri = true
            }

            val cleaned = pruneAndDeduplicate(currentHistory, autoDelete, expiryMillis, now, filesToDelete)
            if (added || cleaned.size != currentHistory.size) {
                val encoded = json.encodeToString(cleaned)
                historyCache = encoded to cleaned
                prefs[ThemeUtils.CLIPBOARD_HISTORY] = encoded
            }
        }
        if (shouldDeleteRejectedUri) {
            filesToDelete.add(uriString)
        }
        filesToDelete.forEach { deleteLocalImageFile(context, it) }
        return added
    }

    suspend fun isRecentScreenshotCached(
        context: Context,
        sourceUri: Uri? = null,
        mediaStoreId: Long? = null
    ): Boolean {
        ThemeUtils.ensureTransientDataMigrated(context)
        val prefs = ThemeUtils.getTransientDataStore(context).data.first()
        val rawJson = prefs[ThemeUtils.CLIPBOARD_HISTORY] ?: return false
        val srcString = sourceUri?.toString()
        val now = System.currentTimeMillis()
        val list = decodeHistoryCached(rawJson)
        return list.any {
            it.isImage && (
                (mediaStoreId != null && mediaStoreId != 0L && it.mediaStoreId == mediaStoreId) ||
                (srcString != null && (it.sourceUri == srcString || it.imageUri == srcString)) ||
                ((now - it.timestamp) < 5000L && it.text == "Captura de pantalla")
            )
        }
    }

    suspend fun deleteItem(context: Context, item: ClipboardItem) {
        ThemeUtils.ensureTransientDataMigrated(context)
        var imageStillReferenced = false
        ThemeUtils.getTransientDataStore(context).edit { prefs ->
            val jsonString = prefs[ThemeUtils.CLIPBOARD_HISTORY] ?: return@edit
            try {
                val currentHistory = decodeHistoryCached(jsonString).toMutableList()
                currentHistory.removeAll { 
                    (it.text == item.text) && (it.timestamp == item.timestamp) && (it.imageUri == item.imageUri) 
                }
                imageStillReferenced = !item.imageUri.isNullOrEmpty() && currentHistory.any { it.imageUri == item.imageUri }
                val encoded = json.encodeToString(currentHistory)
                historyCache = encoded to currentHistory
                prefs[ThemeUtils.CLIPBOARD_HISTORY] = encoded
            } catch (_: Exception) {}
        }

        if (!item.imageUri.isNullOrEmpty() && !imageStillReferenced) {
            deleteLocalImageFile(context, item.imageUri)
        }
    }

    suspend fun togglePin(context: Context, item: ClipboardItem) {
        ThemeUtils.ensureTransientDataMigrated(context)
        ThemeUtils.getTransientDataStore(context).edit { prefs ->
            val jsonString = prefs[ThemeUtils.CLIPBOARD_HISTORY] ?: return@edit
            try {
                val currentHistory = decodeHistoryCached(jsonString)
                val updated = currentHistory.map {
                    if ((it.text == item.text) && (it.timestamp == item.timestamp) && (it.imageUri == item.imageUri)) {
                        it.copy(isPinned = !it.isPinned)
                    } else it
                }
                val encoded = json.encodeToString(updated)
                historyCache = encoded to updated
                prefs[ThemeUtils.CLIPBOARD_HISTORY] = encoded
            } catch (_: Exception) {}
        }
    }

    suspend fun updateItem(context: Context, oldItem: ClipboardItem, newText: String) {
        val cappedText = sanitizeItemText(newText)
        ThemeUtils.ensureTransientDataMigrated(context)
        ThemeUtils.getTransientDataStore(context).edit { prefs ->
            val jsonString = prefs[ThemeUtils.CLIPBOARD_HISTORY] ?: return@edit
            try {
                val currentHistory = decodeHistoryCached(jsonString).toMutableList()
                val index = currentHistory.indexOfFirst { 
                    (it.text == oldItem.text) && (it.timestamp == oldItem.timestamp) && (it.imageUri == oldItem.imageUri) 
                }
                if (index != -1) {
                    currentHistory[index] = currentHistory[index].copy(text = cappedText)
                    val encoded = json.encodeToString(currentHistory)
                    historyCache = encoded to currentHistory
                    prefs[ThemeUtils.CLIPBOARD_HISTORY] = encoded
                }
            } catch (_: Exception) {}
        }
    }

    private fun deleteLocalImageFile(context: Context, imageUriString: String) {
        try {
            val uri = Uri.parse(imageUriString)
            // Eliminar exclusivamente archivos propios dentro del FileProvider privado de la app
            if (uri.authority == "${context.packageName}.fileprovider") {
                val fileName = uri.lastPathSegment
                if (!fileName.isNullOrEmpty() && !fileName.contains("..")) {
                    File(File(context.filesDir, "clipboard_images"), fileName).delete()
                }
            }
        } catch (_: Exception) {}
    }

    private fun pruneAndDeduplicate(
        currentHistory: List<ClipboardItem>,
        autoDelete: Boolean,
        expiryMillis: Long,
        now: Long,
        filesToDelete: MutableList<String>
    ): List<ClipboardItem> {
        val candidateDeletes = mutableListOf<String>()
        val nonExpired = if (autoDelete) {
            val (expired, remaining) = currentHistory.partition {
                !it.isPinned && (now - it.timestamp) >= expiryMillis
            }
            expired.mapNotNull { it.imageUri }.forEach { candidateDeletes.add(it) }
            remaining
        } else {
            currentHistory
        }

        val deduplicated = mutableListOf<ClipboardItem>()
        val seenImageUris = mutableSetOf<String>()
        val seenMediaIds = mutableSetOf<Long>()
        val seenSourceUris = mutableSetOf<String>()
        val seenTexts = mutableSetOf<String>()

        for (item in nonExpired) {
            if (item.isImage) {
                val imgUri = item.imageUri
                val srcUri = item.sourceUri
                val mediaId = item.mediaStoreId

                val isDup = (imgUri != null && !seenImageUris.add(imgUri)) ||
                    (mediaId != null && mediaId != 0L && !seenMediaIds.add(mediaId)) ||
                    (srcUri != null && !seenSourceUris.add(srcUri))

                if (isDup) {
                    if (!imgUri.isNullOrEmpty()) {
                        candidateDeletes.add(imgUri)
                    }
                } else {
                    deduplicated.add(item)
                }
            } else {
                val trimmed = item.text.trim()
                if (trimmed.isNotEmpty() && seenTexts.add(trimmed)) {
                    deduplicated.add(item)
                } else if (trimmed.isEmpty()) {
                    deduplicated.add(item)
                }
            }
        }

        val finalList = if (deduplicated.size > MAX_HISTORY_ITEMS) {
            // Preservar ítems fijados (isPinned) al recortar el historial: descartar primero los no fijados más antiguos
            var toRemoveCount = deduplicated.size - MAX_HISTORY_ITEMS
            val keepFlags = BooleanArray(deduplicated.size) { true }
            for (i in deduplicated.lastIndex downTo 0) {
                if (toRemoveCount <= 0) break
                if (!deduplicated[i].isPinned) {
                    keepFlags[i] = false
                    deduplicated[i].imageUri?.takeIf { it.isNotEmpty() }?.let { candidateDeletes.add(it) }
                    toRemoveCount--
                }
            }
            for (i in deduplicated.lastIndex downTo 0) {
                if (toRemoveCount <= 0) break
                if (keepFlags[i]) {
                    keepFlags[i] = false
                    deduplicated[i].imageUri?.takeIf { it.isNotEmpty() }?.let { candidateDeletes.add(it) }
                    toRemoveCount--
                }
            }
            deduplicated.filterIndexed { idx, _ -> keepFlags[idx] }
        } else {
            deduplicated
        }

        // Nunca borrar un archivo que todavía está referenciado por un ítem conservado
        val keptUris = finalList.mapNotNull { it.imageUri }.toHashSet()
        for (uri in candidateDeletes) {
            if (uri !in keptUris) {
                filesToDelete.add(uri)
            }
        }
        return finalList
    }

    suspend fun cleanUpExpiredItems(context: Context): Boolean {
        ThemeUtils.ensureTransientDataMigrated(context)
        val settingsPrefs = ThemeUtils.getDataStore(context).data.first()
        val autoDelete = settingsPrefs[ThemeUtils.CLIPBOARD_AUTO_DELETE] ?: true
        val expiryHoursStr = settingsPrefs[ThemeUtils.CLIPBOARD_EXPIRY_HOURS] ?: "1"
        val expiryHours = expiryHoursStr.replace(',', '.').toDoubleOrNull() ?: 1.0
        val expiryMillis = (expiryHours * 3600000).toLong()
        val now = System.currentTimeMillis()
        val filesToDelete = mutableListOf<String>()
        var keptFileNames = emptySet<String>()
        var prunedAny = false

        ThemeUtils.getTransientDataStore(context).edit { prefs ->
            val jsonString = prefs[ThemeUtils.CLIPBOARD_HISTORY] ?: return@edit
            try {
                val currentHistory = decodeHistoryCached(jsonString)
                val cleaned = pruneAndDeduplicate(currentHistory, autoDelete, expiryMillis, now, filesToDelete)
                keptFileNames = cleaned.mapNotNull { item ->
                    item.imageUri?.let { Uri.parse(it).lastPathSegment }
                }.toHashSet()
                if (cleaned.size != currentHistory.size) {
                    val encoded = json.encodeToString(cleaned)
                    historyCache = encoded to cleaned
                    prefs[ThemeUtils.CLIPBOARD_HISTORY] = encoded
                    prunedAny = true
                }
            } catch (_: Exception) {}
        }

        filesToDelete.forEach { uriStr ->
            deleteLocalImageFile(context, uriStr)
        }

        // Barrer archivos huérfanos en clipboard_images/ (>10s de antigüedad) no referenciados en DataStore
        try {
            val imagesDir = File(context.filesDir, "clipboard_images")
            if (imagesDir.exists() && imagesDir.isDirectory) {
                val cutoffMs = now - 10_000L
                imagesDir.listFiles()?.forEach { file ->
                    if (file.isFile && file.name !in keptFileNames && file.lastModified() < cutoffMs) {
                        file.delete()
                    }
                }
            }
        } catch (_: Exception) {}

        return prunedAny
    }
}
