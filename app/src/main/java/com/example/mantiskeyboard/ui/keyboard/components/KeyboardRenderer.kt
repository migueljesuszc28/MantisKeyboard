package com.example.mantiskeyboard.ui.keyboard.components

import android.content.Context
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.StaticLayout
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorNode
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardString
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

class KeyboardRenderer(private val context: Context) {

    companion object {
        /** Opacidad atenuada (~53%) para el carácter/icono al presionar una tecla sin animación de rebote (estilo Gboard). */
        const val PRESSED_FLAT_CONTENT_ALPHA = 135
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
    private val ownedBitmaps = mutableListOf<Bitmap>()

    private fun imageVectorToDrawable(imageVector: ImageVector): Drawable {
        val density = Density(context)
        val width = with(density) { 24.dp.toPx().toInt() }
        val height = with(density) { 24.dp.toPx().toInt() }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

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
                    is VectorGroup -> {
                        addNodes(node)
                    }
                }
            }
        }
        addNodes(imageVector.root)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        val scale = density.density
        val matrix = Matrix().apply { setScale(scale, scale) }
        path.transform(matrix)

        canvas.drawPath(path, paint)
        ownedBitmaps.add(bitmap)
        return BitmapDrawable(context.resources, bitmap)
    }

    // Icons
    val iconShift: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_shift)?.mutate() }
    val iconShiftActive: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_shift_active)?.mutate() }
    val iconShiftFilled: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_shift_filled)?.mutate() }
    val iconDelete: Drawable? by lazy { imageVectorToDrawable(Icons.AutoMirrored.Outlined.Backspace) }
    val iconDeleteFilled: Drawable? by lazy { imageVectorToDrawable(Icons.AutoMirrored.Filled.Backspace) }
    val iconEnter: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_enter)?.mutate() }
    val iconSend: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_send)?.mutate() }
    val iconSearch: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_search)?.mutate() }
    val iconDone: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_done)?.mutate() }
    val iconGo: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_go)?.mutate() }
    val iconEmoji: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_emoji)?.mutate() }
    val iconEmojiFilled: Drawable? by lazy { ContextCompat.getDrawable(context, R.drawable.ic_emoji_filled)?.mutate() }
    val iconPuzzle: Drawable? by lazy { imageVectorToDrawable(Icons.Outlined.Extension) }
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

    // Caches
    val staticLayoutCache = object : LinkedHashMap<String, StaticLayout>(100, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, StaticLayout>?): Boolean = size > 100
    }

    private var isLightTextCached = false
    private var cachedAssumedBaseColor = Color.BLACK
    private var isLightFillBgCached = false
    private var isLightSpecBgCached = false
    private var isLightPressBgCached = false
    private var isLightShiftActiveBgCached = false
    private var isLightShiftInactiveBgCached = false
    private var isLightThemeBgCached = false

    private val rectF = RectF()
    private val fontMetrics = Paint.FontMetrics()

    private var boldTypeface: Typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    var sharedTypeface: Typeface = Typeface.DEFAULT
        set(value) {
            if (field != value) {
                field = value
                boldTypeface = Typeface.create(value, Typeface.BOLD)
                pText.typeface = value
            }
        }

    private fun isColorLight(color: Int): Boolean {
        val composite = if (Color.alpha(color) < 255) {
            ColorUtils.compositeColors(color, cachedAssumedBaseColor)
        } else {
            color
        }
        return ColorUtils.calculateLuminance(composite) > 0.5
    }

    fun clearCaches() {
        staticLayoutCache.clear()
    }

    fun release() {
        clearCaches()
        pFill.maskFilter = null
        pSpec.maskFilter = null
        pPress.maskFilter = null
        pStroke.maskFilter = null
        ownedBitmaps.forEach { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
        ownedBitmaps.clear()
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
        isLightThemeBgCached = isColorLight(if (theme.backgroundColor != Color.TRANSPARENT) theme.backgroundColor else colorFill)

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

        if (theme.keysBlur > 0.1f) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                view.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            } else {
                view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            }
            val radius = theme.keysBlur.coerceAtLeast(0.1f)
            val filter = BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL)
            pFill.maskFilter = filter
            pSpec.maskFilter = filter
            pPress.maskFilter = filter
            pStroke.maskFilter = filter
        } else {
            view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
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

    var isMultiLine: Boolean = false
    var currentImeAction: Int = 0
    var language: String = "es"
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
        val isFlatTransparentPress = pressed && !keyBounceEnabled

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
                pPress.color = resolvedPressColor
                pPress
            }
            isShiftActive -> { pFill.color = colorShiftActive; pFill }
            key.type == KeyboardLayoutEngine.KeyType.SHIFT -> { pFill.color = colorShiftInactive; pFill }
            individualColor != null -> { pFill.color = individualColor; pFill }
            isSpecialKey -> { pSpec.color = colorSpec; pSpec }
            else -> { pFill.color = colorFill; pFill }
        }
        activeBgColor = if (isFlatTransparentPress) {
            if (themeObj.backgroundColor != Color.TRANSPARENT) themeObj.backgroundColor else colorFill
        } else {
            fill.color
        }
        val baseColor = when {
            pressed -> pPress.color
            isShiftActive -> colorShiftActive
            key.type == KeyboardLayoutEngine.KeyType.SHIFT -> colorShiftInactive
            individualColor != null -> individualColor
            isSpecialKey -> colorSpec
            else -> colorFill
        }
        val baseAlpha = Color.alpha(baseColor)
        val targetAlpha = ((baseAlpha / 255f) * themeObj.keysOpacity * 255).toInt().coerceIn(0, 255)
        fill.alpha = targetAlpha

        if (!isFlatTransparentPress) {
            canvas.drawPath(key.path, fill)

            if (strokeWidth > 0f && Color.alpha(colorStroke) > 0) {
                val oldWidth = pStroke.strokeWidth
                val strokeAlpha = ((Color.alpha(colorStroke) / 255f) * themeObj.keysOpacity * 255).toInt().coerceIn(0, 255)
                pStroke.color = ColorUtils.setAlphaComponent(colorStroke, strokeAlpha)
                pStroke.strokeWidth = strokeWidth / appliedScale
                canvas.drawPath(key.strokePath, pStroke)
                pStroke.strokeWidth = oldWidth
            }
        }

        if (key.isHalfLeft || key.isHalfRight) return
        if (overrideCx != null && key.display.isEmpty()) return

        val label = if (shifted && key.type == KeyboardLayoutEngine.KeyType.CHAR && key.value.length == 1 && key.value[0].isLetter()) key.display.uppercase() else key.display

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
                    val labelStr = context.getKeyboardString(R.string.key_label_shift, language)
                    customLabel = if (capsLock) labelStr.uppercase(Locale.getDefault()) else labelStr
                }
            }
            KeyboardLayoutEngine.KeyType.DELETE -> {
                if (isDeleteWithText) {
                    customLabel = context.getKeyboardString(R.string.key_label_delete, language)
                }
            }
            KeyboardLayoutEngine.KeyType.ENTER -> {
                if (isEnterWithText && !key.isRectangular) {
                    customLabel = when (currentImeAction) {
                        EditorInfo.IME_ACTION_GO -> context.getKeyboardString(R.string.key_action_go, language)
                        EditorInfo.IME_ACTION_SEARCH -> context.getKeyboardString(R.string.key_action_search, language)
                        EditorInfo.IME_ACTION_SEND -> context.getKeyboardString(R.string.key_action_send, language)
                        EditorInfo.IME_ACTION_NEXT -> context.getKeyboardString(R.string.key_action_next, language)
                        EditorInfo.IME_ACTION_DONE -> context.getKeyboardString(R.string.key_action_done, language)
                        EditorInfo.IME_ACTION_PREVIOUS -> context.getKeyboardString(R.string.key_action_prev, language)
                        else -> context.getKeyboardString(R.string.key_label_enter, language)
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

        val dr = if (customLabel != null) {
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
                KeyboardLayoutEngine.KeyType.DELETE -> if (pressed) iconDeleteFilled else iconDelete
                KeyboardLayoutEngine.KeyType.ENTER -> {
                    when (currentImeAction) {
                        EditorInfo.IME_ACTION_SEND -> iconSend
                        EditorInfo.IME_ACTION_SEARCH -> iconSearch
                        EditorInfo.IME_ACTION_DONE -> iconDone
                        EditorInfo.IME_ACTION_GO -> iconGo
                        else -> iconEnter
                    }
                }
                KeyboardLayoutEngine.KeyType.SYMBOL_PAGE -> null
                KeyboardLayoutEngine.KeyType.FONT_PAGE -> null
                KeyboardLayoutEngine.KeyType.EMOJI -> if (themeObj.backgroundImageUri != null) iconEmojiFilled else iconEmoji
                KeyboardLayoutEngine.KeyType.CLIPBOARD -> null
                KeyboardLayoutEngine.KeyType.FUNCTIONS -> iconPuzzle
                KeyboardLayoutEngine.KeyType.LANGUAGE -> iconLanguage
                KeyboardLayoutEngine.KeyType.SPACE -> if (layoutMode == KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC) iconSpace else null
                else -> null
            }
        }

        val isLightBg = when {
            isFlatTransparentPress -> isLightThemeBgCached
            pressed -> if (activeBgColor == colorPress) isLightPressBgCached else isColorLight(activeBgColor)
            isShiftActive -> isLightShiftActiveBgCached
            key.type == KeyboardLayoutEngine.KeyType.SHIFT -> isLightShiftInactiveBgCached
            individualColor != null -> isColorLight(individualColor)
            isSpecialKey -> isLightSpecBgCached
            else -> isLightFillBgCached
        }
        val isLightText = isLightTextCached
        val textColorCalculated = when {
            isShiftActive && colorShiftActiveText != null -> colorShiftActiveText!!
            isActionKey && colorSpecialText != null -> colorSpecialText!!
            themeObj.id == "m3_dynamic" -> colorText
            isKeyTextColorCustom -> if (isLightBg) Color.BLACK else colorText
            isLightBg == isLightText -> if (isLightBg) Color.BLACK else Color.WHITE
            isLightBg -> Color.BLACK
            else -> colorText
        }

        val contentAlpha = if (isFlatTransparentPress) PRESSED_FLAT_CONTENT_ALPHA else 255

        if (dr != null) {
            val s = if (key.isRectangular) {
                (min(key.rx * 1.45f, key.ry * 1.15f)).toInt()
            } else {
                (min(key.rx, key.ry) * 1.15f).toInt()
            }
            dr.setBounds((drawCx - s / 2).toInt(), (key.cy - s / 2).toInt(), (drawCx + s / 2).toInt(), (key.cy + s / 2).toInt())
            val tint = when {
                isFlatTransparentPress -> textColorCalculated
                key.type == KeyboardLayoutEngine.KeyType.DELETE && pressed && themeObj.deletePressedIconColor != null -> colorDeletePressedIcon
                isShiftActive && colorShiftActiveText != null -> colorShiftActiveText!!
                isActionKey && colorSpecialText != null -> colorSpecialText!!
                themeObj.id == "m3_dynamic" -> {
                    when (key.type) {
                        KeyboardLayoutEngine.KeyType.EMOJI,
                        KeyboardLayoutEngine.KeyType.FUNCTIONS,
                        KeyboardLayoutEngine.KeyType.LANGUAGE -> colorIcon
                        else -> textColorCalculated
                    }
                }
                individualColor != null -> if (isLightBg) Color.BLACK else Color.WHITE
                isShiftActive -> if (isLightBg) Color.BLACK else Color.WHITE
                isLightBg -> Color.BLACK
                key.type == KeyboardLayoutEngine.KeyType.EMOJI ||
                    key.type == KeyboardLayoutEngine.KeyType.FUNCTIONS ||
                    key.type == KeyboardLayoutEngine.KeyType.LANGUAGE -> colorIcon
                else -> textColorCalculated
            }
            dr.setTint(tint)
            dr.alpha = contentAlpha
            dr.draw(canvas)
            dr.alpha = 255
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
                val baseOffset = if (drawLabel.isNotEmpty()) pText.measureText(drawLabel) * 0.5f + chevronSize * 2.2f else key.rx * 0.42f
                val spread = baseOffset + chevronSize * 0.65f * spaceSwipeProgress
                val oldStroke = pStroke.strokeWidth
                val oldColor = pStroke.color
                val oldAlpha = pStroke.alpha
                val chevronAlpha = (195f * spaceSwipeProgress * (contentAlpha / 255f)).toInt().coerceIn(0, 255)
                pStroke.color = ColorUtils.setAlphaComponent(textColorCalculated, chevronAlpha)
                pStroke.strokeWidth = max(2.2f, chevronSize * 0.22f)

                // Chevron izquierdo (‹)
                val lx = drawCx - spread
                canvas.drawLine(lx + chevronSize * 0.5f, key.cy - chevronSize * 0.7f, lx - chevronSize * 0.4f, key.cy, pStroke)
                canvas.drawLine(lx - chevronSize * 0.4f, key.cy, lx + chevronSize * 0.5f, key.cy + chevronSize * 0.7f, pStroke)

                // Chevron derecho (›)
                val rxPos = drawCx + spread
                canvas.drawLine(rxPos - chevronSize * 0.5f, key.cy - chevronSize * 0.7f, rxPos + chevronSize * 0.4f, key.cy, pStroke)
                canvas.drawLine(rxPos + chevronSize * 0.4f, key.cy, rxPos - chevronSize * 0.5f, key.cy + chevronSize * 0.7f, pStroke)

                pStroke.strokeWidth = oldStroke
                pStroke.color = oldColor
                pStroke.alpha = oldAlpha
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

        val px = floatArrayOf(cx, cx + r, cx + r, cx, cx - r, cx - r)
        val py = floatArrayOf(cy - h, cy - h/2f, cy + h/2f, cy + h, cy + h/2f, cy - h/2f)

        path.reset()
        if (clampedRounding <= 0.001f) {
            path.moveTo(px[0], py[0])
            for (i in 1..5) {
                path.lineTo(px[i], py[i])
            }
            path.close()
            return
        }

        val startX = lerp(px[0], px[5], clampedRounding)
        val startY = lerp(py[0], py[5], clampedRounding)
        path.moveTo(startX, startY)

        for (i in 0..5) {
            val next = (i + 1) % 6
            path.quadTo(px[i], py[i], lerp(px[i], px[next], clampedRounding), lerp(py[i], py[next], clampedRounding))
            path.lineTo(lerp(px[next], px[i], clampedRounding), lerp(py[next], py[i], clampedRounding))
        }
        path.close()
    }
}
