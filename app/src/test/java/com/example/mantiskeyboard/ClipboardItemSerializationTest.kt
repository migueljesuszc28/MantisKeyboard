package com.example.mantiskeyboard

import com.example.mantiskeyboard.logic.managers.ClipboardItem
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardItemSerializationTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun testSerializationWithNewFields() {
        val item = ClipboardItem(
            text = "Captura de pantalla",
            imageUri = "content://dev.cozu0628.mantiskeyboard.fileprovider/clipboard_images/clip_123.png",
            mimeType = "image/png",
            timestamp = 1700000000000L,
            isPinned = false,
            sourceUri = "content://media/external/images/media/999",
            mediaStoreId = 999L
        )

        val encoded = json.encodeToString(item)
        val decoded = json.decodeFromString<ClipboardItem>(encoded)

        assertEquals("Captura de pantalla", decoded.text)
        assertEquals("content://media/external/images/media/999", decoded.sourceUri)
        assertEquals(999L, decoded.mediaStoreId)
        assertTrue(decoded.isImage)
    }

    @Test
    fun testBackwardCompatibilityWithOldJson() {
        // Formato JSON anterior sin sourceUri ni mediaStoreId
        val oldJson = """{"text":"Texto copiado","timestamp":1699999999000,"isPinned":true}"""

        val decoded = json.decodeFromString<ClipboardItem>(oldJson)
        assertEquals("Texto copiado", decoded.text)
        assertTrue(decoded.isPinned)
        assertNull(decoded.imageUri)
        assertNull(decoded.sourceUri)
        assertNull(decoded.mediaStoreId)
        assertFalse(decoded.isImage)
    }

    @Test
    fun testDeduplicationLogic() {
        val list = listOf(
            ClipboardItem(
                text = "Captura de pantalla",
                imageUri = "content://app/clip_1.png",
                sourceUri = "content://media/999",
                mediaStoreId = 999L,
                timestamp = 2000L
            ),
            ClipboardItem(
                text = "Captura de pantalla",
                imageUri = "content://app/clip_2.png",
                sourceUri = "content://media/999",
                mediaStoreId = 999L,
                timestamp = 1900L
            ),
            ClipboardItem(
                text = "Texto anterior",
                timestamp = 1000L
            )
        )

        val deduplicated = mutableListOf<ClipboardItem>()
        val seenMediaIds = mutableSetOf<Long>()
        val seenSourceUris = mutableSetOf<String>()
        val seenTexts = mutableSetOf<String>()

        for (item in list) {
            if (item.isImage) {
                val mediaId = item.mediaStoreId
                val srcUri = item.sourceUri
                val isDup = (mediaId != null && mediaId != 0L && !seenMediaIds.add(mediaId)) ||
                    (srcUri != null && !seenSourceUris.add(srcUri))
                if (!isDup) {
                    deduplicated.add(item)
                }
            } else {
                if (seenTexts.add(item.text.trim())) {
                    deduplicated.add(item)
                }
            }
        }

        assertEquals(2, deduplicated.size)
        assertEquals("content://app/clip_1.png", deduplicated[0].imageUri)
        assertEquals("Texto anterior", deduplicated[1].text)
    }
}
