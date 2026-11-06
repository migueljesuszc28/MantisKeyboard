package com.example.mantiskeyboard.ui.keyboard.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.ui.component.GlassEffectConfig
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.example.mantiskeyboard.ui.component.glassContentColorFor
import com.example.mantiskeyboard.ui.component.liquidGlass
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
    onClick: () -> Unit = {},
    onLongClick: (() -> Unit)? = null
): Modifier {
    if (!enabled) return this
    if (!bounceEnabled) {
        return this.combinedClickable(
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
        .pointerInput(onClick, onLongClick, bounceEnabled) {
            detectTapGestures(
                onPress = {
                    scope.launch {
                        scale.animateTo(
                            pressedScale,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessHigh
                            )
                        )
                    }
                    try {
                        tryAwaitRelease()
                    } catch (_: Exception) {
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
    val context = LocalContext.current
    val iconColor = glassContentColorFor(
        behind = Color(theme.backgroundColor),
        tint = glassConfig.surfaceTintColor,
        opacity = glassConfig.surfaceOpacity
    )
    val textColor = Color(theme.keyTextColor)
    val searchShape = remember { RoundedCornerShape(20.dp) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showBackButton) {
            // Botón circular con efecto Liquid Glass dinámico para el icono de teclado (solo en panel de emojis)
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .bounceClick(
                        onClick = {
                            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                            if (viewModel.isEmojiSearchActive.value) {
                                viewModel.setEmojiSearchActive(false)
                            } else {
                                viewModel.setCurrentView("keyboard")
                            }
                        }
                    )
                    .liquidGlass(
                        config = glassConfig,
                        shape = CircleShape,
                        highlightAlpha = 0.3f
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Keyboard,
                    contentDescription = keyboardStringResource(R.string.btn_close),
                    tint = iconColor,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(8.dp))
        }

        // Barra de búsqueda de emojis con efecto Liquid Glass dinámico
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .liquidGlass(
                    config = glassConfig,
                    shape = searchShape,
                    highlightAlpha = 0.3f
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                    viewModel.setEmojiSearchActive(true)
                }
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = iconColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = query.ifEmpty { keyboardStringResource(R.string.emoji_search_hint) },
                    color = textColor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
fun CredentialsSearchBar(
    viewModel: KeyboardViewModel,
    theme: KeyboardTheme,
    query: String,
    modifier: Modifier = Modifier,
    glassConfig: GlassEffectConfig = LocalGlassEffectConfig.current
) {
    val context = LocalContext.current
    val iconColor = glassContentColorFor(
        behind = Color(theme.backgroundColor),
        tint = glassConfig.surfaceTintColor,
        opacity = glassConfig.surfaceOpacity
    )
    val textColor = Color(theme.keyTextColor)
    val searchShape = remember { RoundedCornerShape(20.dp) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Botón circular con efecto Liquid Glass dinámico para el icono de teclado
        Box(
            modifier = Modifier
                .size(38.dp)
                .bounceClick(
                    onClick = {
                        FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                        if (viewModel.isCredentialsSearchActive.value) {
                            viewModel.setCredentialsSearchActive(false)
                        } else {
                            viewModel.setCurrentView("keyboard")
                        }
                    }
                )
                .liquidGlass(
                    config = glassConfig,
                    shape = CircleShape,
                    highlightAlpha = 0.3f
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Keyboard,
                contentDescription = keyboardStringResource(R.string.btn_close),
                tint = iconColor,
                modifier = Modifier.size(20.dp)
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Barra de búsqueda de contraseñas con efecto Liquid Glass dinámico
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .liquidGlass(
                    config = glassConfig,
                    shape = searchShape,
                    highlightAlpha = 0.3f
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                    viewModel.setCredentialsSearchActive(true)
                }
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = iconColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = query.ifEmpty { keyboardStringResource(R.string.credentials_search_hint) },
                    color = textColor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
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
        Box(
            modifier = Modifier
                .size(38.dp)
                .bounceClick(
                    onClick = {
                        FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                        onBack()
                    }
                )
                .liquidGlass(
                    config = glassConfig,
                    shape = CircleShape,
                    highlightAlpha = 0.3f
                ),
            contentAlignment = Alignment.Center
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
