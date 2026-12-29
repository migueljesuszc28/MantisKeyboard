package com.example.mantiskeyboard.ui.keyboard.components

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.PopupWindow
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toColorInt
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Gestor desacoplado para la vista previa de teclas (Key Preview) al estilo Gboard / Material 3.
 *
 * Usa una única ventana overlay transparente reutilizable y un pool fijo de 4 slots en memoria
 * para soportar escritura rápida multitáctil sin IPCs contra WindowManagerService ni BlurMaskFilter
 * por software en cada pulsación.
 */
class KeyPreviewManager(private val context: Context) {

    companion object {
        private const val MAX_SLOTS = 4
        private const val ENTRY_DURATION_MS = 55L
        private const val EXIT_DURATION_MS = 60L
        private const val IDLE_DISMISS_DELAY_MS = 30_000L
    }

    private class PreviewSlot {
        var active: Boolean = false
        var exiting: Boolean = false
        var activeKey: KeyboardLayoutEngine.Key? = null
        var activePointerId: Int = -1
        var label: String = ""
        var isRect: Boolean = false
        var prx: Float = 0f
        var pry: Float = 0f
        var centerWinX: Float = 0f
        var centerWinY: Float = 0f
        var lastUsedMs: Long = 0L

        var animStartMs: Long = 0L
        var animDurationMs: Long = 0L
        var startAlpha: Float = 1f
        var targetAlpha: Float = 1f
        var startScale: Float = 1f
        var targetScale: Float = 1f

        fun reset() {
            active = false
            exiting = false
            activeKey = null
            activePointerId = -1
            label = ""
            animDurationMs = 0L
        }

        fun currentAlpha(nowMs: Long): Float {
            if (animDurationMs <= 0L) return targetAlpha
            val t = ((nowMs - animStartMs).toFloat() / animDurationMs.toFloat()).coerceIn(0f, 1f)
            val eased = 1f - (1f - t) * (1f - t) // DecelerateInterpolator(1.0)
            return startAlpha + (targetAlpha - startAlpha) * eased
        }

        fun currentScale(nowMs: Long): Float {
            if (animDurationMs <= 0L) return targetScale
            val t = ((nowMs - animStartMs).toFloat() / animDurationMs.toFloat()).coerceIn(0f, 1f)
            val eased = 1f - (1f - t) * (1f - t)
            return startScale + (targetScale - startScale) * eased
        }

        fun isAnimFinished(nowMs: Long): Boolean {
            return animDurationMs <= 0L || (nowMs - animStartMs) >= animDurationMs
        }
    }

    private val slots = Array(MAX_SLOTS) { PreviewSlot() }
    private var overlayPopup: PopupWindow? = null
    private var overlayView: KeyPreviewOverlayView? = null
    private var overlayX: Int = 0
    private var overlayY: Int = 0
    private var overlayWidth: Int = 0
    private var overlayHeight: Int = 0

    private val mainHandler = Handler(Looper.getMainLooper())
    private val idleDismissRunnable = Runnable {
        if (!hasAnyActiveSlot()) {
            dismissOverlayWindow()
        }
    }

    // Arrays reutilizables para evitar asignaciones en cada pulsación
    private val winLocScratch = IntArray(2)
    private val screenLocScratch = IntArray(2)
    private val parentLocScratch = IntArray(2)
    private var cachedMinPopupY: Int = 0
    private var cachedParentWinY: Int = 0
    private var cachedParentHeight: Int = -1
    private var cachedParentIdentity: Int = 0
    private var cachedScreenWidth: Int = -1
    private var lastWindowMetricsUptimeMs: Long = 0L

    private var keyboardRenderer: KeyboardRenderer? = null

    var isEnabled: Boolean = true
    var animatePopups: Boolean = true

    private fun shouldAnimate(): Boolean = animatePopups && ValueAnimator.areAnimatorsEnabled()

    // Parámetros de tema/diseño
    private var popupBgColor: Int = Color.WHITE
    private var popupTextColor: Int = Color.BLACK
    private var popupStrokeColor: Int = Color.TRANSPARENT
    private var popupShadowColor: Int = "#40000000".toColorInt()
    private var typeface: Typeface = Typeface.DEFAULT

    private fun dp(value: Float): Float = value * context.resources.displayMetrics.density

    private fun refreshWindowMetricsIfNeeded(parentView: View, screenWidth: Int, nowMs: Long) {
        val parentId = System.identityHashCode(parentView)
        val root = parentView.rootView ?: parentView
        // Lectura en memoria de coordenadas del árbol de vistas (~1µs, sin IPC ni asignaciones):
        // mantiene el overlay preciso tras arrastrar el teclado flotante o cambiar de modo.
        root.getLocationInWindow(winLocScratch)
        root.getLocationOnScreen(screenLocScratch)
        val windowTopOnScreen = screenLocScratch[1] - winLocScratch[1]
        cachedMinPopupY = dp(6f).roundToInt() - windowTopOnScreen
        parentView.getLocationInWindow(parentLocScratch)
        cachedParentWinY = parentLocScratch[1]
        cachedParentHeight = parentView.height
        cachedParentIdentity = parentId
        cachedScreenWidth = screenWidth
        lastWindowMetricsUptimeMs = nowMs
    }

    fun updateTheme(renderer: KeyboardRenderer, theme: KeyboardTheme?) {
        this.keyboardRenderer = renderer
        val bg = if (renderer.colorPopupBg != 0) renderer.colorPopupBg else (theme?.popupBackgroundColor ?: Color.WHITE)
        val text = if (renderer.colorPopupText != 0) renderer.colorPopupText else (theme?.popupTextColor ?: Color.BLACK)
        popupBgColor = if (bg != 0) bg else Color.WHITE
        popupTextColor = if (text != 0) text else Color.BLACK
        popupStrokeColor = if (renderer.strokeWidth > 0) renderer.colorStroke else Color.TRANSPARENT
        popupShadowColor = if (renderer.colorPopupShadow != 0) renderer.colorPopupShadow else "#40000000".toColorInt()
        typeface = renderer.sharedTypeface
        overlayView?.updateTheme(popupBgColor, popupTextColor, popupStrokeColor, popupShadowColor, typeface, renderer)
    }

    /**
     * Muestra o traslada suavemente la vista previa para la tecla pulsada, soportando punteros multitáctiles
     * sobre una única ventana overlay persistente durante la sesión de escritura.
     */
    fun showPreview(
        parentView: View,
        key: KeyboardLayoutEngine.Key,
        keyWindowX: Float,
        keyWindowY: Float,
        label: String,
        isRect: Boolean,
        popupScale: Float = 1.0f,
        pointerId: Int = 0
    ) {
        if (!isEnabled || key.type != KeyboardLayoutEngine.KeyType.CHAR || label.isEmpty()) {
            dismissPreviewForPointer(pointerId, immediate = true)
            return
        }
        if (parentView.windowToken == null) return

        mainHandler.removeCallbacks(idleDismissRunnable)

        val nowMs = SystemClock.uptimeMillis()

        // Buscar slot existente por pointerId o tecla, luego inactivo, luego el más antiguo
        var slot: PreviewSlot? = null
        for (i in 0 until MAX_SLOTS) {
            val s = slots[i]
            if (s.active && (s.activePointerId == pointerId || s.activeKey === key)) {
                slot = s
                break
            }
        }
        if (slot == null) {
            for (i in 0 until MAX_SLOTS) {
                if (!slots[i].active) {
                    slot = slots[i]
                    break
                }
            }
        }
        if (slot == null) {
            var oldest = slots[0]
            for (i in 1 until MAX_SLOTS) {
                if (slots[i].lastUsedMs < oldest.lastUsedMs) {
                    oldest = slots[i]
                }
            }
            slot = oldest
        }

        val wasActiveAndVisible = slot.active && !slot.exiting

        val prx = (key.rx * 1.32f * popupScale).coerceIn(dp(17f), dp(29f))
        val pry = (key.ry * 1.24f * popupScale).coerceIn(dp(20f), dp(29f))
        val gapAboveKey = dp(5f)

        val w = (prx * 2.2f).roundToInt()
        val h = (pry * 2.2f).roundToInt()

        val screenWidth = parentView.rootView?.width?.takeIf { it > 0 }
            ?: context.resources.displayMetrics.widthPixels
        refreshWindowMetricsIfNeeded(parentView, screenWidth, nowMs)

        var x = (keyWindowX - w / 2f).roundToInt()
        val bubbleBottomInWindow = keyWindowY - key.ry - gapAboveKey
        val drawnBottomOffset = h * 0.5f + pry
        val minY = cachedMinPopupY
        val y = (bubbleBottomInWindow - drawnBottomOffset).roundToInt().coerceAtLeast(minY)

        val edgeMargin = dp(8f).roundToInt()
        if (x < edgeMargin) x = edgeMargin
        if (x + w > screenWidth - edgeMargin) x = (screenWidth - w - edgeMargin).coerceAtLeast(edgeMargin)

        slot.active = true
        slot.exiting = false
        slot.activeKey = key
        slot.activePointerId = pointerId
        slot.label = label
        slot.isRect = isRect
        slot.prx = prx
        slot.pry = pry
        slot.centerWinX = x + w * 0.5f
        slot.centerWinY = y + h * 0.5f
        slot.lastUsedMs = nowMs

        if (wasActiveAndVisible || !shouldAnimate()) {
            slot.animStartMs = nowMs
            slot.animDurationMs = 0L
            slot.startAlpha = 1f
            slot.targetAlpha = 1f
            slot.startScale = 1f
            slot.targetScale = 1f
        } else {
            slot.animStartMs = nowMs
            slot.animDurationMs = ENTRY_DURATION_MS
            slot.startAlpha = 0.65f
            slot.targetAlpha = 1f
            slot.startScale = 0.86f
            slot.targetScale = 1f
        }

        ensureOverlayWindow(parentView, minY, y, y + h, screenWidth)
        overlayView?.invalidate()
    }

    private fun ensureOverlayWindow(
        parentView: View,
        minY: Int,
        bubbleTopY: Int,
        bubbleBottomY: Int,
        screenWidth: Int
    ) {
        val parentWinY = cachedParentWinY
        val extraTop = dp(96f).roundToInt()
        val desiredTop = minOf(parentWinY - extraTop, bubbleTopY - dp(8f).roundToInt()).coerceAtLeast(minY)
        val desiredBottom = maxOf(parentWinY + parentView.height, bubbleBottomY + dp(8f).roundToInt())
        val desiredW = screenWidth.coerceAtLeast(1)
        val desiredH = (desiredBottom - desiredTop).coerceAtLeast(dp(120f).roundToInt())

        if (overlayPopup == null) {
            val view = KeyPreviewOverlayView(context, slots) {
                scheduleIdleDismiss()
            }
            view.updateTheme(popupBgColor, popupTextColor, popupStrokeColor, popupShadowColor, typeface, keyboardRenderer)
            overlayView = view
            overlayPopup = PopupWindow(view, desiredW, desiredH).apply {
                elevation = 0f
                isFocusable = false
                isTouchable = false
                isOutsideTouchable = false
                setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
                inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
                isClippingEnabled = false
                animationStyle = 0
            }
        }

        val popup = overlayPopup ?: return
        val view = overlayView ?: return

        val boundsChanged = !popup.isShowing ||
            overlayX != 0 ||
            overlayY != desiredTop ||
            overlayWidth != desiredW ||
            overlayHeight != desiredH

        if (boundsChanged) {
            overlayX = 0
            overlayY = desiredTop
            overlayWidth = desiredW
            overlayHeight = desiredH
            view.setOverlayOrigin(overlayX, overlayY)
            popup.width = desiredW
            popup.height = desiredH
            if (popup.isShowing) {
                try {
                    popup.update(overlayX, overlayY, desiredW, desiredH)
                } catch (_: Exception) {}
            } else {
                try {
                    val anchor = parentView.rootView ?: parentView
                    popup.showAtLocation(anchor, Gravity.NO_GRAVITY, overlayX, overlayY)
                } catch (e: Exception) {
                    android.util.Log.e("HexKB", "Error showing key preview overlay", e)
                }
            }
        }
    }

    private fun startExitOrDismiss(slot: PreviewSlot, immediate: Boolean) {
        if (!slot.active) return

        if (immediate || !shouldAnimate()) {
            slot.reset()
            return
        }

        if (slot.exiting) return
        val nowMs = SystemClock.uptimeMillis()
        slot.startAlpha = slot.currentAlpha(nowMs)
        slot.targetAlpha = 0f
        slot.startScale = slot.currentScale(nowMs)
        slot.targetScale = 0.88f
        slot.animStartMs = nowMs
        slot.animDurationMs = EXIT_DURATION_MS
        slot.exiting = true
    }

    private fun hasAnyActiveSlot(): Boolean {
        for (i in 0 until MAX_SLOTS) {
            if (slots[i].active) return true
        }
        return false
    }

    private fun scheduleIdleDismiss() {
        mainHandler.removeCallbacks(idleDismissRunnable)
        mainHandler.postDelayed(idleDismissRunnable, IDLE_DISMISS_DELAY_MS)
    }

    private fun dismissOverlayWindow() {
        mainHandler.removeCallbacks(idleDismissRunnable)
        lastWindowMetricsUptimeMs = 0L
        try {
            if (overlayPopup?.isShowing == true) {
                overlayPopup?.dismiss()
            }
        } catch (_: Exception) {}
    }

    /**
     * Oculta el preview asignado a un puntero táctil con animación suave de desvanecimiento (~60ms).
     */
    fun dismissPreviewForPointer(pointerId: Int = 0, immediate: Boolean = false) {
        var changed = false
        for (i in 0 until MAX_SLOTS) {
            val slot = slots[i]
            if (!slot.active || slot.activePointerId != pointerId) continue
            startExitOrDismiss(slot, immediate)
            changed = true
        }
        if (changed) {
            overlayView?.invalidate()
            if (!hasAnyActiveSlot()) {
                scheduleIdleDismiss()
            }
        }
    }

    fun dismissPreviewForKey(key: KeyboardLayoutEngine.Key?, immediate: Boolean = false) {
        if (key == null) return
        var changed = false
        for (i in 0 until MAX_SLOTS) {
            val slot = slots[i]
            if (!slot.active || slot.activeKey !== key) continue
            startExitOrDismiss(slot, immediate)
            changed = true
        }
        if (changed) {
            overlayView?.invalidate()
            if (!hasAnyActiveSlot()) {
                scheduleIdleDismiss()
            }
        }
    }

    fun dismissPreview(immediate: Boolean = false) {
        dismissPreviewForPointer(0, immediate)
    }

    fun dismissAllPreviews(immediate: Boolean = false) {
        var changed = false
        for (i in 0 until MAX_SLOTS) {
            val slot = slots[i]
            if (slot.active) {
                startExitOrDismiss(slot, immediate)
                changed = true
            }
        }
        if (immediate) {
            dismissOverlayWindow()
        } else if (changed) {
            overlayView?.invalidate()
            if (!hasAnyActiveSlot()) {
                scheduleIdleDismiss()
            }
        }
    }

    fun release() {
        mainHandler.removeCallbacksAndMessages(null)
        for (i in 0 until MAX_SLOTS) {
            slots[i].reset()
        }
        dismissOverlayWindow()
        overlayView?.release()
        overlayPopup = null
        overlayView = null
        keyboardRenderer = null
        overlayWidth = 0
        overlayHeight = 0
    }

    val isShowing: Boolean get() = hasAnyActiveSlot()

    /**
     * Vista overlay única acelerada por hardware para dibujar todos los globos de preview activos
     * sin crear ventanas ni usar BlurMaskFilter por software.
     */
    private class KeyPreviewOverlayView(
        context: Context,
        private val slots: Array<PreviewSlot>,
        private val onAllSlotsFinished: () -> Unit
    ) : View(context) {

        private var renderer: KeyboardRenderer? = null
        private var overlayOriginX: Int = 0
        private var overlayOriginY: Int = 0

        private var baseBgColor: Int = Color.WHITE
        private var baseTextColor: Int = Color.BLACK
        private var baseStrokeColor: Int = Color.TRANSPARENT
        private var baseShadowColor: Int = "#40000000".toColorInt()

        private val path = Path()
        private val rectF = RectF()
        private val density = context.resources.displayMetrics.density

        private val pBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        private val pStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
        private val pShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        fun setOverlayOrigin(x: Int, y: Int) {
            overlayOriginX = x
            overlayOriginY = y
        }

        fun updateTheme(
            bgColor: Int,
            textColor: Int,
            strokeColor: Int,
            shadowColor: Int,
            tf: Typeface,
            renderer: KeyboardRenderer? = null
        ) {
            baseBgColor = if (bgColor != 0) bgColor else Color.WHITE
            baseTextColor = if (textColor != 0) textColor else Color.BLACK
            baseStrokeColor = strokeColor
            baseShadowColor = if (shadowColor != 0) shadowColor else "#40000000".toColorInt()
            pBg.color = baseBgColor
            pText.color = baseTextColor
            pText.typeface = tf
            pStroke.color = baseStrokeColor
            pShadow.color = baseShadowColor
            if (renderer != null) this.renderer = renderer
            invalidate()
        }

        fun release() {
            renderer = null
        }

        override fun onDraw(canvas: Canvas) {
            val nowMs = SystemClock.uptimeMillis()
            var anyActive = false
            var needsNextFrame = false
            val r = renderer
            val shadowOffsetOuter = 3.2f * density
            val shadowOffsetInner = 1.6f * density
            val baseBgAlpha = Color.alpha(baseBgColor)
            val baseTextAlpha = Color.alpha(baseTextColor)
            val baseStrokeAlpha = Color.alpha(baseStrokeColor)
            val baseShadowAlpha = Color.alpha(baseShadowColor)

            for (i in slots.indices) {
                val slot = slots[i]
                if (!slot.active) continue

                val finished = slot.isAnimFinished(nowMs)
                if (slot.exiting && finished) {
                    slot.reset()
                    continue
                }

                anyActive = true
                if (!finished) {
                    needsNextFrame = true
                }

                val alpha = slot.currentAlpha(nowMs).coerceIn(0f, 1f)
                if (alpha <= 0.01f) continue
                val scale = slot.currentScale(nowMs)

                val cx = slot.centerWinX - overlayOriginX
                val cy = slot.centerWinY - overlayOriginY
                val prx = slot.prx
                val pry = slot.pry
                val pivotY = cy + pry * 0.7f

                path.rewind()
                if (slot.isRect || r == null) {
                    val factor = (r?.qwertyKeyCornerFactor ?: 1.0f).coerceIn(0f, 1f)
                    val cr = min(prx, pry) * factor
                    rectF.set(cx - prx, cy - pry, cx + prx, cy + pry)
                    path.addRoundRect(rectF, cr, cr, Path.Direction.CW)
                } else {
                    r.updateHexPath(path, cx, cy, prx, pry)
                }

                canvas.withSave {
                    if (scale != 1f) {
                        scale(scale, scale, cx, pivotY)
                    }

                    // Sombra suave de 2 capas acelerada por hardware (sin BlurMaskFilter por CPU)
                    if (baseShadowAlpha > 0) {
                        pShadow.color = baseShadowColor
                        pShadow.alpha = (baseShadowAlpha * 0.34f * alpha).roundToInt().coerceIn(0, 255)
                        withSave {
                            translate(0f, shadowOffsetOuter)
                            scale(1.045f, 1.045f, cx, cy)
                            drawPath(path, pShadow)
                        }
                        pShadow.alpha = (baseShadowAlpha * 0.58f * alpha).roundToInt().coerceIn(0, 255)
                        withTranslation(0f, shadowOffsetInner) {
                            drawPath(path, pShadow)
                        }
                    }

                    // Fondo flotante M3
                    pBg.color = baseBgColor
                    pBg.alpha = (baseBgAlpha * alpha).roundToInt().coerceIn(0, 255)
                    drawPath(path, pBg)

                    // Borde si corresponde
                    if (baseStrokeColor != Color.TRANSPARENT && baseStrokeAlpha > 0) {
                        pStroke.color = baseStrokeColor
                        pStroke.alpha = (baseStrokeAlpha * alpha).roundToInt().coerceIn(0, 255)
                        drawPath(path, pStroke)
                    }

                    // Carácter
                    pText.color = baseTextColor
                    pText.alpha = (baseTextAlpha * alpha).roundToInt().coerceIn(0, 255)
                    pText.textSize = min(prx, pry) * 1.15f
                    val ty = cy - (pText.ascent() + pText.descent()) / 2f
                    drawText(slot.label, cx, ty, pText)
                }
            }

            if (needsNextFrame) {
                postInvalidateOnAnimation()
            } else if (!anyActive) {
                onAllSlotsFinished()
            }
        }
    }
}
