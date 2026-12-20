package com.example.mantiskeyboard.ui.keyboard.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.MotionEvent
import android.view.View
import android.view.View.MeasureSpec
import androidx.test.core.app.ApplicationProvider
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class SpaceCursorSwipeTest {

    private fun buildMeasuredKeyboardView(): Pair<KeyboardView, KeyboardLayoutEngine.Key> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = KeyboardView(context)
        val widthSpec = MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY)
        val heightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        view.measure(widthSpec, heightSpec)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val spaceKey = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.SPACE }
        return view to spaceKey
    }

    @Test
    fun tapSpacebar_commitsSingleSpace() {
        val (view, spaceKey) = buildMeasuredKeyboardView()
        val typed = mutableListOf<String>()
        view.listener = object : KeyboardView.Listener {
            override fun onChar(text: String) { typed.add(text) }
            override fun onDelete() {}
            override fun onEnter() {}
            override fun onLongPressSelect(char: String) {}
            override fun onSymbolPageChange(page: String) {}
        }

        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, spaceKey.cx, spaceKey.cy, 0)
        val up = MotionEvent.obtain(0L, 50L, MotionEvent.ACTION_UP, spaceKey.cx, spaceKey.cy, 0)
        view.onTouchEvent(down)
        view.onTouchEvent(up)
        down.recycle()
        up.recycle()

        assertEquals(listOf(" "), typed)
    }

    @Test
    fun swipeSpacebarToMoveCursor_doesNotCommitSpaceOnRelease() {
        val (view, spaceKey) = buildMeasuredKeyboardView()
        val typed = mutableListOf<String>()
        view.listener = object : KeyboardView.Listener {
            override fun onChar(text: String) { typed.add(text) }
            override fun onDelete() {}
            override fun onEnter() {}
            override fun onLongPressSelect(char: String) {}
            override fun onSymbolPageChange(page: String) {}
        }

        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, spaceKey.cx, spaceKey.cy, 0)
        val move1 = MotionEvent.obtain(0L, 20L, MotionEvent.ACTION_MOVE, spaceKey.cx + 30f, spaceKey.cy, 0)
        val move2 = MotionEvent.obtain(0L, 40L, MotionEvent.ACTION_MOVE, spaceKey.cx + 60f, spaceKey.cy, 0)
        val up = MotionEvent.obtain(0L, 60L, MotionEvent.ACTION_UP, spaceKey.cx + 60f, spaceKey.cy, 0)
        view.onTouchEvent(down)
        view.onTouchEvent(move1)
        view.onTouchEvent(move2)
        view.onTouchEvent(up)
        down.recycle()
        move1.recycle()
        move2.recycle()
        up.recycle()

        assertTrue("Al soltar la barra espaciadora tras deslizar el cursor no debe agregarse un espacio: $typed", typed.isEmpty())
    }

    @Test
    fun swipeSpacebarWhenCursorControlDisabled_commitsSpaceAndDoesNotScrollCursor() {
        val (view, spaceKey) = buildMeasuredKeyboardView()
        view.spacebarCursorControlEnabled = false
        val typed = mutableListOf<String>()
        view.listener = object : KeyboardView.Listener {
            override fun onChar(text: String) { typed.add(text) }
            override fun onDelete() {}
            override fun onEnter() {}
            override fun onLongPressSelect(char: String) {}
            override fun onSymbolPageChange(page: String) {}
        }

        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, spaceKey.cx, spaceKey.cy, 0)
        val move1 = MotionEvent.obtain(0L, 20L, MotionEvent.ACTION_MOVE, spaceKey.cx + 30f, spaceKey.cy, 0)
        val move2 = MotionEvent.obtain(0L, 40L, MotionEvent.ACTION_MOVE, spaceKey.cx + 60f, spaceKey.cy, 0)
        val up = MotionEvent.obtain(0L, 60L, MotionEvent.ACTION_UP, spaceKey.cx + 60f, spaceKey.cy, 0)
        view.onTouchEvent(down)
        view.onTouchEvent(move1)
        view.onTouchEvent(move2)
        view.onTouchEvent(up)
        down.recycle()
        move1.recycle()
        move2.recycle()
        up.recycle()

        assertEquals(listOf(" "), typed)
    }

    @Test
    fun drawSpaceSwipeChevrons_preservesBorderlessStrokeAndKeyOpacity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = KeyboardLayoutEngine().apply { layoutType = "qwerty" }
        val keys = engine.buildLayout(1080f, KeyboardLayoutEngine.LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
        val spaceKey = keys.first { it.type == KeyboardLayoutEngine.KeyType.SPACE }
        val letterKey = keys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR }

        val renderer = KeyboardRenderer(context)
        val dummyView = View(context)
        val bitmap = Bitmap.createBitmap(1080, 600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // 1. Borderless theme with default keyStrokeWidth = 1.0f
        val borderlessTheme = KeyboardTheme(
            id = "default",
            backgroundColor = Color.BLACK,
            keyBackgroundColor = Color.DKGRAY,
            keyBackgroundPressedColor = Color.DKGRAY,
            keyStrokeColor = Color.TRANSPARENT,
            keyStrokeWidth = 1.0f,
            keyTextColor = Color.WHITE
        )
        renderer.applyTheme(borderlessTheme, dummyView)
        renderer.spaceSwipeProgress = 1.0f
        renderer.drawSingleKey(canvas, spaceKey, borderlessTheme, pressed = true, shifted = false, capsLock = false, appliedScale = 1.0f)
        assertEquals(0, Color.alpha(renderer.pStroke.color))
        renderer.drawSingleKey(canvas, letterKey, borderlessTheme, pressed = false, shifted = false, capsLock = false, appliedScale = 1.0f)
        assertEquals(0, Color.alpha(renderer.pStroke.color))

        // 2. Translucent theme (like Glass) with keysOpacity < 1.0f
        val translucentTheme = KeyboardTheme(
            id = "glass",
            backgroundColor = Color.TRANSPARENT,
            keyBackgroundColor = Color.argb(80, 255, 255, 255),
            keyBackgroundPressedColor = Color.argb(160, 255, 255, 255),
            keyStrokeColor = Color.argb(85, 255, 255, 255),
            keyStrokeWidth = 1.0f,
            keyTextColor = Color.WHITE,
            keysOpacity = 0.5f
        )
        renderer.applyTheme(translucentTheme, dummyView)
        renderer.spaceSwipeProgress = 1.0f
        renderer.drawSingleKey(canvas, spaceKey, translucentTheme, pressed = true, shifted = false, capsLock = false, appliedScale = 1.0f)
        // Pressed fill alpha must respect baseAlpha (160) * keysOpacity (0.5) = 80, not jump to 255
        assertEquals(80, renderer.pPress.alpha)
        // Stroke alpha must preserve translucent border (85 * 0.5 = 42), not jump to 255
        assertEquals(42, Color.alpha(renderer.pStroke.color))

        bitmap.recycle()
    }

    @Test
    fun swipeSpacebarWithStraySecondaryTouch_doesNotFireRandomKeys() {
        val (view, spaceKey) = buildMeasuredKeyboardView()
        val letterKey = view.allKeys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "a" }
        val typed = mutableListOf<String>()
        val cursorMoves = mutableListOf<Int>()
        view.listener = object : KeyboardView.Listener {
            override fun onChar(text: String) { typed.add(text) }
            override fun onDelete() {}
            override fun onEnter() {}
            override fun onLongPressSelect(char: String) {}
            override fun onSymbolPageChange(page: String) {}
            override fun onMoveCursor(direction: Int) { cursorMoves.add(direction) }
        }

        val p0 = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val p1 = MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val c0Start = MotionEvent.PointerCoords().apply { x = spaceKey.cx; y = spaceKey.cy; pressure = 1f; size = 1f }
        val c0Moved = MotionEvent.PointerCoords().apply { x = spaceKey.cx + 40f; y = spaceKey.cy; pressure = 1f; size = 1f }
        val c1Letter = MotionEvent.PointerCoords().apply { x = letterKey.cx; y = letterKey.cy; pressure = 1f; size = 1f }

        val evDown = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 1, arrayOf(p0), arrayOf(c0Start), 0, 0, 1f, 1f, 0, 0, 0, 0)
        val evMove = MotionEvent.obtain(0L, 20L, MotionEvent.ACTION_MOVE, 1, arrayOf(p0), arrayOf(c0Moved), 0, 0, 1f, 1f, 0, 0, 0, 0)
        val evStrayDown = MotionEvent.obtain(0L, 30L, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(c0Moved, c1Letter), 0, 0, 1f, 1f, 0, 0, 0, 0)
        val evStrayUp = MotionEvent.obtain(0L, 45L, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(c0Moved, c1Letter), 0, 0, 1f, 1f, 0, 0, 0, 0)
        val evUp = MotionEvent.obtain(0L, 60L, MotionEvent.ACTION_UP, 1, arrayOf(p0), arrayOf(c0Moved), 0, 0, 1f, 1f, 0, 0, 0, 0)

        view.onTouchEvent(evDown)
        view.onTouchEvent(evMove)
        view.onTouchEvent(evStrayDown)
        view.onTouchEvent(evStrayUp)
        view.onTouchEvent(evUp)
        evDown.recycle(); evMove.recycle(); evStrayDown.recycle(); evStrayUp.recycle(); evUp.recycle()

        assertTrue("Debe mover el cursor al deslizar en la barra espaciadora", cursorMoves.isNotEmpty())
        assertTrue("Toques secundarios accidentales durante el deslizamiento del cursor no deben escribir teclas: $typed", typed.isEmpty())

        // Luego escribir una letra normal debe funcionar limpiamente
        val tapDown = MotionEvent.obtain(100L, 100L, MotionEvent.ACTION_DOWN, letterKey.cx, letterKey.cy, 0)
        val tapUp = MotionEvent.obtain(100L, 130L, MotionEvent.ACTION_UP, letterKey.cx, letterKey.cy, 0)
        view.onTouchEvent(tapDown)
        view.onTouchEvent(tapUp)
        tapDown.recycle(); tapUp.recycle()
        assertEquals(listOf("a"), typed)
    }

    @Test
    fun tapPeriodNextToSpacebarWithSmallKeyScale_hitsPeriodNotSpace() {
        val engine = KeyboardLayoutEngine().apply {
            layoutType = "qwerty"
            qwertyKeyScale = 0.70f
        }
        val keys = engine.buildLayout(1080f, KeyboardLayoutEngine.LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
        val periodKey = keys.first { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value == "." }

        // Tocar la zona interior izquierda visual de '.' no debe ser robado por el hitbox expandido de SPACE
        val hit = engine.findKeyAt(periodKey.cx - periodKey.rx * 0.6f, periodKey.cy, keys)
        assertEquals(".", hit?.value)
    }
}
