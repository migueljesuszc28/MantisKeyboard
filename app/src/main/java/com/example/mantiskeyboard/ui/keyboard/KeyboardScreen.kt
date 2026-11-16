package com.example.mantiskeyboard.ui.keyboard

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineScope
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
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
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import kotlinx.coroutines.flow.map
import com.example.mantiskeyboard.ui.component.backdrop.backdrops.rememberLayerBackdrop
import com.convx.music.ui.component.backdrop.backdrops.layerBackdrop
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.example.mantiskeyboard.ui.component.GlassEffectConfig
import com.example.mantiskeyboard.ui.component.liquidGlass
import com.example.mantiskeyboard.ui.keyboard.components.FloatingKeyboardContainer
import com.example.mantiskeyboard.ui.keyboard.components.LocalKeyBounceEnabled
import com.example.mantiskeyboard.ui.keyboard.components.LocalKeyboardLocale
import com.example.mantiskeyboard.ui.keyboard.components.ResizeOverlay
import com.example.mantiskeyboard.ui.keyboard.components.rememberKeyBounceEnabled
import com.example.mantiskeyboard.ui.keyboard.components.rememberMorphingShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun KeyboardScreen(viewModel: KeyboardViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val service = context as? KeyboardService
    val dataStore = ThemeUtils.getDataStore(context)
    val keyboardThemeOpt by viewModel.keyboardTheme.collectAsState()
    val keyboardTheme = keyboardThemeOpt ?: return

    val keyboardBackdrop = rememberLayerBackdrop()
    val glassConfigFlow = remember { ThemeUtils.getGlassEffectConfigFlow(context) }
    val savedGlassConfig by glassConfigFlow.collectAsState(initial = GlassEffectConfig())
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

    val hasBackgroundImage = keyboardTheme.backgroundImageUri != null

    var backgroundBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var blurredBitmap by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(keyboardTheme.backgroundImageUri, keyboardTheme.backgroundBlur) {
        val bgUri = keyboardTheme.backgroundImageUri
        if (bgUri != null) {
            val newBitmap = withContext(Dispatchers.IO) {
                ThemeUtils.loadBitmapFromUri(context, bgUri)
            }
            if (newBitmap != null) {
                val oldBg = backgroundBitmap
                val oldBlur = blurredBitmap

                backgroundBitmap = newBitmap
                blurredBitmap = if (keyboardTheme.backgroundBlur > 0) {
                    withContext(Dispatchers.IO) {
                        ThemeUtils.blurBitmap(newBitmap, keyboardTheme.backgroundBlur)
                    }
                } else {
                    null
                }

                oldBg?.recycle()
                oldBlur?.recycle()
            }
        } else {
            backgroundBitmap?.recycle()
            blurredBitmap?.recycle()
            backgroundBitmap = null
            blurredBitmap = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            backgroundBitmap?.recycle()
            blurredBitmap?.recycle()
            viewModel.cancelResizeMode()
        }
    }

    val density = LocalDensity.current
    val tappableBottomDp = with(density) {
        WindowInsets.tappableElement.asPaddingValues().calculateBottomPadding().value.toInt()
    }
    val navBarBottomDp = with(density) {
        val insetsNavDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().value.toInt()
        if (insetsNavDp > 0) {
            insetsNavDp
        } else {
            val resId = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
            if (resId > 0) (context.resources.getDimensionPixelSize(resId) / density.density).toInt() else 0
        }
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
    val storedBottomOffsetFlow = remember { dataStore.data.map { it[ThemeUtils.KEYBOARD_BOTTOM_OFFSET] } }
    val rawStoredBottomOffset by storedBottomOffsetFlow.collectAsState(null)
    val storedBottomOffset = rawStoredBottomOffset?.let { saved ->
        if (isButtonNav && saved == 30) 0 else saved
    } ?: defaultBottomOffset

    val isResizeMode by viewModel.isResizeMode.collectAsState()
    val tempBottomOffset by viewModel.tempBottomOffset.collectAsState()

    val effectiveBottomOffset = if (isResizeMode) tempBottomOffset else storedBottomOffset

    val currentView by viewModel.currentView.collectAsState()
    val isEmojiSearchActive by viewModel.isEmojiSearchActive.collectAsState()
    val isCredentialsSearchActive by viewModel.isCredentialsSearchActive.collectAsState()
    val editingClipboardItem by viewModel.editingClipboardItem.collectAsState()
    val isClipboardEditActive = editingClipboardItem != null
    val isFullPanel = currentView == "emoji" || currentView == "credentials" || currentView == "languages" || currentView == "clipboard" || currentView == "functions"
    val isInlineSearchOverlay = isFullPanel && (isEmojiSearchActive || isCredentialsSearchActive)
    val isSearchActive = isEmojiSearchActive || isCredentialsSearchActive || isClipboardEditActive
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

    val isFloatingMode by viewModel.isFloatingMode.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.loadFloatingSettings(context)
    }

    val glassShape = remember { RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp) }
    val keyBounceEnabled = rememberKeyBounceEnabled()

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val isWideScreen = configuration.screenWidthDp > 600
    val maxDockedWidth = if (isLandscape || isWideScreen) 580.dp else Dp.Unspecified

    val keyboardLocale by viewModel.currentLocale.collectAsState()

    CompositionLocalProvider(
        LocalKeyboardLocale provides keyboardLocale,
        LocalKeyBounceEnabled provides keyBounceEnabled,
        LocalAppBackdrop provides keyboardBackdrop,
        LocalGlassEffectConfig provides glassConfig
    ) {
        if (isFloatingMode) {
            FloatingKeyboardContainer(
                viewModel = viewModel,
                theme = keyboardTheme,
                modifier = Modifier.fillMaxSize(),
                backgroundImage = blurredBitmap ?: backgroundBitmap
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentHeight()
                ) {
                    val mainSectionAlphaState = animateFloatAsState(
                        targetValue = if (isFullPanel && !isSearchActive) 0f else 1f,
                        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
                        label = "main_section_fade_floating"
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer { alpha = mainSectionAlphaState.value }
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
                            KeyboardMainSection(viewModel, keyboardTheme, hasBackgroundImage)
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
                        transitionSpec = {
                            when {
                                initialState == PanelOverlayMode.NONE && targetState == PanelOverlayMode.FULL_PANEL -> {
                                    (slideInVertically(
                                        initialOffsetY = { (it * 0.16f).toInt() },
                                        animationSpec = spring(
                                            dampingRatio = 0.84f,
                                            stiffness = 440f
                                        )
                                    ) + fadeIn(animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing))).togetherWith(
                                        fadeOut(animationSpec = tween(150, easing = FastOutLinearInEasing))
                                    )
                                }
                                initialState == PanelOverlayMode.FULL_PANEL && targetState == PanelOverlayMode.NONE -> {
                                    fadeIn(animationSpec = tween(180, easing = FastOutSlowInEasing)).togetherWith(
                                        slideOutVertically(
                                            targetOffsetY = { (it * 0.12f).toInt() },
                                            animationSpec = tween(durationMillis = 180, easing = FastOutLinearInEasing)
                                        ) + fadeOut(animationSpec = tween(durationMillis = 170, easing = FastOutLinearInEasing))
                                    )
                                }
                                initialState == PanelOverlayMode.INLINE_SEARCH && targetState == PanelOverlayMode.FULL_PANEL -> {
                                    fadeIn(tween(160, easing = FastOutSlowInEasing))
                                        .togetherWith(ExitTransition.None)
                                        .using(SizeTransform(clip = false))
                                }
                                initialState == PanelOverlayMode.FULL_PANEL && targetState == PanelOverlayMode.INLINE_SEARCH -> {
                                    EnterTransition.None
                                        .togetherWith(fadeOut(tween(130, easing = FastOutLinearInEasing)))
                                        .using(SizeTransform(clip = false))
                                }
                                else -> {
                                    EnterTransition.None
                                        .togetherWith(ExitTransition.None)
                                        .using(SizeTransform(clip = false))
                                }
                            }
                        },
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

                    val currentLocaleFloating by viewModel.currentLocale.collectAsState()
                    ClipboardOptionsMenuOverlay(
                        item = clipboardItemWithOptions,
                        keyboardTheme = keyboardTheme,
                        currentLocale = currentLocaleFloating,
                        context = context,
                        service = service,
                        scope = scope,
                        viewModel = viewModel,
                        isFloating = true,
                        modifier = Modifier
                            .matchParentSize()
                            .clip(RoundedCornerShape(20.dp))
                    )

                    val learnedWordToDeleteFloating by viewModel.learnedWordToDelete.collectAsState()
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
                        modifier = Modifier
                            .matchParentSize()
                            .clip(RoundedCornerShape(20.dp))
                    )

                    val isResizeMode by viewModel.isResizeMode.collectAsState()
                    AnimatedVisibility(
                        visible = isResizeMode,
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
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight(),
                contentAlignment = Alignment.BottomCenter
            ) {
                Box(
                    modifier = Modifier
                        .then(if (maxDockedWidth != Dp.Unspecified) Modifier.widthIn(max = maxDockedWidth) else Modifier.fillMaxWidth())
                        .wrapContentHeight()
                        .clip(glassShape)
                ) {
                // Capa 1: Registro del Backdrop (Imagen de fondo o Gradiente Ambiental para el tema Glass)
                val img = blurredBitmap ?: backgroundBitmap
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .layerBackdrop(keyboardBackdrop)
                ) {
                    if (img != null && !img.isRecycled) {
                        Image(
                            bitmap = img.asImageBitmap(),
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
                    val rimColor = if (isDark) Color.White.copy(alpha = 0.15f) else Color.Black.copy(alpha = 0.08f)
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .liquidGlass(
                                config = glassConfig.copy(
                                    surfaceOpacity = if (isDark) 0.12f else 0.18f,
                                    surfaceTintColor = if (isDark) Color(0xFF1E222A) else Color(0xFFF2F2F7),
                                    highlightColor = rimColor
                                ),
                                shape = glassShape,
                                applyEdgeEffects = true
                            )
                    )
                }

                val mainSectionAlphaState = animateFloatAsState(
                    targetValue = if (isFullPanel && !isSearchActive) 0f else 1f,
                    animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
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
                                .graphicsLayer { alpha = mainSectionAlphaState.value }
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
                                KeyboardMainSection(viewModel, keyboardTheme, hasBackgroundImage)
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

                            val totalBottomSpacerHeight = effectiveBottomOffset + navBarBottomDp
                            if (totalBottomSpacerHeight > 0) {
                                Spacer(modifier = Modifier.fillMaxWidth().height(totalBottomSpacerHeight.dp))
                            }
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

                        // Capa 2: Panel de Emojis/Credenciales/Idioma a pantalla completa con Animación Material 3 Expressive y Shadow Mask
                        AnimatedContent(
                            targetState = panelOverlayMode,
                            transitionSpec = {
                                when {
                                    initialState == PanelOverlayMode.NONE && targetState == PanelOverlayMode.FULL_PANEL -> {
                                        (slideInVertically(
                                            initialOffsetY = { (it * 0.18f).toInt() },
                                            animationSpec = spring(
                                                dampingRatio = 0.82f,
                                                stiffness = 380f
                                            )
                                        ) + fadeIn(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing))).togetherWith(
                                            fadeOut(animationSpec = tween(160, easing = FastOutLinearInEasing))
                                        )
                                    }
                                    initialState == PanelOverlayMode.FULL_PANEL && targetState == PanelOverlayMode.NONE -> {
                                        fadeIn(animationSpec = tween(200, easing = FastOutSlowInEasing)).togetherWith(
                                            slideOutVertically(
                                                targetOffsetY = { (it * 0.12f).toInt() },
                                                animationSpec = tween(durationMillis = 190, easing = FastOutLinearInEasing)
                                            ) + fadeOut(animationSpec = tween(durationMillis = 180, easing = FastOutLinearInEasing))
                                        )
                                    }
                                    initialState == PanelOverlayMode.INLINE_SEARCH && targetState == PanelOverlayMode.FULL_PANEL -> {
                                        fadeIn(tween(160, easing = FastOutSlowInEasing))
                                            .togetherWith(ExitTransition.None)
                                            .using(SizeTransform(clip = false))
                                    }
                                    initialState == PanelOverlayMode.FULL_PANEL && targetState == PanelOverlayMode.INLINE_SEARCH -> {
                                        EnterTransition.None
                                            .togetherWith(fadeOut(tween(130, easing = FastOutLinearInEasing)))
                                            .using(SizeTransform(clip = false))
                                    }
                                    else -> {
                                        EnterTransition.None
                                            .togetherWith(ExitTransition.None)
                                            .using(SizeTransform(clip = false))
                                    }
                                }
                            },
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

                val currentLocaleDocked by viewModel.currentLocale.collectAsState()
                ClipboardOptionsMenuOverlay(
                    item = clipboardItemWithOptions,
                    keyboardTheme = keyboardTheme,
                    currentLocale = currentLocaleDocked,
                    context = context,
                    service = service,
                    scope = scope,
                    viewModel = viewModel,
                    isFloating = false,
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

                val isResizeMode by viewModel.isResizeMode.collectAsState()
                AnimatedVisibility(
                    visible = isResizeMode,
                    enter = fadeIn(tween(160, easing = FastOutSlowInEasing)) + scaleIn(
                        initialScale = 0.96f,
                        animationSpec = tween(160, easing = FastOutSlowInEasing)
                    ),
                    exit = fadeOut(tween(130, easing = FastOutLinearInEasing)) + scaleOut(
                        targetScale = 0.96f,
                        animationSpec = tween(130, easing = FastOutLinearInEasing)
                    ),
                    modifier = Modifier
                        .matchParentSize()
                        .clip(glassShape)
                ) {
                    ResizeOverlay(
                        viewModel = viewModel,
                        theme = keyboardTheme,
                        navBarBottomDp = navBarBottomDp,
                        isButtonNav = isButtonNav,
                        modifier = Modifier.matchParentSize()
                    )
                }
            }
        }
    }
}
}

@Composable
private fun ClipboardOptionsMenuOverlay(
    item: com.example.mantiskeyboard.logic.managers.ClipboardItem?,
    keyboardTheme: KeyboardTheme,
    currentLocale: String,
    context: Context,
    service: KeyboardService?,
    scope: CoroutineScope,
    viewModel: KeyboardViewModel,
    isFloating: Boolean,
    modifier: Modifier = Modifier
) {
    var lastItem by remember { mutableStateOf(item) }
    if (item != null) lastItem = item
    val activeItem = lastItem ?: return

    val menuBgColor = if (keyboardTheme.id == "glass") {
        val isDark = Color(keyboardTheme.keyTextColor).luminance() > 0.5f
        if (isDark) Color(0xEE1E222A) else Color(0xF8FFFFFF)
    } else if (keyboardTheme.keysOpacity >= 0.95f) {
        Color(keyboardTheme.keyBackgroundColor).copy(alpha = 1.0f)
    } else {
        Color(keyboardTheme.keyBackgroundColor).copy(alpha = keyboardTheme.keysOpacity.coerceAtLeast(0.85f))
    }

    AnimatedVisibility(
        visible = item != null,
        enter = fadeIn(animationSpec = tween(150, easing = FastOutSlowInEasing)),
        exit = fadeOut(animationSpec = tween(130, easing = FastOutLinearInEasing)),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { viewModel.setClipboardItemWithOptions(null) },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .animateEnterExit(
                        enter = scaleIn(
                            initialScale = 0.84f,
                            animationSpec = spring(
                                dampingRatio = 0.76f,
                                stiffness = 520f
                            )
                        ),
                        exit = scaleOut(
                            targetScale = 0.88f,
                            animationSpec = tween(120, easing = FastOutLinearInEasing)
                        )
                    )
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
                    // Columna Izquierda: Menú de Acciones estilo Gboard
                    Surface(
                        modifier = Modifier
                            .width(if (isFloating) 125.dp else 145.dp)
                            .fillMaxHeight(),
                        shape = RoundedCornerShape(18.dp),
                        color = menuBgColor,
                        tonalElevation = 6.dp,
                        shadowElevation = 12.dp,
                        border = BorderStroke(1.dp, Color(keyboardTheme.keyTextColor).copy(alpha = 0.12f))
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            // Row 1: Pegar
                            ClipboardMenuRow(
                                icon = Icons.AutoMirrored.Outlined.Assignment,
                                label = context.getKeyboardString(R.string.menu_paste, currentLocale),
                                tint = Color(keyboardTheme.keyTextColor)
                            ) {
                                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                viewModel.onClipboardItemClick(activeItem)
                                viewModel.setClipboardItemWithOptions(null)
                            }

                            HorizontalDivider(color = Color(keyboardTheme.keyTextColor).copy(alpha = 0.12f))

                            // Row 2: Fijar / Desfijar
                            ClipboardMenuRow(
                                icon = if (activeItem.isPinned) Icons.Default.PushPin else Icons.Outlined.PushPin,
                                label = if (activeItem.isPinned) context.getKeyboardString(R.string.menu_unpin, currentLocale) else context.getKeyboardString(R.string.menu_pin, currentLocale),
                                tint = Color(keyboardTheme.keyTextColor)
                            ) {
                                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.TICK)
                                scope.launch {
                                    ClipboardHistoryManager.togglePin(context, activeItem)
                                    service?.refreshClipboardHistory(triggerSuggestionsUpdate = true)
                                }
                                viewModel.setClipboardItemWithOptions(null)
                            }

                            if (!activeItem.isImage) {
                                HorizontalDivider(color = Color(keyboardTheme.keyTextColor).copy(alpha = 0.12f))

                                // Row 3: Editar
                                ClipboardMenuRow(
                                    icon = Icons.Outlined.Edit,
                                    label = context.getKeyboardString(R.string.menu_edit, currentLocale),
                                    tint = Color(keyboardTheme.keyTextColor)
                                ) {
                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.TICK)
                                    viewModel.startClipboardEdit(activeItem)
                                }
                            }

                            HorizontalDivider(color = Color(keyboardTheme.keyTextColor).copy(alpha = 0.12f))

                            // Row 4: Borrar
                            ClipboardMenuRow(
                                icon = Icons.Outlined.Delete,
                                label = context.getKeyboardString(R.string.menu_delete, currentLocale),
                                tint = Color.Red
                            ) {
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

                    // Columna Derecha: Tarjeta de Vista Previa del Texto / Imagen Copiada
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        shape = RoundedCornerShape(18.dp),
                        color = menuBgColor,
                        tonalElevation = 6.dp,
                        shadowElevation = 12.dp,
                        border = BorderStroke(1.dp, Color(keyboardTheme.keyTextColor).copy(alpha = 0.12f))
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
                                        color = Color(keyboardTheme.keyTextColor),
                                        lineHeight = 20.sp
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
fun ClipboardMenuRow(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val shape = rememberMorphingShape(
        interactionSource = interactionSource,
        restCorner = 14.dp,
        pressedCorner = 8.dp
    )
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1f,
        animationSpec = spring(
            dampingRatio = 0.6f,
            stiffness = 800f
        ),
        label = "expressive_menu_row_bounce"
    )
    val rowBgColor by animateColorAsState(
        targetValue = if (isPressed) tint.copy(alpha = 0.15f) else Color.Transparent,
        animationSpec = tween(120),
        label = "expressive_menu_row_bg"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(rowBgColor, shape = shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        )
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
    var lastWord by remember { mutableStateOf(word) }
    if (word != null) lastWord = word
    val activeWord = lastWord ?: return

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
                            tint = MaterialTheme.colorScheme.error,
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .weight(1f)
                                .height(30.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, primaryTextColor.copy(alpha = 0.25f))
                        ) {
                            Text(
                                text = if (currentLocale == "en") "Cancel" else "Cancelar",
                                color = primaryTextColor,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Button(
                            onClick = { onConfirmDelete(activeWord) },
                            modifier = Modifier
                                .weight(1f)
                                .height(30.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            )
                        ) {
                            Text(
                                text = if (currentLocale == "en") "Delete" else "Eliminar",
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

private enum class PanelOverlayMode {
    NONE,
    INLINE_SEARCH,
    FULL_PANEL
}