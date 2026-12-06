package com.example.mantiskeyboard

import android.content.ClipDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import androidx.test.core.app.ApplicationProvider
import com.example.mantiskeyboard.logic.managers.ClipboardItem
import com.example.mantiskeyboard.service.KeyboardService
import com.example.mantiskeyboard.ui.keyboard.panels.ClipboardThumbnailCache
import com.example.mantiskeyboard.ui.keyboard.panels.loadOrDecodeClipboardThumbnail
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class ClipboardSuggestionDismissAndThumbnailTest {

    @After
    fun tearDown() {
        ClipboardThumbnailCache.clear()
    }

    @Test
    fun dismissClipboardSuggestion_dispatchesAction_withoutRemovingHistory() {
        val viewModel = KeyboardViewModel()
        val textItem = ClipboardItem(text = "Texto copiado", timestamp = 1000L)
        val screenshotItem = ClipboardItem(
            text = "Captura de pantalla",
            imageUri = "content://dev.cozu0628.mantiskeyboard.fileprovider/clipboard/shot.png",
            mimeType = "image/png",
            timestamp = 2000L
        )
        viewModel.updateClipboardHistory(listOf(screenshotItem, textItem))

        val dispatched = mutableListOf<KeyboardViewModel.Action>()
        viewModel.onActionRequested = { dispatched.add(it) }

        viewModel.dismissClipboardSuggestion(screenshotItem)

        val action = dispatched.filterIsInstance<KeyboardViewModel.Action.DismissClipboardSuggestion>().single()
        assertEquals(screenshotItem, action.item)
        assertEquals(listOf(screenshotItem, textItem), viewModel.clipboardHistory.value)
    }

    @Test
    fun resolveClipboardSuggestionPayload_suppressesDismissedTextImageAndScreenshot_untilNewClipArrives() {
        val now = 1_000_000L

        // 1. Texto copiado -> visible y luego ocultado tras omitir
        val textItem = ClipboardItem(text = "  Hola mundo  ", timestamp = now - 5_000L)
        assertEquals(
            "CLIPBOARD:${textItem.timestamp}#Hola mundo",
            KeyboardService.resolveClipboardSuggestionPayload(
                topHistoryItem = textItem,
                lastUsedOrDismissedIdentifier = null,
                now = now,
                copiedImageLabel = "Imagen copiada",
                screenshotLabel = "Captura de pantalla"
            )
        )
        assertNull(
            KeyboardService.resolveClipboardSuggestionPayload(
                topHistoryItem = textItem,
                lastUsedOrDismissedIdentifier = "Hola mundo",
                now = now,
                copiedImageLabel = "Imagen copiada",
                screenshotLabel = "Captura de pantalla"
            )
        )

        // 2. Imagen copiada sin texto -> etiqueta localizada y ocultable por imageUri
        val imageUri = "content://example.fileprovider/clip_1.png"
        val imageItem = ClipboardItem(
            text = "",
            imageUri = imageUri,
            mimeType = "image/png",
            timestamp = now - 2_000L
        )
        assertEquals(
            "CLIPBOARD:${imageItem.timestamp}#Copied image",
            KeyboardService.resolveClipboardSuggestionPayload(
                topHistoryItem = imageItem,
                lastUsedOrDismissedIdentifier = "Hola mundo",
                now = now,
                copiedImageLabel = "Copied image",
                screenshotLabel = "Screenshot"
            )
        )
        assertNull(
            KeyboardService.resolveClipboardSuggestionPayload(
                topHistoryItem = imageItem,
                lastUsedOrDismissedIdentifier = imageUri,
                now = now,
                copiedImageLabel = "Copied image",
                screenshotLabel = "Screenshot"
            )
        )

        // 3. Captura de pantalla -> etiqueta localizada y ocultable por imageUri
        val shotUri = "content://example.fileprovider/shot_1.png"
        val screenshotItem = ClipboardItem(
            text = "Captura de pantalla",
            imageUri = shotUri,
            mimeType = "image/png",
            timestamp = now - 1_000L
        )
        assertEquals(
            "CLIPBOARD:${screenshotItem.timestamp}#Screenshot",
            KeyboardService.resolveClipboardSuggestionPayload(
                topHistoryItem = screenshotItem,
                lastUsedOrDismissedIdentifier = imageUri,
                now = now,
                copiedImageLabel = "Copied image",
                screenshotLabel = "Screenshot"
            )
        )
        assertNull(
            KeyboardService.resolveClipboardSuggestionPayload(
                topHistoryItem = screenshotItem,
                lastUsedOrDismissedIdentifier = shotUri,
                now = now,
                copiedImageLabel = "Copied image",
                screenshotLabel = "Screenshot"
            )
        )

        // 4. Expirado (> 15 min) no se sugiere
        val expiredItem = ClipboardItem(text = "Antiguo", timestamp = now - 16 * 60 * 1000L)
        assertNull(
            KeyboardService.resolveClipboardSuggestionPayload(
                topHistoryItem = expiredItem,
                lastUsedOrDismissedIdentifier = null,
                now = now,
                copiedImageLabel = "Imagen copiada",
                screenshotLabel = "Captura de pantalla"
            )
        )
    }

    @Test
    fun loadOrDecodeClipboardThumbnail_cachesChipPreviewSeparatelyFromPanelThumbnail() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempFile = File.createTempFile("mantis_clip_preview", ".png", context.cacheDir)
        try {
            val sourceBitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.CYAN)
            }
            FileOutputStream(tempFile).use { out ->
                assertTrue(sourceBitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            }
            sourceBitmap.recycle()

            val uriString = Uri.fromFile(tempFile).toString()
            val chipBitmap = loadOrDecodeClipboardThumbnail(
                context = context,
                imageUriString = uriString,
                targetMaxDim = 96,
                cacheKeyPrefix = "chip:",
                bitmapConfig = Bitmap.Config.ARGB_8888,
                minSampleSize = 1
            )

            assertNotNull(chipBitmap)
            assertNotNull(ClipboardThumbnailCache.get("chip:$uriString"))
            assertNull(ClipboardThumbnailCache.get(uriString))
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun loadOrDecodeClipboardThumbnail_returnsNullForMissingUri() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val missingUri = Uri.fromFile(File(context.cacheDir, "does_not_exist_12345.png")).toString()
        val decoded = loadOrDecodeClipboardThumbnail(
            context = context,
            imageUriString = missingUri,
            targetMaxDim = 96,
            cacheKeyPrefix = "chip:",
            bitmapConfig = Bitmap.Config.ARGB_8888,
            minSampleSize = 1
        )
        assertNull(decoded)
    }

    @Test
    fun isClipSensitive_detectsSensitiveFlagSafely() {
        assertEquals(false, KeyboardService.isClipSensitive(null))

        val plainDescription = ClipDescription("plain", arrayOf("text/plain"))
        assertEquals(false, KeyboardService.isClipSensitive(plainDescription))

        val sensitiveKey = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ClipDescription.EXTRA_IS_SENSITIVE
        } else {
            "android.content.extra.IS_SENSITIVE"
        }

        val nonSensitiveDesc = ClipDescription("non-sensitive", arrayOf("text/plain")).apply {
            extras = PersistableBundle().apply { putBoolean(sensitiveKey, false) }
        }
        assertEquals(false, KeyboardService.isClipSensitive(nonSensitiveDesc))

        val sensitiveDesc = ClipDescription("password", arrayOf("text/plain")).apply {
            extras = PersistableBundle().apply { putBoolean(sensitiveKey, true) }
        }
        assertEquals(true, KeyboardService.isClipSensitive(sensitiveDesc))
    }
}
