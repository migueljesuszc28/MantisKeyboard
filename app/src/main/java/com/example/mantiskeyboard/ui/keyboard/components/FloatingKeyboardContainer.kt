package com.example.mantiskeyboard.ui.keyboard.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import kotlinx.coroutines.launch
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onLayoutRectChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.example.mantiskeyboard.ui.component.liquidGlass
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun FloatingKeyboardContainer(
    viewModel: KeyboardViewModel,
    theme: KeyboardTheme,
    modifier: Modifier = Modifier,
    backgroundImage: Bitmap? = null,
    recordOverlayBackdrop: Boolean = false,
    overlay: @Composable BoxScope.() -> Unit = {},
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current

    val offsetX by viewModel.floatingOffsetX.collectAsState()
    val offsetY by viewModel.floatingOffsetY.collectAsState()
    val scale by viewModel.floatingScale.collectAsState()

    var dragAccumX by remember { mutableFloatStateOf(0f) }
    var dragAccumY by remember { mutableFloatStateOf(0f) }

    var measuredCardWidthPx by remember { mutableFloatStateOf(0f) }
    var measuredCardHeightPx by remember { mutableFloatStateOf(0f) }

    // Estado para ocultado automático de los indicadores de redimensionamiento
    var lastInteractionTime by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var isHandlesVisible by remember { mutableStateOf(true) }

    LaunchedEffect(lastInteractionTime) {
        isHandlesVisible = true
        delay(3000)
        isHandlesVisible = false
    }

    fun notifyUserInteraction() {
        lastInteractionTime = System.currentTimeMillis()
    }

    val configuration = LocalConfiguration.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }

    val navBarBottomPx = with(density) { WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().toPx() }
    val statusBarTopPx = with(density) { WindowInsets.statusBars.asPaddingValues().calculateTopPadding().toPx() }

    val effectiveWidthPx = if (measuredCardWidthPx > 0f) measuredCardWidthPx else with(density) { (310f * scale).dp.toPx() }
    val effectiveHeightPx = if (measuredCardHeightPx > 0f) measuredCardHeightPx else with(density) { (260f * scale).dp.toPx() }

    val marginPx = with(density) { 8.dp.toPx() }
    val topMarginPx = marginPx + maxOf(statusBarTopPx, with(density) { 12.dp.toPx() })
    val bottomMarginPx = marginPx + maxOf(navBarBottomPx, with(density) { 32.dp.toPx() })

    val maxOffsetX = maxOf(0f, (screenWidthPx - effectiveWidthPx) / 2f - marginPx)
    val minOffsetX = -maxOffsetX
    val maxOffsetY = maxOf(0f, (screenHeightPx - effectiveHeightPx) / 2f - bottomMarginPx)
    val minOffsetY = -maxOf(0f, (screenHeightPx - effectiveHeightPx) / 2f - topMarginPx)

    // Auto-reclamp al escalar o medir la tarjeta para no salirse jamás de la pantalla
    val clampedX = offsetX.coerceIn(minOffsetX, maxOffsetX)
    val clampedY = offsetY.coerceIn(minOffsetY, maxOffsetY)
    LaunchedEffect(clampedX, clampedY) {
        if (clampedX != offsetX || clampedY != offsetY) {
            viewModel.updateFloatingPosition(clampedX, clampedY, null)
            delay(250)
            viewModel.updateFloatingPosition(clampedX, clampedY, context)
        }
    }

    var isDraggingFloating by remember { mutableStateOf(false) }
    val animOffsetX = remember { Animatable(clampedX) }
    val animOffsetY = remember { Animatable(clampedY) }

    LaunchedEffect(clampedX, clampedY, isDraggingFloating) {
        if (isDraggingFloating) {
            animOffsetX.snapTo(clampedX)
            animOffsetY.snapTo(clampedY)
        } else {
            launch {
                animOffsetX.animateTo(clampedX, spring(dampingRatio = 0.82f, stiffness = 480f))
            }
            launch {
                animOffsetY.animateTo(clampedY, spring(dampingRatio = 0.82f, stiffness = 480f))
            }
        }
    }

    var isResizingCorners by remember { mutableStateOf(false) }
    val enterProgress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        enterProgress.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.84f, stiffness = 540f)
        )
    }

    val cardShape = remember { RoundedCornerShape(20.dp) }
    val isGlassTheme = theme.id == "glass"
    val accentBlue = Color(0xFF1A73E8) // Azul de tiradores estilo Gboard

    val glassConfig = LocalGlassEffectConfig.current
    val backdrop = rememberLayerBackdrop()
    val overlayBackdrop = rememberLayerBackdrop()
    val scaledWidth by animateDpAsState(
        targetValue = (310f * scale).dp,
        animationSpec = if (isResizingCorners) snap() else spring(dampingRatio = 0.84f, stiffness = 500f),
        label = "floating_scaled_width"
    )

    var lastReportedRect by remember { mutableStateOf<android.graphics.Rect?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent),
        contentAlignment = Alignment.Center
    ) {
        // Caja de la tarjeta flotante con transformación de posición y ancho dinámico
        Box(
            modifier = Modifier
                .offset { IntOffset(animOffsetX.value.roundToInt(), animOffsetY.value.roundToInt()) }
                .graphicsLayer {
                    val p = enterProgress.value.coerceIn(0f, 1.05f)
                    alpha = enterProgress.value.coerceIn(0f, 1f)
                    val s = 0.92f + 0.08f * p
                    scaleX = s
                    scaleY = s
                }
                .width(scaledWidth)
                .wrapContentHeight()
                .padding(4.dp)
                .onSizeChanged { size ->
                    measuredCardWidthPx = size.width.toFloat()
                    measuredCardHeightPx = size.height.toFloat()
                }
                .onLayoutRectChanged(throttleMillis = 16, debounceMillis = 32) { bounds ->
                    if (!enterProgress.isRunning && enterProgress.value >= 0.99f) {
                        val b = bounds.boundsInWindow
                        val prev = lastReportedRect
                        if (prev == null ||
                            prev.left != b.left ||
                            prev.top != b.top ||
                            prev.right != b.right ||
                            prev.bottom != b.bottom
                        ) {
                            val rect = android.graphics.Rect(b.left, b.top, b.right, b.bottom)
                            lastReportedRect = rect
                            viewModel.updateFloatingCardRect(rect)
                        }
                    }
                }
        ) {
            // Tarjeta principal del teclado
            Surface(
                shape = cardShape,
                color = if (isGlassTheme) Color.Transparent else Color(theme.backgroundColor),
                tonalElevation = if (isGlassTheme) 0.dp else 8.dp,
                shadowElevation = if (isGlassTheme) 0.dp else 14.dp,
                border = if (isGlassTheme) null else BorderStroke(
                    1.5.dp,
                    Color(theme.keyStrokeColor).copy(alpha = 0.25f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight()
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (recordOverlayBackdrop) {
                                    Modifier.layerBackdrop(overlayBackdrop)
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        val img = backgroundImage
                        val backgroundImageBitmap = remember(img) {
                            if (img != null && !img.isRecycled) img.asImageBitmap() else null
                        }
                        val isDark = Color(theme.keyTextColor).luminance() > 0.5f

                        // Capa 1: Registro del Backdrop (imagen, scrim ambiental Glass o color sólido del tema)
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .clip(cardShape)
                                .layerBackdrop(backdrop)
                        ) {
                            if (backgroundImageBitmap != null) {
                                Image(
                                    bitmap = backgroundImageBitmap,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(cardShape)
                                        .alpha(theme.backgroundOpacity),
                                    contentScale = ContentScale.Crop
                                )
                                if (!isGlassTheme) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Color(theme.backgroundColor).copy(alpha = 1f - theme.backgroundOpacity))
                                    )
                                }
                            } else if (isGlassTheme) {
                                // Compensar la ausencia de window blur (60px en modo anclado) manteniendo semitransparencia
                                val scrimColor = if (isDark) {
                                    Color(0x88101216)
                                } else {
                                    Color(0x88E5E5EA)
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(scrimColor)
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color(theme.backgroundColor))
                                )
                            }
                        }

                        CompositionLocalProvider(LocalAppBackdrop provides backdrop) {
                            // Capa 2: Muestreo del efecto Liquid Glass sobre el backdrop registrado
                            if (isGlassTheme) {
                                val rimColor = if (isDark) Color.White.copy(alpha = 0.15f) else Color.Black.copy(alpha = 0.08f)
                                val sheetConfig = glassConfig.copy(
                                    surfaceOpacity = if (isDark) 0.22f else 0.28f,
                                    surfaceTintColor = if (isDark) Color(0xFF1E222A) else Color(0xFFF2F2F7),
                                    highlightColor = rimColor
                                )
                                if (glassConfig.globalEnabled) {
                                    Box(
                                        modifier = Modifier
                                            .matchParentSize()
                                            .liquidGlass(
                                                config = sheetConfig,
                                                shape = cardShape,
                                                applyEdgeEffects = true
                                            )
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .matchParentSize()
                                            .clip(cardShape)
                                            .background(sheetConfig.surfaceTintColor.copy(alpha = if (isDark) 0.82f else 0.88f))
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                // Contenido del teclado (Sugerencias, Teclado, Paneles)
                                content()

                                // Barra inferior de arrastre (Pill Handle estilo Gboard)
                                Spacer(modifier = Modifier.height(2.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(28.dp)
                                        .pointerInput(Unit) {
                                            detectTapGestures(
                                                onDoubleTap = {
                                                    notifyUserInteraction()
                                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                                    viewModel.resetFloatingPosition(context)
                                                }
                                            )
                                        }
                                        .pointerInput(Unit) {
                                            detectDragGestures(
                                                onDragStart = {
                                                    isDraggingFloating = true
                                                    notifyUserInteraction()
                                                    dragAccumX = offsetX
                                                    dragAccumY = offsetY
                                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                                },
                                                onDrag = { change, dragAmount ->
                                                    notifyUserInteraction()
                                                    change.consume()
                                                    dragAccumX = (dragAccumX + dragAmount.x).coerceIn(minOffsetX, maxOffsetX)
                                                    dragAccumY = (dragAccumY + dragAmount.y).coerceIn(minOffsetY, maxOffsetY)
                                                    viewModel.updateFloatingPosition(dragAccumX, dragAccumY)
                                                },
                                                onDragEnd = {
                                                    isDraggingFloating = false
                                                    notifyUserInteraction()
                                                    viewModel.updateFloatingPosition(dragAccumX, dragAccumY, context)
                                                },
                                                onDragCancel = {
                                                    isDraggingFloating = false
                                                }
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(48.dp)
                                            .height(5.dp)
                                            .background(
                                                Color(theme.keyTextColor).copy(alpha = 0.40f),
                                                CircleShape
                                            )
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                            }
                        }
                    }

                    CompositionLocalProvider(LocalAppBackdrop provides overlayBackdrop) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .clip(cardShape)
                        ) {
                            overlay()
                        }
                    }
                }
            }

            // Esquinas visuales de redimensionamiento en sub-composable aislado para evitar recomponer toda la tarjeta por frame
            AnimatedCornerHandlesOverlay(
                isVisible = isHandlesVisible,
                accentColor = accentBlue,
                onResizeActiveChange = { active ->
                    isResizingCorners = active
                    if (!active) {
                        viewModel.updateFloatingScale(viewModel.floatingScale.value, context)
                    }
                },
                onResizeScaleDelta = { scaleDelta ->
                    notifyUserInteraction()
                    val newScale = (viewModel.floatingScale.value + scaleDelta).coerceIn(0.60f, 1.25f)
                    viewModel.updateFloatingScale(newScale, context = null)
                },
                modifier = Modifier.matchParentSize()
            )
        }
    }
}

@Composable
private fun AnimatedCornerHandlesOverlay(
    isVisible: Boolean,
    accentColor: Color,
    onResizeActiveChange: (Boolean) -> Unit,
    onResizeScaleDelta: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val handleAlphaState = animateFloatAsState(
        targetValue = if (isVisible) 1f else 0f,
        animationSpec = tween(durationMillis = if (isVisible) 220 else 180),
        label = "handles_alpha"
    )
    val handleScaleState = animateFloatAsState(
        targetValue = if (isVisible) 1f else 0.6f,
        animationSpec = if (isVisible) {
            spring(dampingRatio = 0.72f, stiffness = 500f)
        } else {
            tween(durationMillis = 180)
        },
        label = "handles_scale"
    )
    val hasVisibleAlpha by remember {
        derivedStateOf { handleAlphaState.value > 0f }
    }
    if (isVisible || hasVisibleAlpha) {
        CornerHandlesOverlay(
            accentColor = accentColor,
            onResizeActiveChange = onResizeActiveChange,
            onResizeScaleDelta = onResizeScaleDelta,
            modifier = modifier.graphicsLayer {
                alpha = handleAlphaState.value
                scaleX = handleScaleState.value
                scaleY = handleScaleState.value
            }
        )
    }
}

@Composable
private fun CornerHandlesOverlay(
    accentColor: Color,
    onResizeActiveChange: (Boolean) -> Unit,
    onResizeScaleDelta: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val strokeWidthPx = with(LocalDensity.current) { 3.5.dp.toPx() }
    val cornerSizePx = with(LocalDensity.current) { 16.dp.toPx() }
    val currentOnResizeActiveChange by rememberUpdatedState(onResizeActiveChange)
    val currentOnResizeScaleDelta by rememberUpdatedState(onResizeScaleDelta)
    val blPath = remember { Path() }
    val brPath = remember { Path() }
    val tlPath = remember { Path() }
    val trPath = remember { Path() }

    Box(
        modifier = modifier
    ) {
        // Esquina Inferior Izquierda (Bottom-Left)
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset(x = (-12).dp, y = 12.dp)
                .size(24.dp)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { currentOnResizeActiveChange(true) },
                        onDragEnd = { currentOnResizeActiveChange(false) },
                        onDragCancel = { currentOnResizeActiveChange(false) }
                    ) { change, dragAmount ->
                        change.consume()
                        currentOnResizeScaleDelta((-dragAmount.x + dragAmount.y) * 0.002f)
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                blPath.reset()
                blPath.moveTo(0f, 0f)
                blPath.lineTo(0f, size.height - cornerSizePx)
                blPath.quadraticTo(0f, size.height, cornerSizePx, size.height)
                blPath.lineTo(size.width, size.height)
                drawPath(
                    path = blPath,
                    color = accentColor,
                    style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
                )
            }
        }

        // Esquina Inferior Derecha (Bottom-Right)
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 12.dp, y = 12.dp)
                .size(24.dp)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { currentOnResizeActiveChange(true) },
                        onDragEnd = { currentOnResizeActiveChange(false) },
                        onDragCancel = { currentOnResizeActiveChange(false) }
                    ) { change, dragAmount ->
                        change.consume()
                        currentOnResizeScaleDelta((dragAmount.x + dragAmount.y) * 0.002f)
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                brPath.reset()
                brPath.moveTo(size.width - cornerSizePx, size.height)
                brPath.quadraticTo(size.width, size.height, size.width, size.height - cornerSizePx)
                brPath.lineTo(size.width, 0f)
                drawPath(
                    path = brPath,
                    color = accentColor,
                    style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
                )
            }
        }

        // Esquina Superior Izquierda (Top-Left)
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(x = (-12).dp, y = (-12).dp)
                .size(24.dp)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { currentOnResizeActiveChange(true) },
                        onDragEnd = { currentOnResizeActiveChange(false) },
                        onDragCancel = { currentOnResizeActiveChange(false) }
                    ) { change, dragAmount ->
                        change.consume()
                        currentOnResizeScaleDelta((-dragAmount.x - dragAmount.y) * 0.002f)
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                tlPath.reset()
                tlPath.moveTo(0f, size.height)
                tlPath.lineTo(0f, cornerSizePx)
                tlPath.quadraticTo(0f, 0f, cornerSizePx, 0f)
                tlPath.lineTo(size.width, 0f)
                drawPath(
                    path = tlPath,
                    color = accentColor,
                    style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
                )
            }
        }

        // Esquina Superior Derecha (Top-Right)
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 12.dp, y = (-12).dp)
                .size(24.dp)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { currentOnResizeActiveChange(true) },
                        onDragEnd = { currentOnResizeActiveChange(false) },
                        onDragCancel = { currentOnResizeActiveChange(false) }
                    ) { change, dragAmount ->
                        change.consume()
                        currentOnResizeScaleDelta((dragAmount.x - dragAmount.y) * 0.002f)
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                trPath.reset()
                trPath.moveTo(size.width - cornerSizePx, 0f)
                trPath.quadraticTo(size.width, 0f, size.width, cornerSizePx)
                trPath.lineTo(size.width, size.height)
                drawPath(
                    path = trPath,
                    color = accentColor,
                    style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
                )
            }
        }
    }
}
