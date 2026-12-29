package com.example.mantiskeyboard.ui.keyboard

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.SurfaceControl
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.inline.InlineContentView
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.example.mantiskeyboard.ui.keyboard.components.LocalKeyboardLocale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.isEmpty
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.model.QuickActionIcon
import com.example.mantiskeyboard.data.model.QuickActionIconView
import com.example.mantiskeyboard.data.model.execute
import com.example.mantiskeyboard.data.model.resolveVisuals
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardString
import com.example.mantiskeyboard.logic.managers.ClipboardItem
import com.example.mantiskeyboard.logic.managers.VoiceRecognitionHelper
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.service.KeyboardService
import com.example.mantiskeyboard.ui.component.InteractiveHighlight
import com.example.mantiskeyboard.ui.component.LiquidGlassSurfaceBox
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.example.mantiskeyboard.ui.component.liquidGlassSurface
import com.example.mantiskeyboard.ui.component.rememberAdaptiveGlassContentColor
import com.example.mantiskeyboard.ui.component.rememberInteractiveLayerBlock
import com.example.mantiskeyboard.ui.keyboard.components.ClipboardEditBar
import com.example.mantiskeyboard.ui.keyboard.components.LocalKeyBounceEnabled
import com.example.mantiskeyboard.ui.keyboard.components.PanelHeader
import com.example.mantiskeyboard.ui.keyboard.components.bounceClick
import com.example.mantiskeyboard.ui.keyboard.components.keyboardGlassBehindColor
import com.example.mantiskeyboard.ui.keyboard.components.keyboardGlassButtonFallbackColor
import com.example.mantiskeyboard.ui.keyboard.components.keyboardStringResource
import com.example.mantiskeyboard.ui.keyboard.components.rememberKeyBorderStroke
import com.example.mantiskeyboard.ui.keyboard.panels.rememberClipboardThumbnailBitmap
import com.example.mantiskeyboard.ui.settings.PermissionActivity
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import kotlinx.coroutines.flow.MutableStateFlow

private val EmptyVoiceBoolFlow = MutableStateFlow(false)
private val EmptyVoiceStringFlow = MutableStateFlow("")

@Composable
fun SuggestionsBarSection(viewModel: KeyboardViewModel, theme: KeyboardTheme) {
    val currentView by viewModel.currentView.collectAsState()
    val context = LocalContext.current
    val service = context as? KeyboardService
    val isCredentialsSearchActive by viewModel.isCredentialsSearchActive.collectAsState()
    val editingClipboardItem by viewModel.editingClipboardItem.collectAsState()
    val isClipboardEditActive = editingClipboardItem != null

    val barMode = when {
        currentView == "keyboard" -> SuggestionsBarMode.KEYBOARD
        currentView == "clipboard" && isClipboardEditActive -> SuggestionsBarMode.CLIPBOARD_EDIT
        currentView != "keyboard" && currentView != "emoji" && currentView != "calculator" && !(currentView == "credentials" && isCredentialsSearchActive) -> SuggestionsBarMode.PANEL_HEADER
        else -> SuggestionsBarMode.NONE
    }

    Box(modifier = Modifier.fillMaxWidth().height(46.dp)) {
        AnimatedContent(
            targetState = barMode to currentView,
            contentKey = { (mode, view) -> if (mode == SuggestionsBarMode.PANEL_HEADER) "header_$view" else mode.name },
            transitionSpec = {
                val initialMode = initialState.first
                val targetMode = targetState.first
                val isInlineMode = { m: SuggestionsBarMode -> m == SuggestionsBarMode.CLIPBOARD_EDIT }
                val isOverlayBar = { m: SuggestionsBarMode ->
                    m == SuggestionsBarMode.NONE || m == SuggestionsBarMode.PANEL_HEADER
                }
                val exitingInlineToFullPanel = isInlineMode(initialMode) && isOverlayBar(targetMode)
                val enteringInlineFromFullPanel = isOverlayBar(initialMode) && isInlineMode(targetMode)
                val offsetSpring = spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.86f, stiffness = 560f)
                when {
                    exitingInlineToFullPanel -> {
                        // La capa de panel completo ya cubre la barra; evitamos slide vertical o mostrar PanelHeader fantasma
                        EnterTransition.None.togetherWith(fadeOut(tween(110)))
                    }
                    enteringInlineFromFullPanel -> {
                        fadeIn(tween(140, easing = FastOutSlowInEasing)).togetherWith(ExitTransition.None)
                    }
                    isInlineMode(targetMode) -> {
                        (fadeIn(tween(170, easing = FastOutSlowInEasing)) + slideInVertically(
                            initialOffsetY = { -it / 4 },
                            animationSpec = offsetSpring
                        )).togetherWith(
                            fadeOut(tween(110)) + slideOutVertically(
                                targetOffsetY = { it / 5 },
                                animationSpec = tween(110)
                            )
                        )
                    }
                    else -> {
                        (fadeIn(tween(170, easing = FastOutSlowInEasing)) + slideInVertically(
                            initialOffsetY = { it / 5 },
                            animationSpec = offsetSpring
                        )).togetherWith(
                            fadeOut(tween(110)) + slideOutVertically(
                                targetOffsetY = { -it / 5 },
                                animationSpec = tween(110)
                            )
                        )
                    }
                }.using(SizeTransform(clip = false))
            },
            label = "suggestions_bar_mode_transition"
        ) { (mode, view) ->
            when (mode) {
                SuggestionsBarMode.KEYBOARD -> {
                    val glassConfig = LocalGlassEffectConfig.current
                    val isGlassTheme = theme.id == "glass"
                    val isDark = Color(theme.keyTextColor).luminance() > 0.5f
                    val preferredIconTint = if (isGlassTheme) {
                        if (isDark) Color.White else Color(0xFF1C1C1E)
                    } else {
                        Color(theme.keyboardIconTint)
                    }
                    val behindColor = remember(theme) { keyboardGlassBehindColor(theme) }
                    val sideIconTint = rememberAdaptiveGlassContentColor(
                        preferredContentColor = preferredIconTint,
                        tintColor = glassConfig.surfaceTintColor,
                        config = glassConfig,
                        behindColor = behindColor
                    )

                    val isIncognitoMode by viewModel.isIncognitoMode.collectAsState()

                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Botón Izquierdo: Funciones (o indicador rápido de Incógnito al lado)
                        LiquidGlassSurfaceBox(
                            onClick = {
                                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                viewModel.setCurrentView("functions")
                            },
                            modifier = Modifier.size(38.dp),
                            config = glassConfig,
                            shape = CircleShape,
                            highlightAlpha = 0.3f,
                            pressScaleDp = 3.5.dp,
                            fallbackColor = keyboardGlassButtonFallbackColor(theme, glassConfig),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Extension,
                                contentDescription = keyboardStringResource(R.string.panel_title_functions),
                                tint = sideIconTint,
                                modifier = Modifier.size(21.dp)
                            )
                        }

                        if (isIncognitoMode) {
                            Spacer(modifier = Modifier.width(4.dp))
                            LiquidGlassSurfaceBox(
                                onClick = {
                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                    viewModel.toggleIncognitoMode()
                                },
                                modifier = Modifier.size(34.dp),
                                config = glassConfig,
                                shape = CircleShape,
                                highlightAlpha = 0.3f,
                                pressScaleDp = 3.dp,
                                fallbackColor = Color(theme.individualKeyColors["ENTER"] ?: theme.keyBackgroundSpecialColor)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.VisibilityOff,
                                    contentDescription = keyboardStringResource(R.string.incognito_active_desc),
                                    tint = sideIconTint,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        // Sección Central: colecta suggestions/clipboard/shortcuts/voz de forma aislada
                        SuggestionsBarCenterContent(
                            viewModel = viewModel,
                            theme = theme,
                            service = service,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .padding(horizontal = 4.dp)
                                .clipToBounds()
                        )

                        // Botón Derecho: Llave/Autofill cuando hay sugerencias de Autofill, o Dictado por voz
                        SuggestionsBarRightActionButton(
                            viewModel = viewModel,
                            theme = theme,
                            service = service,
                            glassConfig = glassConfig,
                            sideIconTint = sideIconTint
                        )
                    }
                }
                SuggestionsBarMode.CLIPBOARD_EDIT -> {
                    SuggestionsBarClipboardEditSlot(
                        viewModel = viewModel,
                        theme = theme
                    )
                }
                SuggestionsBarMode.PANEL_HEADER -> {
                    val title = when (view) {
                        "clipboard" -> keyboardStringResource(R.string.panel_title_clipboard)
                        "functions" -> keyboardStringResource(R.string.panel_title_functions)
                        "credentials" -> keyboardStringResource(R.string.panel_title_credentials)
                        "languages" -> keyboardStringResource(R.string.panel_title_languages)
                        "text_edit" -> keyboardStringResource(R.string.panel_title_text_edit)
                        else -> view
                    }
                    PanelHeader(
                        title = title,
                        theme = theme,
                        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp),
                        onBack = { viewModel.setCurrentView("keyboard") }
                    )
                }
                SuggestionsBarMode.NONE -> {
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun SuggestionsBarClipboardEditSlot(
    viewModel: KeyboardViewModel,
    theme: KeyboardTheme
) {
    val clipboardEditText by viewModel.clipboardEditText.collectAsState()
    ClipboardEditBar(
        viewModel = viewModel,
        theme = theme,
        canSave = clipboardEditText.isNotBlank(),
        canClear = clipboardEditText.isNotEmpty(),
        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp)
    )
}

@Composable
private fun SuggestionsBarCenterContent(
    viewModel: KeyboardViewModel,
    theme: KeyboardTheme,
    service: KeyboardService?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val suggestions by viewModel.suggestions.collectAsState()
    val isListeningFlow = remember(service) { service?.voiceRecognitionHelper?.isListening ?: EmptyVoiceBoolFlow }
    val isListening by isListeningFlow.collectAsState()
    val undoDeletedText by viewModel.undoDeletedText.collectAsState()
    val inlineSuggestionViews by viewModel.inlineSuggestionViews.collectAsState()

    val isResizeMode by viewModel.isResizeMode.collectAsState()
    val learnedWordToDelete by viewModel.learnedWordToDelete.collectAsState()
    val hasBlockingOverlay = isResizeMode || learnedWordToDelete != null

    val showAutofillInline = !isListening && !hasBlockingOverlay && inlineSuggestionViews.isNotEmpty()
    val bounceEnabled = LocalKeyBounceEnabled.current
    var cachedAutofillViews by remember { mutableStateOf<List<View>>(emptyList()) }
    if (showAutofillInline && cachedAutofillViews != inlineSuggestionViews) {
        cachedAutofillViews = inlineSuggestionViews
    }
    val autofillProgress = remember { Animatable(if (showAutofillInline) 1f else 0f) }

    LaunchedEffect(showAutofillInline) {
        val target = if (showAutofillInline) 1f else 0f
        try {
            if (!ValueAnimator.areAnimatorsEnabled()) {
                autofillProgress.snapTo(target)
            } else if (autofillProgress.value != target) {
                autofillProgress.animateTo(
                    targetValue = target,
                    animationSpec = tween(
                        durationMillis = if (showAutofillInline) 180 else 140,
                        easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                    )
                )
            }
        } finally {
            if (!showAutofillInline) {
                cachedAutofillViews = emptyList()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            cachedAutofillViews = emptyList()
        }
    }

    val latestShowAutofill by rememberUpdatedState(showAutofillInline)
    val latestCachedAutofill by rememberUpdatedState(cachedAutofillViews)
    val showNormalCenter by remember {
        derivedStateOf { autofillProgress.value < 0.999f }
    }
    val keepAutofillMounted by remember {
        derivedStateOf {
            latestShowAutofill || (autofillProgress.value > 0.001f && latestCachedAutofill.isNotEmpty())
        }
    }

    val animatedCenterMode = when {
        isListening -> SuggestionsCenterMode.VOICE
        !undoDeletedText.isNullOrEmpty() -> SuggestionsCenterMode.UNDO_DELETE
        suggestions.firstOrNull()?.startsWith("CLIPBOARD:") == true -> SuggestionsCenterMode.CLIPBOARD_CHIP
        suggestions.isNotEmpty() -> SuggestionsCenterMode.CANDIDATES
        else -> SuggestionsCenterMode.SHORTCUTS
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        if (showNormalCenter) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = autofillProgress.value
                        alpha = (1f - p).coerceIn(0f, 1f)
                        translationY = -p * size.height * 0.85f
                    },
                contentAlignment = Alignment.Center
            ) {
                AnimatedContent(
                targetState = animatedCenterMode,
                transitionSpec = {
                    val fluidEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                    val slideDurationMs = 180
                    val slideSpec = tween<androidx.compose.ui.unit.IntOffset>(
                        durationMillis = slideDurationMs,
                        easing = fluidEasing
                    )
                    val fadeInSpec = tween<Float>(
                        durationMillis = 160,
                        easing = fluidEasing
                    )
                    val fadeOutSpec = tween<Float>(
                        durationMillis = 130,
                        easing = fluidEasing
                    )

                    when {
                        initialState == SuggestionsCenterMode.VOICE || targetState == SuggestionsCenterMode.VOICE -> {
                            (fadeIn(fadeInSpec) + slideInVertically(
                                initialOffsetY = { it / 2 },
                                animationSpec = slideSpec
                            )).togetherWith(
                                fadeOut(fadeOutSpec) + slideOutVertically(
                                    targetOffsetY = { -it / 2 },
                                    animationSpec = slideSpec
                                )
                            ).using(null)
                        }
                        targetState == SuggestionsCenterMode.CANDIDATES ||
                            (initialState == SuggestionsCenterMode.SHORTCUTS && targetState == SuggestionsCenterMode.CLIPBOARD_CHIP) -> {
                            // Al empezar a escribir o aparecer un chip: desliza suavemente hacia arriba sin solapar cápsulas
                            (slideInVertically(
                                initialOffsetY = { it },
                                animationSpec = slideSpec
                            ) + fadeIn(fadeInSpec)).togetherWith(
                                slideOutVertically(
                                    targetOffsetY = { -it },
                                    animationSpec = slideSpec
                                ) + fadeOut(fadeOutSpec)
                            ).using(null)
                        }
                        else -> {
                            // Al volver a los accesos rápidos: desliza suavemente hacia abajo en sentido inverso
                            (slideInVertically(
                                initialOffsetY = { -it },
                                animationSpec = slideSpec
                            ) + fadeIn(fadeInSpec)).togetherWith(
                                slideOutVertically(
                                    targetOffsetY = { it },
                                    animationSpec = slideSpec
                                ) + fadeOut(fadeOutSpec)
                            ).using(null)
                        }
                    }
                },
                label = "suggestions_center_mode"
            ) { activeCenterMode ->
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    when (activeCenterMode) {
                        SuggestionsCenterMode.VOICE -> {
                            SuggestionsBarVoiceCenter(
                                service = service,
                                theme = theme
                            )
                        }
                        SuggestionsCenterMode.UNDO_DELETE -> {
                            val preview = undoDeletedText.orEmpty().trim().replace('\n', ' ')
                            val undoLabel = keyboardStringResource(R.string.undo_delete_action)
                            val chipText = if (preview.isNotEmpty()) "$undoLabel: \"$preview\"" else undoLabel
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                UndoDeletedChip(
                                    text = chipText,
                                    theme = theme,
                                    modifier = Modifier.weight(2.4f)
                                ) {
                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                    viewModel.restoreUndoDeletedText()
                                }
                                DismissClipboardCapsule(
                                    theme = theme,
                                    contentDescription = keyboardStringResource(R.string.dismiss_clipboard_suggestion),
                                    modifier = Modifier.weight(0.6f)
                                ) {
                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                    viewModel.clearUndoDeletedText()
                                }
                            }
                        }
                        SuggestionsCenterMode.CLIPBOARD_CHIP -> {
                            SuggestionsBarClipboardCenter(
                                firstSuggestion = suggestions.firstOrNull().orEmpty(),
                                viewModel = viewModel,
                                theme = theme
                            )
                        }
                        SuggestionsCenterMode.CANDIDATES -> {
                            val centerCandidate = suggestions.getOrNull(0)
                            val leftCandidate = suggestions.getOrNull(1)
                            val rightCandidate = suggestions.getOrNull(2)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                GboardCapsule(
                                    text = leftCandidate,
                                    isCenterPrimary = false,
                                    theme = theme,
                                    modifier = Modifier.weight(1f),
                                    onLongClick = {
                                        if (leftCandidate != null && service?.isLearnedWord(leftCandidate) == true) {
                                            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                            viewModel.setLearnedWordToDelete(leftCandidate)
                                        }
                                    }
                                ) {
                                    if (leftCandidate != null) {
                                        FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                        viewModel.onSuggestionClick(leftCandidate, isLiteralFallback = true)
                                    }
                                }

                                GboardCapsule(
                                    text = centerCandidate,
                                    isCenterPrimary = true,
                                    theme = theme,
                                    modifier = Modifier.weight(1f),
                                    onLongClick = {
                                        if (centerCandidate != null && service?.isLearnedWord(centerCandidate) == true) {
                                            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                            viewModel.setLearnedWordToDelete(centerCandidate)
                                        }
                                    }
                                ) {
                                    if (centerCandidate != null) {
                                        FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                        viewModel.onSuggestionClick(centerCandidate, isLiteralFallback = false)
                                    }
                                }

                                GboardCapsule(
                                    text = rightCandidate,
                                    isCenterPrimary = false,
                                    theme = theme,
                                    modifier = Modifier.weight(1f),
                                    onLongClick = {
                                        if (rightCandidate != null && service?.isLearnedWord(rightCandidate) == true) {
                                            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                            viewModel.setLearnedWordToDelete(rightCandidate)
                                        }
                                    }
                                ) {
                                    if (rightCandidate != null) {
                                        FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                        viewModel.onSuggestionClick(rightCandidate, isLiteralFallback = false)
                                    }
                                }
                            }
                        }
                        SuggestionsCenterMode.SHORTCUTS -> {
                            SuggestionsBarShortcutsCenter(
                                viewModel = viewModel,
                                theme = theme
                            )
                        }
                    }
            }
        }
            }
        }
        if (keepAutofillMounted) {
            // Fuera de AnimatedContent para evitar el crash de Compose
            // ("LayoutNode should be attached to an owner") al desmontar AndroidView/SurfaceView.
            AutofillInlineSuggestionsStrip(
                views = if (showAutofillInline) inlineSuggestionViews else cachedAutofillViews,
                theme = theme,
                bounceEnabled = bounceEnabled,
                transitionProgress = { autofillProgress.value },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
            )
        }
    }
}

@Composable
private fun SuggestionsBarVoiceCenter(
    service: KeyboardService?,
    theme: KeyboardTheme
) {
    val partialVoiceResultFlow = remember(service) { service?.voiceRecognitionHelper?.partialResult ?: EmptyVoiceStringFlow }
    val partialVoiceResult by partialVoiceResultFlow.collectAsState()
    val displayVoiceText = partialVoiceResult.ifEmpty {
        keyboardStringResource(R.string.voice_listening)
    }
    Box(
        modifier = Modifier.fillMaxWidth().height(34.dp),
        contentAlignment = Alignment.Center
    ) {
        Crossfade(
            targetState = displayVoiceText,
            animationSpec = tween(120),
            label = "voice_partial_crossfade"
        ) { voiceText ->
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = voiceText,
                    color = Color(theme.keyboardIconTint),
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SuggestionsBarClipboardCenter(
    firstSuggestion: String,
    viewModel: KeyboardViewModel,
    theme: KeyboardTheme
) {
    val context = LocalContext.current
    val clipboardHistory by viewModel.clipboardHistory.collectAsState()
    val clipPayload = firstSuggestion.removePrefix("CLIPBOARD:")
    val clipTimestamp = clipPayload.substringBefore("#").toLongOrNull()
    val clipDisplayText = if (clipTimestamp != null) clipPayload.substringAfter("#") else clipPayload

    val targetClipItem = if (clipTimestamp != null) {
        clipboardHistory.find { it.timestamp == clipTimestamp } ?: clipboardHistory.firstOrNull()
    } else {
        clipboardHistory.firstOrNull()
    }

    val itemToUse = targetClipItem ?: ClipboardItem(text = clipDisplayText)
    val displayContent = clipDisplayText.replace('\n', ' ').replace('\r', ' ')
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ClipboardSuggestionChip(
            clipText = displayContent,
            theme = theme,
            modifier = Modifier.weight(2f),
            isImage = itemToUse.isImage,
            imageUri = itemToUse.imageUri
        ) {
            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
            viewModel.onClipboardItemClick(itemToUse)
        }

        DismissClipboardCapsule(
            theme = theme,
            contentDescription = keyboardStringResource(R.string.dismiss_clipboard_suggestion),
            modifier = Modifier.weight(1f)
        ) {
            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
            viewModel.dismissClipboardSuggestion(itemToUse)
        }
    }
}

@Composable
private fun SuggestionsBarShortcutsCenter(
    viewModel: KeyboardViewModel,
    theme: KeyboardTheme
) {
    val context = LocalContext.current
    val currentLocale by viewModel.currentLocale.collectAsState()
    val barQuickActions by viewModel.barQuickActions.collectAsState()
    val isFloatingMode by viewModel.isFloatingMode.collectAsState()
    val isSplitMode by viewModel.isSplitMode.collectAsState()
    val oneHandedMode by viewModel.oneHandedMode.collectAsState()
    val isOneHandedMode = oneHandedMode != com.example.mantiskeyboard.data.repository.ThemeUtils.ONE_HANDED_OFF
    val isIncognitoMode by viewModel.isIncognitoMode.collectAsState()
    val layoutType by viewModel.layoutType.collectAsState()
    val isQwerty = layoutType == "qwerty"

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        barQuickActions.forEach { actionId ->
            key(actionId.key) {
                val visuals = actionId.resolveVisuals(
                    currentLocale = currentLocale,
                    isQwerty = isQwerty,
                    isFloatingMode = isFloatingMode,
                    isSplitMode = isSplitMode,
                    isOneHandedMode = isOneHandedMode,
                    isIncognitoMode = isIncognitoMode
                )
                ShortcutIconCapsule(
                    icon = visuals.icon,
                    contentDescription = visuals.label,
                    theme = theme,
                    modifier = Modifier.weight(1f)
                ) {
                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                    actionId.execute(context, viewModel)
                }
            }
        }
    }
}

@Composable
private fun SuggestionsBarRightActionButton(
    viewModel: KeyboardViewModel,
    theme: KeyboardTheme,
    service: KeyboardService?,
    glassConfig: com.example.mantiskeyboard.ui.component.GlassEffectConfig,
    sideIconTint: Color
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val bounceEnabled = LocalKeyBounceEnabled.current
    val inlineSuggestionViews by viewModel.inlineSuggestionViews.collectAsState()
    val pinnedInlineView by viewModel.pinnedInlineSuggestionView.collectAsState()
    val isListeningFlow = remember(service) { service?.voiceRecognitionHelper?.isListening ?: EmptyVoiceBoolFlow }
    val isListening by isListeningFlow.collectAsState()

    val isResizeMode by viewModel.isResizeMode.collectAsState()
    val learnedWordToDelete by viewModel.learnedWordToDelete.collectAsState()
    val hasBlockingOverlay = isResizeMode || learnedWordToDelete != null

    val fallbackColor = keyboardGlassButtonFallbackColor(theme, glassConfig)
    val showPinnedAutofill = !isListening && !hasBlockingOverlay && pinnedInlineView != null
    val showFallbackKey = !isListening && !hasBlockingOverlay && pinnedInlineView == null && inlineSuggestionViews.isNotEmpty()

    var cachedPinnedView by remember { mutableStateOf<View?>(null) }
    if (showPinnedAutofill && cachedPinnedView !== pinnedInlineView) {
        cachedPinnedView = pinnedInlineView
    }
    val pinnedProgress = remember { Animatable(if (showPinnedAutofill) 1f else 0f) }

    LaunchedEffect(showPinnedAutofill) {
        val target = if (showPinnedAutofill) 1f else 0f
        try {
            if (!ValueAnimator.areAnimatorsEnabled()) {
                pinnedProgress.snapTo(target)
            } else if (pinnedProgress.value != target) {
                pinnedProgress.animateTo(
                    targetValue = target,
                    animationSpec = tween(
                        durationMillis = if (showPinnedAutofill) 160 else 120,
                        easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                    )
                )
            }
        } finally {
            if (!showPinnedAutofill) {
                cachedPinnedView = null
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            cachedPinnedView = null
        }
    }

    val latestShowPinned by rememberUpdatedState(showPinnedAutofill)
    val latestCachedPinned by rememberUpdatedState(cachedPinnedView)
    val showNonPinnedLayer by remember {
        derivedStateOf { pinnedProgress.value < 0.999f }
    }
    val keepPinnedMounted by remember {
        derivedStateOf {
            latestShowPinned || (pinnedProgress.value > 0.001f && latestCachedPinned != null)
        }
    }

    Box(
        modifier = Modifier.size(38.dp),
        contentAlignment = Alignment.Center
    ) {
        if (showNonPinnedLayer) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val inv = (1f - pinnedProgress.value).coerceIn(0f, 1f)
                        alpha = inv
                        val s = 0.78f + 0.22f * inv
                        scaleX = s
                        scaleY = s
                    },
                contentAlignment = Alignment.Center
            ) {
                AnimatedContent(
                    targetState = showFallbackKey,
                    transitionSpec = {
                        (scaleIn(initialScale = 0.78f, animationSpec = tween(150, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))) +
                            fadeIn(tween(150)))
                            .togetherWith(
                                scaleOut(targetScale = 0.78f, animationSpec = tween(110)) +
                                    fadeOut(tween(110))
                            )
                    },
                    label = "right_action_key_or_voice"
                ) { isKeyMode ->
                    if (isKeyMode) {
                        // Si Autofill muestra cápsulas sin icono fijado propio, reemplazar micrófono por botón de llave (Credenciales)
                        LiquidGlassSurfaceBox(
                            onClick = {
                                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                viewModel.setCurrentView("credentials")
                            },
                            modifier = Modifier.size(38.dp),
                            config = glassConfig,
                            shape = CircleShape,
                            highlightAlpha = 0.3f,
                            pressScaleDp = 3.5.dp,
                            fallbackColor = fallbackColor,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Key,
                                contentDescription = keyboardStringResource(R.string.panel_title_credentials),
                                tint = sideIconTint,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    } else {
                        SuggestionsBarVoiceButton(
                            viewModel = viewModel,
                            theme = theme,
                            service = service,
                            glassConfig = glassConfig,
                            sideIconTint = sideIconTint
                        )
                    }
                }
            }
        }

        if (keepPinnedMounted) {
            val activePinned = if (showPinnedAutofill) pinnedInlineView else cachedPinnedView
            if (activePinned != null) {
                // Acción fijada del proveedor de Autofill (ej. llave de Google Password Manager)
                // alojada en el botón circular Liquid Glass derecho (fuera de AnimatedContent),
                // con el mismo InteractiveHighlight (brillo + expansión de presión) que LiquidGlassSurfaceBox.
                var hostRef by remember { mutableStateOf<AutofillPinnedButtonHost?>(null) }
                val pinnedHighlight = remember(coroutineScope) {
                    InteractiveHighlight(
                        animationScope = coroutineScope,
                        sheenAlpha = 0.10f,
                        spotAlpha = 0.22f,
                    )
                }
                val pinnedInteractiveLayerBlock = rememberInteractiveLayerBlock(
                    interactiveHighlight = pinnedHighlight,
                    pressScaleDp = 3.5.dp,
                )

                LaunchedEffect(hostRef, bounceEnabled) {
                    val host = hostRef ?: return@LaunchedEffect
                    snapshotFlow {
                        (pinnedProgress.value.toRawBits().toLong() shl 32) or
                            (pinnedHighlight.pressProgress.toRawBits().toLong() and 0xFFFFFFFFL)
                    }.collect { packed ->
                        val progress = Float.fromBits((packed ushr 32).toInt())
                        val pressProgress = Float.fromBits((packed and 0xFFFFFFFFL).toInt())
                        val pressScale = if (bounceEnabled) 1f + (3.5f / 38f) * pressProgress else 1f
                        host.setVisualState(progress = progress, tapScale = pressScale)
                    }
                }

                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .graphicsLayer {
                            val p = pinnedProgress.value.coerceIn(0f, 1f)
                            val s = 0.78f + 0.22f * p
                            alpha = p
                            scaleX = s
                            scaleY = s
                        }
                        .liquidGlassSurface(
                            config = glassConfig,
                            shape = CircleShape,
                            highlightAlpha = 0.3f,
                            layerBlock = if (bounceEnabled) pinnedInteractiveLayerBlock else null,
                            fallbackColor = fallbackColor,
                        )
                        .then(pinnedHighlight.gestureModifier),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .clip(CircleShape)
                            .then(pinnedHighlight.modifier)
                    )
                    AndroidView(
                        modifier = Modifier.size(34.dp),
                        factory = { ctx ->
                            AutofillPinnedButtonHost(ctx).also {
                                val initialPressScale = if (bounceEnabled) {
                                    1f + (3.5f / 38f) * pinnedHighlight.pressProgress
                                } else {
                                    1f
                                }
                                it.setVisualState(
                                    progress = pinnedProgress.value,
                                    tapScale = initialPressScale
                                )
                                hostRef = it
                            }
                        },
                        update = { host ->
                            host.bindPinnedView(
                                pinned = activePinned,
                                onTap = {
                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                    if (ValueAnimator.areAnimatorsEnabled()) {
                                        pinnedHighlight.triggerTapPulse()
                                    }
                                }
                            )
                        },
                        onRelease = { host ->
                            host.release()
                            if (hostRef === host) hostRef = null
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SuggestionsBarVoiceButton(
    viewModel: KeyboardViewModel,
    theme: KeyboardTheme,
    service: KeyboardService?,
    glassConfig: com.example.mantiskeyboard.ui.component.GlassEffectConfig,
    sideIconTint: Color
) {
    val context = LocalContext.current
    val isListeningFlow = remember(service) { service?.voiceRecognitionHelper?.isListening ?: EmptyVoiceBoolFlow }
    val isListening by isListeningFlow.collectAsState()

    val voicePulseScaleState: State<Float>? = if (isListening) {
        val pulseTransition = rememberInfiniteTransition(label = "voice_mic_pulse")
        pulseTransition.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.16f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 650, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "voice_mic_pulse_scale"
        )
    } else {
        null
    }
    val voiceIconTint by animateColorAsState(
        targetValue = if (isListening) Color(0xFFFF3B30) else sideIconTint,
        animationSpec = tween(180),
        label = "voice_icon_tint"
    )
    LiquidGlassSurfaceBox(
        onClick = {
            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
            if (isListening) {
                service?.voiceRecognitionHelper?.stopListening()
            } else {
                val permission = Manifest.permission.RECORD_AUDIO
                val granted = ContextCompat.checkSelfPermission(
                    context, permission
                ) == PackageManager.PERMISSION_GRANTED

                if (granted) {
                    service?.voiceRecognitionHelper?.startListening(
                        listener = object : VoiceRecognitionHelper.VoiceResultListener {
                            override fun onVoiceResult(text: String) {
                                viewModel.onCharTyped("$text ")
                            }
                            override fun onVoiceError(error: Int) {}
                        },
                        languageTag = viewModel.currentLocale.value
                    )
                } else {
                    val intent = Intent(context, PermissionActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        putExtra("request_permission", permission)
                    }
                    context.startActivity(intent)
                }
            }
        },
        modifier = Modifier
            .size(38.dp)
            .graphicsLayer {
                val s = voicePulseScaleState?.value ?: 1.0f
                scaleX = s
                scaleY = s
            },
        config = glassConfig,
        shape = CircleShape,
        highlightAlpha = 0.3f,
        pressScaleDp = 3.5.dp,
        fallbackColor = keyboardGlassButtonFallbackColor(theme, glassConfig),
    ) {
        AnimatedContent(
            targetState = isListening,
            transitionSpec = {
                (scaleIn(initialScale = 0.78f, animationSpec = tween(140)) + fadeIn(tween(140)))
                    .togetherWith(scaleOut(targetScale = 0.78f, animationSpec = tween(100)) + fadeOut(tween(100)))
            },
            label = "voice_mic_icon"
        ) { listening ->
            Icon(
                imageVector = if (listening) Icons.Default.Done else Icons.Default.Mic,
                contentDescription = keyboardStringResource(R.string.voice_dictation),
                tint = voiceIconTint,
                modifier = Modifier.size(21.dp)
            )
        }
    }
}

private enum class SuggestionsBarMode {
    KEYBOARD,
    CLIPBOARD_EDIT,
    PANEL_HEADER,
    NONE
}

private enum class SuggestionsCenterMode {
    VOICE,
    UNDO_DELETE,
    CLIPBOARD_CHIP,
    CANDIDATES,
    SHORTCUTS
}

/**
 * Contenedor nativo con recorte hardware en SurfaceFlinger (`AutofillInlineClipView`) y
 * `HorizontalScrollView` para los chips de Android Autofill (`InlineContentView`).
 * - Reparenta cada `InlineContentView` como hijo del `SurfaceControl` transparente del contenedor
 *   (mecanismo oficial de AOSP `InlineContentView.mOnReparentListener`) para que SurfaceFlinger
 *   recorte todos los chips a los bordes exactos de la franja central a 60/120 Hz sin desbordarse
 *   sobre Funciones, el botón `×` ni el micrófono, y con cero transacciones por frame al hacer scroll.
 * - Reutiliza los `InlineContentView` ya adjuntos sin desconectarlos al actualizar tema o llegadas
 *   progresivas.
 * - Dibuja cada cápsula con el mismo fondo, radio (`18dp`) y borde que [ClipboardSuggestionChip] y
 *   [GboardCapsule].
 */
@Composable
private fun AutofillInlineSuggestionsStrip(
    views: List<View>,
    theme: KeyboardTheme,
    bounceEnabled: Boolean,
    transitionProgress: () -> Float,
    modifier: Modifier = Modifier,
) {
    val isM3Dynamic = theme.id == "m3_dynamic"
    val baseColor = if (isM3Dynamic) Color(theme.keyBackgroundSpecialColor) else Color(theme.keyBackgroundColor)
    val chipBgColor = if (baseColor.alpha == 0f || baseColor == Color.Transparent) {
        Color.Transparent
    } else {
        baseColor.copy(alpha = (baseColor.alpha * theme.keysOpacity * 0.95f).coerceIn(0f, 1f))
    }
    val chipBgArgb = chipBgColor.toArgb()

    val strokeColor = Color(theme.keyStrokeColor)
    val hasBorder = strokeColor != Color.Transparent && strokeColor.alpha > 0f && theme.keyStrokeWidth > 0f
    val strokeColorArgb = strokeColor.toArgb()
    val strokeWidthDp = if (hasBorder) maxOf(1f, theme.keyStrokeWidth) else 0f

    var clipViewRef by remember { mutableStateOf<AutofillInlineClipView?>(null) }

    LaunchedEffect(clipViewRef) {
        val view = clipViewRef ?: return@LaunchedEffect
        snapshotFlow { transitionProgress() }.collect { progress ->
            view.setTransitionProgress(progress)
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            AutofillInlineClipView(ctx).also {
                it.setTransitionProgress(transitionProgress())
                clipViewRef = it
            }
        },
        update = { clipView ->
            clipView.bindSuggestions(
                views = views,
                chipBgArgb = chipBgArgb,
                strokeColorArgb = strokeColorArgb,
                strokeWidthDp = strokeWidthDp,
                bounceEnabled = bounceEnabled,
            )
        },
        onRelease = { clipView ->
            clipView.releaseAll()
            if (clipViewRef === clipView) clipViewRef = null
        }
    )
}

/**
 * Contenedor para la acción fijada del proveedor de Autofill (ej. botón llave) que sincroniza
 * alfa hardware en SurfaceFlinger, escala de entrada/salida y rebote háptico al tocar.
 */
private class AutofillPinnedButtonHost(context: Context) : FrameLayout(context) {

    private var currentPinned: View? = null
    private var currentProgress: Float = 1f
    private var currentTapScale: Float = 1f
    private var lastAppliedAlpha: Float = -1f

    init {
        layoutParams = LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.MATCH_PARENT
        )
        clipChildren = false
        clipToPadding = false
    }

    fun bindPinnedView(pinned: View, onTap: () -> Unit) {
        pinned.setOnClickListener { onTap() }
        if (currentPinned === pinned && childCount == 1 && getChildAt(0) === pinned) {
            applyVisualsToPinned(pinned)
            return
        }
        detachCurrentPinned()
        currentPinned = pinned
        lastAppliedAlpha = -1f
        (pinned.parent as? ViewGroup)?.removeView(pinned)
        val density = resources.displayMetrics.density
        val maxDimPx = (34f * density).toInt().coerceAtLeast(1)
        val w = (pinned.layoutParams?.width?.takeIf { it > 0 } ?: maxDimPx).coerceAtMost(maxDimPx)
        val h = (pinned.layoutParams?.height?.takeIf { it > 0 } ?: maxDimPx).coerceAtMost(maxDimPx)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && pinned is InlineContentView) {
            pinned.setSurfaceControlCallback(object : InlineContentView.SurfaceControlCallback {
                override fun onCreated(surfaceControl: SurfaceControl) {
                    lastAppliedAlpha = -1f
                    applySurfaceAlpha(pinned, currentProgress, force = true)
                }

                override fun onDestroyed(surfaceControl: SurfaceControl) {
                    lastAppliedAlpha = -1f
                }
            })
        }
        addView(pinned, LayoutParams(w, h, Gravity.CENTER))
        applyVisualsToPinned(pinned)
    }

    fun setVisualState(progress: Float, tapScale: Float) {
        currentProgress = progress.coerceIn(0f, 1f)
        currentTapScale = tapScale
        currentPinned?.let { applyVisualsToPinned(it) }
    }

    private fun applyVisualsToPinned(pinned: View) {
        val combinedScale = (0.78f + 0.22f * currentProgress) * currentTapScale
        if (pinned.width > 0 && pinned.height > 0) {
            pinned.pivotX = pinned.width * 0.5f
            pinned.pivotY = pinned.height * 0.5f
        }
        pinned.scaleX = combinedScale
        pinned.scaleY = combinedScale
        applySurfaceAlpha(pinned, currentProgress)
    }

    private fun applySurfaceAlpha(view: View, alpha: Float, force: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || view !is InlineContentView) return
        val clamped = alpha.coerceIn(0f, 1f)
        if (!force && kotlin.math.abs(clamped - lastAppliedAlpha) < 0.002f) return
        val sc: SurfaceControl? = view.surfaceControl
        if (sc == null || !sc.isValid) return
        try {
            SurfaceControl.Transaction().use { tx ->
                tx.setAlpha(sc, clamped)
                tx.apply()
            }
            lastAppliedAlpha = clamped
        } catch (_: Throwable) {
        }
    }

    private fun detachCurrentPinned() {
        val old = currentPinned ?: return
        old.setOnClickListener(null)
        old.scaleX = 1f
        old.scaleY = 1f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && old is InlineContentView) {
            old.setSurfaceControlCallback(null)
            applySurfaceAlpha(old, 1f, force = true)
        }
        removeAllViews()
        currentPinned = null
        lastAppliedAlpha = -1f
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        lastAppliedAlpha = -1f
    }

    fun release() {
        detachCurrentPinned()
    }
}

/**
 * Vista de recorte hardware basada en el patrón oficial de AOSP `InlineContentClipView`.
 * Aloja un `SurfaceView` transparente (`ZOrderOnTop = true`) con el tamaño exacto del viewport
 * visible y reparenta el `SurfaceControl` de cada [InlineContentView] bajo él para que
 * SurfaceFlinger aplique un crop hardware exacto en ambos bordes (izquierdo y derecho),
 * además de animar aparición/desaparición hardware (deslizamiento + opacidad en SurfaceFlinger),
 * entrada individual por cápsula y rebote táctil + vibración al pulsar.
 */
private class AutofillInlineClipView(context: Context) : FrameLayout(context) {

    private val fluidInterpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
    private val pressInterpolator = DecelerateInterpolator()
    private val reboundInterpolator = OvershootInterpolator(1.8f)

    private var transitionProgress: Float = 1f
    private var bounceEnabled: Boolean = true
    private var lastAppliedClipAlpha: Float = -1f
    private val lastInlineAlphas = java.util.IdentityHashMap<View, Float>()
    private val activeAnimators = HashMap<View, Animator>()

    private val clipSurfaceView = SurfaceView(context).apply {
        setZOrderOnTop(true)
        holder.setFormat(PixelFormat.TRANSPARENT)
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    }

    private val container = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
        layoutParams = LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.MATCH_PARENT,
            Gravity.CENTER_VERTICAL
        )
    }

    private val scrollView = HorizontalScrollView(context).apply {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        clipChildren = true
        clipToPadding = true
        isFillViewport = false
        addView(container)
    }

    private val surfaceHolderCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            clearClipSurfaceTransparent(holder)
            lastAppliedClipAlpha = -1f
            applyClipSurfaceState(clipSurfaceView.width, clipSurfaceView.height, transitionProgress)
            reparentAllInlineViews()
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            clearClipSurfaceTransparent(holder)
            lastAppliedClipAlpha = -1f
            applyClipSurfaceState(width, height, transitionProgress)
            reparentAllInlineViews()
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            lastAppliedClipAlpha = -1f
            unparentAllInlineViews()
        }
    }

    init {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        clipChildren = true
        clipToPadding = true
        addView(clipSurfaceView)
        addView(scrollView)

        clipSurfaceView.holder.addCallback(surfaceHolderCallback)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelAllAnimators()
    }

    private fun cancelAllAnimators() {
        for (animator in activeAnimators.values.toList()) {
            animator.cancel()
        }
        activeAnimators.clear()
    }

    fun setTransitionProgress(progress: Float) {
        val p = progress.coerceIn(0f, 1f)
        transitionProgress = p
        val slideOffsetPx = 18f * resources.displayMetrics.density
        container.alpha = p
        container.translationY = (1f - p) * slideOffsetPx
        applyClipSurfaceAlpha(p)
    }

    private fun clearClipSurfaceTransparent(holder: SurfaceHolder) {
        try {
            val canvas = holder.lockCanvas() ?: return
            try {
                canvas.drawColor(android.graphics.Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
        } catch (_: Throwable) {
        }
    }

    private fun applyClipSurfaceState(width: Int, height: Int, alpha: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val bgSc: SurfaceControl? = clipSurfaceView.surfaceControl
        if (bgSc == null || !bgSc.isValid) return
        try {
            SurfaceControl.Transaction().use { tx ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && width > 0 && height > 0) {
                    tx.setCrop(bgSc, Rect(0, 0, width, height))
                }
                tx.setAlpha(bgSc, alpha.coerceIn(0f, 1f))
                tx.apply()
            }
        } catch (_: Throwable) {
        }
    }

    private fun applyClipSurfaceAlpha(alpha: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val clamped = alpha.coerceIn(0f, 1f)
        if (kotlin.math.abs(clamped - lastAppliedClipAlpha) < 0.002f) return
        val bgSc: SurfaceControl? = clipSurfaceView.surfaceControl
        if (bgSc == null || !bgSc.isValid) return
        try {
            SurfaceControl.Transaction().use { tx ->
                tx.setAlpha(bgSc, clamped)
                tx.apply()
            }
            lastAppliedClipAlpha = clamped
        } catch (_: Throwable) {
        }
    }

    private fun applyInlineAlpha(inlineView: View, alpha: Float, force: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || inlineView !is InlineContentView) return
        val clamped = alpha.coerceIn(0f, 1f)
        val prev = lastInlineAlphas[inlineView]
        if (!force && prev != null && kotlin.math.abs(clamped - prev) < 0.002f) return
        val childSc: SurfaceControl? = inlineView.surfaceControl
        if (childSc == null || !childSc.isValid) return
        try {
            SurfaceControl.Transaction().use { tx ->
                tx.setAlpha(childSc, clamped)
                tx.apply()
            }
            lastInlineAlphas[inlineView] = clamped
        } catch (_: Throwable) {
        }
    }

    private fun setChipScale(wrapper: View, inlineView: View, scale: Float) {
        if (wrapper.width > 0 && wrapper.height > 0) {
            wrapper.pivotX = wrapper.width * 0.5f
            wrapper.pivotY = wrapper.height * 0.5f
        }
        wrapper.scaleX = scale
        wrapper.scaleY = scale
        if (inlineView.width > 0 && inlineView.height > 0) {
            inlineView.pivotX = inlineView.width * 0.5f
            inlineView.pivotY = inlineView.height * 0.5f
        }
        inlineView.scaleX = scale
        inlineView.scaleY = scale
    }

    private fun cancelChipAnimator(wrapper: View) {
        activeAnimators.remove(wrapper)?.cancel()
    }

    private fun startChipEnterAnimation(wrapper: FrameLayout, inlineView: View, index: Int) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            wrapper.alpha = 1f
            setChipScale(wrapper, inlineView, 1f)
            applyInlineAlpha(inlineView, 1f)
            return
        }
        cancelChipAnimator(wrapper)
        wrapper.alpha = 0f
        setChipScale(wrapper, inlineView, 0.92f)
        applyInlineAlpha(inlineView, 0f)

        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 130L
            startDelay = index.coerceAtMost(3) * 24L
            interpolator = fluidInterpolator
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                wrapper.alpha = t
                setChipScale(wrapper, inlineView, 0.92f + 0.08f * t)
                applyInlineAlpha(inlineView, t)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (activeAnimators[wrapper] === animation) {
                        activeAnimators.remove(wrapper)
                        wrapper.alpha = 1f
                        setChipScale(wrapper, inlineView, 1f)
                        applyInlineAlpha(inlineView, 1f)
                    }
                }
            })
        }
        activeAnimators[wrapper] = animator
        animator.start()
    }

    private fun playChipTapBounce(wrapper: FrameLayout, inlineView: View) {
        cancelChipAnimator(wrapper)
        wrapper.alpha = 1f
        applyInlineAlpha(inlineView, 1f)

        if (!ValueAnimator.areAnimatorsEnabled()) return

        if (!bounceEnabled) {
            val alphaPulse = ValueAnimator.ofFloat(0.62f, 1f).apply {
                duration = 120L
                interpolator = fluidInterpolator
                addUpdateListener { anim ->
                    wrapper.alpha = anim.animatedValue as Float
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (activeAnimators[wrapper] === animation) {
                            activeAnimators.remove(wrapper)
                            wrapper.alpha = 1f
                        }
                    }
                })
            }
            activeAnimators[wrapper] = alphaPulse
            alphaPulse.start()
            return
        }

        // Compresión inmediata (0 lag) + rebote con ligero sobreimpulso igual que GboardCapsule/bounceClick
        setChipScale(wrapper, inlineView, 0.92f)
        val pressAnim = ValueAnimator.ofFloat(0.92f, 0.87f).apply {
            duration = 50L
            interpolator = pressInterpolator
            addUpdateListener { anim ->
                setChipScale(wrapper, inlineView, anim.animatedValue as Float)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled || activeAnimators[wrapper] !== animation) return
                    val reboundAnim = ValueAnimator.ofFloat(0.87f, 1.0f).apply {
                        duration = 155L
                        interpolator = reboundInterpolator
                        addUpdateListener { anim ->
                            setChipScale(wrapper, inlineView, anim.animatedValue as Float)
                        }
                        addListener(object : AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: Animator) {
                                if (activeAnimators[wrapper] === animation) {
                                    activeAnimators.remove(wrapper)
                                    setChipScale(wrapper, inlineView, 1.0f)
                                }
                            }
                        })
                    }
                    activeAnimators[wrapper] = reboundAnim
                    reboundAnim.start()
                }
            })
        }
        activeAnimators[wrapper] = pressAnim
        pressAnim.start()
    }

    private fun reparentInlineView(inlineView: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || inlineView !is InlineContentView) return
        val bgSc: SurfaceControl? = clipSurfaceView.surfaceControl
        val childSc: SurfaceControl? = inlineView.surfaceControl
        if (bgSc == null || !bgSc.isValid || childSc == null || !childSc.isValid) return
        try {
            SurfaceControl.Transaction().use { tx ->
                tx.reparent(childSc, bgSc)
                tx.setLayer(childSc, 1)
                tx.apply()
            }
            inlineView.invalidate()
        } catch (_: Throwable) {
        }
    }

    private fun unparentInlineView(inlineView: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || inlineView !is InlineContentView) return
        val childSc: SurfaceControl? = inlineView.surfaceControl
        if (childSc == null || !childSc.isValid) return
        try {
            SurfaceControl.Transaction().use { tx ->
                tx.reparent(childSc, null)
                tx.apply()
            }
        } catch (_: Throwable) {
        }
    }

    private fun unparentAllInlineViews() {
        for (i in 0 until container.childCount) {
            val wrapper = container.getChildAt(i) as? FrameLayout ?: continue
            if (wrapper.isEmpty()) continue
            unparentInlineView(wrapper.getChildAt(0))
        }
    }

    private fun reparentAllInlineViews() {
        for (i in 0 until container.childCount) {
            val wrapper = container.getChildAt(i) as? FrameLayout ?: continue
            if (wrapper.isEmpty()) continue
            reparentInlineView(wrapper.getChildAt(0))
        }
    }

    fun bindSuggestions(
        views: List<View>,
        chipBgArgb: Int,
        strokeColorArgb: Int,
        strokeWidthDp: Float,
        bounceEnabled: Boolean,
    ) {
        this.bounceEnabled = bounceEnabled
        val density = resources.displayMetrics.density
        val chipHeightPx = (34f * density).toInt().coerceAtLeast(1)
        val cornerRadiusPx = 18f * density
        val gapPx = (6f * density).toInt()
        val strokePx = if (strokeWidthDp > 0f) (strokeWidthDp * density).toInt().coerceAtLeast(1) else 0

        fun applyChipDrawable(wrapper: FrameLayout) {
            val drawable = (wrapper.background as? GradientDrawable) ?: GradientDrawable().also {
                it.shape = GradientDrawable.RECTANGLE
                wrapper.background = it
            }
            drawable.cornerRadius = cornerRadiusPx
            drawable.setColor(chipBgArgb)
            if (strokePx > 0) {
                drawable.setStroke(strokePx, strokeColorArgb)
            } else {
                drawable.setStroke(0, android.graphics.Color.TRANSPARENT)
            }
        }

        // Comprobar si exactamente los mismos InlineContentViews ya están montados en el mismo orden
        var sameOrder = container.childCount == views.size
        if (sameOrder) {
            for (i in views.indices) {
                val wrapper = container.getChildAt(i) as? FrameLayout
                if (wrapper == null || wrapper.childCount != 1 || wrapper.getChildAt(0) !== views[i]) {
                    sameOrder = false
                    break
                }
            }
        }

        if (sameOrder) {
            for (i in 0 until container.childCount) {
                val wrapper = container.getChildAt(i) as? FrameLayout ?: continue
                applyChipDrawable(wrapper)
            }
            return
        }

        // Reutilizar wrappers existentes para no desconectar SurfaceViews que siguen activos
        val existingWrappers = HashMap<View, FrameLayout>(container.childCount)
        for (i in 0 until container.childCount) {
            val wrapper = container.getChildAt(i) as? FrameLayout ?: continue
            if (wrapper.childCount == 1) {
                existingWrappers[wrapper.getChildAt(0)] = wrapper
            }
        }

        val incomingSet = views.toHashSet()
        for ((oldInline, oldWrapper) in existingWrappers) {
            if (oldInline !in incomingSet) {
                cancelChipAnimator(oldWrapper)
                oldInline.setOnClickListener(null)
                oldInline.scaleX = 1f
                oldInline.scaleY = 1f
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && oldInline is InlineContentView) {
                    oldInline.setSurfaceControlCallback(null)
                    applyInlineAlpha(oldInline, 1f, force = true)
                    unparentInlineView(oldInline)
                }
                lastInlineAlphas.remove(oldInline)
                oldWrapper.removeAllViews()
            }
        }
        container.removeAllViews()

        views.forEachIndexed { index, inlineView ->
            // Preservar el tamaño exacto medido por InlineSuggestionRenderService en layoutParams:
            // SurfaceView/InlineContentView mide 0px si se sobreescribe su width con WRAP_CONTENT.
            val measuredInlineW = inlineView.layoutParams?.width?.takeIf { it > 0 }
                ?: inlineView.measuredWidth.takeIf { it > 0 }
                ?: chipHeightPx
            val measuredInlineH = inlineView.layoutParams?.height?.takeIf { it > 0 }
                ?: chipHeightPx

            val existing = existingWrappers[inlineView]
            val wrapper = existing ?: FrameLayout(context).apply {
                minimumWidth = measuredInlineW.coerceAtLeast(chipHeightPx)
                clipChildren = true
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, cornerRadiusPx)
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && inlineView is InlineContentView) {
                    inlineView.setSurfaceControlCallback(object : InlineContentView.SurfaceControlCallback {
                        override fun onCreated(surfaceControl: SurfaceControl) {
                            reparentInlineView(inlineView)
                        }

                        override fun onDestroyed(surfaceControl: SurfaceControl) {}
                    })
                }
                (inlineView.parent as? ViewGroup)?.removeView(inlineView)
                addView(
                    inlineView,
                    LayoutParams(
                        measuredInlineW,
                        measuredInlineH,
                        Gravity.CENTER
                    )
                )
            }
            inlineView.setOnClickListener {
                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                playChipTapBounce(wrapper, inlineView)
            }
            applyChipDrawable(wrapper)
            val lp = LinearLayout.LayoutParams(
                measuredInlineW.coerceAtLeast(chipHeightPx),
                chipHeightPx
            ).apply {
                marginEnd = if (index < views.lastIndex) gapPx else 0
            }
            container.addView(wrapper, lp)
            reparentInlineView(inlineView)
            if (existing == null) {
                startChipEnterAnimation(wrapper, inlineView, index)
            }
        }
    }

    fun releaseAll() {
        cancelAllAnimators()
        clipSurfaceView.holder.removeCallback(surfaceHolderCallback)
        for (i in 0 until container.childCount) {
            val wrapper = container.getChildAt(i) as? ViewGroup ?: continue
            for (j in 0 until wrapper.childCount) {
                val child = wrapper.getChildAt(j)
                child.setOnClickListener(null)
                child.scaleX = 1f
                child.scaleY = 1f
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && child is InlineContentView) {
                    child.setSurfaceControlCallback(null)
                    applyInlineAlpha(child, 1f, force = true)
                    unparentInlineView(child)
                }
            }
            wrapper.removeAllViews()
        }
        lastInlineAlphas.clear()
        lastAppliedClipAlpha = -1f
        container.removeAllViews()
    }
}

@Composable
private fun UndoDeletedChip(
    text: String,
    theme: KeyboardTheme,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = remember { RoundedCornerShape(18.dp) }
    val baseColor = Color(theme.keyBackgroundColor)
    val bgColor = if (baseColor.alpha == 0f || baseColor == Color.Transparent) {
        Color.Transparent
    } else {
        baseColor.copy(alpha = (baseColor.alpha * theme.keysOpacity * 0.90f).coerceIn(0f, 1f))
    }
    val contentColor = Color(theme.keyTextColor)
    val accentColor = Color(theme.individualKeyColors["ENTER"] ?: theme.keyboardIconTint)
    val borderStroke = rememberKeyBorderStroke(theme)

    Surface(
        modifier = modifier
            .height(34.dp)
            .bounceClick(onClick = onClick),
        color = bgColor,
        shape = shape,
        border = borderStroke
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Undo,
                contentDescription = null,
                tint = if (accentColor.alpha > 0.2f) accentColor else contentColor,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = text,
                color = contentColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Cápsula de sugerencia individual estilo Gboard (3 casillas estáticas).
 */
@Composable
fun GboardCapsule(
    text: String?,
    isCenterPrimary: Boolean,
    theme: KeyboardTheme,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val hasText = !text.isNullOrEmpty()
    val lastTextRef = remember {
        object {
            var value: String = text.orEmpty()
        }
    }
    if (!text.isNullOrEmpty() && lastTextRef.value != text) {
        lastTextRef.value = text
    }
    val lastText = lastTextRef.value

    val shape = remember { RoundedCornerShape(18.dp) }

    val isM3PrimaryAction = theme.id == "m3_dynamic" && isCenterPrimary
    val baseColor = if (isM3PrimaryAction) {
        Color(theme.keyBackgroundSpecialColor)
    } else {
        Color(theme.keyBackgroundColor)
    }
    val bgColor = if (baseColor.alpha == 0f || baseColor == Color.Transparent) {
        Color.Transparent
    } else {
        val factor = if (isCenterPrimary) 1.0f else 0.85f
        baseColor.copy(alpha = (baseColor.alpha * theme.keysOpacity * factor).coerceIn(0f, 1f))
    }

    val borderStroke = rememberKeyBorderStroke(theme)

    val textColor = if (isM3PrimaryAction && theme.keySpecialTextColor != null) {
        Color(theme.keySpecialTextColor)
    } else {
        Color(theme.keyTextColor)
    }
    val fontWeight = if (isCenterPrimary) FontWeight.Bold else FontWeight.Medium
    val fontSize = if (isCenterPrimary) 14.5.sp else 13.5.sp

    Box(
        modifier = modifier.height(34.dp),
        contentAlignment = Alignment.Center
    ) {
        AnimatedVisibility(
            visible = hasText,
            enter = fadeIn(tween(110, easing = FastOutSlowInEasing)) +
                scaleIn(initialScale = 0.92f, animationSpec = tween(110, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(80)) +
                scaleOut(targetScale = 0.92f, animationSpec = tween(80)),
            modifier = Modifier.fillMaxSize()
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .bounceClick(
                        onClick = onClick,
                        onLongClick = onLongClick
                    ),
                color = bgColor,
                shape = shape,
                border = borderStroke
            ) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = lastText,
                        color = textColor,
                        fontSize = fontSize,
                        fontWeight = fontWeight,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Cápsula con únicamente el icono para acceso directo cuando no hay sugerencias.
 */
@Composable
fun ShortcutIconCapsule(
    icon: QuickActionIcon,
    contentDescription: String,
    theme: KeyboardTheme,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = remember { RoundedCornerShape(18.dp) }

    val baseColor = Color(theme.keyBackgroundColor)
    val bgColor = if (baseColor.alpha == 0f || baseColor == Color.Transparent) {
        Color.Transparent
    } else {
        baseColor.copy(alpha = (baseColor.alpha * theme.keysOpacity * 0.85f).coerceIn(0f, 1f))
    }
    val iconColor = Color(theme.keyboardIconTint)
    val borderStroke = rememberKeyBorderStroke(theme)

    Surface(
        modifier = modifier
            .height(34.dp)
            .bounceClick(
                onClick = onClick
            ),
        color = bgColor,
        shape = shape,
        border = borderStroke
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            QuickActionIconView(
                icon = icon,
                contentDescription = contentDescription,
                tint = iconColor,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * Cápsula para sugerencia del portapapeles cuando el usuario no está escribiendo una palabra.
 * Abarca los dos primeros espacios junto a [DismissClipboardCapsule] en el espacio derecho.
 */
@Composable
fun ClipboardSuggestionChip(
    clipText: String,
    theme: KeyboardTheme,
    modifier: Modifier = Modifier,
    isImage: Boolean = false,
    imageUri: String? = null,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val locale = LocalKeyboardLocale.current
    val clipboardDescription = remember(locale, context) {
        context.getKeyboardString(R.string.panel_title_clipboard, locale)
    }

    val shape = remember { RoundedCornerShape(18.dp) }
    val borderStroke = rememberKeyBorderStroke(theme)
    val isM3Dynamic = theme.id == "m3_dynamic"
    val baseColor = if (isM3Dynamic) Color(theme.keyBackgroundSpecialColor) else Color(theme.keyBackgroundColor)
    val contentColor = if (isM3Dynamic && theme.keySpecialTextColor != null) {
        Color(theme.keySpecialTextColor)
    } else {
        Color(theme.keyTextColor)
    }
    val iconTintColor = if (isM3Dynamic && theme.keySpecialTextColor != null) {
        Color(theme.keySpecialTextColor)
    } else {
        Color(theme.keyboardIconTint)
    }
    val bgColor = if (baseColor.alpha == 0f || baseColor == Color.Transparent) {
        Color.Transparent
    } else {
        baseColor.copy(alpha = (baseColor.alpha * theme.keysOpacity * 0.95f).coerceIn(0f, 1f))
    }

    val thumbnailBitmap = if (isImage && !imageUri.isNullOrEmpty()) {
        rememberClipboardThumbnailBitmap(
            imageUriString = imageUri,
            targetMaxDim = 96,
            cacheKeyPrefix = "chip:",
            bitmapConfig = Bitmap.Config.ARGB_8888,
            minSampleSize = 1
        )
    } else {
        null
    }

    Surface(
        modifier = modifier
            .height(34.dp)
            .bounceClick(
                onClick = onClick
            ),
        color = bgColor,
        shape = shape,
        border = borderStroke
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = if (isImage) 7.dp else 10.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (isImage) {
                Crossfade(
                    targetState = thumbnailBitmap,
                    animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
                    label = "clipboard_chip_thumbnail"
                ) { loadedBitmap ->
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        val imageBitmap = remember(loadedBitmap) {
                            if (loadedBitmap != null && !loadedBitmap.isRecycled) loadedBitmap.asImageBitmap() else null
                        }
                        if (imageBitmap != null) {
                            Image(
                                bitmap = imageBitmap,
                                contentDescription = clipboardDescription,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Image,
                                contentDescription = clipboardDescription,
                                tint = iconTintColor,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            } else {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Assignment,
                    contentDescription = clipboardDescription,
                    tint = iconTintColor,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = clipText,
                color = contentColor,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
        }
    }
}

/**
 * Cápsula derecha para omitir/descartar la sugerencia actual del portapapeles o captura sin borrarla del historial.
 */
@Composable
fun DismissClipboardCapsule(
    theme: KeyboardTheme,
    contentDescription: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = remember { RoundedCornerShape(18.dp) }

    val baseColor = Color(theme.keyBackgroundColor)
    val bgColor = if (baseColor.alpha == 0f || baseColor == Color.Transparent) {
        Color.Transparent
    } else {
        baseColor.copy(alpha = (baseColor.alpha * theme.keysOpacity * 0.85f).coerceIn(0f, 1f))
    }
    val iconColor = Color(theme.keyboardIconTint)
    val borderStroke = rememberKeyBorderStroke(theme)

    Surface(
        modifier = modifier
            .height(34.dp)
            .bounceClick(
                onClick = onClick
            ),
        color = bgColor,
        shape = shape,
        border = borderStroke
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = contentDescription,
                tint = iconColor,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
