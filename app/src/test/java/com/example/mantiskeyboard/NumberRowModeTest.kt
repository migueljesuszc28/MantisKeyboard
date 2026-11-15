package com.example.mantiskeyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.service.KeyboardService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class NumberRowModeTest {

    @Test
    fun getNumberRowMode_returnsPasswordsOnlyByDefault() {
        val prefs = emptyPreferences()
        assertEquals(ThemeUtils.NUMBER_ROW_PASSWORDS_ONLY, ThemeUtils.getNumberRowMode(prefs))
    }

    @Test
    fun getNumberRowMode_respectsStoredMode() {
        val offPrefs = preferencesOf(ThemeUtils.NUMBER_ROW_MODE to ThemeUtils.NUMBER_ROW_OFF)
        assertEquals(ThemeUtils.NUMBER_ROW_OFF, ThemeUtils.getNumberRowMode(offPrefs))

        val pwPrefs = preferencesOf(ThemeUtils.NUMBER_ROW_MODE to ThemeUtils.NUMBER_ROW_PASSWORDS_ONLY)
        assertEquals(ThemeUtils.NUMBER_ROW_PASSWORDS_ONLY, ThemeUtils.getNumberRowMode(pwPrefs))

        val alwaysPrefs = preferencesOf(ThemeUtils.NUMBER_ROW_MODE to ThemeUtils.NUMBER_ROW_ALWAYS)
        assertEquals(ThemeUtils.NUMBER_ROW_ALWAYS, ThemeUtils.getNumberRowMode(alwaysPrefs))
    }

    @Test
    fun getNumberRowMode_fallsBackToLegacyBoolean() {
        val legacyOff = preferencesOf(ThemeUtils.SHOW_NUMBER_ROW to false)
        assertEquals(ThemeUtils.NUMBER_ROW_OFF, ThemeUtils.getNumberRowMode(legacyOff))

        val legacyOn = preferencesOf(ThemeUtils.SHOW_NUMBER_ROW to true)
        assertEquals(ThemeUtils.NUMBER_ROW_ALWAYS, ThemeUtils.getNumberRowMode(legacyOn))
    }

    @Test
    fun isNumberRowEffective_off_isAlwaysFalse() {
        assertFalse(ThemeUtils.isNumberRowEffective(ThemeUtils.NUMBER_ROW_OFF, isPassword = false))
        assertFalse(ThemeUtils.isNumberRowEffective(ThemeUtils.NUMBER_ROW_OFF, isPassword = true))
    }

    @Test
    fun isNumberRowEffective_always_isAlwaysTrue() {
        assertTrue(ThemeUtils.isNumberRowEffective(ThemeUtils.NUMBER_ROW_ALWAYS, isPassword = false))
        assertTrue(ThemeUtils.isNumberRowEffective(ThemeUtils.NUMBER_ROW_ALWAYS, isPassword = true))
    }

    @Test
    fun isNumberRowEffective_passwordsOnly_dependsOnPassword() {
        assertFalse(ThemeUtils.isNumberRowEffective(ThemeUtils.NUMBER_ROW_PASSWORDS_ONLY, isPassword = false))
        assertTrue(ThemeUtils.isNumberRowEffective(ThemeUtils.NUMBER_ROW_PASSWORDS_ONLY, isPassword = true))
    }

    @Test
    fun isPasswordField_identifiesPasswordVariations() {
        val service = KeyboardService()

        fun makeInfo(inputType: Int) = EditorInfo().apply { this.inputType = inputType }

        assertTrue(service.isPasswordField(makeInfo(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)))
        assertTrue(service.isPasswordField(makeInfo(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)))
        assertTrue(service.isPasswordField(makeInfo(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)))
        assertTrue(service.isPasswordField(makeInfo(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD)))

        // Non-password fields
        assertFalse(service.isPasswordField(null))
        assertFalse(service.isPasswordField(makeInfo(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_NORMAL)))
        assertFalse(service.isPasswordField(makeInfo(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)))
        assertFalse(service.isPasswordField(makeInfo(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)))
        assertFalse(service.isPasswordField(makeInfo(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)))
    }
}
