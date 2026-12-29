package com.example.mantiskeyboard.ui.keyboard.components

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.os.SystemClock
import androidx.core.graphics.ColorUtils
import kotlin.math.sqrt

/**
 * Renderizador de estela líquida para escritura deslizante (Glide Typing).
 *
 * Construye una cinta continua rellena (Paint.Style.FILL) a partir de una curva B-spline cuadrática
 * suavizada, con perfil cónico sin costuras ni solapamiento de extremos redondeados,
 * retracción en tiempo real por edad y longitud de arco, y acabado multicapa (halo suave + cuerpo + núcleo especular).
 */
class GestureTrailRenderer {

    companion object {
        private const val MAX_TRAIL_AGE_MS = 260L
        private const val DISSOLVE_DURATION_MS = 165f
        private const val MAX_CONTROL_POINTS = 64
        private const val SUBDIVISIONS_PER_SPAN = 4
        private const val MAX_SPLINE_POINTS = MAX_CONTROL_POINTS * SUBDIVISIONS_PER_SPAN + 8
        private const val CIRCLE_KAPPA = 0.55228475f
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        isDither = true
    }

    private val ribbonPath = Path()

    // Buffers primitivos reutilizables (0 asignaciones por fotograma)
    private val winX = FloatArray(MAX_CONTROL_POINTS)
    private val winY = FloatArray(MAX_CONTROL_POINTS)

    private val ctrlX = FloatArray(MAX_CONTROL_POINTS)
    private val ctrlY = FloatArray(MAX_CONTROL_POINTS)

    private val splineX = FloatArray(MAX_SPLINE_POINTS)
    private val splineY = FloatArray(MAX_SPLINE_POINTS)
    private val cumLen = FloatArray(MAX_SPLINE_POINTS)
    private val normX = FloatArray(MAX_SPLINE_POINTS)
    private val normY = FloatArray(MAX_SPLINE_POINTS)

    private var tipTanX = 1f
    private var tipTanY = 0f

    private var cachedAccentInput: Int = 0
    private var hasCachedAccent: Boolean = false
    private var cachedAccentOpaque: Int = 0xFF4F8DFF.toInt()
    private var cachedIsDarkAccent: Boolean = false
    private var cachedCoreColor: Int = Color.WHITE

    /**
     * Dibuja la estela activa mientras el dedo se desliza.
     * @return true si la cola sigue retrayéndose por tiempo y conviene solicitar otro frame.
     */
    fun drawActiveTrail(
        canvas: Canvas,
        points: List<PointF>,
        timestamps: List<Long>,
        lastSampleUptimeMs: Long,
        accentColor: Int,
        density: Float
    ): Boolean {
        if (points.size < 2) return false
        val safeDensity = density.coerceAtLeast(1f)
        val nowUptime = SystemClock.uptimeMillis()
        val hasTimestamps = timestamps.size == points.size
        val lastEventTime = if (hasTimestamps) timestamps[timestamps.lastIndex] else 0L
        val idleMs = if (lastSampleUptimeMs > 0L) (nowUptime - lastSampleUptimeMs).coerceAtLeast(0L) else 0L
        val effectiveNow = lastEventTime + idleMs

        val maxArcLen = maxOf(220f, 118f * safeDensity)
        val winCount = extractWindowedPolyline(
            points = points,
            timestamps = if (hasTimestamps) timestamps else null,
            effectiveNowMs = effectiveNow,
            maxAgeMs = MAX_TRAIL_AGE_MS,
            maxArcLen = maxArcLen
        )
        if (winCount < 2) return false

        val splineCount = buildSmoothSplineAndNormals(winCount, safeDensity)
        if (splineCount < 2) return false

        drawLayeredRibbon(
            canvas = canvas,
            splineCount = splineCount,
            accentColor = accentColor,
            density = safeDensity,
            alphaScale = 1f,
            radiusScale = 1f
        )

        // Seguir animando suavemente mientras el dedo permanezca quieto hasta que la cola se recoja
        return hasTimestamps && idleMs < MAX_TRAIL_AGE_MS
    }

    /**
     * Dibuja la animación de disolución al levantar el dedo: la cola se recoge rápidamente hacia
     * la punta final mientras se desvanece con curva cúbica.
     */
    fun drawDissolvingTrail(
        canvas: Canvas,
        points: List<PointF>,
        timestamps: List<Long>,
        snapshotEventTimeMs: Long,
        dissolveProgress: Float,
        accentColor: Int,
        density: Float
    ) {
        if (points.size < 2) return
        val p = dissolveProgress.coerceIn(0f, 1f)
        if (p >= 1f) return
        val safeDensity = density.coerceAtLeast(1f)
        val inv = 1f - p
        val eased = 1f - inv * inv * inv // ease-out cúbico

        val hasTimestamps = timestamps.size == points.size
        val maxArcLen = maxOf(220f, 118f * safeDensity) * (1f - eased * 0.86f).coerceAtLeast(0.08f)
        val dynamicAgeMs = (MAX_TRAIL_AGE_MS * (1f - eased * 0.75f)).toLong().coerceAtLeast(35L)
        val effectiveNow = snapshotEventTimeMs + (eased * DISSOLVE_DURATION_MS).toLong()

        val winCount = extractWindowedPolyline(
            points = points,
            timestamps = if (hasTimestamps) timestamps else null,
            effectiveNowMs = effectiveNow,
            maxAgeMs = dynamicAgeMs,
            maxArcLen = maxArcLen
        )
        if (winCount < 2) return

        val splineCount = buildSmoothSplineAndNormals(winCount, safeDensity)
        if (splineCount < 2) return

        drawLayeredRibbon(
            canvas = canvas,
            splineCount = splineCount,
            accentColor = accentColor,
            density = safeDensity,
            alphaScale = (1f - eased).coerceIn(0f, 1f),
            radiusScale = (1f - 0.35f * eased).coerceAtLeast(0.45f)
        )
    }

    /**
     * Extrae la ventana visible más reciente del trazo recortando con interpolación exacta
     * por tiempo (maxAgeMs) y por longitud de arco (maxArcLen) para eliminar saltos en la cola.
     */
    internal fun extractWindowedPolyline(
        points: List<PointF>,
        timestamps: List<Long>?,
        effectiveNowMs: Long,
        maxAgeMs: Long,
        maxArcLen: Float
    ): Int {
        val total = points.size
        if (total < 2) return 0

        // Recorrer hacia atrás desde la punta (último punto) acumulando longitud y edad
        var revCount = 0
        val tip = points[total - 1]
        winX[revCount] = tip.x
        winY[revCount] = tip.y
        revCount++

        var accLen = 0f
        val minTime = effectiveNowMs - maxAgeMs

        for (i in total - 2 downTo 0) {
            if (revCount >= MAX_CONTROL_POINTS - 1) break
            val pNext = points[i + 1]
            val pCurr = points[i]
            val dx = pCurr.x - pNext.x
            val dy = pCurr.y - pNext.y
            val segLen = sqrt(dx * dx + dy * dy)

            val tNext = timestamps?.get(i + 1) ?: effectiveNowMs
            val tCurr = timestamps?.get(i) ?: effectiveNowMs

            var cutRatio = 1f
            var hitCut = false

            if (timestamps != null && tCurr < minTime) {
                val dt = (tNext - tCurr).toFloat()
                val timeRatio = if (dt > 0.001f) ((tNext - minTime) / dt).coerceIn(0f, 1f) else 0f
                if (timeRatio < cutRatio) {
                    cutRatio = timeRatio
                    hitCut = true
                }
            }

            if (accLen + segLen > maxArcLen && segLen > 0.001f) {
                val lenRatio = ((maxArcLen - accLen) / segLen).coerceIn(0f, 1f)
                if (lenRatio < cutRatio) {
                    cutRatio = lenRatio
                    hitCut = true
                }
            }

            if (hitCut) {
                if (cutRatio > 0.01f) {
                    winX[revCount] = pNext.x + dx * cutRatio
                    winY[revCount] = pNext.y + dy * cutRatio
                    revCount++
                }
                break
            } else {
                accLen += segLen
                winX[revCount] = pCurr.x
                winY[revCount] = pCurr.y
                revCount++
            }
        }

        if (revCount < 2) return 0

        // Invertir el orden a cola -> punta in-place
        var left = 0
        var right = revCount - 1
        while (left < right) {
            val tx = winX[left]; winX[left] = winX[right]; winX[right] = tx
            val ty = winY[left]; winY[left] = winY[right]; winY[right] = ty
            left++
            right--
        }
        return revCount
    }

    /**
     * Depura puntos demasiado cercanos, subdivide en curva B-spline cuadrática suave
     * y calcula longitud acumulada y normales suaves en cada vértice.
     */
    private fun buildSmoothSplineAndNormals(winCount: Int, density: Float): Int {
        // 1. Filtrar micro-duplicados preservando cola y punta exactas
        val minSpacingSq = (2.2f * density) * (2.2f * density)
        var ctrlCount = 0
        ctrlX[ctrlCount] = winX[0]
        ctrlY[ctrlCount] = winY[0]
        ctrlCount++

        for (i in 1 until winCount - 1) {
            val dx = winX[i] - ctrlX[ctrlCount - 1]
            val dy = winY[i] - ctrlY[ctrlCount - 1]
            if (dx * dx + dy * dy >= minSpacingSq) {
                ctrlX[ctrlCount] = winX[i]
                ctrlY[ctrlCount] = winY[i]
                ctrlCount++
            }
        }
        val lastDx = winX[winCount - 1] - ctrlX[ctrlCount - 1]
        val lastDy = winY[winCount - 1] - ctrlY[ctrlCount - 1]
        if (lastDx * lastDx + lastDy * lastDy > 0.25f) {
            ctrlX[ctrlCount] = winX[winCount - 1]
            ctrlY[ctrlCount] = winY[winCount - 1]
            ctrlCount++
        }
        if (ctrlCount < 2) return 0

        // 2. Subdividir en B-spline cuadrática C¹ (sin bucles ni sobreimpulsos en esquinas cerradas)
        var m = 0
        splineX[m] = ctrlX[0]
        splineY[m] = ctrlY[0]
        m++

        if (ctrlCount == 2) {
            val x0 = ctrlX[0]; val y0 = ctrlY[0]
            val x1 = ctrlX[1]; val y1 = ctrlY[1]
            for (step in 1..SUBDIVISIONS_PER_SPAN) {
                val f = step.toFloat() / SUBDIVISIONS_PER_SPAN
                splineX[m] = x0 + (x1 - x0) * f
                splineY[m] = y0 + (y1 - y0) * f
                m++
            }
        } else {
            var prevMidX = ctrlX[0]
            var prevMidY = ctrlY[0]

            for (i in 1 until ctrlCount - 1) {
                val cx = ctrlX[i]
                val cy = ctrlY[i]
                val nextMidX = 0.5f * (cx + ctrlX[i + 1])
                val nextMidY = 0.5f * (cy + ctrlY[i + 1])

                for (step in 1..SUBDIVISIONS_PER_SPAN) {
                    if (m >= MAX_SPLINE_POINTS - SUBDIVISIONS_PER_SPAN - 2) break
                    val u = step.toFloat() / SUBDIVISIONS_PER_SPAN
                    val inv = 1f - u
                    splineX[m] = inv * inv * prevMidX + 2f * inv * u * cx + u * u * nextMidX
                    splineY[m] = inv * inv * prevMidY + 2f * inv * u * cy + u * u * nextMidY
                    m++
                }
                prevMidX = nextMidX
                prevMidY = nextMidY
            }

            // Tramo final hasta la punta exacta bajo el dedo
            val endX = ctrlX[ctrlCount - 1]
            val endY = ctrlY[ctrlCount - 1]
            for (step in 1..SUBDIVISIONS_PER_SPAN) {
                if (m >= MAX_SPLINE_POINTS) break
                val f = step.toFloat() / SUBDIVISIONS_PER_SPAN
                splineX[m] = prevMidX + (endX - prevMidX) * f
                splineY[m] = prevMidY + (endY - prevMidY) * f
                m++
            }
        }

        if (m < 2) return 0

        // 3. Longitud acumulada
        cumLen[0] = 0f
        for (i in 1 until m) {
            val dx = splineX[i] - splineX[i - 1]
            val dy = splineY[i] - splineY[i - 1]
            cumLen[i] = cumLen[i - 1] + sqrt(dx * dx + dy * dy)
        }
        if (cumLen[m - 1] < 1f) return 0

        // 4. Normales unitarias suaves (diferencia centrada evita picos en giros)
        var lastGoodTx = 1f
        var lastGoodTy = 0f
        for (i in 0 until m) {
            val dx: Float
            val dy: Float
            when (i) {
                0 -> {
                    dx = splineX[1] - splineX[0]
                    dy = splineY[1] - splineY[0]
                }
                m - 1 -> {
                    dx = splineX[m - 1] - splineX[m - 2]
                    dy = splineY[m - 1] - splineY[m - 2]
                }
                else -> {
                    dx = splineX[i + 1] - splineX[i - 1]
                    dy = splineY[i + 1] - splineY[i - 1]
                }
            }
            val len = sqrt(dx * dx + dy * dy)
            if (len > 0.001f) {
                lastGoodTx = dx / len
                lastGoodTy = dy / len
            }
            normX[i] = -lastGoodTy
            normY[i] = lastGoodTx
        }
        tipTanX = lastGoodTx
        tipTanY = lastGoodTy
        return m
    }

    private fun drawLayeredRibbon(
        canvas: Canvas,
        splineCount: Int,
        accentColor: Int,
        density: Float,
        alphaScale: Float,
        radiusScale: Float
    ) {
        if (alphaScale <= 0.01f) return

        if (!hasCachedAccent || cachedAccentInput != accentColor) {
            cachedAccentInput = accentColor
            hasCachedAccent = true
            val resolvedAccent = if (Color.alpha(accentColor) < 20) 0xFF4F8DFF.toInt() else accentColor
            cachedAccentOpaque = Color.rgb(Color.red(resolvedAccent), Color.green(resolvedAccent), Color.blue(resolvedAccent))
            cachedIsDarkAccent = ColorUtils.calculateLuminance(cachedAccentOpaque) < 0.16
            cachedCoreColor = if (cachedIsDarkAccent) {
                ColorUtils.blendARGB(cachedAccentOpaque, Color.WHITE, 0.36f)
            } else {
                ColorUtils.blendARGB(cachedAccentOpaque, Color.WHITE, 0.62f)
            }
        }
        val accentOpaque = cachedAccentOpaque
        val isDarkAccent = cachedIsDarkAccent
        val baseRadius = maxOf(9.5f, 4.7f * density) * radiusScale

        // Capa 1: Halo ambiental amplio y muy sutil
        val haloAlpha = ((if (isDarkAccent) 36f else 50f) * alphaScale).toInt().coerceIn(0, 255)
        if (haloAlpha > 1 && buildTaperedRibbonPath(splineCount, baseRadius * 2.05f, startT = 0.06f)) {
            fillPaint.color = ColorUtils.setAlphaComponent(accentOpaque, haloAlpha)
            canvas.drawPath(ribbonPath, fillPaint)
        }

        // Capa 2: Halo intermedio (transición óptica suave hacia el cuerpo)
        val midHaloAlpha = ((if (isDarkAccent) 52f else 72f) * alphaScale).toInt().coerceIn(0, 255)
        if (midHaloAlpha > 1 && buildTaperedRibbonPath(splineCount, baseRadius * 1.38f, startT = 0.02f)) {
            fillPaint.color = ColorUtils.setAlphaComponent(accentOpaque, midHaloAlpha)
            canvas.drawPath(ribbonPath, fillPaint)
        }

        // Capa 3: Cuerpo principal líquido y nítido (0px en cola -> punta redondeada perfecta)
        val bodyAlpha = ((if (isDarkAccent) 218f else 232f) * alphaScale).toInt().coerceIn(0, 255)
        if (bodyAlpha > 1 && buildTaperedRibbonPath(splineCount, baseRadius, startT = 0f)) {
            fillPaint.color = ColorUtils.setAlphaComponent(accentOpaque, bodyAlpha)
            canvas.drawPath(ribbonPath, fillPaint)
        }

        // Capa 4: Filamento especular interno (brillo tipo Liquid Glass hacia la punta)
        val coreColor = cachedCoreColor
        val coreAlpha = ((if (isDarkAccent) 88f else 168f) * alphaScale).toInt().coerceIn(0, 255)
        if (coreAlpha > 1 && buildTaperedRibbonPath(splineCount, baseRadius * 0.40f, startT = 0.20f)) {
            fillPaint.color = ColorUtils.setAlphaComponent(coreColor, coreAlpha)
            canvas.drawPath(ribbonPath, fillPaint)
        }
    }

    /**
     * Construye un único Path cerrado y continuo (borde izquierdo + semicírculo exacto en la punta + borde derecho).
     */
    private fun buildTaperedRibbonPath(
        splineCount: Int,
        maxRadius: Float,
        startT: Float
    ): Boolean {
        val totalLen = cumLen[splineCount - 1]
        if (totalLen < 1f || maxRadius <= 0.1f) return false
        val invTotalLen = 1f / totalLen
        val spanT = (1f - startT).coerceAtLeast(0.01f)

        var startIdx = 0
        if (startT > 0f) {
            while (startIdx < splineCount - 2 && cumLen[startIdx] * invTotalLen < startT) {
                startIdx++
            }
        }
        if (startIdx >= splineCount - 1) return false

        ribbonPath.rewind()
        ribbonPath.moveTo(splineX[startIdx], splineY[startIdx])

        // Borde izquierdo (cola -> punta)
        for (i in startIdx + 1 until splineCount) {
            val rawT = (cumLen[i] * invTotalLen - startT) / spanT
            val t = rawT.coerceIn(0f, 1f)
            val r = maxRadius * t * sqrt(t) // perfil cónico orgánico t^1.5
            ribbonPath.lineTo(splineX[i] + normX[i] * r, splineY[i] + normY[i] * r)
        }

        // Punta semicircular exacta mediante dos curvas cúbicas Bézier
        val last = splineCount - 1
        val tipX = splineX[last]
        val tipY = splineY[last]
        val nx = normX[last]
        val ny = normY[last]
        val tx = tipTanX
        val ty = tipTanY
        val k = maxRadius * CIRCLE_KAPPA

        val leftX = tipX + nx * maxRadius
        val leftY = tipY + ny * maxRadius
        val frontX = tipX + tx * maxRadius
        val frontY = tipY + ty * maxRadius
        val rightX = tipX - nx * maxRadius
        val rightY = tipY - ny * maxRadius

        ribbonPath.cubicTo(
            leftX + tx * k, leftY + ty * k,
            frontX + nx * k, frontY + ny * k,
            frontX, frontY
        )
        ribbonPath.cubicTo(
            frontX - nx * k, frontY - ny * k,
            rightX + tx * k, rightY + ty * k,
            rightX, rightY
        )

        // Borde derecho (punta -> cola)
        for (i in last - 1 downTo startIdx + 1) {
            val rawT = (cumLen[i] * invTotalLen - startT) / spanT
            val t = rawT.coerceIn(0f, 1f)
            val r = maxRadius * t * sqrt(t)
            ribbonPath.lineTo(splineX[i] - normX[i] * r, splineY[i] - normY[i] * r)
        }

        ribbonPath.close()
        return true
    }
}
