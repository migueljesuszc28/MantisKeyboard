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

    private fun qwertyEngine(split: Boolean = false, keyScale: Float = 0.9f, showNumberRow: Boolean = false) = KeyboardLayoutEngine().apply {
        layoutType = "qwerty"
        isSplitMode = split
        this.keyScale = keyScale
        heightFactor = 1.0f
        this.showNumberRow = showNumberRow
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
    fun qwertyTotalHeight_increasesWhenNumberRowEnabled() {
        val withoutNumberRow = qwertyEngine(showNumberRow = false).getQwertyTotalHeight(width, LayoutMode.ALPHA)
        val withNumberRow = qwertyEngine(showNumberRow = true).getQwertyTotalHeight(width, LayoutMode.ALPHA)
        val expectedRatio = QWERTY_NUMBER_ROW_HEIGHT_SCALE / QWERTY_HEIGHT_SCALE
        assertEquals(withoutNumberRow * expectedRatio, withNumberRow, epsilon)
    }

    @Test
    fun qwertyTotalHeight_onlyIncreasesForAlphaMode() {
        val engine = qwertyEngine(showNumberRow = true)
        val alphaHeight = engine.getQwertyTotalHeight(width, LayoutMode.ALPHA)
        val numericHeight = engine.getQwertyTotalHeight(width, LayoutMode.NUMERIC)
        val symbolsHeight = engine.getQwertyTotalHeight(width, LayoutMode.SYMBOLS)
        val fontsHeight = engine.getQwertyTotalHeight(width, LayoutMode.FONTS)
        val pureNumericHeight = engine.getQwertyTotalHeight(width, LayoutMode.PURE_NUMERIC)
        val baseHeight = engine.getQwertyBaseHeight(width)

        assertEquals(baseHeight * 1.25f, alphaHeight, epsilon)
        assertEquals(baseHeight, numericHeight, epsilon)
        assertEquals(baseHeight, symbolsHeight, epsilon)
        assertEquals(baseHeight, fontsHeight, epsilon)
        assertEquals(baseHeight, pureNumericHeight, epsilon)
        assertEquals(baseHeight, engine.getTotalHeight(width, LayoutMode.NUMERIC), epsilon)
        assertEquals(baseHeight, engine.getTotalHeight(width, LayoutMode.PURE_NUMERIC), epsilon)
    }

    @Test
    fun qwertyKeySize_remainsIdenticalWhenNumberRowEnabled() {
        val engineWith = qwertyEngine(showNumberRow = true)
        val engineWithout = qwertyEngine(showNumberRow = false)
        val keysWith = engineWith.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
        val keysWithout = engineWithout.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)

        val keyQWith = keysWith.first { it.value == "q" }
        val keyQWithout = keysWithout.first { it.value == "q" }
        assertEquals(keyQWithout.ry, keyQWith.ry, epsilon)
        assertEquals(keyQWithout.rx, keyQWith.rx, epsilon)
    }

    @Test
    fun qwertyRow0_hasNumbersAsFirstLongPressAlternative() {
        for (showNum in listOf(false, true)) {
            val engine = qwertyEngine(showNumberRow = showNum)
            val keys = engine.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
            val expected = listOf(
                "q" to "1",
                "w" to "2",
                "e" to "3",
                "r" to "4",
                "t" to "5",
                "y" to "6",
                "u" to "7",
                "i" to "8",
                "o" to "9",
                "p" to "0"
            )
            for ((char, digit) in expected) {
                val key = keys.first { it.value == char }
                assertTrue("Key $char must have alternatives when showNumberRow=$showNum", key.alternatives.isNotEmpty())
                assertEquals("First alternative for $char must be $digit when showNumberRow=$showNum", digit, key.alternatives.first())
            }
        }
    }

    @Test
    fun qwertyStandardLayout_containsNumberRowOnlyWhenEnabled() {
        val engineWith = qwertyEngine(showNumberRow = true)
        val keysWith = engineWith.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
        val numberRowValues = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
        val digitsInWith = keysWith.map { it.value }.filter { it in numberRowValues }
        assertEquals(numberRowValues, digitsInWith)
        // Verify the number row keys are placed at the top (row 0)
        val numRowKeys = keysWith.filter { it.value in numberRowValues }
        val letterKeys = keysWith.filter { (it.value == "q") || (it.value == "p") }
        assertTrue(numRowKeys.all { numKey -> letterKeys.all { letterKey -> numKey.cy < letterKey.cy } })

        val engineWithout = qwertyEngine(showNumberRow = false)
        val keysWithout = engineWithout.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
        val digitsInWithout = keysWithout.map { it.value }.filter { it in numberRowValues }
        assertTrue("ALPHA keys must not contain number row digits when showNumberRow is false", digitsInWithout.isEmpty())
        assertEquals("q", keysWithout.first().value)
    }

    @Test
    fun hexLayout_ignoresShowNumberRow() {
        val hexWithout = KeyboardLayoutEngine().apply { showNumberRow = false }
        val hexWith = KeyboardLayoutEngine().apply { showNumberRow = true }
        assertEquals(hexWithout.getTotalHeight(width, LayoutMode.ALPHA), hexWith.getTotalHeight(width, LayoutMode.ALPHA), epsilon)
        val keysWithout = hexWithout.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
        val keysWith = hexWith.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
        assertEquals(keysWithout.size, keysWith.size)
    }

    @Test
    fun qwertyKeys_stayWithinTotalHeightInEverySubMode() {
        for (split in listOf(false, true)) {
            for (showNum in listOf(false, true)) {
                val engine = qwertyEngine(split = split, showNumberRow = showNum)
                for (mode in LayoutMode.entries) {
                    val totalHeight = engine.getTotalHeight(width, mode)
                    val keys = engine.buildLayout(width, mode, "basic", 0, shifted = false, capsLock = false)
                    assertTrue("No keys for $mode (split=$split, showNum=$showNum)", keys.isNotEmpty())
                    val top = keys.minOf { it.cy - it.ry }
                    val bottom = keys.maxOf { it.cy + it.ry }
                    assertTrue("Top edge out of bounds for $mode (split=$split, showNum=$showNum): $top", top >= -epsilon)
                    assertTrue("Bottom edge $bottom exceeds $totalHeight for $mode (split=$split, showNum=$showNum)", bottom <= totalHeight + epsilon)
                }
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

    @Test
    fun toggleKeys_haveCorrectValuesAndAlternativesInAllModesAndLayouts() {
        val layoutTypes = listOf("qwerty", "hexagonal")
        val splitOptions = listOf(false, true)
        val showNumOptions = listOf(false, true)

        for (layout in layoutTypes) {
            for (split in splitOptions) {
                for (showNum in showNumOptions) {
                    val engine = KeyboardLayoutEngine().apply {
                        layoutType = layout
                        isSplitMode = split
                        showNumberRow = showNum
                    }

                    for (mode in LayoutMode.entries) {
                        val keys = engine.buildLayout(width, mode, "basic", 0, shifted = false, capsLock = false)
                        val toggleKeys = keys.filter { it.type == KeyboardLayoutEngine.KeyType.TOGGLE }
                        assertTrue("Expected at least one TOGGLE key for layout=$layout, mode=$mode, split=$split", toggleKeys.isNotEmpty())

                        for (key in toggleKeys) {
                            val expectedAlternatives = when (mode) {
                                LayoutMode.ALPHA -> listOf("123", "#+=", "𝔉")
                                LayoutMode.NUMERIC -> listOf("123", "#+=", "𝔉")
                                LayoutMode.SYMBOLS -> listOf("?123", "123", "𝔉")
                                LayoutMode.PURE_NUMERIC -> listOf("?123", "#+=", "𝔉")
                                LayoutMode.FONTS -> listOf("?123", "123", "#+=")
                            }

                            if (mode == LayoutMode.ALPHA) {
                                assertEquals("TOGGLE display in ALPHA should be ?123 ($layout, split=$split)", "?123", key.display)
                                assertEquals("TOGGLE value in ALPHA should be ?123 ($layout, split=$split)", "?123", key.value)
                            } else {
                                assertEquals("TOGGLE display in $mode should be ABC ($layout, split=$split)", "ABC", key.display)
                                assertEquals("TOGGLE value in $mode should be ABC ($layout, split=$split)", "ABC", key.value)
                            }
                            assertEquals(
                                "TOGGLE alternatives in $mode ($layout, split=$split)",
                                expectedAlternatives,
                                key.alternatives
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun fontLayout_hasExactly26AlphabetKeysWithoutDuplicates() {
        val engine = KeyboardLayoutEngine()
        engine.fontPages = LayoutRegistry.fontPages
        val width = 1080f

        for (lang in listOf("es", "en")) {
            engine.language = lang
            val keys = engine.buildLayout(width, LayoutMode.FONTS, "basic", 0, shifted = false, capsLock = false)
            val charKeys = keys.filter { it.type == KeyboardLayoutEngine.KeyType.CHAR }
            assertEquals("Font layout should have exactly 26 character keys for language=$lang", 26, charKeys.size)

            val charValues = charKeys.map { it.value }
            val uniqueValues = charValues.toSet()
            assertEquals("Font layout characters should all be distinct (no duplicates) for language=$lang", 26, uniqueValues.size)
        }
    }

    @Test
    fun hexAndQwertyKeyScales_areIndependent() {
        val engine = KeyboardLayoutEngine().apply {
            hexKeyScale = 0.6f
            qwertyKeyScale = 1.0f
            layoutType = "default"
        }
        val hexKeysSmall = engine.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
        val hexSampleSmall = hexKeysSmall.first { it.type == KeyboardLayoutEngine.KeyType.CHAR }

        engine.layoutType = "qwerty"
        val qwertyKeysLarge = engine.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
        val qwertySampleLarge = qwertyKeysLarge.first { it.type == KeyboardLayoutEngine.KeyType.CHAR }

        // Changing qwertyKeyScale must not affect hexagonal key dimensions
        engine.qwertyKeyScale = 0.5f
        val qwertyKeysSmall = engine.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
        val qwertySampleSmall = qwertyKeysSmall.first { it.type == KeyboardLayoutEngine.KeyType.CHAR }
        assertTrue(qwertySampleSmall.rx < qwertySampleLarge.rx)
        assertTrue(qwertySampleSmall.ry < qwertySampleLarge.ry)

        engine.layoutType = "default"
        val hexKeysAfterQwertyChange = engine.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
        val hexSampleAfter = hexKeysAfterQwertyChange.first { it.type == KeyboardLayoutEngine.KeyType.CHAR }
        assertEquals(hexSampleSmall.rx, hexSampleAfter.rx, epsilon)
        assertEquals(hexSampleSmall.ry, hexSampleAfter.ry, epsilon)

        // Changing hexKeyScale must affect hexagonal keys without changing qwerty keys
        engine.hexKeyScale = 0.95f
        val hexKeysLarge = engine.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
        val hexSampleLarge = hexKeysLarge.first { it.type == KeyboardLayoutEngine.KeyType.CHAR }
        assertTrue(hexSampleLarge.rx > hexSampleSmall.rx)
        assertTrue(hexSampleLarge.ry > hexSampleSmall.ry)

        engine.layoutType = "qwerty"
        val qwertyAfterHexChange = engine.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
            .first { it.type == KeyboardLayoutEngine.KeyType.CHAR }
        assertEquals(qwertySampleSmall.rx, qwertyAfterHexChange.rx, epsilon)
        assertEquals(qwertySampleSmall.ry, qwertyAfterHexChange.ry, epsilon)
    }

    @Test
    fun hexAndQwertyCornerCurvatures_areIndependentAndPropagatedToKeys() {
        val engine = KeyboardLayoutEngine().apply {
            hexCornerRounding = 0f
            qwertyCornerFactor = 0.85f
            layoutType = "default"
        }
        val hexSharpKey = engine.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
            .first { it.type == KeyboardLayoutEngine.KeyType.CHAR }
        assertEquals(0f, hexSharpKey.cornerRounding, epsilon)

        engine.layoutType = "qwerty"
        val qwertyRoundedKey = engine.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
            .first { it.type == KeyboardLayoutEngine.KeyType.CHAR }
        assertEquals(0.85f, qwertyRoundedKey.cornerFactor, epsilon)

        engine.hexCornerRounding = 0.45f
        engine.qwertyCornerFactor = 0f

        val qwertySharpKey = engine.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
            .first { it.type == KeyboardLayoutEngine.KeyType.CHAR }
        assertEquals(0f, qwertySharpKey.cornerFactor, epsilon)

        engine.layoutType = "default"
        val hexRoundedKey = engine.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
            .first { it.type == KeyboardLayoutEngine.KeyType.CHAR }
        assertEquals(0.45f, hexRoundedKey.cornerRounding, epsilon)
    }

    @Test
    fun qwertyHorizontalGaps_areConsistentAcrossRowsAndSubModes() {
        val scales = listOf(0.5f, 0.9f, 1.0f)
        for (scale in scales) {
            for (mode in LayoutMode.entries) {
                val engine = KeyboardLayoutEngine().apply {
                    layoutType = "qwerty"
                    language = "es"
                    isSplitMode = false
                    qwertyKeyScale = scale
                    fontPages = LayoutRegistry.fontPages
                }
                val keys = engine.buildLayout(width, mode, "basic", 0, shifted = false, capsLock = false)
                val rows = keys.groupBy { kotlin.math.round(it.cy * 10f) / 10f }
                    .entries
                    .sortedBy { it.key }
                    .map { entry -> entry.value.sortedBy { it.cx } }

                val expectedRowCount = if (mode == LayoutMode.ALPHA && engine.showNumberRow) 5 else 4
                assertEquals("Expected $expectedRowCount rows in $mode (scale=$scale)", expectedRowCount, rows.size)

                val row0 = rows[0]
                val expectedGap = (row0[1].cx - row0[1].rx) - (row0[0].cx + row0[0].rx)
                val expectedLeftEdge = row0.first().cx - row0.first().rx
                val expectedRightEdge = row0.last().cx + row0.last().rx

                for ((rowIdx, row) in rows.withIndex()) {
                    val isIndentedNineKeyRow = mode == LayoutMode.FONTS && rowIdx == 1
                    if (!isIndentedNineKeyRow) {
                        assertEquals(
                            "Left edge mismatch on row $rowIdx in $mode (scale=$scale)",
                            expectedLeftEdge,
                            row.first().cx - row.first().rx,
                            epsilon
                        )
                        assertEquals(
                            "Right edge mismatch on row $rowIdx in $mode (scale=$scale)",
                            expectedRightEdge,
                            row.last().cx + row.last().rx,
                            epsilon
                        )
                    }
                    for (i in 0 until row.size - 1) {
                        val gap = (row[i + 1].cx - row[i + 1].rx) - (row[i].cx + row[i].rx)
                        assertEquals(
                            "Gap mismatch between '${row[i].display}' and '${row[i + 1].display}' on row $rowIdx in $mode (scale=$scale)",
                            expectedGap,
                            gap,
                            epsilon
                        )
                    }
                }
            }
        }
    }

    @Test
    fun qwertySplitModeBottomRowGaps_matchRow0GapWithinEachSide() {
        val modes = listOf(LayoutMode.ALPHA, LayoutMode.NUMERIC, LayoutMode.SYMBOLS, LayoutMode.FONTS)
        for (scale in listOf(0.5f, 0.9f, 1.0f)) {
            for (mode in modes) {
                val engine = KeyboardLayoutEngine().apply {
                    layoutType = "qwerty"
                    language = "es"
                    isSplitMode = true
                    qwertyKeyScale = scale
                    fontPages = LayoutRegistry.fontPages
                }
                val keys = engine.buildLayout(width, mode, "basic", 0, shifted = false, capsLock = false)
                val rows = keys.groupBy { kotlin.math.round(it.cy * 10f) / 10f }
                    .entries
                    .sortedBy { it.key }
                    .map { entry -> entry.value.sortedBy { it.cx } }

                val row0 = rows[0]
                val expectedGap = (row0[1].cx - row0[1].rx) - (row0[0].cx + row0[0].rx)
                val expectedLeftEdge = row0.first().cx - row0.first().rx
                val expectedRightEdge = row0.last().cx + row0.last().rx

                val bottomRow = rows.last()
                assertEquals(7, bottomRow.size)
                assertEquals(expectedLeftEdge, bottomRow.first().cx - bottomRow.first().rx, epsilon)
                assertEquals(expectedRightEdge, bottomRow.last().cx + bottomRow.last().rx, epsilon)

                // Left group: indices 0..3, Right group: indices 4..6 (split gap is between 3 and 4)
                for (i in listOf(0, 1, 2, 4, 5)) {
                    val gap = (bottomRow[i + 1].cx - bottomRow[i + 1].rx) - (bottomRow[i].cx + bottomRow[i].rx)
                    assertEquals(
                        "Split bottom row gap mismatch between '${bottomRow[i].display}' and '${bottomRow[i + 1].display}' in $mode (scale=$scale)",
                        expectedGap,
                        gap,
                        epsilon
                    )
                }
            }
        }
    }

    @Test
    fun letterA_includesFeminineOrdinalInLongPressAlternatives() {
        val registryAlts = LayoutRegistry.longPressAlternatives['a'] ?: emptyList()
        assertTrue("LayoutRegistry 'a' must contain 'ª'", "ª" in registryAlts)

        for (layout in listOf("qwerty", "hexagonal")) {
            val engine = KeyboardLayoutEngine().apply {
                layoutType = layout
                longPressAlternatives = LayoutRegistry.longPressAlternatives
            }
            val keys = engine.buildLayout(width, LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
            val keyA = keys.first { it.value == "a" }
            assertTrue("Key 'a' in $layout layout must contain 'ª' alternative", "ª" in keyA.alternatives)
        }
    }

    @Test
    fun hexNumericLayout_fillsTopRowWith8KeysAndReorganizesRows() {
        for (split in listOf(false, true)) {
            val engine = KeyboardLayoutEngine().apply {
                layoutType = "hexagonal"
                isSplitMode = split
                longPressAlternatives = LayoutRegistry.longPressAlternatives
            }
            val keys = engine.buildLayout(width, LayoutMode.NUMERIC, "basic", 0, shifted = false, capsLock = false)
            val rows = keys.groupBy { kotlin.math.round(it.cy * 10f) / 10f }
                .entries
                .sortedBy { it.key }
                .map { entry -> entry.value.sortedBy { it.cx } }

            assertEquals(5, rows.size)
            assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8"), rows[0].map { it.value })
            assertEquals(listOf("9", "0", "-", "+", "=", "/", "%"), rows[1].map { it.value })
            assertEquals(listOf("@", "#", "$", "_", "&", "(", ")", "*"), rows[2].map { it.value })
            assertEquals(listOf("\"", "'", ":", ".", "?"), rows[3].filter { it.type == KeyboardLayoutEngine.KeyType.CHAR }.map { it.value })

            // Row 0 edges must align with Row 2 (8 full columns) in both normal and split modes
            assertEquals(rows[2].first().cx, rows[0].first().cx, epsilon)
            assertEquals(rows[2].last().cx, rows[0].last().cx, epsilon)
        }
    }

    @Test
    fun hexSymbolLayout_fillsTopRowWith8KeysAndRendersAll28SymbolsPerPage() {
        for (split in listOf(false, true)) {
            for ((pageName, expectedSymbols) in LayoutRegistry.symbolPages) {
                val engine = KeyboardLayoutEngine().apply {
                    layoutType = "hexagonal"
                    isSplitMode = split
                    symbolPages = LayoutRegistry.symbolPages
                    longPressAlternatives = LayoutRegistry.longPressAlternatives
                }
                val keys = engine.buildLayout(width, LayoutMode.SYMBOLS, pageName, 0, shifted = false, capsLock = false)
                val rows = keys.groupBy { kotlin.math.round(it.cy * 10f) / 10f }
                    .entries
                    .sortedBy { it.key }
                    .map { entry -> entry.value.sortedBy { it.cx } }

                assertEquals("Expected 5 rows for page=$pageName (split=$split)", 5, rows.size)
                assertEquals("Row 0 must have 8 keys for page=$pageName", 8, rows[0].size)
                assertEquals("Row 1 must have 7 keys for page=$pageName", 7, rows[1].size)
                assertEquals("Row 2 must have 8 keys for page=$pageName", 8, rows[2].size)
                assertEquals(
                    "Row 3 must have 5 char keys for page=$pageName",
                    5,
                    rows[3].count { it.type == KeyboardLayoutEngine.KeyType.CHAR }
                )

                val renderedSymbols = rows.take(4).flatten()
                    .filter { it.type == KeyboardLayoutEngine.KeyType.CHAR }
                    .map { it.value }
                assertEquals("All 28 symbols must be rendered for page=$pageName", expectedSymbols, renderedSymbols)

                assertEquals(rows[2].first().cx, rows[0].first().cx, epsilon)
                assertEquals(rows[2].last().cx, rows[0].last().cx, epsilon)
            }
        }
    }
}
