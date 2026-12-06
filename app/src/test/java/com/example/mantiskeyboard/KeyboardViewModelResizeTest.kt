package com.example.mantiskeyboard

import android.content.Context
import android.os.Looper
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class KeyboardViewModelResizeTest {

    private fun awaitResizeMode(viewModel: KeyboardViewModel) {
        val deadline = System.currentTimeMillis() + 10_000L
        while (!viewModel.isResizeMode.value && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue("Expected resize mode to become active", viewModel.isResizeMode.value)
    }

    @Test
    fun startResizeMode_exposesStoredLayoutTypeAndKeySizeBeforeResizeModeIsActive() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ThemeUtils.getDataStore(context).edit { prefs ->
            prefs.remove(ThemeUtils.HEX_KEY_SIZE)
            prefs.remove(ThemeUtils.QWERTY_KEY_SIZE)
            prefs[ThemeUtils.KEYBOARD_LAYOUT_TYPE] = "qwerty"
            prefs[ThemeUtils.KEYBOARD_KEY_SIZE] = 75
        }

        val viewModel = KeyboardViewModel()
        viewModel.startResizeMode(context)
        awaitResizeMode(viewModel)

        assertEquals("qwerty", viewModel.resizeLayoutType.value)
        assertEquals(75, viewModel.resizeKeySizePercent.value)
    }

    @Test
    fun startResizeMode_inButtonNav_defaultsToZeroBottomOffsetWhenUnsetOrThirty() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ThemeUtils.getDataStore(context).edit { prefs ->
            prefs[ThemeUtils.KEYBOARD_BOTTOM_OFFSET] = 30
        }

        val viewModel = KeyboardViewModel()
        viewModel.startResizeMode(context, isButtonNav = true)
        awaitResizeMode(viewModel)

        assertEquals(0, viewModel.tempBottomOffset.value)
    }

    @Test
    fun startResizeMode_inGestureNav_defaultsToThirtyBottomOffsetWhenUnset() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ThemeUtils.getDataStore(context).edit { prefs ->
            prefs.remove(ThemeUtils.KEYBOARD_BOTTOM_OFFSET)
        }

        val viewModel = KeyboardViewModel()
        viewModel.startResizeMode(context, isButtonNav = false)
        awaitResizeMode(viewModel)

        assertEquals(30, viewModel.tempBottomOffset.value)
    }

    @Test
    fun resetResizeToDefaults_setsCorrectBottomOffsetForNavigationMode() {
        val viewModel = KeyboardViewModel()
        viewModel.resetResizeToDefaults(isButtonNav = true)
        assertEquals(0, viewModel.tempBottomOffset.value)

        viewModel.resetResizeToDefaults(isButtonNav = false)
        assertEquals(30, viewModel.tempBottomOffset.value)
    }

    @Test
    fun startResizeMode_usesIndependentHexAndQwertyKeySizes() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ThemeUtils.getDataStore(context).edit { prefs ->
            prefs[ThemeUtils.HEX_KEY_SIZE] = 62
            prefs[ThemeUtils.QWERTY_KEY_SIZE] = 84
            prefs[ThemeUtils.KEYBOARD_LAYOUT_TYPE] = "qwerty"
        }

        val qwertyVm = KeyboardViewModel()
        qwertyVm.startResizeMode(context)
        awaitResizeMode(qwertyVm)
        assertEquals("qwerty", qwertyVm.resizeLayoutType.value)
        assertEquals(84, qwertyVm.resizeKeySizePercent.value)

        ThemeUtils.getDataStore(context).edit { prefs ->
            prefs[ThemeUtils.KEYBOARD_LAYOUT_TYPE] = "default"
        }

        val hexVm = KeyboardViewModel()
        hexVm.startResizeMode(context)
        awaitResizeMode(hexVm)
        assertEquals("default", hexVm.resizeLayoutType.value)
        assertEquals(62, hexVm.resizeKeySizePercent.value)
    }

    @Test
    fun popupScale_isIndependentBetweenHexAndQwerty_andFallsBackToLegacyKey() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dataStore = ThemeUtils.getDataStore(context)

        dataStore.edit { prefs ->
            prefs.remove(ThemeUtils.HEX_POPUP_SCALE)
            prefs.remove(ThemeUtils.QWERTY_POPUP_SCALE)
            prefs[ThemeUtils.POPUP_SCALE] = 115
        }
        var prefs = dataStore.data.first()
        assertEquals(115, ThemeUtils.getHexPopupScale(prefs))
        assertEquals(115, ThemeUtils.getQwertyPopupScale(prefs))

        dataStore.edit { p ->
            p[ThemeUtils.HEX_POPUP_SCALE] = 65
            p[ThemeUtils.QWERTY_POPUP_SCALE] = 135
        }
        prefs = dataStore.data.first()
        assertEquals(65, ThemeUtils.getHexPopupScale(prefs))
        assertEquals(135, ThemeUtils.getQwertyPopupScale(prefs))

        ThemeUtils.resetDimensionsSettings(context)
        prefs = dataStore.data.first()
        assertEquals(ThemeUtils.DEFAULT_HEX_POPUP_SCALE, ThemeUtils.getHexPopupScale(prefs))
        assertEquals(ThemeUtils.DEFAULT_QWERTY_POPUP_SCALE, ThemeUtils.getQwertyPopupScale(prefs))
        assertEquals(ThemeUtils.DEFAULT_HEX_KEY_SIZE, ThemeUtils.getHexKeySize(prefs))
        assertEquals(ThemeUtils.DEFAULT_QWERTY_KEY_SIZE, ThemeUtils.getQwertyKeySize(prefs))
        assertEquals(ThemeUtils.DEFAULT_HEX_KEY_CORNER_RADIUS, ThemeUtils.getHexKeyCornerRadius(prefs))
        assertEquals(ThemeUtils.DEFAULT_QWERTY_KEY_CORNER_RADIUS, ThemeUtils.getQwertyKeyCornerRadius(prefs))
    }

    @Test
    fun updateTempHeightAndOffset_doNotClobberEachOther() {
        val viewModel = KeyboardViewModel()
        viewModel.updateTempHeight(72)
        viewModel.updateTempBottomOffset(45)
        assertEquals(72, viewModel.tempKeyboardHeight.value)
        assertEquals(72, viewModel.appliedResizeKeyboardHeight.value)
        assertEquals(45, viewModel.tempBottomOffset.value)

        viewModel.updateTempHeight(64)
        assertEquals(64, viewModel.tempKeyboardHeight.value)
        assertEquals(64, viewModel.appliedResizeKeyboardHeight.value)
        assertEquals(45, viewModel.tempBottomOffset.value)
    }

    @Test
    fun startResizeMode_locksCardHeightAndSaveResizePersistsImmediately() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dataStore = ThemeUtils.getDataStore(context)
        dataStore.edit { prefs ->
            prefs[ThemeUtils.KEYBOARD_HEIGHT] = 50
            prefs[ThemeUtils.KEYBOARD_BOTTOM_OFFSET] = 20
        }

        val viewModel = KeyboardViewModel()
        viewModel.updateDockedCardHeightPx(920)
        viewModel.startResizeMode(context, isButtonNav = false)
        awaitResizeMode(viewModel)

        assertEquals(920, viewModel.lockedResizeCardHeightPx.value)
        viewModel.updateDockedCardHeightPx(1040)
        assertEquals(920, viewModel.lockedResizeCardHeightPx.value)

        viewModel.updateTempHeight(78)
        viewModel.updateTempBottomOffset(54)
        viewModel.saveResizeAndExit(context)

        assertEquals(false, viewModel.isResizeMode.value)
        assertEquals(0, viewModel.lockedResizeCardHeightPx.value)
        assertEquals(78, viewModel.appliedResizeKeyboardHeight.value)

        withTimeout(10_000) {
            dataStore.data.first { prefs ->
                prefs[ThemeUtils.KEYBOARD_HEIGHT] == 78 &&
                    prefs[ThemeUtils.KEYBOARD_BOTTOM_OFFSET] == 54
            }
        }
        withTimeout(10_000) { viewModel.committedKeyboardHeight.first { it == null } }
        withTimeout(10_000) { viewModel.committedBottomOffset.first { it == null } }
        Unit
    }
}
