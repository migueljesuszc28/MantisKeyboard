package com.example.mantiskeyboard

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class KeyboardViewModelResizeTest {

    @Test
    fun startResizeMode_exposesStoredLayoutTypeAndKeySizeBeforeResizeModeIsActive() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ThemeUtils.getDataStore(context).edit { prefs ->
            prefs[ThemeUtils.KEYBOARD_LAYOUT_TYPE] = "qwerty"
            prefs[ThemeUtils.KEYBOARD_KEY_SIZE] = 75
        }

        val viewModel = KeyboardViewModel()
        viewModel.startResizeMode(context)
        withTimeout(10_000) { viewModel.isResizeMode.first { it } }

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
        withTimeout(10_000) { viewModel.isResizeMode.first { it } }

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
        withTimeout(10_000) { viewModel.isResizeMode.first { it } }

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
}
