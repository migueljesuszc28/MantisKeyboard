package com.example.mantiskeyboard.ui.keyboard.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class KeyboardRendererPureNumericColorTest {

    private fun m3DynamicTestTheme(): KeyboardTheme = KeyboardTheme(
        id = "m3_dynamic",
        name = "Material 3 Dinámico",
        backgroundColor = Color.parseColor("#111318"),
        keyBackgroundColor = Color.parseColor("#37393E"),
        keyBackgroundPressedColor = Color.parseColor("#33353A"),
        keyBackgroundSpecialColor = Color.parseColor("#3E4759"),
        keyStrokeColor = Color.TRANSPARENT,
        keyTextColor = Color.parseColor("#E2E2E9"),
        keySpecialTextColor = Color.parseColor("#DAE2F9"),
        keyShiftActiveTextColor = Color.parseColor("#111318"),
        keyboardIconTint = Color.parseColor("#C4C6D0"),
        keyShiftActiveColor = Color.parseColor("#AAC7FF"),
        keyShiftInactiveColor = Color.parseColor("#3E4759"),
        individualKeyColors = mapOf(
            "ENTER" to Color.parseColor("#3E4759"),
            "DELETE" to Color.parseColor("#3E4759"),
            "SHIFT" to Color.parseColor("#3E4759"),
            "123" to Color.parseColor("#3E4759"),
            "?123" to Color.parseColor("#3E4759"),
            "→" to Color.parseColor("#3E4759"),
            "FONT_PAGE" to Color.parseColor("#3E4759"),
            "SYMBOL_PAGE" to Color.parseColor("#3E4759"),
            "EMOJI" to Color.parseColor("#3E4759")
        )
    )

    @Test
    fun pureNumericWithM3Dynamic_marksDigitsDeleteEnterAndSpaceAsSpecialAndRestNormal() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val renderer = KeyboardRenderer(context).apply {
            layoutMode = KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC
        }
        val theme = m3DynamicTestTheme()
        renderer.applyThemeColors(theme)

        val engine = KeyboardLayoutEngine().apply {
            layoutType = "hexagonal"
        }
        val keys = engine.buildLayout(1080f, KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC, "basic", 0, shifted = false, capsLock = false)

        val bitmap = Bitmap.createBitmap(1080, 700, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        for (key in keys) {
            val expectedSpecial = when (key.type) {
                KeyboardLayoutEngine.KeyType.TOGGLE,
                KeyboardLayoutEngine.KeyType.DELETE,
                KeyboardLayoutEngine.KeyType.ENTER,
                KeyboardLayoutEngine.KeyType.SPACE -> true
                KeyboardLayoutEngine.KeyType.CHAR -> key.value.length == 1 && key.value[0].isDigit()
                else -> false
            }
            assertEquals("Special flag mismatch for '${key.value}' (${key.type})", expectedSpecial, renderer.isSpecialKey(key, theme.id))

            renderer.drawSingleKey(canvas, key, theme, pressed = false, shifted = false, capsLock = false, appliedScale = 1f)
            if (key.type == KeyboardLayoutEngine.KeyType.CHAR || key.type == KeyboardLayoutEngine.KeyType.TOGGLE) {
                val expectedTextColor = if (expectedSpecial) theme.keySpecialTextColor!! else theme.keyTextColor
                assertEquals("Text color mismatch for '${key.value}'", expectedTextColor, renderer.pText.color)
            }
        }
        bitmap.recycle()
        renderer.release()
    }

    @Test
    fun numericWithM3Dynamic_marksDigitsAndExistingSpecialKeysAsSpecialAndRestNormal() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val renderer = KeyboardRenderer(context).apply {
            layoutMode = KeyboardLayoutEngine.LayoutMode.NUMERIC
        }
        val theme = m3DynamicTestTheme()
        renderer.applyThemeColors(theme)

        val bitmap = Bitmap.createBitmap(1080, 700, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        for (layout in listOf("hexagonal", "qwerty")) {
            val engine = KeyboardLayoutEngine().apply {
                layoutType = layout
            }
            val keys = engine.buildLayout(1080f, KeyboardLayoutEngine.LayoutMode.NUMERIC, "basic", 0, shifted = false, capsLock = false)
            for (key in keys) {
                val expectedSpecial = when (key.type) {
                    KeyboardLayoutEngine.KeyType.TOGGLE,
                    KeyboardLayoutEngine.KeyType.SYMBOLS_TOGGLE,
                    KeyboardLayoutEngine.KeyType.ENTER,
                    KeyboardLayoutEngine.KeyType.SYMBOL_PAGE,
                    KeyboardLayoutEngine.KeyType.FONT_PAGE,
                    KeyboardLayoutEngine.KeyType.EMOJI,
                    KeyboardLayoutEngine.KeyType.FUNCTIONS,
                    KeyboardLayoutEngine.KeyType.CLIPBOARD,
                    KeyboardLayoutEngine.KeyType.LANGUAGE,
                    KeyboardLayoutEngine.KeyType.DELETE -> true
                    KeyboardLayoutEngine.KeyType.CHAR -> key.value.length == 1 && key.value[0].isDigit()
                    else -> false
                }
                assertEquals("NUMERIC ($layout) special flag mismatch for '${key.value}' (${key.type})", expectedSpecial, renderer.isSpecialKey(key, theme.id))

                renderer.drawSingleKey(canvas, key, theme, pressed = false, shifted = false, capsLock = false, appliedScale = 1f)
                if (key.type == KeyboardLayoutEngine.KeyType.CHAR) {
                    val expectedTextColor = if (expectedSpecial) theme.keySpecialTextColor!! else theme.keyTextColor
                    assertEquals("NUMERIC ($layout) text color mismatch for '${key.value}'", expectedTextColor, renderer.pText.color)
                }
            }
            assertFalse("NUMERIC ($layout) digits in non-dynamic theme must stay normal", renderer.isSpecialKey(keys.first { it.value == "1" }, "default"))
        }
        bitmap.recycle()
        renderer.release()
    }

    @Test
    fun pureNumericWithNonDynamicTheme_preservesExistingSpecialKeyRules() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val renderer = KeyboardRenderer(context).apply {
            layoutMode = KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC
        }
        val engine = KeyboardLayoutEngine().apply {
            layoutType = "hexagonal"
        }
        val keys = engine.buildLayout(1080f, KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC, "basic", 0, shifted = false, capsLock = false)

        assertFalse(renderer.isSpecialKey(keys.first { it.value == "0" }, "default"))
        assertFalse(renderer.isSpecialKey(keys.first { it.type == KeyboardLayoutEngine.KeyType.SPACE }, "default"))
        assertTrue(renderer.isSpecialKey(keys.first { it.value == "+" }, "default"))
        assertTrue(renderer.isSpecialKey(keys.first { it.type == KeyboardLayoutEngine.KeyType.TOGGLE }, "default"))
        assertTrue(renderer.isSpecialKey(keys.first { it.type == KeyboardLayoutEngine.KeyType.DELETE }, "default"))
        assertTrue(renderer.isSpecialKey(keys.first { it.type == KeyboardLayoutEngine.KeyType.ENTER }, "default"))
        renderer.release()
    }

    @Test
    fun alphaWithM3Dynamic_preservesStandardSpecialKeyRules() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val renderer = KeyboardRenderer(context).apply {
            layoutMode = KeyboardLayoutEngine.LayoutMode.ALPHA
        }
        val engine = KeyboardLayoutEngine().apply {
            layoutType = "qwerty"
            showNumberRow = true
        }
        val keys = engine.buildLayout(1080f, KeyboardLayoutEngine.LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)

        assertFalse(renderer.isSpecialKey(keys.first { it.value == "1" }, "m3_dynamic"))
        assertFalse(renderer.isSpecialKey(keys.first { it.type == KeyboardLayoutEngine.KeyType.SPACE }, "m3_dynamic"))
        assertTrue(renderer.isSpecialKey(keys.first { it.type == KeyboardLayoutEngine.KeyType.TOGGLE }, "m3_dynamic"))
        assertTrue(renderer.isSpecialKey(keys.first { it.type == KeyboardLayoutEngine.KeyType.DELETE }, "m3_dynamic"))
        assertTrue(renderer.isSpecialKey(keys.first { it.type == KeyboardLayoutEngine.KeyType.ENTER }, "m3_dynamic"))
        renderer.release()
    }

    @Test
    fun defaultTheme_highlightsDigitsOnlyInNumericAndPureNumericWithPressedCoherence() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        for (nightMode in listOf(
            android.content.res.Configuration.UI_MODE_NIGHT_NO,
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        )) {
            val config = android.content.res.Configuration(baseContext.resources.configuration).apply {
                uiMode = (uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
            }
            val themedContext = baseContext.createConfigurationContext(config)
            val theme = com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardThemeSync(themedContext)
            assertEquals("default", theme.id)

            val renderer = KeyboardRenderer(themedContext)
            renderer.applyThemeColors(theme)

            val digitColor = theme.individualKeyColors["5"]!!
            assertTrue("Digit color in default theme must differ from normal keyBackgroundColor", digitColor != theme.keyBackgroundColor)
            assertEquals("ENTER must stay blue in default theme", if (nightMode == android.content.res.Configuration.UI_MODE_NIGHT_YES) Color.parseColor("#1976D2") else Color.parseColor("#2196F3"), theme.individualKeyColors["ENTER"])
            assertEquals("DELETE must stay red in default theme", if (nightMode == android.content.res.Configuration.UI_MODE_NIGHT_YES) Color.parseColor("#E31212") else Color.RED, theme.individualKeyColors["DELETE"])

            val bitmap = Bitmap.createBitmap(1080, 700, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            val engine = KeyboardLayoutEngine().apply {
                layoutType = "qwerty"
                showNumberRow = true
            }

            // ALPHA number row must stay uniform with normal keyBackgroundColor/keyBackgroundPressedColor
            renderer.layoutMode = KeyboardLayoutEngine.LayoutMode.ALPHA
            val alphaKeys = engine.buildLayout(1080f, KeyboardLayoutEngine.LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
            val alphaDigits = alphaKeys.filter { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value.length == 1 && it.value[0] in '0'..'9' }
            assertEquals("Expected 10 digit keys in ALPHA with number row", 10, alphaDigits.size)
            for (digitKey in alphaDigits) {
                renderer.drawSingleKey(canvas, digitKey, theme, pressed = false, shifted = false, capsLock = false, appliedScale = 1f)
                assertEquals(theme.keyBackgroundColor, renderer.pFill.color)

                renderer.drawSingleKey(canvas, digitKey, theme, pressed = true, shifted = false, capsLock = false, appliedScale = 1f)
                assertEquals(theme.keyBackgroundPressedColor, renderer.pPress.color)
            }

            // NUMERIC and PURE_NUMERIC must highlight digits 0..9 and preserve highlight when pressed
            for (mode in listOf(
                KeyboardLayoutEngine.LayoutMode.NUMERIC,
                KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC
            )) {
                renderer.layoutMode = mode
                val keys = engine.buildLayout(1080f, mode, "basic", 0, shifted = false, capsLock = false)

                val digitKeys = keys.filter { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value.length == 1 && it.value[0] in '0'..'9' }
                assertEquals("Expected 10 digit keys in $mode", 10, digitKeys.size)
                for (digitKey in digitKeys) {
                    assertEquals(digitColor, theme.individualKeyColors[digitKey.value])
                    renderer.drawSingleKey(canvas, digitKey, theme, pressed = false, shifted = false, capsLock = false, appliedScale = 1f)
                    assertEquals(digitColor, renderer.pFill.color)

                    // Pressed state preserves the digit color instead of flashing back to keyBackgroundColor
                    renderer.drawSingleKey(canvas, digitKey, theme, pressed = true, shifted = false, capsLock = false, appliedScale = 1f)
                    assertEquals(digitColor, renderer.pPress.color)
                }

                // Non-digit, non-ENTER/DELETE keys (e.g., SPACE, TOGGLE, operators) keep normal keyBackgroundColor
                val spaceKey = keys.first { it.type == KeyboardLayoutEngine.KeyType.SPACE }
                renderer.drawSingleKey(canvas, spaceKey, theme, pressed = false, shifted = false, capsLock = false, appliedScale = 1f)
                assertEquals(theme.keyBackgroundColor, renderer.pFill.color)

                val toggleKey = keys.first { it.type == KeyboardLayoutEngine.KeyType.TOGGLE }
                renderer.drawSingleKey(canvas, toggleKey, theme, pressed = false, shifted = false, capsLock = false, appliedScale = 1f)
                assertEquals(theme.keyBackgroundSpecialColor, renderer.pSpec.color)
                assertEquals(theme.keyBackgroundColor, renderer.pSpec.color)
            }

            bitmap.recycle()
            renderer.release()
        }
    }

    @Test
    fun terminalTheme_isRemovedFromAvailableThemesAndFallsBackToDefault() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val themes = com.example.mantiskeyboard.data.repository.ThemeUtils.getAllThemesSync(context)
        assertFalse("terminal theme should be removed", themes.any { it.id == "terminal" })

        kotlinx.coroutines.runBlocking {
            com.example.mantiskeyboard.data.repository.ThemeUtils.saveThemeSelection(context, "terminal")
        }
        val fallbackTheme = com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardThemeSync(context)
        assertEquals("default", fallbackTheme.id)
    }
}
