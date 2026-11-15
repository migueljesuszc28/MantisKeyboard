package com.example.mantiskeyboard.ui.keyboard

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import com.example.mantiskeyboard.ui.keyboard.components.LocalKeyboardLocale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.model.execute
import com.example.mantiskeyboard.data.model.resolveVisuals
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardString
import com.example.mantiskeyboard.logic.managers.ClipboardItem
import com.example.mantiskeyboard.logic.managers.VoiceRecognitionHelper
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.service.KeyboardService
import com.example.mantiskeyboard.ui.keyboard.components.CredentialsSearchBar
import com.example.mantiskeyboard.ui.keyboard.components.EmojiSearchBar
import com.example.mantiskeyboard.ui.keyboard.components.PanelHeader
import com.example.mantiskeyboard.ui.keyboard.components.bounceClick
import com.example.mantiskeyboard.ui.keyboard.components.rememberKeyBorderStroke
import com.example.mantiskeyboard.ui.keyboard.components.rememberMorphingShape
import com.example.mantiskeyboard.ui.settings.PermissionActivity
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

@Composable
fun SuggestionsBarSection(viewModel: KeyboardViewModel, theme: KeyboardTheme) {
    val currentView by viewModel.currentView.collectAsState()
    val suggestions by viewModel.suggestions.collectAsState()
    val clipboardHistory by viewModel.clipboardHistory.collectAsState()
    val emojiSearchQuery by viewModel.emojiSearchQuery.collectAsState()
    val context = LocalContext.current
    val service = context as? KeyboardService
    val currentLocale by viewModel.currentLocale.collectAsState()
    val barQuickActions by viewModel.barQuickActions.collectAsState()
    val isFloatingMode by viewModel.isFloatingMode.collectAsState()
    val isSplitMode by viewModel.isSplitMode.collectAsState()
    val layoutTypeFlow = remember(context) {
        ThemeUtils.getDataStore(context).data.map { it[ThemeUtils.KEYBOARD_LAYOUT_TYPE] ?: "default" }
    }
    val layoutType by layoutTypeFlow.collectAsState("default")
    val isQwerty = layoutType == "qwerty"

    Box(modifier = Modifier.fillMaxWidth().height(46.dp)) {
        AnimatedVisibility(
            visible = currentView == "keyboard",
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val isListeningFlow = remember(service) { service?.voiceRecognitionHelper?.isListening ?: MutableStateFlow(false) }
                val partialVoiceResultFlow = remember(service) { service?.voiceRecognitionHelper?.partialResult ?: MutableStateFlow("") }
                
                val isListening by isListeningFlow.collectAsState()
                val partialVoiceResult by partialVoiceResultFlow.collectAsState()
                val isEn = currentLocale == "en"

                // Botón Izquierdo: Funciones
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .bounceClick(
                            onClick = {
                                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                viewModel.setCurrentView("functions")
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Extension,
                        contentDescription = context.getKeyboardString(R.string.panel_title_functions, currentLocale),
                        tint = Color(theme.keyboardIconTint),
                        modifier = Modifier.size(24.dp)
                    )
                }

                // Sección Central: Las 3 Cápsulas estilo Gboard
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 2.dp)
                        .animateContentSize(animationSpec = spring(dampingRatio = 0.75f, stiffness = 600f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (isListening) {
                        Text(
                            text = partialVoiceResult.ifEmpty { context.getKeyboardString(R.string.voice_listening, currentLocale) },
                            color = Color(theme.keyboardIconTint),
                            fontSize = 14.sp
                        )
                    } else if (suggestions.firstOrNull()?.startsWith("CLIPBOARD:") == true) {
                        val clipPayload = suggestions.first().removePrefix("CLIPBOARD:")
                        val clipTimestamp = clipPayload.substringBefore("#").toLongOrNull()
                        val clipDisplayText = if (clipTimestamp != null) clipPayload.substringAfter("#") else clipPayload

                        val targetClipItem = if (clipTimestamp != null) {
                            clipboardHistory.find { it.timestamp == clipTimestamp } ?: clipboardHistory.firstOrNull()
                        } else {
                            clipboardHistory.firstOrNull()
                        }

                        val itemToUse = targetClipItem ?: ClipboardItem(text = clipDisplayText)
                        val displayContent = clipDisplayText.replace('\n', ' ').replace('\r', ' ')
                        ClipboardSuggestionChip(
                            clipText = displayContent,
                            isImage = itemToUse.isImage,
                            theme = theme
                        ) {
                            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                            viewModel.onClipboardItemClick(itemToUse)
                        }
                    } else if (suggestions.isNotEmpty()) {
                        val centerCandidate = suggestions.getOrNull(0) // Índice 0: Central (Principal / Autocorrección)
                        val leftCandidate = suggestions.getOrNull(1)   // Índice 1: Izquierda (Literal / Fallback)
                        val rightCandidate = suggestions.getOrNull(2)  // Índice 2: Derecha (Alternativa)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Cápsula 1 (Izquierda: Literal / Fallback)
                            GboardCapsule(
                                text = leftCandidate,
                                isCenterPrimary = false,
                                theme = theme,
                                modifier = Modifier.weight(1f),
                                onLongClick = {
                                    if (leftCandidate != null) {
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

                            // Cápsula 2 (Centro: Predeterminada / Autocorrección)
                            GboardCapsule(
                                text = centerCandidate,
                                isCenterPrimary = true,
                                theme = theme,
                                modifier = Modifier.weight(1f),
                                onLongClick = {
                                    if (centerCandidate != null) {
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

                            // Cápsula 3 (Derecha: Alternativa semántica)
                            GboardCapsule(
                                text = rightCandidate,
                                isCenterPrimary = false,
                                theme = theme,
                                modifier = Modifier.weight(1f),
                                onLongClick = {
                                    if (rightCandidate != null) {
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
                    } else {
                        // Cuando no hay sugerencias ni dictado activo: Muestra los 3 accesos directos personalizables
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

                // Botón Derecho: Dictado por voz
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .bounceClick(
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
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isListening) Icons.Default.Done else Icons.Default.Mic,
                        contentDescription = context.getKeyboardString(R.string.voice_dictation, currentLocale),
                        tint = if (isListening) Color.Red else Color(theme.keyboardIconTint),
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }

        val isEmojiSearchActive by viewModel.isEmojiSearchActive.collectAsState()
        val isCredentialsSearchActive by viewModel.isCredentialsSearchActive.collectAsState()
        val credentialsSearchQuery by viewModel.credentialsSearchQuery.collectAsState()

        AnimatedVisibility(
            visible = currentView == "emoji" && isEmojiSearchActive,
            enter = fadeIn(), exit = fadeOut()
        ) {
            EmojiSearchBar(
                viewModel = viewModel,
                theme = theme,
                query = emojiSearchQuery,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp)
            )
        }

        AnimatedVisibility(
            visible = currentView == "credentials" && isCredentialsSearchActive,
            enter = fadeIn(), exit = fadeOut()
        ) {
            CredentialsSearchBar(
                viewModel = viewModel,
                theme = theme,
                query = credentialsSearchQuery,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp)
            )
        }

        AnimatedVisibility(
            visible = currentView != "keyboard" && currentView != "emoji" && !(currentView == "credentials" && isCredentialsSearchActive),
            enter = fadeIn(), exit = fadeOut()
        ) {
            val title = when(currentView) {
                "clipboard" -> context.getKeyboardString(R.string.panel_title_clipboard, currentLocale)
                "functions" -> context.getKeyboardString(R.string.panel_title_functions, currentLocale)
                "credentials" -> context.getKeyboardString(R.string.panel_title_credentials, currentLocale)
                "languages" -> context.getKeyboardString(R.string.panel_title_languages, currentLocale)
                else -> currentView
            }
            PanelHeader(
                title = title,
                theme = theme,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp),
                onBack = { viewModel.setCurrentView("keyboard") }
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
    if (text.isNullOrEmpty()) {
        Spacer(modifier = modifier)
        return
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

    Surface(
        modifier = modifier
            .height(34.dp)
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
                text = text,
                color = textColor,
                fontSize = fontSize,
                fontWeight = fontWeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Cápsula con únicamente el icono para acceso directo cuando no hay sugerencias.
 */
@Composable
fun ShortcutIconCapsule(
    icon: Any,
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
            .bounceClick(onClick = onClick),
        color = bgColor,
        shape = shape,
        border = borderStroke
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            when (icon) {
                is ImageVector -> Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = iconColor,
                    modifier = Modifier.size(18.dp)
                )
                is Painter -> Icon(
                    painter = icon,
                    contentDescription = contentDescription,
                    tint = iconColor,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * Cápsula para sugerencia del portapapeles cuando el usuario no está escribiendo una palabra.
 */
@Composable
fun ClipboardSuggestionChip(
    clipText: String,
    isImage: Boolean = false,
    theme: KeyboardTheme,
    onClick: () -> Unit
) {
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

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .bounceClick(
                onClick = onClick
            ),
        color = bgColor,
        shape = CircleShape,
        border = borderStroke
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = if (isImage) Icons.Default.Image else Icons.AutoMirrored.Outlined.Assignment,
                contentDescription = LocalContext.current.getKeyboardString(R.string.panel_title_clipboard, LocalKeyboardLocale.current),
                tint = iconTintColor,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = clipText,
                color = contentColor,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
