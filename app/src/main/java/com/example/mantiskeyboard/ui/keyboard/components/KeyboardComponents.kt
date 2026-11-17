package com.example.mantiskeyboard.ui.keyboard.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.annotation.StringRes
import com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import androidx.compose.ui.graphics.isSpecified
import com.example.mantiskeyboard.ui.component.GlassEffectConfig
import com.example.mantiskeyboard.ui.component.LiquidGlassSurfaceBox
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.example.mantiskeyboard.ui.component.glassContentColorFor
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import kotlinx.coroutines.launch

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp

val LocalKeyBounceEnabled = staticCompositionLocalOf { true }

/** Idioma del teclado (independiente del idioma de la app). */
val LocalKeyboardLocale = staticCompositionLocalOf { "es" }

/** Resuelve un string usando el idioma del teclado en lugar del idioma de la app. */
@Composable
fun keyboardStringResource(@StringRes id: Int): String {
    val context = LocalContext.current
    val locale = LocalKeyboardLocale.current
    return remember(id, locale, context) { context.getKeyboardString(id, locale) }
}

fun keyboardGlassButtonFallbackColor(
    theme: KeyboardTheme,
    glassConfig: GlassEffectConfig,
): Color {
    val isDark = Color(theme.keyTextColor).luminance() > 0.5f
    return when {
        theme.id == "m3_dynamic" -> Color(theme.keyBackgroundColor)
        theme.id == "glass" -> if (isDark) Color(0xFF2C2C2E).copy(alpha = 0.85f) else Color(0xFFFAFAFA).copy(alpha = 0.90f)
        glassConfig.surfaceTintColor.isSpecified -> glassConfig.surfaceTintColor
        else -> Color(theme.keyBackgroundColor)
    }
}

fun keyboardGlassBehindColor(theme: KeyboardTheme): Color {
    val bg = Color(theme.backgroundColor)
    val isDark = Color(theme.keyTextColor).luminance() > 0.5f
    return if (theme.id == "glass" || bg.alpha < 0.05f) {
        if (isDark) Color(0xFF101216) else Color(0xFFE5E5EA)
    } else {
        bg
    }
}

/**
 * Returns a [Shape] (RoundedCornerShape) that animates its corner radius
 * with an expressive fast spatial spring when pressed.
 */
@Composable
fun rememberMorphingShape(
    interactionSource: MutableInteractionSource,
    restCorner: Dp = 18.dp,
    pressedCorner: Dp = 10.dp
): Shape {
    val pressed by interactionSource.collectIsPressedAsState()
    val corner by animateDpAsState(
        targetValue = if (pressed) pressedCorner else restCorner,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 800f),
        label = "expressiveShapeMorph"
    )
    return RoundedCornerShape(corner.value.coerceAtLeast(0f).dp)
}

@Composable
fun rememberKeyBorderStroke(theme: KeyboardTheme): BorderStroke? {
    val strokeColor = Color(theme.keyStrokeColor)
    val hasBorder = strokeColor != Color.Transparent && strokeColor.alpha > 0f && theme.keyStrokeWidth > 0f
    if (!hasBorder) return null
    val strokeWidthDp = maxOf(1f, theme.keyStrokeWidth).dp
    return remember(theme.keyStrokeColor, theme.keyStrokeWidth) {
        BorderStroke(strokeWidthDp, strokeColor)
    }
}

@Composable
fun rememberKeyBounceEnabled(): Boolean {
    val context = LocalContext.current
    val prefsFlow = remember { ThemeUtils.getDataStore(context).data }
    val prefs by prefsFlow.collectAsState(initial = null)
    return prefs?.get(ThemeUtils.KEY_BOUNCE_ANIMATION) ?: true
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.bounceClick(
    enabled: Boolean = true,
    bounceEnabled: Boolean = LocalKeyBounceEnabled.current,
    pressedScale: Float = 0.88f,
    interactionSource: MutableInteractionSource? = null,
    onClick: () -> Unit = {},
    onLongClick: (() -> Unit)? = null
): Modifier {
    if (!enabled) return this
    if (!bounceEnabled) {
        val resolvedSource = interactionSource ?: remember { MutableInteractionSource() }
        return this.combinedClickable(
            interactionSource = resolvedSource,
            indication = null,
            onClick = onClick,
            onLongClick = onLongClick
        )
    }

    val scale = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()

    return this
        .graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        }
        .pointerInput(onClick, onLongClick, bounceEnabled, interactionSource) {
            detectTapGestures(
                onPress = { pressOffset ->
                    val pressInteraction = interactionSource?.let { source ->
                        PressInteraction.Press(pressOffset).also { source.tryEmit(it) }
                    }
                    scope.launch {
                        scale.animateTo(
                            pressedScale,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessHigh
                            )
                        )
                    }
                    val released = try {
                        tryAwaitRelease()
                    } catch (_: Exception) {
                        false
                    }
                    if (pressInteraction != null) {
                        interactionSource.tryEmit(
                            if (released) PressInteraction.Release(pressInteraction)
                            else PressInteraction.Cancel(pressInteraction)
                        )
                    }
                    scope.launch {
                        scale.animateTo(
                            1f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        )
                    }
                },
                onTap = { onClick() },
                onLongPress = {
                    onLongClick?.invoke()
                }
            )
        }
}

@Composable
fun EmojiSearchBar(
    viewModel: KeyboardViewModel,
    theme: KeyboardTheme,
    query: String,
    modifier: Modifier = Modifier,
    glassConfig: GlassEffectConfig = LocalGlassEffectConfig.current,
    showBackButton: Boolean = true
) {
    val isSearchActive by viewModel.isEmojiSearchActive.collectAsState()
    ActiveSearchBarRow(
        theme = theme,
        query = query,
        hint = keyboardStringResource(R.string.emoji_search_hint),
        isSearchActive = isSearchActive,
        showBackButton = showBackButton,
        onBackClick = {
            if (viewModel.isEmojiSearchActive.value) {
                viewModel.setEmojiSearchActive(false)
            } else {
                viewModel.setCurrentView("keyboard")
            }
        },
        onSearchBoxClick = {
            viewModel.setEmojiSearchActive(true)
        },
        onClearClick = {
            viewModel.updateEmojiSearchQuery("")
        },
        modifier = modifier,
        glassConfig = glassConfig
    )
}

@Composable
fun CredentialsSearchBar(
    viewModel: KeyboardViewModel,
    theme: KeyboardTheme,
    query: String,
    modifier: Modifier = Modifier,
    glassConfig: GlassEffectConfig = LocalGlassEffectConfig.current
) {
    val isSearchActive by viewModel.isCredentialsSearchActive.collectAsState()
    ActiveSearchBarRow(
        theme = theme,
        query = query,
        hint = keyboardStringResource(R.string.credentials_search_hint),
        isSearchActive = isSearchActive,
        showBackButton = true,
        onBackClick = {
            if (viewModel.isCredentialsSearchActive.value) {
                viewModel.setCredentialsSearchActive(false)
            } else {
                viewModel.setCurrentView("keyboard")
            }
        },
        onSearchBoxClick = {
            viewModel.setCredentialsSearchActive(true)
        },
        onClearClick = {
            viewModel.updateCredentialsSearchQuery("")
        },
        modifier = modifier,
        glassConfig = glassConfig
    )
}

@Composable
private fun ActiveSearchBarRow(
    theme: KeyboardTheme,
    query: String,
    hint: String,
    isSearchActive: Boolean,
    showBackButton: Boolean,
    onBackClick: () -> Unit,
    onSearchBoxClick: () -> Unit,
    onClearClick: () -> Unit,
    modifier: Modifier = Modifier,
    glassConfig: GlassEffectConfig = LocalGlassEffectConfig.current
) {
    val context = LocalContext.current
    val textColor = Color(theme.keyTextColor)
    val isGlassTheme = theme.id == "glass"
    val isDark = textColor.luminance() > 0.5f
    val iconColor = if (isGlassTheme) {
        if (isDark) Color.White else Color(0xFF1C1C1E)
    } else {
        glassContentColorFor(
            behind = Color(theme.backgroundColor),
            tint = glassConfig.surfaceTintColor,
            opacity = glassConfig.surfaceOpacity
        )
    }
    val accentColor = remember(theme, iconColor) {
        val shift = theme.keyShiftActiveColor
        if (shift != null && shift != theme.keyboardIconTint) {
            Color(shift)
        } else if (theme.id == "m3_dynamic") {
            Color(theme.keyBackgroundSpecialColor)
        } else if (isGlassTheme) {
            if (isDark) Color(0xFF64B5F6) else Color(0xFF007AFF)
        } else {
            Color(0xFF4285F4)
        }
    }
    val searchShape = remember { RoundedCornerShape(20.dp) }
    val scrollState = rememberScrollState()

    var cursorVisible by remember { mutableStateOf(true) }
    LaunchedEffect(isSearchActive, query) {
        if (!isSearchActive) {
            cursorVisible = false
            return@LaunchedEffect
        }
        cursorVisible = true
        while (true) {
            delay(530.milliseconds)
            cursorVisible = !cursorVisible
        }
    }

    LaunchedEffect(query) {
        if (query.isNotEmpty()) {
            scrollState.scrollTo(scrollState.maxValue)
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AnimatedVisibility(
            visible = showBackButton,
            enter = fadeIn(tween(140)) + expandHorizontally(
                animationSpec = tween(150, easing = FastOutSlowInEasing),
                expandFrom = Alignment.Start
            ),
            exit = fadeOut(tween(100)) + shrinkHorizontally(
                animationSpec = tween(120, easing = FastOutSlowInEasing),
                shrinkTowards = Alignment.Start
            )
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LiquidGlassSurfaceBox(
                    onClick = {
                        FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                        onBackClick()
                    },
                    modifier = Modifier.size(38.dp),
                    config = glassConfig,
                    shape = CircleShape,
                    highlightAlpha = 0.3f,
                    pressScaleDp = 3.5.dp,
                    fallbackColor = keyboardGlassButtonFallbackColor(theme, glassConfig),
                ) {
                    AnimatedContent(
                        targetState = isSearchActive,
                        transitionSpec = {
                            (scaleIn(initialScale = 0.78f, animationSpec = tween(140)) + fadeIn(tween(140)))
                                .togetherWith(scaleOut(targetScale = 0.78f, animationSpec = tween(100)) + fadeOut(tween(100)))
                        },
                        label = "search_back_icon"
                    ) { active ->
                        Icon(
                            imageVector = if (active) Icons.AutoMirrored.Filled.ArrowBack else Icons.Default.Keyboard,
                            contentDescription = keyboardStringResource(if (active) R.string.btn_back else R.string.btn_close),
                            tint = iconColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))
            }
        }

        // Cápsula de búsqueda con efecto Liquid Glass dinámico, cursor y botón limpiar
        LiquidGlassSurfaceBox(
            onClick = {
                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                onSearchBoxClick()
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            config = glassConfig,
            shape = searchShape,
            highlightAlpha = if (isSearchActive) 0.38f else 0.3f,
            pressScaleDp = 1.5.dp,
            fallbackColor = keyboardGlassButtonFallbackColor(theme, glassConfig),
            enabled = !isSearchActive,
            dimWhenDisabled = false,
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = if (isSearchActive && query.isNotEmpty()) 6.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = if (isSearchActive) accentColor else iconColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isSearchActive) {
                                Box(
                                    modifier = Modifier
                                        .width(2.dp)
                                        .height(17.dp)
                                        .alpha(if (cursorVisible) 1f else 0f)
                                        .background(accentColor, RoundedCornerShape(1.dp))
                                )
                                Spacer(modifier = Modifier.width(2.dp))
                            }
                            Text(
                                text = hint,
                                color = textColor.copy(alpha = if (isSearchActive) 0.50f else 0.68f),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(scrollState),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = query,
                                color = textColor,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                            if (isSearchActive) {
                                Spacer(modifier = Modifier.width(1.5.dp))
                                Box(
                                    modifier = Modifier
                                        .width(2.dp)
                                        .height(17.dp)
                                        .alpha(if (cursorVisible) 1f else 0f)
                                        .background(accentColor, RoundedCornerShape(1.dp))
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = isSearchActive && query.isNotEmpty(),
                    enter = scaleIn(
                        initialScale = 0.7f,
                        animationSpec = spring(dampingRatio = 0.78f, stiffness = 620f)
                    ) + fadeIn(tween(130)),
                    exit = scaleOut(
                        targetScale = 0.7f,
                        animationSpec = tween(100)
                    ) + fadeOut(tween(100))
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .bounceClick(
                                onClick = {
                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.TICK)
                                    onClearClick()
                                }
                            )
                            .background(
                                color = textColor.copy(alpha = 0.12f),
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = keyboardStringResource(R.string.btn_clear),
                            tint = iconColor,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PanelHeader(
    title: String,
    theme: KeyboardTheme,
    modifier: Modifier = Modifier,
    glassConfig: GlassEffectConfig = LocalGlassEffectConfig.current,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val textColor = Color(theme.keyTextColor)
    val isGlassTheme = theme.id == "glass"
    val isDark = Color(theme.keyTextColor).luminance() > 0.5f
    val iconColor = if (isGlassTheme) {
        if (isDark) Color.White else Color(0xFF1C1C1E)
    } else {
        glassContentColorFor(
            behind = Color(theme.backgroundColor),
            tint = glassConfig.surfaceTintColor,
            opacity = glassConfig.surfaceOpacity
        )
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Botón circular con efecto Liquid Glass dinámico para el icono de teclado/cerrar
        LiquidGlassSurfaceBox(
            onClick = {
                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                onBack()
            },
            modifier = Modifier.size(38.dp),
            config = glassConfig,
            shape = CircleShape,
            highlightAlpha = 0.3f,
            pressScaleDp = 3.5.dp,
            fallbackColor = keyboardGlassButtonFallbackColor(theme, glassConfig),
        ) {
            Icon(
                imageVector = Icons.Default.Keyboard,
                contentDescription = keyboardStringResource(R.string.btn_back),
                tint = iconColor,
                modifier = Modifier.size(20.dp)
            )
        }
        Text(
            text = title,
            color = textColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 12.dp)
        )
    }
}

@Composable
fun ClipboardEditBar(
    viewModel: KeyboardViewModel,
    theme: KeyboardTheme,
    canSave: Boolean,
    canClear: Boolean,
    modifier: Modifier = Modifier,
    glassConfig: GlassEffectConfig = LocalGlassEffectConfig.current
) {
    val context = LocalContext.current
    val textColor = Color(theme.keyTextColor)
    val isGlassTheme = theme.id == "glass"
    val isDark = textColor.luminance() > 0.5f
    val iconColor = if (isGlassTheme) {
        if (isDark) Color.White else Color(0xFF1C1C1E)
    } else {
        glassContentColorFor(
            behind = Color(theme.backgroundColor),
            tint = glassConfig.surfaceTintColor,
            opacity = glassConfig.surfaceOpacity
        )
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiquidGlassSurfaceBox(
            onClick = {
                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                viewModel.cancelClipboardEdit()
            },
            modifier = Modifier.size(38.dp),
            config = glassConfig,
            shape = CircleShape,
            highlightAlpha = 0.3f,
            pressScaleDp = 3.5.dp,
            fallbackColor = keyboardGlassButtonFallbackColor(theme, glassConfig),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = keyboardStringResource(R.string.btn_back),
                tint = iconColor,
                modifier = Modifier.size(20.dp)
            )
        }

        Text(
            text = keyboardStringResource(R.string.menu_edit),
            color = textColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp)
        )

        AnimatedVisibility(
            visible = canClear,
            enter = scaleIn(
                initialScale = 0.72f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 600f)
            ) + fadeIn(animationSpec = tween(140)),
            exit = scaleOut(
                targetScale = 0.72f,
                animationSpec = tween(110)
            ) + fadeOut(animationSpec = tween(110))
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LiquidGlassSurfaceBox(
                    onClick = {
                        FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                        viewModel.clearClipboardEditText()
                    },
                    modifier = Modifier.size(38.dp),
                    config = glassConfig,
                    shape = CircleShape,
                    highlightAlpha = 0.3f,
                    pressScaleDp = 3.5.dp,
                    fallbackColor = keyboardGlassButtonFallbackColor(theme, glassConfig),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = keyboardStringResource(R.string.btn_clear),
                        tint = iconColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
            }
        }

        LiquidGlassSurfaceBox(
            onClick = {
                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                viewModel.saveClipboardEdit(context)
            },
            modifier = Modifier.height(38.dp),
            config = glassConfig,
            shape = CircleShape,
            highlightAlpha = 0.3f,
            pressScaleDp = 1.5.dp,
            fallbackColor = keyboardGlassButtonFallbackColor(theme, glassConfig),
            enabled = canSave,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = iconColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = keyboardStringResource(R.string.btn_save),
                    color = iconColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}
