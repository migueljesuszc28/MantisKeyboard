package com.example.mantiskeyboard.ui.keyboard.components

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorNode
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardString
import java.util.IdentityHashMap
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

class KeyboardRenderer(private val context: Context) {

    companion object {
        /** Opacidad atenuada (~69%) para el carácter/icono al presionar una tecla sin animación de rebote. */
        const val PRESSED_FLAT_CONTENT_ALPHA = 175
    }

    // Paints
    val pFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val pSpec = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val pPress = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val pStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        isDither = true
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    val pPopupBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val pBackground = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
    private val pVectorIcon = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private class VectorPathIcon(
        val path: Path,
        val viewportWidth: Float,
        val viewportHeight: Float,
        val autoMirror: Boolean
    )

    private fun imageVectorToPath(imageVector: ImageVector): VectorPathIcon {
        val path = Path()
        var curX = 0f
        var curY = 0f
        var subpathStartX = 0f
        var subpathStartY = 0f

        fun addNodes(nodes: Iterable<VectorNode>) {
            for (node in nodes) {
                when (node) {
                    is VectorPath -> {
                        path.fillType = if (node.pathFillType == PathFillType.EvenOdd) Path.FillType.EVEN_ODD else Path.FillType.WINDING
                        for (cmd in node.pathData) {
                            when (cmd) {
                                is PathNode.MoveTo -> {
                                    path.moveTo(cmd.x, cmd.y)
                                    curX = cmd.x; curY = cmd.y; subpathStartX = cmd.x; subpathStartY = cmd.y
                                }
                                is PathNode.RelativeMoveTo -> {
                                    path.rMoveTo(cmd.dx, cmd.dy)
                                    curX += cmd.dx; curY += cmd.dy; subpathStartX = curX; subpathStartY = curY
                                }
                                is PathNode.LineTo -> {
                                    path.lineTo(cmd.x, cmd.y)
                                    curX = cmd.x; curY = cmd.y
                                }
                                is PathNode.RelativeLineTo -> {
                                    path.rLineTo(cmd.dx, cmd.dy)
                                    curX += cmd.dx; curY += cmd.dy
                                }
                                is PathNode.HorizontalTo -> {
                                    path.lineTo(cmd.x, curY)
                                    curX = cmd.x
                                }
                                is PathNode.RelativeHorizontalTo -> {
                                    path.rLineTo(cmd.dx, 0f)
                                    curX += cmd.dx
                                }
                                is PathNode.VerticalTo -> {
                                    path.lineTo(curX, cmd.y)
                                    curY = cmd.y
                                }
                                is PathNode.RelativeVerticalTo -> {
                                    path.rLineTo(0f, cmd.dy)
                                    curY += cmd.dy
                                }
                                is PathNode.CurveTo -> {
                                    path.cubicTo(cmd.x1, cmd.y1, cmd.x2, cmd.y2, cmd.x3, cmd.y3)
                                    curX = cmd.x3; curY = cmd.y3
                                }
                                is PathNode.RelativeCurveTo -> {
                                    path.rCubicTo(cmd.dx1, cmd.dy1, cmd.dx2, cmd.dy2, cmd.dx3, cmd.dy3)
                                    curX += cmd.dx3; curY += cmd.dy3
                                }
                                is PathNode.QuadTo -> {
                                    path.quadTo(cmd.x1, cmd.y1, cmd.x2, cmd.y2)
                                    curX = cmd.x2; curY = cmd.y2
                                }
                                is PathNode.RelativeQuadTo -> {
                                    path.rQuadTo(cmd.dx1, cmd.dy1, cmd.dx2, cmd.dy2)
                                    curX += cmd.dx2; curY += cmd.dy2
                                }
                                is PathNode.Close -> {
                                    path.close()
                                    curX = subpathStartX; curY = subpathStartY
                                }
                                else -> {}
                            }
                        }
                    }
                    is VectorGroup -> addNodes(node)
                }
            }
        }
        addNodes(imageVector.root)
        return VectorPathIcon(
            path = path,
            viewportWidth = imageVector.viewportWidth,
            viewportHeight = imageVector.viewportHeight,
            autoMirror = imageVector.autoMirror
        )
    }

    // Icons
    val iconShift: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_shift)?.mutate() }
    val iconShiftActive: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_shift_active)?.mutate() }
    val iconShiftFilled: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_shift_filled)?.mutate() }
    private val vectorDelete: VectorPathIcon by lazy { imageVectorToPath(Icons.AutoMirrored.Outlined.Backspace) }
    private val vectorDeleteFilled: VectorPathIcon by lazy { imageVectorToPath(Icons.AutoMirrored.Filled.Backspace) }
    val iconEnter: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_enter)?.mutate() }
    val iconSend: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_send)?.mutate() }
    val iconSearch: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_search)?.mutate() }
    val iconDone: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_done)?.mutate() }
    val iconGo: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_go)?.mutate() }
    val iconEmoji: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_emoji)?.mutate() }
    val iconEmojiFilled: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_emoji_filled)?.mutate() }
    val iconLanguage: Drawable? by lazy { ContextCompat.getDrawable(context, android.R.drawable.ic_menu_mapmode)?.mutate() }
    val iconSpace: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_space)?.mutate() }

    // Colors
    var colorFill = 0
    var colorSpec = 0
    var colorPress = 0
    var colorStroke = 0
    var strokeWidth = 1f
    var colorText = 0
    var colorSpecialText: Int? = null
    var colorShiftActiveText: Int? = null
    var colorIcon = 0
    var colorShiftActive = 0
    var colorShiftInactive = 0
    var colorPopupBg = 0
    var colorPopupText = 0
    var colorPopupShadow = 0
    var colorPopupSelectedBg = 0
    var colorPopupSelectedText = 0
    var colorDeletePressedIcon = 0
    var isKeyTextColorCustom = false

    // Caches precalculadas de contraste/tinte por tema para evitar ColorUtils.calculateContrast (Math.pow) por tecla
    private val drawableTintCache = IdentityHashMap<Drawable, Int>(16)
    private var lastSpaceLabel: String? = null
    private var lastSpaceTextSize: Float = -1f
    private var lastSpaceLabelWidth: Float = 0f

    private var isLightTextCached = false
    private var cachedAssumedBaseColor = Color.BLACK
    private var isLightFillBgCached = false
    private var isLightSpecBgCached = false
    private var isLightPressBgCached = false
    private var isLightShiftActiveBgCached = false
    private var isLightShiftInactiveBgCached = false

    private var cachedTextFillColor = Color.WHITE
    private var cachedTextSpecColor = Color.WHITE
    private var cachedTextShiftActiveColor = Color.WHITE
    private var cachedTextShiftInactiveColor = Color.WHITE
    private var cachedTextPressNormalColor = Color.WHITE
    private var cachedTextPressActionColor = Color.WHITE
    private var cachedTextPressShiftActiveColor = Color.WHITE
    private var cachedSpecialIconFillTint = Color.WHITE
    private var cachedSpecialIconSpecTint = Color.WHITE
    private var cachedSpecialIconPressTint = Color.WHITE

    private val rectF = RectF()
    private val fontMetrics = Paint.FontMetrics()
    private val hexPx = FloatArray(6)
    private val hexPy = FloatArray(6)
    // Pool de bitmaps por frame: evita que un 2º/3º drawKeyShape en el mismo frame
    // sobrescriba o recicle un bitmap aún referenciado por el RecordingCanvas acelerado por HW.
    private val blurScratchPool = ArrayList<Bitmap>(6)
    private var blurPoolIndex = 0
    private val blurScratchCanvas = Canvas()
    private val blurSrcRect = Rect()
    private val blurDstRect = RectF()
    private val pBlurBitmap = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pChevron = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    fun beginFrame() {
        blurPoolIndex = 0
    }

    private var boldTypeface: Typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    var sharedTypeface: Typeface = Typeface.DEFAULT
        set(value) {
            if (field != value) {
                field = value
                boldTypeface = Typeface.create(value, Typeface.BOLD)
                pText.typeface = value
                lastSpaceLabel = null
            }
        }

    private fun compositeAgainstBase(color: Int): Int {
        return if (Color.alpha(color) < 255) {
            ColorUtils.compositeColors(color, cachedAssumedBaseColor)
        } else {
            color
        }
    }

    private fun isColorLight(color: Int): Boolean {
        return ColorUtils.calculateLuminance(compositeAgainstBase(color)) > 0.5
    }

    private fun hasReadableContrast(foreground: Int, opaqueBackground: Int): Boolean {
        val fg = if (Color.alpha(foreground) < 255) {
            ColorUtils.compositeColors(foreground, opaqueBackground)
        } else {
            foreground
        }
        return ColorUtils.calculateContrast(fg, opaqueBackground) >= 3.0
    }

    private fun resolveStandardTextColor(
        themeId: String,
        effectiveBgColor: Int,
        isLightBg: Boolean,
        isShiftActive: Boolean,
        isActionKey: Boolean
    ): Int {
        val shiftText = colorShiftActiveText
        val specialText = colorSpecialText
        return when {
            isShiftActive && shiftText != null -> {
                if (hasReadableContrast(shiftText, effectiveBgColor)) shiftText
                else if (isLightBg) Color.BLACK else Color.WHITE
            }
            isActionKey && specialText != null -> {
                if (hasReadableContrast(specialText, effectiveBgColor)) specialText
                else if (isLightBg) Color.BLACK else Color.WHITE
            }
            themeId == "m3_dynamic" -> colorText
            isKeyTextColorCustom -> {
                if (hasReadableContrast(colorText, effectiveBgColor)) colorText
                else if (isLightBg) Color.BLACK else Color.WHITE
            }
            isLightBg != isLightTextCached && hasReadableContrast(colorText, effectiveBgColor) -> colorText
            else -> if (isLightBg) Color.BLACK else Color.WHITE
        }
    }

    private fun resolveSpecialIconTint(effectiveBgColor: Int, isLightBg: Boolean): Int {
        return if (hasReadableContrast(colorIcon, effectiveBgColor)) colorIcon
        else if (isLightBg) Color.BLACK else Color.WHITE
    }

    fun clearCaches() {
        drawableTintCache.clear()
        lastSpaceLabel = null
        blurScratchCanvas.setBitmap(null)
        blurScratchPool.clear()
        blurPoolIndex = 0
    }

    fun release() {
        clearCaches()
        pFill.maskFilter = null
        pSpec.maskFilter = null
        pPress.maskFilter = null
        pStroke.maskFilter = null
    }

    fun applyThemeColors(theme: KeyboardTheme) {
        colorFill = theme.keyBackgroundColor
        colorSpec = theme.keyBackgroundSpecialColor
        colorPress = theme.keyBackgroundPressedColor
        colorStroke = theme.keyStrokeColor
        strokeWidth = theme.keyStrokeWidth
        colorText = theme.keyTextColor
        colorSpecialText = theme.keySpecialTextColor
        colorShiftActiveText = theme.keyShiftActiveTextColor
        colorIcon = theme.keyboardIconTint
        colorShiftActive = theme.keyShiftActiveColor ?: theme.keyTextColor
        colorShiftInactive = theme.keyShiftInactiveColor ?: theme.keyBackgroundSpecialColor
        colorDeletePressedIcon = theme.deletePressedIconColor ?: theme.keyboardIconTint
        isKeyTextColorCustom = theme.isKeyTextColorCustom
        colorPopupBg = theme.popupBackgroundColor
        colorPopupText = theme.popupTextColor
        colorPopupSelectedBg = theme.popupSelectedBackgroundColor
        colorPopupSelectedText = theme.popupSelectedTextColor
        colorPopupShadow = 0x40000000

        isLightTextCached = ColorUtils.calculateLuminance(colorText) > 0.5
        cachedAssumedBaseColor = if (theme.backgroundColor != Color.TRANSPARENT) {
            theme.backgroundColor
        } else if (isLightTextCached) {
            Color.BLACK
        } else {
            Color.WHITE
        }
        isLightFillBgCached = isColorLight(colorFill)
        isLightSpecBgCached = isColorLight(colorSpec)
        isLightPressBgCached = isColorLight(colorPress)
        isLightShiftActiveBgCached = isColorLight(colorShiftActive)
        isLightShiftInactiveBgCached = isColorLight(colorShiftInactive)

        val effFillBg = compositeAgainstBase(colorFill)
        val effSpecBg = compositeAgainstBase(colorSpec)
        val effPressBg = compositeAgainstBase(colorPress)
        val effShiftActiveBg = compositeAgainstBase(colorShiftActive)
        val effShiftInactiveBg = compositeAgainstBase(colorShiftInactive)

        cachedTextFillColor = resolveStandardTextColor(theme.id, effFillBg, isLightFillBgCached, isShiftActive = false, isActionKey = false)
        cachedTextSpecColor = resolveStandardTextColor(theme.id, effSpecBg, isLightSpecBgCached, isShiftActive = false, isActionKey = true)
        cachedTextShiftActiveColor = resolveStandardTextColor(theme.id, effShiftActiveBg, isLightShiftActiveBgCached, isShiftActive = true, isActionKey = true)
        cachedTextShiftInactiveColor = resolveStandardTextColor(theme.id, effShiftInactiveBg, isLightShiftInactiveBgCached, isShiftActive = false, isActionKey = true)
        cachedTextPressNormalColor = resolveStandardTextColor(theme.id, effPressBg, isLightPressBgCached, isShiftActive = false, isActionKey = false)
        cachedTextPressActionColor = resolveStandardTextColor(theme.id, effPressBg, isLightPressBgCached, isShiftActive = false, isActionKey = true)
        cachedTextPressShiftActiveColor = resolveStandardTextColor(theme.id, effPressBg, isLightPressBgCached, isShiftActive = true, isActionKey = true)
        cachedSpecialIconFillTint = resolveSpecialIconTint(effFillBg, isLightFillBgCached)
        cachedSpecialIconSpecTint = resolveSpecialIconTint(effSpecBg, isLightSpecBgCached)
        cachedSpecialIconPressTint = resolveSpecialIconTint(effPressBg, isLightPressBgCached)
        drawableTintCache.clear()

        pFill.color = colorFill
        pSpec.color = colorSpec
        pPress.color = colorPress
        pStroke.color = colorStroke
        pStroke.strokeWidth = strokeWidth
        pText.color = colorText
        pPopupBg.color = colorPopupBg

        val fillAlpha = ((Color.alpha(colorFill) / 255f) * theme.keysOpacity * 255).toInt().coerceIn(0, 255)
        val specAlpha = ((Color.alpha(colorSpec) / 255f) * theme.keysOpacity * 255).toInt().coerceIn(0, 255)
        val pressAlpha = ((Color.alpha(colorPress) / 255f) * theme.keysOpacity * 255).toInt().coerceIn(0, 255)
        val strokeAlpha = ((Color.alpha(colorStroke) / 255f) * theme.keysOpacity * 255).toInt().coerceIn(0, 255)
        pFill.alpha = fillAlpha
        pSpec.alpha = specAlpha
        pPress.alpha = pressAlpha
        pStroke.color = ColorUtils.setAlphaComponent(colorStroke, strokeAlpha)
    }

    fun applyTheme(theme: KeyboardTheme, view: View) {
        applyThemeColors(theme)
        // Mantener siempre LAYER_TYPE_NONE en el View: el caché offscreen (keysBitmap) y
        // blurScratchBitmap ya son Canvas por software, evitando degradar el View entero a CPU.
        if (view.layerType != View.LAYER_TYPE_NONE) {
            view.setLayerType(View.LAYER_TYPE_NONE, null)
        }

        if (theme.keysBlur > 0.1f) {
            val radius = theme.keysBlur.coerceAtLeast(0.1f)
            val filter = BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL)
            pFill.maskFilter = filter
            pSpec.maskFilter = filter
            pPress.maskFilter = filter
            pStroke.maskFilter = filter
        } else {
            pFill.maskFilter = null
            pSpec.maskFilter = null
            pPress.maskFilter = null
            pStroke.maskFilter = null
        }
    }

    fun drawBackground(canvas: Canvas, theme: KeyboardTheme, backgroundImage: Bitmap?, backgroundBlurImage: Bitmap?, width: Int, height: Int) {
        val img = backgroundBlurImage ?: backgroundImage
        if (img != null && !img.isRecycled) {
            pBackground.alpha = (theme.backgroundOpacity * 255).toInt()
            val finalScale = max(width.toFloat() / img.width, height.toFloat() / img.height)
            val dw = img.width * finalScale
            val dh = img.height * finalScale
            val baseDx = (width - dw) / 2f
            val baseDy = (height - dh) / 2f
            rectF.set(baseDx, baseDy, baseDx + dw, baseDy + dh)
            canvas.drawBitmap(img, null, rectF, pBackground)
        }
    }

    var currentImeAction: Int = 0
    private var cachedDisplayLocale: Locale = ThemeUtils.getCachedLocale("es")
    private var cachedLabelsLanguage: String? = null
    private var cachedShiftLabel: String = ""
    private var cachedShiftCapsLabel: String = ""
    private var cachedDeleteLabel: String = ""
    private var cachedActionGoLabel: String = ""
    private var cachedActionSearchLabel: String = ""
    private var cachedActionSendLabel: String = ""
    private var cachedActionNextLabel: String = ""
    private var cachedActionDoneLabel: String = ""
    private var cachedActionPrevLabel: String = ""
    private var cachedActionEnterLabel: String = ""

    var language: String = "es"
        set(value) {
            if (field != value) {
                field = value
                cachedDisplayLocale = ThemeUtils.getCachedLocale(value)
                cachedLabelsLanguage = null
            }
        }

    private fun ensureKeyLabelsCached() {
        val lang = language.ifEmpty { "es" }
        if (cachedLabelsLanguage == lang) return
        cachedLabelsLanguage = lang
        val locale = cachedDisplayLocale
        cachedShiftLabel = context.getKeyboardString(R.string.key_label_shift, lang)
        cachedShiftCapsLabel = cachedShiftLabel.uppercase(locale)
        cachedDeleteLabel = context.getKeyboardString(R.string.key_label_delete, lang)
        cachedActionGoLabel = context.getKeyboardString(R.string.key_action_go, lang)
        cachedActionSearchLabel = context.getKeyboardString(R.string.key_action_search, lang)
        cachedActionSendLabel = context.getKeyboardString(R.string.key_action_send, lang)
        cachedActionNextLabel = context.getKeyboardString(R.string.key_action_next, lang)
        cachedActionDoneLabel = context.getKeyboardString(R.string.key_action_done, lang)
        cachedActionPrevLabel = context.getKeyboardString(R.string.key_action_prev, lang)
        cachedActionEnterLabel = context.getKeyboardString(R.string.key_label_enter, lang)
    }

    var layoutMode: KeyboardLayoutEngine.LayoutMode = KeyboardLayoutEngine.LayoutMode.ALPHA
    var showLongPressIndicators: Boolean = true
    var keyBounceEnabled: Boolean = true
    var hexKeyRounding: Float = 0.28f
    var qwertyKeyCornerFactor: Float = 1.0f
    var spaceSwipeProgress: Float = 0f

    internal fun isSpecialKey(key: KeyboardLayoutEngine.Key, themeId: String): Boolean {
        if (layoutMode == KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC && themeId == "m3_dynamic") {
            return when (key.type) {
                KeyboardLayoutEngine.KeyType.TOGGLE,
                KeyboardLayoutEngine.KeyType.DELETE,
                KeyboardLayoutEngine.KeyType.ENTER,
                KeyboardLayoutEngine.KeyType.SPACE -> true
                KeyboardLayoutEngine.KeyType.CHAR -> key.value.length == 1 && key.value[0].isDigit()
                else -> false
            }
        }
        return when (key.type) {
            KeyboardLayoutEngine.KeyType.TOGGLE,
            KeyboardLayoutEngine.KeyType.SYMBOLS_TOGGLE,
            KeyboardLayoutEngine.KeyType.ENTER,
            KeyboardLayoutEngine.KeyType.SYMBOL_PAGE,
            KeyboardLayoutEngine.KeyType.FONT_PAGE,
            KeyboardLayoutEngine.KeyType.EMOJI,
            KeyboardLayoutEngine.KeyType.FUNCTIONS,
            KeyboardLayoutEngine.KeyType.CLIPBOARD,
            KeyboardLayoutEngine.KeyType.LANGUAGE,
            KeyboardLayoutEngine.KeyType.DELETE -> true
            KeyboardLayoutEngine.KeyType.CHAR -> when (layoutMode) {
                KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC ->
                    key.value.isEmpty() || !key.value[0].isDigit()
                KeyboardLayoutEngine.LayoutMode.NUMERIC ->
                    themeId == "m3_dynamic" && key.value.length == 1 && key.value[0].isDigit()
                else -> false
            }
            else -> false
        }
    }

    private fun computeIconSize(key: KeyboardLayoutEngine.Key): Float {
        return if (key.isRectangular) {
            when (key.type) {
                KeyboardLayoutEngine.KeyType.SHIFT,
                KeyboardLayoutEngine.KeyType.ENTER,
                KeyboardLayoutEngine.KeyType.DELETE -> min(key.rx * 1.65f, key.ry * 1.38f)
                else -> min(key.rx * 1.45f, key.ry * 1.15f)
            }
        } else {
            min(key.rx, key.ry) * 1.15f
        }
    }

    private fun drawKeyShape(
        canvas: Canvas,
        key: KeyboardLayoutEngine.Key,
        fillPaint: Paint,
        themeObj: KeyboardTheme,
        appliedScale: Float
    ) {
        val drawStroke = strokeWidth > 0f && Color.alpha(colorStroke) > 0
        if (themeObj.keysBlur > 0.1f && canvas.isHardwareAccelerated && !key.bounds.isEmpty) {
            val blurScale = if (themeObj.keysBlur >= 6f) 0.5f else 1f
            val pad = ceil(themeObj.keysBlur * 2.5f + strokeWidth + 4f).toInt()
            val b = key.bounds
            val logicalW = (ceil(b.width().toDouble()).toInt() + pad * 2).coerceAtLeast(1)
            val logicalH = (ceil(b.height().toDouble()).toInt() + pad * 2).coerceAtLeast(1)
            val reqW = (ceil(logicalW * blurScale).toInt()).coerceAtLeast(1)
            val reqH = (ceil(logicalH * blurScale).toInt()).coerceAtLeast(1)
            val slotIdx = blurPoolIndex++
            var bmp = if (slotIdx < blurScratchPool.size) blurScratchPool[slotIdx] else null
            if (bmp == null || bmp.isRecycled || bmp.width < reqW || bmp.height < reqH) {
                val allocW = max(reqW, bmp?.takeIf { !it.isRecycled }?.width ?: 0)
                val allocH = max(reqH, bmp?.takeIf { !it.isRecycled }?.height ?: 0)
                // No reciclar bmp inline: en Canvas acelerado por HW el frame anterior o actual
                // puede seguir referenciándolo desde el RenderThread; dejar que GC (API 26+) lo libere.
                bmp = createBitmap(allocW, allocH)
                if (slotIdx < blurScratchPool.size) {
                    blurScratchPool[slotIdx] = bmp
                } else {
                    blurScratchPool.add(bmp)
                }
            }
            blurScratchCanvas.setBitmap(bmp)
            blurScratchCanvas.withSave {
                clipRect(0, 0, reqW, reqH)
                drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                if (blurScale < 1f) {
                    scale(blurScale, blurScale)
                }
                translate(pad - b.left, pad - b.top)
                drawPath(key.path, fillPaint)
                if (drawStroke) {
                    val oldWidth = pStroke.strokeWidth
                    pStroke.strokeWidth = strokeWidth / appliedScale
                    drawPath(key.strokePath, pStroke)
                    pStroke.strokeWidth = oldWidth
                }
            }
            blurSrcRect.set(0, 0, reqW, reqH)
            blurDstRect.set(b.left - pad, b.top - pad, b.left - pad + logicalW, b.top - pad + logicalH)
            canvas.drawBitmap(bmp, blurSrcRect, blurDstRect, pBlurBitmap)
            return
        }

        canvas.drawPath(key.path, fillPaint)
        if (drawStroke) {
            val oldWidth = pStroke.strokeWidth
            pStroke.strokeWidth = strokeWidth / appliedScale
            canvas.drawPath(key.strokePath, pStroke)
            pStroke.strokeWidth = oldWidth
        }
    }

    fun drawSingleKey(
        canvas: Canvas,
        key: KeyboardLayoutEngine.Key,
        theme: KeyboardTheme?,
        pressed: Boolean,
        shifted: Boolean,
        capsLock: Boolean,
        appliedScale: Float,
        overrideCx: Float? = null
    ) {
        val themeObj = theme ?: return
        val rawIndividualColor = themeObj.individualKeyColors[key.value]
        val individualColor = if (
            themeObj.id == "default" &&
            layoutMode != KeyboardLayoutEngine.LayoutMode.NUMERIC &&
            layoutMode != KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC &&
            key.type == KeyboardLayoutEngine.KeyType.CHAR &&
            key.value.length == 1 &&
            key.value[0] in '0'..'9'
        ) {
            null
        } else {
            rawIndividualColor
        }
        val activeBgColor: Int

        val isSpecialKey = isSpecialKey(key, themeObj.id)

        val isShiftActive = key.type == KeyboardLayoutEngine.KeyType.SHIFT && (shifted || capsLock)
        val isActionKey = isSpecialKey || key.type == KeyboardLayoutEngine.KeyType.SHIFT || individualColor != null
        val isFlatPress = pressed && !keyBounceEnabled
        val restColor = when {
            isShiftActive -> colorShiftActive
            key.type == KeyboardLayoutEngine.KeyType.SHIFT -> colorShiftInactive
            individualColor != null -> individualColor
            isSpecialKey -> colorSpec
            else -> colorFill
        }

        val fill = when {
            pressed -> {
                val resolvedPressColor = when {
                    isShiftActive && themeObj.id == "m3_dynamic" ->
                        ColorUtils.blendARGB(colorShiftActive, colorShiftActiveText ?: colorText, 0.16f)
                    isActionKey && themeObj.id == "m3_dynamic" -> {
                        val baseActionBg = individualColor ?: if (key.type == KeyboardLayoutEngine.KeyType.SHIFT) colorShiftInactive else colorSpec
                        ColorUtils.blendARGB(baseActionBg, colorSpecialText ?: colorText, 0.16f)
                    }
                    themeObj.id == "default" &&
                        key.type == KeyboardLayoutEngine.KeyType.CHAR &&
                        individualColor != null -> individualColor
                    else -> colorPress
                }
                pPress.color = if (isFlatPress && resolvedPressColor != restColor && Color.alpha(resolvedPressColor) > 0) {
                    ColorUtils.blendARGB(restColor, resolvedPressColor, 0.72f)
                } else if (isFlatPress) {
                    restColor
                } else {
                    resolvedPressColor
                }
                pPress
            }
            isShiftActive -> { pFill.color = colorShiftActive; pFill }
            key.type == KeyboardLayoutEngine.KeyType.SHIFT -> { pFill.color = colorShiftInactive; pFill }
            individualColor != null -> { pFill.color = individualColor; pFill }
            isSpecialKey -> { pSpec.color = colorSpec; pSpec }
            else -> { pFill.color = colorFill; pFill }
        }
        activeBgColor = fill.color
        val baseColor = when {
            pressed -> pPress.color
            isShiftActive -> colorShiftActive
            key.type == KeyboardLayoutEngine.KeyType.SHIFT -> colorShiftInactive
            individualColor != null -> individualColor
            isSpecialKey -> colorSpec
            else -> colorFill
        }
        val baseAlpha = Color.alpha(baseColor)
        var targetAlpha = ((baseAlpha / 255f) * themeObj.keysOpacity * 255).toInt().coerceIn(0, 255)
        if (isFlatPress && pPress.color == restColor && targetAlpha > 0) {
            targetAlpha = (targetAlpha * 0.62f).toInt().coerceIn(24, 255)
        }
        fill.alpha = targetAlpha

        drawKeyShape(canvas, key, fill, themeObj, appliedScale)

        if (key.isHalfLeft || key.isHalfRight) return
        if (overrideCx != null && key.display.isEmpty()) return

        val displayLocale = cachedDisplayLocale
        val label = if (shifted && key.type == KeyboardLayoutEngine.KeyType.CHAR && key.value.length == 1 && key.value[0].isLetter()) key.display.uppercase(displayLocale) else key.display

        var customLabel: String? = null
        val isEnterWithText = key.type == KeyboardLayoutEngine.KeyType.ENTER && when (layoutMode) {
            KeyboardLayoutEngine.LayoutMode.ALPHA,
            KeyboardLayoutEngine.LayoutMode.FONTS,
            KeyboardLayoutEngine.LayoutMode.SYMBOLS,
            KeyboardLayoutEngine.LayoutMode.NUMERIC -> true
            else -> false
        }
        val isDeleteWithText = key.type == KeyboardLayoutEngine.KeyType.DELETE && overrideCx != null

        when (key.type) {
            KeyboardLayoutEngine.KeyType.SHIFT -> {
                if (!key.isRectangular) {
                    ensureKeyLabelsCached()
                    customLabel = if (capsLock) cachedShiftCapsLabel else cachedShiftLabel
                }
            }
            KeyboardLayoutEngine.KeyType.DELETE -> {
                if (isDeleteWithText) {
                    ensureKeyLabelsCached()
                    customLabel = cachedDeleteLabel
                }
            }
            KeyboardLayoutEngine.KeyType.ENTER -> {
                if (isEnterWithText && !key.isRectangular) {
                    ensureKeyLabelsCached()
                    customLabel = when (currentImeAction) {
                        EditorInfo.IME_ACTION_GO -> cachedActionGoLabel
                        EditorInfo.IME_ACTION_SEARCH -> cachedActionSearchLabel
                        EditorInfo.IME_ACTION_SEND -> cachedActionSendLabel
                        EditorInfo.IME_ACTION_NEXT -> cachedActionNextLabel
                        EditorInfo.IME_ACTION_DONE -> cachedActionDoneLabel
                        EditorInfo.IME_ACTION_PREVIOUS -> cachedActionPrevLabel
                        else -> cachedActionEnterLabel
                    }
                }
            }
            else -> {}
        }

        var sz = if (customLabel != null) {
            if (key.isRectangular) key.ry * 0.58f else min(key.rx, key.ry) * 0.50f
        } else if (key.isRectangular) {
            val txt = label
            val codePoints = if (txt.isEmpty()) 0 else txt.codePointCount(0, txt.length)
            if (key.type == KeyboardLayoutEngine.KeyType.TOGGLE) {
                min(key.rx * 1.15f, key.ry * 0.70f)
            } else if (key.type == KeyboardLayoutEngine.KeyType.SYMBOLS_TOGGLE) {
                min(key.rx * 0.95f, key.ry * 0.70f)
            } else if (codePoints <= 1) {
                min(key.rx * 1.85f, key.ry * 1.18f)
            } else if (codePoints <= 3) {
                min(key.rx * 1.0f, key.ry * 0.75f)
            } else {
                min(key.rx * 0.72f, key.ry * 0.58f)
            }
        } else {
            val txt = label
            val codePoints = if (txt.isEmpty()) 0 else txt.codePointCount(0, txt.length)
            if (codePoints <= 1) {
                min(key.rx, key.ry) * 0.76f
            } else {
                min(key.rx, key.ry) * 0.55f
            }
        }

        if (!key.isRectangular && key.type == KeyboardLayoutEngine.KeyType.SHIFT && capsLock) {
            sz *= 1.30f
        }

        pText.textSize = sz
        pText.isFakeBoldText = customLabel != null
        pText.typeface = if (!key.isRectangular && key.type == KeyboardLayoutEngine.KeyType.SHIFT && capsLock) {
            boldTypeface
        } else {
            sharedTypeface
        }
        pText.getFontMetrics(fontMetrics)
        val ty = key.cy - (fontMetrics.ascent + fontMetrics.descent) / 2f

        val drawCx = overrideCx ?: key.cx

        val vectorIcon = if (customLabel == null && key.type == KeyboardLayoutEngine.KeyType.DELETE) {
            if (pressed) vectorDeleteFilled else vectorDelete
        } else {
            null
        }

        val dr = if (customLabel != null || vectorIcon != null) {
            null
        } else if (themeObj.id == "default" && (key.type == KeyboardLayoutEngine.KeyType.ENTER && layoutMode != KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC && !key.isRectangular)) {
            null
        } else {
            when (key.type) {
                KeyboardLayoutEngine.KeyType.SHIFT -> when {
                    capsLock -> iconShiftFilled
                    shifted -> iconShiftActive
                    else -> iconShift
                }
                KeyboardLayoutEngine.KeyType.ENTER -> {
                    when (currentImeAction) {
                        EditorInfo.IME_ACTION_SEND -> iconSend
                        EditorInfo.IME_ACTION_SEARCH -> iconSearch
                        EditorInfo.IME_ACTION_DONE -> iconDone
                        EditorInfo.IME_ACTION_GO -> iconGo
                        else -> iconEnter
                    }
                }
                KeyboardLayoutEngine.KeyType.SYMBOLS_TOGGLE -> null
                KeyboardLayoutEngine.KeyType.SYMBOL_PAGE -> null
                KeyboardLayoutEngine.KeyType.FONT_PAGE -> null
                KeyboardLayoutEngine.KeyType.EMOJI -> if (themeObj.backgroundImageUri != null) iconEmojiFilled else iconEmoji
                KeyboardLayoutEngine.KeyType.CLIPBOARD -> null
                KeyboardLayoutEngine.KeyType.LANGUAGE -> iconLanguage
                KeyboardLayoutEngine.KeyType.SPACE -> if (layoutMode == KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC) iconSpace else null
                else -> null
            }
        }

        val useFastCachedColors = !isFlatPress && individualColor == null && (!pressed || activeBgColor == colorPress)
        val isLightBg: Boolean
        val textColorCalculated: Int
        val iconTint: Int

        if (useFastCachedColors) {
            isLightBg = when {
                pressed -> isLightPressBgCached
                isShiftActive -> isLightShiftActiveBgCached
                key.type == KeyboardLayoutEngine.KeyType.SHIFT -> isLightShiftInactiveBgCached
                isSpecialKey -> isLightSpecBgCached
                else -> isLightFillBgCached
            }
            textColorCalculated = when {
                pressed -> when {
                    isShiftActive -> cachedTextPressShiftActiveColor
                    isActionKey -> cachedTextPressActionColor
                    else -> cachedTextPressNormalColor
                }
                isShiftActive -> cachedTextShiftActiveColor
                key.type == KeyboardLayoutEngine.KeyType.SHIFT -> cachedTextShiftInactiveColor
                isSpecialKey -> cachedTextSpecColor
                else -> cachedTextFillColor
            }
            iconTint = when {
                key.type == KeyboardLayoutEngine.KeyType.DELETE && pressed && themeObj.deletePressedIconColor != null -> colorDeletePressedIcon
                isShiftActive && colorShiftActiveText != null -> textColorCalculated
                isActionKey && colorSpecialText != null -> textColorCalculated
                themeObj.id == "m3_dynamic" -> {
                    when (key.type) {
                        KeyboardLayoutEngine.KeyType.EMOJI,
                        KeyboardLayoutEngine.KeyType.FUNCTIONS,
                        KeyboardLayoutEngine.KeyType.LANGUAGE -> colorIcon
                        else -> textColorCalculated
                    }
                }
                isShiftActive -> if (isLightBg) Color.BLACK else Color.WHITE
                key.type == KeyboardLayoutEngine.KeyType.EMOJI ||
                    key.type == KeyboardLayoutEngine.KeyType.FUNCTIONS ||
                    key.type == KeyboardLayoutEngine.KeyType.LANGUAGE -> {
                    when {
                        pressed -> cachedSpecialIconPressTint
                        isSpecialKey -> cachedSpecialIconSpecTint
                        else -> cachedSpecialIconFillTint
                    }
                }
                else -> textColorCalculated
            }
        } else {
            val effectiveBgColor = compositeAgainstBase(
                if (isFlatPress) ColorUtils.setAlphaComponent(activeBgColor, targetAlpha) else activeBgColor
            )
            isLightBg = ColorUtils.calculateLuminance(effectiveBgColor) > 0.5
            val shiftText = colorShiftActiveText
            val specialText = colorSpecialText
            textColorCalculated = when {
                isShiftActive && shiftText != null -> {
                    if (hasReadableContrast(shiftText, effectiveBgColor)) shiftText
                    else if (isLightBg) Color.BLACK else Color.WHITE
                }
                individualColor != null -> {
                    if (individualColor != colorSpec) {
                        when {
                            shiftText != null && hasReadableContrast(shiftText, effectiveBgColor) -> shiftText
                            specialText != null && hasReadableContrast(specialText, effectiveBgColor) -> specialText
                            else -> if (isLightBg) Color.BLACK else Color.WHITE
                        }
                    } else {
                        when {
                            specialText != null && hasReadableContrast(specialText, effectiveBgColor) -> specialText
                            else -> if (isLightBg) Color.BLACK else Color.WHITE
                        }
                    }
                }
                isActionKey && specialText != null -> {
                    if (hasReadableContrast(specialText, effectiveBgColor)) specialText
                    else if (isLightBg) Color.BLACK else Color.WHITE
                }
                themeObj.id == "m3_dynamic" -> colorText
                isKeyTextColorCustom -> {
                    if (hasReadableContrast(colorText, effectiveBgColor)) colorText
                    else if (isLightBg) Color.BLACK else Color.WHITE
                }
                isLightBg != isLightTextCached && hasReadableContrast(colorText, effectiveBgColor) -> colorText
                else -> if (isLightBg) Color.BLACK else Color.WHITE
            }
            iconTint = when {
                key.type == KeyboardLayoutEngine.KeyType.DELETE && pressed && themeObj.deletePressedIconColor != null -> colorDeletePressedIcon
                isFlatPress -> textColorCalculated
                isShiftActive && shiftText != null -> textColorCalculated
                individualColor != null -> textColorCalculated
                isActionKey && specialText != null -> textColorCalculated
                themeObj.id == "m3_dynamic" -> {
                    when (key.type) {
                        KeyboardLayoutEngine.KeyType.EMOJI,
                        KeyboardLayoutEngine.KeyType.FUNCTIONS,
                        KeyboardLayoutEngine.KeyType.LANGUAGE -> colorIcon
                        else -> textColorCalculated
                    }
                }
                isShiftActive -> if (isLightBg) Color.BLACK else Color.WHITE
                key.type == KeyboardLayoutEngine.KeyType.EMOJI ||
                    key.type == KeyboardLayoutEngine.KeyType.FUNCTIONS ||
                    key.type == KeyboardLayoutEngine.KeyType.LANGUAGE -> {
                    if (hasReadableContrast(colorIcon, effectiveBgColor)) colorIcon
                    else if (isLightBg) Color.BLACK else Color.WHITE
                }
                else -> textColorCalculated
            }
        }

        val contentAlpha = if (isFlatPress) PRESSED_FLAT_CONTENT_ALPHA else 255

        if (vectorIcon != null) {
            val s = computeIconSize(key)
            val scaleX = s / vectorIcon.viewportWidth
            val scaleY = s / vectorIcon.viewportHeight
            val isRtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
            pVectorIcon.color = iconTint
            pVectorIcon.alpha = contentAlpha
            canvas.withSave {
                if (isRtl && vectorIcon.autoMirror) {
                    translate(drawCx + s / 2f, key.cy - s / 2f)
                    scale(-scaleX, scaleY)
                } else {
                    translate(drawCx - s / 2f, key.cy - s / 2f)
                    scale(scaleX, scaleY)
                }
                drawPath(vectorIcon.path, pVectorIcon)
            }
            if (contentAlpha != 255) pVectorIcon.alpha = 255
        } else if (dr != null) {
            val s = computeIconSize(key).toInt()
            dr.setBounds((drawCx - s / 2).toInt(), (key.cy - s / 2).toInt(), (drawCx + s / 2).toInt(), (key.cy + s / 2).toInt())
            if (drawableTintCache[dr] != iconTint) {
                dr.setTint(iconTint)
                drawableTintCache[dr] = iconTint
            }
            if (contentAlpha != 255) {
                dr.alpha = contentAlpha
                dr.draw(canvas)
                dr.alpha = 255
            } else {
                dr.draw(canvas)
            }
        } else {
            pText.color = textColorCalculated
            pText.alpha = contentAlpha
            var drawLabel = customLabel ?: label
            if (customLabel == null && themeObj.id == "default" && (key.type == KeyboardLayoutEngine.KeyType.ENTER && layoutMode != KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC)) {
                drawLabel = ""
            }
            if (drawLabel.isNotEmpty()) canvas.drawText(drawLabel, drawCx, ty, pText)
            if (key.type == KeyboardLayoutEngine.KeyType.SPACE &&
                spaceSwipeProgress > 0.01f &&
                layoutMode != KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC
            ) {
                val chevronSize = min(key.ry * 0.24f, 11f)
                val baseOffset = if (drawLabel.isNotBlank()) {
                    if (drawLabel != lastSpaceLabel || sz != lastSpaceTextSize) {
                        lastSpaceLabel = drawLabel
                        lastSpaceTextSize = sz
                        lastSpaceLabelWidth = pText.measureText(drawLabel)
                    }
                    lastSpaceLabelWidth * 0.5f + chevronSize * 2.2f
                } else {
                    key.rx * 0.42f
                }
                val spread = baseOffset + chevronSize * 0.65f * spaceSwipeProgress
                val chevronAlpha = (195f * spaceSwipeProgress * (contentAlpha / 255f)).toInt().coerceIn(0, 255)
                pChevron.color = ColorUtils.setAlphaComponent(textColorCalculated, chevronAlpha)
                pChevron.strokeWidth = max(2.2f, chevronSize * 0.22f)

                // Chevron izquierdo (‹)
                val lx = drawCx - spread
                canvas.drawLine(lx + chevronSize * 0.5f, key.cy - chevronSize * 0.7f, lx - chevronSize * 0.4f, key.cy, pChevron)
                canvas.drawLine(lx - chevronSize * 0.4f, key.cy, lx + chevronSize * 0.5f, key.cy + chevronSize * 0.7f, pChevron)

                // Chevron derecho (›)
                val rxPos = drawCx + spread
                canvas.drawLine(rxPos - chevronSize * 0.5f, key.cy - chevronSize * 0.7f, rxPos + chevronSize * 0.4f, key.cy, pChevron)
                canvas.drawLine(rxPos + chevronSize * 0.4f, key.cy, rxPos - chevronSize * 0.5f, key.cy + chevronSize * 0.7f, pChevron)
            }
            if (showLongPressIndicators && key.alternatives.isNotEmpty()) {
                val dotR = if (key.isRectangular) min(key.rx, key.ry) * 0.085f else key.rx * 0.08f
                val dx = if (key.isRectangular) drawCx + key.rx * 0.58f else key.cx + key.rx * 0.42f
                val dy = if (key.isRectangular) key.cy - key.ry * 0.58f else key.cy - key.ry * 0.50f
                pPopupBg.color = pText.color
                pPopupBg.alpha = (150 * contentAlpha) / 255
                canvas.drawCircle(dx, dy, dotR, pPopupBg)
                pPopupBg.alpha = 255
            }
            pText.alpha = 255
        }
    }

    fun updateHexPath(path: Path, cx: Float, cy: Float, rx: Float, ry: Float, rounding: Float = hexKeyRounding) {
        val s32 = 0.8660254f
        val r = rx * s32
        val h = ry
        val clampedRounding = rounding.coerceIn(0f, 0.50f)
        fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

        hexPx[0] = cx; hexPx[1] = cx + r; hexPx[2] = cx + r
        hexPx[3] = cx; hexPx[4] = cx - r; hexPx[5] = cx - r
        hexPy[0] = cy - h; hexPy[1] = cy - h / 2f; hexPy[2] = cy + h / 2f
        hexPy[3] = cy + h; hexPy[4] = cy + h / 2f; hexPy[5] = cy - h / 2f

        path.reset()
        if (clampedRounding <= 0.001f) {
            path.moveTo(hexPx[0], hexPy[0])
            for (i in 1..5) {
                path.lineTo(hexPx[i], hexPy[i])
            }
            path.close()
            return
        }

        val startX = lerp(hexPx[0], hexPx[5], clampedRounding)
        val startY = lerp(hexPy[0], hexPy[5], clampedRounding)
        path.moveTo(startX, startY)

        for (i in 0..5) {
            val next = (i + 1) % 6
            path.quadTo(hexPx[i], hexPy[i], lerp(hexPx[i], hexPx[next], clampedRounding), lerp(hexPy[i], hexPy[next], clampedRounding))
            path.lineTo(lerp(hexPx[next], hexPx[i], clampedRounding), lerp(hexPy[next], hexPy[i], clampedRounding))
        }
        path.close()
    }
}
