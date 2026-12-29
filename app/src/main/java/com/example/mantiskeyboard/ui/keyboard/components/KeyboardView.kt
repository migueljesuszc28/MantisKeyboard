package com.example.mantiskeyboard.ui.keyboard.components

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.animation.DecelerateInterpolator
import android.os.SystemClock
import java.util.Locale
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.Log
import android.view.Choreographer
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import android.widget.Button
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import androidx.datastore.preferences.core.Preferences
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardString
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.logic.managers.KeyboardSoundSynthesizer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.math.*

class KeyboardView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private val engine = KeyboardLayoutEngine().apply {
        layoutType = ThemeUtils.DEFAULT_LAYOUT_TYPE
    }
    private val renderer = KeyboardRenderer(context)
    private val accessibilityHelper = KeyboardAccessibilityHelper(this)

    init {
        isClickable = true
        isFocusable = false
        isFocusableInTouchMode = false
        ViewCompat.setAccessibilityDelegate(this, accessibilityHelper)
    }

    interface Listener {
        fun onChar(text: String)
        fun onCharWithPoint(text: String, x: Float, y: Float) {}
        fun onDelete()
        fun onDeleteWord() {}
        fun onDeleteSwipeStart() {}
        fun onDeleteSwipeUndoStep() {}
        fun onDeleteSwipeEnd() {}
        fun onEnter()
        fun onLongPressSelect(char: String)
        fun onSymbolPageChange(page: String)
        fun onKeyClick(key: KeyboardLayoutEngine.Key) {}
        fun onGesture(points: List<PointF>) {}
        fun onGestureWithTimestamps(points: List<PointF>, timestamps: List<Long>) { onGesture(points) }
        fun onLiveGesture(points: List<PointF>) {}
        fun onLiveGestureWithTimestamps(points: List<PointF>, timestamps: List<Long>) { onLiveGesture(points) }
        fun onLayoutUpdated(keyCenters: Map<Char, PointF>) {}
        fun isPasswordField(): Boolean = false
        fun onMoveCursor(direction: Int) {}
        fun onSwitchLanguage() {}
        fun onShowLanguagePicker() {}
        fun onUpdateShiftState() {}
    }

    var listener: Listener? = null
    var shifted = false
        set(value) {
            if (field != value) {
                field = value
                if (!value) capsLock = false
                if ((layoutMode == KeyboardLayoutEngine.LayoutMode.FONTS) && (width > 0)) {
                    buildLayout(width.toFloat())
                    invalidateKeysCache()
                } else {
                    onShiftCacheStateChanged()
                }
            }
        }
    var capsLock = false
        set(value) {
            if (field != value) {
                field = value
                if ((layoutMode == KeyboardLayoutEngine.LayoutMode.FONTS) && (width > 0)) {
                    buildLayout(width.toFloat())
                    invalidateKeysCache()
                } else {
                    onShiftCacheStateChanged()
                }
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
            if (changed && !suppressShowNumberRowRebuild) {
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
            if (field != value) {
                field = value
                engine.fontPages = value
                if (layoutMode == KeyboardLayoutEngine.LayoutMode.FONTS && width > 0) {
                    buildLayout(width.toFloat())
                    invalidateKeysCache()
                }
            }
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
                    backgroundImage = null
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
    private var currentBackgroundUri: String? = null
    private var currentBackgroundBlur: Float = -1f

    private val gestureTrailRenderer = GestureTrailRenderer()
    private val gesturePoints = mutableListOf<PointF>()
    private val gestureTimestamps = mutableListOf<Long>()
    private val dissolvingTrailPoints = mutableListOf<PointF>()
    private val dissolvingTrailTimestamps = mutableListOf<Long>()
    private var gesturePathLength = 0f
    private var lastGestureSampleUptimeMs = 0L
    private var dissolveSnapshotEventTimeMs = 0L
    private var isGestureActive = false
    private var isSwipeDeletingWord = false
    private var lastDeleteSwipeX = 0f
    private var isDissolvingTrail = false
    private var dissolveStartTime = 0L
    private var isShiftGesture = false
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    private var lastLiveGestureTime = 0L

    val isGestureInProgress: Boolean
        get() = isGestureActive

    var livePredictedWord: String = ""
        set(value) {
            if (field != value) {
                field = value
                if (isGestureActive) invalidate()
            }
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
    private var areThemeKeysFullyOpaque: Boolean = false

    companion object {
        internal fun areThemeKeysFullyOpaque(theme: KeyboardTheme): Boolean {
            if (theme.keysOpacity < 0.99f || theme.id == "glass") return false
            if ((theme.keyBackgroundColor ushr 24) < 0xFF) return false
            if ((theme.keyBackgroundPressedColor ushr 24) < 0xFF) return false
            if ((theme.keyBackgroundSpecialColor ushr 24) < 0xFF) return false
            val shiftActive = theme.keyShiftActiveColor
            if (shiftActive != null && (shiftActive ushr 24) < 0xFF) return false
            val shiftInactive = theme.keyShiftInactiveColor
            if (shiftInactive != null && (shiftInactive ushr 24) < 0xFF) return false
            for (color in theme.individualKeyColors.values) {
                if ((color ushr 24) < 0xFF) return false
            }
            return true
        }
    }

    private fun applyTheme(theme: KeyboardTheme) {
        areThemeKeysFullyOpaque = areThemeKeysFullyOpaque(theme)
        renderer.applyTheme(theme, this)
        keyPreviewManager.updateTheme(renderer, theme)
        longPressPopupManager.updateTheme(renderer, theme)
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
            backgroundImage = null
            currentBackgroundUri = null
            currentBackgroundBlur = -1f
        }
        invalidateKeysCache()
    }

    private var bgLoadJob: Job? = null

    private fun loadBackgroundImage(uriString: String?, blurRadius: Float) {
        bgLoadJob?.cancel()
        if (uriString == null || !drawBackground) {
            backgroundImage?.recycle()
            backgroundImage = null
            invalidate()
            return
        }
        bgLoadJob = viewScope.launch(Dispatchers.IO) {
            try {
                val original = ThemeUtils.loadBitmapFromUri(context, uriString)
                val finalBmp = if (blurRadius > 0 && original != null) {
                    val blurred = ThemeUtils.blurBitmap(original, blurRadius)
                    if (blurred !== original) original.recycle()
                    blurred
                } else {
                    original
                }
                withContext(Dispatchers.Main) {
                    if (!isAttachedToWindow || !drawBackground) {
                        finalBmp?.recycle()
                        currentBackgroundUri = null
                        currentBackgroundBlur = -1f
                        return@withContext
                    }
                    backgroundImage?.recycle()
                    backgroundImage = finalBmp
                    invalidate()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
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

    private fun isKeyBounceEffectivelyEnabled(): Boolean =
        keyBounceEnabled && ValueAnimator.areAnimatorsEnabled()

    internal var keyBounceEnabled = true
        set(value) {
            if (field != value) {
                field = value
                val effective = isKeyBounceEffectivelyEnabled()
                renderer.keyBounceEnabled = effective
                keyPreviewManager.animatePopups = effective
                if (!effective) {
                    stopSpringAnimationLoop()
                    invalidateKeysCache()
                }
            }
        }
    private var gestureTypingEnabled = true
    internal var nSwipeEnyeEnabled = true
    internal var spacebarCursorControlEnabled = true

    internal fun applyPrefs(prefs: Preferences): Boolean {
        showKeyPopup = prefs[ThemeUtils.SHOW_KEY_POPUP] ?: true
        keyPreviewManager.isEnabled = showKeyPopup
        showLongPressIndicators = prefs[ThemeUtils.SHOW_LONG_PRESS_INDICATORS] ?: true
        keyBounceEnabled = prefs[ThemeUtils.KEY_BOUNCE_ANIMATION] ?: true
        val effectiveBounce = isKeyBounceEffectivelyEnabled()
        renderer.keyBounceEnabled = effectiveBounce
        keyPreviewManager.animatePopups = effectiveBounce
        gestureTypingEnabled = prefs[ThemeUtils.GESTURE_TYPING_ENABLED] ?: true
        nSwipeEnyeEnabled = prefs[ThemeUtils.N_SWIPE_ENYE_ENABLED] ?: true
        val newSpacebarCursorControl = prefs[ThemeUtils.SPACEBAR_CURSOR_CONTROL] ?: true
        if (spacebarCursorControlEnabled && !newSpacebarCursorControl) {
            isScrollingCursor = false
            animateSpaceSwipeIndicator(false)
        }
        spacebarCursorControlEnabled = newSpacebarCursorControl
        val numberRowMode = ThemeUtils.getNumberRowMode(prefs)
        val newShowNumberRow = ThemeUtils.isNumberRowEffective(numberRowMode, listener?.isPasswordField() ?: false)
        hexPopupScale = ThemeUtils.getHexPopupScale(prefs) / 100f
        qwertyPopupScale = ThemeUtils.getQwertyPopupScale(prefs) / 100f
        cachedLongPressTimeout = (prefs[ThemeUtils.LONG_PRESS_DURATION] ?: 259).toLong()
        val newHeight = if (!isResizeMode && !hasPendingCommittedHeight) (prefs[ThemeUtils.KEYBOARD_HEIGHT] ?: 50) else cachedKeyboardHeight
        val newHexKeyScale = ThemeUtils.getHexKeySize(prefs) / 100f
        val newQwertyKeyScale = ThemeUtils.getQwertyKeySize(prefs) / 100f
        val newHexCorner = ThemeUtils.hexCornerPercentToRounding(ThemeUtils.getHexKeyCornerRadius(prefs))
        val newQwertyCorner = ThemeUtils.qwertyCornerPercentToFactor(ThemeUtils.getQwertyKeyCornerRadius(prefs))

        val numberRowChanged = (showNumberRow != newShowNumberRow) || (engine.showNumberRow != newShowNumberRow)
        val geometryChanged = (cachedKeyboardHeight != newHeight) ||
            (hexKeyScale != newHexKeyScale) ||
            (qwertyKeyScale != newQwertyKeyScale) ||
            (hexCornerRounding != newHexCorner) ||
            (qwertyCornerFactor != newQwertyCorner) ||
            numberRowChanged

        cachedKeyboardHeight = newHeight
        hexKeyScale = newHexKeyScale
        qwertyKeyScale = newQwertyKeyScale
        hexCornerRounding = newHexCorner
        qwertyCornerFactor = newQwertyCorner
        if (numberRowChanged) {
            engine.showNumberRow = newShowNumberRow
            // Evitar disparar requestLayout+buildLayout duplicado aquí; buildLayoutExternally() lo hará una sola vez
            setShowNumberRowSilently(newShowNumberRow)
        }

        if (!geometryChanged && keys.isEmpty() && width > 0) buildLayout(width.toFloat())
        return geometryChanged
    }

    private var suppressShowNumberRowRebuild: Boolean = false

    private fun setShowNumberRowSilently(value: Boolean) {
        suppressShowNumberRowRebuild = true
        try {
            showNumberRow = value
        } finally {
            suppressShowNumberRowRebuild = false
        }
    }

    private data class ViewPrefsSnapshot(
        val showKeyPopup: Boolean,
        val showLongPressIndicators: Boolean,
        val keyBounceEnabled: Boolean,
        val gestureTypingEnabled: Boolean,
        val nSwipeEnyeEnabled: Boolean,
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

    private fun buildPrefsSnapshot(prefs: Preferences): ViewPrefsSnapshot {
        return ViewPrefsSnapshot(
            showKeyPopup = prefs[ThemeUtils.SHOW_KEY_POPUP] ?: true,
            showLongPressIndicators = prefs[ThemeUtils.SHOW_LONG_PRESS_INDICATORS] ?: true,
            keyBounceEnabled = prefs[ThemeUtils.KEY_BOUNCE_ANIMATION] ?: true,
            gestureTypingEnabled = prefs[ThemeUtils.GESTURE_TYPING_ENABLED] ?: true,
            nSwipeEnyeEnabled = prefs[ThemeUtils.N_SWIPE_ENYE_ENABLED] ?: true,
            spacebarCursorControl = prefs[ThemeUtils.SPACEBAR_CURSOR_CONTROL] ?: true,
            numberRowMode = ThemeUtils.getNumberRowMode(prefs),
            isPassword = listener?.isPasswordField() ?: false,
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
        // Restaurar BlurMaskFilter, managers de popups e imagen de fondo si esta vista se re-adjunta
        keyboardTheme?.let { applyTheme(it) }
        prefsJob?.cancel()
        prefsJob = viewScope.launch {
            ThemeUtils.getDataStore(context).data
                .map { prefs -> buildPrefsSnapshot(prefs) to prefs }
                .distinctUntilChanged { a, b -> a.first == b.first }
                .collect { (_, prefs) ->
                    ThemeUtils.updateCachedPrefs(prefs)
                    val geometryChanged = applyPrefs(prefs)
                    if (geometryChanged) {
                        buildLayoutExternally()
                    }
                }
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        clearTransientTouchState(dismissPopups = true)
        prefsJob?.cancel()
        prefsJob = null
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
        isFlatReleaseTickScheduled = false
        scheduledFlatReleaseAtMs = Long.MAX_VALUE
        for (i in recentlyReleasedKeys.indices) {
            recentlyReleasedKeys[i].flatReleaseUntilUptimeMs = 0L
        }
        recentlyReleasedKeys.clear()
        hidePopup(immediate = true)
        longPressPopupManager.release()
        keyPreviewManager.release()
        keysCanvas.setBitmap(null)
        recycleShiftBitmaps()
        cachedActiveKeys.clear()
        activeOverlayDirty = true
        pendingDirtyRect.setEmpty()
        needsRedraw = true
        backgroundImage?.recycle()
        backgroundImage = null
        currentBackgroundUri = null
        currentBackgroundBlur = -1f
        renderer.release()
    }

    override fun setEnabled(enabled: Boolean) {
        val wasEnabled = isEnabled
        super.setEnabled(enabled)
        if (!enabled && (wasEnabled || deleteRepeatRunnable != null || activePointers.isNotEmpty() || isScrollingCursor)) {
            clearTransientTouchState(dismissPopups = true)
            invalidateDirtyRegion()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) {
            clearTransientTouchState(dismissPopups = true)
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) {
            clearTransientTouchState(dismissPopups = true)
            invalidateDirtyRegion()
        } else {
            val effective = isKeyBounceEffectivelyEnabled()
            if (renderer.keyBounceEnabled != effective || keyPreviewManager.animatePopups != effective) {
                renderer.keyBounceEnabled = effective
                keyPreviewManager.animatePopups = effective
                if (!effective) {
                    stopSpringAnimationLoop()
                    invalidateKeysCache()
                }
            }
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
                cachedLiveWordRaw = ""
                keyPreviewManager.updateTheme(renderer, keyboardTheme)
                longPressPopupManager.updateTheme(renderer, keyboardTheme)
                invalidateKeysCache()
            }
        }

    fun clearCaches() {
        renderer.clearCaches()
        recycleShiftBitmaps()
        invalidateKeysCache()
    }

    fun trimHiddenBitmaps() {
        val upper = keysBitmapUpper
        if (upper != null) {
            if (keysBitmap === upper) {
                keysCanvas.setBitmap(null)
                val canFallbackLower = !shifted && !capsLock && lowerCacheValid && keysBitmapLower?.isRecycled == false
                keysBitmap = if (canFallbackLower) keysBitmapLower else null
                needsRedraw = keysBitmap == null
            }
            keysBitmapUpper = null
            upperCacheValid = false
            if (upper !== keysBitmapLower && !upper.isRecycled) {
                upper.recycle()
            }
        }
        renderer.clearCaches()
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
                accumulateKeyDirtyRect(key, inflateForScale = true)
                if (KeyBouncePhysics.step(key, dtSeconds)) {
                    animatingKeys.removeAt(i)
                    activeOverlayDirty = true
                }
            }

            invalidateDirtyRegion()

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
            val k = animatingKeys[i]
            accumulateKeyDirtyRect(k, inflateForScale = true)
            KeyBouncePhysics.resetImmediate(k)
        }
        if (animatingKeys.isNotEmpty()) {
            activeOverlayDirty = true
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
    private val symbolsToggleKeys = mutableListOf<KeyboardLayoutEngine.Key>()
    private val deleteKeys = mutableListOf<KeyboardLayoutEngine.Key>()
    private val enterKeys = mutableListOf<KeyboardLayoutEngine.Key>()

    private var unifiedShiftCenterX = 0f
    private var unifiedSymbolsToggleCenterX = 0f
    private var unifiedDeleteCenterX = 0f
    private var unifiedSpaceCenterX = 0f
    private var unifiedSpaceLeftCenterX: Float? = null
    private var unifiedSpaceRightCenterX: Float? = null
    private var unifiedEnterCenterX = 0f

    private var spacePressed = false
    private var spaceLeftPressed = false
    private var spaceRightPressed = false
    private var shiftPressed = false
    private var symbolsTogglePressed = false
    private var deletePressed = false
    private var enterPressed = false
    private val recentlyReleasedKeys = ArrayList<KeyboardLayoutEngine.Key>(8)
    private var isFlatReleaseTickScheduled = false
    private var scheduledFlatReleaseAtMs = Long.MAX_VALUE
    private val flatPressReleaseDelayMs = 50L
    private val flatReleaseTickRunnable = Runnable {
        isFlatReleaseTickScheduled = false
        scheduledFlatReleaseAtMs = Long.MAX_VALUE
        val now = SystemClock.uptimeMillis()
        var nextExpiry = Long.MAX_VALUE
        var removedAny = false
        for (i in recentlyReleasedKeys.size - 1 downTo 0) {
            val k = recentlyReleasedKeys[i]
            if (k.flatReleaseUntilUptimeMs <= now) {
                k.flatReleaseUntilUptimeMs = 0L
                accumulateKeyDirtyRect(k, inflateForScale = false)
                recentlyReleasedKeys.removeAt(i)
                removedAny = true
            } else if (k.flatReleaseUntilUptimeMs < nextExpiry) {
                nextExpiry = k.flatReleaseUntilUptimeMs
            }
        }
        if (removedAny) {
            activeOverlayDirty = true
            invalidateDirtyRegion()
        }
        if (recentlyReleasedKeys.isNotEmpty() && nextExpiry != Long.MAX_VALUE) {
            scheduleFlatReleaseTickAt(nextExpiry)
        }
    }
    private val keyPreviewManager = KeyPreviewManager(context)
    private val longPressPopupManager = LongPressPopupManager(context)

    private var pressedKey: KeyboardLayoutEngine.Key? = null
    private var primaryPointerId: Int = MotionEvent.INVALID_POINTER_ID
    private val activePointers = mutableMapOf<Int, KeyboardLayoutEngine.Key>()
    private val initialPointerKeys = mutableMapOf<Int, KeyboardLayoutEngine.Key>()
    private val pointerDownCoords = mutableMapOf<Int, PointF>()
    private val handler = Handler(Looper.getMainLooper())
    private var customPopupOnSelect: ((String) -> Unit)? = null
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
                hasDraggedSinceLongPress = false
                keyPreviewManager.dismissAllPreviews(immediate = true)
                getLocationInWindow(windowLocScratch)
                val windowX = windowLocScratch[0] + hit.cx
                val windowY = windowLocScratch[1] + hit.cy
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
                    languageCode = language,
                    onTapSelect = { selected ->
                        handleKeyLongPressSelection(hit, selected)
                    },
                    onDismiss = {
                        longPressStarted = false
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
                activeOverlayDirty = true
                for (i in spaceKeys.indices) {
                    accumulateKeyDirtyRect(spaceKeys[i], inflateForScale = true)
                }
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

    fun clearTransientTouchState(dismissPopups: Boolean = true, clearFlatReleases: Boolean = true) {
        if (clearFlatReleases) {
            handler.removeCallbacks(flatReleaseTickRunnable)
            isFlatReleaseTickScheduled = false
            scheduledFlatReleaseAtMs = Long.MAX_VALUE
            for (i in recentlyReleasedKeys.indices) {
                val k = recentlyReleasedKeys[i]
                k.flatReleaseUntilUptimeMs = 0L
                accumulateKeyDirtyRect(k, inflateForScale = false)
            }
            if (recentlyReleasedKeys.isNotEmpty()) {
                activeOverlayDirty = true
            }
            recentlyReleasedKeys.clear()
        }
        if (activePointers.isNotEmpty()) {
            activeOverlayDirty = true
        }
        activePointers.clear()
        initialPointerKeys.clear()
        pointerDownCoords.clear()
        primaryPointerId = MotionEvent.INVALID_POINTER_ID
        spacePressed = false
        spaceLeftPressed = false
        spaceRightPressed = false
        shiftPressed = false
        symbolsTogglePressed = false
        deletePressed = false
        enterPressed = false
        isGestureActive = false
        livePredictedWord = ""
        lastLiveGestureTime = 0L
        lastGestureSampleUptimeMs = 0L
        gesturePathLength = 0f
        gesturePoints.clear()
        gestureTimestamps.clear()
        cancelKeyLongPress()
        cancelDeleteRepeat()
        if (dismissPopups) {
            hidePopup(immediate = true)
            keyPreviewManager.dismissAllPreviews(immediate = true)
            isDissolvingTrail = false
            dissolvingTrailPoints.clear()
            dissolvingTrailTimestamps.clear()
        }
        pressedKey = null
        longPressTriggered = false
        longPressStarted = false
        isScrollingCursor = false
        animateSpaceSwipeIndicator(false)
        val wasSwipeDeleting = isSwipeDeletingWord
        isSwipeDeletingWord = false
        if (wasSwipeDeleting) {
            listener?.onDeleteSwipeEnd()
        }
    }

    private fun buildLayout(vw: Float) {
        if (vw <= 0) return
        stopSpringAnimationLoop()
        spaceSwipeAnimator?.cancel()
        renderer.spaceSwipeProgress = 0f
        clearTransientTouchState(dismissPopups = false)
        cachedActiveKeys.clear()
        activeOverlayDirty = true
        pendingDirtyRect.setEmpty()
        needsRedraw = true
        keys.clear(); spaceKeys.clear(); shiftKeys.clear(); symbolsToggleKeys.clear(); deleteKeys.clear(); enterKeys.clear()
        val newKeys = engine.buildLayout(vw, layoutMode, symbolPage, fontPage, shifted, capsLock)
        keys.addAll(newKeys)

        spaceKeys.addAll(keys.filter { it.type == KeyboardLayoutEngine.KeyType.SPACE })
        shiftKeys.addAll(keys.filter { it.type == KeyboardLayoutEngine.KeyType.SHIFT })
        val rawSymbolsToggleKeys = keys.filter {
            it.type == KeyboardLayoutEngine.KeyType.SYMBOLS_TOGGLE && (it.isHalfLeft || !it.gapLeft)
        }
        if (rawSymbolsToggleKeys.size >= 2) {
            symbolsToggleKeys.addAll(rawSymbolsToggleKeys)
        }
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
        if (symbolsToggleKeys.size >= 2) {
            val half = symbolsToggleKeys.find { it.isHalfLeft }
            val full = symbolsToggleKeys.find { !it.isHalfLeft }
            if (half != null && full != null) {
                val s32 = 0.8660254f
                val r = full.rx * s32
                val rFull = if (full.keyScale > 0) (full.rx / full.keyScale) * s32 else r
                unifiedSymbolsToggleCenterX = ((half.cx + (rFull - r)) + (full.cx + r)) / 2f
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
        accessibilityHelper.invalidateRoot()
        layoutGeneration++
    }

    fun getKeyCenters(): Map<Char, PointF> {
        val map = mutableMapOf<Char, PointF>()
        for (key in keys) {
            if (key.type == KeyboardLayoutEngine.KeyType.CHAR && key.value.length == 1) {
                val c = key.value.first().lowercaseChar()
                if (c.isLetter()) {
                    map[c] = PointF(key.cx, key.cy)
                }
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
    private var keysBitmapLower: Bitmap? = null
    private var keysBitmapUpper: Bitmap? = null
    private var lowerCacheValid: Boolean = false
    private var upperCacheValid: Boolean = false
    private var upperCacheCapsLock: Boolean = false
    private val keysCanvas = Canvas()
    private val floatingFontMetrics = Paint.FontMetrics()
    private var cachedLiveWordRaw: String = ""
    private var cachedLiveWordShiftKey: Int = -1
    private var cachedLiveWordFormatted: String = ""
    private var cachedLiveWordWidth: Float = 0f
    private var cachedLiveWordTextSize: Float = -1f

    private fun recycleShiftBitmaps() {
        keysCanvas.setBitmap(null)
        val lower = keysBitmapLower
        val upper = keysBitmapUpper
        val current = keysBitmap
        keysBitmapLower = null
        keysBitmapUpper = null
        keysBitmap = null
        lowerCacheValid = false
        upperCacheValid = false
        if (lower != null && !lower.isRecycled) lower.recycle()
        if (upper != null && upper !== lower && !upper.isRecycled) upper.recycle()
        if (current != null && current !== lower && current !== upper && !current.isRecycled) current.recycle()
    }

    private fun onShiftCacheStateChanged() {
        val theme = keyboardTheme
        if (layoutMode == KeyboardLayoutEngine.LayoutMode.ALPHA && (theme?.keysBlur ?: 0f) <= 0.1f && width > 0 && height > 0) {
            if (!shifted) {
                val lower = keysBitmapLower
                if (lowerCacheValid && lower != null && !lower.isRecycled && lower.width == width && lower.height == height) {
                    keysBitmap = lower
                    needsRedraw = false
                    activeOverlayDirty = true
                    invalidate()
                    return
                }
            } else {
                val upper = keysBitmapUpper
                if (upperCacheValid && upperCacheCapsLock == capsLock && upper != null && !upper.isRecycled && upper.width == width && upper.height == height) {
                    keysBitmap = upper
                    needsRedraw = false
                    activeOverlayDirty = true
                    invalidate()
                    return
                }
            }
        }
        needsRedraw = true
        activeOverlayDirty = true
        pendingDirtyRect.setEmpty()
        invalidate()
    }
    private val clipOutPathScratch = Path()
    private val clipOutMatrixScratch = Matrix()
    private val pOpaqueMask = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val windowLocScratch = IntArray(2)
    private var outgoingLayoutBitmap: Bitmap? = null
    private var layoutTransitionProgress: Float = 1f
    private var layoutTransitionAnimator: ValueAnimator? = null
    private val pTransition = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val transitionDestRect = RectF()
    private var needsRedraw = true

    private fun recycleOutgoingLayoutBitmap() {
        outgoingLayoutBitmap?.let { bmp ->
            val stillAliased = bmp === keysBitmap || bmp === keysBitmapLower || bmp === keysBitmapUpper
            if (!stillAliased && !bmp.isRecycled) bmp.recycle()
        }
        outgoingLayoutBitmap = null
    }

    private fun captureOutgoingLayoutForTransition() {
        val current = keysBitmap ?: return
        if (current.isRecycled || current.width <= 0 || current.height <= 0) return
        layoutTransitionAnimator?.cancel()
        layoutTransitionAnimator = null
        outgoingLayoutBitmap?.let { old ->
            val stillAliased = old === current || old === keysBitmapLower || old === keysBitmapUpper
            if (!stillAliased && !old.isRecycled) old.recycle()
        }
        outgoingLayoutBitmap = current
        if (keysBitmapLower === current) {
            keysBitmapLower = null
            lowerCacheValid = false
        }
        if (keysBitmapUpper === current) {
            keysBitmapUpper = null
            upperCacheValid = false
        }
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

    private val pendingDirtyRect = Rect()
    private var activeOverlayDirty = true

    private fun invalidateKeysCache() {
        lowerCacheValid = false
        upperCacheValid = false
        needsRedraw = true
        activeOverlayDirty = true
        pendingDirtyRect.setEmpty()
        invalidate()
    }

    private fun accumulateKeyDirtyRect(key: KeyboardLayoutEngine.Key, inflateForScale: Boolean) {
        if (width <= 0 || height <= 0) return
        val b = key.bounds
        if (b.isEmpty) return
        val theme = keyboardTheme
        val blurPad = if (theme != null && theme.keysBlur > 0.1f) theme.keysBlur * 2.5f else 0f
        val strokePad = renderer.strokeWidth * 0.5f + 2f
        val scalePadX: Float
        val scalePadY: Float
        if (inflateForScale) {
            val scaleCx = getGroupCenter(key) ?: key.cx
            val maxDistX = max(abs(b.left - scaleCx), abs(b.right - scaleCx))
            val maxDistY = max(abs(b.top - key.cy), abs(b.bottom - key.cy))
            scalePadX = maxDistX * 0.14f
            scalePadY = maxDistY * 0.14f
        } else {
            scalePadX = 0f
            scalePadY = 0f
        }
        val l = floor((b.left - scalePadX - strokePad - blurPad).toDouble()).toInt().coerceIn(0, width)
        val t = floor((b.top - scalePadY - strokePad - blurPad).toDouble()).toInt().coerceIn(0, height)
        val r = ceil((b.right + scalePadX + strokePad + blurPad).toDouble()).toInt().coerceIn(0, width)
        val bt = ceil((b.bottom + scalePadY + strokePad + blurPad).toDouble()).toInt().coerceIn(0, height)
        if (r > l && bt > t) {
            if (pendingDirtyRect.isEmpty) {
                pendingDirtyRect.set(l, t, r, bt)
            } else {
                pendingDirtyRect.union(l, t, r, bt)
            }
        }
    }

    private fun accumulateGroupDirtyRect(key: KeyboardLayoutEngine.Key, inflateForScale: Boolean) {
        forEachKeyInGroup(key) { k ->
            accumulateKeyDirtyRect(k, inflateForScale)
        }
    }

    @Suppress("DEPRECATION")
    private fun invalidateDirtyRegion() {
        if (isHardwareAccelerated || needsRedraw || isGestureActive || isDissolvingTrail || layoutTransitionProgress < 1f) {
            pendingDirtyRect.setEmpty()
            invalidate()
            return
        }
        if (!pendingDirtyRect.isEmpty) {
            invalidate(pendingDirtyRect.left, pendingDirtyRect.top, pendingDirtyRect.right, pendingDirtyRect.bottom)
            pendingDirtyRect.setEmpty()
        }
    }

    private fun isKeyActiveForOverlay(key: KeyboardLayoutEngine.Key): Boolean {
        return isKeyVisuallyPressed(key) ||
            key.currentScale != 1.0f ||
            (key.type == KeyboardLayoutEngine.KeyType.SPACE && renderer.spaceSwipeProgress > 0.01f)
    }

    private fun syncActiveKeysWithCache(theme: KeyboardTheme) {
        if (!activeOverlayDirty) return
        activeOverlayDirty = false
        currentActiveKeysScratch.clear()
        val hasPotentialActive =
            animatingKeys.isNotEmpty() ||
                recentlyReleasedKeys.isNotEmpty() ||
                activePointers.isNotEmpty() ||
                renderer.spaceSwipeProgress > 0.01f
        if (hasPotentialActive) {
            for (i in keys.indices) {
                val k = keys[i]
                if (isKeyActiveForOverlay(k)) {
                    currentActiveKeysScratch.add(k)
                }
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
                    blurDirtyRect.union(prevKey.bounds)
                }
            }
            for (i in currentActiveKeysScratch.indices) {
                val nextKey = currentActiveKeysScratch[i]
                if (!containsIdentity(cachedActiveKeys, nextKey)) {
                    blurDirtyRect.union(nextKey.bounds)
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
                                blurKeyBoundsScratch.set(key.bounds)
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

        // Sin desenfoque de teclas (caso estándar), keysBitmap permanece inmutable durante
        // toda la sesión de escritura: en onDraw recortamos las teclas activas por GPU con
        // clipOutPath evitando dos subidas completas (~3 MB) de CPU->GPU en cada pulsación.
        cachedActiveKeys.clear()
        cachedActiveKeys.addAll(currentActiveKeysScratch)
    }

    private fun updateColors() {
        keyboardTheme?.let { applyTheme(it) }
        keyPreviewManager.updateTheme(renderer, keyboardTheme)
        longPressPopupManager.updateTheme(renderer, keyboardTheme)
        invalidateKeysCache()
    }

    private fun isGroupedSymbolsToggle(key: KeyboardLayoutEngine.Key): Boolean {
        return symbolsToggleKeys.size >= 2 && containsIdentity(symbolsToggleKeys, key)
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
            KeyboardLayoutEngine.KeyType.SYMBOLS_TOGGLE -> if (isGroupedSymbolsToggle(key)) unifiedSymbolsToggleCenterX else null
            KeyboardLayoutEngine.KeyType.DELETE -> if (deleteKeys.size >= 2) unifiedDeleteCenterX else null
            KeyboardLayoutEngine.KeyType.ENTER -> if (enterKeys.size >= 2) unifiedEnterCenterX else null
            else -> null
        }
    }

    private fun isSameSpaceSide(a: KeyboardLayoutEngine.Key, b: KeyboardLayoutEngine.Key): Boolean {
        if (!isSplitMode) return true
        val midX = width * 0.5f
        return (a.cx < midX) == (b.cx < midX)
    }

    private inline fun forEachKeyInGroup(key: KeyboardLayoutEngine.Key, action: (KeyboardLayoutEngine.Key) -> Unit) {
        when (key.type) {
            KeyboardLayoutEngine.KeyType.SPACE -> {
                if (isSplitMode) {
                    val midX = width * 0.5f
                    val isLeft = key.cx < midX
                    for (i in spaceKeys.indices) {
                        val k = spaceKeys[i]
                        if ((k.cx < midX) == isLeft) action(k)
                    }
                } else {
                    for (i in spaceKeys.indices) action(spaceKeys[i])
                }
            }
            KeyboardLayoutEngine.KeyType.SHIFT -> for (i in shiftKeys.indices) action(shiftKeys[i])
            KeyboardLayoutEngine.KeyType.SYMBOLS_TOGGLE -> {
                if (isGroupedSymbolsToggle(key)) {
                    for (i in symbolsToggleKeys.indices) action(symbolsToggleKeys[i])
                } else {
                    action(key)
                }
            }
            KeyboardLayoutEngine.KeyType.DELETE -> for (i in deleteKeys.indices) action(deleteKeys[i])
            KeyboardLayoutEngine.KeyType.ENTER -> for (i in enterKeys.indices) action(enterKeys[i])
            else -> action(key)
        }
    }

    private fun hasAnyKeyInGroupReleased(group: List<KeyboardLayoutEngine.Key>): Boolean {
        for (i in group.indices) {
            val k = group[i]
            if (k.isPressed || containsIdentity(recentlyReleasedKeys, k)) return true
        }
        return false
    }

    private fun hasAnySpaceSideReleased(isLeft: Boolean): Boolean {
        val midX = width * 0.5f
        for (i in spaceKeys.indices) {
            val k = spaceKeys[i]
            if ((k.cx < midX) == isLeft && (k.isPressed || containsIdentity(recentlyReleasedKeys, k))) {
                return true
            }
        }
        return false
    }

    private fun isKeyVisuallyPressed(key: KeyboardLayoutEngine.Key): Boolean {
        return when (key.type) {
            KeyboardLayoutEngine.KeyType.SPACE -> if (isSplitMode) {
                val isLeft = key.cx < width * 0.5f
                val sidePressed = if (isLeft) spaceLeftPressed else spaceRightPressed
                sidePressed || hasAnySpaceSideReleased(isLeft)
            } else {
                spacePressed || hasAnyKeyInGroupReleased(spaceKeys)
            }
            KeyboardLayoutEngine.KeyType.SHIFT ->
                shiftPressed || hasAnyKeyInGroupReleased(shiftKeys)
            KeyboardLayoutEngine.KeyType.SYMBOLS_TOGGLE ->
                if (isGroupedSymbolsToggle(key)) {
                    symbolsTogglePressed || hasAnyKeyInGroupReleased(symbolsToggleKeys)
                } else {
                    key.isPressed || containsIdentity(recentlyReleasedKeys, key)
                }
            KeyboardLayoutEngine.KeyType.DELETE ->
                deletePressed || hasAnyKeyInGroupReleased(deleteKeys)
            KeyboardLayoutEngine.KeyType.ENTER ->
                enterPressed || hasAnyKeyInGroupReleased(enterKeys)
            else -> key.isPressed || containsIdentity(recentlyReleasedKeys, key)
        }
    }

    private fun scheduleFlatReleaseTickAt(uptimeMs: Long) {
        if (!isFlatReleaseTickScheduled || uptimeMs < scheduledFlatReleaseAtMs) {
            if (isFlatReleaseTickScheduled) {
                handler.removeCallbacks(flatReleaseTickRunnable)
            }
            isFlatReleaseTickScheduled = true
            scheduledFlatReleaseAtMs = uptimeMs
            handler.postAtTime(flatReleaseTickRunnable, uptimeMs)
        }
    }

    private fun clearPendingFlatReleaseForKey(key: KeyboardLayoutEngine.Key) {
        if (key.flatReleaseUntilUptimeMs != 0L || containsIdentity(recentlyReleasedKeys, key)) {
            key.flatReleaseUntilUptimeMs = 0L
            removeIdentity(recentlyReleasedKeys, key)
            activeOverlayDirty = true
            accumulateKeyDirtyRect(key, inflateForScale = false)
        }
    }

    private fun clearPendingFlatRelease(key: KeyboardLayoutEngine.Key?) {
        if (key == null) return
        forEachKeyInGroup(key) { clearPendingFlatReleaseForKey(it) }
    }

    private fun scheduleFlatReleaseForKey(key: KeyboardLayoutEngine.Key, expiresAtUptimeMs: Long) {
        key.flatReleaseUntilUptimeMs = expiresAtUptimeMs
        if (!containsIdentity(recentlyReleasedKeys, key)) {
            recentlyReleasedKeys.add(key)
        }
        activeOverlayDirty = true
        accumulateKeyDirtyRect(key, inflateForScale = false)
        scheduleFlatReleaseTickAt(expiresAtUptimeMs)
    }

    private fun scheduleFlatRelease(key: KeyboardLayoutEngine.Key) {
        if (isKeyBounceEffectivelyEnabled()) {
            clearPendingFlatRelease(key)
            return
        }
        val expiresAt = SystemClock.uptimeMillis() + flatPressReleaseDelayMs
        forEachKeyInGroup(key) { scheduleFlatReleaseForKey(it, expiresAt) }
    }

    private fun drawKeysToCache() {
        val w = width; val h = height
        if (w <= 0 || h <= 0) return
        val hasKeysBlur = (keyboardTheme?.keysBlur ?: 0f) > 0.1f
        val useDualShiftCache = layoutMode == KeyboardLayoutEngine.LayoutMode.ALPHA && !hasKeysBlur

        val targetBitmap: Bitmap = if (useDualShiftCache) {
            if (!shifted) {
                var bmp = keysBitmapLower
                if (bmp == null || bmp.isRecycled || bmp.width != w || bmp.height != h) {
                    keysCanvas.setBitmap(null)
                    if (bmp != null && !bmp.isRecycled) bmp.recycle()
                    // Liberar también el bitmap compañero si sus dimensiones ya no coinciden
                    val companion = keysBitmapUpper
                    if (companion != null && (companion.width != w || companion.height != h)) {
                        if (!companion.isRecycled) companion.recycle()
                        keysBitmapUpper = null
                        upperCacheValid = false
                    }
                    bmp = createBitmap(w, h)
                    keysBitmapLower = bmp
                }
                bmp
            } else {
                var bmp = keysBitmapUpper
                if (bmp == null || bmp.isRecycled || bmp.width != w || bmp.height != h) {
                    keysCanvas.setBitmap(null)
                    if (bmp != null && !bmp.isRecycled) bmp.recycle()
                    val companion = keysBitmapLower
                    if (companion != null && (companion.width != w || companion.height != h)) {
                        if (!companion.isRecycled) companion.recycle()
                        keysBitmapLower = null
                        lowerCacheValid = false
                    }
                    bmp = createBitmap(w, h)
                    keysBitmapUpper = bmp
                }
                bmp
            }
        } else {
            var bmp = keysBitmapLower
            if (bmp == null || bmp.isRecycled || bmp.width != w || bmp.height != h) {
                keysCanvas.setBitmap(null)
                if (bmp != null && !bmp.isRecycled) bmp.recycle()
                val companion = keysBitmapUpper
                if (companion != null && (companion.width != w || companion.height != h)) {
                    if (!companion.isRecycled) companion.recycle()
                    keysBitmapUpper = null
                    upperCacheValid = false
                }
                bmp = createBitmap(w, h)
                keysBitmapLower = bmp
            }
            bmp
        }

        keysBitmap = targetBitmap
        keysCanvas.setBitmap(targetBitmap)
        keysCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        cachedActiveKeys.clear()
        activeOverlayDirty = false
        for (i in keys.indices) {
            val key = keys[i]
            val active = isKeyActiveForOverlay(key)
            if (active) {
                cachedActiveKeys.add(key)
            }
            if (!hasKeysBlur || !active) {
                renderer.drawSingleKey(keysCanvas, key, keyboardTheme, false, shifted, capsLock, 1.0f, getGroupCenter(key))
            }
        }
        if (useDualShiftCache) {
            if (!shifted) {
                lowerCacheValid = true
            } else {
                upperCacheValid = true
                upperCacheCapsLock = capsLock
            }
        }
        needsRedraw = false
    }

    private fun drawKeysBitmapWithActiveClip(canvas: Canvas, bitmap: Bitmap, theme: KeyboardTheme, paint: Paint?) {
        if (cachedActiveKeys.isEmpty() || theme.keysBlur > 0.1f) {
            canvas.drawBitmap(bitmap, 0f, 0f, paint)
            return
        }
        // Solo omitir clipOutPath cuando TODAS las teclas son 100% opacas (opacidad global Y canal alfa ARGB)
        // y el rebote está activo (en modo plano una tecla pulsada puede atenuarse a 62% de opacidad).
        val isOpaqueKeys = areThemeKeysFullyOpaque && isKeyBounceEffectivelyEnabled()
        if (isOpaqueKeys) {
            var needsClip = false
            for (i in cachedActiveKeys.indices) {
                if (cachedActiveKeys[i].currentScale < 0.999f) {
                    needsClip = true
                    break
                }
            }
            if (!needsClip) {
                canvas.drawBitmap(bitmap, 0f, 0f, paint)
                return
            }
        }
        val strokePad = if (renderer.strokeWidth > 0f) renderer.strokeWidth * 0.5f + 1.5f else 1.0f
        // En temas sólidos opacos sin fondo de imagen/glass, enmascarar el contorno de reposo
        // con el color de fondo evita el costoso clipOutPath() en GPU por cada frame de rebote.
        val canUseOpaqueSolidMask = paint == null &&
            !drawBackground &&
            theme.backgroundImageUri == null &&
            theme.id != "glass" &&
            Color.alpha(theme.backgroundColor) == 255
        if (canUseOpaqueSolidMask) {
            canvas.drawBitmap(bitmap, 0f, 0f, null)
            pOpaqueMask.color = theme.backgroundColor
            for (i in cachedActiveKeys.indices) {
                val activeKey = cachedActiveKeys[i]
                if (isOpaqueKeys && activeKey.currentScale >= 0.999f) continue
                if (activeKey.rx > 1f && activeKey.ry > 1f) {
                    val sx = (activeKey.rx + strokePad) / activeKey.rx
                    val sy = (activeKey.ry + strokePad) / activeKey.ry
                    clipOutMatrixScratch.setScale(sx, sy, activeKey.cx, activeKey.cy)
                    clipOutPathScratch.set(activeKey.path)
                    clipOutPathScratch.transform(clipOutMatrixScratch)
                    canvas.drawPath(clipOutPathScratch, pOpaqueMask)
                } else {
                    canvas.drawPath(activeKey.path, pOpaqueMask)
                }
            }
            return
        }
        canvas.withSave {
            for (i in cachedActiveKeys.indices) {
                val activeKey = cachedActiveKeys[i]
                if (isOpaqueKeys && activeKey.currentScale >= 0.999f) continue
                if (activeKey.rx > 1f && activeKey.ry > 1f) {
                    val sx = (activeKey.rx + strokePad) / activeKey.rx
                    val sy = (activeKey.ry + strokePad) / activeKey.ry
                    clipOutMatrixScratch.setScale(sx, sy, activeKey.cx, activeKey.cy)
                    clipOutPathScratch.set(activeKey.path)
                    clipOutPathScratch.transform(clipOutMatrixScratch)
                    clipOutPath(clipOutPathScratch)
                } else {
                    clipOutPath(activeKey.path)
                }
            }
            drawBitmap(bitmap, 0f, 0f, paint)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val theme = keyboardTheme ?: return
        renderer.beginFrame()
        if (drawBackground) {
            renderer.drawBackground(canvas, theme, backgroundImage, null, width, height)
        }
        val cachedBmp = keysBitmap
        if (needsRedraw || cachedBmp == null || cachedBmp.isRecycled || cachedBmp.width != width || cachedBmp.height != height) {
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
                        drawKeysBitmapWithActiveClip(this, incoming, theme, pTransition)
                    }
                }
            }
        } else {
            if (outgoing != null) {
                recycleOutgoingLayoutBitmap()
            }
            keysBitmap?.let { drawKeysBitmapWithActiveClip(canvas, it, theme, null) }
        }
        for (i in cachedActiveKeys.indices) {
            drawKey(canvas, cachedActiveKeys[i])
        }

        if (isGestureActive && gesturePoints.size >= 2) {
            val keepAnimating = gestureTrailRenderer.drawActiveTrail(
                canvas = canvas,
                points = gesturePoints,
                timestamps = gestureTimestamps,
                lastSampleUptimeMs = lastGestureSampleUptimeMs,
                accentColor = renderer.colorShiftActive,
                density = resources.displayMetrics.density
            )
            if (keepAnimating) {
                postInvalidateOnAnimation()
            }
            if (livePredictedWord.isNotEmpty()) {
                drawFloatingLiveBubble(canvas)
            }
        } else if (isDissolvingTrail && dissolvingTrailPoints.size >= 2) {
            val elapsed = SystemClock.uptimeMillis() - dissolveStartTime
            val progress = (elapsed / 165f).coerceIn(0f, 1f)
            if (progress < 1f) {
                gestureTrailRenderer.drawDissolvingTrail(
                    canvas = canvas,
                    points = dissolvingTrailPoints,
                    timestamps = dissolvingTrailTimestamps,
                    snapshotEventTimeMs = dissolveSnapshotEventTimeMs,
                    dissolveProgress = progress,
                    accentColor = renderer.colorShiftActive,
                    density = resources.displayMetrics.density
                )
                postInvalidateOnAnimation()
            } else {
                isDissolvingTrail = false
                dissolvingTrailPoints.clear()
                dissolvingTrailTimestamps.clear()
            }
        }
    }

    private fun drawFloatingLiveBubble(canvas: Canvas) {
        val tip = gesturePoints.lastOrNull() ?: return
        if (livePredictedWord.isBlank()) return

        val density = resources.displayMetrics.density
        val textSize = maxOf(34f, 15.5f * density)
        pFloatingText.typeface = renderer.sharedTypeface
        pFloatingText.textSize = textSize
        pFloatingText.color = if (renderer.colorPopupText != 0) renderer.colorPopupText else Color.WHITE
        pFloatingBg.color = if (renderer.colorPopupBg != 0) renderer.colorPopupBg else 0xEE2B2E36.toInt()
        pFloatingShadow.color = if (renderer.colorPopupShadow != 0) renderer.colorPopupShadow else 0x40000000
        pFloatingStroke.color = if (renderer.colorShiftActive != 0) renderer.colorShiftActive else Color.GRAY

        val shiftKey = (if (capsLock) 2 else 0) or (if (isShiftGesture || shifted) 1 else 0)
        if (livePredictedWord != cachedLiveWordRaw || shiftKey != cachedLiveWordShiftKey || textSize != cachedLiveWordTextSize) {
            val activeLocale = ThemeUtils.getCachedLocale(language)
            val rawText = livePredictedWord.trim()
            val formatted = when {
                capsLock -> rawText.uppercase(activeLocale)
                isShiftGesture || shifted -> rawText.replaceFirstChar {
                    if (it.isLowerCase()) it.titlecase(activeLocale) else it.toString()
                }
                else -> rawText
            }
            cachedLiveWordRaw = livePredictedWord
            cachedLiveWordShiftKey = shiftKey
            cachedLiveWordTextSize = textSize
            cachedLiveWordFormatted = formatted
            cachedLiveWordWidth = pFloatingText.measureText(formatted)
        }
        val text = cachedLiveWordFormatted
        if (text.isEmpty()) return

        val textWidth = cachedLiveWordWidth
        val paddingH = maxOf(32f, 14f * density)
        val paddingV = maxOf(16f, 7f * density)
        val bubbleW = textWidth + paddingH * 2f
        val bubbleH = textSize + paddingV * 2f

        val cx = tip.x.coerceIn(bubbleW / 2f + 16f, (width.toFloat() - bubbleW / 2f - 16f).coerceAtLeast(bubbleW / 2f + 16f))
        val cy = (tip.y - maxOf(118f, 52f * density)).coerceAtLeast(bubbleH / 2f + 8f)

        floatingRect.set(cx - bubbleW / 2f, cy - bubbleH / 2f, cx + bubbleW / 2f, cy + bubbleH / 2f)

        canvas.withTranslation(0f, 4f) {
            drawRoundRect(floatingRect, bubbleH / 2f, bubbleH / 2f, pFloatingShadow)
        }

        canvas.drawRoundRect(floatingRect, bubbleH / 2f, bubbleH / 2f, pFloatingBg)
        canvas.drawRoundRect(floatingRect, bubbleH / 2f, bubbleH / 2f, pFloatingStroke)

        pFloatingText.getFontMetrics(floatingFontMetrics)
        val textY = cy - (floatingFontMetrics.ascent + floatingFontMetrics.descent) / 2f
        canvas.drawText(text, cx, textY, pFloatingText)
    }

    private fun drawKey(canvas: Canvas, key: KeyboardLayoutEngine.Key) {
        val pressed = isKeyVisuallyPressed(key)
        val appliedScale = when (key.type) {
            KeyboardLayoutEngine.KeyType.SPACE -> if (isSplitMode) {
                val midX = width * 0.5f
                val isLeft = key.cx < midX
                var sideScale = key.currentScale
                for (i in spaceKeys.indices) {
                    val sk = spaceKeys[i]
                    if ((sk.cx < midX) == isLeft) {
                        sideScale = sk.currentScale
                        break
                    }
                }
                sideScale
            } else if (spaceKeys.size >= 2) {
                spaceKeys[0].currentScale
            } else {
                key.currentScale
            }
            KeyboardLayoutEngine.KeyType.SHIFT -> if (shiftKeys.size >= 2) shiftKeys[0].currentScale else key.currentScale
            KeyboardLayoutEngine.KeyType.SYMBOLS_TOGGLE -> if (isGroupedSymbolsToggle(key)) symbolsToggleKeys[0].currentScale else key.currentScale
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
        getLocationInWindow(windowLocScratch)
        val windowX = windowLocScratch[0] + key.cx
        val windowY = windowLocScratch[1] + key.cy
        val activeLocale = ThemeUtils.getCachedLocale(language)
        val label = if ((shifted || capsLock) && key.value.length == 1 && key.value[0].isLetter()) {
            key.display.uppercase(activeLocale)
        } else {
            key.display
        }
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
                    if (selectedChar == "🌐") listener?.onShowLanguagePicker()
                    else listener?.onSwitchLanguage()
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
                    }
                }
            }
        } else {
            listener?.onCharWithPoint(selectedChar, gestureStartX, gestureStartY)
            listener?.onLongPressSelect(selectedChar)
            if (shifted && !capsLock) {
                shifted = false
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
                hasDraggedSinceLongPress = false
                false
            }
            LongPressPopupManager.ReleaseResult.Cancelled -> {
                customPopupOnSelect = null
                longPressStarted = false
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
        hasDraggedSinceLongPress = false
    }

    private var currentImeAction: Int = EditorInfo.IME_ACTION_NONE
    var isMultiLine: Boolean = false
    fun setImeAction(action: Int) { if (currentImeAction != action) { currentImeAction = action; renderer.currentImeAction = action; invalidateKeysCache() } }

    fun triggerVibration(type: FeedbackManager.HapticType = FeedbackManager.HapticType.KEY_CLICK) {
        FeedbackManager.triggerVibration(context, type)
    }

    fun triggerSound(soundType: KeyboardSoundSynthesizer.KeySoundType = KeyboardSoundSynthesizer.KeySoundType.STANDARD) {
        FeedbackManager.triggerSound(context, soundType)
    }

    private fun appendGestureSample(px: Float, py: Float, eventTime: Long, minDist: Float = 2.5f * resources.displayMetrics.density) {
        val lastP = gesturePoints.lastOrNull()
        val lastT = gestureTimestamps.lastOrNull() ?: eventTime
        if (lastP == null) {
            gesturePoints.add(PointF(px, py))
            gestureTimestamps.add(eventTime)
            return
        }
        val distMoved = hypot(px - lastP.x, py - lastP.y)
        if (distMoved >= minDist) {
            gesturePathLength += distMoved
            gesturePoints.add(PointF(px, py))
            gestureTimestamps.add(eventTime)
            lastGestureSampleUptimeMs = SystemClock.uptimeMillis()
        } else if (eventTime - lastT >= 65L) {
            // Registrar pausa (dwell) para letras dobles sin sumar micro-jitter a la longitud
            gesturePoints.add(PointF(px, py))
            gestureTimestamps.add(eventTime)
            lastGestureSampleUptimeMs = SystemClock.uptimeMillis()
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) {
            if (activePointers.isNotEmpty() || deleteRepeatRunnable != null || isScrollingCursor) {
                clearTransientTouchState(dismissPopups = true)
            }
            return false
        }
        val action = e.actionMasked; val pointerIndex = e.actionIndex; val pointerId = e.getPointerId(pointerIndex)
        val x = e.getX(pointerIndex); val y = e.getY(pointerIndex)

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (action == MotionEvent.ACTION_DOWN) {
                    if (activePointers.isNotEmpty() || primaryPointerId != MotionEvent.INVALID_POINTER_ID || isScrollingCursor) {
                        clearTransientTouchState(dismissPopups = false)
                    }
                } else if (isScrollingCursor) {
                    // Ignorar toques secundarios accidentales mientras el usuario desliza el cursor con la barra espaciadora
                    return true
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
                    // Cancelar long-press en rollover multitáctil rápido para evitar popups accidentales
                    cancelKeyLongPress()
                    isGestureActive = false
                    livePredictedWord = ""
                    gesturePathLength = 0f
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
                    activeOverlayDirty = true
                    accumulateGroupDirtyRect(hit, inflateForScale = isKeyBounceEffectivelyEnabled())
                    updateGroupPressStates()
                    if (hit.type != KeyboardLayoutEngine.KeyType.DELETE && !hit.isHalfRight) {
                        val soundType = when (hit.type) {
                            KeyboardLayoutEngine.KeyType.SPACE -> KeyboardSoundSynthesizer.KeySoundType.SPACE
                            KeyboardLayoutEngine.KeyType.ENTER -> KeyboardSoundSynthesizer.KeySoundType.ENTER
                            else -> KeyboardSoundSynthesizer.KeySoundType.STANDARD
                        }
                        triggerVibration()
                        triggerSound(soundType)
                    }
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
                            cancelKeyLongPress()
                            if (activePointers.values.none { it.type == KeyboardLayoutEngine.KeyType.DELETE || it.isHalfRight }) {
                                cancelDeleteRepeat()
                            }
                        }
                        pressedKey = hit; animateKeyToScale(hit, 0.85f)
                        isDissolvingTrail = false; dissolvingTrailPoints.clear(); dissolvingTrailTimestamps.clear()
                        lastScrollX = x; lastScrollY = y; gestureStartX = x; gestureStartY = y; gesturePathLength = 0f
                        lastGestureSampleUptimeMs = SystemClock.uptimeMillis()
                        gesturePoints.clear(); gestureTimestamps.clear(); gesturePoints.add(PointF(x, y)); gestureTimestamps.add(e.eventTime)
                        isGestureActive = false; isShiftGesture = false; livePredictedWord = ""; lastLiveGestureTime = 0L; isScrollingCursor = false; isSwipeDeletingWord = false; longPressTriggered = false; longPressStarted = false
                        if (showKeyPopup && hit.type == KeyboardLayoutEngine.KeyType.CHAR) { showKeyPreview(hit, pointerId) }
                        if (hit.alternatives.isNotEmpty()) handler.postDelayed(longPressRunnable, longPressTimeout)
                    } else {
                        animateKeyToScale(hit, 0.85f)
                        if (showKeyPopup && hit.type == KeyboardLayoutEngine.KeyType.CHAR) { showKeyPreview(hit, pointerId) }
                    }
                    if (hit.type == KeyboardLayoutEngine.KeyType.DELETE || hit.isHalfRight) {
                        listener?.onDelete()
                        if (isEnabled && visibility == VISIBLE && deletePressed) {
                            startDeleteRepeat()
                        }
                    }
                    invalidateDirtyRegion()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                // Purgar punteros huérfanos que ya no existan en el MotionEvent actual (p. ej. tras gestos de borde del sistema)
                if (activePointers.isNotEmpty()) {
                    var prunedAny = false
                    val it = activePointers.entries.iterator()
                    while (it.hasNext()) {
                        val (stalePid, staleKey) = it.next()
                        if (e.findPointerIndex(stalePid) < 0) {
                            it.remove()
                            initialPointerKeys.remove(stalePid)
                            pointerDownCoords.remove(stalePid)
                            keyPreviewManager.dismissPreviewForPointer(stalePid, immediate = true)
                            if (!isKeyHeldByAnyPointer(staleKey)) {
                                staleKey.isPressed = false
                                animateKeyToScale(staleKey, 1.0f)
                            }
                            if (stalePid == primaryPointerId) {
                                primaryPointerId = MotionEvent.INVALID_POINTER_ID
                                pressedKey = null
                                isScrollingCursor = false
                                animateSpaceSwipeIndicator(false)
                                val wasSwipeDeleting = isSwipeDeletingWord
                                isSwipeDeletingWord = false
                                if (wasSwipeDeleting) {
                                    listener?.onDeleteSwipeEnd()
                                }
                                cancelKeyLongPress()
                            }
                            prunedAny = true
                        }
                    }
                    if (prunedAny) {
                        updateGroupPressStates()
                        if (activePointers.values.none { it.type == KeyboardLayoutEngine.KeyType.DELETE || it.isHalfRight }) {
                            cancelDeleteRepeat()
                        }
                        invalidateDirtyRegion()
                    }
                }
                val isSingleTouch = e.pointerCount == 1 && activePointers.size <= 1
                val primaryIdx = if (primaryPointerId != MotionEvent.INVALID_POINTER_ID) e.findPointerIndex(primaryPointerId) else -1
                val canPrimaryStartGesture = gestureTypingEnabled && isSingleTouch &&
                    layoutMode == KeyboardLayoutEngine.LayoutMode.ALPHA &&
                    pressedKey?.type == KeyboardLayoutEngine.KeyType.CHAR &&
                    pressedKey?.value?.firstOrNull()?.isLetter() == true &&
                    !longPressStarted && !isScrollingCursor && !longPressTriggered
                if (primaryIdx >= 0) {
                    val primaryX = e.getX(primaryIdx)
                    val primaryY = e.getY(primaryIdx)
                    if (longPressPopupManager.isShowing) {
                        getLocationInWindow(windowLocScratch)
                        onLongPressDrag(windowLocScratch[0] + primaryX, windowLocScratch[1] + primaryY)
                    } else if (pressedKey?.type == KeyboardLayoutEngine.KeyType.SPACE) {
                        if (spacebarCursorControlEnabled) {
                            val stepPx = max(20f, 12f * resources.displayMetrics.density)
                            var deltaX = primaryX - lastScrollX
                            if (abs(deltaX) >= stepPx) {
                                if (!isScrollingCursor) {
                                    isScrollingCursor = true
                                    animateSpaceSwipeIndicator(true)
                                    cancelKeyLongPress()
                                }
                                var steps = 0
                                while (abs(deltaX) >= stepPx && steps < 6) {
                                    val dir = if (deltaX > 0f) 1 else -1
                                    listener?.onMoveCursor(dir)
                                    lastScrollX += dir * stepPx
                                    deltaX = primaryX - lastScrollX
                                    steps++
                                }
                                if (steps >= 6) {
                                    lastScrollX = primaryX
                                }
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
                            listener?.onDeleteSwipeStart()
                            listener?.onDeleteWord()
                        } else if (isSwipeDeletingWord) {
                            val stepDist = (pressedKey?.rx ?: 50f) * 1.25f
                            if (lastDeleteSwipeX - primaryX >= stepDist) {
                                lastDeleteSwipeX = primaryX
                                listener?.onDeleteWord()
                            } else if (primaryX - lastDeleteSwipeX >= stepDist) {
                                lastDeleteSwipeX = primaryX
                                listener?.onDeleteSwipeUndoStep()
                            }
                        }
                    } else if (pressedKey?.type == KeyboardLayoutEngine.KeyType.CHAR && !longPressStarted && !isScrollingCursor && !longPressTriggered) {
                        val deltaY = primaryY - lastScrollY
                        val deltaX = primaryX - gestureStartX
                        val totalDist = hypot(deltaX, primaryY - gestureStartY)
                        val gestureMinDist = (pressedKey?.rx ?: 50f) * 1.15f

                        if (canPrimaryStartGesture) {
                            // Capturar puntos históricos y actual desde el primer movimiento para no perder la curva inicial
                            val historySize = e.historySize
                            for (h in 0 until historySize) {
                                appendGestureSample(e.getHistoricalX(primaryIdx, h), e.getHistoricalY(primaryIdx, h), e.getHistoricalEventTime(h))
                            }
                            appendGestureSample(primaryX, primaryY, e.eventTime)
                        }

                        val isVerticalUpOnN = pressedKey?.value == "n" && nSwipeEnyeEnabled &&
                            deltaY < 0f && abs(deltaY) > 2.0f * abs(deltaX)

                        val nSwipeThresholdPx = -30f * resources.displayMetrics.density
                        if (pressedKey?.value == "n" && nSwipeEnyeEnabled && !isGestureActive && deltaY < nSwipeThresholdPx && abs(deltaY) > 2.0f * abs(deltaX)) {
                            val nKey = pressedKey
                            longPressTriggered = true
                            isGestureActive = false
                            gesturePathLength = 0f
                            gesturePoints.clear()
                            gestureTimestamps.clear()
                            cancelKeyLongPress()
                            hidePopup(immediate = true)
                            keyPreviewManager.dismissPreviewForPointer(primaryPointerId, immediate = true)
                            if (nKey != null && nKey.isPressed) {
                                nKey.isPressed = false
                                activeOverlayDirty = true
                                accumulateGroupDirtyRect(nKey, inflateForScale = isKeyBounceEffectivelyEnabled())
                                updateGroupPressStates()
                                animateKeyToScale(nKey, 1.0f)
                            }
                            triggerVibration(FeedbackManager.HapticType.LONG_PRESS)
                            triggerSound()
                            val charOut = if (shifted || capsLock) "Ñ" else "ñ"
                            if (nKey != null) listener?.onCharWithPoint(charOut, nKey.cx, nKey.cy)
                            listener?.onChar(charOut)
                            if (shifted && !capsLock) shifted = false
                            invalidateDirtyRegion()
                        } else if (!isGestureActive && !isVerticalUpOnN && canPrimaryStartGesture && (totalDist > gestureMinDist || gesturePathLength > gestureMinDist * 1.15f)) {
                            isGestureActive = true
                            isShiftGesture = shifted
                            cancelKeyLongPress()
                            hidePopup(immediate = true)
                            keyPreviewManager.dismissPreviewForPointer(primaryPointerId, immediate = true)
                            pressedKey?.let { initialKey ->
                                if (initialKey.isPressed) {
                                    initialKey.isPressed = false
                                    activeOverlayDirty = true
                                    accumulateGroupDirtyRect(initialKey, inflateForScale = isKeyBounceEffectivelyEnabled())
                                    updateGroupPressStates()
                                    animateKeyToScale(initialKey, 1.0f)
                                    clearPendingFlatRelease(initialKey)
                                }
                            }
                        }

                        if (isGestureActive && isSingleTouch) {
                            if (gesturePoints.size >= 3) {
                                val now = e.eventTime
                                if (lastLiveGestureTime == 0L || now - lastLiveGestureTime >= 65L) {
                                    lastLiveGestureTime = now
                                    listener?.onLiveGestureWithTimestamps(ArrayList(gesturePoints), ArrayList(gestureTimestamps))
                                }
                            }
                            postInvalidateOnAnimation()
                        }
                    }
                }
                for (i in 0 until e.pointerCount) {
                    val pid = e.getPointerId(i)
                    if (pid == primaryPointerId && (longPressStarted || isScrollingCursor || (pressedKey?.type == KeyboardLayoutEngine.KeyType.SPACE && spacebarCursorControlEnabled) || pressedKey?.type == KeyboardLayoutEngine.KeyType.DELETE || isSwipeDeletingWord || longPressTriggered || isGestureActive || canPrimaryStartGesture || (pressedKey?.value == "n" && nSwipeEnyeEnabled))) continue
                    val px = e.getX(i); val py = e.getY(i)
                    val oldHit = activePointers[pid]
                    val initialHit = initialPointerKeys[pid]
                    val startCoord = pointerDownCoords[pid]
                    val distFromStart = if (startCoord != null) hypot(px - startCoord.x, py - startCoord.y) else hypot(px - gestureStartX, py - gestureStartY)
                    val minMoveThreshold = (initialHit?.rx ?: 40f) * 0.85f
                    val newHit = if (distFromStart > minMoveThreshold) hitTest(px, py) else (oldHit ?: initialHit)
                    if (newHit !== oldHit && newHit != null) {
                        clearPendingFlatRelease(newHit)
                        activePointers[pid] = newHit; newHit.isPressed = true
                        activeOverlayDirty = true
                        accumulateGroupDirtyRect(newHit, inflateForScale = isKeyBounceEffectivelyEnabled())
                        pointerDownCoords[pid] = PointF(px, py)
                        if (oldHit != null && !isKeyHeldByAnyPointer(oldHit)) {
                            oldHit.isPressed = false
                            accumulateGroupDirtyRect(oldHit, inflateForScale = isKeyBounceEffectivelyEnabled())
                        }
                        updateGroupPressStates()
                        if (!isSameKeyGroup(oldHit, newHit)) {
                            if (oldHit != null && !isKeyOrGroupHeldByAnyPointer(oldHit)) {
                                animateKeyToScale(oldHit, 1.0f)
                                scheduleFlatRelease(oldHit)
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
                            } else {
                                keyPreviewManager.dismissPreviewForPointer(pid, immediate = false)
                            }
                        }
                        invalidateDirtyRegion()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val hit = activePointers.remove(pointerId) ?: initialPointerKeys[pointerId]
                val initialHit = initialPointerKeys.remove(pointerId)
                val downCoord = pointerDownCoords.remove(pointerId)
                val touchX = if (hit != null && hit !== initialHit) x else (downCoord?.x ?: x)
                val touchY = if (hit != null && hit !== initialHit) y else (downCoord?.y ?: y)
                val isPrimary = pointerId == primaryPointerId
                val wasGestureActive = isGestureActive

                if (hit != null) {
                    if (!isKeyHeldByAnyPointer(hit)) {
                        hit.isPressed = false
                    }
                    activeOverlayDirty = true
                    accumulateGroupDirtyRect(hit, inflateForScale = isKeyBounceEffectivelyEnabled())
                    updateGroupPressStates()
                    if (!isKeyOrGroupHeldByAnyPointer(hit)) {
                        animateKeyToScale(hit, 1.0f)
                        if (!(isPrimary && wasGestureActive)) {
                            scheduleFlatRelease(hit)
                        }
                    }
                    if (isPrimary) {
                        cancelKeyLongPress()
                        if (activePointers.values.none { it.type == KeyboardLayoutEngine.KeyType.DELETE || it.isHalfRight }) {
                            cancelDeleteRepeat()
                        }
                        if (isGestureActive) {
                            clearPendingFlatRelease(hit)
                            val density = resources.displayMetrics.density
                            appendGestureSample(x, y, e.eventTime, minDist = 1f * density)
                            val minCommitPath = (hit.rx * 1.35f).coerceAtLeast(24f * density)
                            if (gesturePoints.size >= 2 && gesturePathLength >= minCommitPath) {
                                listener?.onGestureWithTimestamps(ArrayList(gesturePoints), ArrayList(gestureTimestamps))
                                dissolvingTrailPoints.clear()
                                dissolvingTrailTimestamps.clear()
                                val tailStart = (gesturePoints.size - 64).coerceAtLeast(0)
                                for (idx in tailStart until gesturePoints.size) {
                                    dissolvingTrailPoints.add(gesturePoints[idx])
                                    if (idx < gestureTimestamps.size) {
                                        dissolvingTrailTimestamps.add(gestureTimestamps[idx])
                                    }
                                }
                                isDissolvingTrail = dissolvingTrailPoints.size >= 2
                                dissolveStartTime = SystemClock.uptimeMillis()
                                dissolveSnapshotEventTimeMs = gestureTimestamps.lastOrNull() ?: e.eventTime
                            } else {
                                fireKey(hit, touchX, touchY)
                            }
                            isGestureActive = false; isShiftGesture = false; livePredictedWord = ""; gesturePathLength = 0f; gesturePoints.clear(); gestureTimestamps.clear()
                        } else if (longPressPopupManager.isShowing) {
                            onLongPressRelease()
                        } else if (isScrollingCursor) {
                            isScrollingCursor = false
                            animateSpaceSwipeIndicator(false)
                            keyPreviewManager.dismissPreviewForPointer(pointerId, immediate = false)
                        } else if (isSwipeDeletingWord) {
                            isSwipeDeletingWord = false
                            listener?.onDeleteSwipeEnd()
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
                    longPressTriggered = false
                    longPressStarted = false
                    isScrollingCursor = false
                    animateSpaceSwipeIndicator(false)
                    isSwipeDeletingWord = false
                    isGestureActive = false
                    isShiftGesture = false
                    livePredictedWord = ""
                    gesturePathLength = 0f
                    gesturePoints.clear()
                    gestureTimestamps.clear()

                    val remainingEntry = if (action == MotionEvent.ACTION_POINTER_UP) activePointers.entries.firstOrNull() else null
                    if (remainingEntry != null) {
                        val nextPid = remainingEntry.key
                        val nextKey = remainingEntry.value
                        primaryPointerId = nextPid
                        pressedKey = nextKey
                        val nextIdx = e.findPointerIndex(nextPid)
                        val nextX = if (nextIdx >= 0) e.getX(nextIdx) else (pointerDownCoords[nextPid]?.x ?: nextKey.cx)
                        val nextY = if (nextIdx >= 0) e.getY(nextIdx) else (pointerDownCoords[nextPid]?.y ?: nextKey.cy)
                        lastScrollX = nextX
                        lastScrollY = nextY
                        gestureStartX = nextX
                        gestureStartY = nextY
                    } else {
                        primaryPointerId = MotionEvent.INVALID_POINTER_ID
                        pressedKey = null
                    }
                }
                if (action == MotionEvent.ACTION_UP || activePointers.isEmpty()) {
                    val leftover = activePointers.values.toList()
                    clearTransientTouchState(dismissPopups = false, clearFlatReleases = false)
                    for (remaining in leftover) {
                        remaining.isPressed = false
                        animateKeyToScale(remaining, 1.0f)
                        scheduleFlatRelease(remaining)
                    }
                }
                if (wasGestureActive) {
                    invalidate()
                } else {
                    invalidateDirtyRegion()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                val hadGesture = isGestureActive || isDissolvingTrail
                val wasSwipeDeleting = isSwipeDeletingWord
                for (i in keys.indices) {
                    val k = keys[i]
                    val wasActive = k.isPressed || k.currentScale != 1.0f || k.flatReleaseUntilUptimeMs != 0L
                    k.isPressed = false
                    if (wasActive) {
                        accumulateKeyDirtyRect(k, inflateForScale = true)
                        animateSingleKeyBounce(k, pressed = false)
                    }
                }
                if (animatingKeys.isNotEmpty()) scheduleSpringFrame()
                clearTransientTouchState(dismissPopups = true)
                if (wasSwipeDeleting) {
                    listener?.onDeleteSwipeEnd()
                }
                if (hadGesture) {
                    invalidate()
                } else {
                    invalidateDirtyRegion()
                }
            }
        }
        return true
    }

    private fun isSameKeyGroup(a: KeyboardLayoutEngine.Key?, b: KeyboardLayoutEngine.Key?): Boolean {
        if (a == null || b == null) return false
        if (a === b) return true
        if (a.type != b.type) return false
        return when (a.type) {
            KeyboardLayoutEngine.KeyType.SPACE -> isSameSpaceSide(a, b)
            KeyboardLayoutEngine.KeyType.SYMBOLS_TOGGLE -> isGroupedSymbolsToggle(a) && isGroupedSymbolsToggle(b)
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
        if (!isKeyBounceEffectivelyEnabled()) {
            KeyBouncePhysics.resetImmediate(key)
            removeIdentity(animatingKeys, key)
            activeOverlayDirty = true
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
        activeOverlayDirty = true
        accumulateKeyDirtyRect(key, inflateForScale = true)
    }

    private fun animateKeyToScale(key: KeyboardLayoutEngine.Key?, target: Float) {
        if (key == null) return
        val pressed = target < 0.99f
        forEachKeyInGroup(key) { animateSingleKeyBounce(it, pressed) }
        if (animatingKeys.isNotEmpty()) {
            scheduleSpringFrame()
        }
    }

    private fun updateGroupPressStates() {
        val midX = width * 0.5f
        var sp = false
        var spLeft = false
        var spRight = false
        var sh = false
        var symToggle = false
        var del = false
        var ent = false
        for (k in activePointers.values) {
            when (k.type) {
                KeyboardLayoutEngine.KeyType.SPACE -> {
                    sp = true
                    if (k.cx < midX) spLeft = true else spRight = true
                }
                KeyboardLayoutEngine.KeyType.SHIFT -> sh = true
                KeyboardLayoutEngine.KeyType.SYMBOLS_TOGGLE -> if (isGroupedSymbolsToggle(k)) symToggle = true
                KeyboardLayoutEngine.KeyType.DELETE -> del = true
                KeyboardLayoutEngine.KeyType.ENTER -> ent = true
                else -> {}
            }
        }
        spacePressed = sp
        spaceLeftPressed = spLeft
        spaceRightPressed = spRight
        shiftPressed = sh
        symbolsTogglePressed = symToggle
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
        return engine.findKeyAt(x, y, keys, if (isNGestureActive) keysToIgnoreDuringNGesture else null)
    }

    private fun fireKey(key: KeyboardLayoutEngine.Key, touchX: Float = key.cx, touchY: Float = key.cy) {
        listener?.onKeyClick(key)
        when (key.type) {
            KeyboardLayoutEngine.KeyType.LANGUAGE -> listener?.onSwitchLanguage()
            KeyboardLayoutEngine.KeyType.SHIFT -> {
                val n = SystemClock.uptimeMillis()
                if (capsLock) {
                    shifted = false
                    lastShiftClickTime = 0L
                } else if (n - lastShiftClickTime <= doubleClickThreshold) {
                    capsLock = true
                    shifted = true
                    lastShiftClickTime = n
                } else {
                    shifted = !shifted
                    lastShiftClickTime = n
                }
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
                if (layoutMode == KeyboardLayoutEngine.LayoutMode.ALPHA) listener?.onUpdateShiftState()
            }
            KeyboardLayoutEngine.KeyType.SYMBOLS_TOGGLE -> switchLayoutByValue(key.value)
            KeyboardLayoutEngine.KeyType.SYMBOL_PAGE -> {
                val pages = symbolPages.keys.toList()
                if (pages.isNotEmpty()) {
                    val i = pages.indexOf(symbolPage); symbolPage = pages[(i + 1) % pages.size]
                    listener?.onSymbolPageChange(symbolPage); buildLayout(width.toFloat()); invalidateKeysCache()
                }
            }
            KeyboardLayoutEngine.KeyType.FONT_PAGE -> { fontPage = (fontPage + 1) % fontPages.size.coerceAtLeast(1); buildLayout(width.toFloat()); invalidateKeysCache() }
            KeyboardLayoutEngine.KeyType.CHAR -> {
                val displayLocale = ThemeUtils.getCachedLocale(language.ifEmpty { "es" })
                val o = if (shifted && key.value.length == 1 && key.value[0].isLetter()) key.value.uppercase(displayLocale) else key.value
                listener?.onCharWithPoint(o, touchX, touchY)
                listener?.onChar(o)
                if (shifted && !capsLock) { shifted = false }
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
                if (deleteRepeatRunnable !== this || !isEnabled || visibility != VISIBLE || !deletePressed) {
                    cancelDeleteRepeat()
                    return
                }
                count++
                listener?.onDelete()
                if (deleteRepeatRunnable !== this || !isEnabled || visibility != VISIBLE || !deletePressed) {
                    cancelDeleteRepeat()
                    return
                }
                handler.postDelayed(this, if (count < 5) 80L else if (count < 15) 60L else 45L)
            }
        }
        deleteRepeatRunnable = runnable
        handler.postDelayed(runnable, 400L)
    }
    private fun cancelDeleteRepeat() { deleteRepeatRunnable?.let { handler.removeCallbacks(it) }; deleteRepeatRunnable = null }
    override fun performClick(): Boolean { super.performClick(); return true }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        if (accessibilityHelper.dispatchHoverEvent(event)) return true
        return super.dispatchHoverEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (accessibilityHelper.dispatchKeyEvent(event)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        accessibilityHelper.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
    }

    private fun describeKeyForAccessibility(key: KeyboardLayoutEngine.Key): String {
        val locale = language.ifEmpty { "es" }
        return when (key.type) {
            KeyboardLayoutEngine.KeyType.SPACE -> context.getKeyboardString(R.string.a11y_key_space, locale)
            KeyboardLayoutEngine.KeyType.DELETE -> context.getKeyboardString(R.string.a11y_key_delete, locale)
            KeyboardLayoutEngine.KeyType.SHIFT -> if (capsLock) {
                context.getKeyboardString(R.string.a11y_key_caps_lock, locale)
            } else {
                context.getKeyboardString(R.string.a11y_key_shift, locale)
            }
            KeyboardLayoutEngine.KeyType.ENTER -> context.getKeyboardString(R.string.a11y_key_enter, locale)
            KeyboardLayoutEngine.KeyType.TOGGLE -> if (layoutMode == KeyboardLayoutEngine.LayoutMode.ALPHA) {
                context.getKeyboardString(R.string.a11y_key_symbols, locale)
            } else {
                context.getKeyboardString(R.string.a11y_key_letters, locale)
            }
            KeyboardLayoutEngine.KeyType.SYMBOLS_TOGGLE,
            KeyboardLayoutEngine.KeyType.SYMBOL_PAGE,
            KeyboardLayoutEngine.KeyType.FONT_PAGE -> key.display.ifBlank {
                context.getKeyboardString(R.string.a11y_key_symbols, locale)
            }
            KeyboardLayoutEngine.KeyType.EMOJI -> context.getKeyboardString(R.string.a11y_key_emoji, locale)
            KeyboardLayoutEngine.KeyType.CLIPBOARD -> context.getKeyboardString(R.string.a11y_key_clipboard, locale)
            KeyboardLayoutEngine.KeyType.FUNCTIONS -> context.getKeyboardString(R.string.a11y_key_functions, locale)
            KeyboardLayoutEngine.KeyType.LANGUAGE -> context.getKeyboardString(R.string.a11y_key_language, locale)
            KeyboardLayoutEngine.KeyType.CHAR -> {
                val base = key.value.ifBlank { key.display }
                if (shifted && base.length == 1 && base[0].isLetter()) {
                    base.uppercase(ThemeUtils.getCachedLocale(locale))
                } else {
                    base
                }
            }
        }
    }

    private fun resolveAccessibilityRepresentativeIndex(key: KeyboardLayoutEngine.Key): Int {
        val group: List<KeyboardLayoutEngine.Key>? = when {
            key.isHalfLeft -> shiftKeys
            key.isHalfRight -> deleteKeys
            key.type == KeyboardLayoutEngine.KeyType.SPACE && !isSplitMode -> spaceKeys
            key.type == KeyboardLayoutEngine.KeyType.SHIFT -> shiftKeys
            key.type == KeyboardLayoutEngine.KeyType.DELETE -> deleteKeys
            key.type == KeyboardLayoutEngine.KeyType.ENTER -> enterKeys
            isGroupedSymbolsToggle(key) -> symbolsToggleKeys
            else -> null
        }
        val rep = group?.firstOrNull() ?: key
        return keys.indexOf(rep)
    }

    private inner class KeyboardAccessibilityHelper(host: KeyboardView) : ExploreByTouchHelper(host) {
        override fun getVirtualViewAt(x: Float, y: Float): Int {
            val hit = hitTest(x, y) ?: return INVALID_ID
            val index = resolveAccessibilityRepresentativeIndex(hit)
            return if (index >= 0) index else INVALID_ID
        }

        override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
            val added = HashSet<Int>(keys.size)
            for (i in keys.indices) {
                val key = keys[i]
                if (key.isHalfLeft || key.isHalfRight) continue
                val repIdx = resolveAccessibilityRepresentativeIndex(key)
                if (repIdx >= 0 && added.add(repIdx)) {
                    virtualViewIds.add(repIdx)
                }
            }
        }

        override fun onPopulateNodeForVirtualView(virtualViewId: Int, node: AccessibilityNodeInfoCompat) {
            val key = keys.getOrNull(virtualViewId)
            if (key == null) {
                node.contentDescription = ""
                node.setBoundsInParent(Rect(0, 0, 1, 1))
                return
            }
            var minL = Float.POSITIVE_INFINITY
            var minT = Float.POSITIVE_INFINITY
            var maxR = Float.NEGATIVE_INFINITY
            var maxB = Float.NEGATIVE_INFINITY
            forEachKeyInGroup(key) { part ->
                if (!isSplitMode || key.type != KeyboardLayoutEngine.KeyType.SPACE || (part.cx < width * 0.5f) == (key.cx < width * 0.5f)) {
                    minL = minOf(minL, part.cx - part.rx)
                    minT = minOf(minT, part.cy - part.ry)
                    maxR = maxOf(maxR, part.cx + part.rx)
                    maxB = maxOf(maxB, part.cy + part.ry)
                }
            }
            val left = minL.toInt().coerceAtLeast(0)
            val top = minT.toInt().coerceAtLeast(0)
            val right = maxR.toInt().coerceAtLeast(left + 1)
            val bottom = maxB.toInt().coerceAtLeast(top + 1)

            node.className = Button::class.java.name
            node.contentDescription = describeKeyForAccessibility(key)
            node.setBoundsInParent(Rect(left, top, right, bottom))
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
        }

        override fun onPerformActionForVirtualView(
            virtualViewId: Int,
            action: Int,
            arguments: Bundle?
        ): Boolean {
            if (action != AccessibilityNodeInfoCompat.ACTION_CLICK) return false
            val key = keys.getOrNull(virtualViewId) ?: return false
            if (key.type == KeyboardLayoutEngine.KeyType.DELETE || key.isHalfRight) {
                listener?.onDelete()
            } else {
                val soundType = when (key.type) {
                    KeyboardLayoutEngine.KeyType.SPACE -> KeyboardSoundSynthesizer.KeySoundType.SPACE
                    KeyboardLayoutEngine.KeyType.ENTER -> KeyboardSoundSynthesizer.KeySoundType.ENTER
                    else -> KeyboardSoundSynthesizer.KeySoundType.STANDARD
                }
                triggerVibration()
                triggerSound(soundType)
                fireKey(key)
            }
            sendEventForVirtualView(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED)
            return true
        }
    }

    init {
        ThemeUtils.getCachedPrefs()?.let { cached ->
            applyPrefs(cached)
        }
    }
}
