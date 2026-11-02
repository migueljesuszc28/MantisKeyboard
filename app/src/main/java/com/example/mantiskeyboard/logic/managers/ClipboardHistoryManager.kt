package com.example.mantiskeyboard.logic.managers

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.datastore.preferences.core.edit
import com.example.mantiskeyboard.data.repository.ThemeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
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
        val prefs = ThemeUtils.getDataStore(context).data.first()
        val jsonString = prefs[ThemeUtils.CLIPBOARD_HISTORY] ?: return emptyList()
        return try {
            json.decodeFromString<List<ClipboardItem>>(jsonString)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getHistoryFlow(context: Context): Flow<List<ClipboardItem>> {
        return ThemeUtils.getDataStore(context).data.map { prefs ->
            val jsonString = prefs[ThemeUtils.CLIPBOARD_HISTORY] ?: return@map emptyList()
            try {
                val fullList = json.decodeFromString<List<ClipboardItem>>(jsonString)
                val autoDelete = prefs[ThemeUtils.CLIPBOARD_AUTO_DELETE] ?: true
                if (!autoDelete) {
                    fullList
                } else {
                    val expiryHoursStr = prefs[ThemeUtils.CLIPBOARD_EXPIRY_HOURS] ?: "1"
                    val expiryHours = expiryHoursStr.replace(',', '.').toDoubleOrNull() ?: 1.0
                    val expiryMillis = (expiryHours * 3600000).toLong()
                    val now = System.currentTimeMillis()
                    
                    fullList.filter { it.isPinned || (now - it.timestamp) < expiryMillis }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    suspend fun getHistory(context: Context): List<ClipboardItem> = withContext(Dispatchers.IO) {
        getHistoryFlow(context).first()
    }

    suspend fun saveHistory(context: Context, history: List<ClipboardItem>) {
        ThemeUtils.getDataStore(context).edit { prefs ->
            val jsonString = json.encodeToString(history)
            prefs[ThemeUtils.CLIPBOARD_HISTORY] = jsonString
        }
    }

    fun saveImageToCache(context: Context, sourceUri: Uri, mimeType: String): Uri? {
        var destFile: File? = null
        return try {
            val imagesDir = File(context.filesDir, "clipboard_images")
            if (!imagesDir.exists()) imagesDir.mkdirs()

            val ext = when (mimeType.lowercase()) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                else -> "jpg"
            }
            val fileName = "clip_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.$ext"
            val targetFile = File(imagesDir, fileName)
            destFile = targetFile

            val bytesCopied = context.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(targetFile).use { output ->
                    input.copyTo(output)
                }
            } ?: 0L

            if (bytesCopied <= 0L || !targetFile.exists() || targetFile.length() <= 0L) {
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
        ThemeUtils.getDataStore(context).edit { prefs ->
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
            if (existingIndex == 0) {
                return@edit
            }
            if (existingIndex != -1 && !fromUserCopy) {
                return@edit
            }

            val wasPinned = if (existingIndex != -1) currentHistory[existingIndex].isPinned else false

            if (existingIndex != -1) {
                currentHistory.removeAt(existingIndex)
            }
            currentHistory.add(0, ClipboardItem(text = text, isPinned = wasPinned, timestamp = timestamp))

            val limitedHistory = currentHistory.take(50)
            prefs[ThemeUtils.CLIPBOARD_HISTORY] = json.encodeToString(limitedHistory)
        }
        cleanUpExpiredItems(context)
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

        ThemeUtils.getDataStore(context).edit { prefs ->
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
            if (first != null && first.isImage) {
                val isSameTop = first.imageUri == uriString ||
                    (srcString != null && first.sourceUri == srcString) ||
                    (mediaStoreId != null && mediaStoreId != 0L && first.mediaStoreId == mediaStoreId) ||
                    ((now - first.timestamp) < 5000L && first.text == caption && caption == "Captura de pantalla")
                if (isSameTop) {
                    return@edit
                }
            }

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
                    deleteLocalImageFile(context, oldItem.imageUri)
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

            val limitedHistory = currentHistory.take(50)
            prefs[ThemeUtils.CLIPBOARD_HISTORY] = json.encodeToString(limitedHistory)
        }
        cleanUpExpiredItems(context)
        return added
    }

    suspend fun isRecentScreenshotCached(
        context: Context,
        sourceUri: Uri? = null,
        mediaStoreId: Long? = null
    ): Boolean {
        val prefs = ThemeUtils.getDataStore(context).data.first()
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
        ThemeUtils.getDataStore(context).edit { prefs ->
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
        ThemeUtils.getDataStore(context).edit { prefs ->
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
        ThemeUtils.getDataStore(context).edit { prefs ->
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

    suspend fun cleanUpExpiredItems(context: Context) {
        val dataStore = ThemeUtils.getDataStore(context)
        val filesToDelete = mutableListOf<String>()

        dataStore.edit { prefs ->
            val autoDelete = prefs[ThemeUtils.CLIPBOARD_AUTO_DELETE] ?: true
            val expiryHoursStr = prefs[ThemeUtils.CLIPBOARD_EXPIRY_HOURS] ?: "1"
            val expiryHours = expiryHoursStr.replace(',', '.').toDoubleOrNull() ?: 1.0
            val expiryMillis = (expiryHours * 3600000).toLong()

            val now = System.currentTimeMillis()
            val jsonString = prefs[ThemeUtils.CLIPBOARD_HISTORY] ?: return@edit
            try {
                val currentHistory = json.decodeFromString<List<ClipboardItem>>(jsonString)

                val nonExpired = if (autoDelete) {
                    val (expired, remaining) = currentHistory.partition { 
                        !it.isPinned && (now - it.timestamp) >= expiryMillis
                    }
                    expired.mapNotNull { it.imageUri }.forEach { filesToDelete.add(it) }
                    remaining
                } else {
                    currentHistory
                }

                // Desduplicación de capturas e imágenes con el mismo origen o ID, y textos idénticos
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

                if (deduplicated.size != currentHistory.size) {
                    prefs[ThemeUtils.CLIPBOARD_HISTORY] = json.encodeToString(deduplicated.take(50))
                }
            } catch (_: Exception) {}
        }

        filesToDelete.forEach { uriStr ->
            deleteLocalImageFile(context, uriStr)
        }
    }
}
