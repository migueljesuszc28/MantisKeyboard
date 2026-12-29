package com.example.mantiskeyboard.ui.keyboard.components

import android.graphics.Path
import kotlin.math.*

/** Escala de la altura total del teclado QWERTY respecto a la del hexagonal (más compacto, estilo Gboard, 4 filas). */
internal const val QWERTY_HEIGHT_SCALE = 0.93f

/** Escala de la altura total del teclado QWERTY con fila de números (5 filas) manteniendo exactamente la misma altura por fila (1.25x). */
internal const val QWERTY_NUMBER_ROW_HEIGHT_SCALE = QWERTY_HEIGHT_SCALE * 1.25f

/** Fracción de la altura de cada fila que ocupa la tecla QWERTY (el resto es el espacio entre filas). */
private const val QWERTY_KEY_FILL = 0.90f

/**
 * Escala de tecla de referencia con la que se calcula la altura del teclado QWERTY.
 * Decisión: la altura QWERTY NO depende del ajuste de tamaño de tecla (cada fila ocupa totalH / 4 y el tamaño de
 * tecla solo cambia el relleno dentro de la fila). Equivale al valor por defecto (90 %), así que la altura por
 * defecto no cambia.
 */
private const val QWERTY_REFERENCE_KEY_SCALE = 0.90f

/** Componentes de la altura de la cuadrícula hexagonal, expresados en múltiplos del radio y del factor de altura. */
private const val HEX_TOP_PADDING = 0.05f
private const val HEX_ROW_PITCH = 1.5f
private const val HEX_BOTTOM_PADDING = 0.15f

/** Multiplicador del factor de altura cuando el dispositivo está en horizontal. */
private const val LANDSCAPE_HEIGHT_FACTOR = 0.78f

class KeyboardLayoutEngine {

    enum class KeyType { CHAR, SHIFT, DELETE, ENTER, SPACE, TOGGLE, SYMBOLS_TOGGLE, SYMBOL_PAGE, EMOJI, CLIPBOARD, FUNCTIONS, FONT_PAGE, LANGUAGE }
    enum class LayoutMode { ALPHA, NUMERIC, SYMBOLS, PURE_NUMERIC, FONTS }

    data class Key(
        val display: String,
        val type: KeyType,
        val value: String = "",
        val alternatives: List<String> = emptyList(),
        val cx: Float,
        val cy: Float,
        val rx: Float,
        val ry: Float,
        val gapLeft: Boolean = true,
        val gapRight: Boolean = true,
        val isHalfLeft: Boolean = false,
        val isHalfRight: Boolean = false,
        var keyScale: Float = 0.90f,
        val isRectangular: Boolean = false,
        val cornerRounding: Float = 0.28f,
        val cornerFactor: Float = 1.0f
    ) {
        val path: Path = Path()
        val strokePath: Path = Path()
        val bounds: android.graphics.RectF = android.graphics.RectF()
        var currentScale = 1.0f
        var scaleVelocity = 0.0f
        var targetScale = 1.0f
        var isPressed = false
        var flatReleaseUntilUptimeMs: Long = 0L

        private var fullRx: Float = rx
        private var fullRy: Float = ry
        private var hexLimitRight: Float = rx * 0.8660254f
        private var hexLimitLeft: Float = -rx * 0.8660254f
        private var hexActiveRight: Float = rx * 0.8660254f
        private var hexActiveLeft: Float = rx * 0.8660254f

        init {
            updatePath()
        }

        fun updatePath() {
            fullRy = if (keyScale > 0f) ry / keyScale else ry
            // Para teclas rectangulares anchas (Espaciador, Shift, Delete, Enter), rx incluye múltiples columnas
            // menos halfGap; limitar la expansión horizontal a min(rx, ry) evita invadir teclas vecinas.
            fullRx = if (keyScale > 0f) {
                if (isRectangular) {
                    val maxPad = min(rx, ry) * (1f / keyScale - 1f)
                    min(rx / keyScale, rx + maxPad)
                } else {
                    rx / keyScale
                }
            } else {
                rx
            }
            val s32 = 0.8660254f
            val r = rx * s32
            val rFull = fullRx * s32
            hexActiveRight = if (gapRight) r else rFull
            hexActiveLeft = if (gapLeft) r else rFull
            hexLimitRight = hexActiveRight
            hexLimitLeft = -hexActiveLeft

            path.reset()
            strokePath.reset()
            if (isRectangular) {
                val factor = cornerFactor.coerceIn(0f, 1f)
                val rxCorner = when (type) {
                    KeyType.TOGGLE, KeyType.ENTER -> min(rx, ry) * (0.60f * factor)
                    else -> min(rx, ry) * factor
                }

                bounds.set(cx - rx, cy - ry, cx + rx, cy + ry)
                path.addRoundRect(bounds, rxCorner, rxCorner, Path.Direction.CW)
                strokePath.addRoundRect(bounds, rxCorner, rxCorner, Path.Direction.CW)
                return
            }
            val h = ry

            val rounding = cornerRounding.coerceIn(0f, 0.50f)
            val overlap = 0.4f // Solapamiento para evitar líneas de anti-aliasing
            fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

            if (isHalfLeft) {
                val margin = rFull - r
                val edgeX = cx + margin
                val p0x = cx; val p0y = cy - h
                val p1x = if (gapRight) cx + r else cx + rFull + overlap; val p1y = cy - h / 2f
                val p2x = if (gapRight) cx + r else cx + rFull + overlap; val p2y = cy + h / 2f
                val p3x = cx; val p3y = cy + h

                if (rounding <= 0.001f) {
                    path.moveTo(edgeX, cy - h)
                    strokePath.moveTo(edgeX, cy - h)
                    path.lineTo(p1x, p1y)
                    strokePath.lineTo(p1x, p1y)
                    path.lineTo(p2x, p2y)
                    if (gapRight) strokePath.lineTo(p2x, p2y) else strokePath.moveTo(p2x, p2y)
                    path.lineTo(edgeX, cy + h)
                    strokePath.lineTo(edgeX, cy + h)
                    path.lineTo(edgeX, cy - h)
                    strokePath.lineTo(edgeX, cy - h)
                } else {
                    val startX = edgeX; val startY = cy - h + (h * rounding)
                    path.moveTo(startX, startY)
                    strokePath.moveTo(startX, startY)

                    path.quadTo(edgeX, cy - h, lerp(edgeX, p1x, rounding), lerp(cy - h, p1y, rounding))
                    strokePath.quadTo(edgeX, cy - h, lerp(edgeX, p1x, rounding), lerp(cy - h, p1y, rounding))

                    path.lineTo(lerp(p1x, p0x, rounding), lerp(p1y, p0y, rounding))
                    strokePath.lineTo(lerp(p1x, p0x, rounding), lerp(p1y, p0y, rounding))

                    if (gapRight) {
                        path.quadTo(p1x, p1y, lerp(p1x, p2x, rounding), lerp(p1y, p2y, rounding))
                        strokePath.quadTo(p1x, p1y, lerp(p1x, p2x, rounding), lerp(p1y, p2y, rounding))
                    } else {
                        path.lineTo(p1x, p1y); path.lineTo(lerp(p1x, p2x, rounding), lerp(p1y, p2y, rounding))
                        strokePath.lineTo(p1x, p1y); strokePath.moveTo(p2x, p2y)
                    }

                    path.lineTo(lerp(p2x, p1x, rounding), lerp(p2y, p1y, rounding))
                    if (gapRight) strokePath.lineTo(lerp(p2x, p1x, rounding), lerp(p2y, p1y, rounding))

                    if (gapRight) {
                        path.quadTo(p2x, p2y, lerp(p2x, p3x, rounding), lerp(p2y, p3y, rounding))
                        strokePath.quadTo(p2x, p2y, lerp(p2x, p3x, rounding), lerp(p2y, p3y, rounding))
                    } else {
                        path.lineTo(p2x, p2y); path.lineTo(lerp(p2x, p3x, rounding), lerp(p2y, p3y, rounding))
                        strokePath.lineTo(p2x, p2y)
                    }

                    path.lineTo(lerp(p3x, p2x, rounding), lerp(p3y, p2y, rounding))
                    strokePath.lineTo(lerp(p3x, p2x, rounding), lerp(p3y, p2y, rounding))

                    path.quadTo(edgeX, cy + h, edgeX, cy + h - (h * rounding))
                    strokePath.quadTo(edgeX, cy + h, edgeX, cy + h - (h * rounding))

                    path.lineTo(edgeX, cy - h + (h * rounding))
                    strokePath.lineTo(edgeX, cy - h + (h * rounding))
                }

            } else if (isHalfRight) {
                val margin = rFull - r
                val edgeX = cx - margin
                val p3x = cx; val p3y = cy + h
                val p4x = if (gapLeft) cx - r else cx - rFull - overlap; val p4y = cy + h / 2f
                val p5x = if (gapLeft) cx - r else cx - rFull - overlap; val p5y = cy - h / 2f
                val p0x = cx; val p0y = cy - h

                if (rounding <= 0.001f) {
                    path.moveTo(edgeX, cy + h)
                    strokePath.moveTo(edgeX, cy + h)
                    path.lineTo(p4x, p4y)
                    strokePath.lineTo(p4x, p4y)
                    path.lineTo(p5x, p5y)
                    if (gapLeft) strokePath.lineTo(p5x, p5y) else strokePath.moveTo(p5x, p5y)
                    path.lineTo(edgeX, cy - h)
                    strokePath.lineTo(edgeX, cy - h)
                    path.lineTo(edgeX, cy + h)
                    strokePath.lineTo(edgeX, cy + h)
                } else {
                    val startX = edgeX; val startY = cy + h - (h * rounding)
                    path.moveTo(startX, startY)
                    strokePath.moveTo(startX, startY)

                    path.quadTo(edgeX, cy + h, lerp(edgeX, p4x, rounding), lerp(cy + h, p4y, rounding))
                    strokePath.quadTo(edgeX, cy + h, lerp(edgeX, p4x, rounding), lerp(cy + h, p4y, rounding))

                    path.lineTo(lerp(p4x, p3x, rounding), lerp(p4y, p3y, rounding))
                    strokePath.lineTo(lerp(p4x, p3x, rounding), lerp(p4y, p3y, rounding))

                    if (gapLeft) {
                        path.quadTo(p4x, p4y, lerp(p4x, p5x, rounding), lerp(p4y, p5y, rounding))
                        strokePath.quadTo(p4x, p4y, lerp(p4x, p5x, rounding), lerp(p4y, p5y, rounding))
                    } else {
                        path.lineTo(p4x, p4y); path.lineTo(lerp(p4x, p5x, rounding), lerp(p4y, p5y, rounding))
                        strokePath.lineTo(p4x, p4y); strokePath.moveTo(p5x, p5y)
                    }

                    path.lineTo(lerp(p5x, p4x, rounding), lerp(p5y, p4y, rounding))
                    if (gapLeft) strokePath.lineTo(lerp(p5x, p4x, rounding), lerp(p5y, p4y, rounding))

                    if (gapLeft) {
                        path.quadTo(p5x, p5y, lerp(p5x, p0x, rounding), lerp(p5y, p0y, rounding))
                        strokePath.quadTo(p5x, p5y, lerp(p5x, p0x, rounding), lerp(p5y, p0y, rounding))
                    } else {
                        path.lineTo(p5x, p5y); path.lineTo(lerp(p5x, p0x, rounding), lerp(p5y, p0y, rounding))
                        strokePath.lineTo(p5x, p5y)
                    }

                    path.lineTo(lerp(p0x, p5x, rounding), lerp(p0y, p5y, rounding))
                    strokePath.lineTo(lerp(p0x, p5x, rounding), lerp(p0y, p5y, rounding))

                    path.quadTo(edgeX, cy - h, edgeX, cy - h + (h * rounding))
                    strokePath.quadTo(edgeX, cy - h, edgeX, cy - h + (h * rounding))

                    path.lineTo(edgeX, cy + h - (h * rounding))
                    strokePath.lineTo(edgeX, cy + h - (h * rounding))
                }

            } else {
                val px = FloatArray(6)
                val py = FloatArray(6)
                px[0] = cx; py[0] = cy - h
                px[1] = if (gapRight) cx + r else cx + rFull + overlap; py[1] = cy - h / 2f
                px[2] = if (gapRight) cx + r else cx + rFull + overlap; py[2] = cy + h / 2f
                px[3] = cx; py[3] = cy + h
                px[4] = if (gapLeft) cx - r else cx - rFull - overlap; py[4] = cy + h / 2f
                px[5] = if (gapLeft) cx - r else cx - rFull - overlap; py[5] = cy - h / 2f

                if (rounding <= 0.001f) {
                    path.moveTo(px[0], py[0])
                    strokePath.moveTo(px[0], py[0])
                    for (i in 0..5) {
                        val next = (i + 1) % 6
                        path.lineTo(px[next], py[next])
                        val isSharedEdge = when (i) {
                            1 -> !gapRight
                            4 -> !gapLeft
                            else -> false
                        }
                        if (isSharedEdge) {
                            strokePath.moveTo(px[next], py[next])
                        } else {
                            strokePath.lineTo(px[next], py[next])
                        }
                    }
                } else {
                    val startX = lerp(px[0], px[5], rounding)
                    val startY = lerp(py[0], py[5], rounding)
                    path.moveTo(startX, startY)
                    strokePath.moveTo(startX, startY)

                    for (i in 0..5) {
                        val next = (i + 1) % 6
                        val useRound = when (i) {
                            1, 2 -> gapRight
                            4, 5 -> gapLeft
                            else -> true
                        }

                        if (useRound) {
                            path.quadTo(px[i], py[i], lerp(px[i], px[next], rounding), lerp(py[i], py[next], rounding))
                            strokePath.quadTo(px[i], py[i], lerp(px[i], px[next], rounding), lerp(py[i], py[next], rounding))
                        } else {
                            path.lineTo(px[i], py[i])
                            path.lineTo(lerp(px[i], px[next], rounding), lerp(py[i], py[next], rounding))
                            strokePath.lineTo(px[i], py[i])
                        }

                        val isSharedEdge = when (i) {
                            1 -> !gapRight
                            4 -> !gapLeft
                            else -> false
                        }

                        if (isSharedEdge) {
                            path.lineTo(lerp(px[next], px[i], rounding), lerp(py[next], py[i], rounding))
                            strokePath.moveTo(px[next], py[next])
                        } else {
                            if (i < 5) {
                                path.lineTo(lerp(px[next], px[i], rounding), lerp(py[next], py[i], rounding))
                                strokePath.lineTo(lerp(px[next], px[i], rounding), lerp(py[next], py[i], rounding))
                            } else {
                                path.lineTo(startX, startY)
                                strokePath.lineTo(startX, startY)
                            }
                        }
                    }
                }
            }
            path.close()
            path.computeBounds(bounds, true)
        }

        fun contains(x: Float, y: Float): Boolean {
            if (isRectangular) {
                return abs(x - cx) <= fullRx && abs(y - cy) <= fullRy
            }
            val dx = x - cx
            val dy = abs(y - cy)
            if (dx > hexLimitRight || dx < hexLimitLeft || dy > fullRy) return false

            val activeR = if (dx >= 0f) hexActiveRight else hexActiveLeft
            return dy * activeR + abs(dx) * (fullRy * 0.5f) <= fullRy * activeR
        }
    }

    var hexKeyScale: Float = 0.90f
    var qwertyKeyScale: Float = 0.90f
    var hexCornerRounding: Float = 0.28f
    var qwertyCornerFactor: Float = 1.0f

    var keyScale: Float
        get() = if (layoutType == "qwerty") qwertyKeyScale else hexKeyScale
        set(value) {
            hexKeyScale = value
            qwertyKeyScale = value
        }

    var heightFactor: Float = 1.0f
    var language: String = "es"
    var layoutType: String = "default"
    var showNumberRow: Boolean = true
    var isSplitMode: Boolean = false
    var splitGapRatio: Float = 0.18f
    var longPressAlternatives: Map<Char, List<String>> = emptyMap()
    var symbolPages: Map<String, List<String>> = emptyMap()
    var fontPages: List<List<String>> = emptyList()

    companion object {
        /** Factor de altura a partir del porcentaje de altura configurado ([heightPercent]) y la orientación. */
        fun heightFactorFor(heightPercent: Int, isLandscape: Boolean): Float {
            val baseFactor = 0.7f + (heightPercent / 100f) * 0.6f
            return if (isLandscape) baseFactor * LANDSCAPE_HEIGHT_FACTOR else baseFactor
        }
    }

    private fun hexRadiusForWidth(availableWidth: Float): Float = (availableWidth / 8.0f) / sqrt(3.0f)

    fun getHexR(vw: Float): Float {
        if (vw <= 0) return 0f
        val gapWidth = if (isSplitMode) vw * splitGapRatio else 0f
        return hexRadiusForWidth(vw - gapWidth)
    }

    /** Altura de una cuadrícula hexagonal de radio [r] con [rows] filas completas y teclas escaladas por [scale]. */
    private fun hexGridHeight(r: Float, rows: Float, scale: Float): Float =
        r * heightFactor * (HEX_TOP_PADDING + 2f * scale + rows * HEX_ROW_PITCH + HEX_BOTTOM_PADDING)

    /** Altura total del teclado hexagonal (4 filas completas). */
    fun getHexTotalHeight(vw: Float): Float {
        if (vw <= 0) return 0f
        return hexGridHeight(getHexR(vw), 4f, hexKeyScale)
    }

    /** Altura total del teclado hexagonal en modo numérico puro (misma altura que el teclado principal). */
    fun getNumericTotalHeight(vw: Float): Float {
        if (vw <= 0) return 0f
        return getHexTotalHeight(vw)
    }

    /** Altura base del teclado QWERTY estándar de 4 filas. */
    fun getQwertyBaseHeight(vw: Float): Float {
        if (vw <= 0) return 0f
        return hexGridHeight(hexRadiusForWidth(vw), 4f, QWERTY_REFERENCE_KEY_SCALE) * QWERTY_HEIGHT_SCALE
    }

    /**
     * Altura total del contenedor en modo QWERTY.
     * Solo el teclado QWERTY principal (LayoutMode.ALPHA) añade la 5ª fila (x 1.25) cuando la fila de números
     * está activada, manteniendo exactamente el mismo tamaño de tecla.
     * Los demás sub-modos (numérico, símbolos, fuentes) tienen 4 filas y usan la altura base estándar.
     */
    fun getQwertyTotalHeight(vw: Float, layoutMode: LayoutMode = LayoutMode.ALPHA): Float {
        if (vw <= 0) return 0f
        val scale = if (showNumberRow && layoutMode == LayoutMode.ALPHA) {
            QWERTY_NUMBER_ROW_HEIGHT_SCALE
        } else {
            QWERTY_HEIGHT_SCALE
        }
        return hexGridHeight(hexRadiusForWidth(vw), 4f, QWERTY_REFERENCE_KEY_SCALE) * scale
    }

    /** Altura total del teclado para él [layoutType] y [layoutMode] actuales; única fuente de verdad para la medición. */
    fun getTotalHeight(vw: Float, layoutMode: LayoutMode): Float = when {
        layoutType == "qwerty" -> getQwertyTotalHeight(vw, layoutMode)
        layoutMode == LayoutMode.PURE_NUMERIC -> getNumericTotalHeight(vw)
        else -> getHexTotalHeight(vw)
    }

    /** Geometría de filas compartida por todos los sub-modos QWERTY. */
    private class QwertyRowMetrics(val rowHeight: Float, val keyHalfHeight: Float) {
        fun centerY(row: Int): Float = (row + 0.5f) * rowHeight
    }

    private fun qwertyRowMetrics(vw: Float): QwertyRowMetrics {
        val rowHeight = getQwertyBaseHeight(vw) / 4.0f
        return QwertyRowMetrics(rowHeight, (rowHeight / 2.0f) * QWERTY_KEY_FILL * qwertyKeyScale)
    }

    fun getNumericR(vw: Float, scale: Float = 0.85f): Float {
        if (vw <= 0) return 0f
        val gapWidth = if (isSplitMode) vw * splitGapRatio else 0f
        val availableWidth = vw - gapWidth
        return (availableWidth / (6.0f / scale)) / sqrt(3.0f)
    }

    private fun getColumnX(
        c: Float,
        centerCol: Float,
        u: Float,
        hw: Float,
        gapWidth: Float,
        gridCenterCol: Float = 3.5f
    ): Float {
        if (gapWidth <= 0f) {
            return u / 2f + (c - centerCol) * hw
        }
        val maxCol = gridCenterCol * 2f
        return if (c <= centerCol) {
            (c + (gridCenterCol - centerCol) + 0.5f) * hw
        } else {
            u - ((maxCol - c) + (centerCol - gridCenterCol) + 0.5f) * hw
        }
    }

    fun buildLayout(vw: Float, layoutMode: LayoutMode, symbolPage: String, fontPage: Int, shifted: Boolean, capsLock: Boolean): List<Key> {
        val keys = mutableListOf<Key>()
        when (layoutMode) {
            LayoutMode.ALPHA -> {
                if (layoutType == "qwerty") {
                    buildStandardQwertyLayout(vw, keys)
                } else {
                    buildHexLayout(vw, keys)
                }
            }
            LayoutMode.NUMERIC -> {
                if (layoutType == "qwerty") {
                    buildStandardQwertyNumericLayout(vw, keys)
                } else {
                    buildHexNumericLayout(vw, keys)
                }
            }
            LayoutMode.PURE_NUMERIC -> {
                if (layoutType == "qwerty") {
                    buildStandardQwertyPureNumericLayout(vw, keys)
                } else {
                    buildHexPureNumericLayout(vw, keys)
                }
            }
            LayoutMode.FONTS -> {
                if (layoutType == "qwerty") {
                    buildStandardQwertyFontsLayout(vw, keys, fontPage, shifted, capsLock)
                } else {
                    buildHexFontsLayout(vw, keys, fontPage, shifted, capsLock)
                }
            }
            LayoutMode.SYMBOLS -> {
                if (layoutType == "qwerty") {
                    buildStandardQwertySymbolsLayout(vw, keys, symbolPage)
                } else {
                    buildHexSymbolLayout(vw, keys, symbolPage)
                }
            }
        }
        return keys
    }

    private fun buildStandardQwertyLayout(vw: Float, keys: MutableList<Key>) {
        val u = vw
        val rowMetrics = qwertyRowMetrics(u)
        val rowOffset = if (showNumberRow) 1 else 0

        val gapWidth = if (isSplitMode) u * splitGapRatio else 0f
        val availW = u - gapWidth
        val keyW = availW / 10.0f
        val dr = (keyW / 2.0f) * 0.95f * qwertyKeyScale
        val halfGap = (keyW / 2.0f) - dr

        val dry = rowMetrics.keyHalfHeight

        fun ry(row: Int) = rowMetrics.centerY(row)

        fun getRectX(c: Float): Float {
            if (gapWidth <= 0f) {
                return (c + 0.5f) * keyW
            }
            return if (c < 5.0f) {
                (c + 0.5f) * keyW
            } else {
                u - ((10.0f - c - 1.0f) + 0.5f) * keyW
            }
        }

        // --- OPTIONAL NUMBER ROW: 1 2 3 4 5 6 7 8 9 0 ---
        if (showNumberRow) {
            val numRow = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
            numRow.forEachIndexed { i, l ->
                keys += Key(
                    display = l,
                    type = KeyType.CHAR,
                    value = l,
                    alternatives = longPressAlternatives[l[0]] ?: emptyList(),
                    cx = getRectX(i.toFloat()),
                    cy = ry(0),
                    rx = dr,
                    ry = dry,
                    keyScale = qwertyKeyScale,
                    isRectangular = true,
                    cornerFactor = qwertyCornerFactor
                )
            }
        }

        // --- ROW 0 (+ rowOffset): Q W E R T Y U I O P ---
        val row0 = listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p")
        val row0Digits = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
        row0.forEachIndexed { i, l ->
            val digit = row0Digits[i]
            val existingAlts = longPressAlternatives[l[0]] ?: emptyList()
            val alts = if (existingAlts.contains(digit)) {
                listOf(digit) + existingAlts.filter { it != digit }
            } else {
                listOf(digit) + existingAlts
            }
            keys += Key(
                display = l,
                type = KeyType.CHAR,
                value = l,
                alternatives = alts,
                cx = getRectX(i.toFloat()),
                cy = ry(0 + rowOffset),
                rx = dr,
                ry = dry,
                keyScale = qwertyKeyScale,
                isRectangular = true,
                cornerFactor = qwertyCornerFactor
            )
        }

        // --- ROW 1 (+ rowOffset): A S D F G H J K L (Ñ in ES) ---
        val isEs = language == "es"
        val row1 = if (isEs) {
            listOf("a", "s", "d", "f", "g", "h", "j", "k", "l", "ñ")
        } else {
            listOf("a", "s", "d", "f", "g", "h", "j", "k", "l")
        }

        if (isEs) {
            row1.forEachIndexed { i, l ->
                keys += Key(
                    display = l,
                    type = KeyType.CHAR,
                    value = l,
                    alternatives = longPressAlternatives[l[0]] ?: emptyList(),
                    cx = getRectX(i.toFloat()),
                    cy = ry(1 + rowOffset),
                    rx = dr,
                    ry = dry,
                    keyScale = qwertyKeyScale,
                    isRectangular = true,
                    cornerFactor = qwertyCornerFactor
                )
            }
        } else {
            row1.forEachIndexed { i, l ->
                val colX = if (gapWidth <= 0f) {
                    keyW * 0.5f + (i + 0.5f) * keyW
                } else {
                    if (i < 5) (i + 0.5f) * keyW + keyW * 0.25f
                    else u - ((9f - i - 1f) + 0.5f) * keyW - keyW * 0.25f
                }
                keys += Key(
                    display = l,
                    type = KeyType.CHAR,
                    value = l,
                    alternatives = longPressAlternatives[l[0]] ?: emptyList(),
                    cx = colX,
                    cy = ry(1 + rowOffset),
                    rx = dr,
                    ry = dry,
                    keyScale = qwertyKeyScale,
                    isRectangular = true,
                    cornerFactor = qwertyCornerFactor
                )
            }
        }

        // --- ROW 2 (+ rowOffset): SHIFT + Z X C V B N M + DELETE ---
        val shiftW = keyW * 1.50f
        val drShift = shiftW / 2.0f - halfGap
        val shiftCxLeft = shiftW / 2.0f
        val deleteCxRight = u - shiftW / 2.0f

        keys += Key(
            display = "⇧",
            type = KeyType.SHIFT,
            value = "SHIFT",
            alternatives = emptyList(),
            cx = shiftCxLeft,
            cy = ry(2 + rowOffset),
            rx = drShift,
            ry = dry,
            keyScale = qwertyKeyScale,
            isRectangular = true,
            cornerFactor = qwertyCornerFactor
        )

        val row2Chars = listOf("z", "x", "c", "v", "b", "n", "m")
        val middleAvailW = availW - (shiftW * 2.0f)
        val middleKeyW = middleAvailW / 7.0f
        val drMiddle = middleKeyW / 2.0f - halfGap

        row2Chars.forEachIndexed { i, l ->
            val colX = if (gapWidth <= 0f) {
                shiftW + (i + 0.5f) * middleKeyW
            } else {
                if (i < 4) shiftW + (i + 0.5f) * middleKeyW
                else u - shiftW - ((7f - i - 1f) + 0.5f) * middleKeyW
            }
            keys += Key(
                display = l,
                type = KeyType.CHAR,
                value = l,
                alternatives = longPressAlternatives[l[0]] ?: emptyList(),
                cx = colX,
                cy = ry(2 + rowOffset),
                rx = drMiddle,
                ry = dry,
                keyScale = qwertyKeyScale,
                isRectangular = true,
                cornerFactor = qwertyCornerFactor
            )
        }

        keys += Key(
            display = "⌫",
            type = KeyType.DELETE,
            value = "DELETE",
            alternatives = emptyList(),
            cx = deleteCxRight,
            cy = ry(2 + rowOffset),
            rx = drShift,
            ry = dry,
            keyScale = qwertyKeyScale,
            isRectangular = true,
            cornerFactor = qwertyCornerFactor
        )

        // --- ROW 3 (+ rowOffset): ?123 + , + 😀 + Space + . + ↩ ---
        val toggleW = keyW * 1.50f
        val drToggle = toggleW / 2.0f - halfGap

        val commaW = keyW * 1.0f
        val drComma = commaW / 2.0f - halfGap

        val emojiW = keyW * 1.0f
        val drEmoji = emojiW / 2.0f - halfGap

        val periodW = keyW * 1.0f
        val drPeriod = periodW / 2.0f - halfGap

        val enterW = keyW * 1.50f
        val drEnter = enterW / 2.0f - halfGap

        val bottomRowY = ry(3 + rowOffset)

        if (isSplitMode) {
            val leftSpaceW = keyW * 1.5f
            val drSpaceL = leftSpaceW / 2.0f - halfGap

            val xToggle = toggleW / 2.0f
            val xComma = toggleW + commaW / 2.0f
            val xEmoji = toggleW + commaW + emojiW / 2.0f
            val xSpaceL = toggleW + commaW + emojiW + leftSpaceW / 2.0f

            keys += Key("?123", KeyType.TOGGLE, "?123", listOf("123", "#+=", "𝔉"), cx = xToggle, cy = bottomRowY, rx = drToggle, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(",", KeyType.CHAR, ",", longPressAlternatives[','] ?: emptyList(), cx = xComma, cy = bottomRowY, rx = drComma, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("😀", KeyType.EMOJI, "EMOJI", emptyList(), cx = xEmoji, cy = bottomRowY, rx = drEmoji, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = xSpaceL, cy = bottomRowY, rx = drSpaceL, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)

            val rightSpaceW = keyW * 2.5f
            val drSpaceR = rightSpaceW / 2.0f - halfGap

            val xEnter = u - enterW / 2.0f
            val xPeriod = u - enterW - periodW / 2.0f
            val xSpaceR = u - enterW - periodW - rightSpaceW / 2.0f

            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = xSpaceR, cy = bottomRowY, rx = drSpaceR, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(".", KeyType.CHAR, ".", longPressAlternatives['.'] ?: emptyList(), cx = xPeriod, cy = bottomRowY, rx = drPeriod, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("↩", KeyType.ENTER, "ENTER", emptyList(), cx = xEnter, cy = bottomRowY, rx = drEnter, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        } else {
            val spaceW = u - (toggleW + commaW + emojiW + periodW + enterW)
            val drSpace = spaceW / 2.0f - halfGap

            val xToggle = toggleW / 2.0f
            val xComma = toggleW + commaW / 2.0f
            val xEmoji = abcWOrToggleEnd(toggleW, commaW, emojiW)
            val xSpace = toggleW + commaW + emojiW + spaceW / 2.0f
            val xPeriod = toggleW + commaW + emojiW + spaceW + periodW / 2.0f
            val xEnter = u - enterW / 2.0f

            keys += Key("?123", KeyType.TOGGLE, "?123", listOf("123", "#+=", "𝔉"), cx = xToggle, cy = bottomRowY, rx = drToggle, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(",", KeyType.CHAR, ",", longPressAlternatives[','] ?: emptyList(), cx = xComma, cy = bottomRowY, rx = drComma, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("😀", KeyType.EMOJI, "EMOJI", emptyList(), cx = xEmoji, cy = bottomRowY, rx = drEmoji, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = xSpace, cy = bottomRowY, rx = drSpace, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(".", KeyType.CHAR, ".", longPressAlternatives['.'] ?: emptyList(), cx = xPeriod, cy = bottomRowY, rx = drPeriod, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("↩", KeyType.ENTER, "ENTER", emptyList(), cx = xEnter, cy = bottomRowY, rx = drEnter, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        }
    }

    private fun abcWOrToggleEnd(toggleW: Float, commaW: Float, emojiW: Float): Float = toggleW + commaW + emojiW / 2.0f

    private fun buildStandardQwertyNumericLayout(vw: Float, keys: MutableList<Key>) {
        val u = vw
        val rowMetrics = qwertyRowMetrics(u)

        val gapWidth = if (isSplitMode) u * splitGapRatio else 0f
        val availW = u - gapWidth
        val keyW = availW / 10.0f
        val dr = (keyW / 2.0f) * 0.95f * qwertyKeyScale
        val halfGap = (keyW / 2.0f) - dr

        val dry = rowMetrics.keyHalfHeight

        fun ry(row: Int) = rowMetrics.centerY(row)

        fun getRectX(c: Float): Float {
            if (gapWidth <= 0f) {
                return (c + 0.5f) * keyW
            }
            return if (c < 5.0f) {
                (c + 0.5f) * keyW
            } else {
                u - ((10.0f - c - 1.0f) + 0.5f) * keyW
            }
        }

        // --- ROW 0: 1 2 3 4 5 6 7 8 9 0 ---
        val row0 = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
        row0.forEachIndexed { i, l ->
            keys += Key(l, KeyType.CHAR, l, longPressAlternatives[l[0]] ?: emptyList(), cx = getRectX(i.toFloat()), cy = ry(0), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        }

        // --- ROW 1: @ # $ _ & - + ( ) / ---
        val row1 = listOf("@", "#", "$", "_", "&", "-", "+", "(", ")", "/")
        row1.forEachIndexed { i, l ->
            keys += Key(l, KeyType.CHAR, l, if (l.length == 1) longPressAlternatives[l[0]] ?: emptyList() else emptyList(), cx = getRectX(i.toFloat()), cy = ry(1), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        }

        // --- ROW 2: #+= (1.5w) + 7 symbol keys (1.0w each) + ⌫ (1.5w) ---
        val leftToggleW = keyW * 1.50f
        val drLeftToggle = leftToggleW / 2.0f - halfGap
        val xLeftToggle = leftToggleW / 2.0f
        val xDeleteRight = u - leftToggleW / 2.0f

        keys += Key(
            display = "#+=",
            type = KeyType.SYMBOLS_TOGGLE,
            value = "#+=",
            alternatives = emptyList(),
            cx = xLeftToggle,
            cy = ry(2),
            rx = drLeftToggle,
            ry = dry,
            keyScale = qwertyKeyScale,
            isRectangular = true,
            cornerFactor = qwertyCornerFactor
        )

        val middleAvailW = availW - (leftToggleW * 2.0f)
        val middleKeyW = middleAvailW / 7.0f
        val drMiddle = middleKeyW / 2.0f - halfGap

        val row2Syms = listOf("*", "\"", "'", ":", ";", "!", "?")
        row2Syms.forEachIndexed { i, l ->
            val colX = if (gapWidth <= 0f) {
                leftToggleW + (i + 0.5f) * middleKeyW
            } else {
                if (i < 4) leftToggleW + (i + 0.5f) * middleKeyW
                else u - leftToggleW - ((7f - i - 1f) + 0.5f) * middleKeyW
            }
            keys += Key(
                display = l,
                type = KeyType.CHAR,
                value = l,
                alternatives = if (l.length == 1) longPressAlternatives[l[0]] ?: emptyList() else emptyList(),
                cx = colX,
                cy = ry(2),
                rx = drMiddle,
                ry = dry,
                keyScale = qwertyKeyScale,
                isRectangular = true,
                cornerFactor = qwertyCornerFactor
            )
        }

        keys += Key(
            display = "⌫",
            type = KeyType.DELETE,
            value = "DELETE",
            alternatives = emptyList(),
            cx = xDeleteRight,
            cy = ry(2),
            rx = drLeftToggle,
            ry = dry,
            keyScale = qwertyKeyScale,
            isRectangular = true,
            cornerFactor = qwertyCornerFactor
        )

        // --- ROW 3: ABC + , + 😀 + Space + . + ↩ ---
        val abcW = keyW * 1.50f
        val drAbc = abcW / 2.0f - halfGap
        val commaW = keyW * 1.0f
        val drComma = commaW / 2.0f - halfGap
        val emojiW = keyW * 1.0f
        val drEmoji = emojiW / 2.0f - halfGap
        val periodW = keyW * 1.0f
        val drPeriod = periodW / 2.0f - halfGap
        val enterW = keyW * 1.50f
        val drEnter = enterW / 2.0f - halfGap

        if (isSplitMode) {
            val leftSpaceW = keyW * 1.5f
            val drSpaceL = leftSpaceW / 2.0f - halfGap

            val xAbc = abcW / 2.0f
            val xComma = abcW + commaW / 2.0f
            val xEmoji = abcW + commaW + emojiW / 2.0f
            val xSpaceL = abcW + commaW + emojiW + leftSpaceW / 2.0f

            keys += Key("ABC", KeyType.TOGGLE, "ABC", listOf("123", "#+=", "𝔉"), cx = xAbc, cy = ry(3), rx = drAbc, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(",", KeyType.CHAR, ",", longPressAlternatives[','] ?: emptyList(), cx = xComma, cy = ry(3), rx = drComma, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("😀", KeyType.EMOJI, "EMOJI", emptyList(), cx = xEmoji, cy = ry(3), rx = drEmoji, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = xSpaceL, cy = ry(3), rx = drSpaceL, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)

            val rightSpaceW = keyW * 2.5f
            val drSpaceR = rightSpaceW / 2.0f - halfGap

            val xEnter = u - enterW / 2.0f
            val xPeriod = u - enterW - periodW / 2.0f
            val xSpaceR = u - enterW - periodW - rightSpaceW / 2.0f

            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = xSpaceR, cy = ry(3), rx = drSpaceR, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(".", KeyType.CHAR, ".", longPressAlternatives['.'] ?: emptyList(), cx = xPeriod, cy = ry(3), rx = drPeriod, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("↩", KeyType.ENTER, "ENTER", emptyList(), cx = xEnter, cy = ry(3), rx = drEnter, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        } else {
            val spaceW = u - (abcW + commaW + emojiW + periodW + enterW)
            val drSpace = spaceW / 2.0f - halfGap

            val xAbc = abcW / 2.0f
            val xComma = abcW + commaW / 2.0f
            val xEmoji = abcW + commaW + emojiW / 2.0f
            val xSpace = abcW + commaW + emojiW + spaceW / 2.0f
            val xPeriod = abcW + commaW + emojiW + spaceW + periodW / 2.0f
            val xEnter = u - enterW / 2.0f

            keys += Key("ABC", KeyType.TOGGLE, "ABC", listOf("123", "#+=", "𝔉"), cx = xAbc, cy = ry(3), rx = drAbc, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(",", KeyType.CHAR, ",", longPressAlternatives[','] ?: emptyList(), cx = xComma, cy = ry(3), rx = drComma, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("😀", KeyType.EMOJI, "EMOJI", emptyList(), cx = xEmoji, cy = ry(3), rx = drEmoji, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = xSpace, cy = ry(3), rx = drSpace, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(".", KeyType.CHAR, ".", longPressAlternatives['.'] ?: emptyList(), cx = xPeriod, cy = ry(3), rx = drPeriod, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("↩", KeyType.ENTER, "ENTER", emptyList(), cx = xEnter, cy = ry(3), rx = drEnter, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        }
    }

    private fun buildStandardQwertySymbolsLayout(vw: Float, keys: MutableList<Key>, symbolPage: String) {
        val u = vw
        val rowMetrics = qwertyRowMetrics(u)

        val gapWidth = if (isSplitMode) u * splitGapRatio else 0f
        val availW = u - gapWidth
        val keyW = availW / 10.0f
        val dr = (keyW / 2.0f) * 0.95f * qwertyKeyScale
        val halfGap = (keyW / 2.0f) - dr

        val dry = rowMetrics.keyHalfHeight

        fun ry(row: Int) = rowMetrics.centerY(row)

        fun getRectX(c: Float): Float {
            if (gapWidth <= 0f) {
                return (c + 0.5f) * keyW
            }
            return if (c < 5.0f) {
                (c + 0.5f) * keyW
            } else {
                u - ((10.0f - c - 1.0f) + 0.5f) * keyW
            }
        }

        val symbols = symbolPages[symbolPage] ?: symbolPages["basic"] ?: emptyList()
        var idx = 0
        fun nextSym(): String = if (idx < symbols.size) symbols[idx++] else ""

        for (i in 0 until 10) {
            val s = nextSym()
            keys += Key(s, KeyType.CHAR, s, if (s.length == 1) longPressAlternatives[s[0]] ?: emptyList() else emptyList(), cx = getRectX(i.toFloat()), cy = ry(0), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        }

        for (i in 0 until 10) {
            val s = nextSym()
            keys += Key(s, KeyType.CHAR, s, if (s.length == 1) longPressAlternatives[s[0]] ?: emptyList() else emptyList(), cx = getRectX(i.toFloat()), cy = ry(1), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        }

        // --- ROW 2: ?123 (1.5w) + 7 symbol keys (1.0w each, con % y sin < >) + ⌫ (1.5w) ---
        val leftToggleW = keyW * 1.50f
        val drLeftToggle = leftToggleW / 2.0f - halfGap
        val xLeftToggle = leftToggleW / 2.0f
        val xDeleteRight = u - leftToggleW / 2.0f

        keys += Key(
            display = "?123",
            type = KeyType.SYMBOLS_TOGGLE,
            value = "?123",
            alternatives = emptyList(),
            cx = xLeftToggle,
            cy = ry(2),
            rx = drLeftToggle,
            ry = dry,
            keyScale = qwertyKeyScale,
            isRectangular = true,
            cornerFactor = qwertyCornerFactor
        )

        val middleAvailW = availW - (leftToggleW * 2.0f)
        val middleKeyW = middleAvailW / 7.0f
        val drMiddle = middleKeyW / 2.0f - halfGap

        val row2Symbols = buildList(7) {
            add("%")
            while (idx < symbols.size && size < 7) {
                val sym = nextSym()
                if (sym != "<" && sym != ">") {
                    add(sym)
                }
            }
            while (size < 7) add("")
        }
        row2Symbols.forEachIndexed { i, s ->
            val colX = if (gapWidth <= 0f) {
                leftToggleW + (i + 0.5f) * middleKeyW
            } else {
                if (i < 4) leftToggleW + (i + 0.5f) * middleKeyW
                else u - leftToggleW - ((7f - i - 1f) + 0.5f) * middleKeyW
            }
            keys += Key(
                display = s,
                type = KeyType.CHAR,
                value = s,
                alternatives = if (s.length == 1) longPressAlternatives[s[0]] ?: emptyList() else emptyList(),
                cx = colX,
                cy = ry(2),
                rx = drMiddle,
                ry = dry,
                keyScale = qwertyKeyScale,
                isRectangular = true,
                cornerFactor = qwertyCornerFactor
            )
        }

        keys += Key(
            display = "⌫",
            type = KeyType.DELETE,
            value = "DELETE",
            alternatives = emptyList(),
            cx = xDeleteRight,
            cy = ry(2),
            rx = drLeftToggle,
            ry = dry,
            keyScale = qwertyKeyScale,
            isRectangular = true,
            cornerFactor = qwertyCornerFactor
        )

        // --- ROW 3: ABC + < + 123 + Space + > + ↩ ---
        val abcW = keyW * 1.50f
        val drAbc = abcW / 2.0f - halfGap
        val leftAngleW = keyW * 1.0f
        val drLeftAngle = leftAngleW / 2.0f - halfGap
        val pureNumW = keyW * 1.0f
        val drPureNum = pureNumW / 2.0f - halfGap
        val rightAngleW = keyW * 1.0f
        val drRightAngle = rightAngleW / 2.0f - halfGap
        val enterW = keyW * 1.50f
        val drEnter = enterW / 2.0f - halfGap

        if (isSplitMode) {
            val leftSpaceW = keyW * 1.5f
            val drSpaceL = leftSpaceW / 2.0f - halfGap

            val xAbc = abcW / 2.0f
            val xLeftAngle = abcW + leftAngleW / 2.0f
            val xPureNum = abcW + leftAngleW + pureNumW / 2.0f
            val xSpaceL = abcW + leftAngleW + pureNumW + leftSpaceW / 2.0f

            keys += Key("ABC", KeyType.TOGGLE, "ABC", listOf("?123", "123", "𝔉"), cx = xAbc, cy = ry(3), rx = drAbc, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("<", KeyType.CHAR, "<", longPressAlternatives['<'] ?: emptyList(), cx = xLeftAngle, cy = ry(3), rx = drLeftAngle, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("123", KeyType.SYMBOLS_TOGGLE, "123", emptyList(), cx = xPureNum, cy = ry(3), rx = drPureNum, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = xSpaceL, cy = ry(3), rx = drSpaceL, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)

            val rightSpaceW = keyW * 2.5f
            val drSpaceR = rightSpaceW / 2.0f - halfGap

            val xEnter = u - enterW / 2.0f
            val xRightAngle = u - enterW - rightAngleW / 2.0f
            val xSpaceR = u - enterW - rightAngleW - rightSpaceW / 2.0f

            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = xSpaceR, cy = ry(3), rx = drSpaceR, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(">", KeyType.CHAR, ">", longPressAlternatives['>'] ?: emptyList(), cx = xRightAngle, cy = ry(3), rx = drRightAngle, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("↩", KeyType.ENTER, "ENTER", emptyList(), cx = xEnter, cy = ry(3), rx = drEnter, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        } else {
            val spaceW = u - (abcW + leftAngleW + pureNumW + rightAngleW + enterW)
            val drSpace = spaceW / 2.0f - halfGap

            val xAbc = abcW / 2.0f
            val xLeftAngle = abcW + leftAngleW / 2.0f
            val xPureNum = abcW + leftAngleW + pureNumW / 2.0f
            val xSpace = abcW + leftAngleW + pureNumW + spaceW / 2.0f
            val xRightAngle = abcW + leftAngleW + pureNumW + spaceW + rightAngleW / 2.0f
            val xEnter = u - enterW / 2.0f

            keys += Key("ABC", KeyType.TOGGLE, "ABC", listOf("?123", "123", "𝔉"), cx = xAbc, cy = ry(3), rx = drAbc, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("<", KeyType.CHAR, "<", longPressAlternatives['<'] ?: emptyList(), cx = xLeftAngle, cy = ry(3), rx = drLeftAngle, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("123", KeyType.SYMBOLS_TOGGLE, "123", emptyList(), cx = xPureNum, cy = ry(3), rx = drPureNum, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = xSpace, cy = ry(3), rx = drSpace, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(">", KeyType.CHAR, ">", longPressAlternatives['>'] ?: emptyList(), cx = xRightAngle, cy = ry(3), rx = drRightAngle, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("↩", KeyType.ENTER, "ENTER", emptyList(), cx = xEnter, cy = ry(3), rx = drEnter, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        }
    }

    private fun buildStandardQwertyPureNumericLayout(vw: Float, keys: MutableList<Key>) {
        val u = vw
        val rowMetrics = qwertyRowMetrics(u)

        val gapWidth = if (isSplitMode) u * splitGapRatio else 0f
        val availW = u - gapWidth
        val colW = availW / 5.0f
        val keyW = availW / 10.0f
        val halfGap = (keyW / 2.0f) * (1.0f - 0.95f * qwertyKeyScale)
        val dr = colW / 2.0f - halfGap
        val drHalf = colW / 4.0f - halfGap

        val dry = rowMetrics.keyHalfHeight

        fun ry(row: Int) = rowMetrics.centerY(row)

        fun getColX(c: Float): Float {
            if (gapWidth <= 0f) {
                return (c + 0.5f) * colW
            }
            return if (c < 2.5f) {
                (c + 0.5f) * colW
            } else {
                u - ((5.0f - c - 1.0f) + 0.5f) * colW
            }
        }

        // --- Column 0: + (row 0), - (row 1), * / (row 2), ABC (row 3) ---
        keys += Key("+", KeyType.CHAR, "+", emptyList(), cx = getColX(0f), cy = ry(0), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key("-", KeyType.CHAR, "-", emptyList(), cx = getColX(0f), cy = ry(1), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key("*", KeyType.CHAR, "*", emptyList(), cx = getColX(-0.25f), cy = ry(2), rx = drHalf, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key("/", KeyType.CHAR, "/", emptyList(), cx = getColX(0.25f), cy = ry(2), rx = drHalf, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)

        // --- Row 0: 1 2 3 % ---
        keys += Key("1", KeyType.CHAR, "1", longPressAlternatives['1'] ?: emptyList(), cx = getColX(1f), cy = ry(0), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key("2", KeyType.CHAR, "2", longPressAlternatives['2'] ?: emptyList(), cx = getColX(2f), cy = ry(0), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key("3", KeyType.CHAR, "3", longPressAlternatives['3'] ?: emptyList(), cx = getColX(3f), cy = ry(0), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key("%", KeyType.CHAR, "%", emptyList(), cx = getColX(4f), cy = ry(0), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)

        // --- Row 1: 4 5 6 [Space] ---
        keys += Key("4", KeyType.CHAR, "4", longPressAlternatives['4'] ?: emptyList(), cx = getColX(1f), cy = ry(1), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key("5", KeyType.CHAR, "5", longPressAlternatives['5'] ?: emptyList(), cx = getColX(2f), cy = ry(1), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key("6", KeyType.CHAR, "6", longPressAlternatives['6'] ?: emptyList(), cx = getColX(3f), cy = ry(1), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = getColX(4f), cy = ry(1), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)

        // --- Row 2: 7 8 9 ⌫ ---
        keys += Key("7", KeyType.CHAR, "7", longPressAlternatives['7'] ?: emptyList(), cx = getColX(1f), cy = ry(2), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key("8", KeyType.CHAR, "8", longPressAlternatives['8'] ?: emptyList(), cx = getColX(2f), cy = ry(2), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key("9", KeyType.CHAR, "9", longPressAlternatives['9'] ?: emptyList(), cx = getColX(3f), cy = ry(2), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key("⌫", KeyType.DELETE, "DELETE", emptyList(), cx = getColX(4f), cy = ry(2), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)

        // --- Row 3: ABC , # 0 = . ↩ ---
        keys += Key("ABC", KeyType.TOGGLE, "ABC", listOf("?123", "#+=", "𝔉"), cx = getColX(0f), cy = ry(3), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key(",", KeyType.CHAR, ",", emptyList(), cx = getColX(0.75f), cy = ry(3), rx = drHalf, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key("#", KeyType.CHAR, "#", emptyList(), cx = getColX(1.25f), cy = ry(3), rx = drHalf, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key("0", KeyType.CHAR, "0", longPressAlternatives['0'] ?: emptyList(), cx = getColX(2f), cy = ry(3), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key("=", KeyType.CHAR, "=", emptyList(), cx = getColX(2.75f), cy = ry(3), rx = drHalf, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key(".", KeyType.CHAR, ".", longPressAlternatives['.'] ?: emptyList(), cx = getColX(3.25f), cy = ry(3), rx = drHalf, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        keys += Key("↩", KeyType.ENTER, "ENTER", emptyList(), cx = getColX(4f), cy = ry(3), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
    }

    private fun buildStandardQwertyFontsLayout(vw: Float, keys: MutableList<Key>, fontPage: Int, shifted: Boolean, capsLock: Boolean) {
        val u = vw
        val rowMetrics = qwertyRowMetrics(u)

        val gapWidth = if (isSplitMode) u * splitGapRatio else 0f
        val availW = u - gapWidth
        val keyW = availW / 10.0f
        val dr = (keyW / 2.0f) * 0.95f * qwertyKeyScale
        val halfGap = (keyW / 2.0f) - dr

        val dry = rowMetrics.keyHalfHeight

        fun ry(row: Int) = rowMetrics.centerY(row)

        fun getRectX(c: Float): Float {
            if (gapWidth <= 0f) {
                return (c + 0.5f) * keyW
            }
            return if (c < 5.0f) {
                (c + 0.5f) * keyW
            } else {
                u - ((10.0f - c - 1.0f) + 0.5f) * keyW
            }
        }

        val currentFonts = if (fontPages.size > fontPage) fontPages[fontPage] else List(52) { "" }
        val offset = if (shifted || capsLock) 0 else 26
        val letterOrder = getFontLayoutLetterOrder()
        var letterIdx = 0
        fun nextChar(): String {
            val letter = letterOrder.getOrElse(letterIdx) { 'a' }
            letterIdx++
            val alphaIndex = letter - 'a'
            return currentFonts.getOrElse(alphaIndex + offset) { letter.toString() }
        }

        for (i in 0 until 10) {
            val char = nextChar()
            keys += Key(char, KeyType.CHAR, char, emptyList(), cx = getRectX(i.toFloat()), cy = ry(0), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        }

        for (i in 0 until 9) {
            val char = nextChar()
            val colX = if (gapWidth <= 0f) {
                keyW * 0.5f + (i + 0.5f) * keyW
            } else {
                if (i < 5) (i + 0.5f) * keyW + keyW * 0.25f
                else u - ((9f - i - 1f) + 0.5f) * keyW - keyW * 0.25f
            }
            keys += Key(char, KeyType.CHAR, char, emptyList(), cx = colX, cy = ry(1), rx = dr, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        }

        val shiftW = keyW * 1.50f
        val drShift = shiftW / 2.0f - halfGap
        val shiftCxLeft = shiftW / 2.0f
        val deleteCxRight = u - shiftW / 2.0f

        keys += Key("⇧", KeyType.SHIFT, "SHIFT", emptyList(), cx = shiftCxLeft, cy = ry(2), rx = drShift, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)

        val middleAvailW = availW - (shiftW * 2.0f)
        val middleKeyW = middleAvailW / 7.0f
        val drMiddle = middleKeyW / 2.0f - halfGap

        for (i in 0 until 7) {
            val char = nextChar()
            val colX = if (gapWidth <= 0f) {
                shiftW + (i + 0.5f) * middleKeyW
            } else {
                if (i < 4) shiftW + (i + 0.5f) * middleKeyW
                else u - shiftW - ((7f - i - 1f) + 0.5f) * middleKeyW
            }
            keys += Key(char, KeyType.CHAR, char, emptyList(), cx = colX, cy = ry(2), rx = drMiddle, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        }

        keys += Key("⌫", KeyType.DELETE, "DELETE", emptyList(), cx = deleteCxRight, cy = ry(2), rx = drShift, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)

        val abcW = keyW * 1.50f
        val drAbc = abcW / 2.0f - halfGap
        val fontPageW = keyW * 1.0f
        val drFontPage = fontPageW / 2.0f - halfGap
        val emojiW = keyW * 1.0f
        val drEmoji = emojiW / 2.0f - halfGap
        val periodW = keyW * 1.0f
        val drPeriod = periodW / 2.0f - halfGap
        val enterW = keyW * 1.50f
        val drEnter = enterW / 2.0f - halfGap

        val fontDisplayStr = (fontPage + 1).toString()
        val fontPageAlternatives = (1..10).map { it.toString() }

        if (isSplitMode) {
            val leftSpaceW = keyW * 1.5f
            val drSpaceL = leftSpaceW / 2.0f - halfGap

            val xAbc = abcW / 2.0f
            val xFontPage = abcW + fontPageW / 2.0f
            val xEmoji = abcW + fontPageW + emojiW / 2.0f
            val xSpaceL = abcW + fontPageW + emojiW + leftSpaceW / 2.0f

            keys += Key("ABC", KeyType.TOGGLE, "ABC", listOf("?123", "123", "#+="), cx = xAbc, cy = ry(3), rx = drAbc, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(fontDisplayStr, KeyType.FONT_PAGE, "FONT_PAGE", fontPageAlternatives, cx = xFontPage, cy = ry(3), rx = drFontPage, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("😀", KeyType.EMOJI, "EMOJI", emptyList(), cx = xEmoji, cy = ry(3), rx = drEmoji, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = xSpaceL, cy = ry(3), rx = drSpaceL, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)

            val rightSpaceW = keyW * 2.5f
            val drSpaceR = rightSpaceW / 2.0f - halfGap

            val xEnter = u - enterW / 2.0f
            val xPeriod = u - enterW - periodW / 2.0f
            val xSpaceR = u - enterW - periodW - rightSpaceW / 2.0f

            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = xSpaceR, cy = ry(3), rx = drSpaceR, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(".", KeyType.CHAR, ".", longPressAlternatives['.'] ?: emptyList(), cx = xPeriod, cy = ry(3), rx = drPeriod, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("↩", KeyType.ENTER, "ENTER", emptyList(), cx = xEnter, cy = ry(3), rx = drEnter, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        } else {
            val spaceW = u - (abcW + fontPageW + emojiW + periodW + enterW)
            val drSpace = spaceW / 2.0f - halfGap

            val xAbc = abcW / 2.0f
            val xFontPage = abcW + fontPageW / 2.0f
            val xEmoji = abcW + fontPageW + emojiW / 2.0f
            val xSpace = abcW + fontPageW + emojiW + spaceW / 2.0f
            val xPeriod = abcW + fontPageW + emojiW + spaceW + periodW / 2.0f
            val xEnter = u - enterW / 2.0f

            keys += Key("ABC", KeyType.TOGGLE, "ABC", listOf("?123", "123", "#+="), cx = xAbc, cy = ry(3), rx = drAbc, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(fontDisplayStr, KeyType.FONT_PAGE, "FONT_PAGE", fontPageAlternatives, cx = xFontPage, cy = ry(3), rx = drFontPage, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("😀", KeyType.EMOJI, "EMOJI", emptyList(), cx = xEmoji, cy = ry(3), rx = drEmoji, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = xSpace, cy = ry(3), rx = drSpace, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key(".", KeyType.CHAR, ".", longPressAlternatives['.'] ?: emptyList(), cx = xPeriod, cy = ry(3), rx = drPeriod, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
            keys += Key("↩", KeyType.ENTER, "ENTER", emptyList(), cx = xEnter, cy = ry(3), rx = drEnter, ry = dry, keyScale = qwertyKeyScale, isRectangular = true, cornerFactor = qwertyCornerFactor)
        }
    }

    private fun buildHexLayout(vw: Float, keys: MutableList<Key>) {
        val f = heightFactor; val u = vw; val r = getHexR(vw); val hw = r * sqrt(3f); val rs = r * 1.5f * f; val tp = r * 0.05f * f
        val dr = r * hexKeyScale; val dry = dr * f
        val gapWidth = if (isSplitMode) u * splitGapRatio else 0f

        fun cx8(c: Float) = getColumnX(c, 3.5f, u, hw, gapWidth)
        fun cx7(c: Float) = getColumnX(c, 3.0f, u, hw, gapWidth)
        fun ry(row: Int) = tp + dry + row * rs

        val row0 = if (layoutType == "qwerty") listOf("q","w","e","r","t","y") else listOf("q","w","f","g","p","b")
        val row1 = if (layoutType == "qwerty") listOf("u","i","o","p","a","s","d") else listOf("k","o","u","d","i","c","m")
        val row2 = if (layoutType == "qwerty") listOf("f","g","h","j","k","l","z","x") else listOf("a","e","s","r","h","t","n","l")
        val row3Chars = if (layoutType == "qwerty") listOf("c","v","b","n","m") else listOf("v","y","x","z","j")

        row0.forEachIndexed { i, l ->
            keys += Key(l, KeyType.CHAR, l, longPressAlternatives[l[0]] ?: emptyList(), cx = cx8(i.toFloat() + 1f), cy = ry(0), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }

        row1.forEachIndexed { i, l ->
            keys += Key(l, KeyType.CHAR, l, longPressAlternatives[l[0]] ?: emptyList(), cx = cx7(i.toFloat()), cy = ry(1), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }

        row2.forEachIndexed { i, l ->
            keys += Key(l, KeyType.CHAR, l, longPressAlternatives[l[0]] ?: emptyList(), cx = cx8(i.toFloat()), cy = ry(2), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }

        keys += Key("", KeyType.SHIFT, "SHIFT", emptyList(), cx = cx7(-1.0f), cy = ry(3), rx = dr, ry = dry, isHalfLeft = true, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key("", KeyType.DELETE, "DELETE", emptyList(), cx = cx7(7.0f), cy = ry(3), rx = dr, ry = dry, isHalfRight = true, gapLeft = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)

        val row3Full = listOf("⇧") + row3Chars + listOf("⌫")
        row3Full.forEachIndexed { i, l ->
            val type = when(l) {
                "⇧" -> KeyType.SHIFT
                "⌫" -> KeyType.DELETE
                else -> KeyType.CHAR
            }
            val value = when(l) {
                "⇧" -> "SHIFT"
                "⌫" -> "DELETE"
                else -> l
            }
            val alt = if (type == KeyType.CHAR) (longPressAlternatives[l[0]] ?: emptyList()) else emptyList()
            val finalCx = when(type) {
                KeyType.SHIFT -> cx7(0.0f)
                KeyType.DELETE -> cx7(6.0f)
                else -> cx7(i.toFloat())
            }
            val gL = type != KeyType.SHIFT
            val gR = type != KeyType.DELETE
            keys += Key(l, type, value, alt, cx = finalCx, cy = ry(3), rx = dr, ry = dry, gapLeft = gL, gapRight = gR, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }

        keys += Key("?123", KeyType.TOGGLE, "?123", listOf("123", "#+=", "𝔉"), cx = cx8(0f), cy = ry(4), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)

        keys += Key("😀", KeyType.EMOJI, "EMOJI", emptyList(), cx = cx8(1f), cy = ry(4), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key(",", KeyType.CHAR, ",", longPressAlternatives[','] ?: emptyList(), cx = cx8(2f), cy = ry(4), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)

        if (isSplitMode) {
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = cx8(3f), cy = ry(4), rx = dr, ry = dry, gapLeft = true, gapRight = true, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = cx8(4f), cy = ry(4), rx = dr, ry = dry, gapLeft = true, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key("", KeyType.SPACE, " ", emptyList(), cx = cx8(5f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, gapRight = true, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        } else {
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = cx8(3f), cy = ry(4), rx = dr, ry = dry, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key("", KeyType.SPACE, " ", emptyList(), cx = cx8(4f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key("", KeyType.SPACE, " ", emptyList(), cx = cx8(5f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }

        keys += Key("", KeyType.ENTER, "ENTER", emptyList(), cx = cx8(6f), cy = ry(4), rx = dr, ry = dry, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key("↩", KeyType.ENTER, "ENTER", emptyList(), cx = cx8(7f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
    }

    private fun buildHexPureNumericLayout(vw: Float, keys: MutableList<Key>) {
        val f = heightFactor; val u = vw; val r = getNumericR(vw)
        val hw = r * sqrt(3f)
        val targetHeight = getNumericTotalHeight(vw)
        val naturalHeight = hexGridHeight(r, 3f, hexKeyScale)
        val vScale = if (naturalHeight > 0f) targetHeight / naturalHeight else 1f
        val rs = r * 1.5f * f * vScale; val tp = r * 0.05f * f * vScale
        val dr = r * hexKeyScale; val dry = dr * f * vScale
        val gapWidth = if (isSplitMode) u * splitGapRatio else 0f

        fun cx6(c: Float) = getColumnX(c, 2.5f, u, hw, gapWidth, gridCenterCol = 3.0f)
        fun cx7(c: Float) = getColumnX(c, 3.0f, u, hw, gapWidth, gridCenterCol = 3.0f)
        fun ry(row: Int) = tp + dry + row * rs

        // Fila 0 (6): ( ) 1 2 % #
        listOf("(", ")", "1", "2", "%", "#").forEachIndexed { i, l ->
            keys += Key(l, KeyType.CHAR, l, longPressAlternatives[l[0]] ?: emptyList(), cx = cx6(i.toFloat()), cy = ry(0), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }

        // Fila 1 (7): + - 3 0 4 = ␣
        listOf("+", "-", "3", "0", "4", "=").forEachIndexed { i, l ->
            keys += Key(l, KeyType.CHAR, l, longPressAlternatives[l[0]] ?: emptyList(), cx = cx7(i.toFloat()), cy = ry(1), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }
        keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = cx7(6f), cy = ry(1), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)

        // Fila 2 (6): * / 5 6 : ⌫
        listOf("*", "/", "5", "6", ":").forEachIndexed { i, l ->
            keys += Key(l, KeyType.CHAR, l, longPressAlternatives[l[0]] ?: emptyList(), cx = cx6(i.toFloat()), cy = ry(2), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }
        keys += Key("⌫", KeyType.DELETE, "DELETE", emptyList(), cx = cx6(5f), cy = ry(2), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)

        // Fila 3 (7): ABC , 7 8 9 . ↩
        keys += Key("ABC", KeyType.TOGGLE, "ABC", listOf("?123", "#+=", "𝔉"), cx = cx7(0f), cy = ry(3), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        listOf(",", "7", "8", "9", ".").forEachIndexed { i, l ->
            keys += Key(l, KeyType.CHAR, l, longPressAlternatives[l[0]] ?: emptyList(), cx = cx7(i.toFloat() + 1f), cy = ry(3), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }
        keys += Key("↩", KeyType.ENTER, "ENTER", emptyList(), cx = cx7(6f), cy = ry(3), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
    }

    private fun buildHexNumericLayout(vw: Float, keys: MutableList<Key>) {
        val f = heightFactor; val u = vw; val r = getHexR(vw); val hw = r * sqrt(3f); val rs = r * 1.5f * f; val tp = r * 0.05f * f
        val dr = r * hexKeyScale; val dry = dr * f
        val gapWidth = if (isSplitMode) u * splitGapRatio else 0f

        fun cx8(c: Float) = getColumnX(c, 3.5f, u, hw, gapWidth)
        fun cx7(c: Float) = getColumnX(c, 3.0f, u, hw, gapWidth)
        fun cx6(c: Float) = getColumnX(c, 2.5f, u, hw, gapWidth)
        fun ry(row: Int) = tp + dry + row * rs

        listOf("1","2","3","4","5","6","7","8").forEachIndexed { i, l ->
            keys += Key(l, KeyType.CHAR, l, (longPressAlternatives[l[0]] ?: emptyList()), cx = cx8(i.toFloat()), cy = ry(0), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }
        listOf("9","0","-","+","=","/","%").forEachIndexed { i, l -> keys += Key(l, KeyType.CHAR, l, longPressAlternatives[l[0]] ?: emptyList(), cx = cx7(i.toFloat()), cy = ry(1), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding) }
        listOf("@", "#", "$", "_", "&", "(", ")", "*").forEachIndexed { i, l ->
            keys += Key(l, KeyType.CHAR, l, if (l.length == 1) (longPressAlternatives[l[0]] ?: emptyList()) else emptyList(), cx = cx8(i.toFloat()), cy = ry(2), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }
        keys += Key("", KeyType.SYMBOLS_TOGGLE, "#+=", emptyList(), cx = cx7(-1.0f), cy = ry(3), rx = dr, ry = dry, isHalfLeft = true, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key("", KeyType.DELETE, "DELETE", emptyList(), cx = cx7(7.0f), cy = ry(3), rx = dr, ry = dry, isHalfRight = true, gapLeft = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        listOf("#+=", "\"", "'", ":", ".", "?", "⌫").forEachIndexed { i, l ->
            val type = when(l) {
                "#+=" -> KeyType.SYMBOLS_TOGGLE
                "⌫" -> KeyType.DELETE
                else -> KeyType.CHAR
            }
            val value = when(l) {
                "#+=" -> "#+="
                "⌫" -> "DELETE"
                else -> l
            }
            val alt = if (type == KeyType.CHAR) (longPressAlternatives[l[0]] ?: emptyList()) else emptyList()
            val finalCx = when(type) {
                KeyType.SYMBOLS_TOGGLE -> cx7(0.0f)
                KeyType.DELETE -> cx7(6.0f)
                else -> cx7(i.toFloat())
            }
            val gL = type != KeyType.SYMBOLS_TOGGLE
            val gR = type != KeyType.DELETE
            keys += Key(l, type, value, alt, cx = finalCx, cy = ry(3), rx = dr, ry = dry, gapLeft = gL, gapRight = gR, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }
        keys += Key("ABC", KeyType.TOGGLE, "ABC", listOf("123", "#+=", "𝔉"), cx = cx6(-1f), cy = ry(4), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key("😀", KeyType.EMOJI, "EMOJI", emptyList(), cx = cx6(0f), cy = ry(4), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key(",", KeyType.CHAR, ",", longPressAlternatives[','] ?: emptyList(), cx = cx6(1f), cy = ry(4), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)

        if (isSplitMode) {
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = cx6(2f), cy = ry(4), rx = dr, ry = dry, gapLeft = true, gapRight = true, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = cx6(3f), cy = ry(4), rx = dr, ry = dry, gapLeft = true, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key("", KeyType.SPACE, " ", emptyList(), cx = cx6(4f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, gapRight = true, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        } else {
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = cx6(2f), cy = ry(4), rx = dr, ry = dry, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key("", KeyType.SPACE, " ", emptyList(), cx = cx6(3f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key("", KeyType.SPACE, " ", emptyList(), cx = cx6(4f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }

        keys += Key("", KeyType.ENTER, "ENTER", emptyList(), cx = cx6(5f), cy = ry(4), rx = dr, ry = dry, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key("↩", KeyType.ENTER, "ENTER", emptyList(), cx = cx6(6f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
    }

    private fun buildHexFontsLayout(vw: Float, keys: MutableList<Key>, fontPage: Int, shifted: Boolean, capsLock: Boolean) {
        val f = heightFactor; val u = vw; val r = getHexR(vw); val hw = r * sqrt(3f); val rs = r * 1.5f * f; val tp = r * 0.05f * f
        val dr = r * hexKeyScale; val dry = dr * f
        val gapWidth = if (isSplitMode) u * splitGapRatio else 0f

        fun cx8(c: Float) = getColumnX(c, 3.5f, u, hw, gapWidth)
        fun cx7(c: Float) = getColumnX(c, 3.0f, u, hw, gapWidth)
        fun ry(row: Int) = tp + dry + row * rs

        val currentFonts = if (fontPages.size > fontPage) fontPages[fontPage] else List(52) { "" }
        val offset = if (shifted || capsLock) 0 else 26
        val letterOrder = getFontLayoutLetterOrder()
        var letterIdx = 0
        fun nextChar(): String {
            val letter = letterOrder.getOrElse(letterIdx) { 'a' }
            letterIdx++
            val alphaIndex = letter - 'a'
            return currentFonts.getOrElse(alphaIndex + offset) { letter.toString() }
        }

        for (i in 0 until 6) {
            val char = nextChar()
            keys += Key(char, KeyType.CHAR, char, emptyList(), cx = cx8(i.toFloat() + 1f), cy = ry(0), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }
        for (i in 0 until 7) {
            val char = nextChar()
            keys += Key(char, KeyType.CHAR, char, emptyList(), cx = cx7(i.toFloat()), cy = ry(1), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }
        for (i in 0 until 8) {
            val char = nextChar()
            keys += Key(char, KeyType.CHAR, char, emptyList(), cx = cx8(i.toFloat()), cy = ry(2), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }
        keys += Key("", KeyType.SHIFT, "SHIFT", emptyList(), cx = cx7(-1.0f), cy = ry(3), rx = dr, ry = dry, isHalfLeft = true, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key("", KeyType.DELETE, "DELETE", emptyList(), cx = cx7(7.0f), cy = ry(3), rx = dr, ry = dry, isHalfRight = true, gapLeft = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key("⇧", KeyType.SHIFT, "SHIFT", emptyList(), cx = cx7(0.0f), cy = ry(3), rx = dr, ry = dry, gapLeft = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        for (i in 0 until 5) {
            val char = nextChar()
            keys += Key(char, KeyType.CHAR, char, emptyList(), cx = cx7(i.toFloat() + 1f), cy = ry(3), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }
        keys += Key("⌫", KeyType.DELETE, "DELETE", emptyList(), cx = cx7(6.0f), cy = ry(3), rx = dr, ry = dry, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key("ABC", KeyType.TOGGLE, "ABC", listOf("?123", "123", "#+="), cx = cx8(0f), cy = ry(4), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key("😀", KeyType.EMOJI, "EMOJI", emptyList(), cx = cx8(1f), cy = ry(4), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key((fontPage + 1).toString(), KeyType.FONT_PAGE, "FONT_PAGE", (1..10).map { it.toString() }, cx = cx8(2f), cy = ry(4), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)

        if (isSplitMode) {
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = cx8(3f), cy = ry(4), rx = dr, ry = dry, gapLeft = true, gapRight = true, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = cx8(4f), cy = ry(4), rx = dr, ry = dry, gapLeft = true, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key("", KeyType.SPACE, " ", emptyList(), cx = cx8(5f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, gapRight = true, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        } else {
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = cx8(3f), cy = ry(4), rx = dr, ry = dry, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key("", KeyType.SPACE, " ", emptyList(), cx = cx8(4f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key("", KeyType.SPACE, " ", emptyList(), cx = cx8(5f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }

        keys += Key("", KeyType.ENTER, "ENTER", emptyList(), cx = cx8(6f), cy = ry(4), rx = dr, ry = dry, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key("↩", KeyType.ENTER, "ENTER", emptyList(), cx = cx8(7f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
    }

    private fun buildHexSymbolLayout(vw: Float, keys: MutableList<Key>, symbolPage: String) {
        val f = heightFactor; val u = vw; val r = getHexR(vw); val hw = r * sqrt(3f); val rs = r * 1.5f * f; val tp = r * 0.05f * f
        val dr = r * hexKeyScale; val dry = dr * f
        val gapWidth = if (isSplitMode) u * splitGapRatio else 0f

        fun cx8(c: Float) = getColumnX(c, 3.5f, u, hw, gapWidth)
        fun cx7(c: Float) = getColumnX(c, 3.0f, u, hw, gapWidth)
        fun cx6(c: Float) = getColumnX(c, 2.5f, u, hw, gapWidth)
        fun ry(row: Int) = tp + dry + row * rs

        val symbols = symbolPages[symbolPage] ?: symbolPages["basic"] ?: emptyList()
        var idx = 0
        fun nextSym(): String = if (idx < symbols.size) symbols[idx++] else ""

        for (i in 0 until 8) {
            val s = nextSym()
            keys += Key(s, KeyType.CHAR, s, if (s.length == 1) longPressAlternatives[s[0]] ?: emptyList() else emptyList(), cx = cx8(i.toFloat()), cy = ry(0), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }
        for (i in 0 until 7) {
            val s = nextSym()
            keys += Key(s, KeyType.CHAR, s, if (s.length == 1) longPressAlternatives[s[0]] ?: emptyList() else emptyList(), cx = cx7(i.toFloat()), cy = ry(1), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }
        for (i in 0 until 8) {
            val s = nextSym()
            keys += Key(s, KeyType.CHAR, s, if (s.length == 1) longPressAlternatives[s[0]] ?: emptyList() else emptyList(), cx = cx8(i.toFloat()), cy = ry(2), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }
        keys += Key("", KeyType.SYMBOLS_TOGGLE, "?123", emptyList(), cx = cx7(-1.0f), cy = ry(3), rx = dr, ry = dry, isHalfLeft = true, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key("", KeyType.DELETE, "DELETE", emptyList(), cx = cx7(7.0f), cy = ry(3), rx = dr, ry = dry, isHalfRight = true, gapLeft = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key("?123", KeyType.SYMBOLS_TOGGLE, "?123", emptyList(), cx = cx7(0.0f), cy = ry(3), rx = dr, ry = dry, gapLeft = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        for (i in 0 until 5) {
            val s = nextSym()
            keys += Key(s, KeyType.CHAR, s, if (s.length == 1) longPressAlternatives[s[0]] ?: emptyList() else emptyList(), cx = cx7(i.toFloat() + 1f), cy = ry(3), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }
        keys += Key("⌫", KeyType.DELETE, "DELETE", emptyList(), cx = cx7(6.0f), cy = ry(3), rx = dr, ry = dry, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key("ABC", KeyType.TOGGLE, "ABC", listOf("?123", "123", "𝔉"), cx = cx6(-1f), cy = ry(4), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key("123", KeyType.SYMBOLS_TOGGLE, "123", emptyList(), cx = cx6(0f), cy = ry(4), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key(",", KeyType.CHAR, ",", longPressAlternatives[','] ?: emptyList(), cx = cx6(1f), cy = ry(4), rx = dr, ry = dry, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)

        if (isSplitMode) {
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = cx6(2f), cy = ry(4), rx = dr, ry = dry, gapLeft = true, gapRight = true, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = cx6(3f), cy = ry(4), rx = dr, ry = dry, gapLeft = true, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key("", KeyType.SPACE, " ", emptyList(), cx = cx6(4f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, gapRight = true, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        } else {
            keys += Key(" ", KeyType.SPACE, " ", emptyList(), cx = cx6(2f), cy = ry(4), rx = dr, ry = dry, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key("", KeyType.SPACE, " ", emptyList(), cx = cx6(3f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
            keys += Key("", KeyType.SPACE, " ", emptyList(), cx = cx6(4f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        }

        keys += Key("", KeyType.ENTER, "ENTER", emptyList(), cx = cx6(5f), cy = ry(4), rx = dr, ry = dry, gapRight = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
        keys += Key("↩", KeyType.ENTER, "ENTER", emptyList(), cx = cx6(6f), cy = ry(4), rx = dr, ry = dry, gapLeft = false, keyScale = hexKeyScale, cornerRounding = hexCornerRounding)
    }

    private fun getFontLayoutLetterOrder(): List<Char> {
        return if (layoutType == "qwerty") {
            listOf('q','w','e','r','t','y','u','i','o','p','a','s','d','f','g','h','j','k','l','z','x','c','v','b','n','m')
        } else {
            listOf('q','w','f','g','p','b','k','o','u','d','i','c','m','a','e','s','r','h','t','n','l','v','y','x','z','j')
        }
    }

    fun findKeyAt(x: Float, y: Float, keys: List<Key>, ignoredValues: Set<String>? = null): Key? {
        if (keys.isEmpty()) return null

        var bestContainingKey: Key? = null
        var bestContainingDistSq = Float.MAX_VALUE
        var closestKey: Key? = null
        var minDistanceSq = Float.MAX_VALUE

        for (i in keys.indices) {
            val key = keys[i]
            if (ignoredValues != null && key.value in ignoredValues) continue

            // 1. Coincidencia visual exacta prioritaria (evita que márgenes expandidos roben toques)
            if (key.isRectangular) {
                if (abs(x - key.cx) <= key.rx && abs(y - key.cy) <= key.ry) {
                    return key
                }
            } else if (key.contains(x, y)) {
                return key
            }

            val dx = if (key.isRectangular) (abs(x - key.cx) - key.rx).coerceAtLeast(0f) else x - key.cx
            val dy = if (key.isRectangular) (abs(y - key.cy) - key.ry).coerceAtLeast(0f) else y - key.cy
            val distSq = dx * dx + dy * dy

            // 2. Margen expandido de tecla rectangular (o hex si aplicase)
            if (key.isRectangular && key.contains(x, y)) {
                if (distSq < bestContainingDistSq) {
                    bestContainingDistSq = distSq
                    bestContainingKey = key
                }
            }

            // 3. Fallback: tecla más cercana
            if (distSq < minDistanceSq) {
                minDistanceSq = distSq
                closestKey = key
            }
        }
        return bestContainingKey ?: closestKey
    }
}
