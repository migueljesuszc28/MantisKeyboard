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
        assertEquals(1f, glassResolutionScale(2.5f), 0.0001f)
        assertEquals(1f, glassResolutionScale(4.5f), 0.0001f)
        assertEquals(1f, glassResolutionScale(8f), 0.0001f)
        assertTrue(glassResolutionScale(12f) in MIN_GLASS_RESOLUTION_SCALE..0.99f)
        assertEquals(MIN_GLASS_RESOLUTION_SCALE, glassResolutionScale(16f), 0.0001f)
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

    @Test
    fun keyboardView_areThemeKeysFullyOpaque_detectsArgbAlphaAndKeysOpacity() {
        val opaque = com.example.mantiskeyboard.data.repository.KeyboardTheme(
            id = "custom_opaque",
            keyBackgroundColor = 0xFFFFFFFF.toInt(),
            keyBackgroundPressedColor = 0xFFCCCCCC.toInt(),
            keyBackgroundSpecialColor = 0xFF444444.toInt(),
            keysOpacity = 1.0f
        )
        assertTrue(com.example.mantiskeyboard.ui.keyboard.components.KeyboardView.areThemeKeysFullyOpaque(opaque))

        val argbSemiTransparent = opaque.copy(
            keyBackgroundColor = 0xB4FFFFFF.toInt(), // alpha = 180 (tema auto-generado desde imagen)
            keysOpacity = 1.0f
        )
        assertFalse(com.example.mantiskeyboard.ui.keyboard.components.KeyboardView.areThemeKeysFullyOpaque(argbSemiTransparent))

        val pressedSemiTransparent = opaque.copy(
            keyBackgroundPressedColor = 0xE6C8C8C8.toInt(), // alpha = 230
            keysOpacity = 1.0f
        )
        assertFalse(com.example.mantiskeyboard.ui.keyboard.components.KeyboardView.areThemeKeysFullyOpaque(pressedSemiTransparent))

        val individualSemiTransparent = opaque.copy(
            individualKeyColors = mapOf("a" to 0x80FF0000.toInt())
        )
        assertFalse(com.example.mantiskeyboard.ui.keyboard.components.KeyboardView.areThemeKeysFullyOpaque(individualSemiTransparent))

        val sliderSemiTransparent = opaque.copy(keysOpacity = 0.65f)
        assertFalse(com.example.mantiskeyboard.ui.keyboard.components.KeyboardView.areThemeKeysFullyOpaque(sliderSemiTransparent))

        val glassTheme = opaque.copy(id = "glass")
        assertFalse(com.example.mantiskeyboard.ui.keyboard.components.KeyboardView.areThemeKeysFullyOpaque(glassTheme))
    }

    @Test
    fun backupManager_applyTypedPreference_coercesJsonIntToFloatKey() {
        val prefs = androidx.datastore.preferences.core.mutablePreferencesOf()
        com.example.mantiskeyboard.data.repository.BackupManager.applyTypedPreference(
            prefs,
            ThemeUtils.GLASS_BLUR_RADIUS.name,
            kotlinx.serialization.json.JsonPrimitive(0)
        )
        com.example.mantiskeyboard.data.repository.BackupManager.applyTypedPreference(
            prefs,
            ThemeUtils.FLOATING_KEYBOARD_SCALE.name,
            kotlinx.serialization.json.JsonPrimitive(1)
        )
        assertEquals(0f, prefs[ThemeUtils.GLASS_BLUR_RADIUS] ?: -1f, 0.0001f)
        assertEquals(1f, prefs[ThemeUtils.FLOATING_KEYBOARD_SCALE] ?: -1f, 0.0001f)
    }

    @Test
    fun quickMathEvaluator_handlesPiImplicitMulAndUnaryPowerPrecedence() {
        val twoTimesPi = com.example.mantiskeyboard.logic.engine.QuickMathEvaluator.evaluate("2*pi=")
        assertEquals("6.28318531", twoTimesPi?.formattedResult)

        val twoPi = com.example.mantiskeyboard.logic.engine.QuickMathEvaluator.evaluate("2pi=")
        assertEquals("6.28318531", twoPi?.formattedResult)

        val twoE = com.example.mantiskeyboard.logic.engine.QuickMathEvaluator.evaluate("2e=")
        assertEquals("5.43656366", twoE?.formattedResult)

        val panelImplicit = com.example.mantiskeyboard.logic.engine.QuickMathEvaluator.evaluatePanel("2(3)")
        assertEquals("6", panelImplicit?.formattedResult)

        val negPow = com.example.mantiskeyboard.logic.engine.QuickMathEvaluator.evaluate("-3^2=")
        val negSq = com.example.mantiskeyboard.logic.engine.QuickMathEvaluator.evaluate("-3²=")
        val parenPow = com.example.mantiskeyboard.logic.engine.QuickMathEvaluator.evaluate("(-3)^2=")
        val negExp = com.example.mantiskeyboard.logic.engine.QuickMathEvaluator.evaluate("2^-3=")
        assertEquals("-9", negPow?.formattedResult)
        assertEquals("-9", negSq?.formattedResult)
        assertEquals("9", parenPow?.formattedResult)
        assertEquals("0.125", negExp?.formattedResult)
    }

    @Test
    fun diacriticManager_esteStandaloneSubjunctiveTriggersPreferAccented() {
        val manager = com.example.mantiskeyboard.logic.engine.DiacriticManager()
        assertEquals(
            com.example.mantiskeyboard.logic.engine.DiacriticManager.ContextPreference.PREFER_ACCENTED,
            manager.evaluateGrammaticalContext(
                normWord = "este",
                accentedWord = "esté",
                previousWord = "cuando",
                prev2 = null,
                isDiacriticPair = true
            )
        )
        assertEquals(
            com.example.mantiskeyboard.logic.engine.DiacriticManager.ContextPreference.PREFER_ACCENTED,
            manager.evaluateGrammaticalContext(
                normWord = "este",
                accentedWord = "esté",
                previousWord = "ojalá",
                prev2 = null,
                isDiacriticPair = true
            )
        )
        assertEquals(
            com.example.mantiskeyboard.logic.engine.DiacriticManager.ContextPreference.PREFER_UNACCENTED,
            manager.evaluateGrammaticalContext(
                normWord = "este",
                accentedWord = "esté",
                previousWord = "en",
                prev2 = null,
                isDiacriticPair = true
            )
        )
    }

    @Test
    fun batteryOptimizationHelper_detectOemFamily_isLocaleIndependentUnderTurkishLocale() {
        val prevLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals(
                com.example.mantiskeyboard.ui.settings.OemFamily.XIAOMI_HYPEROS,
                com.example.mantiskeyboard.ui.settings.BatteryOptimizationHelper.detectOemFamily("XIAOMI", "REDMI")
            )
            assertEquals(
                com.example.mantiskeyboard.ui.settings.OemFamily.VIVO,
                com.example.mantiskeyboard.ui.settings.BatteryOptimizationHelper.detectOemFamily("VIVO", "IQOO")
            )
        } finally {
            Locale.setDefault(prevLocale)
        }
    }
}
