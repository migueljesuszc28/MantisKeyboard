package com.example.mantiskeyboard.ui.keyboard

import android.graphics.PointF
import android.graphics.Typeface
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.logic.managers.KeyboardSoundSynthesizer
import com.example.mantiskeyboard.ui.keyboard.panels.CredentialsPanel
import com.example.mantiskeyboard.ui.keyboard.panels.LanguagePanel
import com.example.mantiskeyboard.ui.keyboard.panels.TextEditPanel
import com.example.mantiskeyboard.service.KeyboardService
import com.example.mantiskeyboard.ui.keyboard.panels.CalculatorPanel
import com.example.mantiskeyboard.ui.keyboard.panels.ClipboardPanel
import com.example.mantiskeyboard.ui.keyboard.panels.EmojiPanel
import com.example.mantiskeyboard.ui.keyboard.panels.FunctionsPanel
import com.example.mantiskeyboard.ui.keyboard.components.KeyboardLayoutEngine
import com.example.mantiskeyboard.ui.keyboard.components.KeyboardView
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import com.example.mantiskeyboard.data.repository.ThemeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun KeyboardMainSection(
    viewModel: KeyboardViewModel,
    theme: KeyboardTheme,
    hasBackgroundImage: Boolean,
    mainSectionAlphaState: State<Float>? = null,
) {
    val currentView by viewModel.currentView.collectAsState()
    val isEmojiSearchActive by viewModel.isEmojiSearchActive.collectAsState()
    val isCredentialsSearchActive by viewModel.isCredentialsSearchActive.collectAsState()
    val editingClipboardItem by viewModel.editingClipboardItem.collectAsState()
    val isClipboardEditActive = currentView == "clipboard" && editingClipboardItem != null
    val isSearchActive = (currentView == "emoji" && isEmojiSearchActive) ||
        (currentView == "credentials" && isCredentialsSearchActive) ||
        isClipboardEditActive
    val inlinePanelHeight = if (isClipboardEditActive) 132.dp else 180.dp
    val animatedTopPaddingState = animateDpAsState(
        targetValue = if (isSearchActive) inlinePanelHeight else 0.dp,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "inline_panel_top_padding"
    )
    val currentLocale by viewModel.currentLocale.collectAsState()
    val isSplitMode by viewModel.isSplitMode.collectAsState()
    val keyboardVisible = currentView == "keyboard" || isSearchActive
    val currentKeyboardVisible = rememberUpdatedState(keyboardVisible)
    val shouldShowKeyboardView by remember(mainSectionAlphaState) {
        derivedStateOf {
            currentKeyboardVisible.value ||
                animatedTopPaddingState.value > 0.dp ||
                (mainSectionAlphaState?.value ?: 0f) > 0.01f
        }
    }

    val context = LocalContext.current
    val service = context as? KeyboardService
    val dataStore = ThemeUtils.getDataStore(context)
    
    val fontPathFlow = remember(dataStore) {
        dataStore.data.map { it[ThemeUtils.CUSTOM_FONT_PATH] ?: "system" }.distinctUntilChanged()
    }
    val fontPath by fontPathFlow.collectAsState("system")

    val layoutType by viewModel.layoutType.collectAsState()

    val numberRowModeFlow = remember(dataStore) {
        dataStore.data.map { ThemeUtils.getNumberRowMode(it) }.distinctUntilChanged()
    }
    val numberRowMode by numberRowModeFlow.collectAsState(ThemeUtils.DEFAULT_NUMBER_ROW_MODE)
    val isPasswordField by viewModel.isPasswordField.collectAsState()

    val showNumberRow = remember(numberRowMode, isPasswordField) {
        ThemeUtils.isNumberRowEffective(numberRowMode, isPasswordField)
    }

    val isResizeMode by viewModel.isResizeMode.collectAsState()
    val appliedResizeKeyboardHeight by viewModel.appliedResizeKeyboardHeight.collectAsState()
    val committedKeyboardHeight by viewModel.committedKeyboardHeight.collectAsState()

    val selectedTypeface by produceState(initialValue = Typeface.DEFAULT, key1 = fontPath) {
        value = when (fontPath) {
            "nunito" -> withContext(Dispatchers.IO) {
                ResourcesCompat.getFont(context, R.font.nunito) ?: Typeface.DEFAULT
            }
            "system" -> Typeface.DEFAULT
            else -> withContext(Dispatchers.IO) {
                try {
                    val file = File(fontPath)
                    if (file.exists() && file.length() > 0) {
                        Typeface.createFromFile(file) ?: Typeface.DEFAULT
                    } else {
                        Typeface.DEFAULT
                    }
                } catch (_: Exception) {
                    Typeface.DEFAULT
                }
            }
        }
    }

    val currentIsResizeMode by rememberUpdatedState(isResizeMode)
    val currentService by rememberUpdatedState(service)
    val currentViewModel by rememberUpdatedState(viewModel)

    val keyboardListener = remember {
        object : KeyboardView.Listener {
            override fun onChar(text: String) {
                if (!currentIsResizeMode && currentKeyboardVisible.value) currentViewModel.onCharTyped(text)
            }
            override fun onCharWithPoint(text: String, x: Float, y: Float) {
                if (!currentIsResizeMode && currentKeyboardVisible.value && !currentViewModel.isSearchModeActive()) {
                    currentService?.recordTouchPoint(text, x, y)
                }
            }
            override fun onDelete() {
                if (!currentIsResizeMode && currentKeyboardVisible.value) {
                    if (currentViewModel.isSearchModeActive()) {
                        currentService?.mKeyboardView?.triggerVibration(FeedbackManager.HapticType.DELETE)
                        currentService?.mKeyboardView?.triggerSound(KeyboardSoundSynthesizer.KeySoundType.DELETE)
                    }
                    currentViewModel.onDelete()
                }
            }
            override fun onDeleteWord() {
                if (!currentIsResizeMode && currentKeyboardVisible.value) {
                    if (currentViewModel.isSearchModeActive()) {
                        currentService?.mKeyboardView?.triggerVibration(FeedbackManager.HapticType.DELETE)
                        currentService?.mKeyboardView?.triggerSound(KeyboardSoundSynthesizer.KeySoundType.DELETE)
                    }
                    currentViewModel.onDeleteWord()
                }
            }
            override fun onDeleteSwipeStart() {
                if (!currentIsResizeMode && currentKeyboardVisible.value) currentViewModel.onDeleteSwipeStart()
            }
            override fun onDeleteSwipeUndoStep() {
                if (!currentIsResizeMode && currentKeyboardVisible.value) currentViewModel.onDeleteSwipeUndoStep()
            }
            override fun onDeleteSwipeEnd() {
                if (!currentIsResizeMode && currentKeyboardVisible.value) currentViewModel.onDeleteSwipeEnd()
            }
            override fun onEnter() {
                if (!currentIsResizeMode && currentKeyboardVisible.value) currentViewModel.onEnter()
            }
            override fun onLongPressSelect(char: String) {
                if (!currentIsResizeMode && currentKeyboardVisible.value) currentViewModel.onCharTyped(char)
            }
            override fun onSymbolPageChange(page: String) {}
            override fun onLayoutUpdated(keyCenters: Map<Char, PointF>) {
                currentService?.updateKeyCenters(keyCenters)
            }
            override fun onGesture(points: List<PointF>) {
                val kbView = currentService?.mKeyboardView ?: return
                if (!currentIsResizeMode && !currentViewModel.isSearchModeActive()) {
                    currentService?.handleGesture(points, kbView.allKeys, layoutGeneration = kbView.layoutGeneration)
                }
            }
            override fun onGestureWithTimestamps(points: List<PointF>, timestamps: List<Long>) {
                val kbView = currentService?.mKeyboardView ?: return
                if (!currentIsResizeMode && !currentViewModel.isSearchModeActive()) {
                    currentService?.handleGesture(points, kbView.allKeys, timestamps, kbView.layoutGeneration)
                }
            }
            override fun onLiveGesture(points: List<PointF>) {
                val kbView = currentService?.mKeyboardView ?: return
                if (!currentIsResizeMode && !currentViewModel.isSearchModeActive()) {
                    currentService?.handleLiveGesture(points, kbView.allKeys, layoutGeneration = kbView.layoutGeneration)
                }
            }
            override fun onLiveGestureWithTimestamps(points: List<PointF>, timestamps: List<Long>) {
                val kbView = currentService?.mKeyboardView ?: return
                if (!currentIsResizeMode && !currentViewModel.isSearchModeActive()) {
                    currentService?.handleLiveGesture(points, kbView.allKeys, timestamps, kbView.layoutGeneration)
                }
            }
            override fun onKeyClick(key: KeyboardLayoutEngine.Key) {
                if (currentIsResizeMode) return
                when (key.type) {
                    KeyboardLayoutEngine.KeyType.EMOJI -> currentViewModel.setCurrentView("emoji")
                    KeyboardLayoutEngine.KeyType.CLIPBOARD -> currentViewModel.setCurrentView("clipboard")
                    KeyboardLayoutEngine.KeyType.FUNCTIONS -> currentViewModel.setCurrentView("functions")
                    KeyboardLayoutEngine.KeyType.TOGGLE -> currentService?.symbolsTypedCount = 0
                    else -> {}
                }
            }
            override fun isPasswordField(): Boolean = currentService?.isCurrentFieldPassword ?: false
            override fun onMoveCursor(direction: Int) {
                currentService?.moveCursor(direction)
            }
            override fun onSwitchLanguage() {
                currentService?.switchToNextLanguage()
            }
            override fun onShowLanguagePicker() {
                currentService?.showLanguagePicker()
            }
            override fun onUpdateShiftState() {
                currentService?.updateShiftState()
            }
        }
    }

    AndroidView(
        factory = { ctx ->
            KeyboardView(ctx).apply {
                this.sharedTypeface = selectedTypeface
                this.symbolPages = service?.symbolPages ?: emptyMap()
                this.fontPages = service?.fontPages ?: emptyList()
                this.longPressAlternatives = service?.longPressAlternatives ?: emptyMap()
                this.language = currentLocale
                this.layoutType = layoutType
                this.showNumberRow = showNumberRow
                this.isSplitMode = isSplitMode
                service?.mKeyboardView = this
                this.drawBackground = !hasBackgroundImage
                this.listener = keyboardListener
            }
        },
        update = { view ->
            if (service != null && service.mKeyboardView !== view) {
                service.mKeyboardView = view
            }
            view.isResizeMode = isResizeMode
            view.hasPendingCommittedHeight = committedKeyboardHeight != null
            view.sharedTypeface = selectedTypeface
            view.drawBackground = !hasBackgroundImage
            view.keyboardTheme = theme
            view.language = currentLocale
            view.layoutType = layoutType
            view.showNumberRow = showNumberRow
            view.isSplitMode = isSplitMode
            val overrideHeight = if (isResizeMode) appliedResizeKeyboardHeight else committedKeyboardHeight
            if (overrideHeight != null) {
                view.setCustomKeyboardHeight(overrideHeight)
            }
            val isKeyboardInteractive = keyboardVisible && !isResizeMode
            if (view.isEnabled && !isKeyboardInteractive) {
                view.clearTransientTouchState(dismissPopups = true)
            }
            view.isEnabled = isKeyboardInteractive
            view.visibility = if (shouldShowKeyboardView) View.VISIBLE else View.INVISIBLE

            view.fontPages = service?.fontPages ?: emptyList()

            if (isClipboardEditActive) {
                view.setImeAction(EditorInfo.IME_ACTION_NONE)
                view.isMultiLine = true
            } else {
                service?.currentInputEditorInfo?.let { info ->
                    val effectiveAction = service.getEffectiveImeAction(info)
                    val inputType = info.inputType
                    val classMask = inputType and InputType.TYPE_MASK_CLASS

                    val isTextClass = classMask == InputType.TYPE_CLASS_TEXT
                    val hasMultiLineFlag = (inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
                    val isMultiLine = isTextClass && hasMultiLineFlag && (effectiveAction == EditorInfo.IME_ACTION_NONE || effectiveAction == EditorInfo.IME_ACTION_UNSPECIFIED)

                    view.setImeAction(effectiveAction)
                    view.isMultiLine = isMultiLine
                }
            }

            view.listener = keyboardListener
        },
        onRelease = { view ->
            view.clearTransientTouchState(dismissPopups = true)
            view.listener = null
            if (service?.mKeyboardView === view) {
                service.mKeyboardView = null
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val topPx = animatedTopPaddingState.value.roundToPx().coerceAtLeast(0)
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height + topPx) {
                    placeable.place(0, topPx)
                }
            }
    )
}

@Composable
fun BoxScope.PanelsSection(
    viewModel: KeyboardViewModel,
    theme: KeyboardTheme,
    bottomOffset: Int = 0,
    navBarBottomDp: Int = 0,
    animateKeyboardPanelSwitch: Boolean = false,
    isInlineSlot: Boolean = false
) {
    val currentView by viewModel.currentView.collectAsState()
    val isEmojiSearchActive by viewModel.isEmojiSearchActive.collectAsState()
    val isCredentialsSearchActive by viewModel.isCredentialsSearchActive.collectAsState()
    val editingClipboardItem by viewModel.editingClipboardItem.collectAsState()
    val isClipboardEditActive = currentView == "clipboard" && editingClipboardItem != null
    val isSearchActive = (currentView == "emoji" && isEmojiSearchActive) ||
        (currentView == "credentials" && isCredentialsSearchActive) ||
        isClipboardEditActive
    val targetInlineHeight = if (isClipboardEditActive || currentView == "clipboard") 132.dp else 226.dp
    val animatedInlineHeightState = animateDpAsState(
        targetValue = targetInlineHeight,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "inline_panel_height"
    )
    val context = LocalContext.current

    val panelModifier = if (isSearchActive || isInlineSlot) {
        Modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val h = animatedInlineHeightState.value.roundToPx().coerceAtLeast(0)
                val placeable = measurable.measure(
                    constraints.copy(minHeight = h, maxHeight = h)
                )
                layout(placeable.width, h) {
                    placeable.place(0, 0)
                }
            }
    } else {
        Modifier.matchParentSize()
    }

    AnimatedContent(
        targetState = currentView,
        transitionSpec = {
            val switchingBetweenPanels = initialState != "keyboard" && targetState != "keyboard"
            if (switchingBetweenPanels) {
                val panelDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
                (slideInHorizontally(
                    initialOffsetX = { it / 7 },
                    animationSpec = tween(durationMillis = 175, easing = panelDecelerate)
                ) + fadeIn(tween(125, easing = LinearOutSlowInEasing))).togetherWith(
                    slideOutHorizontally(
                        targetOffsetX = { -it / 9 },
                        animationSpec = tween(durationMillis = 135, easing = FastOutLinearInEasing)
                    ) + fadeOut(tween(110, easing = FastOutLinearInEasing))
                )
            } else if (!animateKeyboardPanelSwitch) {
                EnterTransition.None.togetherWith(ExitTransition.None)
            } else {
                val expressiveFloatSpring = spring<Float>(dampingRatio = 0.82f, stiffness = 460f)
                val expressiveIntOffsetSpring = spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.82f, stiffness = 460f)
                if (targetState != "keyboard") {
                    (slideInVertically(
                        initialOffsetY = { (it * 0.15f).toInt() },
                        animationSpec = expressiveIntOffsetSpring
                    ) + fadeIn(animationSpec = expressiveFloatSpring)).togetherWith(
                        fadeOut(animationSpec = tween(160)) + slideOutVertically(
                            targetOffsetY = { (it * 0.15f).toInt() },
                            animationSpec = expressiveIntOffsetSpring
                        )
                    )
                } else {
                    (fadeIn(animationSpec = expressiveFloatSpring)).togetherWith(
                        slideOutVertically(
                            targetOffsetY = { (it * 0.15f).toInt() },
                            animationSpec = expressiveIntOffsetSpring
                        ) + fadeOut(animationSpec = expressiveFloatSpring)
                    )
                }
            }
        },
        label = "panel_animation",
        modifier = panelModifier
    ) { view ->
        when (view) {
            "emoji" -> EmojiPanel(
                onEmojiSelected = { char -> viewModel.onEmojiSelected(char) }, 
                onBack = { viewModel.setCurrentView("keyboard") }, 
                theme = theme, 
                viewModel = viewModel, 
                bottomOffset = bottomOffset,
                navBarBottomDp = navBarBottomDp,
                isInlineSlot = isInlineSlot
            )
            "clipboard" -> {
                val clipboardHistory by viewModel.clipboardHistory.collectAsState()
                ClipboardPanel(
                    history = clipboardHistory,
                    onItemSelected = { item -> viewModel.onClipboardItemClick(item) },
                    onLongPress = { item -> viewModel.setClipboardItemWithOptions(item) },
                    onLongPressWithAnchor = { item, anchor -> viewModel.setClipboardItemWithOptions(item, anchor) },
                    onBack = { viewModel.setCurrentView("keyboard") },
                    theme = theme,
                    viewModel = viewModel,
                    bottomOffset = bottomOffset,
                    navBarBottomDp = navBarBottomDp,
                    isInlineSlot = isInlineSlot
                )
            }
            "functions" -> FunctionsPanel(
                onBack = { viewModel.setCurrentView("keyboard") },
                onSettings = { viewModel.onSettingsClick() },
                theme = theme,
                viewModel = viewModel,
                bottomOffset = bottomOffset,
                navBarBottomDp = navBarBottomDp
            )
            "credentials" -> {
                val credentials by viewModel.credentials.collectAsState()
                LaunchedEffect(Unit) {
                    if (credentials.isEmpty()) {
                        viewModel.loadCredentials(context)
                    }
                }
                CredentialsPanel(
                    credentials = credentials,
                    onInsertText = { text ->
                        FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                        viewModel.onActionRequested?.invoke(KeyboardViewModel.Action.InsertText(text))
                    },
                    onBack = { viewModel.setCurrentView("keyboard") },
                    theme = theme,
                    viewModel = viewModel,
                    bottomOffset = bottomOffset,
                    navBarBottomDp = navBarBottomDp,
                    isInlineSlot = isInlineSlot
                )
            }
            "languages" -> LanguagePanel(
                onBack = { viewModel.setCurrentView("keyboard") },
                theme = theme,
                viewModel = viewModel,
                bottomOffset = bottomOffset,
                navBarBottomDp = navBarBottomDp
            )
            "text_edit" -> TextEditPanel(
                onBack = { viewModel.setCurrentView("keyboard") },
                theme = theme,
                viewModel = viewModel,
                bottomOffset = bottomOffset,
                navBarBottomDp = navBarBottomDp
            )
            "calculator" -> CalculatorPanel(
                onInsertText = { text ->
                    viewModel.onActionRequested?.invoke(KeyboardViewModel.Action.InsertText(text))
                },
                onBack = { viewModel.setCurrentView("keyboard") },
                theme = theme,
                viewModel = viewModel,
                bottomOffset = bottomOffset,
                navBarBottomDp = navBarBottomDp
            )
            else -> Box(modifier = Modifier.fillMaxSize())
        }
    }
}
