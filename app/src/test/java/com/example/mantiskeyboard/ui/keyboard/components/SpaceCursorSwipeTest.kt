package com.example.mantiskeyboard.ui.keyboard.components

import android.content.Context
import android.view.MotionEvent
import android.view.View.MeasureSpec
import androidx.test.core.app.ApplicationProvider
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
}
