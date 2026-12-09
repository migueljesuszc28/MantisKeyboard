package com.example.mantiskeyboard

import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.logic.managers.VoiceRecognitionHelper
import com.example.mantiskeyboard.service.KeyboardService
import com.example.mantiskeyboard.ui.component.MIN_GLASS_RESOLUTION_SCALE
import com.example.mantiskeyboard.ui.component.glassResolutionScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class AuditOptimizationsRegressionTest {

    @Test
    fun voiceRecognition_resolvesBcp47LanguageTagProperly() {
        val esMx = Locale.forLanguageTag("es-MX")
        val enUs = Locale.forLanguageTag("en-US")

        assertEquals("es-MX", VoiceRecognitionHelper.resolveRecognitionLanguageTag("es", defaultLocale = esMx))
        assertEquals("en-US", VoiceRecognitionHelper.resolveRecognitionLanguageTag("en", defaultLocale = esMx))
        assertEquals("es-ES", VoiceRecognitionHelper.resolveRecognitionLanguageTag("es", defaultLocale = enUs))
        assertEquals("es-MX", VoiceRecognitionHelper.resolveRecognitionLanguageTag("es_MX", defaultLocale = enUs))
        assertEquals("en-US", VoiceRecognitionHelper.resolveRecognitionLanguageTag(null, defaultLocale = enUs))
        assertEquals("es-MX", VoiceRecognitionHelper.resolveRecognitionLanguageTag("   ", defaultLocale = esMx))
    }

    @Test
    fun screenshotHeuristic_matchesRealScreenshotsAndRejectsFalsePositives() {
        assertTrue(KeyboardService.isScreenshotMetadata("Screenshot_20261209.png", "Pictures/Screenshots/", "Screenshots"))
        assertTrue(KeyboardService.isScreenshotMetadata("Captura_01.png", "DCIM/", "Camera"))
        assertTrue(KeyboardService.isScreenshotMetadata("IMG_001.png", "Pictures/Screenshots/", "Screenshots"))
        assertTrue(KeyboardService.isScreenshotMetadata("screen_shot_12.png", "", ""))
        assertTrue(KeyboardService.isScreenshotMetadata("pantallazo_app.jpg", "", ""))

        assertFalse(KeyboardService.isScreenshotMetadata("sunscreen_beach.jpg", "DCIM/Camera/", "Camera"))
        assertFalse(KeyboardService.isScreenshotMetadata("green_screen_edit.png", "Download/", "Download"))
        assertFalse(KeyboardService.isScreenshotMetadata("lockscreen_wallpaper.jpg", "Pictures/Wallpapers/", "Wallpapers"))
    }

    @Test
    fun glassResolutionScale_avoidsOffscreenDownscaleForLowBlur() {
        assertEquals(1f, glassResolutionScale(0f), 0.0001f)
        assertEquals(1f, glassResolutionScale(2f), 0.0001f)
        assertEquals(1f, glassResolutionScale(2.5f), 0.0001f)
        assertTrue(glassResolutionScale(5f) in MIN_GLASS_RESOLUTION_SCALE..0.99f)
        assertEquals(MIN_GLASS_RESOLUTION_SCALE, glassResolutionScale(8f), 0.0001f)
        assertEquals(MIN_GLASS_RESOLUTION_SCALE, glassResolutionScale(20f), 0.0001f)
    }

    @Test
    fun themeUtils_cachesLocaleInstances() {
        val es1 = ThemeUtils.getCachedLocale("es")
        val es2 = ThemeUtils.getCachedLocale("es")
        val blank = ThemeUtils.getCachedLocale("")
        assertSame(es1, es2)
        assertSame(es1, blank)
        assertEquals("es", es1.language)
    }
}
