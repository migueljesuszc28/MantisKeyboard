package com.example.mantiskeyboard.ui.keyboard.components

import com.example.mantiskeyboard.ui.keyboard.components.KeyboardLayoutEngine.LayoutMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class KeyboardLayoutEngineTest {

    private val width = 1080f
    private val epsilon = 0.01f

    private fun qwertyEngine(split: Boolean = false, keyScale: Float = 0.9f) = KeyboardLayoutEngine().apply {
        layoutType = "qwerty"
        isSplitMode = split
        this.keyScale = keyScale
        heightFactor = 1.0f
    }

    @Test
    fun qwertyTotalHeight_isZeroForNonPositiveWidth() {
        assertEquals(0f, qwertyEngine().getQwertyTotalHeight(0f), 0f)
        assertEquals(0f, qwertyEngine().getQwertyTotalHeight(-10f), 0f)
    }

    @Test
    fun qwertyTotalHeight_isIndependentOfSplitModeAndKeyScale() {
        val reference = qwertyEngine().getQwertyTotalHeight(width)
        assertEquals(reference, qwertyEngine(split = true).getQwertyTotalHeight(width), epsilon)
        assertEquals(reference, qwertyEngine(keyScale = 0.5f).getQwertyTotalHeight(width), epsilon)
        assertEquals(reference, qwertyEngine(keyScale = 1.0f).getQwertyTotalHeight(width), epsilon)
    }

    @Test
    fun qwertyTotalHeight_scalesWithHeightFactor() {
        val engine = qwertyEngine()
        val base = engine.getQwertyTotalHeight(width)
        engine.heightFactor = 1.5f
        assertEquals(base * 1.5f, engine.getQwertyTotalHeight(width), epsilon)
    }

    @Test
    fun qwertyKeys_stayWithinTotalHeightInEverySubMode() {
        for (split in listOf(false, true)) {
            val engine = qwertyEngine(split = split)
            val totalHeight = engine.getQwertyTotalHeight(width)
            for (mode in LayoutMode.entries) {
                val keys = engine.buildLayout(width, mode, "basic", 0, shifted = false, capsLock = false)
                assertTrue("No keys for $mode (split=$split)", keys.isNotEmpty())
                val top = keys.minOf { it.cy - it.ry }
                val bottom = keys.maxOf { it.cy + it.ry }
                assertTrue("Top edge out of bounds for $mode (split=$split): $top", top >= -epsilon)
                assertTrue("Bottom edge $bottom exceeds $totalHeight for $mode (split=$split)", bottom <= totalHeight + epsilon)
            }
        }
    }

    @Test
    fun hexTotalHeight_matchesLegacyMeasureFormula() {
        val engine = KeyboardLayoutEngine().apply {
            keyScale = 0.9f
            heightFactor = 1.2f
        }
        val r = engine.getHexR(width)
        val dry = r * engine.keyScale * engine.heightFactor
        val legacy = r * 0.05f * engine.heightFactor + 2 * dry + 4f * r * 1.5f * engine.heightFactor + r * 0.15f * engine.heightFactor
        assertEquals(legacy, engine.getHexTotalHeight(width), epsilon)
        assertEquals(legacy, engine.getTotalHeight(width, LayoutMode.ALPHA), epsilon)
    }

    @Test
    fun numericTotalHeight_matchesLegacyMeasureFormula() {
        val engine = KeyboardLayoutEngine().apply {
            keyScale = 0.8f
            heightFactor = 0.9f
        }
        val r = engine.getNumericR(width)
        val dry = r * engine.keyScale * engine.heightFactor
        val legacy = r * 0.05f * engine.heightFactor + 2 * dry + 3f * r * 1.5f * engine.heightFactor + r * 0.15f * engine.heightFactor
        assertEquals(legacy, engine.getNumericTotalHeight(width), epsilon)
        assertEquals(legacy, engine.getTotalHeight(width, LayoutMode.PURE_NUMERIC), epsilon)
    }

    @Test
    fun totalHeight_isZeroForNonPositiveWidthInAllLayouts() {
        val hex = KeyboardLayoutEngine()
        assertEquals(0f, hex.getHexTotalHeight(0f), 0f)
        assertEquals(0f, hex.getNumericTotalHeight(0f), 0f)
        assertEquals(0f, hex.getTotalHeight(0f, LayoutMode.ALPHA), 0f)
    }

    @Test
    fun heightFactorFor_appliesOrientation() {
        assertEquals(1.0f, KeyboardLayoutEngine.heightFactorFor(50, isLandscape = false), epsilon)
        assertEquals(1.0f * 0.78f, KeyboardLayoutEngine.heightFactorFor(50, isLandscape = true), epsilon)
    }
}
