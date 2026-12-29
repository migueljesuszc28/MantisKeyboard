package com.example.mantiskeyboard.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceAtMost
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.ui.keyboard.components.LocalKeyBounceEnabled
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh

@Composable
fun rememberSavedGlassEffectConfig(): GlassEffectConfig {
    val context = LocalContext.current
    val isInspection = LocalInspectionMode.current
    if (isInspection) {
        return remember { GlassEffectConfig() }
    }
    val sharedStateFlow = remember(context) { ThemeUtils.observeGlassEffectConfig(context) }
    val savedGlassConfig by sharedStateFlow.collectAsState()
    return savedGlassConfig
}

@Composable
fun rememberAppButtonGlassConfig(
    tintColor: Color,
    surfaceOpacity: Float? = null,
): GlassEffectConfig {
    val savedGlassConfig = rememberSavedGlassEffectConfig()

    return remember(savedGlassConfig, tintColor, surfaceOpacity) {
        savedGlassConfig.copy(
            surfaceTintColor = tintColor,
            surfaceOpacity = surfaceOpacity ?: savedGlassConfig.surfaceOpacity,
        )
    }
}

@Composable
fun Modifier.liquidGlassSurface(
    config: GlassEffectConfig,
    shape: CornerBasedShape,
    highlightAlpha: Float = 0.30f,
    outerShadow: Boolean = true,
    backdrop: Backdrop = LocalAppBackdrop.current,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
    fallbackColor: Color = config.surfaceTintColor,
): Modifier {
    if (!config.globalEnabled) {
        return this
            .then(if (layerBlock != null) Modifier.graphicsLayer(layerBlock) else Modifier)
            .clip(shape)
            .background(fallbackColor)
    }
    return this.liquidGlass(
        config = config,
        shape = shape,
        highlightAlpha = highlightAlpha,
        outerShadow = outerShadow,
        backdrop = backdrop,
        layerBlock = layerBlock,
    )
}

@Composable
private fun Modifier.appButtonGlassSurface(
    config: GlassEffectConfig,
    shape: CornerBasedShape,
    highlightAlpha: Float,
    backdrop: Backdrop,
    layerBlock: (GraphicsLayerScope.() -> Unit)?,
    outerShadow: Boolean = true,
): Modifier = liquidGlassSurface(
    config = config,
    shape = shape,
    highlightAlpha = highlightAlpha,
    outerShadow = outerShadow,
    backdrop = backdrop,
    layerBlock = layerBlock,
)

@Composable
fun rememberInteractiveLayerBlock(
    interactiveHighlight: InteractiveHighlight,
    pressScaleDp: Dp,
    applyTranslation: Boolean = true,
): GraphicsLayerScope.() -> Unit = remember(interactiveHighlight, pressScaleDp, applyTranslation) {
    buildInteractiveLayerBlock(
        interactiveHighlight = interactiveHighlight,
        pressScaleDp = pressScaleDp,
        applyTranslation = applyTranslation,
    )
}

fun buildInteractiveLayerBlock(
    interactiveHighlight: InteractiveHighlight,
    pressScaleDp: Dp,
    applyTranslation: Boolean = true,
): GraphicsLayerScope.() -> Unit = {
    val width = size.width
    val height = size.height
    if (width > 0f && height > 0f) {
        val pressScalePx = pressScaleDp.toPx()
        val progress = interactiveHighlight.pressProgress
        val scale = lerp(1f, 1f + pressScalePx / height, progress)

        if (applyTranslation) {
            val maxOffset = size.minDimension
            val initialDerivative = 0.05f
            val offset = interactiveHighlight.offset
            translationX = maxOffset * tanh(initialDerivative * offset.x / maxOffset)
            translationY = maxOffset * tanh(initialDerivative * offset.y / maxOffset)

            val maxDragScale = pressScalePx / height
            val offsetAngle = atan2(offset.y, offset.x)
            scaleX = scale +
                maxDragScale * abs(cos(offsetAngle) * offset.x / size.maxDimension) *
                (width / height).fastCoerceAtMost(1f)
            scaleY = scale +
                maxDragScale * abs(sin(offsetAngle) * offset.y / size.maxDimension) *
                (height / width).fastCoerceAtMost(1f)
        } else {
            scaleX = lerp(1f, 1f + pressScalePx / width, progress)
            scaleY = scale
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LiquidGlassSurfaceBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: Backdrop = LocalAppBackdrop.current,
    config: GlassEffectConfig = LocalGlassEffectConfig.current,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    shape: CornerBasedShape = CircleShape,
    highlightAlpha: Float = 0.30f,
    pressScaleDp: Dp = 3.5.dp,
    sheenAlpha: Float = 0.10f,
    spotAlpha: Float = 0.22f,
    fallbackColor: Color = config.surfaceTintColor,
    outerShadow: Boolean = true,
    enabled: Boolean = true,
    dimWhenDisabled: Boolean = true,
    animatePress: Boolean = LocalKeyBounceEnabled.current,
    pressDelayMillis: Long = 0L,
    handlePointerClick: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val animationScope = rememberCoroutineScope()
    val interactiveHighlight = remember(animationScope, sheenAlpha, spotAlpha, pressDelayMillis) {
        InteractiveHighlight(
            animationScope = animationScope,
            sheenAlpha = sheenAlpha,
            spotAlpha = spotAlpha,
            pressDelayMillis = pressDelayMillis,
        )
    }
    val disabledAlphaState = animateFloatAsState(
        targetValue = if (enabled || !dimWhenDisabled) 1f else 0.38f,
        animationSpec = tween(durationMillis = 180),
        label = "liquidGlassSurfaceDisabledAlpha",
    )

    val interactiveLayerBlock = rememberInteractiveLayerBlock(interactiveHighlight, pressScaleDp)

    Box(
        modifier = modifier
            .graphicsLayer { alpha = disabledAlphaState.value }
            .liquidGlassSurface(
                config = config,
                shape = shape,
                highlightAlpha = highlightAlpha,
                outerShadow = outerShadow && (enabled || !dimWhenDisabled),
                backdrop = backdrop,
                layerBlock = if (enabled && animatePress) interactiveLayerBlock else null,
                fallbackColor = fallbackColor,
            )
            .then(
                if (!handlePointerClick) {
                    Modifier
                } else if (onLongClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                } else {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onClick,
                    )
                }
            )
            .then(if (enabled) interactiveHighlight.gestureModifier else Modifier),
        contentAlignment = contentAlignment,
    ) {
        if (enabled) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(shape)
                    .then(interactiveHighlight.modifier)
            )
        }
        content()
    }
}

internal fun wcagContrastRatio(fg: Color, bg: Color): Float {
    val l1 = fg.luminance()
    val l2 = bg.luminance()
    val lighter = maxOf(l1, l2)
    val darker = minOf(l1, l2)
    return (lighter + 0.05f) / (darker + 0.05f)
}

internal fun resolveAdaptiveGlassContentColor(
    preferredContentColor: Color,
    tintColor: Color,
    config: GlassEffectConfig,
    behindColor: Color,
    isDarkAppearance: Boolean,
    onSurfaceColor: Color,
): Color {
    if (!config.globalEnabled || !tintColor.isSpecified) {
        return preferredContentColor
    }
    val opacity = config.surfaceOpacity.coerceIn(0f, 1f)
    val effectiveTintAlpha = (opacity * tintColor.alpha).coerceIn(0f, 1f)
    val opaqueBehind = behindColor.copy(alpha = 1f)
    val opaqueTint = tintColor.copy(alpha = 1f)

    val usesTranslucentOnly = config.style == GlassStyle.TRANSPARENT || !isGlassSupported()
    val withBase = if (usesTranslucentOnly) {
        opaqueBehind
    } else {
        val baseSurfaceColor = if (isDarkAppearance) Color(0xFF1E1E22) else Color(0xFFFAFAFA)
        val baseFraction = if (config.style == GlassStyle.FROSTED) {
            if (isDarkAppearance) FrostedBaseAlphaDark else FrostedBaseAlphaLight
        } else {
            if (isDarkAppearance) 0.10f else 0.14f
        }
        lerp(opaqueBehind, baseSurfaceColor, baseFraction)
    }
    val effectiveSurface = lerp(withBase, opaqueTint, effectiveTintAlpha)

    val preferredContrast = wcagContrastRatio(preferredContentColor, effectiveSurface)
    val fullTintContrast = wcagContrastRatio(preferredContentColor, lerp(opaqueBehind, opaqueTint, tintColor.alpha))
    if (preferredContrast >= 3.0f || (opacity >= 0.40f && preferredContrast >= fullTintContrast * 0.85f)) {
        return preferredContentColor
    }

    val tintCandidateContrast = if (tintColor.alpha > 0.1f) wcagContrastRatio(opaqueTint, effectiveSurface) else 0f
    if (tintCandidateContrast >= 3.5f) {
        return opaqueTint
    }

    val onSurfaceContrast = wcagContrastRatio(onSurfaceColor, effectiveSurface)
    if (onSurfaceContrast >= 3.5f) {
        return onSurfaceColor
    }

    val darkInk = Color(0xFF1A1A1A)
    return if (wcagContrastRatio(darkInk, effectiveSurface) >= wcagContrastRatio(Color.White, effectiveSurface)) {
        darkInk
    } else {
        Color.White
    }
}

@Composable
fun rememberAdaptiveGlassContentColor(
    preferredContentColor: Color,
    tintColor: Color,
    config: GlassEffectConfig,
    behindColor: Color = MaterialTheme.colorScheme.background,
): Color {
    val isDark = glassUsesDarkAppearance()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val targetColor = remember(preferredContentColor, tintColor, config, behindColor, isDark, onSurface) {
        resolveAdaptiveGlassContentColor(
            preferredContentColor = preferredContentColor,
            tintColor = tintColor,
            config = config,
            behindColor = behindColor,
            isDarkAppearance = isDark,
            onSurfaceColor = onSurface,
        )
    }
    val animatedColor by animateColorAsState(
        targetValue = targetColor,
        animationSpec = tween(durationMillis = 180),
        label = "adaptiveGlassContentColor",
    )
    return animatedColor
}

@Composable
fun LiquidGlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: Backdrop = LocalAppBackdrop.current,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    shape: CornerBasedShape = CircleShape,
    tintColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    behindColor: Color = MaterialTheme.colorScheme.background,
    surfaceOpacity: Float? = null,
    highlightAlpha: Float = 0.30f,
    enabled: Boolean = true,
    dimWhenDisabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val animationScope = rememberCoroutineScope()
    val interactiveHighlight = remember(animationScope) {
        InteractiveHighlight(
            animationScope = animationScope,
            sheenAlpha = 0.10f,
            spotAlpha = 0.22f,
        )
    }
    val glassConfig = rememberAppButtonGlassConfig(
        tintColor = tintColor,
        surfaceOpacity = surfaceOpacity,
    )
    val resolvedContentColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = contentColor,
        tintColor = tintColor,
        config = glassConfig,
        behindColor = behindColor,
    )
    val disabledAlphaState = animateFloatAsState(
        targetValue = if (enabled || !dimWhenDisabled) 1f else 0.38f,
        animationSpec = tween(durationMillis = 180),
        label = "liquidGlassIconButtonDisabledAlpha",
    )

    val interactiveLayerBlock = rememberInteractiveLayerBlock(interactiveHighlight, 3.5.dp)

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .graphicsLayer { alpha = disabledAlphaState.value }
            .appButtonGlassSurface(
                config = glassConfig,
                shape = shape,
                highlightAlpha = highlightAlpha,
                backdrop = backdrop,
                layerBlock = if (enabled) interactiveLayerBlock else null,
                outerShadow = enabled || !dimWhenDisabled,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .then(if (enabled) interactiveHighlight.gestureModifier else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (enabled) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(shape)
                    .then(interactiveHighlight.modifier)
            )
        }
        CompositionLocalProvider(LocalContentColor provides resolvedContentColor) {
            content()
        }
    }
}

@Composable
fun LiquidGlassFloatingActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: Backdrop = LocalAppBackdrop.current,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    shape: CornerBasedShape = CircleShape,
    tintColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    behindColor: Color = MaterialTheme.colorScheme.background,
    surfaceOpacity: Float? = null,
    highlightAlpha: Float = 0.32f,
    content: @Composable () -> Unit,
) {
    val animationScope = rememberCoroutineScope()
    val interactiveHighlight = remember(animationScope) {
        InteractiveHighlight(
            animationScope = animationScope,
            sheenAlpha = 0.12f,
            spotAlpha = 0.24f,
        )
    }
    val glassConfig = rememberAppButtonGlassConfig(
        tintColor = tintColor,
        surfaceOpacity = surfaceOpacity,
    )
    val resolvedContentColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = contentColor,
        tintColor = tintColor,
        config = glassConfig,
        behindColor = behindColor,
    )

    val interactiveLayerBlock = rememberInteractiveLayerBlock(interactiveHighlight, 3.dp)

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 56.dp, minHeight = 56.dp)
            .appButtonGlassSurface(
                config = glassConfig,
                shape = shape,
                highlightAlpha = highlightAlpha,
                backdrop = backdrop,
                layerBlock = interactiveLayerBlock,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .then(interactiveHighlight.gestureModifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(shape)
                .then(interactiveHighlight.modifier)
        )
        CompositionLocalProvider(LocalContentColor provides resolvedContentColor) {
            content()
        }
    }
}

@Composable
fun LiquidGlassExtendedFloatingActionButton(
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    text: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: Backdrop = LocalAppBackdrop.current,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    shape: CornerBasedShape = RoundedCornerShape(28.dp),
    tintColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    behindColor: Color = MaterialTheme.colorScheme.background,
    surfaceOpacity: Float? = null,
    highlightAlpha: Float = 0.32f,
) {
    val animationScope = rememberCoroutineScope()
    val interactiveHighlight = remember(animationScope) {
        InteractiveHighlight(
            animationScope = animationScope,
            sheenAlpha = 0.12f,
            spotAlpha = 0.24f,
        )
    }
    val glassConfig = rememberAppButtonGlassConfig(
        tintColor = tintColor,
        surfaceOpacity = surfaceOpacity,
    )
    val resolvedContentColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = contentColor,
        tintColor = tintColor,
        config = glassConfig,
        behindColor = behindColor,
    )

    val interactiveLayerBlock = rememberInteractiveLayerBlock(interactiveHighlight, 2.5.dp)

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 56.dp)
            .appButtonGlassSurface(
                config = glassConfig,
                shape = shape,
                highlightAlpha = highlightAlpha,
                backdrop = backdrop,
                layerBlock = interactiveLayerBlock,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .then(interactiveHighlight.gestureModifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(shape)
                .then(interactiveHighlight.modifier)
        )
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalContentColor provides resolvedContentColor) {
                icon()
                text()
            }
        }
    }
}

@Composable
fun LiquidGlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: Backdrop = LocalAppBackdrop.current,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    shape: CornerBasedShape = RoundedCornerShape(28.dp),
    tintColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    behindColor: Color = MaterialTheme.colorScheme.background,
    surfaceOpacity: Float? = null,
    highlightAlpha: Float = 0.30f,
    pressScaleDp: Dp = 1.5.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp),
    enabled: Boolean = true,
    dimWhenDisabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val animationScope = rememberCoroutineScope()
    val interactiveHighlight = remember(animationScope) {
        InteractiveHighlight(
            animationScope = animationScope,
            sheenAlpha = 0.10f,
            spotAlpha = 0.22f,
        )
    }
    val glassConfig = rememberAppButtonGlassConfig(
        tintColor = tintColor,
        surfaceOpacity = surfaceOpacity,
    )
    val resolvedContentColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = contentColor,
        tintColor = tintColor,
        config = glassConfig,
        behindColor = behindColor,
    )
    val disabledAlphaState = animateFloatAsState(
        targetValue = if (enabled || !dimWhenDisabled) 1f else 0.38f,
        animationSpec = tween(durationMillis = 180),
        label = "liquidGlassButtonDisabledAlpha",
    )

    val interactiveLayerBlock = rememberInteractiveLayerBlock(interactiveHighlight, pressScaleDp)

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .graphicsLayer { alpha = disabledAlphaState.value }
            .appButtonGlassSurface(
                config = glassConfig,
                shape = shape,
                highlightAlpha = highlightAlpha,
                backdrop = backdrop,
                layerBlock = if (enabled) interactiveLayerBlock else null,
                outerShadow = enabled || !dimWhenDisabled,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .then(if (enabled) interactiveHighlight.gestureModifier else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (enabled) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(shape)
                    .then(interactiveHighlight.modifier)
            )
        }
        Row(
            modifier = Modifier.padding(contentPadding),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalContentColor provides resolvedContentColor) {
                content()
            }
        }
    }
}
