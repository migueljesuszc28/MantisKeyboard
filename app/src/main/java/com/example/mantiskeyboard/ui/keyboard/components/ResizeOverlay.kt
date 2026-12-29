package com.example.mantiskeyboard.ui.keyboard.components

import android.content.res.Configuration

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.example.mantiskeyboard.ui.component.InteractiveHighlight
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardString
import com.example.mantiskeyboard.ui.component.LiquidGlassSurfaceBox
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.example.mantiskeyboard.ui.component.liquidGlassSurface
import com.example.mantiskeyboard.ui.component.rememberAdaptiveGlassContentColor
import com.example.mantiskeyboard.ui.component.rememberInteractiveLayerBlock
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel

@Composable
fun ResizeOverlay(
    viewModel: KeyboardViewModel,
    theme: KeyboardTheme,
    navBarBottomDp: Int = 0,
    isButtonNav: Boolean = false,
    isDockedHost: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current

    val tempHeight by viewModel.tempKeyboardHeight.collectAsState()
    val tempOffset by viewModel.tempBottomOffset.collectAsState()

    val currentLocaleFlow = remember(viewModel) { viewModel.currentLocale }
    val currentLocale by currentLocaleFlow.collectAsState("es")

    // Extraer colores adaptables directamente del tema del teclado
    val rawAccent = theme.keyShiftActiveColor
        ?: theme.individualKeyColors["ENTER"]
        ?: theme.keyboardIconTint
    val accentColor = if (rawAccent != 0) Color(rawAccent) else MaterialTheme.colorScheme.primary

    val rawPillBg = if (theme.popupBackgroundColor != 0) {
        theme.popupBackgroundColor
    } else if (theme.keyBackgroundSpecialColor != 0) {
        theme.keyBackgroundSpecialColor
    } else {
        theme.keyBackgroundColor
    }
    val controlContainerColor = if (rawPillBg != 0) Color(rawPillBg).copy(alpha = 0.95f) else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.95f)

    val rawTextColor = if (theme.popupTextColor != 0) theme.popupTextColor else theme.keyTextColor
    val controlContentColor = if (rawTextColor != 0) Color(rawTextColor) else MaterialTheme.colorScheme.onSurface

    val baseGlassConfig = LocalGlassEffectConfig.current
    val isGlassTheme = theme.id == "glass"
    val isDark = Color(theme.keyTextColor).luminance() > 0.5f
    val pillTint = remember(theme, rawPillBg, isGlassTheme, isDark) {
        when {
            isGlassTheme -> if (isDark) Color(0xFF2C2C2E) else Color(0xFFFAFAFA)
            rawPillBg != 0 -> Color(rawPillBg)
            else -> Color(0xFF2C2C2E)
        }
    }
    val controlGlassConfig = remember(baseGlassConfig, pillTint, isGlassTheme, isDark) {
        baseGlassConfig.copy(
            surfaceTintColor = pillTint,
            surfaceOpacity = if (isGlassTheme) {
                if (isDark) 0.34f else 0.45f
            } else {
                baseGlassConfig.surfaceOpacity
            }
        )
    }
    val behindColor = remember(theme) { keyboardGlassBehindColor(theme) }
    val resolvedContentColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = controlContentColor,
        tintColor = pillTint,
        config = controlGlassConfig,
        behindColor = behindColor
    )
    val resolvedAccentColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = accentColor,
        tintColor = pillTint,
        config = controlGlassConfig,
        behindColor = behindColor
    )
    val moveHighlightScope = rememberCoroutineScope()
    val moveHighlight = remember(moveHighlightScope) {
        InteractiveHighlight(
            animationScope = moveHighlightScope,
            sheenAlpha = 0.10f,
            spotAlpha = 0.22f,
            stopOnConsumed = false
        )
    }

    val shape = remember { RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp) }
    val bottomExclusionDp = (tempOffset + navBarBottomDp).dp
    val resetDesc = remember(context, currentLocale) { context.getKeyboardString(R.string.btn_reset, currentLocale) }
    val moveDesc = remember(context, currentLocale) { context.getKeyboardString(R.string.action_move, currentLocale) }
    val doneDesc = remember(context, currentLocale) { context.getKeyboardString(R.string.btn_done, currentLocale) }

    // Altura del marco verde: se deriva del motor de layout (misma fuente que KeyboardView.onMeasure), por lo que
    // sigue el ancho real, la orientación, el tipo de layout y el tamaño de tecla sin constantes duplicadas.
    val layoutType by viewModel.resizeLayoutType.collectAsState()
    val keySizePercent by viewModel.resizeKeySizePercent.collectAsState()
    val showNumberRow by viewModel.resizeShowNumberRow.collectAsState()
    val isSplitMode by viewModel.isSplitMode.collectAsState()
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val heightFactor = KeyboardLayoutEngine.heightFactorFor(tempHeight, isLandscape)

    val layoutEngine = remember { KeyboardLayoutEngine() }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter
    ) {
        val keyboardHeightPx = remember(layoutType, keySizePercent, isSplitMode, heightFactor, showNumberRow, constraints.maxWidth) {
            layoutEngine.also { engine ->
                engine.layoutType = layoutType
                engine.keyScale = keySizePercent / 100f
                engine.isSplitMode = isSplitMode
                engine.heightFactor = heightFactor
                engine.showNumberRow = showNumberRow
            }.getTotalHeight(constraints.maxWidth.toFloat(), KeyboardLayoutEngine.LayoutMode.ALPHA)
        }
        // 46.dp: barra de sugerencias sobre las teclas
        val frameHeightDp = 46.dp + with(density) { keyboardHeightPx.toDp() }

        // Capa 1: Fondo que absorbe los toques que caigan fuera de los controles sin bloquearlos
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (isDockedHost) Color.Transparent else Color.Black.copy(alpha = 0.35f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    /* Absorbe toques en el fondo de forma no invasiva */
                }
        )

        // Capa 2: Marco verde envolvente determinista con los tiradores y botones en primer plano
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = bottomExclusionDp)
                .height(frameHeightDp)
                .clip(shape)
                .border(3.dp, accentColor, shape)
                .background(if (isDockedHost) Color.Black.copy(alpha = 0.35f) else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            // Tirador superior de arrastre de altura (Top Drag Handle)
            Surface(
                shape = CircleShape,
                color = Color.Transparent,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 4.dp)
                    .size(width = 96.dp, height = 40.dp)
                    .pointerInput(viewModel, density) {
                        var dragHeightStart = 50
                        var dragHeightAccumulatedY = 0f
                        detectVerticalDragGestures(
                            onDragStart = {
                                dragHeightAccumulatedY = 0f
                                dragHeightStart = viewModel.tempKeyboardHeight.value
                            },
                            onDragEnd = {
                                viewModel.commitResizeHeightPreview()
                            },
                            onDragCancel = {
                                viewModel.commitResizeHeightPreview()
                            },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                dragHeightAccumulatedY += dragAmount
                                val deltaSteps = ((-dragHeightAccumulatedY / density.density) / 2.5f).toInt()
                                val newHeight = (dragHeightStart + deltaSteps).coerceIn(30, 100)
                                viewModel.updateTempHeight(newHeight)
                            }
                        )
                    }
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .width(56.dp)
                            .height(6.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                }
            }

            // Panel de Control Central Flotante Centrado (Restablecer | Move Pad | Listo)
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 1. Botón "Restablecer" (Solo icono centrado)
                LiquidGlassSurfaceBox(
                    onClick = {
                        viewModel.resetResizeToDefaults(isButtonNav)
                    },
                    shape = CircleShape,
                    config = controlGlassConfig,
                    highlightAlpha = 0.30f,
                    pressScaleDp = 1.5.dp,
                    fallbackColor = controlContainerColor,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = resetDesc,
                        modifier = Modifier.size(26.dp),
                        tint = resolvedContentColor
                    )
                }

                // 2. Pad de Arrastre/Movimiento Central (Botón Circular 4 Flechas)
                val moveLayerBlock = rememberInteractiveLayerBlock(moveHighlight, 3.dp)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(52.dp)
                        .liquidGlassSurface(
                            config = controlGlassConfig,
                            shape = CircleShape,
                            highlightAlpha = 0.30f,
                            layerBlock = moveLayerBlock,
                            fallbackColor = controlContainerColor
                        )
                        .pointerInput(viewModel, density) {
                            var dragOffsetStart = 0
                            var dragOffsetAccumulatedY = 0f
                            detectVerticalDragGestures(
                                onDragStart = {
                                    dragOffsetAccumulatedY = 0f
                                    dragOffsetStart = viewModel.tempBottomOffset.value
                                },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    dragOffsetAccumulatedY += dragAmount
                                    val deltaOffset = ((-dragOffsetAccumulatedY / density.density) / 2.5f).toInt()
                                    val newOffset = (dragOffsetStart + deltaOffset).coerceIn(0, 100)
                                    viewModel.updateTempBottomOffset(newOffset)
                                }
                            )
                        }
                        .then(moveHighlight.gestureModifier)
                ) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .clip(CircleShape)
                            .then(moveHighlight.modifier)
                    )
                    Icon(
                        imageVector = Icons.Default.OpenWith,
                        contentDescription = moveDesc,
                        modifier = Modifier.size(28.dp),
                        tint = resolvedAccentColor
                    )
                }

                // 3. Botón "Listo" (Solo icono centrado)
                LiquidGlassSurfaceBox(
                    onClick = {
                        viewModel.saveResizeAndExit(context)
                    },
                    shape = CircleShape,
                    config = controlGlassConfig,
                    highlightAlpha = 0.30f,
                    pressScaleDp = 1.5.dp,
                    fallbackColor = controlContainerColor,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = doneDesc,
                        modifier = Modifier.size(26.dp),
                        tint = resolvedAccentColor
                    )
                }
            }
        }
    }
}
