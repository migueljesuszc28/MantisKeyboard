package com.example.mantiskeyboard.ui.keyboard

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineScope
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardString
import com.example.mantiskeyboard.logic.managers.ClipboardHistoryManager
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.service.KeyboardService
import com.example.mantiskeyboard.ui.keyboard.panels.ClipboardImageThumbnail
import com.example.mantiskeyboard.viewmodel.ClipboardMenuAnchor
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.example.mantiskeyboard.ui.component.GlassEffectConfig
import com.example.mantiskeyboard.ui.component.InteractiveHighlight
import com.example.mantiskeyboard.ui.component.LiquidGlassSurfaceBox
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.example.mantiskeyboard.ui.component.liquidGlass
import com.example.mantiskeyboard.ui.component.liquidGlassSurface
import com.example.mantiskeyboard.ui.component.rememberAdaptiveGlassContentColor
import com.example.mantiskeyboard.ui.component.rememberInteractiveLayerBlock
import com.example.mantiskeyboard.ui.component.rememberSavedGlassEffectConfig
import com.example.mantiskeyboard.ui.keyboard.components.FloatingKeyboardContainer
import com.example.mantiskeyboard.ui.keyboard.components.KeyboardLayoutEngine
import com.example.mantiskeyboard.ui.keyboard.components.LocalKeyBounceEnabled
import com.example.mantiskeyboard.ui.keyboard.components.LocalKeyboardLocale
import com.example.mantiskeyboard.ui.keyboard.components.ResizeOverlay
import com.example.mantiskeyboard.ui.keyboard.components.keyboardGlassBehindColor
import com.example.mantiskeyboard.ui.keyboard.components.keyboardStringResource
import com.example.mantiskeyboard.ui.keyboard.components.rememberKeyBounceEnabled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PanelEnterEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)

private fun AnimatedContentTransitionScope<PanelOverlayMode>.panelOverlayTransitionSpec(): ContentTransform =
    when {
        initialState == PanelOverlayMode.NONE && targetState == PanelOverlayMode.FULL_PANEL -> {
            (slideInVertically(
                initialOffsetY = { (it * 0.08f).toInt() },
                animationSpec = tween(durationMillis = 190, easing = PanelEnterEasing)
            ) + scaleIn(
                initialScale = 0.975f,
                animationSpec = tween(durationMillis = 190, easing = PanelEnterEasing)
            ) + fadeIn(
                animationSpec = tween(durationMillis = 135, easing = LinearOutSlowInEasing)
            )).togetherWith(
                fadeOut(animationSpec = tween(durationMillis = 120, easing = FastOutLinearInEasing))
            )
        }
        initialState == PanelOverlayMode.FULL_PANEL && targetState == PanelOverlayMode.NONE -> {
            fadeIn(
                animationSpec = tween(durationMillis = 150, easing = PanelEnterEasing)
            ).togetherWith(
                slideOutVertically(
                    targetOffsetY = { (it * 0.06f).toInt() },
                    animationSpec = tween(durationMillis = 150, easing = FastOutLinearInEasing)
                ) + scaleOut(
                    targetScale = 0.98f,
                    animationSpec = tween(durationMillis = 150, easing = FastOutLinearInEasing)
                ) + fadeOut(
                    animationSpec = tween(durationMillis = 125, easing = FastOutLinearInEasing)
                )
            )
        }
        initialState == PanelOverlayMode.INLINE_SEARCH && targetState == PanelOverlayMode.FULL_PANEL -> {
            fadeIn(tween(150, easing = LinearOutSlowInEasing))
                .togetherWith(ExitTransition.None)
                .using(SizeTransform(clip = false))
        }
        initialState == PanelOverlayMode.FULL_PANEL && targetState == PanelOverlayMode.INLINE_SEARCH -> {
            EnterTransition.None
                .togetherWith(fadeOut(tween(120, easing = FastOutLinearInEasing)))
                .using(SizeTransform(clip = false))
        }
        else -> {
            EnterTransition.None
                .togetherWith(ExitTransition.None)
                .using(SizeTransform(clip = false))
        }
    }

@Composable
fun KeyboardScreen(viewModel: KeyboardViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val service = context as? KeyboardService
    val dataStore = ThemeUtils.getDataStore(context)
    val keyboardThemeOpt by viewModel.keyboardTheme.collectAsState()
    val keyboardTheme = keyboardThemeOpt ?: return

    val savedGlassConfig = rememberSavedGlassEffectConfig()
    val isGlassTheme = keyboardTheme.id == "glass"
    val isDark = Color(keyboardTheme.keyTextColor).luminance() > 0.5f
    val glassConfig = remember(keyboardTheme, savedGlassConfig) {
        val glassTint = if (keyboardTheme.id == "m3_dynamic") {
            Color(keyboardTheme.backgroundColor)
        } else if (isGlassTheme) {
            if (isDark) Color(0xFF2C2C2E) else Color(0xFFFAFAFA)
        } else {
            Color(keyboardTheme.keyBackgroundColor)
        }
        val targetOpacity = if (isGlassTheme) {
            if (isDark) 0.28f else 0.40f
        } else if (keyboardTheme.keysOpacity >= 0.95f) {
            savedGlassConfig.surfaceOpacity
        } else {
            (savedGlassConfig.surfaceOpacity * keyboardTheme.keysOpacity).coerceIn(0.15f, 1.0f)
        }
        savedGlassConfig.copy(
            surfaceTintColor = glassTint,
            surfaceOpacity = targetOpacity,
            textColor = Color(keyboardTheme.keyTextColor)
        )
    }
    val canRecordBackdrop = com.example.mantiskeyboard.ui.component.canRecordGlassBackdrop(glassConfig)

    val hasBackgroundImage = keyboardTheme.backgroundImageUri != null

    var backgroundBitmap by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(keyboardTheme.backgroundImageUri, keyboardTheme.backgroundBlur) {
        val bgUri = keyboardTheme.backgroundImageUri
        if (bgUri != null) {
            val finalBitmap = withContext(Dispatchers.IO) {
                val loaded = ThemeUtils.loadBitmapFromUri(context, bgUri) ?: return@withContext null
                if (keyboardTheme.backgroundBlur > 0f) {
                    val blurred = ThemeUtils.blurBitmap(loaded, keyboardTheme.backgroundBlur)
                    if (blurred !== loaded) loaded.recycle()
                    blurred
                } else {
                    loaded
                }
            }
            backgroundBitmap = finalBitmap
        } else {
            backgroundBitmap = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            backgroundBitmap = null
            viewModel.cancelResizeMode()
        }
    }

    val density = LocalDensity.current
    val tappableBottomDp = with(density) {
        WindowInsets.tappableElement.asPaddingValues().calculateBottomPadding().value.toInt()
    }
    val navBarHeightResDp = remember(context, density) {
        val resId = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        if (resId > 0) (context.resources.getDimensionPixelSize(resId) / density.density).toInt() else 0
    }
    val navBarBottomDp = with(density) {
        val insetsNavDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().value.toInt()
        if (insetsNavDp > 0) insetsNavDp else navBarHeightResDp
    }
    val isButtonNav = remember(tappableBottomDp, navBarBottomDp) {
        if (tappableBottomDp >= 20) {
            true
        } else if (navBarBottomDp >= 40 && tappableBottomDp > 0) {
            true
        } else {
            KeyboardViewModel.isButtonNavigation(context)
        }
    }

    val defaultBottomOffset = if (isButtonNav) 0 else 30
    val storedBottomOffsetFlow = remember(dataStore) {
        dataStore.data.map { it[ThemeUtils.KEYBOARD_BOTTOM_OFFSET] }.distinctUntilChanged()
    }
    val rawStoredBottomOffset by storedBottomOffsetFlow.collectAsState(null)
    val storedBottomOffset = rawStoredBottomOffset?.let { saved ->
        if (isButtonNav && saved == 30) 0 else saved
    } ?: defaultBottomOffset

    val isResizeMode by viewModel.isResizeMode.collectAsState()
    val committedBottomOffset by viewModel.committedBottomOffset.collectAsState()

    val effectiveBottomOffset = committedBottomOffset ?: storedBottomOffset

    val currentView by viewModel.currentView.collectAsState()
    val isEmojiSearchActive by viewModel.isEmojiSearchActive.collectAsState()
    val isCredentialsSearchActive by viewModel.isCredentialsSearchActive.collectAsState()
    val editingClipboardItem by viewModel.editingClipboardItem.collectAsState()
    val isClipboardEditActive = currentView == "clipboard" && editingClipboardItem != null
    val isFullPanel = currentView == "emoji" || currentView == "credentials" || currentView == "languages" || currentView == "clipboard" || currentView == "functions" || currentView == "text_edit" || currentView == "calculator"
    val isInlineSearchOverlay = (currentView == "emoji" && isEmojiSearchActive) || (currentView == "credentials" && isCredentialsSearchActive)
    val isSearchActive = isInlineSearchOverlay || isClipboardEditActive
    val inlineSearchOverlayHeightState = animateDpAsState(
        targetValue = if (isInlineSearchOverlay) 226.dp else 46.dp,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "inline_search_overlay_height"
    )
    val panelOverlayMode = when {
        !isFullPanel -> PanelOverlayMode.NONE
        isSearchActive -> PanelOverlayMode.INLINE_SEARCH
        else -> PanelOverlayMode.FULL_PANEL
    }
    val clipboardItemWithOptions by viewModel.clipboardItemWithOptions.collectAsState()
    val clipboardMenuAnchor by viewModel.clipboardMenuAnchor.collectAsState()
    var isClipboardOverlayMounted by remember { mutableStateOf(false) }

    val isFloatingMode by viewModel.isFloatingMode.collectAsState()
    val lastFloatingModeRef = remember {
        object {
            var value: Boolean = isFloatingMode
        }
    }
    val animateDockedReturn = lastFloatingModeRef.value && !isFloatingMode
    SideEffect {
        lastFloatingModeRef.value = isFloatingMode
    }

    LaunchedEffect(Unit) {
        viewModel.loadFloatingSettings(context)
        if (viewModel.recentEmojis.value.isEmpty()) {
            val recentList = withContext(Dispatchers.IO) {
                ThemeUtils.ensureTransientDataMigrated(context)
                val json = ThemeUtils.getTransientDataStore(context).data.map { it[ThemeUtils.RECENT_EMOJIS] ?: "" }.first()
                json.split(",").filter { it.isNotEmpty() }
            }
            if (recentList.isNotEmpty()) {
                viewModel.updateRecentEmojis(recentList)
            }
        }
    }

    val glassShape = remember { RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp) }
    val keyBounceEnabled = rememberKeyBounceEnabled()

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val isWideScreen = configuration.screenWidthDp > 600
    val maxDockedWidth = if (isLandscape || isWideScreen) 580.dp else Dp.Unspecified

    val keyboardLocale by viewModel.currentLocale.collectAsState()

    val keyboardBackdrop = if (!isFloatingMode && canRecordBackdrop) {
        rememberLayerBackdrop()
    } else {
        com.kyant.backdrop.backdrops.emptyBackdrop()
    }

    CompositionLocalProvider(
        LocalKeyboardLocale provides keyboardLocale,
        LocalKeyBounceEnabled provides keyBounceEnabled,
        LocalAppBackdrop provides keyboardBackdrop,
        LocalGlassEffectConfig provides glassConfig,
        com.example.mantiskeyboard.ui.component.LocalGlassDarkAppearance provides isDark
    ) {
        if (isFloatingMode) {
            val currentLocaleFloating by viewModel.currentLocale.collectAsState()
            val learnedWordToDeleteFloating by viewModel.learnedWordToDelete.collectAsState()
            val isResizeModeFloating by viewModel.isResizeMode.collectAsState()

            FloatingKeyboardContainer(
                viewModel = viewModel,
                theme = keyboardTheme,
                modifier = Modifier.fillMaxSize(),
                backgroundImage = backgroundBitmap,
                recordOverlayBackdrop = isResizeModeFloating || clipboardItemWithOptions != null || isClipboardOverlayMounted,
                overlay = {
                    ClipboardOptionsMenuOverlay(
                        item = clipboardItemWithOptions,
                        anchor = clipboardMenuAnchor,
                        keyboardTheme = keyboardTheme,
                        currentLocale = currentLocaleFloating,
                        context = context,
                        service = service,
                        scope = scope,
                        viewModel = viewModel,
                        isFloating = true,
                        onMountedChanged = { isClipboardOverlayMounted = it },
                        modifier = Modifier.matchParentSize()
                    )

                    DeleteLearnedWordOverlay(
                        word = learnedWordToDeleteFloating,
                        keyboardTheme = keyboardTheme,
                        currentLocale = currentLocaleFloating,
                        onConfirmDelete = { word ->
                            viewModel.deleteLearnedWord(word)
                        },
                        onDismiss = {
                            viewModel.setLearnedWordToDelete(null)
                        },
                        modifier = Modifier.matchParentSize()
                    )

                    AnimatedVisibility(
                        visible = isResizeModeFloating,
                        enter = fadeIn(tween(160, easing = FastOutSlowInEasing)) + scaleIn(
                            initialScale = 0.96f,
                            animationSpec = tween(160, easing = FastOutSlowInEasing)
                        ),
                        exit = fadeOut(tween(130, easing = FastOutLinearInEasing)) + scaleOut(
                            targetScale = 0.96f,
                            animationSpec = tween(130, easing = FastOutLinearInEasing)
                        ),
                        modifier = Modifier.matchParentSize()
                    ) {
                        ResizeOverlay(
                            viewModel = viewModel,
                            theme = keyboardTheme,
                            navBarBottomDp = 0,
                            modifier = Modifier.matchParentSize()
                        )
                    }
                }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentHeight()
                ) {
                    val mainSectionAlphaState = animateFloatAsState(
                        targetValue = if (isFullPanel && !isSearchActive) 0f else 1f,
                        animationSpec = tween(
                            durationMillis = if (isFullPanel && !isSearchActive) 125 else 150,
                            easing = PanelEnterEasing
                        ),
                        label = "main_section_fade_floating"
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                val a = mainSectionAlphaState.value
                                alpha = a
                                val s = 0.985f + 0.015f * a
                                scaleX = s
                                scaleY = s
                            }
                    ) {
                        Box(modifier = Modifier.fillMaxWidth().height(46.dp)) {
                            SuggestionsBarSection(viewModel, keyboardTheme)
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .wrapContentHeight(),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            KeyboardMainSection(viewModel, keyboardTheme, hasBackgroundImage, mainSectionAlphaState)
                            androidx.compose.animation.AnimatedVisibility(
                                visible = isFullPanel && isClipboardEditActive,
                                enter = fadeIn(tween(140, easing = FastOutSlowInEasing)),
                                exit = fadeOut(tween(110, easing = FastOutLinearInEasing)),
                                modifier = Modifier.align(Alignment.TopCenter)
                            ) {
                                Box(modifier = Modifier.fillMaxWidth().wrapContentHeight()) {
                                    PanelsSection(viewModel, keyboardTheme, 0, 0, isInlineSlot = true)
                                }
                            }
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = isInlineSearchOverlay,
                        enter = fadeIn(tween(120, easing = FastOutSlowInEasing)),
                        exit = fadeOut(tween(110, easing = FastOutLinearInEasing)),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                            .clipToBounds()
                            .layout { measurable, constraints ->
                                val fullH = 226.dp.roundToPx()
                                val visibleH = inlineSearchOverlayHeightState.value.roundToPx().coerceIn(0, fullH)
                                val placeable = measurable.measure(constraints.copy(minHeight = fullH, maxHeight = fullH))
                                layout(placeable.width, visibleH) {
                                    placeable.place(0, 0)
                                }
                            }
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            PanelsSection(viewModel, keyboardTheme, 0, 0, isInlineSlot = true)
                        }
                    }

                    AnimatedContent(
                        targetState = panelOverlayMode,
                        transitionSpec = { panelOverlayTransitionSpec() },
                        label = "floating_full_panel_transition",
                        modifier = Modifier.matchParentSize()
                    ) { mode ->
                        if (mode == PanelOverlayMode.FULL_PANEL) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .clip(RoundedCornerShape(20.dp))
                            ) {
                                PanelsSection(viewModel, keyboardTheme, 0, 0)
                            }
                        }
                    }
                }
            }
        } else {
            val resizeLayoutType by viewModel.resizeLayoutType.collectAsState()
            val resizeKeySizePercent by viewModel.resizeKeySizePercent.collectAsState()
            val resizeShowNumberRow by viewModel.resizeShowNumberRow.collectAsState()
            val isSplitMode by viewModel.isSplitMode.collectAsState()
            val oneHandedMode by viewModel.oneHandedMode.collectAsState()
            val isOneHandedActive = !isSplitMode && !isResizeMode && oneHandedMode != ThemeUtils.ONE_HANDED_OFF

            var dockedHostWidthPx by remember { mutableFloatStateOf(0f) }
            val fallbackMaxWidthDp = configuration.screenWidthDp.dp
            val containerMaxWidthPx = remember(dockedHostWidthPx, maxDockedWidth, fallbackMaxWidthDp, density) {
                val availablePx = if (dockedHostWidthPx > 0f) {
                    dockedHostWidthPx
                } else {
                    with(density) { fallbackMaxWidthDp.toPx() }
                }
                if (maxDockedWidth != Dp.Unspecified) {
                    minOf(availablePx, with(density) { maxDockedWidth.toPx() })
                } else {
                    availablePx
                }
            }
            val maxResizeLayoutEngine = remember { KeyboardLayoutEngine() }
            val maxResizeContainerHeightDp = if (isResizeMode) {
                val maxHeightFactor = KeyboardLayoutEngine.heightFactorFor(100, isLandscape)
                val maxKbHeightPx = remember(
                    resizeLayoutType,
                    resizeKeySizePercent,
                    isSplitMode,
                    maxHeightFactor,
                    resizeShowNumberRow,
                    containerMaxWidthPx
                ) {
                    maxResizeLayoutEngine.also { engine ->
                        engine.layoutType = resizeLayoutType
                        engine.keyScale = resizeKeySizePercent / 100f
                        engine.isSplitMode = isSplitMode
                        engine.heightFactor = maxHeightFactor
                        engine.showNumberRow = resizeShowNumberRow
                    }.getTotalHeight(containerMaxWidthPx, KeyboardLayoutEngine.LayoutMode.ALPHA)
                }
                46.dp + with(density) { maxKbHeightPx.toDp() } + (80 + navBarBottomDp).dp
            } else {
                Dp.Unspecified
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight()
                    .onSizeChanged { size ->
                        if (size.width > 0) {
                            dockedHostWidthPx = size.width.toFloat()
                        }
                    },
                contentAlignment = Alignment.BottomCenter
            ) {

                val dockedCardHostModifier = Modifier
                    .then(if (maxDockedWidth != Dp.Unspecified) Modifier.widthIn(max = maxDockedWidth) else Modifier.fillMaxWidth())
                    .then(
                        if (isResizeMode && maxResizeContainerHeightDp != Dp.Unspecified) {
                            Modifier.height(maxResizeContainerHeightDp)
                        } else {
                            Modifier.wrapContentHeight()
                        }
                    )

                Row(
                    modifier = dockedCardHostModifier,
                    verticalAlignment = Alignment.Bottom
                ) {
                    if (isOneHandedActive && oneHandedMode == ThemeUtils.ONE_HANDED_RIGHT) {
                        OneHandedControlRail(
                            isKeyboardOnRight = true,
                            theme = keyboardTheme,
                            bottomOffsetDp = effectiveBottomOffset + navBarBottomDp,
                            onSwitchSide = { viewModel.switchOneHandedSide(context) },
                            onExpand = { viewModel.exitOneHandedMode(context) },
                            modifier = Modifier.weight(0.18f)
                        )
                    }

                Box(
                    modifier = Modifier
                        .then(if (isOneHandedActive) Modifier.weight(0.82f) else Modifier.fillMaxWidth())
                        .then(
                            if (isResizeMode && maxResizeContainerHeightDp != Dp.Unspecified) {
                                Modifier.height(maxResizeContainerHeightDp)
                            } else {
                                Modifier.wrapContentHeight()
                            }
                        ),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    val dockedOverlayBackdrop = if (canRecordBackdrop) {
                        rememberLayerBackdrop()
                    } else {
                        com.kyant.backdrop.backdrops.emptyBackdrop()
                    }
                    val shouldRecordOverlayBackdrop = canRecordBackdrop && (isResizeMode || clipboardItemWithOptions != null || isClipboardOverlayMounted)
                    val dockedEnterProgress = remember { Animatable(if (animateDockedReturn) 0f else 1f) }
                    LaunchedEffect(Unit) {
                        if (dockedEnterProgress.value < 1f) {
                            dockedEnterProgress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing)
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .wrapContentHeight()
                            .graphicsLayer {
                                val p = dockedEnterProgress.value
                                alpha = p
                                translationY = (1f - p) * 24f
                            }
                            .onSizeChanged { size ->
                                viewModel.updateDockedCardHeightPx(size.height)
                            }
                            .clip(glassShape)
                    ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .wrapContentHeight()
                            .then(
                                if (shouldRecordOverlayBackdrop && dockedOverlayBackdrop is com.kyant.backdrop.backdrops.LayerBackdrop) {
                                    Modifier.layerBackdrop(dockedOverlayBackdrop)
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                    // Capa 1: Registro del Backdrop (Imagen de fondo o Gradiente Ambiental para el tema Glass)
                    val img = backgroundBitmap
                    val backgroundImageBitmap = remember(img) {
                        if (img != null && !img.isRecycled) img.asImageBitmap() else null
                    }
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .then(
                                if (canRecordBackdrop && keyboardBackdrop is com.kyant.backdrop.backdrops.LayerBackdrop) {
                                    Modifier.layerBackdrop(keyboardBackdrop)
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        if (backgroundImageBitmap != null) {
                            Image(
                                bitmap = backgroundImageBitmap,
                                contentDescription = null,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .alpha(keyboardTheme.backgroundOpacity),
                                contentScale = ContentScale.Crop
                            )
                        if (!isGlassTheme && hasBackgroundImage) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(keyboardTheme.backgroundColor).copy(alpha = 1f - keyboardTheme.backgroundOpacity))
                            )
                        }
                    } else if (isGlassTheme) {
                        // Frosted ambient scrim so keys pop cleanly on both white and black apps
                        val scrimColor = if (isDark) {
                            Color(0x66101216)
                        } else {
                            Color(0x66E5E5EA)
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
                                .background(Color(keyboardTheme.backgroundColor))
                        )
                    }
                }

                // Capa 2: Efecto Liquid Glass Muestreando el Backdrop Registrado
                if (isGlassTheme) {
                    val sheetConfig = remember(glassConfig, isDark) {
                        val rimColor = if (isDark) Color.White.copy(alpha = 0.15f) else Color.Black.copy(alpha = 0.08f)
                        glassConfig.copy(
                            surfaceOpacity = if (isDark) 0.12f else 0.18f,
                            surfaceTintColor = if (isDark) Color(0xFF1E222A) else Color(0xFFF2F2F7),
                            highlightColor = rimColor
                        )
                    }
                    if (glassConfig.globalEnabled) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .liquidGlass(
                                    config = sheetConfig,
                                    shape = glassShape,
                                    applyEdgeEffects = true,
                                    outerShadow = false
                                )
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .clip(glassShape)
                                .background(sheetConfig.surfaceTintColor.copy(alpha = if (isDark) 0.72f else 0.80f))
                        )
                    }
                }

                val mainSectionAlphaState = animateFloatAsState(
                    targetValue = if (isFullPanel && !isSearchActive) 0f else 1f,
                    animationSpec = tween(
                        durationMillis = if (isFullPanel && !isSearchActive) 125 else 150,
                        easing = PanelEnterEasing
                    ),
                    label = "main_section_fade"
                )

                Column(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .wrapContentHeight()
                    ) {
                        // Capa 1: Columna Ancla que determina la altura total exacta (46dp + Teclado + BottomOffset)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    val a = mainSectionAlphaState.value
                                    alpha = a
                                    val s = 0.985f + 0.015f * a
                                    scaleX = s
                                    scaleY = s
                                }
                        ) {
                            Box(modifier = Modifier.fillMaxWidth().height(46.dp)) {
                                SuggestionsBarSection(viewModel, keyboardTheme)
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .wrapContentHeight(),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                KeyboardMainSection(viewModel, keyboardTheme, hasBackgroundImage, mainSectionAlphaState)
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = isFullPanel && isClipboardEditActive,
                                    enter = fadeIn(tween(140, easing = FastOutSlowInEasing)),
                                    exit = fadeOut(tween(110, easing = FastOutLinearInEasing)),
                                    modifier = Modifier.align(Alignment.TopCenter)
                                ) {
                                    Box(modifier = Modifier.fillMaxWidth().wrapContentHeight()) {
                                        PanelsSection(viewModel, keyboardTheme, effectiveBottomOffset, navBarBottomDp, isInlineSlot = true)
                                    }
                                }
                            }

                            KeyboardBottomOffsetSpacer(
                                viewModel = viewModel,
                                isResizeMode = isResizeMode,
                                baseBottomOffset = effectiveBottomOffset,
                                navBarBottomDp = navBarBottomDp
                            )
                        }

                        androidx.compose.animation.AnimatedVisibility(
                            visible = isInlineSearchOverlay,
                            enter = fadeIn(tween(120, easing = FastOutSlowInEasing)),
                            exit = fadeOut(tween(110, easing = FastOutLinearInEasing)),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .clip(glassShape)
                                .clipToBounds()
                                .layout { measurable, constraints ->
                                    val fullH = 226.dp.roundToPx()
                                    val visibleH = inlineSearchOverlayHeightState.value.roundToPx().coerceIn(0, fullH)
                                    val placeable = measurable.measure(constraints.copy(minHeight = fullH, maxHeight = fullH))
                                    layout(placeable.width, visibleH) {
                                        placeable.place(0, 0)
                                    }
                                }
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                PanelsSection(viewModel, keyboardTheme, effectiveBottomOffset, navBarBottomDp, isInlineSlot = true)
                            }
                        }

                        // Capa 2: Panel de Emojis/Credenciales/Idioma a pantalla completa con Animación Fluida y Shadow Mask
                        AnimatedContent(
                            targetState = panelOverlayMode,
                            transitionSpec = { panelOverlayTransitionSpec() },
                            label = "m3_expressive_emoji_transition",
                            modifier = Modifier.matchParentSize()
                        ) { mode ->
                            if (mode == PanelOverlayMode.FULL_PANEL) {
                                Box(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                                ) {
                                    // El Panel ocupa la altura total de la capa base
                                    PanelsSection(viewModel, keyboardTheme, effectiveBottomOffset, navBarBottomDp)
                                }
                            }
                        }
                    }
                }

                }

                CompositionLocalProvider(LocalAppBackdrop provides dockedOverlayBackdrop) {
                    val currentLocaleDocked by viewModel.currentLocale.collectAsState()
                    ClipboardOptionsMenuOverlay(
                        item = clipboardItemWithOptions,
                        anchor = clipboardMenuAnchor,
                        keyboardTheme = keyboardTheme,
                        currentLocale = currentLocaleDocked,
                        context = context,
                        service = service,
                        scope = scope,
                        viewModel = viewModel,
                        isFloating = false,
                        onMountedChanged = { isClipboardOverlayMounted = it },
                        modifier = Modifier
                            .matchParentSize()
                            .clip(glassShape)
                    )

                    val learnedWordToDeleteDocked by viewModel.learnedWordToDelete.collectAsState()
                    DeleteLearnedWordOverlay(
                        word = learnedWordToDeleteDocked,
                        keyboardTheme = keyboardTheme,
                        currentLocale = currentLocaleDocked,
                        onConfirmDelete = { word ->
                            viewModel.deleteLearnedWord(word)
                        },
                        onDismiss = {
                            viewModel.setLearnedWordToDelete(null)
                        },
                        modifier = Modifier
                            .matchParentSize()
                            .clip(glassShape)
                    )
                }
                }

                CompositionLocalProvider(LocalAppBackdrop provides dockedOverlayBackdrop) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = isResizeMode,
                        enter = fadeIn(tween(140, easing = FastOutSlowInEasing)),
                        exit = ExitTransition.None,
                        modifier = Modifier.matchParentSize()
                    ) {
                        ResizeOverlay(
                            viewModel = viewModel,
                            theme = keyboardTheme,
                            navBarBottomDp = navBarBottomDp,
                            isButtonNav = isButtonNav,
                            isDockedHost = true,
                            modifier = Modifier.matchParentSize()
                        )
                    }
                }
            }

                    if (isOneHandedActive && oneHandedMode == ThemeUtils.ONE_HANDED_LEFT) {
                        OneHandedControlRail(
                            isKeyboardOnRight = false,
                            theme = keyboardTheme,
                            bottomOffsetDp = effectiveBottomOffset + navBarBottomDp,
                            onSwitchSide = { viewModel.switchOneHandedSide(context) },
                            onExpand = { viewModel.exitOneHandedMode(context) },
                            modifier = Modifier.weight(0.18f)
                        )
                    }
                }
        }
    }
}
}

@Composable
private fun OneHandedControlRail(
    isKeyboardOnRight: Boolean,
    theme: KeyboardTheme,
    bottomOffsetDp: Int,
    onSwitchSide: () -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val glassConfig = LocalGlassEffectConfig.current
    val isDark = Color(theme.keyTextColor).luminance() > 0.5f
    val iconTint = if (theme.id == "glass") {
        if (isDark) Color.White else Color(0xFF1C1C1E)
    } else {
        Color(theme.keyboardIconTint)
    }
    val bgTint = if (theme.id == "glass") {
        if (isDark) Color(0x992C2C2E) else Color(0xB3F2F2F7)
    } else {
        Color(theme.keyBackgroundColor).copy(alpha = 0.92f)
    }

    val railBackdrop = com.kyant.backdrop.backdrops.emptyBackdrop()

    Column(
        modifier = modifier
            .padding(bottom = (bottomOffsetDp + 36).coerceAtLeast(36).dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        LiquidGlassSurfaceBox(
            onClick = {
                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                onExpand()
            },
            modifier = Modifier.size(42.dp),
            backdrop = railBackdrop,
            config = glassConfig,
            shape = androidx.compose.foundation.shape.CircleShape,
            highlightAlpha = 0.3f,
            pressScaleDp = 3.dp,
            fallbackColor = bgTint
        ) {
            Icon(
                imageVector = Icons.Default.OpenInFull,
                contentDescription = keyboardStringResource(R.string.one_handed_expand),
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
        }
        LiquidGlassSurfaceBox(
            onClick = {
                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                onSwitchSide()
            },
            modifier = Modifier.size(42.dp),
            backdrop = railBackdrop,
            config = glassConfig,
            shape = androidx.compose.foundation.shape.CircleShape,
            highlightAlpha = 0.3f,
            pressScaleDp = 3.dp,
            fallbackColor = bgTint
        ) {
            Icon(
                imageVector = if (isKeyboardOnRight) Icons.AutoMirrored.Filled.ArrowBack else Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = keyboardStringResource(R.string.one_handed_switch_side),
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

private class ClipboardRectRef {
    var rect: Rect? = null
}

@Composable
private fun ClipboardOptionsMenuOverlay(
    item: com.example.mantiskeyboard.logic.managers.ClipboardItem?,
    anchor: ClipboardMenuAnchor?,
    keyboardTheme: KeyboardTheme,
    currentLocale: String,
    context: Context,
    service: KeyboardService?,
    scope: CoroutineScope,
    viewModel: KeyboardViewModel,
    isFloating: Boolean,
    onMountedChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val lastMenuStateRef = remember {
        object {
            var item: com.example.mantiskeyboard.logic.managers.ClipboardItem? = item
            var anchor: ClipboardMenuAnchor? = anchor
        }
    }
    if (item != null) {
        lastMenuStateRef.item = item
        lastMenuStateRef.anchor = anchor
    }
    var isExitAnimating by remember { mutableStateOf(false) }

    val progressAnim = remember { Animatable(0f) }
    val previewBoundsRef = remember { ClipboardRectRef() }
    val currentOnMountedChanged by rememberUpdatedState(onMountedChanged)

    DisposableEffect(Unit) {
        onDispose { currentOnMountedChanged(false) }
    }

    LaunchedEffect(item) {
        if (item != null) {
            isExitAnimating = true
            currentOnMountedChanged(true)
            progressAnim.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.82f,
                    stiffness = 480f
                )
            )
        } else if (isExitAnimating) {
            val enteringInlineEdit = viewModel.editingClipboardItem.value != null
            progressAnim.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = if (enteringInlineEdit) 110 else 170,
                    easing = if (enteringInlineEdit) FastOutLinearInEasing else FastOutSlowInEasing
                )
            )
            isExitAnimating = false
            previewBoundsRef.rect = null
            currentOnMountedChanged(false)
        }
    }

    if (item == null && !isExitAnimating) return
    val activeItem = item ?: lastMenuStateRef.item ?: return
    val activeAnchor = if (item != null) anchor else lastMenuStateRef.anchor
    val isItemOnRight = activeAnchor?.isOnRight ?: true
    val isInteractive = item != null

    val isGlassTheme = keyboardTheme.id == "glass"
    val isDark = Color(keyboardTheme.keyTextColor).luminance() > 0.5f
    val menuBgColor = if (isGlassTheme) {
        if (isDark) Color(0xEE1E222A) else Color(0xF8FFFFFF)
    } else if (keyboardTheme.keysOpacity >= 0.95f) {
        Color(keyboardTheme.keyBackgroundColor).copy(alpha = 1.0f)
    } else {
        Color(keyboardTheme.keyBackgroundColor).copy(alpha = keyboardTheme.keysOpacity.coerceAtLeast(0.85f))
    }

    val baseGlassConfig = LocalGlassEffectConfig.current
    val menuTint = if (isGlassTheme) {
        if (isDark) Color(0xFF1E222A) else Color(0xFFFAFAFA)
    } else {
        Color(keyboardTheme.keyBackgroundColor)
    }
    val menuGlassConfig = remember(baseGlassConfig, menuTint, isGlassTheme, isDark) {
        baseGlassConfig.copy(
            surfaceTintColor = menuTint,
            surfaceOpacity = if (isGlassTheme) {
                if (isDark) 0.48f else 0.58f
            } else {
                baseGlassConfig.surfaceOpacity.coerceAtLeast(0.45f)
            }
        )
    }
    val behindScrimColor = remember(keyboardTheme) {
        lerp(keyboardGlassBehindColor(keyboardTheme), Color.Black, 0.52f)
    }
    val resolvedMenuTextColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = Color(keyboardTheme.keyTextColor),
        tintColor = menuTint,
        config = menuGlassConfig,
        behindColor = behindScrimColor
    )
    val cardShape = remember { RoundedCornerShape(18.dp) }
    val buttonShape = remember { RoundedCornerShape(15.dp) }
    val nonGlassBorderColor = remember(keyboardTheme.keyTextColor) {
        Color(keyboardTheme.keyTextColor).copy(alpha = 0.12f)
    }
    val deleteActionTint = remember(keyboardTheme.deletePressedIconColor, isDark) {
        keyboardTheme.deletePressedIconColor?.let { Color(it) }
            ?: if (isDark) Color(0xFFFF5252) else Color(0xFFD32F2F)
    }
    val density = LocalDensity.current
    val actionSlideOffsetPx = remember(density) { with(density) { 18.dp.toPx() } }
    // Si el ítem está a la derecha, los botones salen a la izquierda (deslizando desde +X hacia 0)
    // Si el ítem está a la izquierda, los botones salen a la derecha (deslizando desde -X hacia 0)
    val actionSlideDirection = if (isItemOnRight) 1f else -1f

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        // Scrim oscurecido animado solo en fase GPU (sin recomposición)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progressAnim.value.coerceIn(0f, 1f) }
                .background(Color.Black.copy(alpha = 0.52f))
                .clickable(
                    enabled = isInteractive,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { viewModel.setClipboardItemWithOptions(null) }
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (isFloating) 6.dp else 12.dp)
                .clickable(enabled = false) {},
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isFloating) 185.dp else 195.dp),
                horizontalArrangement = Arrangement.spacedBy(if (isFloating) 6.dp else 10.dp)
            ) {
                @Composable
                fun ActionsColumn() {
                    Column(
                        modifier = Modifier
                            .width(if (isFloating) 128.dp else 148.dp)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(if (isFloating) 6.dp else 7.dp)
                    ) {
                        fun Modifier.staggeredActionMotion(index: Int): Modifier = this.graphicsLayer {
                            val rawP = progressAnim.value
                            val staggerStart = index * 0.055f
                            val localP = ((rawP - staggerStart) / (1f - staggerStart)).coerceIn(0f, 1.06f)
                            val clampedLocal = localP.coerceIn(0f, 1f)
                            val s = 0.86f + 0.14f * localP
                            scaleX = s
                            scaleY = s
                            translationX = actionSlideDirection * actionSlideOffsetPx * (1f - localP)
                            alpha = clampedLocal
                        }

                        var actionIndex = 0

                        // Botón 1: Pegar
                        ClipboardMenuRow(
                            icon = Icons.AutoMirrored.Outlined.Assignment,
                            label = keyboardStringResource(R.string.menu_paste),
                            tint = resolvedMenuTextColor,
                            glassConfig = menuGlassConfig,
                            fallbackColor = menuBgColor,
                            borderColor = nonGlassBorderColor,
                            shape = buttonShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .staggeredActionMotion(actionIndex++)
                        ) {
                            if (!isInteractive) return@ClipboardMenuRow
                            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                            viewModel.onClipboardItemClick(activeItem)
                            viewModel.setClipboardItemWithOptions(null)
                        }

                        // Botón 2: Fijar / Desfijar
                        ClipboardMenuRow(
                            icon = if (activeItem.isPinned) Icons.Default.PushPin else Icons.Outlined.PushPin,
                            label = keyboardStringResource(if (activeItem.isPinned) R.string.menu_unpin else R.string.menu_pin),
                            tint = resolvedMenuTextColor,
                            glassConfig = menuGlassConfig,
                            fallbackColor = menuBgColor,
                            borderColor = nonGlassBorderColor,
                            shape = buttonShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .staggeredActionMotion(actionIndex++)
                        ) {
                            if (!isInteractive) return@ClipboardMenuRow
                            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.TICK)
                            scope.launch {
                                ClipboardHistoryManager.togglePin(context, activeItem)
                                service?.refreshClipboardHistory(triggerSuggestionsUpdate = true)
                            }
                            viewModel.setClipboardItemWithOptions(null)
                        }

                        if (!activeItem.isImage) {
                            // Botón 3: Editar
                            ClipboardMenuRow(
                                icon = Icons.Outlined.Edit,
                                label = keyboardStringResource(R.string.menu_edit),
                                tint = resolvedMenuTextColor,
                                glassConfig = menuGlassConfig,
                                fallbackColor = menuBgColor,
                                borderColor = nonGlassBorderColor,
                                shape = buttonShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .staggeredActionMotion(actionIndex++)
                            ) {
                                if (!isInteractive) return@ClipboardMenuRow
                                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.TICK)
                                viewModel.startClipboardEdit(activeItem)
                            }
                        }

                        // Botón 4: Borrar
                        ClipboardMenuRow(
                            icon = Icons.Outlined.Delete,
                            label = keyboardStringResource(R.string.menu_delete),
                            tint = deleteActionTint,
                            glassConfig = menuGlassConfig,
                            fallbackColor = menuBgColor,
                            borderColor = nonGlassBorderColor,
                            shape = buttonShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .staggeredActionMotion(actionIndex)
                        ) {
                            if (!isInteractive) return@ClipboardMenuRow
                            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.DELETE)
                            scope.launch {
                                if (service != null) {
                                    service.deleteClipboardItem(activeItem)
                                } else {
                                    ClipboardHistoryManager.deleteItem(context, activeItem)
                                }
                            }
                            viewModel.setClipboardItemWithOptions(null)
                        }
                    }
                }

                @Composable
                fun PreviewCardSlot(slotModifier: Modifier) {
                    // Contenedor estático que captura las coordenadas finales exactas (sin incluir graphicsLayer)
                    Box(
                        modifier = slotModifier.onGloballyPositioned { coords ->
                            if (coords.isAttached) {
                                previewBoundsRef.rect = coords.boundsInRoot()
                            }
                        }
                    ) {
                        // Tarjeta transformada únicamente en GPU desde el ítem origen hacia su posición final
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val p = progressAnim.value
                                    val clamped = p.coerceIn(0f, 1f)
                                    val src = activeAnchor?.boundsInRoot
                                    val dst = previewBoundsRef.rect
                                    if (src != null && dst != null && dst.width > 1f && dst.height > 1f) {
                                        val startScaleX = (src.width / dst.width).coerceIn(0.42f, 1.15f)
                                        val startScaleY = (src.height / dst.height).coerceIn(0.30f, 1.15f)
                                        val startTx = src.center.x - dst.center.x
                                        val startTy = src.center.y - dst.center.y
                                        scaleX = startScaleX + (1f - startScaleX) * p
                                        scaleY = startScaleY + (1f - startScaleY) * p
                                        translationX = startTx * (1f - p)
                                        translationY = startTy * (1f - p)
                                        alpha = (clamped / 0.28f).coerceIn(0f, 1f)
                                    } else {
                                        val s = 0.86f + 0.14f * p
                                        scaleX = s
                                        scaleY = s
                                        alpha = clamped
                                    }
                                }
                                .liquidGlassSurface(
                                    config = menuGlassConfig,
                                    shape = cardShape,
                                    highlightAlpha = 0.30f,
                                    fallbackColor = menuBgColor
                                )
                                .then(
                                    if (!menuGlassConfig.globalEnabled) {
                                        Modifier.border(
                                            1.dp,
                                            nonGlassBorderColor,
                                            cardShape
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(14.dp)
                            ) {
                                if (activeItem.isImage && !activeItem.imageUri.isNullOrEmpty()) {
                                    ClipboardImageThumbnail(
                                        imageUriString = activeItem.imageUri,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(RoundedCornerShape(12.dp))
                                    )
                                } else {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                    ) {
                                        Text(
                                            text = activeItem.text,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = resolvedMenuTextColor,
                                            lineHeight = 20.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Orden espejo dinámico según el lado donde estaba el elemento en el grid:
                // - Elemento a la derecha -> Botones a la izquierda, Vista previa a la derecha
                // - Elemento a la izquierda -> Vista previa a la izquierda, Botones a la derecha
                if (isItemOnRight) {
                    ActionsColumn()
                    PreviewCardSlot(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                } else {
                    PreviewCardSlot(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    ActionsColumn()
                }
            }
        }
    }
}

@Composable
fun ClipboardMenuRow(
    icon: ImageVector,
    label: String,
    tint: Color,
    glassConfig: GlassEffectConfig = LocalGlassEffectConfig.current,
    fallbackColor: Color = glassConfig.surfaceTintColor,
    borderColor: Color = tint.copy(alpha = 0.12f),
    shape: RoundedCornerShape = RoundedCornerShape(15.dp),
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    LiquidGlassSurfaceBox(
        onClick = onClick,
        modifier = modifier.then(
            if (!glassConfig.globalEnabled) {
                Modifier.border(1.dp, borderColor, shape)
            } else {
                Modifier
            }
        ),
        config = glassConfig,
        shape = shape,
        highlightAlpha = 0.30f,
        pressScaleDp = 3.dp,
        fallbackColor = fallbackColor,
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(19.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = label,
                color = tint,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DeleteLearnedWordOverlay(
    word: String?,
    keyboardTheme: KeyboardTheme,
    currentLocale: String,
    onConfirmDelete: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    var cachedWord by remember { mutableStateOf(word) }
    if (word != null && cachedWord != word) {
        cachedWord = word
    }
    LaunchedEffect(word) {
        if (word == null && cachedWord != null) {
            kotlinx.coroutines.delay(140L)
            cachedWord = null
        }
    }
    val activeWord = cachedWord ?: return

    val menuBgColor = if (keyboardTheme.id == "glass") {
        val isDark = Color(keyboardTheme.keyTextColor).luminance() > 0.5f
        if (isDark) Color(0xEE1E222A) else Color(0xF8FFFFFF)
    } else if (keyboardTheme.keysOpacity >= 0.95f) {
        Color(keyboardTheme.keyBackgroundColor).copy(alpha = 1.0f)
    } else {
        Color(keyboardTheme.keyBackgroundColor).copy(alpha = keyboardTheme.keysOpacity.coerceAtLeast(0.92f))
    }

    val primaryTextColor = Color(keyboardTheme.keyTextColor)
    val accentColor = Color(keyboardTheme.keyboardIconTint)
    val baseGlassConfig = LocalGlassEffectConfig.current
    val isDark = primaryTextColor.luminance() > 0.5f
    val btnShape = remember { RoundedCornerShape(10.dp) }
    val cancelTint = if (isDark) Color(0xFF2C2C2E) else Color(0xFFFAFAFA)
    val cancelGlassConfig = remember(baseGlassConfig, cancelTint) {
        baseGlassConfig.copy(
            surfaceTintColor = cancelTint,
            surfaceOpacity = baseGlassConfig.surfaceOpacity.coerceIn(0.20f, 0.55f)
        )
    }
    val cancelTextColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = primaryTextColor,
        tintColor = cancelTint,
        config = cancelGlassConfig,
        behindColor = menuBgColor
    )
    val errorColor = MaterialTheme.colorScheme.error
    val onErrorColor = MaterialTheme.colorScheme.onError
    val deleteGlassConfig = remember(baseGlassConfig, errorColor) {
        baseGlassConfig.copy(surfaceTintColor = errorColor)
    }
    val deleteTextColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = onErrorColor,
        tintColor = errorColor,
        config = deleteGlassConfig,
        behindColor = menuBgColor
    )

    AnimatedVisibility(
        visible = word != null,
        enter = fadeIn(animationSpec = tween(150, easing = FastOutSlowInEasing)),
        exit = fadeOut(animationSpec = tween(120, easing = FastOutLinearInEasing)),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onDismiss() },
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .animateEnterExit(
                        enter = scaleIn(
                            initialScale = 0.90f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        ),
                        exit = scaleOut(
                            targetScale = 0.90f,
                            animationSpec = tween(120, easing = FastOutLinearInEasing)
                        )
                    )
                    .fillMaxWidth(0.72f)
                    .wrapContentHeight()
                    .clickable(enabled = false) {},
                shape = RoundedCornerShape(16.dp),
                color = menuBgColor,
                tonalElevation = 6.dp,
                shadowElevation = 10.dp,
                border = BorderStroke(1.dp, primaryTextColor.copy(alpha = 0.15f))
            ) {
                val canRecordMenuBackdrop = com.example.mantiskeyboard.ui.component.canRecordGlassBackdrop()
                val menuBackdrop = if (canRecordMenuBackdrop) {
                    rememberLayerBackdrop()
                } else {
                    com.kyant.backdrop.backdrops.emptyBackdrop()
                }
                Box(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .then(
                                if (menuBackdrop is com.kyant.backdrop.backdrops.LayerBackdrop) {
                                    Modifier.layerBackdrop(menuBackdrop)
                                } else {
                                    Modifier
                                }
                            )
                            .background(menuBgColor)
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = null,
                                tint = errorColor,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (currentLocale == "en") "Delete suggestion?" else "¿Eliminar sugerencia?",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = primaryTextColor
                            )
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "\"$activeWord\"",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = accentColor,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        CompositionLocalProvider(LocalAppBackdrop provides menuBackdrop) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LiquidGlassSurfaceBox(
                                    onClick = onDismiss,
                                    backdrop = menuBackdrop,
                                    config = cancelGlassConfig,
                                    shape = btnShape,
                                    highlightAlpha = 0.28f,
                                    pressScaleDp = 1.5.dp,
                                    fallbackColor = menuBgColor,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(32.dp)
                                        .then(
                                            if (!cancelGlassConfig.globalEnabled) {
                                                Modifier.border(1.dp, primaryTextColor.copy(alpha = 0.25f), btnShape)
                                            } else {
                                                Modifier
                                            }
                                        )
                                ) {
                                    Text(
                                        text = if (currentLocale == "en") "Cancel" else "Cancelar",
                                        color = cancelTextColor,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                LiquidGlassSurfaceBox(
                                    onClick = { onConfirmDelete(activeWord) },
                                    backdrop = menuBackdrop,
                                    config = deleteGlassConfig,
                                    shape = btnShape,
                                    highlightAlpha = 0.30f,
                                    pressScaleDp = 1.5.dp,
                                    fallbackColor = errorColor,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(32.dp)
                                ) {
                                    Text(
                                        text = if (currentLocale == "en") "Delete" else "Eliminar",
                                        color = deleteTextColor,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyboardBottomOffsetSpacer(
    viewModel: KeyboardViewModel,
    isResizeMode: Boolean,
    baseBottomOffset: Int,
    navBarBottomDp: Int
) {
    val activeBottomOffset = if (isResizeMode) {
        val tempOffset by viewModel.tempBottomOffset.collectAsState()
        tempOffset
    } else {
        baseBottomOffset
    }
    val totalBottomSpacerHeight = activeBottomOffset + navBarBottomDp
    if (totalBottomSpacerHeight > 0) {
        Spacer(modifier = Modifier.fillMaxWidth().height(totalBottomSpacerHeight.dp))
    }
}

private enum class PanelOverlayMode {
    NONE,
    INLINE_SEARCH,
    FULL_PANEL
}