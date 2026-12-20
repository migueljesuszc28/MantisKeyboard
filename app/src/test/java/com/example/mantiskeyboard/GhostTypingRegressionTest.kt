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

    @Test
    fun keyboardView_liveGestureCallbackFiresAndFloatingPillRendersDuringSwipe() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = KeyboardView(context)
        view.keyboardTheme = com.example.mantiskeyboard.data.repository.KeyboardTheme(
            id = "default",
            name = "Default",
            popupBackgroundColor = android.graphics.Color.DKGRAY,
            popupTextColor = android.graphics.Color.WHITE
        )
        val widthSpec = MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY)
        val heightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        view.measure(widthSpec, heightSpec)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)

        var liveCallbackCount = 0
        view.listener = object : KeyboardView.Listener {
            override fun onChar(text: String) {}
            override fun onDelete() {}
            override fun onEnter() {}
            override fun onLongPressSelect(char: String) {}
            override fun onSymbolPageChange(page: String) {}
            override fun onLiveGestureWithTimestamps(points: List<PointF>, timestamps: List<Long>) {
                liveCallbackCount++
                view.livePredictedWord = "hola"
            }
        }

        val keyH = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "h" }
        val keyO = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "o" }
        val keyL = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "l" }
        val keyA = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "a" }

        val evDown = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, keyH.cx, keyH.cy, 0)
        val evMove1 = MotionEvent.obtain(0L, 40L, MotionEvent.ACTION_MOVE, keyO.cx, keyO.cy, 0)
        val evMove2 = MotionEvent.obtain(0L, 80L, MotionEvent.ACTION_MOVE, keyL.cx, keyL.cy, 0)
        val evMove3 = MotionEvent.obtain(0L, 120L, MotionEvent.ACTION_MOVE, keyA.cx, keyA.cy, 0)

        view.onTouchEvent(evDown)
        view.onTouchEvent(evMove1)
        view.onTouchEvent(evMove2)
        view.onTouchEvent(evMove3)

        assertTrue("La escritura deslizante debe activar isGestureInProgress", view.isGestureInProgress)
        assertTrue("Debe invocar onLiveGestureWithTimestamps durante el trazo", liveCallbackCount >= 1)
        assertEquals("hola", view.livePredictedWord)

        // Verificar que draw() no falle y dibuje la píldora flotante en el lienzo
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        view.draw(canvas)

        val evUp = MotionEvent.obtain(0L, 160L, MotionEvent.ACTION_UP, keyA.cx, keyA.cy, 0)
        view.onTouchEvent(evUp)
        assertFalse("isGestureInProgress debe limpiarse al soltar", view.isGestureInProgress)
        assertEquals("", view.livePredictedWord)

        bmp.recycle()
        evDown.recycle(); evMove1.recycle(); evMove2.recycle(); evMove3.recycle(); evUp.recycle()
    }

    @Test
    fun keyboardView_loopReturnSwipeAndShortTwoLetterSwipeCommitGesture() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = KeyboardView(context)
        val widthSpec = MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY)
        val heightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        view.measure(widthSpec, heightSpec)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)

        val typedChars = mutableListOf<String>()
        var committedGestures = 0
        view.listener = object : KeyboardView.Listener {
            override fun onChar(text: String) { typedChars.add(text) }
            override fun onDelete() {}
            override fun onEnter() {}
            override fun onLongPressSelect(char: String) {}
            override fun onSymbolPageChange(page: String) {}
            override fun onGestureWithTimestamps(points: List<PointF>, timestamps: List<Long>) {
                committedGestures++
            }
        }

        val keyO = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "o" }
        val keyS = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "s" }

        // Palabra de retorno "oso" (empieza y termina en 'o', desplazamiento neto == 0)
        val ev1 = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, keyO.cx, keyO.cy, 0)
        val ev2 = MotionEvent.obtain(0L, 30L, MotionEvent.ACTION_MOVE, (keyO.cx + keyS.cx) / 2f, (keyO.cy + keyS.cy) / 2f, 0)
        val ev3 = MotionEvent.obtain(0L, 60L, MotionEvent.ACTION_MOVE, keyS.cx, keyS.cy, 0)
        val ev4 = MotionEvent.obtain(0L, 90L, MotionEvent.ACTION_MOVE, (keyO.cx + keyS.cx) / 2f, (keyO.cy + keyS.cy) / 2f, 0)
        val ev5 = MotionEvent.obtain(0L, 120L, MotionEvent.ACTION_UP, keyO.cx, keyO.cy, 0)

        view.onTouchEvent(ev1); view.onTouchEvent(ev2); view.onTouchEvent(ev3); view.onTouchEvent(ev4); view.onTouchEvent(ev5)
        ev1.recycle(); ev2.recycle(); ev3.recycle(); ev4.recycle(); ev5.recycle()

        assertEquals("Un gesto de retorno ('oso') debe confirmarse como gesto aunque netDist == 0", 1, committedGestures)
        assertTrue("Un gesto de retorno no debe emitir la tecla suelta 'o': $typedChars", typedChars.isEmpty())

        // Gesto rápido de 2 letras ("no") con solo DOWN + 1 MOVE + UP
        val keyN = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "n" }
        val f1 = MotionEvent.obtain(200L, 200L, MotionEvent.ACTION_DOWN, keyN.cx, keyN.cy, 0)
        val f2 = MotionEvent.obtain(200L, 225L, MotionEvent.ACTION_MOVE, keyO.cx, keyO.cy, 0)
        val f3 = MotionEvent.obtain(200L, 240L, MotionEvent.ACTION_UP, keyO.cx, keyO.cy, 0)

        view.onTouchEvent(f1); view.onTouchEvent(f2); view.onTouchEvent(f3)
        f1.recycle(); f2.recycle(); f3.recycle()

        assertEquals("Un gesto rápido de 2 letras ('no') debe confirmarse como gesto", 2, committedGestures)
        assertTrue("Deslizar desde 'n' hacia 'o' no debe disparar 'ñ' ni tecla suelta: $typedChars", typedChars.isEmpty())
    }

    @Test
    fun keyboardView_swipeUpFromNRespectsNSwipeEnyeSetting() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = KeyboardView(context)
        val widthSpec = MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY)
        val heightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        view.measure(widthSpec, heightSpec)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)

        val typedChars = mutableListOf<String>()
        var committedGestures = 0
        view.listener = object : KeyboardView.Listener {
            override fun onChar(text: String) { typedChars.add(text) }
            override fun onDelete() {}
            override fun onEnter() {}
            override fun onLongPressSelect(char: String) {}
            override fun onSymbolPageChange(page: String) {}
            override fun onGestureWithTimestamps(points: List<PointF>, timestamps: List<Long>) {
                committedGestures++
            }
        }

        val keyN = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "n" }
        val keyU = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "u" }

        // 1. Con nSwipeEnyeEnabled = true (por defecto): deslizar recto hacia arriba desde 'n' escribe 'ñ'
        view.nSwipeEnyeEnabled = true
        val ev1 = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, keyN.cx, keyN.cy, 0)
        val ev2 = MotionEvent.obtain(0L, 35L, MotionEvent.ACTION_MOVE, keyN.cx, keyN.cy - 65f, 0)
        val ev3 = MotionEvent.obtain(0L, 70L, MotionEvent.ACTION_MOVE, keyN.cx, keyN.cy - 105f, 0)
        val ev4 = MotionEvent.obtain(0L, 100L, MotionEvent.ACTION_UP, keyN.cx, keyN.cy - 105f, 0)
        view.onTouchEvent(ev1); view.onTouchEvent(ev2); view.onTouchEvent(ev3); view.onTouchEvent(ev4)
        ev1.recycle(); ev2.recycle(); ev3.recycle(); ev4.recycle()

        assertEquals("Con la opción activada, deslizar hacia arriba en 'n' debe emitir 'ñ'", listOf("ñ"), typedChars)
        assertEquals("No debe confirmar gesto al activar 'ñ'", 0, committedGestures)

        // 2. Con nSwipeEnyeEnabled = false: deslizar hacia arriba desde 'n' activa escritura deslizante normalmente
        typedChars.clear()
        view.nSwipeEnyeEnabled = false
        val d1 = MotionEvent.obtain(200L, 200L, MotionEvent.ACTION_DOWN, keyN.cx, keyN.cy, 0)
        val d2 = MotionEvent.obtain(200L, 235L, MotionEvent.ACTION_MOVE, keyN.cx, (keyN.cy + keyU.cy) / 2f, 0)
        val d3 = MotionEvent.obtain(200L, 270L, MotionEvent.ACTION_MOVE, keyU.cx, keyU.cy, 0)
        view.onTouchEvent(d1); view.onTouchEvent(d2); view.onTouchEvent(d3)

        assertTrue("Con la opción desactivada, deslizar hacia arriba desde 'n' debe activar escritura deslizante", view.isGestureInProgress)
        assertFalse("La tecla inicial 'n' debe liberar su estado visual presionado al activar el gesto", keyN.isPressed)

        val d4 = MotionEvent.obtain(200L, 300L, MotionEvent.ACTION_UP, keyU.cx, keyU.cy, 0)
        view.onTouchEvent(d4)
        d1.recycle(); d2.recycle(); d3.recycle(); d4.recycle()

        assertEquals(1, committedGestures)
        assertTrue("Con la opción desactivada no debe emitir 'ñ': $typedChars", typedChars.isEmpty())
    }

    @Test
    fun gestureTrailRenderer_rendersSmoothRibbonAndDissolvesCleanlyAcrossThemes() {
        val renderer = com.example.mantiskeyboard.ui.keyboard.components.GestureTrailRenderer()
        val bmp = android.graphics.Bitmap.createBitmap(1080, 600, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)

        // Trazo con giro de 180 grados ("oso")
        val points = listOf(
            PointF(900f, 120f),
            PointF(540f, 200f),
            PointF(160f, 260f),
            PointF(540f, 220f),
            PointF(900f, 120f)
        )
        val timestamps = listOf(1000L, 1040L, 1080L, 1120L, 1160L)

        // Ventana por tiempo y longitud debe producir un subconjunto válido sin desbordes
        val winCount = renderer.extractWindowedPolyline(points, timestamps, effectiveNowMs = 1160L, maxAgeMs = 260L, maxArcLen = 350f)
        assertTrue("La ventana de estela debe contener al menos 2 puntos", winCount >= 2)

        // Render activo con acento luminoso y acento oscuro
        renderer.drawActiveTrail(canvas, points, timestamps, lastSampleUptimeMs = android.os.SystemClock.uptimeMillis(), accentColor = android.graphics.Color.CYAN, density = 3f)
        renderer.drawActiveTrail(canvas, points, timestamps, lastSampleUptimeMs = android.os.SystemClock.uptimeMillis(), accentColor = android.graphics.Color.BLACK, density = 3f)

        // Render de disolución progresiva
        for (step in listOf(0.0f, 0.35f, 0.75f, 0.99f, 1.0f)) {
            renderer.drawDissolvingTrail(canvas, points, timestamps, snapshotEventTimeMs = 1160L, dissolveProgress = step, accentColor = android.graphics.Color.CYAN, density = 3f)
        }

        bmp.recycle()
    }

    @Test
    fun keyboardView_disablingViewMidDeleteCancelsRepeatLoop() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = KeyboardView(context)
        val widthSpec = MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY)
        val heightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        view.measure(widthSpec, heightSpec)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)

        var deleteCount = 0
        view.listener = object : KeyboardView.Listener {
            override fun onChar(text: String) {}
            override fun onDelete() {
                deleteCount++
                // Simula que onDelete() cerró la búsqueda del panel y deshabilitó KeyboardView antes del ACTION_UP
                view.isEnabled = false
            }
            override fun onEnter() {}
            override fun onLongPressSelect(char: String) {}
            override fun onSymbolPageChange(page: String) {}
        }

        val keyDel = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.DELETE }
        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, keyDel.cx, keyDel.cy, 0)
        view.onTouchEvent(down)
        down.recycle()

        assertEquals("Solo debe dispararse el borrado inicial que cerró la búsqueda", 1, deleteCount)
        shadowOf(Looper.getMainLooper()).idleFor(1500, TimeUnit.MILLISECONDS)
        assertEquals("No debe quedarse el borrado en bucle tras deshabilitar KeyboardView", 1, deleteCount)
    }

    @Test
    fun keyboardViewModel_closingSearchViaDeleteNeverLeaksDeleteToExternalField() {
        val viewModel = KeyboardViewModel()
        val leakedActions = mutableListOf<KeyboardViewModel.Action>()
        viewModel.onActionRequested = { leakedActions.add(it) }

        // 1. Panel de emojis con búsqueda vacía
        viewModel.setCurrentView("emoji")
        viewModel.setEmojiSearchActive(true)
        viewModel.onDelete() // Cierra la búsqueda
        assertFalse(viewModel.isEmojiSearchActive.value)
        viewModel.onDelete() // Repetición tardía de delete antes de soltar el dedo
        viewModel.onDeleteWord()
        viewModel.onCharTyped("a")
        viewModel.onEnter()
        assertTrue("Cerrar búsqueda de emojis no debe filtrar acciones al campo externo: $leakedActions", leakedActions.isEmpty())

        // 2. Panel de contraseñas con búsqueda vacía
        viewModel.setCurrentView("credentials")
        viewModel.setCredentialsSearchActive(true)
        viewModel.onDelete() // Cierra la búsqueda
        assertFalse(viewModel.isCredentialsSearchActive.value)
        viewModel.onDelete()
        viewModel.onDeleteWord()
        assertTrue("Cerrar búsqueda de contraseñas no debe filtrar acciones al campo externo: $leakedActions", leakedActions.isEmpty())
    }

    @Test
    fun keyboardViewModel_leavingEmojiViewWhileSearchingRestoresFullEmojiCatalog() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.example.mantiskeyboard.data.repository.EmojiProvider.initialize(context)

        val viewModel = KeyboardViewModel()
        viewModel.updateRecentEmojis(listOf("😀"))

        viewModel.setCurrentView("emoji")
        viewModel.setEmojiSearchActive(true)
        viewModel.updateEmojiSearchQuery("zzznomatchxyz")

        // Esperar a que la búsqueda sin resultados actualice _filteredEmojiList
        val emptyDeadline = System.currentTimeMillis() + 5_000L
        while (viewModel.filteredEmojiList.value.isNotEmpty() && System.currentTimeMillis() < emptyDeadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue("La búsqueda sin resultados debe vaciar el grid temporalmente", viewModel.filteredEmojiList.value.isEmpty())

        // Simular cierre del teclado sin cerrar antes la búsqueda de emojis
        viewModel.setCurrentView("keyboard")
        // Reabrir el panel de emojis
        viewModel.setCurrentView("emoji")

        val restoreDeadline = System.currentTimeMillis() + 5_000L
        while (viewModel.filteredEmojiList.value.isEmpty() && System.currentTimeMillis() < restoreDeadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }

        val restored = viewModel.filteredEmojiList.value
        assertTrue(
            "Al reabrir emojis tras cerrar el teclado durante una búsqueda debe restaurarse el catálogo completo",
            restored.any { it is com.example.mantiskeyboard.data.repository.EmojiProvider.EmojiGridItem.Header && it.name == "Principales" }
        )
    }
}
