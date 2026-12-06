package com.example.mantiskeyboard.ui.keyboard.components

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.animation.DecelerateInterpolator
import java.util.IdentityHashMap
import java.util.Locale
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import androidx.datastore.preferences.core.Preferences
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.service.KeyboardService
import kotlinx.coroutines.*
import kotlin.math.*

class KeyboardView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private val engine = KeyboardLayoutEngine().apply {
        layoutType = ThemeUtils.DEFAULT_LAYOUT_TYPE
    }
    private val renderer = KeyboardRenderer(context)

    init {
        isClickable = true
        isFocusable = false
        isFocusableInTouchMode = false
    }

    interface Listener {
        fun onChar(text: String)
        fun onCharWithPoint(text: String, x: Float, y: Float) {}
        fun onDelete()
        fun onDeleteWord() {}
        fun onEnter()
        fun onLongPressSelect(char: String)
        fun onSymbolPageChange(page: String)
        fun onKeyClick(key: KeyboardLayoutEngine.Key) {}
        fun onGesture(points: List<PointF>) {}
        fun onGestureWithTimestamps(points: List<PointF>, timestamps: List<Long>) { onGesture(points) }
        fun onLiveGesture(points: List<PointF>) {}
        fun onLiveGestureWithTimestamps(points: List<PointF>, timestamps: List<Long>) { onLiveGesture(points) }
        fun onLayoutUpdated(keyCenters: Map<Char, PointF>) {}
    }

    var listener: Listener? = null
    var shifted = false
        set(value) {
            if (field != value) {
                field = value
                if (!value) capsLock = false
                if ((layoutMode == KeyboardLayoutEngine.LayoutMode.FONTS) && (width > 0)) buildLayout(width.toFloat())
                invalidateKeysCache()
            }
        }
    var capsLock = false
        set(value) {
            if (field != value) {
                field = value
                if (width > 0) buildLayout(width.toFloat())
                invalidateKeysCache()
            }
        }

    var layoutMode = KeyboardLayoutEngine.LayoutMode.ALPHA
        set(value) {
            if (field != value) {
                field = value
                renderer.layoutMode = value
                requestLayout()
                if (width > 0) buildLayout(width.toFloat())
                invalidateKeysCache()
            }
        }
    var symbolPage: String = "basic"
    var fontPage: Int = 0

    var language: String = "es"
        set(value) {
            if (field != value) {
                field = value
                engine.language = value
                renderer.language = value
                if (width > 0) buildLayout(width.toFloat())
                invalidateKeysCache()
            }
        }

    var layoutType: String = ThemeUtils.DEFAULT_LAYOUT_TYPE
        set(value) {
            val changed = (field != value) || (engine.layoutType != value)
            val modeSwitched = (field != value) && isAttachedToWindow && width > 0 && height > 0 && keys.isNotEmpty()
            field = value
            engine.layoutType = value
            if (changed) {
                if (modeSwitched) {
                    captureOutgoingLayoutForTransition()
                }
                requestLayout()
                if (width > 0) buildLayout(width.toFloat())
                invalidateKeysCache()
            }
        }

    var showNumberRow: Boolean = true
        set(value) {
            val changed = (field != value) || (engine.showNumberRow != value)
            field = value
            engine.showNumberRow = value
            if (changed) {
                requestLayout()
                if (width > 0) buildLayout(width.toFloat())
                invalidateKeysCache()
            }
        }

    var isSplitMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                engine.isSplitMode = value
                if (width > 0) buildLayout(width.toFloat())
                invalidateKeysCache()
            }
        }

    private var showKeyPopup: Boolean = true
    private var showLongPressIndicators: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                renderer.showLongPressIndicators = value
                invalidateKeysCache()
            }
        }
    private var hexPopupScale: Float = ThemeUtils.DEFAULT_HEX_POPUP_SCALE / 100f
    private var qwertyPopupScale: Float = ThemeUtils.DEFAULT_QWERTY_POPUP_SCALE / 100f
    private fun popupScaleForKey(key: KeyboardLayoutEngine.Key): Float =
        if (key.isRectangular || layoutType == "qwerty") qwertyPopupScale else hexPopupScale
    private var hexKeyScale: Float = 0.90f
        set(value) {
            field = value
            engine.hexKeyScale = value
        }
    private var qwertyKeyScale: Float = 0.90f
        set(value) {
            field = value
            engine.qwertyKeyScale = value
        }
    private var hexCornerRounding: Float = 0.28f
        set(value) {
            field = value
            engine.hexCornerRounding = value
            renderer.hexKeyRounding = value
        }
    private var qwertyCornerFactor: Float = 1.0f
        set(value) {
            field = value
            engine.qwertyCornerFactor = value
            renderer.qwertyKeyCornerFactor = value
        }
    private var cachedLongPressTimeout: Long = 259L
    private var cachedKeyboardHeight: Int = 50
    var isResizeMode: Boolean = false
    var hasPendingCommittedHeight: Boolean = false

    private val viewScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var prefsJob: Job? = null

    var longPressAlternatives: Map<Char, List<String>> = emptyMap()
        set(value) {
            field = value; engine.longPressAlternatives = value
        }
    var symbolPages: Map<String, List<String>> = emptyMap()
        set(value) {
            field = value; engine.symbolPages = value
        }
    var fontPages: List<List<String>> = emptyList()
        set(value) {
            field = value; engine.fontPages = value
        }

    var keyboardTheme: KeyboardTheme? = null
        set(value) {
            if (field != value) {
                field = value
                renderer.clearCaches()
                if (value != null) applyTheme(value)
                else updateColors()
                invalidateKeysCache()
            }
        }

    var drawBackground: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (!value) {
                    bgLoadJob?.cancel()
                    bgLoadJob = null
                    backgroundImage?.recycle()
                    backgroundBlurImage?.recycle()
                    backgroundImage = null
                    backgroundBlurImage = null
                    currentBackgroundUri = null
                    currentBackgroundBlur = -1f
                } else {
                    keyboardTheme?.let { theme ->
                        if (theme.backgroundImageUri != null) {
                            loadBackgroundImage(theme.backgroundImageUri, theme.backgroundBlur)
                            currentBackgroundUri = theme.backgroundImageUri
                            currentBackgroundBlur = theme.backgroundBlur
                        }
                    }
                }
                invalidate()
            }
        }

    private var backgroundImage: Bitmap? = null
    private var backgroundBlurImage: Bitmap? = null
    private var currentBackgroundUri: String? = null
    private var currentBackgroundBlur: Float = -1f

    private val gestureTrailPath = Path()
    private val gesturePoints = mutableListOf<PointF>()
    private val gestureTimestamps = mutableListOf<Long>()
    private var isGestureActive = false
    private var isSwipeDeletingWord = false
    private var lastDeleteSwipeX = 0f
    private var isDissolvingTrail = false
    private var dissolveStartTime = 0L
    private var isShiftGesture = false
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    private var lastLiveGestureTime = 0L
    private val gestureThreshold get() = if (keys.isNotEmpty()) (keys.first().rx * 1.8f).coerceAtLeast(80f) else 80f

    var livePredictedWord: String = ""
        set(value) {
            if (field != value) {
                field = value
                if (isGestureActive) invalidate()
            }
        }

    private val pGesture = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 12f
    }

    private val pFloatingText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 34f
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val pFloatingBg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pFloatingShadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pFloatingStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val floatingRect = RectF()

    private fun applyTheme(theme: KeyboardTheme) {
        renderer.applyTheme(theme, this)
        keyPreviewManager.updateTheme(renderer, theme)
        longPressPopupManager.updateTheme(renderer, theme)
        pGesture.color = renderer.colorShiftActive
        setBackgroundColor(Color.TRANSPARENT)
        if (drawBackground) {
            if (theme.backgroundImageUri != currentBackgroundUri || theme.backgroundBlur != currentBackgroundBlur) {
                loadBackgroundImage(theme.backgroundImageUri, theme.backgroundBlur)
                currentBackgroundUri = theme.backgroundImageUri
                currentBackgroundBlur = theme.backgroundBlur
            }
        } else {
            bgLoadJob?.cancel()
            bgLoadJob = null
            backgroundImage?.recycle()
            backgroundBlurImage?.recycle()
            backgroundImage = null
            backgroundBlurImage = null
            currentBackgroundUri = null
            currentBackgroundBlur = -1f
        }
        invalidateKeysCache()
    }

    private var bgLoadJob: Job? = null

    private fun loadBackgroundImage(uriString: String?, blurRadius: Float) {
        bgLoadJob?.cancel()
        if (uriString == null || !drawBackground) {
            backgroundImage?.recycle(); backgroundBlurImage?.recycle()
            backgroundImage = null; backgroundBlurImage = null
            invalidate()
            return
        }
        bgLoadJob = viewScope.launch(Dispatchers.IO) {
            try {
                val original = ThemeUtils.loadBitmapFromUri(context, uriString)
                val blurred = if (blurRadius > 0 && original != null) ThemeUtils.blurBitmap(original, blurRadius) else null
                withContext(Dispatchers.Main) {
                    if (!isAttachedToWindow || !drawBackground) {
                        original?.recycle()
                        if (blurred !== original) blurred?.recycle()
                        return@withContext
                    }
                    backgroundImage?.recycle(); backgroundBlurImage?.recycle()
                    backgroundImage = original
                    backgroundBlurImage = blurred
                    invalidate()
                }
            } catch (e: Exception) {
                Log.e("HexKB", "Error loading background image", e)
            }
        }
    }

    fun resetState() {
        clearTransientTouchState(dismissPopups = true)
        val modeChanged = layoutMode != KeyboardLayoutEngine.LayoutMode.ALPHA
        val pageChanged = symbolPage != "basic"
        symbolPage = "basic"
        layoutMode = KeyboardLayoutEngine.LayoutMode.ALPHA
        if (!modeChanged && pageChanged) {
            if (width > 0) buildLayout(width.toFloat())
            invalidateKeysCache()
        } else if (!modeChanged) {
            invalidate()
        }
    }

    private var keyBounceEnabled = true
        set(value) {
            if (field != value) {
                field = value
                renderer.keyBounceEnabled = value
                if (!value) {
                    stopSpringAnimationLoop()
                    invalidateKeysCache()
                }
            }
        }
    private var gestureTypingEnabled = true
    internal var spacebarCursorControlEnabled = true

    internal fun applyPrefs(prefs: Preferences): Boolean {
        showKeyPopup = prefs[ThemeUtils.SHOW_KEY_POPUP] ?: true
        keyPreviewManager.isEnabled = showKeyPopup
        showLongPressIndicators = prefs[ThemeUtils.SHOW_LONG_PRESS_INDICATORS] ?: true
        keyBounceEnabled = prefs[ThemeUtils.KEY_BOUNCE_ANIMATION] ?: true
        gestureTypingEnabled = prefs[ThemeUtils.GESTURE_TYPING_ENABLED] ?: true
        val newSpacebarCursorControl = prefs[ThemeUtils.SPACEBAR_CURSOR_CONTROL] ?: true
        if (spacebarCursorControlEnabled && !newSpacebarCursorControl) {
            isScrollingCursor = false
            animateSpaceSwipeIndicator(false)
        }
        spacebarCursorControlEnabled = newSpacebarCursorControl
        val service = context as? KeyboardService
        val numberRowMode = ThemeUtils.getNumberRowMode(prefs)
        val newShowNumberRow = ThemeUtils.isNumberRowEffective(numberRowMode, service?.isCurrentFieldPassword ?: false)
        hexPopupScale = ThemeUtils.getHexPopupScale(prefs) / 100f
        qwertyPopupScale = ThemeUtils.getQwertyPopupScale(prefs) / 100f
        cachedLongPressTimeout = (prefs[ThemeUtils.LONG_PRESS_DURATION] ?: 259).toLong()
        val newHeight = if (!isResizeMode && !hasPendingCommittedHeight) (prefs[ThemeUtils.KEYBOARD_HEIGHT] ?: 50) else cachedKeyboardHeight
        val newHexKeyScale = ThemeUtils.getHexKeySize(prefs) / 100f
        val newQwertyKeyScale = ThemeUtils.getQwertyKeySize(prefs) / 100f
        val newHexCorner = ThemeUtils.hexCornerPercentToRounding(ThemeUtils.getHexKeyCornerRadius(prefs))
        val newQwertyCorner = ThemeUtils.qwertyCornerPercentToFactor(ThemeUtils.getQwertyKeyCornerRadius(prefs))

        val geometryChanged = (cachedKeyboardHeight != newHeight) ||
            (hexKeyScale != newHexKeyScale) ||
            (qwertyKeyScale != newQwertyKeyScale) ||
            (hexCornerRounding != newHexCorner) ||
            (qwertyCornerFactor != newQwertyCorner)

        cachedKeyboardHeight = newHeight
        hexKeyScale = newHexKeyScale
        qwertyKeyScale = newQwertyKeyScale
        hexCornerRounding = newHexCorner
        qwertyCornerFactor = newQwertyCorner
        showNumberRow = newShowNumberRow

        if (keys.isEmpty() && width > 0) buildLayout(width.toFloat())
        return geometryChanged
    }

    private data class ViewPrefsSnapshot(
        val showKeyPopup: Boolean,
        val showLongPressIndicators: Boolean,
        val keyBounceEnabled: Boolean,
        val gestureTypingEnabled: Boolean,
        val spacebarCursorControl: Boolean,
        val numberRowMode: String,
        val isPassword: Boolean,
        val hexPopupScale: Int,
        val qwertyPopupScale: Int,
        val longPressDuration: Int,
        val keyboardHeight: Int,
        val hexKeySize: Int,
        val qwertyKeySize: Int,
        val hexCornerRadius: Int,
        val qwertyCornerRadius: Int
    )

    private var lastViewPrefsSnapshot: ViewPrefsSnapshot? = null

    private fun buildPrefsSnapshot(prefs: Preferences): ViewPrefsSnapshot {
        val service = context as? KeyboardService
        return ViewPrefsSnapshot(
            showKeyPopup = prefs[ThemeUtils.SHOW_KEY_POPUP] ?: true,
            showLongPressIndicators = prefs[ThemeUtils.SHOW_LONG_PRESS_INDICATORS] ?: true,
            keyBounceEnabled = prefs[ThemeUtils.KEY_BOUNCE_ANIMATION] ?: true,
            gestureTypingEnabled = prefs[ThemeUtils.GESTURE_TYPING_ENABLED] ?: true,
            spacebarCursorControl = prefs[ThemeUtils.SPACEBAR_CURSOR_CONTROL] ?: true,
            numberRowMode = ThemeUtils.getNumberRowMode(prefs),
            isPassword = service?.isCurrentFieldPassword ?: false,
            hexPopupScale = ThemeUtils.getHexPopupScale(prefs),
            qwertyPopupScale = ThemeUtils.getQwertyPopupScale(prefs),
            longPressDuration = prefs[ThemeUtils.LONG_PRESS_DURATION] ?: 259,
            keyboardHeight = if (!isResizeMode && !hasPendingCommittedHeight) (prefs[ThemeUtils.KEYBOARD_HEIGHT] ?: 50) else cachedKeyboardHeight,
            hexKeySize = ThemeUtils.getHexKeySize(prefs),
            qwertyKeySize = ThemeUtils.getQwertyKeySize(prefs),
            hexCornerRadius = ThemeUtils.getHexKeyCornerRadius(prefs),
            qwertyCornerRadius = ThemeUtils.getQwertyKeyCornerRadius(prefs)
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isSoundEffectsEnabled = true
        isHapticFeedbackEnabled = true
        prefsJob?.cancel()
        prefsJob = viewScope.launch {
            ThemeUtils.getDataStore(context).data.collect { prefs ->
                ThemeUtils.updateCachedPrefs(prefs)
                val snapshot = buildPrefsSnapshot(prefs)
                if (snapshot != lastViewPrefsSnapshot) {
                    lastViewPrefsSnapshot = snapshot
                    val geometryChanged = applyPrefs(prefs)
                    if (geometryChanged) {
                        buildLayoutExternally()
                    }
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        prefsJob?.cancel()
        prefsJob = null
        lastViewPrefsSnapshot = null
        bgLoadJob?.cancel()
        bgLoadJob = null
        viewScope.coroutineContext.cancelChildren()
        handler.removeCallbacksAndMessages(null)
        stopSpringAnimationLoop()
        spaceSwipeAnimator?.cancel()
        spaceSwipeAnimator = null
        layoutTransitionAnimator?.cancel()
        layoutTransitionAnimator = null
        layoutTransitionProgress = 1f
        recycleOutgoingLayoutBitmap()
        renderer.spaceSwipeProgress = 0f
        releaseRunnables.clear()
        recentlyReleasedKeys.clear()
        hidePopup(immediate = true)
        keyPreviewManager.release()
        keysCanvas.setBitmap(null)
        keysBitmap?.recycle()
        keysBitmap = null
        cachedActiveKeys.clear()
        needsRedraw = true
        backgroundImage?.recycle()
        backgroundImage = null
        backgroundBlurImage?.recycle()
        backgroundBlurImage = null
        currentBackgroundUri = null
        currentBackgroundBlur = -1f
        renderer.release()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) {
            hidePopup(immediate = true)
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) {
            hidePopup(immediate = true)
        }
    }

    private fun getHeightFactor(): Float {
        val isLandscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        return KeyboardLayoutEngine.heightFactorFor(cachedKeyboardHeight, isLandscape)
    }

    fun setCustomKeyboardHeight(height: Int) {
        if (cachedKeyboardHeight != height) {
            cachedKeyboardHeight = height
            if (width > 0) buildLayout(width.toFloat())
            requestLayout()
            invalidateKeysCache()
        }
    }

    var sharedTypeface: Typeface = Typeface.DEFAULT
        set(value) {
            if (field != value) {
                field = value
                renderer.sharedTypeface = value
                invalidateKeysCache()
            }
        }

    fun clearCaches() {
        renderer.clearCaches()
        invalidateKeysCache()
    }

    private val animatingKeys = ArrayList<KeyboardLayoutEngine.Key>(8)
    private var isSpringLoopScheduled = false
    private var lastSpringFrameNanos = 0L

    private val springFrameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            isSpringLoopScheduled = false
            if (!isAttachedToWindow || animatingKeys.isEmpty()) {
                lastSpringFrameNanos = 0L
                return
            }
            val dtSeconds = if (lastSpringFrameNanos == 0L) {
                0.016f
            } else {
                ((frameTimeNanos - lastSpringFrameNanos) * 1e-9f).coerceIn(
                    KeyBouncePhysics.MIN_DT_SECONDS,
                    KeyBouncePhysics.MAX_DT_SECONDS
                )
            }
            lastSpringFrameNanos = frameTimeNanos

            for (i in animatingKeys.size - 1 downTo 0) {
                val key = animatingKeys[i]
                if (KeyBouncePhysics.step(key, dtSeconds)) {
                    animatingKeys.removeAt(i)
                }
            }

            invalidate()

            if (animatingKeys.isNotEmpty() && isAttachedToWindow) {
                scheduleSpringFrame()
            } else {
                lastSpringFrameNanos = 0L
            }
        }
    }

    private fun scheduleSpringFrame() {
        if (!isSpringLoopScheduled && isAttachedToWindow && animatingKeys.isNotEmpty()) {
            isSpringLoopScheduled = true
            Choreographer.getInstance().postFrameCallback(springFrameCallback)
        }
    }

    private fun stopSpringAnimationLoop() {
        if (isSpringLoopScheduled) {
            Choreographer.getInstance().removeFrameCallback(springFrameCallback)
            isSpringLoopScheduled = false
        }
        lastSpringFrameNanos = 0L
        for (i in animatingKeys.indices) {
            KeyBouncePhysics.resetImmediate(animatingKeys[i])
        }
        animatingKeys.clear()
    }

    private fun containsIdentity(list: List<KeyboardLayoutEngine.Key>, target: KeyboardLayoutEngine.Key): Boolean {
        for (i in list.indices) {
            if (list[i] === target) return true
        }
        return false
    }

    private fun removeIdentity(list: MutableList<KeyboardLayoutEngine.Key>, target: KeyboardLayoutEngine.Key) {
        for (i in list.size - 1 downTo 0) {
            if (list[i] === target) {
                list.removeAt(i)
            }
        }
    }

    private val keys = mutableListOf<KeyboardLayoutEngine.Key>()
    val allKeys: List<KeyboardLayoutEngine.Key> = keys
    @Volatile
    var layoutGeneration: Long = 0L
        private set
    private val spaceKeys = mutableListOf<KeyboardLayoutEngine.Key>()
    private val shiftKeys = mutableListOf<KeyboardLayoutEngine.Key>()
    private val deleteKeys = mutableListOf<KeyboardLayoutEngine.Key>()
    private val enterKeys = mutableListOf<KeyboardLayoutEngine.Key>()

    private var unifiedShiftCenterX = 0f
    private var unifiedDeleteCenterX = 0f
    private var unifiedSpaceCenterX = 0f
    private var unifiedSpaceLeftCenterX: Float? = null
    private var unifiedSpaceRightCenterX: Float? = null
    private var unifiedEnterCenterX = 0f

    private var spacePressed = false
    private var shiftPressed = false
    private var deletePressed = false
    private var enterPressed = false
    private val recentlyReleasedKeys = ArrayList<KeyboardLayoutEngine.Key>(8)
    private val releaseRunnables = IdentityHashMap<KeyboardLayoutEngine.Key, Runnable>()
    private val flatPressReleaseDelayMs = 50L
    private val keyPreviewManager = KeyPreviewManager(context)
    private val longPressPopupManager = LongPressPopupManager(context)

    private var pressedKey: KeyboardLayoutEngine.Key? = null
    private var primaryPointerId: Int = MotionEvent.INVALID_POINTER_ID
    private val activePointers = mutableMapOf<Int, KeyboardLayoutEngine.Key>()
    private val initialPointerKeys = mutableMapOf<Int, KeyboardLayoutEngine.Key>()
    private val pointerDownCoords = mutableMapOf<Int, PointF>()
    private val pointerStartTime = mutableMapOf<Int, Long>()
    private val handler = Handler(Looper.getMainLooper())
    private var customPopupOnSelect: ((String) -> Unit)? = null
    private var isHybridLongPress = false
    private var hasDraggedSinceLongPress = false
    private var longPressStartWindowX = 0f
    private var longPressStartWindowY = 0f
    private val longPressDragThresholdPx: Float get() = 6f * resources.displayMetrics.density
    private var longPressTriggered = false
    private var longPressStarted = false
    private val longPressTimeout: Long get() = cachedLongPressTimeout
    private val longPressRunnable = Runnable {
        pressedKey?.let { hit ->
            if (hit.alternatives.isNotEmpty() && !isGestureActive) {
                longPressStarted = true
                isHybridLongPress = true
                hasDraggedSinceLongPress = false
                keyPreviewManager.dismissAllPreviews(immediate = true)
                val loc = IntArray(2)
                getLocationInWindow(loc)
                val windowX = loc[0] + hit.cx
                val windowY = loc[1] + hit.cy
                longPressStartWindowX = windowX
                longPressStartWindowY = windowY
                val isUpper = shifted || capsLock
                longPressPopupManager.showLongPressPopup(
                    parentView = this,
                    key = hit,
                    keyWindowX = windowX,
                    keyWindowY = windowY,
                    popupScale = popupScaleForKey(hit),
                    shifted = isUpper,
                    onTapSelect = { selected ->
                        handleKeyLongPressSelection(hit, selected)
                    },
                    onDismiss = {
                        longPressStarted = false
                        isHybridLongPress = false
                        hasDraggedSinceLongPress = false
                    }
                )
            }
        }
    }
    private var deleteRepeatRunnable: Runnable? = null
    private var lastShiftClickTime = 0L
    private val doubleClickThreshold = 280L
    private val keysToIgnoreDuringNGesture = setOf("l", "d", "g", "p", "c", "f", "u")

    private var isScrollingCursor = false
    private var lastScrollX = 0f
    private var lastScrollY = 0f
    private var spaceSwipeAnimator: ValueAnimator? = null

    private fun animateSpaceSwipeIndicator(active: Boolean) {
        val target = if (active) 1f else 0f
        if (renderer.spaceSwipeProgress == target && spaceSwipeAnimator?.isRunning != true) return
        spaceSwipeAnimator?.cancel()
        val start = renderer.spaceSwipeProgress
        spaceSwipeAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = 120L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                renderer.spaceSwipeProgress = anim.animatedValue as Float
                postInvalidateOnAnimation()
            }
            start()
        }
    }

    override fun onMeasure(wMS: Int, hMS: Int) {
        val w = MeasureSpec.getSize(wMS)
        if (w <= 0) { setMeasuredDimension(0, 0); return }
        engine.heightFactor = getHeightFactor()
        val totalHeight = engine.getTotalHeight(w.toFloat(), layoutMode)
        // QWERTY: contenedor interno compacto (estilo Gboard), mismo alto en todos los sub-modos.
        // Se redondea hacia arriba para no recortar la última fila, que se maquetea con la altura en Float.
        val h = if (layoutType == "qwerty") ceil(totalHeight).toInt() else totalHeight.toInt()
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w != ow || h != oh || keys.isEmpty()) {
            buildLayout(w.toFloat())
        }
    }

    fun clearTransientTouchState(dismissPopups: Boolean = true) {
        releaseRunnables.values.forEach { handler.removeCallbacks(it) }
        releaseRunnables.clear()
        recentlyReleasedKeys.clear()
        activePointers.clear()
        initialPointerKeys.clear()
        pointerDownCoords.clear()
        pointerStartTime.clear()
        primaryPointerId = MotionEvent.INVALID_POINTER_ID
        spacePressed = false
        shiftPressed = false
        deletePressed = false
        enterPressed = false
        isGestureActive = false
        livePredictedWord = ""
        gesturePoints.clear()
        gestureTimestamps.clear()
        cancelKeyLongPress()
        cancelDeleteRepeat()
        if (dismissPopups) {
            hidePopup(immediate = true)
            keyPreviewManager.dismissAllPreviews(immediate = true)
        }
        pressedKey = null
        longPressTriggered = false
        longPressStarted = false
        isScrollingCursor = false
        animateSpaceSwipeIndicator(false)
        isSwipeDeletingWord = false
    }

    private fun buildLayout(vw: Float) {
        if (vw <= 0) return
        stopSpringAnimationLoop()
        spaceSwipeAnimator?.cancel()
        renderer.spaceSwipeProgress = 0f
        clearTransientTouchState(dismissPopups = false)
        cachedActiveKeys.clear()
        needsRedraw = true
        keys.clear(); spaceKeys.clear(); shiftKeys.clear(); deleteKeys.clear(); enterKeys.clear()
        val newKeys = engine.buildLayout(vw, layoutMode, symbolPage, fontPage, shifted, capsLock)
        keys.addAll(newKeys)

        spaceKeys.addAll(keys.filter { it.type == KeyboardLayoutEngine.KeyType.SPACE })
        shiftKeys.addAll(keys.filter { it.type == KeyboardLayoutEngine.KeyType.SHIFT })
        deleteKeys.addAll(keys.filter { it.type == KeyboardLayoutEngine.KeyType.DELETE })
        enterKeys.addAll(keys.filter { it.type == KeyboardLayoutEngine.KeyType.ENTER })

        if (shiftKeys.size >= 2) {
            val half = shiftKeys.find { it.isHalfLeft }
            val full = shiftKeys.find { !it.isHalfLeft }
            if (half != null && full != null) {
                val s32 = 0.8660254f
                val r = full.rx * s32
                val rFull = if (full.keyScale > 0) (full.rx / full.keyScale) * s32 else r
                unifiedShiftCenterX = ((half.cx + (rFull - r)) + (full.cx + r)) / 2f
            }
        }
        if (deleteKeys.size >= 2) {
            val half = deleteKeys.find { it.isHalfRight }
            val full = deleteKeys.find { !it.isHalfRight }
            if (half != null && full != null) {
                val s32 = 0.8660254f
                val r = full.rx * s32
                val rFull = if (full.keyScale > 0) (full.rx / full.keyScale) * s32 else r
                unifiedDeleteCenterX = ((full.cx - r) + (half.cx - (rFull - r))) / 2f
            }
        }
        if (isSplitMode) {
            val midX = vw / 2f
            val leftSpace = spaceKeys.filter { it.cx < midX }
            val rightSpace = spaceKeys.filter { it.cx >= midX }
            unifiedSpaceLeftCenterX = if (leftSpace.size >= 2) (leftSpace.minOf { it.cx } + leftSpace.maxOf { it.cx }) / 2f else null
            unifiedSpaceRightCenterX = if (rightSpace.size >= 2) (rightSpace.minOf { it.cx } + rightSpace.maxOf { it.cx }) / 2f else null
        } else {
            unifiedSpaceLeftCenterX = null
            unifiedSpaceRightCenterX = null
        }
        if (spaceKeys.isNotEmpty()) unifiedSpaceCenterX = (spaceKeys.minOf { it.cx } + spaceKeys.maxOf { it.cx }) / 2f
        if (enterKeys.isNotEmpty()) unifiedEnterCenterX = (enterKeys.minOf { it.cx } + enterKeys.maxOf { it.cx }) / 2f

        if (layoutMode == KeyboardLayoutEngine.LayoutMode.ALPHA) {
            listener?.onLayoutUpdated(getKeyCenters())
        }
        layoutGeneration++
    }

    fun getKeyCenters(): Map<Char, PointF> {
        val map = mutableMapOf<Char, PointF>()
        for (key in keys) {
            if (key.type == KeyboardLayoutEngine.KeyType.CHAR && key.value.isNotEmpty()) {
                val c = key.value.first().lowercaseChar()
                map[c] = PointF(key.cx, key.cy)
            }
        }
        return map
    }

    fun buildLayoutExternally() {
        if (width > 0) buildLayout(width.toFloat())
        requestLayout()
        invalidateKeysCache()
    }

    private var keysBitmap: Bitmap? = null
    private val keysCanvas = Canvas()
    private var outgoingLayoutBitmap: Bitmap? = null
    private var layoutTransitionProgress: Float = 1f
    private var layoutTransitionAnimator: ValueAnimator? = null
    private val pTransition = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val transitionDestRect = RectF()
    private var needsRedraw = true

    private fun recycleOutgoingLayoutBitmap() {
        outgoingLayoutBitmap?.let { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
        outgoingLayoutBitmap = null
    }

    private fun captureOutgoingLayoutForTransition() {
        val current = keysBitmap ?: return
        if (current.isRecycled || current.width <= 0 || current.height <= 0) return
        layoutTransitionAnimator?.cancel()
        layoutTransitionAnimator = null
        outgoingLayoutBitmap?.let { old ->
            if (old !== current && !old.isRecycled) old.recycle()
        }
        outgoingLayoutBitmap = current
        keysBitmap = null
        keysCanvas.setBitmap(null)
        layoutTransitionProgress = 0f
        layoutTransitionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 140L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                layoutTransitionProgress = anim.animatedValue as Float
                postInvalidateOnAnimation()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var canceled = false
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    canceled = true
                }
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!canceled) {
                        layoutTransitionProgress = 1f
                        recycleOutgoingLayoutBitmap()
                        postInvalidateOnAnimation()
                    }
                }
            })
            start()
        }
    }
    private val cachedActiveKeys = ArrayList<KeyboardLayoutEngine.Key>(8)
    private val currentActiveKeysScratch = ArrayList<KeyboardLayoutEngine.Key>(8)
    private val blurDirtyRect = RectF()
    private val blurKeyBoundsScratch = RectF()
    private val pClearFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val pClearStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    private fun invalidateKeysCache() {
        needsRedraw = true
        invalidate()
    }

    private fun isKeyActiveForOverlay(key: KeyboardLayoutEngine.Key): Boolean {
        return isKeyVisuallyPressed(key) ||
            key.currentScale != 1.0f ||
            (key.type == KeyboardLayoutEngine.KeyType.SPACE && renderer.spaceSwipeProgress > 0.01f)
    }

    private fun syncActiveKeysWithCache(theme: KeyboardTheme) {
        currentActiveKeysScratch.clear()
        for (i in keys.indices) {
            val k = keys[i]
            if (isKeyActiveForOverlay(k)) {
                currentActiveKeysScratch.add(k)
            }
        }
        if (currentActiveKeysScratch.size == cachedActiveKeys.size) {
            var same = true
            for (i in currentActiveKeysScratch.indices) {
                if (currentActiveKeysScratch[i] !== cachedActiveKeys[i]) {
                    same = false
                    break
                }
            }
            if (same) return
        }

        if (theme.keysBlur > 0.1f) {
            blurDirtyRect.setEmpty()
            for (i in cachedActiveKeys.indices) {
                val prevKey = cachedActiveKeys[i]
                if (!containsIdentity(currentActiveKeysScratch, prevKey)) {
                    prevKey.path.computeBounds(blurKeyBoundsScratch, true)
                    blurDirtyRect.union(blurKeyBoundsScratch)
                }
            }
            for (i in currentActiveKeysScratch.indices) {
                val nextKey = currentActiveKeysScratch[i]
                if (!containsIdentity(cachedActiveKeys, nextKey)) {
                    nextKey.path.computeBounds(blurKeyBoundsScratch, true)
                    blurDirtyRect.union(blurKeyBoundsScratch)
                }
            }
            if (!blurDirtyRect.isEmpty) {
                val pad = theme.keysBlur * 2.5f + renderer.strokeWidth + 6f
                blurDirtyRect.inset(-pad, -pad)
                if (blurDirtyRect.intersect(0f, 0f, width.toFloat(), height.toFloat())) {
                    val neighborPad = theme.keysBlur * 2.5f + renderer.strokeWidth + 2f
                    keysCanvas.withSave {
                        clipRect(blurDirtyRect)
                        drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                        for (i in keys.indices) {
                            val key = keys[i]
                            if (!isKeyActiveForOverlay(key)) {
                                key.path.computeBounds(blurKeyBoundsScratch, true)
                                blurKeyBoundsScratch.inset(-neighborPad, -neighborPad)
                                if (RectF.intersects(blurKeyBoundsScratch, blurDirtyRect)) {
                                    renderer.drawSingleKey(
                                        this,
                                        key,
                                        theme,
                                        pressed = false,
                                        shifted = shifted,
                                        capsLock = capsLock,
                                        appliedScale = 1.0f,
                                        overrideCx = getGroupCenter(key)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            cachedActiveKeys.clear()
            cachedActiveKeys.addAll(currentActiveKeysScratch)
            return
        }

        for (i in cachedActiveKeys.indices) {
            val prevKey = cachedActiveKeys[i]
            if (!containsIdentity(currentActiveKeysScratch, prevKey)) {
                renderer.drawSingleKey(
                    keysCanvas,
                    prevKey,
                    theme,
                    pressed = false,
                    shifted = shifted,
                    capsLock = capsLock,
                    appliedScale = 1.0f,
                    overrideCx = getGroupCenter(prevKey)
                )
            }
        }

        pClearStroke.strokeWidth = renderer.strokeWidth + 2.5f
        for (i in currentActiveKeysScratch.indices) {
            val nextKey = currentActiveKeysScratch[i]
            if (!containsIdentity(cachedActiveKeys, nextKey)) {
                keysCanvas.drawPath(nextKey.path, pClearFill)
                keysCanvas.drawPath(nextKey.strokePath, pClearStroke)
            }
        }

        cachedActiveKeys.clear()
        cachedActiveKeys.addAll(currentActiveKeysScratch)
    }

    private fun updateColors() {
        keyboardTheme?.let { applyTheme(it) }
        keyPreviewManager.updateTheme(renderer, keyboardTheme)
        longPressPopupManager.updateTheme(renderer, keyboardTheme)
        invalidateKeysCache()
    }

    private fun getGroupCenter(key: KeyboardLayoutEngine.Key): Float? {
        return when (key.type) {
            KeyboardLayoutEngine.KeyType.SPACE -> if (isSplitMode) {
                if (key.cx < width / 2f) unifiedSpaceLeftCenterX else unifiedSpaceRightCenterX
            } else if (spaceKeys.size >= 2) {
                unifiedSpaceCenterX
            } else {
                null
            }
            KeyboardLayoutEngine.KeyType.SHIFT -> if (shiftKeys.size >= 2) unifiedShiftCenterX else null
            KeyboardLayoutEngine.KeyType.DELETE -> if (deleteKeys.size >= 2) unifiedDeleteCenterX else null
            KeyboardLayoutEngine.KeyType.ENTER -> if (enterKeys.size >= 2) unifiedEnterCenterX else null
            else -> null
        }
    }

    private fun hasAnyKeyInGroupReleased(group: List<KeyboardLayoutEngine.Key>): Boolean {
        for (i in group.indices) {
            val k = group[i]
            if (k.isPressed || containsIdentity(recentlyReleasedKeys, k)) return true
        }
        return false
    }

    private fun isKeyVisuallyPressed(key: KeyboardLayoutEngine.Key): Boolean {
        return when (key.type) {
            KeyboardLayoutEngine.KeyType.SPACE ->
                spacePressed || hasAnyKeyInGroupReleased(spaceKeys)
            KeyboardLayoutEngine.KeyType.SHIFT ->
                shiftPressed || hasAnyKeyInGroupReleased(shiftKeys)
            KeyboardLayoutEngine.KeyType.DELETE ->
                deletePressed || hasAnyKeyInGroupReleased(deleteKeys)
            KeyboardLayoutEngine.KeyType.ENTER ->
                enterPressed || hasAnyKeyInGroupReleased(enterKeys)
            else -> key.isPressed || containsIdentity(recentlyReleasedKeys, key)
        }
    }

    private fun clearPendingFlatReleaseForKey(key: KeyboardLayoutEngine.Key) {
        releaseRunnables.remove(key)?.let { handler.removeCallbacks(it) }
        removeIdentity(recentlyReleasedKeys, key)
    }

    private fun clearPendingFlatRelease(key: KeyboardLayoutEngine.Key?) {
        if (key == null) return
        when (key.type) {
            KeyboardLayoutEngine.KeyType.SPACE -> for (i in spaceKeys.indices) clearPendingFlatReleaseForKey(spaceKeys[i])
            KeyboardLayoutEngine.KeyType.SHIFT -> for (i in shiftKeys.indices) clearPendingFlatReleaseForKey(shiftKeys[i])
            KeyboardLayoutEngine.KeyType.DELETE -> for (i in deleteKeys.indices) clearPendingFlatReleaseForKey(deleteKeys[i])
            KeyboardLayoutEngine.KeyType.ENTER -> for (i in enterKeys.indices) clearPendingFlatReleaseForKey(enterKeys[i])
            else -> clearPendingFlatReleaseForKey(key)
        }
    }

    private fun scheduleFlatReleaseForKey(key: KeyboardLayoutEngine.Key) {
        releaseRunnables.remove(key)?.let { handler.removeCallbacks(it) }
        if (!containsIdentity(recentlyReleasedKeys, key)) {
            recentlyReleasedKeys.add(key)
        }
        val r = Runnable {
            removeIdentity(recentlyReleasedKeys, key)
            releaseRunnables.remove(key)
            invalidate()
        }
        releaseRunnables[key] = r
        handler.postDelayed(r, flatPressReleaseDelayMs)
    }

    private fun scheduleFlatRelease(key: KeyboardLayoutEngine.Key) {
        if (keyBounceEnabled) {
            clearPendingFlatRelease(key)
            return
        }
        when (key.type) {
            KeyboardLayoutEngine.KeyType.SPACE -> for (i in spaceKeys.indices) scheduleFlatReleaseForKey(spaceKeys[i])
            KeyboardLayoutEngine.KeyType.SHIFT -> for (i in shiftKeys.indices) scheduleFlatReleaseForKey(shiftKeys[i])
            KeyboardLayoutEngine.KeyType.DELETE -> for (i in deleteKeys.indices) scheduleFlatReleaseForKey(deleteKeys[i])
            KeyboardLayoutEngine.KeyType.ENTER -> for (i in enterKeys.indices) scheduleFlatReleaseForKey(enterKeys[i])
            else -> scheduleFlatReleaseForKey(key)
        }
    }

    private fun drawKeysToCache() {
        val w = width; val h = height
        if (w <= 0 || h <= 0) return
        if (keysBitmap == null || keysBitmap?.width != w || keysBitmap?.height != h) {
            keysBitmap?.recycle()
            keysBitmap = createBitmap(w, h)
            keysCanvas.setBitmap(keysBitmap)
        }
        keysCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        cachedActiveKeys.clear()
        for (i in keys.indices) {
            val key = keys[i]
            if (!isKeyActiveForOverlay(key)) {
                renderer.drawSingleKey(keysCanvas, key, keyboardTheme, false, shifted, capsLock, 1.0f, getGroupCenter(key))
            } else {
                cachedActiveKeys.add(key)
            }
        }
        needsRedraw = false
    }

    override fun onDraw(canvas: Canvas) {
        val theme = keyboardTheme ?: return
        if (drawBackground) {
            renderer.drawBackground(canvas, theme, backgroundImage, backgroundBlurImage, width, height)
        }
        if (needsRedraw || keysBitmap == null) {
            drawKeysToCache()
        } else {
            syncActiveKeysWithCache(theme)
        }
        val outgoing = outgoingLayoutBitmap
        if (outgoing != null && !outgoing.isRecycled && layoutTransitionProgress < 1f) {
            val p = layoutTransitionProgress.coerceIn(0f, 1f)
            val outAlpha = ((1f - p) * 255f).toInt().coerceIn(0, 255)
            val inAlpha = (p * 255f).toInt().coerceIn(0, 255)
            val outScale = 1f - 0.03f * p
            val inScale = 0.97f + 0.03f * p

            if (outAlpha > 0) {
                pTransition.alpha = outAlpha
                val outH = outgoing.height.toFloat()
                val top = (height - outH) * 0.5f
                transitionDestRect.set(0f, top, width.toFloat(), top + outH)
                canvas.withSave {
                    scale(outScale, outScale, width * 0.5f, height * 0.5f)
                    drawBitmap(outgoing, null, transitionDestRect, pTransition)
                }
            }
            keysBitmap?.let { incoming ->
                if (inAlpha > 0) {
                    pTransition.alpha = inAlpha
                    canvas.withSave {
                        scale(inScale, inScale, width * 0.5f, incoming.height * 0.5f)
                        drawBitmap(incoming, 0f, 0f, pTransition)
                    }
                }
            }
        } else {
            if (outgoing != null) {
                recycleOutgoingLayoutBitmap()
            }
            keysBitmap?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        }
        for (i in cachedActiveKeys.indices) {
            drawKey(canvas, cachedActiveKeys[i])
        }

        if (isGestureActive && gesturePoints.size >= 2) {
            drawSmoothGestureTrail(canvas, 1f)
            if (livePredictedWord.isNotEmpty()) {
                drawFloatingLiveBubble(canvas)
            }
        } else if (isDissolvingTrail && gesturePoints.size >= 2) {
            val elapsed = System.currentTimeMillis() - dissolveStartTime
            val fadeProgress = (1f - elapsed / 140f).coerceIn(0f, 1f)
            if (fadeProgress > 0f) {
                drawSmoothGestureTrail(canvas, fadeProgress)
                postInvalidateOnAnimation()
            } else {
                isDissolvingTrail = false
                gesturePoints.clear()
            }
        }
    }

    private fun drawSmoothGestureTrail(canvas: Canvas, alphaScale: Float = 1f) {
        val count = gesturePoints.size
        if (count < 2) return
        val activeColor = renderer.colorShiftActive
        val alphaBase = (Color.alpha(activeColor) * alphaScale).toInt().coerceIn(0, 255)
        val red = Color.red(activeColor)
        val green = Color.green(activeColor)
        val blue = Color.blue(activeColor)

        for (i in 0 until count - 1) {
            val p1 = gesturePoints[i]
            val p2 = gesturePoints[i + 1]

            val progress = (i + 1).toFloat() / count.toFloat()
            val segAlpha = (alphaBase * (0.25f + 0.75f * progress * progress)).toInt().coerceIn(0, 255)
            val segWidth = 4f + 14f * progress

            pGesture.color = Color.argb(segAlpha, red, green, blue)
            pGesture.strokeWidth = segWidth

            gestureTrailPath.reset()
            if (i == 0) {
                gestureTrailPath.moveTo(p1.x, p1.y)
                gestureTrailPath.lineTo(p2.x, p2.y)
            } else {
                val pPrev = gesturePoints[i - 1]
                val mid1X = (pPrev.x + p1.x) / 2f
                val mid1Y = (pPrev.y + p1.y) / 2f
                val mid2X = (p1.x + p2.x) / 2f
                val mid2Y = (p1.y + p2.y) / 2f
                gestureTrailPath.moveTo(mid1X, mid1Y)
                gestureTrailPath.quadTo(p1.x, p1.y, mid2X, mid2Y)
            }
            canvas.drawPath(gestureTrailPath, pGesture)
        }
    }

    private fun drawFloatingLiveBubble(canvas: Canvas) {
        val tip = gesturePoints.lastOrNull() ?: return
        val rawText = livePredictedWord.trim()
        if (rawText.isEmpty()) return

        val text = if (isShiftGesture || shifted) {
            rawText.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
        } else rawText

        pFloatingText.color = if (renderer.colorPopupText != 0) renderer.colorPopupText else Color.WHITE
        pFloatingBg.color = renderer.colorPopupBg
        pFloatingShadow.color = renderer.colorPopupShadow
        pFloatingStroke.color = renderer.colorShiftActive

        val textWidth = pFloatingText.measureText(text)
        val paddingH = 32f
        val paddingV = 16f
        val bubbleW = textWidth + paddingH * 2f
        val bubbleH = pFloatingText.textSize + paddingV * 2f

        val cx = tip.x.coerceIn(bubbleW / 2f + 16f, (width.toFloat() - bubbleW / 2f - 16f).coerceAtLeast(bubbleW / 2f + 16f))
        val cy = (tip.y - 110f).coerceAtLeast(bubbleH / 2f + 10f)

        floatingRect.set(cx - bubbleW / 2f, cy - bubbleH / 2f, cx + bubbleW / 2f, cy + bubbleH / 2f)

        canvas.withTranslation(0f, 4f) {
            drawRoundRect(floatingRect, bubbleH / 2f, bubbleH / 2f, pFloatingShadow)
        }

        canvas.drawRoundRect(floatingRect, bubbleH / 2f, bubbleH / 2f, pFloatingBg)
        canvas.drawRoundRect(floatingRect, bubbleH / 2f, bubbleH / 2f, pFloatingStroke)

        val fontMetrics = pFloatingText.fontMetrics
        val textY = cy - (fontMetrics.ascent + fontMetrics.descent) / 2f
        canvas.drawText(text, cx, textY, pFloatingText)
    }

    private fun drawKey(canvas: Canvas, key: KeyboardLayoutEngine.Key) {
        val pressed = isKeyVisuallyPressed(key)
        val appliedScale = when (key.type) {
            KeyboardLayoutEngine.KeyType.SPACE -> if (spaceKeys.size >= 2) spaceKeys[0].currentScale else key.currentScale
            KeyboardLayoutEngine.KeyType.SHIFT -> if (shiftKeys.size >= 2) shiftKeys[0].currentScale else key.currentScale
            KeyboardLayoutEngine.KeyType.DELETE -> if (deleteKeys.size >= 2) deleteKeys[0].currentScale else key.currentScale
            KeyboardLayoutEngine.KeyType.ENTER -> if (enterKeys.size >= 2) enterKeys[0].currentScale else key.currentScale
            else -> key.currentScale
        }
        val drawCx = getGroupCenter(key)
        val scaleCx = drawCx ?: key.cx
        canvas.withSave {
            scale(appliedScale, appliedScale, scaleCx, key.cy)
            renderer.drawSingleKey(canvas, key, keyboardTheme, pressed, shifted, capsLock, appliedScale, drawCx)
        }
    }

    fun showKeyPreview(key: KeyboardLayoutEngine.Key, pointerId: Int = 0) {
        if (!showKeyPopup || key.type != KeyboardLayoutEngine.KeyType.CHAR) return
        val loc = IntArray(2)
        getLocationInWindow(loc)
        val windowX = loc[0] + key.cx
        val windowY = loc[1] + key.cy
        val label = if (shifted && key.value.length == 1 && key.value[0].isLetter()) key.display.uppercase() else key.display
        val isRect = key.isRectangular || layoutType == "qwerty"
        keyPreviewManager.showPreview(this, key, windowX, windowY, label, isRect, popupScaleForKey(key), pointerId)
    }

    val isLongPressPopupShowing: Boolean
        get() = longPressPopupManager.isShowing

    fun wasPopupRecentlyDismissedByOutsideTouch(): Boolean =
        longPressPopupManager.wasRecentlyDismissedByOutsideTouch()

    fun showEmojiVariationPopup(
        anchorView: View = this,
        variationRows: List<List<String>>,
        currentVariant: String,
        cellWindowCenterX: Float,
        cellWindowCenterY: Float,
        cellWidthPx: Float,
        cellHeightPx: Float,
        fingerWindowX: Float = cellWindowCenterX,
        fingerWindowY: Float = cellWindowCenterY,
        onSelect: (String) -> Unit,
        onDismiss: (() -> Unit)? = null
    ) {
        if (anchorView.windowToken == null || variationRows.isEmpty()) return
        var selectionHandled = false
        val invokeSelectOnce: (String) -> Unit = { picked ->
            if (!selectionHandled) {
                selectionHandled = true
                customPopupOnSelect = null
                onSelect(picked)
            }
        }
        customPopupOnSelect = invokeSelectOnce
        isHybridLongPress = true
        longPressStarted = true
        hasDraggedSinceLongPress = false
        longPressStartWindowX = fingerWindowX
        longPressStartWindowY = fingerWindowY
        longPressPopupManager.showEmojiVariationPopup(
            parentView = anchorView,
            variationRows = variationRows,
            currentVariant = currentVariant,
            cellWindowCenterX = cellWindowCenterX,
            cellWindowCenterY = cellWindowCenterY,
            cellWidthPx = cellWidthPx,
            cellHeightPx = cellHeightPx,
            onTapSelect = invokeSelectOnce,
            onDismiss = {
                customPopupOnSelect = null
                longPressStarted = false
                isHybridLongPress = false
                hasDraggedSinceLongPress = false
                onDismiss?.invoke()
            }
        )
    }

    fun showPopupForAlternatives(
        screenX: Float,
        screenY: Float,
        rx: Float = 40f,
        ry: Float = 40f,
        mainSymbol: String,
        alternatives: List<String>,
        onSelect: (String) -> Unit
    ) {
        if (windowToken == null || alternatives.isEmpty()) return
        showEmojiVariationPopup(
            anchorView = this,
            variationRows = listOf(alternatives),
            currentVariant = mainSymbol,
            cellWindowCenterX = screenX,
            cellWindowCenterY = screenY,
            cellWidthPx = rx * 2f,
            cellHeightPx = ry * 2f,
            onSelect = onSelect
        )
    }

    fun onLongPressDrag(screenX: Float, screenY: Float) {
        if (!longPressPopupManager.isShowing) return
        if (!hasDraggedSinceLongPress) {
            val distFromStart = hypot(screenX - longPressStartWindowX, screenY - longPressStartWindowY)
            if (distFromStart <= longPressDragThresholdPx) return
            hasDraggedSinceLongPress = true
        }
        longPressPopupManager.onDrag(screenX, screenY)
    }

    private fun handleKeyLongPressSelection(key: KeyboardLayoutEngine.Key?, selectedChar: String) {
        triggerVibration()
        if (key != null) {
            when (key.type) {
                KeyboardLayoutEngine.KeyType.LANGUAGE ->
                    if (selectedChar == "🌐") (context as? KeyboardService)?.showLanguagePicker()
                    else (context as? KeyboardService)?.switchToNextLanguage()
                KeyboardLayoutEngine.KeyType.TOGGLE -> switchLayoutByValue(selectedChar)
                KeyboardLayoutEngine.KeyType.SYMBOL_PAGE -> {
                    if (selectedChar.toIntOrNull() != null) switchSymbolPageByValue(selectedChar)
                    else fireKey(key)
                }
                KeyboardLayoutEngine.KeyType.FONT_PAGE -> {
                    fontPage = (selectedChar.toIntOrNull() ?: 1) - 1
                    buildLayout(width.toFloat())
                    invalidateKeysCache()
                }
                else -> {
                    listener?.onCharWithPoint(selectedChar, key.cx, key.cy)
                    listener?.onLongPressSelect(selectedChar)
                    if (shifted && !capsLock) {
                        shifted = false
                        invalidateKeysCache()
                    }
                }
            }
        } else {
            listener?.onCharWithPoint(selectedChar, gestureStartX, gestureStartY)
            listener?.onLongPressSelect(selectedChar)
            if (shifted && !capsLock) {
                shifted = false
                invalidateKeysCache()
            }
        }
    }

    /**
     * Finaliza el gesto de pulsación larga.
     * Retorna `true` si el popup quedó abierto en modo persistente (Tap-to-pick).
     */
    fun onLongPressRelease(): Boolean {
        if (!longPressPopupManager.isShowing) return false
        val pendingCustomSelect = customPopupOnSelect
        return when (val result = longPressPopupManager.onRelease(hasDragged = hasDraggedSinceLongPress)) {
            is LongPressPopupManager.ReleaseResult.KeepOpenSticky -> {
                longPressStarted = false
                true
            }
            is LongPressPopupManager.ReleaseResult.Selected -> {
                val selectedChar = result.value
                customPopupOnSelect = null
                if (pendingCustomSelect != null) {
                    pendingCustomSelect.invoke(selectedChar)
                } else {
                    handleKeyLongPressSelection(pressedKey, selectedChar)
                }
                longPressStarted = false
                isHybridLongPress = false
                hasDraggedSinceLongPress = false
                false
            }
            LongPressPopupManager.ReleaseResult.Cancelled -> {
                customPopupOnSelect = null
                longPressStarted = false
                isHybridLongPress = false
                hasDraggedSinceLongPress = false
                false
            }
        }
    }

    fun hidePopup(immediate: Boolean = false) {
        handler.removeCallbacks(longPressRunnable)
        keyPreviewManager.dismissAllPreviews(immediate)
        longPressPopupManager.dismissPopup()
        customPopupOnSelect = null
        longPressStarted = false
        isHybridLongPress = false
        hasDraggedSinceLongPress = false
    }

    private var currentImeAction: Int = EditorInfo.IME_ACTION_NONE
    var isMultiLine: Boolean = false; set(value) { if (field != value) { field = value; renderer.isMultiLine = value; invalidateKeysCache() } }
    fun setImeAction(action: Int) { if (currentImeAction != action) { currentImeAction = action; renderer.currentImeAction = action; invalidateKeysCache() } }

    fun triggerVibration(type: FeedbackManager.HapticType = FeedbackManager.HapticType.KEY_CLICK) {
        FeedbackManager.triggerVibration(context, type)
    }

    fun triggerSound() {
        FeedbackManager.triggerSound(context)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        val action = e.actionMasked; val pointerIndex = e.actionIndex; val pointerId = e.getPointerId(pointerIndex)
        val x = e.getX(pointerIndex); val y = e.getY(pointerIndex)

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (action == MotionEvent.ACTION_DOWN) {
                    if (activePointers.isNotEmpty() || primaryPointerId != MotionEvent.INVALID_POINTER_ID) {
                        clearTransientTouchState(dismissPopups = false)
                    }
                }
                if (longPressPopupManager.isShowing) {
                    hidePopup(immediate = true)
                    return true
                }
                if (longPressPopupManager.wasRecentlyDismissedByOutsideTouch()) {
                    return true
                }
                hasDraggedSinceLongPress = false
                if (keys.isEmpty() && width > 0) buildLayout(width.toFloat())
                if (e.pointerCount > 1 || activePointers.size >= 1) {
                    isGestureActive = false
                    livePredictedWord = ""
                    gesturePoints.clear()
                    gestureTimestamps.clear()
                }
                val hit = hitTest(x, y)
                if (hit != null) {
                    clearPendingFlatRelease(hit)
                    activePointers[pointerId] = hit
                    initialPointerKeys[pointerId] = hit
                    pointerDownCoords[pointerId] = PointF(x, y)
                    hit.isPressed = true
                    updateGroupPressStates()
                    pointerStartTime[pointerId] = System.currentTimeMillis()
                    if (hit.type != KeyboardLayoutEngine.KeyType.DELETE) { triggerVibration(); triggerSound() }
                    val isPrimaryDown = action == MotionEvent.ACTION_DOWN || primaryPointerId == MotionEvent.INVALID_POINTER_ID
                    if (isPrimaryDown) {
                        primaryPointerId = pointerId
                        val currentPressed = pressedKey
                        val isSameGroup = isSameKeyGroup(currentPressed, hit)
                        if (currentPressed !== hit && !isSameGroup) {
                            if (currentPressed != null && !isKeyHeldByAnyPointer(currentPressed)) {
                                currentPressed.isPressed = false
                                updateGroupPressStates()
                                animateKeyToScale(currentPressed, 1.0f)
                            }
                            cancelKeyLongPress(); cancelDeleteRepeat()
                        }
                        pressedKey = hit; animateKeyToScale(hit, 0.85f)
                        lastScrollX = x; lastScrollY = y; gestureStartX = x; gestureStartY = y; gesturePoints.clear(); gestureTimestamps.clear(); gesturePoints.add(PointF(x, y)); gestureTimestamps.add(e.eventTime)
                        isGestureActive = false; isScrollingCursor = false; isSwipeDeletingWord = false; longPressTriggered = false; longPressStarted = false
                        if (showKeyPopup && hit.type == KeyboardLayoutEngine.KeyType.CHAR) { showKeyPreview(hit, pointerId) }
                        if (hit.alternatives.isNotEmpty()) handler.postDelayed(longPressRunnable, longPressTimeout)
                    } else {
                        animateKeyToScale(hit, 0.85f)
                        if (showKeyPopup && hit.type == KeyboardLayoutEngine.KeyType.CHAR) { showKeyPreview(hit, pointerId) }
                    }
                    if (hit.type == KeyboardLayoutEngine.KeyType.DELETE || hit.isHalfRight) { listener?.onDelete(); startDeleteRepeat() }
                    invalidate()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val isSingleTouch = e.pointerCount == 1 && activePointers.size <= 1
                val primaryIdx = if (primaryPointerId != MotionEvent.INVALID_POINTER_ID) e.findPointerIndex(primaryPointerId) else -1
                if (primaryIdx >= 0) {
                    val primaryX = e.getX(primaryIdx)
                    val primaryY = e.getY(primaryIdx)
                    if (longPressPopupManager.isShowing) {
                        val loc = IntArray(2)
                        getLocationInWindow(loc)
                        onLongPressDrag(loc[0] + primaryX, loc[1] + primaryY)
                    } else if (pressedKey?.type == KeyboardLayoutEngine.KeyType.SPACE) {
                        if (spacebarCursorControlEnabled) {
                            val deltaX = primaryX - lastScrollX
                            if (abs(deltaX) > 20) {
                                if (!isScrollingCursor) {
                                    isScrollingCursor = true
                                    animateSpaceSwipeIndicator(true)
                                    cancelKeyLongPress()
                                }
                                (context as? KeyboardService)?.moveCursor(if (deltaX > 0) 1 else -1)
                                lastScrollX = primaryX; invalidate()
                            }
                        }
                    } else if (pressedKey?.type == KeyboardLayoutEngine.KeyType.DELETE) {
                        val dxFromStart = primaryX - gestureStartX
                        val dyFromStart = primaryY - gestureStartY
                        val triggerDist = (pressedKey?.rx ?: 50f) * 1.4f
                        if (!isSwipeDeletingWord && dxFromStart < -triggerDist && abs(dxFromStart) > abs(dyFromStart) * 1.3f) {
                            isSwipeDeletingWord = true
                            cancelDeleteRepeat()
                            cancelKeyLongPress()
                            lastDeleteSwipeX = primaryX
                            listener?.onDeleteWord()
                        } else if (isSwipeDeletingWord) {
                            val stepDist = (pressedKey?.rx ?: 50f) * 1.3f
                            if (lastDeleteSwipeX - primaryX >= stepDist) {
                                lastDeleteSwipeX = primaryX
                                listener?.onDeleteWord()
                            }
                        }
                    } else if (pressedKey?.type == KeyboardLayoutEngine.KeyType.CHAR && !longPressStarted && !isScrollingCursor && !longPressTriggered) {
                        val deltaY = primaryY - lastScrollY; val deltaX = primaryX - gestureStartX; val totalDist = sqrt(deltaX * deltaX + (primaryY - gestureStartY) * (primaryY - gestureStartY))
                        val gestureMinDist = (pressedKey?.rx ?: 50f) * 2.2f
                        val canStartGesture = gestureTypingEnabled && isSingleTouch && layoutMode == KeyboardLayoutEngine.LayoutMode.ALPHA && pressedKey?.value?.firstOrNull()?.isLetter() == true
                        if (pressedKey?.value == "n") {
                            if (deltaY < -80f && abs(deltaY) > 2.0f * abs(deltaX)) {
                                val nKey = pressedKey
                                longPressTriggered = true; isGestureActive = false; gesturePoints.clear(); gestureTimestamps.clear(); cancelKeyLongPress(); hidePopup(immediate = true)
                                triggerVibration(FeedbackManager.HapticType.LONG_PRESS); triggerSound()
                                val charOut = if (shifted || capsLock) "Ñ" else "ñ"
                                if (nKey != null) listener?.onCharWithPoint(charOut, nKey.cx, nKey.cy)
                                listener?.onChar(charOut); if (shifted && !capsLock) shifted = false
                                invalidate()
                            } else if (!isGestureActive && canStartGesture && totalDist > gestureMinDist) {
                                isGestureActive = true; cancelKeyLongPress(); hidePopup(immediate = true)
                            }
                        } else if (!isGestureActive && canStartGesture && totalDist > gestureMinDist) {
                            isGestureActive = true; cancelKeyLongPress(); hidePopup(immediate = true)
                        }
                        if (isGestureActive && isSingleTouch) {
                            val lastP = gesturePoints.lastOrNull()
                            val lastT = gestureTimestamps.lastOrNull() ?: e.eventTime
                            val distMoved = if (lastP == null) Float.MAX_VALUE else hypot(primaryX - lastP.x, primaryY - lastP.y)
                            if (distMoved > 8f || (e.eventTime - lastT >= 65L && distMoved <= 8f)) {
                                gesturePoints.add(PointF(primaryX, primaryY))
                                gestureTimestamps.add(e.eventTime)
                            }
                            val now = System.currentTimeMillis()
                            if (now - lastLiveGestureTime > 60) {
                                lastLiveGestureTime = now
                                if (gesturePoints.size >= 3) {
                                    listener?.onLiveGestureWithTimestamps(ArrayList(gesturePoints), ArrayList(gestureTimestamps))
                                }
                            }
                            invalidate()
                        }
                    }
                }
                for (i in 0 until e.pointerCount) {
                    val pid = e.getPointerId(i)
                    if (pid == primaryPointerId && (longPressStarted || isScrollingCursor || isSwipeDeletingWord || longPressTriggered || isGestureActive || pressedKey?.value == "n")) continue
                    val px = e.getX(i); val py = e.getY(i)
                    val oldHit = activePointers[pid]
                    val initialHit = initialPointerKeys[pid]
                    val startCoord = pointerDownCoords[pid]
                    val distFromStart = if (startCoord != null) hypot(px - startCoord.x, py - startCoord.y) else hypot(px - gestureStartX, py - gestureStartY)
                    val minMoveThreshold = (initialHit?.rx ?: 40f) * 0.85f
                    val newHit = if (distFromStart > minMoveThreshold) hitTest(px, py) else (oldHit ?: initialHit)
                    if (newHit !== oldHit && newHit != null) {
                        clearPendingFlatRelease(oldHit)
                        clearPendingFlatRelease(newHit)
                        activePointers[pid] = newHit; newHit.isPressed = true
                        pointerDownCoords[pid] = PointF(px, py)
                        if (oldHit != null && !isKeyHeldByAnyPointer(oldHit)) {
                            oldHit.isPressed = false
                        }
                        updateGroupPressStates()
                        if (!isSameKeyGroup(oldHit, newHit)) {
                            if (oldHit != null && !isKeyOrGroupHeldByAnyPointer(oldHit)) {
                                animateKeyToScale(oldHit, 1.0f)
                            }
                            animateKeyToScale(newHit, 0.85f)
                        }
                        if (pid == primaryPointerId) {
                            if (pressedKey?.type == KeyboardLayoutEngine.KeyType.DELETE || pressedKey?.isHalfRight == true) cancelDeleteRepeat()
                            pressedKey = newHit
                            if (!isSameKeyGroup(oldHit, newHit)) {
                                cancelKeyLongPress()
                                if (showKeyPopup && newHit.type == KeyboardLayoutEngine.KeyType.CHAR) {
                                    showKeyPreview(newHit, pid)
                                } else {
                                    keyPreviewManager.dismissPreviewForPointer(pid, immediate = false)
                                }
                                if (newHit.alternatives.isNotEmpty() && !longPressStarted) handler.postDelayed(longPressRunnable, longPressTimeout)
                            }
                        } else {
                            if (showKeyPopup && newHit.type == KeyboardLayoutEngine.KeyType.CHAR) {
                                showKeyPreview(newHit, pid)
                            }
                        }
                        invalidate()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val hit = activePointers.remove(pointerId) ?: initialPointerKeys[pointerId]
                val initialHit = initialPointerKeys.remove(pointerId)
                val downCoord = pointerDownCoords.remove(pointerId)
                pointerStartTime.remove(pointerId)
                val touchX = if (hit != null && hit !== initialHit) x else (downCoord?.x ?: x)
                val touchY = if (hit != null && hit !== initialHit) y else (downCoord?.y ?: y)
                val isPrimary = pointerId == primaryPointerId

                if (hit != null) {
                    if (!isKeyHeldByAnyPointer(hit)) {
                        hit.isPressed = false
                    }
                    updateGroupPressStates()
                    if (!isKeyOrGroupHeldByAnyPointer(hit)) {
                        animateKeyToScale(hit, 1.0f)
                        scheduleFlatRelease(hit)
                    }
                    if (isPrimary) {
                        cancelKeyLongPress()
                        if (activePointers.values.none { it.type == KeyboardLayoutEngine.KeyType.DELETE || it.isHalfRight }) {
                            cancelDeleteRepeat()
                        }
                        if (isGestureActive) {
                            clearPendingFlatRelease(hit)
                            val firstP = gesturePoints.firstOrNull()
                            val lastP = gesturePoints.lastOrNull()
                            val netDist = if (firstP != null && lastP != null) hypot(lastP.x - firstP.x, lastP.y - firstP.y) else 0f
                            if (gesturePoints.size >= 5 && netDist >= gestureThreshold * 1.2f) {
                                listener?.onGestureWithTimestamps(ArrayList(gesturePoints), ArrayList(gestureTimestamps))
                            } else {
                                fireKey(hit, touchX, touchY)
                            }
                            isGestureActive = false; livePredictedWord = ""; gesturePoints.clear(); gestureTimestamps.clear()
                        } else if (longPressPopupManager.isShowing) {
                            onLongPressRelease()
                        } else if (isScrollingCursor) {
                            isScrollingCursor = false
                            animateSpaceSwipeIndicator(false)
                            keyPreviewManager.dismissPreviewForPointer(pointerId, immediate = false)
                        } else if (isSwipeDeletingWord) {
                            isSwipeDeletingWord = false
                        } else {
                            if (!longPressTriggered) { fireKey(hit, touchX, touchY); performClick() }
                            keyPreviewManager.dismissPreviewForPointer(pointerId, immediate = false)
                        }
                    } else {
                        fireKey(hit, touchX, touchY)
                        keyPreviewManager.dismissPreviewForPointer(pointerId, immediate = false)
                    }
                } else {
                    keyPreviewManager.dismissPreviewForPointer(pointerId, immediate = false)
                }

                if (isPrimary) {
                    cancelKeyLongPress()
                    if (activePointers.values.none { it.type == KeyboardLayoutEngine.KeyType.DELETE || it.isHalfRight }) {
                        cancelDeleteRepeat()
                    }
                    primaryPointerId = MotionEvent.INVALID_POINTER_ID
                    pressedKey = null
                    longPressTriggered = false
                    longPressStarted = false
                    isScrollingCursor = false
                    animateSpaceSwipeIndicator(false)
                    isSwipeDeletingWord = false
                    isGestureActive = false
                    livePredictedWord = ""
                    gesturePoints.clear()
                    gestureTimestamps.clear()
                }
                if (action == MotionEvent.ACTION_UP || activePointers.isEmpty()) {
                    val leftover = activePointers.values.toList()
                    clearTransientTouchState(dismissPopups = false)
                    for (remaining in leftover) {
                        remaining.isPressed = false
                        animateKeyToScale(remaining, 1.0f)
                        scheduleFlatRelease(remaining)
                    }
                }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                for (i in keys.indices) {
                    val k = keys[i]
                    val wasActive = k.isPressed || k.currentScale != 1.0f
                    k.isPressed = false
                    if (wasActive) {
                        animateSingleKeyBounce(k, pressed = false)
                    }
                }
                if (animatingKeys.isNotEmpty()) scheduleSpringFrame()
                clearTransientTouchState(dismissPopups = true)
                invalidate()
            }
        }
        return true
    }

    private fun isSameKeyGroup(a: KeyboardLayoutEngine.Key?, b: KeyboardLayoutEngine.Key?): Boolean {
        if (a == null || b == null) return false
        if (a === b) return true
        return a.type == b.type && when (a.type) {
            KeyboardLayoutEngine.KeyType.SPACE,
            KeyboardLayoutEngine.KeyType.SHIFT,
            KeyboardLayoutEngine.KeyType.DELETE,
            KeyboardLayoutEngine.KeyType.ENTER -> true
            else -> false
        }
    }

    private fun isKeyHeldByAnyPointer(key: KeyboardLayoutEngine.Key): Boolean {
        for (held in activePointers.values) {
            if (held === key) return true
        }
        return false
    }

    private fun isKeyOrGroupHeldByAnyPointer(key: KeyboardLayoutEngine.Key): Boolean {
        for (held in activePointers.values) {
            if (held === key || isSameKeyGroup(held, key)) return true
        }
        return false
    }

    private fun animateSingleKeyBounce(key: KeyboardLayoutEngine.Key, pressed: Boolean) {
        if (!keyBounceEnabled) {
            KeyBouncePhysics.resetImmediate(key)
            removeIdentity(animatingKeys, key)
            return
        }
        if (pressed) {
            KeyBouncePhysics.startPress(key)
        } else {
            KeyBouncePhysics.startRelease(key)
        }
        if (!containsIdentity(animatingKeys, key)) {
            animatingKeys.add(key)
        }
    }

    private fun animateKeyToScale(key: KeyboardLayoutEngine.Key?, target: Float) {
        if (key == null) return
        val pressed = target < 0.99f
        when (key.type) {
            KeyboardLayoutEngine.KeyType.SPACE -> for (i in spaceKeys.indices) animateSingleKeyBounce(spaceKeys[i], pressed)
            KeyboardLayoutEngine.KeyType.SHIFT -> for (i in shiftKeys.indices) animateSingleKeyBounce(shiftKeys[i], pressed)
            KeyboardLayoutEngine.KeyType.DELETE -> for (i in deleteKeys.indices) animateSingleKeyBounce(deleteKeys[i], pressed)
            KeyboardLayoutEngine.KeyType.ENTER -> for (i in enterKeys.indices) animateSingleKeyBounce(enterKeys[i], pressed)
            else -> animateSingleKeyBounce(key, pressed)
        }
        if (animatingKeys.isNotEmpty()) {
            scheduleSpringFrame()
        }
        invalidate()
    }

    private fun updateGroupPressStates() {
        var sp = false
        var sh = false
        var del = false
        var ent = false
        for (k in activePointers.values) {
            when (k.type) {
                KeyboardLayoutEngine.KeyType.SPACE -> sp = true
                KeyboardLayoutEngine.KeyType.SHIFT -> sh = true
                KeyboardLayoutEngine.KeyType.DELETE -> del = true
                KeyboardLayoutEngine.KeyType.ENTER -> ent = true
                else -> {}
            }
        }
        spacePressed = sp
        shiftPressed = sh
        deletePressed = del
        enterPressed = ent
    }

    private fun switchSymbolPageByValue(value: String) {
        val pages = symbolPages.keys.toList()
        val index = value.toIntOrNull()?.minus(1) ?: return
        if (index in pages.indices) {
            symbolPage = pages[index]; listener?.onSymbolPageChange(symbolPage)
            buildLayout(width.toFloat()); invalidateKeysCache()
        }
    }

    private fun switchLayoutByValue(value: String) {
        layoutMode = when (value) {
            "ABC" -> KeyboardLayoutEngine.LayoutMode.ALPHA
            "?123" -> KeyboardLayoutEngine.LayoutMode.NUMERIC
            "123" -> KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC
            "#+=" -> KeyboardLayoutEngine.LayoutMode.SYMBOLS
            "𝔉" -> KeyboardLayoutEngine.LayoutMode.FONTS
            else -> return
        }
    }



    private fun hitTest(x: Float, y: Float): KeyboardLayoutEngine.Key? {
        if (keys.isEmpty()) return null
        val isNGestureActive = longPressTriggered && pressedKey?.value == "n"
        return engine.findKeyAt(x, y, if (isNGestureActive) keys.filter { it.value !in keysToIgnoreDuringNGesture } else keys)
    }

    private fun fireKey(key: KeyboardLayoutEngine.Key, touchX: Float = key.cx, touchY: Float = key.cy) {
        listener?.onKeyClick(key)
        when (key.type) {
            KeyboardLayoutEngine.KeyType.LANGUAGE -> (context as? KeyboardService)?.switchToNextLanguage()
            KeyboardLayoutEngine.KeyType.SHIFT -> {
                val n = System.currentTimeMillis()
                if (n - lastShiftClickTime <= doubleClickThreshold) { capsLock = true; shifted = true }
                else { if (capsLock) { capsLock = false; shifted = false } else shifted = !shifted }
                lastShiftClickTime = n; invalidateKeysCache()
            }
            KeyboardLayoutEngine.KeyType.ENTER -> listener?.onEnter()
            KeyboardLayoutEngine.KeyType.SPACE -> listener?.onChar(" ")
            KeyboardLayoutEngine.KeyType.TOGGLE -> {
                layoutMode = when (layoutMode) {
                    KeyboardLayoutEngine.LayoutMode.ALPHA -> KeyboardLayoutEngine.LayoutMode.NUMERIC
                    KeyboardLayoutEngine.LayoutMode.NUMERIC -> KeyboardLayoutEngine.LayoutMode.ALPHA
                    KeyboardLayoutEngine.LayoutMode.SYMBOLS -> KeyboardLayoutEngine.LayoutMode.ALPHA
                    KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC -> KeyboardLayoutEngine.LayoutMode.ALPHA
                    KeyboardLayoutEngine.LayoutMode.FONTS -> KeyboardLayoutEngine.LayoutMode.ALPHA
                }
                if (layoutMode == KeyboardLayoutEngine.LayoutMode.ALPHA) (context as? KeyboardService)?.updateShiftState()
            }
            KeyboardLayoutEngine.KeyType.SYMBOL_PAGE -> {
                val pages = symbolPages.keys.toList()
                if (pages.isNotEmpty()) {
                    val i = pages.indexOf(symbolPage); symbolPage = pages[(i + 1) % pages.size]
                    listener?.onSymbolPageChange(symbolPage); buildLayout(width.toFloat()); invalidateKeysCache()
                }
            }
            KeyboardLayoutEngine.KeyType.FONT_PAGE -> { fontPage = (fontPage + 1) % 10; buildLayout(width.toFloat()); invalidateKeysCache() }
            KeyboardLayoutEngine.KeyType.CHAR -> {
                val o = if (shifted && key.value.length == 1 && key.value[0].isLetter()) key.value.uppercase() else key.value
                listener?.onCharWithPoint(o, touchX, touchY)
                listener?.onChar(o)
                if (shifted && !capsLock) { shifted = false; invalidateKeysCache() }
            }
            else -> {}
        }
    }

    private fun cancelKeyLongPress() { handler.removeCallbacks(longPressRunnable) }
    private fun startDeleteRepeat() {
        cancelDeleteRepeat()
        val runnable = object : Runnable {
            var count = 0
            override fun run() {
                count++; listener?.onDelete()
                handler.postDelayed(this, if (count < 5) 80L else if (count < 15) 60L else 45L)
            }
        }
        deleteRepeatRunnable = runnable
        handler.postDelayed(runnable, 400L)
    }
    private fun cancelDeleteRepeat() { deleteRepeatRunnable?.let { handler.removeCallbacks(it) }; deleteRepeatRunnable = null }
    override fun performClick(): Boolean { super.performClick(); return true }
}
