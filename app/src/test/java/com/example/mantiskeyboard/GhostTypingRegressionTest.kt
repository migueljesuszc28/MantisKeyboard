package com.example.mantiskeyboard

import android.content.Context
import android.graphics.PointF
import android.os.Looper
import android.view.MotionEvent
import android.view.View.MeasureSpec
import androidx.test.core.app.ApplicationProvider
import com.example.mantiskeyboard.logic.managers.ClipboardItem
import com.example.mantiskeyboard.ui.keyboard.components.KeyboardLayoutEngine
import com.example.mantiskeyboard.ui.keyboard.components.KeyboardView
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class GhostTypingRegressionTest {

    @Test
    fun keyboardViewModel_doesNotHijackTypingWhenKeyboardViewIsVisible() {
        val viewModel = KeyboardViewModel()
        val inserted = mutableListOf<String>()
        viewModel.onActionRequested = { action ->
            if (action is KeyboardViewModel.Action.InsertText) {
                inserted.add(action.text)
            }
        }

        // Simulate stale internal search/edit flags while on main keyboard view
        viewModel.setCurrentView("keyboard")
        viewModel.setEmojiSearchActive(true)
        viewModel.setCredentialsSearchActive(true)
        viewModel.startClipboardEdit(ClipboardItem(text = "stale", timestamp = 1L))

        assertFalse("Search mode must not capture input on main keyboard", viewModel.isSearchModeActive())

        viewModel.onCharTyped("h")
        viewModel.onCharTyped("i")

        assertEquals(listOf("h", "i"), inserted)
        assertFalse(viewModel.isEmojiSearchActive.value)
        assertFalse(viewModel.isCredentialsSearchActive.value)
        assertFalse(viewModel.isClipboardEditActive)
    }

    @Test
    fun keyboardViewModel_startResizeModeClearsInternalInputCapture() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val viewModel = KeyboardViewModel()
        val inserted = mutableListOf<String>()
        viewModel.onActionRequested = { action ->
            if (action is KeyboardViewModel.Action.InsertText) {
                inserted.add(action.text)
            }
        }

        viewModel.setCurrentView("emoji")
        viewModel.setEmojiSearchActive(true)
        viewModel.startResizeMode(context, isButtonNav = false)
        val deadline = System.currentTimeMillis() + 10_000L
        while (!viewModel.isResizeMode.value && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue("startResizeMode should activate resize mode", viewModel.isResizeMode.value)

        viewModel.cancelResizeMode()
        assertFalse(viewModel.isEmojiSearchActive.value)
        assertFalse(viewModel.isSearchModeActive())

        viewModel.onCharTyped("a")
        assertEquals(listOf("a"), inserted)
    }

    @Test
    fun keyboardView_recoversCleanlyAfterLayoutRebuildMidTouch() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = KeyboardView(context)
        val widthSpec = MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY)
        val heightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        view.measure(widthSpec, heightSpec)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)

        val typed = mutableListOf<String>()
        view.listener = object : KeyboardView.Listener {
            override fun onChar(text: String) { typed.add(text) }
            override fun onDelete() {}
            override fun onEnter() {}
            override fun onLongPressSelect(char: String) {}
            override fun onSymbolPageChange(page: String) {}
        }

        val spaceKey = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.SPACE }
        val letterKey = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "a" }

        // Start spacebar cursor swipe, then rebuild layout mid-touch before ACTION_UP
        val downSpace = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, spaceKey.cx, spaceKey.cy, 0)
        val moveSpace = MotionEvent.obtain(0L, 20L, MotionEvent.ACTION_MOVE, spaceKey.cx + 45f, spaceKey.cy, 0)
        view.onTouchEvent(downSpace)
        view.onTouchEvent(moveSpace)

        view.buildLayoutExternally()

        val upSpace = MotionEvent.obtain(0L, 40L, MotionEvent.ACTION_UP, spaceKey.cx + 45f, spaceKey.cy, 0)
        view.onTouchEvent(upSpace)
        downSpace.recycle()
        moveSpace.recycle()
        upSpace.recycle()

        // Subsequent normal tap MUST commit cleanly (no stuck isScrollingCursor or hit==null lock)
        val refreshedLetter = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "a" }
        val downA = MotionEvent.obtain(100L, 100L, MotionEvent.ACTION_DOWN, refreshedLetter.cx, refreshedLetter.cy, 0)
        val upA = MotionEvent.obtain(100L, 140L, MotionEvent.ACTION_UP, refreshedLetter.cx, refreshedLetter.cy, 0)
        view.onTouchEvent(downA)
        view.onTouchEvent(upA)
        downA.recycle()
        upA.recycle()

        assertEquals(listOf(letterKey.value), typed)
    }

    @Test
    fun keyboardView_twoThumbOverlapTypingCommitsBothLetters() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = KeyboardView(context)
        val widthSpec = MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY)
        val heightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        view.measure(widthSpec, heightSpec)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)

        val typed = mutableListOf<String>()
        view.listener = object : KeyboardView.Listener {
            override fun onChar(text: String) { typed.add(text) }
            override fun onDelete() {}
            override fun onEnter() {}
            override fun onLongPressSelect(char: String) {}
            override fun onSymbolPageChange(page: String) {}
        }

        val keyA = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "a" }
        val keyL = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "l" }

        val p0 = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val p1 = MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val c0 = MotionEvent.PointerCoords().apply { x = keyA.cx; y = keyA.cy; pressure = 1f; size = 1f }
        val c1 = MotionEvent.PointerCoords().apply { x = keyL.cx; y = keyL.cy; pressure = 1f; size = 1f }

        // Finger 0 down on 'a'
        val ev1 = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 1, arrayOf(p0), arrayOf(c0), 0, 0, 1f, 1f, 0, 0, 0, 0)
        // Finger 1 down on 'l' while finger 0 still held
        val ev2 = MotionEvent.obtain(0L, 15L, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(c0, c1), 0, 0, 1f, 1f, 0, 0, 0, 0)
        // Finger 0 lifts first (pointer index 0)
        val ev3 = MotionEvent.obtain(0L, 30L, MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(c0, c1), 0, 0, 1f, 1f, 0, 0, 0, 0)
        // Finger 1 lifts second
        val ev4 = MotionEvent.obtain(0L, 45L, MotionEvent.ACTION_UP, 1, arrayOf(p1), arrayOf(c1), 0, 0, 1f, 1f, 0, 0, 0, 0)

        view.onTouchEvent(ev1)
        view.onTouchEvent(ev2)
        view.onTouchEvent(ev3)
        view.onTouchEvent(ev4)

        ev1.recycle(); ev2.recycle(); ev3.recycle(); ev4.recycle()

        assertEquals(listOf("a", "l"), typed)
    }

    @Test
    fun keyboardViewModel_clearsStaleCaptureOnDeleteDeleteWordAndEnter() {
        val viewModel = KeyboardViewModel()
        val actions = mutableListOf<KeyboardViewModel.Action>()
        viewModel.onActionRequested = { actions.add(it) }

        fun seedStaleCapture() {
            viewModel.setCurrentView("clipboard")
            viewModel.startClipboardEdit(ClipboardItem(text = "stale", timestamp = 1L))
            viewModel.setCurrentView("keyboard")
            // Re-seed directly via setters while on "keyboard" to simulate stale flags
            viewModel.setEmojiSearchActive(true)
            viewModel.setCredentialsSearchActive(true)
        }

        seedStaleCapture()
        actions.clear()
        viewModel.onDelete()
        assertFalse(viewModel.isClipboardEditActive)
        assertFalse(viewModel.isEmojiSearchActive.value)
        assertFalse(viewModel.isCredentialsSearchActive.value)
        assertEquals(listOf(KeyboardViewModel.Action.DeleteBackward), actions)

        seedStaleCapture()
        actions.clear()
        viewModel.onDeleteWord()
        assertFalse(viewModel.isEmojiSearchActive.value)
        assertFalse(viewModel.isCredentialsSearchActive.value)
        assertEquals(listOf(KeyboardViewModel.Action.DeleteWordBackward), actions)

        seedStaleCapture()
        actions.clear()
        viewModel.onEnter()
        assertFalse(viewModel.isEmojiSearchActive.value)
        assertFalse(viewModel.isCredentialsSearchActive.value)
        assertEquals(listOf(KeyboardViewModel.Action.InsertNewLine), actions)
    }

    @Test
    fun keyboardView_clearTransientTouchStateDoesNotDispatchOnLayoutUpdated() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = KeyboardView(context)
        val widthSpec = MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY)
        val heightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        view.measure(widthSpec, heightSpec)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)

        var layoutUpdateCount = 0
        view.listener = object : KeyboardView.Listener {
            override fun onChar(text: String) {}
            override fun onDelete() {}
            override fun onEnter() {}
            override fun onLongPressSelect(char: String) {}
            override fun onSymbolPageChange(page: String) {}
            override fun onLayoutUpdated(keyCenters: Map<Char, PointF>) {
                layoutUpdateCount++
            }
        }

        layoutUpdateCount = 0
        view.clearTransientTouchState(dismissPopups = true)
        assertEquals("clearTransientTouchState must not rebuild layout or fire onLayoutUpdated", 0, layoutUpdateCount)
    }

    @Test
    fun keyboardView_primaryLiftPreservesSecondaryDeleteRepeatAndActionUpClearsPressState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = KeyboardView(context)
        val widthSpec = MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY)
        val heightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        view.measure(widthSpec, heightSpec)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)

        var deleteCount = 0
        view.listener = object : KeyboardView.Listener {
            override fun onChar(text: String) {}
            override fun onDelete() { deleteCount++ }
            override fun onEnter() {}
            override fun onLongPressSelect(char: String) {}
            override fun onSymbolPageChange(page: String) {}
        }

        val keyA = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "a" }
        val keyDel = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.DELETE }

        val p0 = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val p1 = MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val c0 = MotionEvent.PointerCoords().apply { x = keyA.cx; y = keyA.cy; pressure = 1f; size = 1f }
        val c1 = MotionEvent.PointerCoords().apply { x = keyDel.cx; y = keyDel.cy; pressure = 1f; size = 1f }

        // Primary pointer down on 'a', secondary pointer down on DELETE
        val evDown = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 1, arrayOf(p0), arrayOf(c0), 0, 0, 1f, 1f, 0, 0, 0, 0)
        val evPtrDown = MotionEvent.obtain(0L, 10L, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(c0, c1), 0, 0, 1f, 1f, 0, 0, 0, 0)
        // Primary pointer lifts while DELETE pointer remains held
        val evPtrUp = MotionEvent.obtain(0L, 20L, MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(c0, c1), 0, 0, 1f, 1f, 0, 0, 0, 0)

        view.onTouchEvent(evDown)
        view.onTouchEvent(evPtrDown)
        val deletesBeforeWait = deleteCount
        view.onTouchEvent(evPtrUp)

        // Advance main looper past initial 400ms repeat delay while secondary DELETE pointer is still held
        shadowOf(Looper.getMainLooper()).idleFor(450, TimeUnit.MILLISECONDS)
        assertTrue("Secondary DELETE repeat must survive primary pointer lift", deleteCount > deletesBeforeWait)

        // Lift remaining pointer via ACTION_UP and verify all keys are unpressed
        val evUp = MotionEvent.obtain(0L, 500L, MotionEvent.ACTION_UP, 1, arrayOf(p1), arrayOf(c1), 0, 0, 1f, 1f, 0, 0, 0, 0)
        view.onTouchEvent(evUp)
        assertTrue("No keys should remain pressed after ACTION_UP", view.allKeys.none { it.isPressed })

        evDown.recycle(); evPtrDown.recycle(); evPtrUp.recycle(); evUp.recycle()
    }
}
