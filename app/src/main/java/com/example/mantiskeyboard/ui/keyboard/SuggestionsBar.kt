package com.example.mantiskeyboard.ui.keyboard

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.compose.animation.*
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.example.mantiskeyboard.ui.keyboard.components.LocalKeyboardLocale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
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
import com.example.mantiskeyboard.ui.component.LiquidGlassSurfaceBox
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.example.mantiskeyboard.ui.component.rememberAdaptiveGlassContentColor
import com.example.mantiskeyboard.ui.keyboard.components.ClipboardEditBar
import com.example.mantiskeyboard.ui.keyboard.components.PanelHeader
import com.example.mantiskeyboard.ui.keyboard.components.bounceClick
import com.example.mantiskeyboard.ui.keyboard.components.keyboardGlassBehindColor
import com.example.mantiskeyboard.ui.keyboard.components.keyboardGlassButtonFallbackColor
import com.example.mantiskeyboard.ui.keyboard.components.rememberKeyBorderStroke
import com.example.mantiskeyboard.ui.keyboard.components.rememberMorphingShape
import com.example.mantiskeyboard.ui.keyboard.panels.rememberClipboardThumbnailBitmap
import com.example.mantiskeyboard.ui.settings.PermissionActivity
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
fun SuggestionsBarSection(viewModel: KeyboardViewModel, theme: KeyboardTheme) {
    val currentView by viewModel.currentView.collectAsState()
    val suggestions by viewModel.suggestions.collectAsState()
    val clipboardHistory by viewModel.clipboardHistory.collectAsState()
    val context = LocalContext.current
    val service = context as? KeyboardService
    val currentLocale by viewModel.currentLocale.collectAsState()
    val barQuickActions by viewModel.barQuickActions.collectAsState()
    val isFloatingMode by viewModel.isFloatingMode.collectAsState()
    val isSplitMode by viewModel.isSplitMode.collectAsState()
    val layoutType by viewModel.layoutType.collectAsState()
    val isQwerty = layoutType == "qwerty"

    val isCredentialsSearchActive by viewModel.isCredentialsSearchActive.collectAsState()
    val editingClipboardItem by viewModel.editingClipboardItem.collectAsState()
    val clipboardEditText by viewModel.clipboardEditText.collectAsState()
    val isClipboardEditActive = editingClipboardItem != null

    val barMode = when {
        currentView == "keyboard" -> SuggestionsBarMode.KEYBOARD
        currentView == "clipboard" && isClipboardEditActive -> SuggestionsBarMode.CLIPBOARD_EDIT
        currentView != "keyboard" && currentView != "emoji" && !(currentView == "credentials" && isCredentialsSearchActive) -> SuggestionsBarMode.PANEL_HEADER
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
                }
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

                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val isListeningFlow = remember(service) { service?.voiceRecognitionHelper?.isListening ?: MutableStateFlow(false) }
                        val partialVoiceResultFlow = remember(service) { service?.voiceRecognitionHelper?.partialResult ?: MutableStateFlow("") }

                        val isListening by isListeningFlow.collectAsState()
                        val partialVoiceResult by partialVoiceResultFlow.collectAsState()

                        // Botón Izquierdo: Funciones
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
                                contentDescription = context.getKeyboardString(R.string.panel_title_functions, currentLocale),
                                tint = sideIconTint,
                                modifier = Modifier.size(21.dp)
                            )
                        }

                        // Sección Central: Transición direccional sincronizada (sin solapamiento ni parpadeo)
                        val centerMode = when {
                            isListening -> SuggestionsCenterMode.VOICE
                            suggestions.firstOrNull()?.startsWith("CLIPBOARD:") == true -> SuggestionsCenterMode.CLIPBOARD_CHIP
                            suggestions.isNotEmpty() -> SuggestionsCenterMode.CANDIDATES
                            else -> SuggestionsCenterMode.SHORTCUTS
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .padding(horizontal = 4.dp)
                                .clipToBounds(),
                            contentAlignment = Alignment.Center
                        ) {
                            AnimatedContent(
                                targetState = centerMode,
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
                                            val displayVoiceText = partialVoiceResult.ifEmpty {
                                                context.getKeyboardString(R.string.voice_listening, currentLocale)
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
                                        SuggestionsCenterMode.CLIPBOARD_CHIP -> {
                                            val clipPayload = suggestions.firstOrNull()?.removePrefix("CLIPBOARD:").orEmpty()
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
                                                    contentDescription = context.getKeyboardString(R.string.dismiss_clipboard_suggestion, currentLocale),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                                    viewModel.dismissClipboardSuggestion(itemToUse)
                                                }
                                            }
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
                                                            isSplitMode = isSplitMode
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
                                    }
                                }
                            }
                        }

                        // Botón Derecho: Dictado por voz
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
                                            object : VoiceRecognitionHelper.VoiceResultListener {
                                                override fun onVoiceResult(text: String) {
                                                    viewModel.onCharTyped("$text ")
                                                }
                                                override fun onVoiceError(error: Int) {}
                                            }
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
                                    contentDescription = context.getKeyboardString(R.string.voice_dictation, currentLocale),
                                    tint = voiceIconTint,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                    }
                }
                SuggestionsBarMode.CLIPBOARD_EDIT -> {
                    ClipboardEditBar(
                        viewModel = viewModel,
                        theme = theme,
                        canSave = clipboardEditText.isNotBlank(),
                        canClear = clipboardEditText.isNotEmpty(),
                        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp)
                    )
                }
                SuggestionsBarMode.PANEL_HEADER -> {
                    val title = when (view) {
                        "clipboard" -> context.getKeyboardString(R.string.panel_title_clipboard, currentLocale)
                        "functions" -> context.getKeyboardString(R.string.panel_title_functions, currentLocale)
                        "credentials" -> context.getKeyboardString(R.string.panel_title_credentials, currentLocale)
                        "languages" -> context.getKeyboardString(R.string.panel_title_languages, currentLocale)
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

private enum class SuggestionsBarMode {
    KEYBOARD,
    CLIPBOARD_EDIT,
    PANEL_HEADER,
    NONE
}

private enum class SuggestionsCenterMode {
    VOICE,
    CLIPBOARD_CHIP,
    CANDIDATES,
    SHORTCUTS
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
    var lastText by remember { mutableStateOf(text.orEmpty()) }
    if (!text.isNullOrEmpty() && lastText != text) {
        lastText = text
    }

    val interactionSource = remember { MutableInteractionSource() }
    val shape = rememberMorphingShape(
        interactionSource = interactionSource,
        restCorner = 18.dp,
        pressedCorner = 10.dp
    )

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
                        interactionSource = interactionSource,
                        onClick = onClick,
                        onLongClick = onLongClick
                    ),
                color = bgColor,
                shape = shape,
                border = borderStroke
            ) {
                Crossfade(
                    targetState = lastText,
                    animationSpec = tween(durationMillis = 85, easing = FastOutSlowInEasing),
                    label = "candidate_text_crossfade"
                ) { displayText ->
                    Box(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = displayText,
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
    val interactionSource = remember { MutableInteractionSource() }
    val shape = rememberMorphingShape(
        interactionSource = interactionSource,
        restCorner = 18.dp,
        pressedCorner = 10.dp
    )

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
                interactionSource = interactionSource,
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

    val interactionSource = remember { MutableInteractionSource() }
    val shape = rememberMorphingShape(
        interactionSource = interactionSource,
        restCorner = 18.dp,
        pressedCorner = 10.dp
    )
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
                interactionSource = interactionSource,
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
                        if (loadedBitmap != null) {
                            Image(
                                bitmap = loadedBitmap.asImageBitmap(),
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
    val interactionSource = remember { MutableInteractionSource() }
    val shape = rememberMorphingShape(
        interactionSource = interactionSource,
        restCorner = 18.dp,
        pressedCorner = 10.dp
    )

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
                interactionSource = interactionSource,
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
