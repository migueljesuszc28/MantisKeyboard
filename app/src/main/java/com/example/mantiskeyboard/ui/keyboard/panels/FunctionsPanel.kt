package com.example.mantiskeyboard.ui.keyboard.panels

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.model.QuickActionIcon
import com.example.mantiskeyboard.data.model.QuickActionIconView
import com.example.mantiskeyboard.data.model.QuickActionId
import com.example.mantiskeyboard.data.model.execute
import com.example.mantiskeyboard.data.model.resolveVisuals
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardString
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.ui.component.GlassEffectConfig
import com.example.mantiskeyboard.ui.component.LiquidGlassSurfaceBox
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.example.mantiskeyboard.ui.component.liquidGlassSurface
import com.example.mantiskeyboard.ui.component.rememberAdaptiveGlassContentColor
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.ui.keyboard.components.PanelHeader
import com.example.mantiskeyboard.ui.keyboard.components.keyboardGlassBehindColor
import com.example.mantiskeyboard.ui.keyboard.components.rememberKeyBorderStroke
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

private class FunctionsDragCoordsHolder {
    var rootCoords: LayoutCoordinates? = null
    var gridCoords: LayoutCoordinates? = null
    val itemCoords = HashMap<QuickActionId, LayoutCoordinates>(16)
    val frozenGridSlotRects = ArrayList<Rect>(16)
    val barSlotCoords = HashMap<Int, LayoutCoordinates>(QuickActionId.BAR_SLOT_COUNT)
}

@Composable
fun FunctionsPanel(
    onBack: () -> Unit,
    onSettings: () -> Unit,
    theme: KeyboardTheme,
    viewModel: KeyboardViewModel? = null,
    bottomOffset: Int = 0,
    navBarBottomDp: Int = 0,
) {
    val context = LocalContext.current
    val density = LocalDensity.current

    LaunchedEffect(viewModel, context) {
        viewModel?.observeQuickActionsConfig(context)
    }

    val currentLocaleFlow = remember(viewModel) { viewModel?.currentLocale ?: MutableStateFlow("es") }
    val currentLocale by currentLocaleFlow.collectAsState()

    val isFloatingFlow = remember(viewModel) { viewModel?.isFloatingMode ?: MutableStateFlow(false) }
    val isFloatingMode by isFloatingFlow.collectAsState()

    val isSplitFlow = remember(viewModel) { viewModel?.isSplitMode ?: MutableStateFlow(false) }
    val isSplitMode by isSplitFlow.collectAsState()

    val oneHandedFlow = remember(viewModel) { viewModel?.oneHandedMode ?: MutableStateFlow(ThemeUtils.ONE_HANDED_OFF) }
    val oneHandedMode by oneHandedFlow.collectAsState()
    val isOneHandedMode = oneHandedMode != ThemeUtils.ONE_HANDED_OFF

    val incognitoFlow = remember(viewModel) { viewModel?.isIncognitoMode ?: MutableStateFlow(false) }
    val isIncognitoMode by incognitoFlow.collectAsState()

    val panelOrderFlow = remember(viewModel) {
        viewModel?.panelQuickActions ?: MutableStateFlow(QuickActionId.DEFAULT_PANEL_ORDER)
    }
    val persistedPanelOrder by panelOrderFlow.collectAsState()

    val barShortcutsFlow = remember(viewModel) {
        viewModel?.barQuickActions ?: MutableStateFlow(QuickActionId.DEFAULT_BAR_SLOTS)
    }
    val barQuickActions by barShortcutsFlow.collectAsState()

    val dataStore = remember { ThemeUtils.getDataStore(context) }
    val layoutTypeFlow = remember(viewModel) {
        viewModel?.layoutType ?: dataStore.data.map { ThemeUtils.getLayoutType(it) }
    }
    val layoutType by layoutTypeFlow.collectAsState(ThemeUtils.DEFAULT_LAYOUT_TYPE)
    val isQwerty = layoutType == "qwerty"

    // --- Estado interactivo Drag & Drop ---
    var workingPanelOrder by remember { mutableStateOf(persistedPanelOrder) }
    var initialDragOrder by remember { mutableStateOf(persistedPanelOrder) }
    var draggedAction by remember { mutableStateOf<QuickActionId?>(null) }
    var hoveredBarSlot by remember { mutableStateOf<Int?>(null) }
    var dragPointerInRoot by remember { mutableStateOf(Offset.Zero) }
    var dragTouchOffsetInItem by remember { mutableStateOf(Offset.Zero) }

    val isDragging = draggedAction != null

    // Sincronizar orden local con el StateFlow cuando no hay un arrastre activo
    LaunchedEffect(persistedPanelOrder, isDragging) {
        if (!isDragging && workingPanelOrder != persistedPanelOrder) {
            workingPanelOrder = persistedPanelOrder
        }
    }

    val coordsHolder = remember { FunctionsDragCoordsHolder() }

    val latestWorkingOrder by rememberUpdatedState(workingPanelOrder)
    val slotHitPaddingPx = with(density) { 10.dp.toPx() }
    val dragGhostHalfSizePx = with(density) { 28.dp.toPx() }

    val parentBackdrop = LocalAppBackdrop.current
    val scrollBackdrop = rememberLayerBackdrop()
    val combinedBackdrop = rememberCombinedBackdrop(parentBackdrop, scrollBackdrop)
    val isGlassTheme = theme.id == "glass"
    val isDark = Color(theme.keyTextColor).luminance() > 0.5f
    val baseGlassConfig = LocalGlassEffectConfig.current
    val glassConfig = remember(theme, baseGlassConfig) {
        val glassTint = if (theme.id == "m3_dynamic") {
            Color(theme.backgroundColor)
        } else if (isGlassTheme) {
            if (isDark) Color(0xFF2C2C2E) else Color(0xFFFAFAFA)
        } else {
            Color(theme.keyBackgroundColor)
        }
        val targetOpacity = if (isGlassTheme) {
            if (isDark) 0.28f else 0.40f
        } else {
            baseGlassConfig.surfaceOpacity
        }
        baseGlassConfig.copy(
            surfaceTintColor = glassTint,
            surfaceOpacity = targetOpacity,
            textColor = Color(theme.keyboardIconTint),
        )
    }

    val rawAccent = theme.keyShiftActiveColor
        ?: theme.individualKeyColors["ENTER"]
        ?: theme.keyboardIconTint
    val accentColor = if (rawAccent != 0) Color(rawAccent) else MaterialTheme.colorScheme.primary

    val baseThemeColor = remember(theme) {
        val bg = Color(theme.backgroundColor)
        if (bg != Color.Transparent && bg.alpha > 0.05f) {
            bg
        } else {
            if (isDark) Color(0xFF101216) else Color(0xFFF2F2F7)
        }
    }
    val topShadowMaskBrush = remember(baseThemeColor) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to baseThemeColor.copy(alpha = 0.15f),
                0.6f to baseThemeColor.copy(alpha = 0.05f),
                1.0f to Color.Transparent
            )
        )
    }
    val bottomShadowMaskBrush = remember(baseThemeColor) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color.Transparent,
                0.4f to baseThemeColor.copy(alpha = 0.05f),
                1.0f to baseThemeColor.copy(alpha = 0.15f)
            )
        )
    }

    val topPadding = 54.dp
    val bottomPadding = (70 + bottomOffset + navBarBottomDp).dp
    val scrollState = rememberScrollState()

    val tileShape = remember { RoundedCornerShape(18.dp) }
    val tileTintColor = if (isGlassTheme) glassConfig.surfaceTintColor else Color(theme.keyBackgroundColor)
    val tileGlassConfig = remember(glassConfig, tileTintColor) {
        glassConfig.copy(surfaceTintColor = tileTintColor)
    }
    val tileFallbackBgColor = remember(theme.keyBackgroundColor, theme.keysOpacity) {
        val baseColor = Color(theme.keyBackgroundColor)
        if (baseColor.alpha == 0f || baseColor == Color.Transparent) {
            Color.Transparent
        } else {
            baseColor.copy(alpha = (baseColor.alpha * theme.keysOpacity).coerceIn(0f, 1f))
        }
    }
    val tileBehindColor = remember(theme) { keyboardGlassBehindColor(theme) }
    val tileIconColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = Color(theme.keyboardIconTint),
        tintColor = tileTintColor,
        config = tileGlassConfig,
        behindColor = tileBehindColor
    )
    val tileTextColor = remember(theme.keyTextColor) { Color(theme.keyTextColor) }
    val tileBorderStroke = rememberKeyBorderStroke(theme)
    val stablePanelItems = remember(workingPanelOrder) {
        val extras = workingPanelOrder.filter { it !in QuickActionId.DEFAULT_PANEL_ORDER }
        if (extras.isEmpty()) QuickActionId.DEFAULT_PANEL_ORDER else QuickActionId.DEFAULT_PANEL_ORDER + extras
    }

    CompositionLocalProvider(
        LocalAppBackdrop provides if (glassConfig.globalEnabled) combinedBackdrop else parentBackdrop,
        LocalGlassEffectConfig provides glassConfig
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent)
                .onGloballyPositioned { coords ->
                    coordsHolder.rootCoords = coords
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (glassConfig.globalEnabled) Modifier.layerBackdrop(scrollBackdrop) else Modifier
                    )
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { coords ->
                            coordsHolder.gridCoords = coords
                        }
                        .pointerInput(viewModel) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { startOffsetInGrid ->
                                    val root = coordsHolder.rootCoords ?: return@detectDragGesturesAfterLongPress
                                    val grid = coordsHolder.gridCoords ?: return@detectDragGesturesAfterLongPress
                                    if (!root.isAttached || !grid.isAttached) return@detectDragGesturesAfterLongPress

                                    val startInRoot = root.localPositionOf(grid, startOffsetInGrid)
                                    val currentOrder = latestWorkingOrder
                                    val currentBounds = HashMap<QuickActionId, Rect>(currentOrder.size)
                                    currentOrder.forEach { id ->
                                        val itemCoords = coordsHolder.itemCoords[id]
                                        if (itemCoords != null && itemCoords.isAttached) {
                                            currentBounds[id] = root.localBoundingBoxOf(
                                                sourceCoordinates = itemCoords,
                                                clipBounds = false
                                            )
                                        }
                                    }

                                    val hitAction = currentOrder.firstOrNull { actionId ->
                                        currentBounds[actionId]?.contains(startInRoot) == true
                                    } ?: return@detectDragGesturesAfterLongPress

                                    val hitRect = currentBounds[hitAction]
                                    dragTouchOffsetInItem = if (hitRect != null) {
                                        startInRoot - hitRect.center
                                    } else {
                                        Offset.Zero
                                    }

                                    // Congelar la geometría de las casillas de la cuadrícula al inicio del gesto
                                    coordsHolder.frozenGridSlotRects.clear()
                                    currentOrder.forEach { id ->
                                        currentBounds[id]?.let { coordsHolder.frozenGridSlotRects.add(it) }
                                    }

                                    initialDragOrder = currentOrder
                                    dragPointerInRoot = startInRoot
                                    hoveredBarSlot = null
                                    draggedAction = hitAction
                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.LONG_PRESS)
                                },
                                onDrag = { change, _ ->
                                    val activeDragged = draggedAction ?: return@detectDragGesturesAfterLongPress
                                    val root = coordsHolder.rootCoords ?: return@detectDragGesturesAfterLongPress
                                    val grid = coordsHolder.gridCoords ?: return@detectDragGesturesAfterLongPress
                                    if (!root.isAttached || !grid.isAttached) return@detectDragGesturesAfterLongPress

                                    change.consume()
                                    val pointerInRoot = root.localPositionOf(grid, change.position)
                                    dragPointerInRoot = pointerInRoot

                                    // 1. Verificar si el dedo está sobre alguno de los 3 espacios de la Barra de Sugerencias
                                    val hitBarSlot = (0 until QuickActionId.BAR_SLOT_COUNT).firstOrNull { slotIdx ->
                                        val slotCoords = coordsHolder.barSlotCoords[slotIdx] ?: return@firstOrNull false
                                        if (!slotCoords.isAttached) return@firstOrNull false
                                        val rect = root.localBoundingBoxOf(
                                            sourceCoordinates = slotCoords,
                                            clipBounds = false
                                        )
                                        rect.inflate(slotHitPaddingPx).contains(pointerInRoot)
                                    }

                                    if (hitBarSlot != null) {
                                        if (hoveredBarSlot != hitBarSlot) {
                                            hoveredBarSlot = hitBarSlot
                                            // Si va a reemplazar en la barra, restaurar el orden original del panel
                                            if (workingPanelOrder != initialDragOrder) {
                                                workingPanelOrder = initialDragOrder
                                            }
                                            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.TICK)
                                        }
                                        return@detectDragGesturesAfterLongPress
                                    }

                                    if (hoveredBarSlot != null) {
                                        hoveredBarSlot = null
                                    }

                                    // 2. Verificar si el dedo está sobre otra casilla de la cuadrícula del Panel
                                    val targetGridIndex = coordsHolder.frozenGridSlotRects.indexOfFirst { slotRect ->
                                        slotRect.contains(pointerInRoot)
                                    }
                                    if (targetGridIndex != -1 && targetGridIndex in workingPanelOrder.indices) {
                                        val currentIndex = workingPanelOrder.indexOf(activeDragged)
                                        if (currentIndex != -1 && currentIndex != targetGridIndex) {
                                            workingPanelOrder = QuickActionId.moveInOrder(
                                                order = workingPanelOrder,
                                                fromIndex = currentIndex,
                                                toIndex = targetGridIndex
                                            )
                                            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.TICK)
                                        }
                                    }
                                },
                                onDragEnd = {
                                    val activeDragged = draggedAction
                                    val targetBarSlot = hoveredBarSlot
                                    if (activeDragged != null) {
                                        if (targetBarSlot != null) {
                                            workingPanelOrder = initialDragOrder
                                            viewModel?.assignBarShortcutSlot(targetBarSlot, activeDragged, context)
                                            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                        } else if (workingPanelOrder != persistedPanelOrder) {
                                            viewModel?.updatePanelQuickActionsOrder(workingPanelOrder, context)
                                            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                        }
                                    }
                                    draggedAction = null
                                    hoveredBarSlot = null
                                },
                                onDragCancel = {
                                    workingPanelOrder = initialDragOrder
                                    draggedAction = null
                                    hoveredBarSlot = null
                                }
                            )
                        }
                        .verticalScroll(scrollState, enabled = !isDragging)
                ) {
                    val columns = 4
                    val horizontalPaddingDp = 12.dp
                    val horizontalSpacingDp = 8.dp
                    val verticalSpacingDp = 16.dp
                    val cellWidthDp = ((maxWidth - horizontalPaddingDp * 2 - horizontalSpacingDp * (columns - 1)) / columns)
                        .coerceAtLeast(1.dp)
                    val horizontalPaddingPx = with(density) { horizontalPaddingDp.roundToPx() }
                    val topPaddingPx = with(density) { topPadding.roundToPx() }
                    val horizontalSpacingPx = with(density) { horizontalSpacingDp.roundToPx() }
                    val verticalSpacingPx = with(density) { verticalSpacingDp.roundToPx() }
                    val cellWidthPx = with(density) { cellWidthDp.roundToPx() }
                    val defaultRowHeightPx = with(density) { 80.dp.roundToPx() }
                    var measuredRowHeightPx by remember { mutableIntStateOf(defaultRowHeightPx) }

                    val rowCount = (workingPanelOrder.size + columns - 1) / columns
                    val totalGridHeightDp = with(density) {
                        val contentH = if (rowCount > 0) {
                            rowCount * measuredRowHeightPx + (rowCount - 1) * verticalSpacingPx
                        } else {
                            0
                        }
                        contentH.toDp()
                    } + topPadding + bottomPadding

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(totalGridHeightDp)
                    ) {
                        stablePanelItems.forEach { actionId ->
                            val slotIndex = workingPanelOrder.indexOf(actionId)
                            if (slotIndex >= 0) {
                                key(actionId.key) {
                                    val visuals = actionId.resolveVisuals(
                                        currentLocale = currentLocale,
                                        isQwerty = isQwerty,
                                        isFloatingMode = isFloatingMode,
                                        isSplitMode = isSplitMode,
                                        isOneHandedMode = isOneHandedMode,
                                        isIncognitoMode = isIncognitoMode
                                    )
                                    val isBeingDragged = draggedAction == actionId
                                    val isInSuggestionsBar = isDragging && actionId in barQuickActions

                                    val targetOffset = IntOffset(
                                        x = horizontalPaddingPx + (slotIndex % columns) * (cellWidthPx + horizontalSpacingPx),
                                        y = topPaddingPx + (slotIndex / columns) * (measuredRowHeightPx + verticalSpacingPx)
                                    )
                                    val offsetAnim = remember { Animatable(targetOffset, IntOffset.VectorConverter) }
                                    var lastSlotIndex by remember { mutableIntStateOf(slotIndex) }

                                    LaunchedEffect(targetOffset, slotIndex) {
                                        if (lastSlotIndex != slotIndex) {
                                            lastSlotIndex = slotIndex
                                            offsetAnim.animateTo(
                                                targetValue = targetOffset,
                                                animationSpec = spring(
                                                    dampingRatio = 0.78f,
                                                    stiffness = 520f
                                                )
                                            )
                                        } else if (offsetAnim.value != targetOffset) {
                                            offsetAnim.snapTo(targetOffset)
                                        }
                                    }

                                    Box(
                                        modifier = Modifier
                                            .width(cellWidthDp)
                                            .offset { offsetAnim.value }
                                            .onSizeChanged { size ->
                                                if (size.height > measuredRowHeightPx) {
                                                    measuredRowHeightPx = size.height
                                                }
                                            }
                                            .onGloballyPositioned { coords ->
                                                coordsHolder.itemCoords[actionId] = coords
                                            }
                                            .alpha(if (isBeingDragged) 0.25f else 1f)
                                    ) {
                                        FunctionItem(
                                            icon = visuals.icon,
                                            label = visuals.label,
                                            clickEnabled = !isDragging,
                                            isPinnedToBarHint = isInSuggestionsBar,
                                            accentColor = accentColor,
                                            backdrop = parentBackdrop,
                                            shape = tileShape,
                                            tileGlassConfig = tileGlassConfig,
                                            fallbackBgColor = tileFallbackBgColor,
                                            iconColor = tileIconColor,
                                            textColor = tileTextColor,
                                            borderStroke = tileBorderStroke,
                                            onClick = {
                                                actionId.execute(
                                                    context = context,
                                                    viewModel = viewModel,
                                                    onSettings = onSettings
                                                )
                                            },
                                            theme = theme
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val totalBottomHazeHeight = (bottomOffset + navBarBottomDp + 16).dp
            if (totalBottomHazeHeight > 0.dp) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(totalBottomHazeHeight)
                        .background(bottomShadowMaskBrush)
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(58.dp)
                    .background(topShadowMaskBrush)
            )

            // Cabecera dinámica: alterna entre el título del panel y los 3 espacios de la Barra de Sugerencias al mantener presionado / arrastrar
            AnimatedContent(
                targetState = isDragging,
                transitionSpec = {
                    if (targetState) {
                        (fadeIn(tween(160, easing = FastOutSlowInEasing)) +
                            slideInVertically(
                                initialOffsetY = { -it / 2 },
                                animationSpec = spring(dampingRatio = 0.78f, stiffness = 500f)
                            )).togetherWith(
                            fadeOut(tween(110)) + slideOutVertically(targetOffsetY = { -it / 3 })
                        )
                    } else {
                        (fadeIn(tween(180)) + slideInVertically(initialOffsetY = { -it / 3 }))
                            .togetherWith(fadeOut(tween(130)))
                    }
                },
                label = "functions_header_or_suggestions_slots",
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
            ) { showSuggestionsSlots ->
                if (showSuggestionsSlots) {
                    SuggestionsDropBarOverlay(
                        barQuickActions = barQuickActions,
                        draggedAction = draggedAction,
                        hoveredSlot = hoveredBarSlot,
                        currentLocale = currentLocale,
                        isQwerty = isQwerty,
                        isFloatingMode = isFloatingMode,
                        isSplitMode = isSplitMode,
                        theme = theme,
                        accentColor = accentColor,
                        onSlotPositioned = { slotIndex, coords ->
                            coordsHolder.barSlotCoords[slotIndex] = coords
                        }
                    )
                } else {
                    PanelHeader(
                        title = context.getKeyboardString(R.string.panel_title_functions, currentLocale),
                        theme = theme,
                        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp),
                        glassConfig = glassConfig,
                        onBack = onBack
                    )
                }
            }

            // Vista flotante del botón arrastrado siguiendo el dedo (con fade+scale suave al soltar)
            var lastDraggedAction by remember { mutableStateOf<QuickActionId?>(null) }
            var lastGhostCenter by remember { mutableStateOf(Offset.Zero) }
            val ghostExitAlpha = remember { Animatable(0f) }
            val ghostExitScale = remember { Animatable(1.12f) }

            val activeDragged = draggedAction
            val currentDragged by rememberUpdatedState(activeDragged)
            SideEffect {
                if (activeDragged != null) {
                    lastDraggedAction = activeDragged
                    lastGhostCenter = dragPointerInRoot - dragTouchOffsetInItem
                }
            }

            LaunchedEffect(activeDragged) {
                if (activeDragged != null) {
                    ghostExitAlpha.snapTo(1f)
                    ghostExitScale.snapTo(1.12f)
                } else if (lastDraggedAction != null) {
                    try {
                        coroutineScope {
                            launch {
                                ghostExitScale.animateTo(0.86f, tween(110, easing = FastOutSlowInEasing))
                            }
                            launch {
                                ghostExitAlpha.animateTo(0f, tween(95))
                            }
                        }
                    } finally {
                        if (currentDragged == null) {
                            lastDraggedAction = null
                        }
                    }
                }
            }

            val visibleGhostAction = activeDragged ?: lastDraggedAction
            if (visibleGhostAction != null) {
                val draggedVisuals = visibleGhostAction.resolveVisuals(
                    currentLocale = currentLocale,
                    isQwerty = isQwerty,
                    isFloatingMode = isFloatingMode,
                    isSplitMode = isSplitMode,
                    isOneHandedMode = isOneHandedMode,
                    isIncognitoMode = isIncognitoMode
                )
                val activeDragScaleState: State<Float> = animateFloatAsState(
                    targetValue = if (hoveredBarSlot != null) 0.92f else 1.12f,
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 550f),
                    label = "drag_ghost_scale"
                )

                FloatingDraggedQuickAction(
                    icon = draggedVisuals.icon,
                    theme = theme,
                    accentColor = accentColor,
                    modifier = Modifier.graphicsLayer {
                        val targetCenter = if (activeDragged != null) {
                            dragPointerInRoot - dragTouchOffsetInItem
                        } else {
                            lastGhostCenter
                        }
                        val targetDragScale = if (activeDragged == null) {
                            ghostExitScale.value
                        } else {
                            activeDragScaleState.value
                        }
                        translationX = targetCenter.x - dragGhostHalfSizePx
                        translationY = targetCenter.y - dragGhostHalfSizePx
                        scaleX = targetDragScale
                        scaleY = targetDragScale
                        alpha = if (activeDragged != null) 1f else ghostExitAlpha.value
                    }
                )
            }
        }
    }
}

/**
 * Representación interactiva de la Barra de Sugerencias (3 espacios centrales) que aparece en la
 * franja superior del Panel de Funciones al mantener presionado o arrastrar un acceso rápido.
 */
@Composable
private fun SuggestionsDropBarOverlay(
    barQuickActions: List<QuickActionId>,
    draggedAction: QuickActionId?,
    hoveredSlot: Int?,
    currentLocale: String,
    isQwerty: Boolean,
    isFloatingMode: Boolean,
    isSplitMode: Boolean,
    theme: KeyboardTheme,
    accentColor: Color,
    onSlotPositioned: (Int, LayoutCoordinates) -> Unit
) {
    val iconTint = Color(theme.keyboardIconTint)
    val previewSlots = remember(barQuickActions, draggedAction, hoveredSlot) {
        if (draggedAction != null && hoveredSlot != null) {
            QuickActionId.assignSlot(barQuickActions, hoveredSlot, draggedAction)
        } else {
            barQuickActions
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Icono lateral izquierdo atenuado para mantener exactamente la misma geometría que SuggestionsBarSection
        Box(
            modifier = Modifier
                .size(42.dp)
                .alpha(0.38f),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Extension,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(22.dp)
            )
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (slotIndex in 0 until QuickActionId.BAR_SLOT_COUNT) {
                val slotAction = previewSlots.getOrElse(slotIndex) {
                    QuickActionId.DEFAULT_BAR_SLOTS[slotIndex]
                }
                val visuals = slotAction.resolveVisuals(
                    currentLocale = currentLocale,
                    isQwerty = isQwerty,
                    isFloatingMode = isFloatingMode,
                    isSplitMode = isSplitMode
                )
                val isHovered = hoveredSlot == slotIndex

                DropTargetShortcutCapsule(
                    icon = visuals.icon,
                    contentDescription = visuals.label,
                    isHovered = isHovered,
                    theme = theme,
                    accentColor = accentColor,
                    modifier = Modifier
                        .weight(1f)
                        .onGloballyPositioned { coords ->
                            onSlotPositioned(slotIndex, coords)
                        }
                )
            }
        }

        // Icono lateral derecho atenuado para simetría exacta con el micrófono de SuggestionsBarSection
        Box(
            modifier = Modifier
                .size(42.dp)
                .alpha(0.38f),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Mic,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun DropTargetShortcutCapsule(
    icon: QuickActionIcon,
    contentDescription: String,
    isHovered: Boolean,
    theme: KeyboardTheme,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val scale by animateFloatAsState(
        targetValue = if (isHovered) 1.08f else 1.0f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 550f),
        label = "drop_slot_scale"
    )

    val shape = remember { RoundedCornerShape(18.dp) }
    val baseGlassConfig = LocalGlassEffectConfig.current
    val capsuleTint = if (isHovered) accentColor else baseGlassConfig.surfaceTintColor
    val capsuleOpacity = if (isHovered) {
        0.32f
    } else {
        (baseGlassConfig.surfaceOpacity * 0.85f).coerceIn(0.12f, 1f)
    }
    val capsuleConfig = remember(baseGlassConfig, capsuleTint, capsuleOpacity) {
        baseGlassConfig.copy(
            surfaceTintColor = capsuleTint,
            surfaceOpacity = capsuleOpacity
        )
    }

    val baseColor = Color(theme.keyBackgroundColor)
    val fallbackBgColor = if (isHovered) {
        accentColor.copy(alpha = 0.24f)
    } else if (baseColor.alpha == 0f || baseColor == Color.Transparent) {
        Color(theme.keyboardIconTint).copy(alpha = 0.10f)
    } else {
        baseColor.copy(alpha = (baseColor.alpha * theme.keysOpacity * 0.90f).coerceIn(0.18f, 1f))
    }

    val borderStroke = if (isHovered) {
        BorderStroke(1.8.dp, accentColor)
    } else {
        BorderStroke(1.dp, accentColor.copy(alpha = 0.45f))
    }

    val iconColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = if (isHovered) accentColor else Color(theme.keyboardIconTint),
        tintColor = capsuleTint,
        config = capsuleConfig,
        behindColor = keyboardGlassBehindColor(theme)
    )

    Box(
        modifier = modifier
            .height(34.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .liquidGlassSurface(
                config = capsuleConfig,
                shape = shape,
                highlightAlpha = 0.30f,
                fallbackColor = fallbackBgColor
            )
            .border(borderStroke, shape),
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

@Composable
private fun FloatingDraggedQuickAction(
    icon: QuickActionIcon,
    theme: KeyboardTheme,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val shape = remember { RoundedCornerShape(18.dp) }
    val baseGlassConfig = LocalGlassEffectConfig.current
    val dragGlassConfig = remember(baseGlassConfig) {
        baseGlassConfig.copy(
            surfaceOpacity = (baseGlassConfig.surfaceOpacity * 1.15f).coerceIn(0.25f, 0.90f)
        )
    }
    val rawBg = Color(theme.keyBackgroundColor)
    val fallbackBgColor = if (theme.id == "glass") {
        rawBg.copy(alpha = (rawBg.alpha * 1.5f).coerceIn(0.35f, 0.90f))
    } else {
        rawBg.copy(alpha = 0.96f)
    }
    val iconColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = Color(theme.keyboardIconTint),
        tintColor = dragGlassConfig.surfaceTintColor,
        config = dragGlassConfig,
        behindColor = keyboardGlassBehindColor(theme)
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(56.dp)
            .liquidGlassSurface(
                config = dragGlassConfig,
                shape = shape,
                highlightAlpha = 0.35f,
                fallbackColor = fallbackBgColor
            )
            .border(BorderStroke(1.5.dp, accentColor.copy(alpha = 0.85f)), shape)
    ) {
        QuickActionIconView(
            icon = icon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(24.dp)
        )
    }
}

@Composable
fun FunctionItem(
    icon: QuickActionIcon,
    label: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    theme: KeyboardTheme,
    clickEnabled: Boolean = true,
    isPinnedToBarHint: Boolean = false,
    accentColor: Color = Color.Unspecified,
    backdrop: Backdrop = LocalAppBackdrop.current,
    shape: RoundedCornerShape = remember { RoundedCornerShape(18.dp) },
    tileGlassConfig: GlassEffectConfig? = null,
    fallbackBgColor: Color = Color.Unspecified,
    iconColor: Color = Color.Unspecified,
    textColor: Color = Color.Unspecified,
    borderStroke: BorderStroke? = rememberKeyBorderStroke(theme),
) {
    val context = LocalContext.current
    val resolvedTileGlassConfig = tileGlassConfig ?: run {
        val baseGlassConfig = LocalGlassEffectConfig.current
        val isGlassTheme = theme.id == "glass"
        val tintColor = if (isGlassTheme) baseGlassConfig.surfaceTintColor else Color(theme.keyBackgroundColor)
        remember(baseGlassConfig, tintColor) {
            baseGlassConfig.copy(surfaceTintColor = tintColor)
        }
    }
    val resolvedFallbackBgColor = if (fallbackBgColor != Color.Unspecified) {
        fallbackBgColor
    } else {
        val baseColor = Color(theme.keyBackgroundColor)
        if (baseColor.alpha == 0f || baseColor == Color.Transparent) {
            Color.Transparent
        } else {
            baseColor.copy(alpha = (baseColor.alpha * theme.keysOpacity).coerceIn(0f, 1f))
        }
    }
    val resolvedIconColor = if (iconColor != Color.Unspecified) {
        iconColor
    } else {
        rememberAdaptiveGlassContentColor(
            preferredContentColor = Color(theme.keyboardIconTint),
            tintColor = resolvedTileGlassConfig.surfaceTintColor,
            config = resolvedTileGlassConfig,
            behindColor = keyboardGlassBehindColor(theme)
        )
    }
    val resolvedTextColor = if (textColor != Color.Unspecified) textColor else Color(theme.keyTextColor)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            LiquidGlassSurfaceBox(
                onClick = {
                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                    onClick()
                },
                onLongClick = onLongClick,
                enabled = clickEnabled,
                dimWhenDisabled = false,
                backdrop = backdrop,
                config = resolvedTileGlassConfig,
                shape = shape,
                highlightAlpha = 0.30f,
                pressScaleDp = 3.dp,
                pressDelayMillis = 75L,
                fallbackColor = resolvedFallbackBgColor,
                modifier = Modifier
                    .size(56.dp)
                    .then(
                        if (isPinnedToBarHint && accentColor != Color.Unspecified) {
                            Modifier.border(1.dp, accentColor.copy(alpha = 0.55f), shape)
                        } else if (!resolvedTileGlassConfig.globalEnabled && borderStroke != null) {
                            Modifier.border(borderStroke, shape)
                        } else {
                            Modifier
                        }
                    )
            ) {
                QuickActionIconView(
                    icon = icon,
                    contentDescription = null,
                    tint = resolvedIconColor,
                    modifier = Modifier.size(24.dp)
                )
            }

            if (isPinnedToBarHint && accentColor != Color.Unspecified) {
                Box(
                    modifier = Modifier
                        .padding(top = 5.dp, end = 5.dp)
                        .size(6.dp)
                        .background(accentColor, CircleShape)
                )
            }
        }
        Spacer(Modifier.height(6.dp))

        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = resolvedTextColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}
