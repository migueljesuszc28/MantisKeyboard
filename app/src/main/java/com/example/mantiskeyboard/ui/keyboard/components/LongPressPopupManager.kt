package com.example.mantiskeyboard.ui.keyboard.components

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.Layout
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.PopupWindow
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toColorInt
import androidx.core.graphics.withTranslation
import androidx.emoji2.text.EmojiCompat
import androidx.emoji2.text.EmojiSpan
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Gestor híbrido (Gboard + iOS) para pulsación larga en teclas y variantes de emojis.
 *
 * Características:
 * - Anclaje direccional inteligente: la opción principal (tecla base o variante activa)
 *   nace alineada sobre el dedo y el resto se expande hacia el lado con más espacio.
 * - Doble interacción:
 *   1) Slide-to-select: deslizar y soltar inserta de inmediato (con proyección tolerante
 *      en X/Y y zona de cancelación deslizando por debajo del origen).
 *   2) Tap-to-pick: soltar sin arrastrar mantiene el selector abierto para elegir con un
 *      toque directo (o tocar fuera para cerrar sin insertar).
 * - Continuidad visual desde KeyPreview con cuello conector estilo iOS en modo QWERTY y
 *   estética flotante limpia en Hexagonal y Emojis.
 */
class LongPressPopupManager(private val context: Context) {

    sealed class ReleaseResult {
        data class Selected(val value: String) : ReleaseResult()
        data object KeepOpenSticky : ReleaseResult()
        data object Cancelled : ReleaseResult()
    }

    data class PopupCell(
        val value: String,
        val label: String,
        val row: Int,
        val col: Int,
        val bounds: RectF,
        val centerX: Float,
        val centerY: Float,
        val isBaseOrCurrent: Boolean = false
    )

    data class PopupLayoutInfo(
        val key: KeyboardLayoutEngine.Key,
        val isEmojiMode: Boolean,
        val showStem: Boolean,
        val cells: List<PopupCell>,
        val rowCount: Int,
        val rowBoundsY: List<Pair<Float, Float>>,
        val bodyRect: RectF,
        val anchorLocalX: Float,
        val stemWidth: Float,
        val stemHeight: Float,
        val cornerRadius: Float,
        val width: Int,
        val height: Int,
        val popupX: Int,
        val popupY: Int,
        val originWindowX: Float,
        val originWindowY: Float,
        val originHalfH: Float,
        val allowTapToPick: Boolean
    )

    private var popupWindow: PopupWindow? = null
    private var contentView: LongPressPopupView? = null
    private var currentLayout: PopupLayoutInfo? = null
    private var entryAnimator: ValueAnimator? = null
    private var selectedIndex: Int = 0
    private var keyboardRenderer: KeyboardRenderer? = null

    private var onTapSelectCallback: ((String) -> Unit)? = null
    private var onDismissCallback: (() -> Unit)? = null

    var isStickyOpen: Boolean = false
        private set

    private var lastOutsideDismissUptimeMs: Long = -1L

    // Colores y diseño
    private var popupBgColor: Int = Color.WHITE
    private var popupTextColor: Int = Color.BLACK
    private var popupSelectedBgColor: Int = "#4285F4".toColorInt()
    private var popupSelectedTextColor: Int = Color.WHITE
    private var popupStrokeColor: Int = Color.TRANSPARENT
    private var popupShadowColor: Int = "#40000000".toColorInt()
    private var typeface: Typeface = Typeface.DEFAULT

    private val winLocScratch = IntArray(2)
    private val screenLocScratch = IntArray(2)

    private fun dp(value: Float): Float = value * context.resources.displayMetrics.density

    private fun minPopupYInWindow(parentView: View): Int {
        val root = parentView.rootView ?: parentView
        root.getLocationInWindow(winLocScratch)
        root.getLocationOnScreen(screenLocScratch)
        val windowTopOnScreen = screenLocScratch[1] - winLocScratch[1]
        return dp(6f).roundToInt() - windowTopOnScreen
    }

    fun updateTheme(renderer: KeyboardRenderer, theme: KeyboardTheme?) {
        this.keyboardRenderer = renderer
        val bg = if (renderer.colorPopupBg != 0) renderer.colorPopupBg else (theme?.popupBackgroundColor ?: Color.WHITE)
        val text = if (renderer.colorPopupText != 0) renderer.colorPopupText else (theme?.popupTextColor ?: Color.BLACK)
        popupBgColor = if (bg != 0) bg else Color.WHITE
        popupTextColor = if (text != 0) text else Color.BLACK
        popupSelectedBgColor = if (renderer.colorPopupSelectedBg != 0) renderer.colorPopupSelectedBg else (theme?.popupSelectedBackgroundColor ?: "#4285F4".toColorInt())
        popupSelectedTextColor = if (renderer.colorPopupSelectedText != 0) renderer.colorPopupSelectedText else (theme?.popupSelectedTextColor ?: Color.WHITE)
        popupStrokeColor = if (renderer.strokeWidth > 0) {
            renderer.colorStroke
        } else {
            // Borde hairline sutil para definición nítida sobre temas claros, oscuros y Glass
            val isBgDark = ColorUtils.calculateLuminance(popupBgColor) < 0.45
            if (isBgDark) Color.argb(46, 255, 255, 255) else Color.argb(28, 0, 0, 0)
        }
        popupShadowColor = if (renderer.colorPopupShadow != 0) renderer.colorPopupShadow else "#40000000".toColorInt()
        typeface = renderer.sharedTypeface
        contentView?.updateTheme(
            popupBgColor,
            popupTextColor,
            popupSelectedBgColor,
            popupSelectedTextColor,
            popupStrokeColor,
            popupShadowColor,
            typeface,
            renderer
        )
    }

    private fun buildKeyOptions(key: KeyboardLayoutEngine.Key, shifted: Boolean, locale: java.util.Locale): List<String> {
        return when (key.type) {
            KeyboardLayoutEngine.KeyType.FONT_PAGE,
            KeyboardLayoutEngine.KeyType.SYMBOL_PAGE,
            KeyboardLayoutEngine.KeyType.SYMBOLS_TOGGLE,
            KeyboardLayoutEngine.KeyType.TOGGLE,
            KeyboardLayoutEngine.KeyType.LANGUAGE -> key.alternatives.distinct()
            else -> {
                val base = if (shifted && key.value.length == 1 && key.value[0].isLetter()) {
                    key.value.uppercase(locale)
                } else {
                    key.value
                }
                val alts = key.alternatives.map { alt ->
                    if (shifted && alt.length == 1 && alt[0].isLetter()) alt.uppercase(locale) else alt
                }.filter { it != base }.distinct()
                if (alts.isEmpty()) emptyList() else listOf(base) + alts
            }
        }
    }

    /**
     * Despliega el popup híbrido para teclas del teclado (incluyendo la tecla base estilo iOS).
     */
    fun showLongPressPopup(
        parentView: View,
        key: KeyboardLayoutEngine.Key,
        keyWindowX: Float,
        keyWindowY: Float,
        popupScale: Float = 1.0f,
        shifted: Boolean = false,
        languageCode: String = "es",
        onTapSelect: ((String) -> Unit)? = null,
        onDismiss: (() -> Unit)? = null
    ) {
        val locale = com.example.mantiskeyboard.data.repository.ThemeUtils.getCachedLocale(languageCode)
        val rawOptions = buildKeyOptions(key, shifted, locale)
        if (rawOptions.isEmpty()) return

        FeedbackManager.triggerVibration(context, FeedbackManager.HapticType.LONG_PRESS)

        val screenWidth = parentView.rootView?.width?.takeIf { it > 0 }
            ?: context.resources.displayMetrics.widthPixels
        val edgeMargin = dp(8f).roundToInt()
        val shadowPad = dp(8f)
        val innerPadH = dp(6f)
        val innerPadV = dp(5f)

        val baseCellW = (key.rx * popupScale * 1.72f).coerceIn(dp(36f), dp(52f))
        val baseCellH = (key.ry * popupScale * 1.76f).coerceIn(dp(42f), dp(54f))
        val gap = dp(3f)

        val usableBodyW = (screenWidth - edgeMargin * 2 - shadowPad * 2 - innerPadH * 2).coerceAtLeast(baseCellW)
        val maxColsFit = ((usableBodyW + gap) / (baseCellW + gap)).toInt().coerceAtLeast(1)
        val preferredMaxCols = if (rawOptions.size <= 9) min(rawOptions.size, maxColsFit) else min(6, maxColsFit)
        val cols = preferredMaxCols.coerceAtLeast(1)
        val rowCount = ceil(rawOptions.size.toFloat() / cols).toInt().coerceAtLeast(1)

        // Si cabe en 1 fila (hasta 9 elementos), reducimos ligeramente el ancho para mantener 1 sola fila limpia
        val cellW: Float
        val finalCols: Int
        val finalRowCount: Int
        if (rawOptions.size <= 9 && rawOptions.size > maxColsFit) {
            val tightCellW = (usableBodyW - (rawOptions.size - 1) * gap) / rawOptions.size
            if (tightCellW >= dp(32f)) {
                cellW = tightCellW
                finalCols = rawOptions.size
                finalRowCount = 1
            } else {
                cellW = baseCellW
                finalCols = cols
                finalRowCount = rowCount
            }
        } else {
            cellW = baseCellW
            finalCols = cols
            finalRowCount = rowCount
        }
        val cellH = baseCellH

        // Orden de abajo hacia arriba: la tecla base y variantes principales quedan en la fila inferior
        // directamente sobre el dedo, coherente con findProjectedCellIndex().
        val rowsTopToBottom = rawOptions.chunked(finalCols).reversed()

        val isRightHalf = keyWindowX > screenWidth * 0.5f
        val maxItemsInRow = rowsTopToBottom.maxOf { it.size }
        val gridW = maxItemsInRow * cellW + (maxItemsInRow - 1) * gap
        val gridH = finalRowCount * cellH + (finalRowCount - 1) * gap

        val bodyW = gridW + innerPadH * 2
        val bodyH = gridH + innerPadV * 2

        val showStem = false
        val stemHeight = 0f

        val w = (bodyW + shadowPad * 2).roundToInt().coerceAtMost((screenWidth - edgeMargin * 2).coerceAtLeast(1))
        val h = (bodyH + shadowPad * 2).roundToInt()

        val bodyRect = RectF(shadowPad, shadowPad, w - shadowPad, shadowPad + bodyH)
        val cornerRadius = computeBodyCornerRadius(key, bodyRect)

        val cells = mutableListOf<PopupCell>()
        val rowBoundsY = mutableListOf<Pair<Float, Float>>()
        val baseValue = rawOptions.first()
        var baseCellIndex = 0

        rowsTopToBottom.forEachIndexed { rIdx, rowItemsRaw ->
            // En la mitad derecha invertimos el orden horizontal para expandir hacia la izquierda desde el dedo
            val rowItems = if (isRightHalf) rowItemsRaw.reversed() else rowItemsRaw
            val rowW = rowItems.size * cellW + (rowItems.size - 1) * gap
            // Alineamos filas más cortas hacia el lado del ancla (derecha si isRightHalf, izquierda si no)
            val rowStartX = if (isRightHalf) {
                bodyRect.right - innerPadH - rowW
            } else {
                bodyRect.left + innerPadH
            }
            val rowTop = bodyRect.top + innerPadV + rIdx * (cellH + gap)
            val rowBottom = rowTop + cellH
            rowBoundsY.add(rowTop to rowBottom)

            rowItems.forEachIndexed { cIdx, value ->
                val left = rowStartX + cIdx * (cellW + gap)
                val bounds = RectF(left, rowTop, left + cellW, rowBottom)
                val displayLabel = if (value == " ") "␣" else value
                val isBase = (value == baseValue && rIdx == rowsTopToBottom.lastIndex)
                if (isBase) baseCellIndex = cells.size
                cells.add(
                    PopupCell(
                        value = value,
                        label = displayLabel,
                        row = rIdx,
                        col = cIdx,
                        bounds = bounds,
                        centerX = bounds.centerX(),
                        centerY = bounds.centerY(),
                        isBaseOrCurrent = isBase
                    )
                )
            }
        }

        // Posicionar popupX alineando la celda base exactamente sobre keyWindowX
        val anchorCell = cells.getOrNull(baseCellIndex) ?: cells.first()
        var popupX = (keyWindowX - anchorCell.centerX).roundToInt()
        if (popupX < edgeMargin) popupX = edgeMargin
        if (popupX + w > screenWidth - edgeMargin) popupX = (screenWidth - w - edgeMargin).coerceAtLeast(edgeMargin)

        val stemWidth = (key.rx * 1.85f).coerceIn(dp(26f), (bodyRect.width() - cornerRadius * 1.4f).coerceAtLeast(dp(26f)))
        val minAnchorX = bodyRect.left + cornerRadius.coerceAtLeast(stemWidth / 2f)
        val maxAnchorX = bodyRect.right - cornerRadius.coerceAtLeast(stemWidth / 2f)
        val anchorLocalX = if (minAnchorX <= maxAnchorX) {
            (keyWindowX - popupX).coerceIn(minAnchorX, maxAnchorX)
        } else {
            bodyRect.centerX()
        }

        val gapAboveKey = dp(5f)
        val minY = minPopupYInWindow(parentView)
        val popupY = (keyWindowY - key.ry - gapAboveKey - (bodyH + shadowPad))
            .roundToInt()
            .coerceAtLeast(minY)

        val layoutInfo = PopupLayoutInfo(
            key = key,
            isEmojiMode = false,
            showStem = showStem,
            cells = cells,
            rowCount = finalRowCount,
            rowBoundsY = rowBoundsY,
            bodyRect = bodyRect,
            anchorLocalX = anchorLocalX,
            stemWidth = stemWidth,
            stemHeight = stemHeight,
            cornerRadius = cornerRadius,
            width = w,
            height = h,
            popupX = popupX,
            popupY = popupY,
            originWindowX = keyWindowX,
            originWindowY = keyWindowY,
            originHalfH = key.ry,
            allowTapToPick = false
        )

        presentPopup(
            parentView = parentView,
            layoutInfo = layoutInfo,
            initialIndex = baseCellIndex,
            animateFromPreview = true,
            onTapSelect = onTapSelect,
            onDismiss = onDismiss
        )
    }

    /**
     * Despliega el selector matricial (género × tono de piel) para variantes de emoji.
     */
    fun showEmojiVariationPopup(
        parentView: View,
        variationRows: List<List<String>>,
        currentVariant: String,
        cellWindowCenterX: Float,
        cellWindowCenterY: Float,
        cellWidthPx: Float,
        cellHeightPx: Float,
        onTapSelect: ((String) -> Unit)? = null,
        onDismiss: (() -> Unit)? = null
    ) {
        val cleanedRows = variationRows.map { it.distinct() }.filter { it.isNotEmpty() }
        if (cleanedRows.isEmpty()) return

        val screenWidth = context.resources.displayMetrics.widthPixels
        val edgeMargin = dp(8f).roundToInt()
        val shadowPad = dp(8f)
        val innerPadH = dp(7f)
        val innerPadV = dp(7f)
        val gap = dp(3f)

        val maxRowLen = cleanedRows.maxOf { it.size }.coerceAtLeast(1)
        val maxUsableW = (screenWidth - edgeMargin * 2 - shadowPad * 2 - innerPadH * 2).coerceAtLeast(dp(42f))
        val idealCell = cellWidthPx.coerceIn(dp(42f), dp(50f))
        val fittingCell = ((maxUsableW - (maxRowLen - 1) * gap) / maxRowLen).coerceAtLeast(dp(34f))
        val cellSize = min(idealCell, fittingCell)

        // Si alguna fila excediera aún el ancho disponible, hacer wrap seguro
        val maxColsFit = ((maxUsableW + gap) / (cellSize + gap)).toInt().coerceAtLeast(1)
        val finalRows = cleanedRows.flatMap { row ->
            if (row.size <= maxColsFit) listOf(row) else row.chunked(maxColsFit)
        }

        val maxCols = finalRows.maxOf { it.size }
        val gridW = maxCols * cellSize + (maxCols - 1) * gap
        val gridH = finalRows.size * cellSize + (finalRows.size - 1) * gap
        val bodyW = gridW + innerPadH * 2
        val bodyH = gridH + innerPadV * 2

        val w = (bodyW + shadowPad * 2).roundToInt().coerceAtMost((screenWidth - edgeMargin * 2).coerceAtLeast(1))
        val h = (bodyH + shadowPad * 2).roundToInt()
        val bodyRect = RectF(shadowPad, shadowPad, w - shadowPad, shadowPad + bodyH)
        val cornerRadius = min(dp(18f), min(bodyRect.width(), bodyRect.height()) * 0.45f)

        val cells = mutableListOf<PopupCell>()
        val rowBoundsY = mutableListOf<Pair<Float, Float>>()
        var currentVariantIndex = -1

        finalRows.forEachIndexed { rIdx, rowItems ->
            val rowW = rowItems.size * cellSize + (rowItems.size - 1) * gap
            val rowStartX = bodyRect.centerX() - rowW / 2f
            val rowTop = bodyRect.top + innerPadV + rIdx * (cellSize + gap)
            val rowBottom = rowTop + cellSize
            rowBoundsY.add(rowTop to rowBottom)

            rowItems.forEachIndexed { cIdx, emoji ->
                val left = rowStartX + cIdx * (cellSize + gap)
                val bounds = RectF(left, rowTop, left + cellSize, rowBottom)
                val isCurrent = emoji == currentVariant
                if (isCurrent) currentVariantIndex = cells.size
                cells.add(
                    PopupCell(
                        value = emoji,
                        label = emoji,
                        row = rIdx,
                        col = cIdx,
                        bounds = bounds,
                        centerX = bounds.centerX(),
                        centerY = bounds.centerY(),
                        isBaseOrCurrent = isCurrent
                    )
                )
            }
        }

        // Centrar sobre el emoji (o alinear la variante actual sobre el dedo si cabe)
        val preferredAnchorX = if (currentVariantIndex in cells.indices) {
            cells[currentVariantIndex].centerX
        } else {
            bodyRect.centerX()
        }
        var popupX = (cellWindowCenterX - preferredAnchorX).roundToInt()
        if (popupX < edgeMargin) popupX = edgeMargin
        if (popupX + w > screenWidth - edgeMargin) popupX = (screenWidth - w - edgeMargin).coerceAtLeast(edgeMargin)

        val minY = minPopupYInWindow(parentView)
        val popupY = (cellWindowCenterY - cellHeightPx * 0.5f - dp(5f) - (bodyH + shadowPad))
            .roundToInt()
            .coerceAtLeast(minY)

        val anchorLocalX = (cellWindowCenterX - popupX).coerceIn(bodyRect.left + cornerRadius, bodyRect.right - cornerRadius)

        // Si la variante actual existe, preseleccionarla; si no, elegir la celda de la fila inferior más cercana al dedo
        val initialIndex = if (currentVariantIndex in cells.indices) {
            currentVariantIndex
        } else {
            val bottomRow = finalRows.lastIndex
            cells.withIndex()
                .filter { it.value.row == bottomRow }
                .minByOrNull { abs(it.value.centerX - anchorLocalX) }
                ?.index ?: 0
        }

        val dummyKey = KeyboardLayoutEngine.Key(
            display = currentVariant,
            type = KeyboardLayoutEngine.KeyType.CHAR,
            value = currentVariant,
            alternatives = cells.map { it.value },
            cx = cellWindowCenterX,
            cy = cellWindowCenterY,
            rx = cellWidthPx / 2f,
            ry = cellHeightPx / 2f,
            isRectangular = true
        )

        val layoutInfo = PopupLayoutInfo(
            key = dummyKey,
            isEmojiMode = true,
            showStem = false,
            cells = cells,
            rowCount = finalRows.size,
            rowBoundsY = rowBoundsY,
            bodyRect = bodyRect,
            anchorLocalX = anchorLocalX,
            stemWidth = 0f,
            stemHeight = 0f,
            cornerRadius = cornerRadius,
            width = w,
            height = h,
            popupX = popupX,
            popupY = popupY,
            originWindowX = cellWindowCenterX,
            originWindowY = cellWindowCenterY,
            originHalfH = cellHeightPx / 2f,
            allowTapToPick = true
        )

        presentPopup(
            parentView = parentView,
            layoutInfo = layoutInfo,
            initialIndex = initialIndex,
            animateFromPreview = false,
            onTapSelect = onTapSelect,
            onDismiss = onDismiss
        )
    }

    private fun computeBodyCornerRadius(key: KeyboardLayoutEngine.Key, bodyRect: RectF): Float {
        val r = keyboardRenderer
        val maxContainerRadius = min(bodyRect.width() / 2f, bodyRect.height() / 2f)
        return if (key.isRectangular || r == null) {
            val factor = (r?.qwertyKeyCornerFactor ?: 1.0f).coerceIn(0f, 1f)
            min(dp(14f), maxContainerRadius * 0.55f * factor).coerceAtLeast(dp(4f))
        } else {
            val hexNorm = (r.hexKeyRounding / 0.50f).coerceIn(0f, 1f)
            maxContainerRadius * (hexNorm * 0.95f).coerceAtMost(0.88f)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun presentPopup(
        parentView: View,
        layoutInfo: PopupLayoutInfo,
        initialIndex: Int,
        animateFromPreview: Boolean,
        onTapSelect: ((String) -> Unit)?,
        onDismiss: (() -> Unit)?
    ) {
        cancelEntryAnimation()
        isStickyOpen = false
        onTapSelectCallback = onTapSelect
        onDismissCallback = onDismiss
        selectedIndex = initialIndex
        currentLayout = layoutInfo

        if (popupWindow == null) {
            val v = LongPressPopupView(context).apply {
                onStickyTouchEvent = { event -> handleStickyPopupTouch(event) }
            }
            contentView = v
            popupWindow = PopupWindow(v, layoutInfo.width, layoutInfo.height).apply {
                elevation = 20f
                isFocusable = false
                isTouchable = true
                isOutsideTouchable = true
                setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
                inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
                isClippingEnabled = false
                animationStyle = 0
                setTouchInterceptor { _, event ->
                    if (isStickyOpen && event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                        lastOutsideDismissUptimeMs = SystemClock.uptimeMillis()
                        dismissPopup()
                        true
                    } else {
                        false
                    }
                }
            }
        } else {
            popupWindow?.apply {
                isTouchable = true
                isOutsideTouchable = true
            }
        }

        val view = contentView
        val sizeChanged = popupWindow?.width != layoutInfo.width || popupWindow?.height != layoutInfo.height
        view?.apply {
            updateTheme(
                popupBgColor,
                popupTextColor,
                popupSelectedBgColor,
                popupSelectedTextColor,
                popupStrokeColor,
                popupShadowColor,
                typeface,
                keyboardRenderer
            )
            setLayoutInfo(layoutInfo, initialIndex)
            if (sizeChanged) {
                requestLayout()
            }
        }

        popupWindow?.width = layoutInfo.width
        popupWindow?.height = layoutInfo.height

        if (popupWindow?.isShowing == true) {
            popupWindow?.update(layoutInfo.popupX, layoutInfo.popupY, layoutInfo.width, layoutInfo.height)
        } else {
            try {
                val anchor = parentView.rootView ?: parentView
                popupWindow?.showAtLocation(anchor, Gravity.NO_GRAVITY, layoutInfo.popupX, layoutInfo.popupY)
            } catch (e: Exception) {
                android.util.Log.e("HexKB", "Error showing long press popup", e)
                val dismissCb = onDismissCallback
                onTapSelectCallback = null
                onDismissCallback = null
                currentLayout = null
                isStickyOpen = false
                dismissCb?.invoke()
                return
            }
        }

        if (view != null) {
            startEntryAnimation(view, layoutInfo, animateFromPreview)
        }
    }

    private fun startEntryAnimation(view: LongPressPopupView, layout: PopupLayoutInfo, fromPreview: Boolean) {
        cancelEntryAnimation()
        val firstCellW = layout.cells.firstOrNull()?.bounds?.width() ?: dp(40f)
        val startScaleX = if (fromPreview) {
            (firstCellW / layout.width.toFloat()).coerceIn(0.45f, 0.88f)
        } else {
            0.90f
        }
        val startScaleY = if (fromPreview) 0.90f else 0.88f
        val startAlpha = if (fromPreview) 0.86f else 0.65f

        view.pivotX = layout.anchorLocalX
        view.pivotY = layout.height.toFloat()
        view.scaleX = startScaleX
        view.scaleY = startScaleY
        view.alpha = startAlpha

        entryAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (fromPreview) 95L else 110L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                view.scaleX = startScaleX + (1f - startScaleX) * t
                view.scaleY = startScaleY + (1f - startScaleY) * t
                view.alpha = startAlpha + (1f - startAlpha) * t
            }
            start()
        }
    }

    private fun cancelEntryAnimation() {
        entryAnimator?.cancel()
        entryAnimator = null
    }

    /**
     * Rastrea la posición del dedo durante el deslizamiento (Slide-to-select).
     * Usa proyección por columna + banda vertical tolerante y zona de cancelación inferior.
     */
    fun onDrag(screenX: Float, screenY: Float) {
        val layout = currentLayout ?: return
        if (popupWindow?.isShowing != true) return

        val cancelBottomY = layout.originWindowY + max(layout.originHalfH * 3.6f, dp(76f))
        val cancelTopY = layout.popupY - dp(96f)

        if (screenY > cancelBottomY || screenY < cancelTopY) {
            updateSelection(-1, triggerHaptic = false)
            return
        }

        val localX = screenX - layout.popupX
        val localY = screenY - layout.popupY
        val newIndex = findProjectedCellIndex(layout, localX, localY)
        updateSelection(newIndex, triggerHaptic = true)
    }

    private fun findProjectedCellIndex(layout: PopupLayoutInfo, localX: Float, localY: Float): Int {
        if (layout.cells.isEmpty()) return -1

        // 1) Elegir la fila más cercana: si el dedo está debajo del popup (sobre la tecla origen), se fija en la fila inferior
        val targetRow = if (layout.rowCount <= 1) {
            0
        } else {
            val bottomRowTop = layout.rowBoundsY.last().first
            if (localY >= bottomRowTop) {
                layout.rowCount - 1
            } else {
                var bestRow = 0
                var bestDistY = Float.MAX_VALUE
                layout.rowBoundsY.forEachIndexed { rowIdx, (top, bottom) ->
                    val centerY = (top + bottom) * 0.5f
                    val dist = abs(localY - centerY)
                    if (dist < bestDistY) {
                        bestDistY = dist
                        bestRow = rowIdx
                    }
                }
                bestRow
            }
        }

        // 2) Dentro de esa fila, proyectar X a la celda más cercana
        var bestIdx = -1
        var bestDistX = Float.MAX_VALUE
        layout.cells.forEachIndexed { idx, cell ->
            if (cell.row == targetRow) {
                val distX = abs(localX - cell.centerX)
                if (distX < bestDistX) {
                    bestDistX = distX
                    bestIdx = idx
                }
            }
        }
        return bestIdx
    }

    private fun updateSelection(newIndex: Int, triggerHaptic: Boolean) {
        if (newIndex == selectedIndex) return
        val wasValid = selectedIndex != -1
        selectedIndex = newIndex
        contentView?.setSelectedIndex(newIndex)
        if (triggerHaptic && newIndex != -1) {
            FeedbackManager.triggerVibration(context, FeedbackManager.HapticType.TICK)
        } else if (wasValid && newIndex == -1) {
            contentView?.invalidate()
        }
    }

    /**
     * Finaliza el gesto de pulsación larga:
     * - Si el usuario arrastró: inserta la celda seleccionada (o cancela si estaba en zona de cancelación).
     * - Si el usuario NO arrastró y el popup admite Tap-to-pick: mantiene el popup abierto en modo interactivo.
     */
    fun onRelease(hasDragged: Boolean = true): ReleaseResult {
        val layout = currentLayout ?: run {
            dismissPopup()
            return ReleaseResult.Cancelled
        }

        if (!hasDragged && layout.allowTapToPick) {
            enterStickyTapMode()
            return ReleaseResult.KeepOpenSticky
        }

        val selectedValue = if (selectedIndex in layout.cells.indices) {
            layout.cells[selectedIndex].value
        } else {
            null
        }

        dismissPopup()
        return if (selectedValue != null) {
            ReleaseResult.Selected(selectedValue)
        } else {
            ReleaseResult.Cancelled
        }
    }

    private fun enterStickyTapMode() {
        isStickyOpen = true
        val layout = currentLayout ?: return
        popupWindow?.apply {
            isTouchable = true
            isOutsideTouchable = true
            if (isShowing) {
                try {
                    update(layout.popupX, layout.popupY, layout.width, layout.height, true)
                } catch (_: Exception) {
                }
            }
        }
    }

    private val stickyExpandedRect = RectF()

    private fun handleStickyPopupTouch(event: MotionEvent): Boolean {
        val layout = currentLayout ?: return false
        if (!isStickyOpen) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                lastOutsideDismissUptimeMs = SystemClock.uptimeMillis()
                dismissPopup()
                return true
            }
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                stickyExpandedRect.set(layout.bodyRect)
                stickyExpandedRect.inset(-dp(12f), -dp(12f))
                if (stickyExpandedRect.contains(event.x, event.y)) {
                    val idx = findProjectedCellIndex(layout, event.x, event.y)
                    updateSelection(idx, triggerHaptic = true)
                } else {
                    updateSelection(-1, triggerHaptic = false)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                stickyExpandedRect.set(layout.bodyRect)
                stickyExpandedRect.inset(-dp(16f), -dp(16f))
                val value = if (stickyExpandedRect.contains(event.x, event.y) && selectedIndex in layout.cells.indices) {
                    layout.cells[selectedIndex].value
                } else {
                    null
                }
                val callback = onTapSelectCallback
                val dismissCb = onDismissCallback
                onTapSelectCallback = null
                onDismissCallback = null
                closePopupWindowInternal()
                if (value != null) {
                    callback?.invoke(value)
                }
                dismissCb?.invoke()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                dismissPopup()
                return true
            }
        }
        return false
    }

    fun wasRecentlyDismissedByOutsideTouch(windowMs: Long = 140L): Boolean {
        val last = lastOutsideDismissUptimeMs
        if (last < 0L) return false
        return (SystemClock.uptimeMillis() - last) <= windowMs
    }

    private fun closePopupWindowInternal(destroyWindow: Boolean = false) {
        cancelEntryAnimation()
        isStickyOpen = false
        contentView?.clearCache()
        try {
            if (popupWindow?.isShowing == true) {
                popupWindow?.dismiss()
            }
        } catch (_: Exception) {
        }
        currentLayout = null
        if (destroyWindow) {
            contentView?.onStickyTouchEvent = null
            popupWindow?.setTouchInterceptor(null)
            popupWindow = null
            contentView = null
        }
    }

    fun dismissPopup() {
        val dismissCb = onDismissCallback
        onDismissCallback = null
        onTapSelectCallback = null
        closePopupWindowInternal(destroyWindow = false)
        dismissCb?.invoke()
    }

    fun release() {
        onDismissCallback = null
        onTapSelectCallback = null
        closePopupWindowInternal(destroyWindow = true)
        keyboardRenderer = null
    }

    val isShowing: Boolean get() = popupWindow?.isShowing == true

    /**
     * Vista interna que renderiza el contenedor híbrido (con cuello conector estilo iOS en QWERTY
     * o cápsula flotante M3 en Hexagonal/Emojis), las celdas, el indicador de variante actual
     * y el estado de cancelación.
     */
    private class LongPressPopupView(context: Context) : View(context) {

        var onStickyTouchEvent: ((MotionEvent) -> Boolean)? = null

        private var layoutInfo: PopupLayoutInfo? = null
        private var selectedIndex: Int = 0
        private var renderer: KeyboardRenderer? = null

        private val containerPath = Path()
        private val cellPath = Path()
        private val rectF = RectF()

        private val pBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val pSelectedBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        private val pStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * context.resources.displayMetrics.density
        }
        private val pDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val pShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        private var bgColor: Int = Color.WHITE
        private var textColor: Int = Color.BLACK
        private var selectedTextColor: Int = Color.WHITE
        private var selectedBgColor: Int = "#4285F4".toColorInt()
        private var shadowColor: Int = "#40000000".toColorInt()
        private val emojiTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private var emojiLayoutsBySlot: Array<StaticLayout?> = emptyArray()
        private var emojiLayoutComputed: BooleanArray = BooleanArray(0)

        private fun dp(value: Float): Float = value * context.resources.displayMetrics.density

        fun updateTheme(
            bgColor: Int,
            txtColor: Int,
            selBgColor: Int,
            selTxtColor: Int,
            strokeColor: Int,
            shadowColor: Int,
            tf: Typeface,
            renderer: KeyboardRenderer? = null
        ) {
            this.bgColor = if (bgColor != 0) bgColor else Color.WHITE
            pBg.color = this.bgColor
            selectedBgColor = if (selBgColor != 0) selBgColor else "#4285F4".toColorInt()
            pSelectedBg.color = selectedBgColor
            textColor = if (txtColor != 0) txtColor else Color.BLACK
            selectedTextColor = if (selTxtColor != 0) selTxtColor else Color.WHITE
            if (pText.typeface != tf) {
                pText.typeface = tf
                emojiTextPaint.typeface = tf
                clearCache()
            }
            pStroke.color = strokeColor
            pDot.color = ColorUtils.setAlphaComponent(selectedBgColor, 200)
            this.shadowColor = if (shadowColor != 0) shadowColor else "#40000000".toColorInt()
            pShadow.color = this.shadowColor
            if (renderer != null) this.renderer = renderer
        }

        fun setLayoutInfo(info: PopupLayoutInfo, initialIndex: Int) {
            layoutInfo = info
            selectedIndex = initialIndex
            val neededSlots = if (info.isEmojiMode) info.cells.size * 2 else 0
            if (emojiLayoutsBySlot.size != neededSlots) {
                emojiLayoutsBySlot = arrayOfNulls(neededSlots)
                emojiLayoutComputed = BooleanArray(neededSlots)
            } else {
                clearCache()
            }
            buildContainerPath(info)
            invalidate()
        }

        fun clearCache() {
            emojiLayoutsBySlot.fill(null)
            emojiLayoutComputed.fill(false)
        }

        private fun getEmojiCompatLayout(
            cellIndex: Int,
            emoji: String,
            isSelected: Boolean,
            textSizePx: Float,
            boxWidthPx: Int
        ): StaticLayout? {
            val slotIdx = cellIndex * 2 + if (isSelected) 1 else 0
            if (slotIdx in emojiLayoutComputed.indices && emojiLayoutComputed[slotIdx]) {
                return emojiLayoutsBySlot[slotIdx]
            }

            val compatReady = try {
                EmojiCompat.isConfigured() && EmojiCompat.get().loadState == EmojiCompat.LOAD_STATE_SUCCEEDED
            } catch (_: Throwable) {
                false
            }
            if (!compatReady) {
                if (slotIdx in emojiLayoutComputed.indices) {
                    emojiLayoutComputed[slotIdx] = true
                    emojiLayoutsBySlot[slotIdx] = null
                }
                return null
            }

            val processed = try {
                EmojiCompat.get().process(emoji)
            } catch (_: Throwable) {
                null
            }
            val spanned = processed as? Spanned
            if (spanned == null || spanned.getSpans(0, spanned.length, EmojiSpan::class.java).isEmpty()) {
                if (slotIdx in emojiLayoutComputed.indices) {
                    emojiLayoutComputed[slotIdx] = true
                    emojiLayoutsBySlot[slotIdx] = null
                }
                return null
            }

            val paint = TextPaint(emojiTextPaint).apply {
                textSize = textSizePx
            }
            val layout = StaticLayout.Builder
                .obtain(spanned, 0, spanned.length, paint, boxWidthPx.coerceAtLeast(1))
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(false)
                .build()
            if (slotIdx in emojiLayoutComputed.indices) {
                emojiLayoutComputed[slotIdx] = true
                emojiLayoutsBySlot[slotIdx] = layout
            }
            return layout
        }

        fun setSelectedIndex(index: Int) {
            if (selectedIndex != index) {
                selectedIndex = index
                invalidate()
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            return onStickyTouchEvent?.invoke(event) ?: super.onTouchEvent(event)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val mw = MeasureSpec.getSize(widthMeasureSpec)
            val mh = MeasureSpec.getSize(heightMeasureSpec)
            val finalW = if (mw > 0) mw else (layoutInfo?.width ?: 200)
            val finalH = if (mh > 0) mh else (layoutInfo?.height ?: 100)
            setMeasuredDimension(finalW, finalH)
        }

        private fun buildContainerPath(layout: PopupLayoutInfo) {
            containerPath.reset()
            val b = layout.bodyRect
            val cr = layout.cornerRadius

            if (!layout.showStem || layout.stemHeight <= 0f) {
                containerPath.addRoundRect(b, cr, cr, Path.Direction.CW)
                return
            }

            // Silueta unificada estilo iOS: cuerpo redondeado + cuello inferior centrado en anchorLocalX
            val minStemLeft = b.left + cr
            val maxStemRight = b.right - cr
            val availStemSpan = (maxStemRight - minStemLeft).coerceAtLeast(0f)
            if (availStemSpan < dp(12f)) {
                containerPath.addRoundRect(b, cr, cr, Path.Direction.CW)
                return
            }

            val effectiveStemW = layout.stemWidth.coerceAtMost(availStemSpan)
            val stemLeft = (layout.anchorLocalX - effectiveStemW * 0.5f)
                .coerceIn(minStemLeft, maxStemRight - effectiveStemW)
            val stemRight = stemLeft + effectiveStemW
            val stemCurve = dp(6f).coerceAtMost(layout.stemHeight * 0.7f)
            val stemBottomR = dp(6f).coerceAtMost(effectiveStemW * 0.3f)
            val stemBottom = b.bottom + layout.stemHeight

            val leftJoinX = (stemLeft - stemCurve).coerceAtLeast(minStemLeft)
            val rightJoinX = (stemRight + stemCurve).coerceAtMost(maxStemRight)

            containerPath.moveTo(b.left + cr, b.top)
            containerPath.lineTo(b.right - cr, b.top)
            containerPath.quadTo(b.right, b.top, b.right, b.top + cr)
            containerPath.lineTo(b.right, b.bottom - cr)
            containerPath.quadTo(b.right, b.bottom, b.right - cr, b.bottom)

            // Bajar hacia el cuello por la derecha
            containerPath.lineTo(rightJoinX, b.bottom)
            containerPath.quadTo(stemRight, b.bottom, stemRight, b.bottom + stemCurve)
            containerPath.lineTo(stemRight, stemBottom - stemBottomR)
            containerPath.quadTo(stemRight, stemBottom, stemRight - stemBottomR, stemBottom)
            containerPath.lineTo(stemLeft + stemBottomR, stemBottom)
            containerPath.quadTo(stemLeft, stemBottom, stemLeft, stemBottom - stemBottomR)
            containerPath.lineTo(stemLeft, b.bottom + stemCurve)
            containerPath.quadTo(stemLeft, b.bottom, leftJoinX, b.bottom)

            containerPath.lineTo(b.left + cr, b.bottom)
            containerPath.quadTo(b.left, b.bottom, b.left, b.bottom - cr)
            containerPath.lineTo(b.left, b.top + cr)
            containerPath.quadTo(b.left, b.top, b.left + cr, b.top)
            containerPath.close()
        }

        override fun onDraw(canvas: Canvas) {
            val layout = layoutInfo ?: return
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0 || h <= 0) return

            val isCancelled = selectedIndex == -1
            val baseBgAlpha = Color.alpha(bgColor)
            val baseShadowAlpha = Color.alpha(shadowColor)

            // Sombra hardware de 2 capas (sin BlurMaskFilter software)
            val shadowScale = if (isCancelled) 0.45f else 1f
            pShadow.color = ColorUtils.setAlphaComponent(
                shadowColor,
                (baseShadowAlpha * 0.40f * shadowScale).roundToInt().coerceIn(0, 255)
            )
            canvas.withTranslation(0f, dp(4f)) {
                drawPath(containerPath, pShadow)
            }
            pShadow.color = ColorUtils.setAlphaComponent(
                shadowColor,
                (baseShadowAlpha * 0.65f * shadowScale).roundToInt().coerceIn(0, 255)
            )
            canvas.withTranslation(0f, dp(2f)) {
                drawPath(containerPath, pShadow)
            }
            pBg.color = ColorUtils.setAlphaComponent(
                bgColor,
                if (isCancelled) (baseBgAlpha * 0.72f).roundToInt() else baseBgAlpha
            )
            canvas.drawPath(containerPath, pBg)

            if (pStroke.color != Color.TRANSPARENT) {
                canvas.drawPath(containerPath, pStroke)
            }

            val r = renderer
            val dotRadius = dp(2.2f)

            layout.cells.forEachIndexed { i, cell ->
                val kx = cell.centerX
                val ky = cell.centerY
                val sW = cell.bounds.width()
                val sH = cell.bounds.height()
                val isSelected = i == selectedIndex

                if (isSelected) {
                    if (layout.isEmojiMode || layout.key.isRectangular || r == null) {
                        val cellRx = sW * 0.47f
                        val cellRy = sH * 0.47f
                        val factor = if (layout.isEmojiMode) 0.52f else (r?.qwertyKeyCornerFactor ?: 1.0f).coerceIn(0f, 1f) * 0.65f
                        val cr = min(cellRx, cellRy) * factor
                        rectF.set(kx - cellRx, ky - cellRy, kx + cellRx, ky + cellRy)
                        cellPath.reset()
                        cellPath.addRoundRect(rectF, cr, cr, Path.Direction.CW)
                    } else {
                        val hexRx = sW * 0.54f
                        val hexRy = sH * 0.48f
                        r.updateHexPath(cellPath, kx, ky, hexRx, hexRy)
                    }
                    canvas.drawPath(cellPath, pSelectedBg)
                    pText.color = selectedTextColor
                } else {
                    pText.color = if (isCancelled) {
                        ColorUtils.setAlphaComponent(textColor, 130)
                    } else {
                        textColor
                    }
                }

                if (layout.isEmojiMode) {
                    val baseSize = sH * 0.62f
                    val targetSize = if (isSelected) baseSize * 1.12f else baseSize
                    val boxWidthPx = ceil(sW * 1.4f).toInt().coerceAtLeast(1)
                    val compatLayout = getEmojiCompatLayout(i, cell.label, isSelected, targetSize, boxWidthPx)
                    if (compatLayout != null) {
                        compatLayout.paint.color = pText.color
                        canvas.withTranslation(kx - compatLayout.width / 2f, ky - compatLayout.height / 2f) {
                            compatLayout.draw(this)
                        }
                    } else {
                        pText.textSize = targetSize
                        val ty = ky - (pText.ascent() + pText.descent()) / 2f
                        canvas.drawText(cell.label, kx, ty, pText)
                    }

                    // Punto indicador sutil en la variante guardada actualmente
                    if (cell.isBaseOrCurrent && !isSelected) {
                        canvas.drawCircle(kx, cell.bounds.bottom - dp(3.5f), dotRadius, pDot)
                    }
                } else {
                    val cellCodePoints = if (cell.label.isEmpty()) 0 else cell.label.codePointCount(0, cell.label.length)
                    val baseTextSize = if (cellCodePoints > 1) sH * 0.40f else sH * 0.56f
                    pText.textSize = if (isSelected) baseTextSize * 1.06f else baseTextSize
                    val ty = ky - (pText.ascent() + pText.descent()) / 2f
                    canvas.drawText(cell.label, kx, ty, pText)
                }
            }
        }
    }
}
