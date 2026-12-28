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
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun getHistoryRaw(context: Context): List<ClipboardItem> {
        ThemeUtils.ensureTransientDataMigrated(context)
        val prefs = ThemeUtils.getTransientDataStore(context).data.first()
        val jsonString = prefs[ThemeUtils.CLIPBOARD_HISTORY] ?: return emptyList()
        return try {
            json.decodeFromString<List<ClipboardItem>>(jsonString)
        } catch (_: Exception) {
            emptyList()
        }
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
                try {
                    val fullList = json.decodeFromString<List<ClipboardItem>>(jsonString)
                    if (!autoDelete) {
                        fullList
                    } else {
                        val expiryHours = expiryHoursStr.replace(',', '.').toDoubleOrNull() ?: 1.0
                        val expiryMillis = (expiryHours * 3600000).toLong()
                        val now = System.currentTimeMillis()

                        fullList.filter { it.isPinned || (now - it.timestamp) < expiryMillis }
                    }
                } catch (_: Exception) {
                    emptyList()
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
            prefs[ThemeUtils.CLIPBOARD_HISTORY] = jsonString
        }
    }

    private const val MAX_CACHED_IMAGE_DIM = 1600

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
                val bytesCopied = context.contentResolver.openInputStream(sourceUri)?.use { input ->
                    FileOutputStream(targetFile).use { output ->
                        input.copyTo(output)
                    }
                } ?: 0L
                if (bytesCopied <= 0L) {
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
        ThemeUtils.ensureTransientDataMigrated(context)
        val settingsPrefs = ThemeUtils.getDataStore(context).data.first()
        val autoDelete = settingsPrefs[ThemeUtils.CLIPBOARD_AUTO_DELETE] ?: true
        val expiryHoursStr = settingsPrefs[ThemeUtils.CLIPBOARD_EXPIRY_HOURS] ?: "1"
        val expiryMillis = ((expiryHoursStr.replace(',', '.').toDoubleOrNull() ?: 1.0) * 3600000).toLong()
        val filesToDelete = mutableListOf<String>()
        val now = System.currentTimeMillis()

        ThemeUtils.getTransientDataStore(context).edit { prefs ->
            val jsonString = prefs[ThemeUtils.CLIPBOARD_HISTORY]
            val currentHistory = if (!jsonString.isNullOrEmpty()) {
                try {
                    json.decodeFromString<List<ClipboardItem>>(jsonString).toMutableList()
                } catch (_: Exception) {
                    mutableListOf()
                }
            } else {
                mutableListOf()
            }

            val existingIndex = currentHistory.indexOfFirst { !it.isImage && it.text == text }
            val shouldInsert = existingIndex != 0 && (existingIndex == -1 || fromUserCopy)

            if (shouldInsert) {
                val wasPinned = if (existingIndex != -1) currentHistory[existingIndex].isPinned else false
                if (existingIndex != -1) {
                    currentHistory.removeAt(existingIndex)
                }
                currentHistory.add(0, ClipboardItem(text = text, isPinned = wasPinned, timestamp = timestamp))
            }

            val cleaned = pruneAndDeduplicate(currentHistory, autoDelete, expiryMillis, now, filesToDelete)
            if (shouldInsert || cleaned.size != currentHistory.size) {
                prefs[ThemeUtils.CLIPBOARD_HISTORY] = json.encodeToString(cleaned)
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
        ThemeUtils.ensureTransientDataMigrated(context)
        val settingsPrefs = ThemeUtils.getDataStore(context).data.first()
        val autoDelete = settingsPrefs[ThemeUtils.CLIPBOARD_AUTO_DELETE] ?: true
        val expiryHoursStr = settingsPrefs[ThemeUtils.CLIPBOARD_EXPIRY_HOURS] ?: "1"
        val expiryMillis = ((expiryHoursStr.replace(',', '.').toDoubleOrNull() ?: 1.0) * 3600000).toLong()
        val filesToDelete = mutableListOf<String>()

        ThemeUtils.getTransientDataStore(context).edit { prefs ->
            val jsonString = prefs[ThemeUtils.CLIPBOARD_HISTORY]
            val currentHistory = if (!jsonString.isNullOrEmpty()) {
                try {
                    json.decodeFromString<List<ClipboardItem>>(jsonString).toMutableList()
                } catch (_: Exception) {
                    mutableListOf()
                }
            } else {
                mutableListOf()
            }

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
            }

            val cleaned = pruneAndDeduplicate(currentHistory, autoDelete, expiryMillis, now, filesToDelete)
            if (added || cleaned.size != currentHistory.size) {
                prefs[ThemeUtils.CLIPBOARD_HISTORY] = json.encodeToString(cleaned)
            }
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
        val jsonString = prefs[ThemeUtils.CLIPBOARD_HISTORY] ?: return false
        val srcString = sourceUri?.toString()
        val now = System.currentTimeMillis()
        return try {
            val list = json.decodeFromString<List<ClipboardItem>>(jsonString)
            list.any {
                it.isImage && (
                    (mediaStoreId != null && mediaStoreId != 0L && it.mediaStoreId == mediaStoreId) ||
                    (srcString != null && (it.sourceUri == srcString || it.imageUri == srcString)) ||
                    ((now - it.timestamp) < 5000L && it.text == "Captura de pantalla")
                )
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun deleteItem(context: Context, item: ClipboardItem) {
        ThemeUtils.ensureTransientDataMigrated(context)
        ThemeUtils.getTransientDataStore(context).edit { prefs ->
            val jsonString = prefs[ThemeUtils.CLIPBOARD_HISTORY] ?: return@edit
            try {
                val currentHistory = json.decodeFromString<List<ClipboardItem>>(jsonString).toMutableList()
                currentHistory.removeAll { 
                    (it.text == item.text) && (it.timestamp == item.timestamp) && (it.imageUri == item.imageUri) 
                }
                prefs[ThemeUtils.CLIPBOARD_HISTORY] = json.encodeToString(currentHistory)
            } catch (_: Exception) {}
        }

        if (!item.imageUri.isNullOrEmpty()) {
            deleteLocalImageFile(context, item.imageUri)
        }
    }

    suspend fun togglePin(context: Context, item: ClipboardItem) {
        ThemeUtils.ensureTransientDataMigrated(context)
        ThemeUtils.getTransientDataStore(context).edit { prefs ->
            val jsonString = prefs[ThemeUtils.CLIPBOARD_HISTORY] ?: return@edit
            try {
                val currentHistory = json.decodeFromString<List<ClipboardItem>>(jsonString)
                val updated = currentHistory.map {
                    if ((it.text == item.text) && (it.timestamp == item.timestamp) && (it.imageUri == item.imageUri)) {
                        it.copy(isPinned = !it.isPinned)
                    } else it
                }
                prefs[ThemeUtils.CLIPBOARD_HISTORY] = json.encodeToString(updated)
            } catch (_: Exception) {}
        }
    }

    suspend fun updateItem(context: Context, oldItem: ClipboardItem, newText: String) {
        ThemeUtils.ensureTransientDataMigrated(context)
        ThemeUtils.getTransientDataStore(context).edit { prefs ->
            val jsonString = prefs[ThemeUtils.CLIPBOARD_HISTORY] ?: return@edit
            try {
                val currentHistory = json.decodeFromString<List<ClipboardItem>>(jsonString).toMutableList()
                val index = currentHistory.indexOfFirst { 
                    (it.text == oldItem.text) && (it.timestamp == oldItem.timestamp) && (it.imageUri == oldItem.imageUri) 
                }
                if (index != -1) {
                    currentHistory[index] = currentHistory[index].copy(text = newText)
                    prefs[ThemeUtils.CLIPBOARD_HISTORY] = json.encodeToString(currentHistory)
                }
            } catch (_: Exception) {}
        }
    }

    private fun deleteLocalImageFile(context: Context, imageUriString: String) {
        try {
            val uri = Uri.parse(imageUriString)
            if (uri.authority == "${context.packageName}.fileprovider") {
                val fileName = uri.lastPathSegment
                if (!fileName.isNullOrEmpty()) {
                    File(File(context.filesDir, "clipboard_images"), fileName).delete()
                }
            }
            if (uri.scheme == "content") {
                context.contentResolver.delete(uri, null, null)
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
        val nonExpired = if (autoDelete) {
            val (expired, remaining) = currentHistory.partition {
                !it.isPinned && (now - it.timestamp) >= expiryMillis
            }
            expired.mapNotNull { it.imageUri }.forEach { filesToDelete.add(it) }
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
                        filesToDelete.add(imgUri)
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

        if (deduplicated.size > 50) {
            for (i in 50 until deduplicated.size) {
                val evictedUri = deduplicated[i].imageUri
                if (!evictedUri.isNullOrEmpty()) {
                    filesToDelete.add(evictedUri)
                }
            }
            return deduplicated.subList(0, 50).toList()
        }
        return deduplicated
    }

    suspend fun cleanUpExpiredItems(context: Context) {
        ThemeUtils.ensureTransientDataMigrated(context)
        val settingsPrefs = ThemeUtils.getDataStore(context).data.first()
        val autoDelete = settingsPrefs[ThemeUtils.CLIPBOARD_AUTO_DELETE] ?: true
        val expiryHoursStr = settingsPrefs[ThemeUtils.CLIPBOARD_EXPIRY_HOURS] ?: "1"
        val expiryHours = expiryHoursStr.replace(',', '.').toDoubleOrNull() ?: 1.0
        val expiryMillis = (expiryHours * 3600000).toLong()
        val now = System.currentTimeMillis()
        val filesToDelete = mutableListOf<String>()

        ThemeUtils.getTransientDataStore(context).edit { prefs ->
            val jsonString = prefs[ThemeUtils.CLIPBOARD_HISTORY] ?: return@edit
            try {
                val currentHistory = json.decodeFromString<List<ClipboardItem>>(jsonString)
                val cleaned = pruneAndDeduplicate(currentHistory, autoDelete, expiryMillis, now, filesToDelete)
                if (cleaned.size != currentHistory.size) {
                    prefs[ThemeUtils.CLIPBOARD_HISTORY] = json.encodeToString(cleaned)
                }
            } catch (_: Exception) {}
        }

        filesToDelete.forEach { uriStr ->
            deleteLocalImageFile(context, uriStr)
        }
    }
}
