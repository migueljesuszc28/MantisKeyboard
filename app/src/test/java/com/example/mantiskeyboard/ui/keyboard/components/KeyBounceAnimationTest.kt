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
class KeyBounceAnimationTest {

    private fun createDummyKey(label: String = "a"): KeyboardLayoutEngine.Key {
        return KeyboardLayoutEngine.Key(
            display = label,
            type = KeyboardLayoutEngine.KeyType.CHAR,
            value = label,
            cx = 100f,
            cy = 100f,
            rx = 40f,
            ry = 50f,
            isRectangular = true
        )
    }

    private fun buildMeasuredKeyboardView(): KeyboardView {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = KeyboardView(context)
        val widthSpec = MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY)
        val heightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        view.measure(widthSpec, heightSpec)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        return view
    }

    @Test
    fun startPress_immediatelyCompressesAndReachesTarget() {
        val key = createDummyKey("a")
        KeyBouncePhysics.startPress(key)

        // Compresión inmediata en el mismo frame (0 lag)
        assertTrue(key.currentScale <= KeyBouncePhysics.INSTANT_PRESS_SCALE)

        var finished = false
        for (frame in 0 until 30) {
            finished = KeyBouncePhysics.step(key, 0.016f)
            if (finished || frame == 29) break
        }
        assertTrue(finished)
        assertEquals(KeyBouncePhysics.SCALE_PRESSED, key.currentScale, 0.0001f)
    }

    @Test
    fun subVsyncQuickTap_stillProducesFullBounceAndSettlesAtRest() {
        val key = createDummyKey("s")

        // Tap ultrarrápido: DOWN y UP ocurren antes del primer frame
        KeyBouncePhysics.startPress(key)
        KeyBouncePhysics.startRelease(key)

        assertTrue(key.currentScale <= KeyBouncePhysics.QUICK_TAP_RELEASE_SCALE)

        var minScale = key.currentScale
        var maxScale = key.currentScale
        var finished = false
        for (frame in 0 until 60) {
            finished = KeyBouncePhysics.step(key, 0.016f)
            if (key.currentScale < minScale) minScale = key.currentScale
            if (key.currentScale > maxScale) maxScale = key.currentScale
            if (finished) break
        }

        assertTrue("El tap rápido debe comprimirse lo suficiente: minScale=$minScale", minScale <= 0.87f)
        assertTrue("El tap rápido debe tener rebote visible (>1.0): maxScale=$maxScale", maxScale > 1.005f)
        assertTrue("La animación debe converger en <60 frames", finished)
        assertEquals(KeyBouncePhysics.SCALE_REST, key.currentScale, 0.0001f)
    }

    @Test
    fun consecutiveRapidTapsOnSameKey_retriggerCleanly() {
        val key = createDummyKey("l")

        KeyBouncePhysics.startPress(key)
        KeyBouncePhysics.startRelease(key)
        repeat(4) { KeyBouncePhysics.step(key, 0.016f) }

        // Segundo toque mientras todavía está rebotando
        KeyBouncePhysics.startPress(key)
        assertTrue(key.currentScale <= KeyBouncePhysics.INSTANT_PRESS_SCALE)
        assertEquals(KeyBouncePhysics.SCALE_PRESSED, key.targetScale, 0.0001f)

        KeyBouncePhysics.startRelease(key)
        assertTrue(key.currentScale <= KeyBouncePhysics.QUICK_TAP_RELEASE_SCALE)

        var settled = false
        for (frame in 0 until 60) {
            settled = KeyBouncePhysics.step(key, 0.016f)
            if (settled) break
        }
        assertTrue(settled)
        assertEquals(KeyBouncePhysics.SCALE_REST, key.currentScale, 0.0001f)
    }

    @Test
    fun variableFrameRatesAndStalls_remainBoundedAndConverge() {
        val deltas = floatArrayOf(0.004f, 0.0083f, 0.0166f, 0.033f, 0.250f)
        for (dt in deltas) {
            val key = createDummyKey("k")
            KeyBouncePhysics.startPress(key)
            KeyBouncePhysics.startRelease(key)
            var settled = false
            var step = 0
            while (step < 200) {
                settled = KeyBouncePhysics.step(key, dt)
                assertTrue("Escala fuera de rango en dt=$dt: ${key.currentScale}", key.currentScale in 0.75f..1.12f)
                if (settled) break
                step++
            }
            assertTrue("No convergió con dt=$dt", settled)
            assertEquals(KeyBouncePhysics.SCALE_REST, key.currentScale, 0.0001f)
        }
    }

    @Test
    fun keyboardView_fastSubFrameAndRolloverTaps_triggerBounceOnEveryKey() {
        val view = buildMeasuredKeyboardView()
        val charKeys = view.allKeys.filter { it.type == KeyboardLayoutEngine.KeyType.CHAR }
        assertTrue(charKeys.size >= 3)
        val k1 = charKeys[0]
        val k2 = charKeys[5]
        val k3 = charKeys[10]

        // 1. Tap ultrarrápido (0ms entre DOWN y UP) en k1
        val d1 = MotionEvent.obtain(0L, 10L, MotionEvent.ACTION_DOWN, k1.cx, k1.cy, 0)
        val u1 = MotionEvent.obtain(0L, 12L, MotionEvent.ACTION_UP, k1.cx, k1.cy, 0)
        view.onTouchEvent(d1)
        assertTrue("k1 debe comprimirse al pulsar", k1.currentScale <= KeyBouncePhysics.INSTANT_PRESS_SCALE)
        view.onTouchEvent(u1)
        assertTrue("k1 debe conservar compresión inicial de rebote tras tap ultrarrápido", k1.currentScale <= KeyBouncePhysics.QUICK_TAP_RELEASE_SCALE)
        d1.recycle()
        u1.recycle()

        // 2. Rollover multitáctil rápido: k2 DOWN -> k3 POINTER_DOWN -> k2 POINTER_UP -> k3 UP
        val d2 = MotionEvent.obtain(100L, 100L, MotionEvent.ACTION_DOWN, k2.cx, k2.cy, 0)
        view.onTouchEvent(d2)
        assertTrue("k2 debe comprimirse al pulsar", k2.currentScale <= KeyBouncePhysics.INSTANT_PRESS_SCALE)

        val pProps = arrayOf(
            MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER },
            MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER }
        )
        val pCoords = arrayOf(
            MotionEvent.PointerCoords().apply { x = k2.cx; y = k2.cy },
            MotionEvent.PointerCoords().apply { x = k3.cx; y = k3.cy }
        )
        val d3 = MotionEvent.obtain(
            100L, 110L,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            2, pProps, pCoords, 0, 0, 1f, 1f, 0, 0, 0, 0
        )
        view.onTouchEvent(d3)
        assertTrue("k3 debe comprimirse en rollover multitáctil", k3.currentScale <= KeyBouncePhysics.INSTANT_PRESS_SCALE)

        val u2 = MotionEvent.obtain(
            100L, 115L,
            MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            2, pProps, pCoords, 0, 0, 1f, 1f, 0, 0, 0, 0
        )
        view.onTouchEvent(u2)
        assertTrue("k2 debe quedar listo para rebotar al soltar en rollover", k2.currentScale <= KeyBouncePhysics.QUICK_TAP_RELEASE_SCALE)
        assertEquals(KeyBouncePhysics.SCALE_REST, k2.targetScale, 0.0001f)

        // Nota: en Android, cuando solo queda el puntero 1, se envía ACTION_UP con pointerId 1
        val singleProp = arrayOf(MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val singleCoord = arrayOf(MotionEvent.PointerCoords().apply { x = k3.cx; y = k3.cy })
        val u3Pointer1 = MotionEvent.obtain(
            100L, 125L, MotionEvent.ACTION_UP,
            1, singleProp, singleCoord, 0, 0, 1f, 1f, 0, 0, 0, 0
        )
        view.onTouchEvent(u3Pointer1)
        assertTrue("k3 debe quedar listo para rebotar al soltar", k3.currentScale <= KeyBouncePhysics.QUICK_TAP_RELEASE_SCALE)
        assertEquals(KeyBouncePhysics.SCALE_REST, k3.targetScale, 0.0001f)

        d2.recycle(); d3.recycle(); u2.recycle(); u3Pointer1.recycle()
    }
}
