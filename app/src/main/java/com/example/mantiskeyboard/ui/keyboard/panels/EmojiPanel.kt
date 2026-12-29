package com.example.mantiskeyboard.ui.keyboard.panels

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.example.mantiskeyboard.ui.keyboard.components.keyboardStringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.EmojiProvider
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.service.KeyboardService
import com.example.mantiskeyboard.ui.component.GlassEffectConfig
import com.example.mantiskeyboard.ui.component.InteractiveHighlight
import com.example.mantiskeyboard.ui.component.LiquidGlassSurfaceBox
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.example.mantiskeyboard.ui.component.liquidGlassSurface
import com.example.mantiskeyboard.ui.component.rememberInteractiveLayerBlock
import com.example.mantiskeyboard.ui.component.wcagContrastRatio
import com.example.mantiskeyboard.ui.keyboard.components.EmojiSearchBar
import com.example.mantiskeyboard.ui.keyboard.components.KeyBouncePhysics
import com.example.mantiskeyboard.ui.keyboard.components.LayoutRegistry
import com.example.mantiskeyboard.ui.keyboard.components.LocalKeyBounceEnabled
import com.example.mantiskeyboard.ui.keyboard.components.keyboardGlassButtonFallbackColor
import com.example.mantiskeyboard.ui.keyboard.components.rememberKeyboardPanelIconColor
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import androidx.datastore.preferences.core.edit
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private enum class EmojiPanelTab { EMOJIS, KAOMOJIS, SYMBOLS }

private const val RECENT_SYMBOLS_DELIMITER = "\u001F"
private const val MAX_RECENT_SYMBOLS = 24

private val KAOMOJI_CATEGORIES: List<Pair<Int, List<String>>> = listOf(
    R.string.kaomoji_cat_happy to listOf(
        "(◕‿◕)", "(⌒‿⌒)", "(◠‿◠)", "(*^▽^*)", "(ﾉ◕ヮ◕)ﾉ*:･ﾟ✧", "(≧▽≦)", "ヽ(^o^)丿", "(´▽`ʃ♡ƪ)"
    ),
    R.string.kaomoji_cat_love to listOf(
        "(♥ω♥*)", "(｡♥‿♥｡)", "(づ￣ ³￣)づ", "(っ˘з(˘⌣˘ )", "( ˘ ³˘)♥", "(●♡∀♡)", "(✿ ♥‿♥)", "♡(˃͈ દ ˂͈ ༶ )"
    ),
    R.string.kaomoji_cat_sad to listOf(
        "(╥﹏╥)", "(;´д｀)", "(ಥ﹏ಥ)", "(｡•́︿•̀｡)", "(っ- ‸ – ς)", "( T_T)", "(｡T ω T｡)", "(;_;)"
    ),
    R.string.kaomoji_cat_surprised to listOf(
        "(⊙_⊙;)", "(°o°)", "(ﾟДﾟ)", "Σ(°△°|||)", "ヽ(°〇°)ﾉ", "(O_O;)", "(°ロ°)!", "(⊙_☉)"
    ),
    R.string.kaomoji_cat_angry to listOf(
        "(╯°□°）╯︵ ┻━┻", "(╬ಠ益ಠ)", "(¬_¬)", "(ಠ_ಠ)", "(ง'̀-'́)ง", "(҂` ﾛ ´)凸", "(ノಠ益ಠ)ノ", "┻━┻ ︵ヽ(`Д´)ﾉ︵ ┻━┻"
    ),
    R.string.kaomoji_cat_classic to listOf(
        "¯\\_(ツ)_/¯", "( ͡° ͜ʖ ͡°)", "ʕ•ᴥ•ʔ", "(づ｡◕‿‿◕｡)づ", "┬─┬ ノ( ゜-゜ノ)", "(☞ﾟヮﾟ)☞", "☜(ﾟヮﾟ☜)", "(•_•) ( •_•)>⌐■-■ (⌐■_■)"
    )
)

private val SYMBOL_CATEGORIES: List<Pair<Int, List<String>>> = listOf(
    R.string.symbol_cat_arrows to listOf(
        "←", "→", "↑", "↓", "↔", "↕", "↖", "↗", "↘", "↙", "↵", "⇧", "⇥", "⇤", "⇒", "⇐", "⇔", "➔"
    ),
    R.string.symbol_cat_math to listOf(
        "±", "×", "÷", "≠", "≈", "≤", "≥", "∞", "√", "π", "∑", "∆", "°", "‰", "½", "¼", "¾", "²", "³", "µ"
    ),
    R.string.symbol_cat_currency to listOf(
        "$", "€", "£", "¥", "¢", "₿", "₹", "₩", "₽", "₺", "₱", "₫", "¤"
    ),
    R.string.symbol_cat_bullets to listOf(
        "•", "·", "‣", "◦", "★", "☆", "✓", "✗", "✔", "✘", "♥", "♦", "♣", "♠", "©", "®", "™", "§", "¶", "†", "‡", "№", "…"
    ),
    R.string.symbol_cat_special to LayoutRegistry.specialSymbols.distinct(),
    R.string.symbol_cat_extra to LayoutRegistry.extraSymbols.distinct()
)

private val EmptyStringFlow = MutableStateFlow("")
private val EmptyBooleanFlow = MutableStateFlow(false)
private val EmptyStringListFlow = MutableStateFlow<List<String>>(emptyList())
private val EmptyStringMapFlow = MutableStateFlow<Map<String, String>>(emptyMap())
private val EmptyEmojiGridFlow = MutableStateFlow<List<EmojiProvider.EmojiGridItem>>(emptyList())

@Composable
fun EmojiPanel(
    onEmojiSelected: (String) -> Unit,
    onBack: () -> Unit,
    theme: KeyboardTheme,
    viewModel: KeyboardViewModel? = null,
    bottomOffset: Int = 0,
    navBarBottomDp: Int = 0,
    isInlineSlot: Boolean = false
) {
    val context = LocalContext.current
    val searchQuery by (viewModel?.emojiSearchQuery ?: EmptyStringFlow).collectAsState()
    val isEmojiSearchActive by (viewModel?.isEmojiSearchActive ?: EmptyBooleanFlow).collectAsState()
    val effectiveInlineSearch = isEmojiSearchActive || isInlineSlot
    val stickyVariants by (viewModel?.stickyEmojiVariants ?: EmptyStringMapFlow).collectAsState()
    val emojiList by (viewModel?.filteredEmojiList ?: EmptyEmojiGridFlow).collectAsState()
    val recentSymbols by (viewModel?.recentSymbols ?: EmptyStringListFlow).collectAsState()
    var isEmojiLongPressActive by remember { mutableStateOf(false) }
    var activeTab by remember { mutableStateOf(EmojiPanelTab.EMOJIS) }

    val parentBackdrop = LocalAppBackdrop.current
    val scrollBackdrop = rememberLayerBackdrop()
    val combinedBackdrop = rememberCombinedBackdrop(parentBackdrop, scrollBackdrop)
    val baseGlassConfig = LocalGlassEffectConfig.current
    val isGlassTheme = theme.id == "glass"
    val isDark = Color(theme.keyTextColor).luminance() > 0.5f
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
            textColor = Color(theme.keyboardIconTint)
        )
    }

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
                0.3f to baseThemeColor.copy(alpha = 0.40f),
                1.0f to baseThemeColor.copy(alpha = 0.82f)
            )
        )
    }

    val initialLongPress = remember(context) {
        ThemeUtils.getCachedPrefs()?.get(ThemeUtils.LONG_PRESS_DURATION) ?: 259
    }
    val longPressTimeoutFlow = remember(context) {
        ThemeUtils.getDataStore(context).data
            .map { it[ThemeUtils.LONG_PRESS_DURATION] ?: 259 }
            .distinctUntilChanged()
    }
    val longPressTimeoutMs by longPressTimeoutFlow.collectAsState(initialLongPress)

    LaunchedEffect(Unit) {
        // Camino rápido: si EmojiProvider ya se precargó en segundo plano y los recientes ya están en ViewModel, 0 IO
        if (!EmojiProvider.isLoaded.value) {
            withContext(Dispatchers.IO) {
                EmojiProvider.ensureCatalogReady(context.applicationContext)
            }
            // Terminar índice de búsqueda bilingüe en segundo plano sin bloquear el grid visible
            launch(Dispatchers.IO) {
                EmojiProvider.initialize(context.applicationContext)
            }
        }
        if (viewModel != null && viewModel.recentEmojis.value.isEmpty()) {
            val savedEmojis = withContext(Dispatchers.IO) {
                ThemeUtils.ensureTransientDataMigrated(context)
                val transientPrefs = ThemeUtils.getTransientDataStore(context).data.first()
                (transientPrefs[ThemeUtils.RECENT_EMOJIS] ?: "").split(",").filter { it.isNotEmpty() }
            }
            if (savedEmojis.isNotEmpty()) {
                viewModel.updateRecentEmojis(savedEmojis)
            } else {
                viewModel.ensureEmojiListPopulated()
            }
        } else {
            viewModel?.ensureEmojiListPopulated()
        }
    }

    LaunchedEffect(activeTab) {
        if (activeTab == EmojiPanelTab.SYMBOLS) {
            viewModel?.loadRecentSymbolsIfNeeded(context, RECENT_SYMBOLS_DELIMITER)
        }
    }

    LaunchedEffect(isEmojiSearchActive, effectiveInlineSearch) {
        isEmojiLongPressActive = false
        if (effectiveInlineSearch) {
            activeTab = EmojiPanelTab.EMOJIS
        }
    }

    val gridState = rememberLazyGridState()
    val kaomojiGridState = rememberLazyGridState()
    val symbolsGridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val animationsEnabled = LocalInspectionMode.current || ValueAnimator.areAnimatorsEnabled()
    val gridTransitionAlpha = remember { Animatable(1f) }
    val gridTransitionOffsetY = remember { Animatable(0f) }

    LaunchedEffect(gridState.isScrollInProgress) {
        if (gridState.isScrollInProgress) {
            val service = context as? KeyboardService
            service?.mKeyboardView?.hidePopup()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            isEmojiLongPressActive = false
            viewModel?.commitPendingRecentEmojis()
            val service = context as? KeyboardService
            service?.mKeyboardView?.hidePopup()
        }
    }

    val currentCategoryIndex by remember(emojiList) {
        derivedStateOf {
            val visibleItems = gridState.layoutInfo.visibleItemsInfo
            val targetIndex = visibleItems.firstOrNull { item ->
                // Ignora filas que ya quedaron ocultas bajo la barra de búsqueda superior
                item.offset.y + (item.size.height / 2) >= 0
            }?.index ?: visibleItems.firstOrNull()?.index ?: gridState.firstVisibleItemIndex

            if (targetIndex >= emojiList.size) 0
            else {
                when (val currentItem = emojiList.getOrNull(targetIndex)) {
                    is EmojiProvider.EmojiGridItem.Header -> currentItem.categoryIndex
                    is EmojiProvider.EmojiGridItem.Emoji -> currentItem.categoryIndex
                    null -> 0
                }
            }
        }
    }
    var pendingCategoryIndex by remember { mutableStateOf<Int?>(null) }
    var pinnedCategoryIndex by remember { mutableStateOf<Int?>(null) }
    var isProgrammaticScroll by remember { mutableStateOf(false) }
    var categoryScrollJob by remember { mutableStateOf<Job?>(null) }
    var categoryScrollToken by remember { mutableIntStateOf(0) }
    val selectedCategoryTabIndex = pendingCategoryIndex ?: pinnedCategoryIndex ?: currentCategoryIndex

    LaunchedEffect(gridState) {
        snapshotFlow { gridState.isScrollInProgress }
            .collect { inProgress ->
                if (inProgress && !isProgrammaticScroll) {
                    pinnedCategoryIndex = null
                }
            }
    }

    LaunchedEffect(searchQuery) {
        if (searchQuery.isNotEmpty()) {
            categoryScrollJob?.cancel()
            pendingCategoryIndex = null
            pinnedCategoryIndex = null
            isProgrammaticScroll = false
            gridTransitionAlpha.snapTo(1f)
            gridTransitionOffsetY.snapTo(0f)
        }
    }

    LaunchedEffect(currentCategoryIndex) {
        viewModel?.commitPendingRecentEmojis()
    }

    val canRecordScrollBackdrop = com.example.mantiskeyboard.ui.component.canRecordGlassBackdrop(glassConfig)
    CompositionLocalProvider(
        LocalAppBackdrop provides if (canRecordScrollBackdrop) combinedBackdrop else parentBackdrop,
        LocalGlassEffectConfig provides glassConfig
    ) {
        Box(
            modifier = Modifier.fillMaxSize()
        ) {
        Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (canRecordScrollBackdrop) Modifier.layerBackdrop(scrollBackdrop) else Modifier
                    )
            ) {
                CompositionLocalProvider(LocalAppBackdrop provides parentBackdrop) {
                    val showModeTabs = !effectiveInlineSearch && searchQuery.isEmpty()
                    val topPadding = 52.dp
                    val bottomPadding = if (effectiveInlineSearch) 8.dp else (70 + bottomOffset + navBarBottomDp).dp
                    val hostView = LocalView.current
                    val viewConfiguration = LocalViewConfiguration.current
                    val keyboardService = context as? KeyboardService
                    val sharedTrianglePath = remember { Path() }
                    val variationIndicatorColor = remember(theme.keyTextColor) {
                        Color(theme.keyTextColor).copy(alpha = 0.3f)
                    }
                    val tileBgColor = remember(theme, isDark) {
                        val keyBg = Color(theme.keyBackgroundColor)
                        if (keyBg != Color.Transparent && keyBg.alpha > 0.08f) {
                            keyBg.copy(alpha = keyBg.alpha.coerceAtMost(0.85f))
                        } else {
                            if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.07f)
                        }
                    }

                    val displayedTab = if (showModeTabs) activeTab else EmojiPanelTab.EMOJIS
                    AnimatedContent(
                        targetState = displayedTab,
                        modifier = Modifier.fillMaxSize(),
                        transitionSpec = {
                            if (!animationsEnabled) {
                                fadeIn(snap()) togetherWith fadeOut(snap())
                            } else {
                                val movingForward = targetState.ordinal > initialState.ordinal
                                val enterOffset: (Int) -> Int = { width ->
                                    val shift = (width * 0.14f).roundToInt()
                                    if (movingForward) shift else -shift
                                }
                                val exitOffset: (Int) -> Int = { width ->
                                    val shift = (width * 0.14f).roundToInt()
                                    if (movingForward) -shift else shift
                                }
                                (slideInHorizontally(
                                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                                    initialOffsetX = enterOffset
                                ) + fadeIn(
                                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
                                ) + scaleIn(
                                    initialScale = 0.96f,
                                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                                )) togetherWith (slideOutHorizontally(
                                    animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
                                    targetOffsetX = exitOffset
                                ) + fadeOut(
                                    animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing)
                                ) + scaleOut(
                                    targetScale = 0.96f,
                                    animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)
                                ))
                            }
                        },
                        label = "emoji_panel_tab_transition"
                    ) { tab ->
                        when (tab) {
                            EmojiPanelTab.KAOMOJIS -> {
                            LazyVerticalGrid(
                                state = kaomojiGridState,
                                columns = GridCells.Adaptive(minSize = 110.dp),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 8.dp,
                                    end = 8.dp,
                                    top = topPadding,
                                    bottom = bottomPadding
                                ),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                KAOMOJI_CATEGORIES.forEach { (titleRes, itemsList) ->
                                    item(
                                        key = "kaomoji_hdr_$titleRes",
                                        span = { GridItemSpan(maxLineSpan) },
                                        contentType = "header"
                                    ) {
                                        EmojiHeader(name = keyboardStringResource(titleRes), theme = theme)
                                    }
                                    items(itemsList, key = { "kao_${titleRes}_$it" }, contentType = { "kaomoji" }) { kaomoji ->
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(40.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(tileBgColor)
                                                .clickable {
                                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                                    onEmojiSelected(kaomoji)
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = kaomoji,
                                                color = Color(theme.keyTextColor),
                                                fontSize = 13.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                            EmojiPanelTab.SYMBOLS -> {
                            val onSymbolPick: (String) -> Unit = { sym ->
                                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                onEmojiSelected(sym)
                                viewModel?.saveRecentSymbol(context, sym, RECENT_SYMBOLS_DELIMITER, MAX_RECENT_SYMBOLS)
                            }
                            LazyVerticalGrid(
                                state = symbolsGridState,
                                columns = GridCells.Adaptive(minSize = 46.dp),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 8.dp,
                                    end = 8.dp,
                                    top = topPadding,
                                    bottom = bottomPadding
                                ),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (recentSymbols.isNotEmpty()) {
                                    item(
                                        key = "sym_hdr_recent",
                                        span = { GridItemSpan(maxLineSpan) },
                                        contentType = "header"
                                    ) {
                                        EmojiHeader(name = keyboardStringResource(R.string.symbol_cat_recent), theme = theme)
                                    }
                                    items(recentSymbols, key = { "sym_recent_$it" }, contentType = { "symbol" }) { sym ->
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(42.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(tileBgColor)
                                                .clickable { onSymbolPick(sym) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = sym,
                                                color = Color(theme.keyTextColor),
                                                fontSize = 18.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                                SYMBOL_CATEGORIES.forEach { (titleRes, symbols) ->
                                    item(
                                        key = "sym_hdr_$titleRes",
                                        span = { GridItemSpan(maxLineSpan) },
                                        contentType = "header"
                                    ) {
                                        EmojiHeader(name = keyboardStringResource(titleRes), theme = theme)
                                    }
                                    items(symbols, key = { "sym_${titleRes}_$it" }, contentType = { "symbol" }) { sym ->
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(42.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(tileBgColor)
                                                .clickable { onSymbolPick(sym) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = sym,
                                                color = Color(theme.keyTextColor),
                                                fontSize = 18.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }
                        }
                            EmojiPanelTab.EMOJIS -> {
                        val emojiBounceEnabled = LocalKeyBounceEnabled.current &&
                            (LocalInspectionMode.current || ValueAnimator.areAnimatorsEnabled())
                        val emojiTextStyle = remember {
                            TextStyle(
                                fontSize = 35.sp,
                                lineHeight = 42.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                        val stableOnLongPressActiveChange = remember {
                            { active: Boolean -> isEmojiLongPressActive = active }
                        }
                        val currentOnEmojiSelected by rememberUpdatedState(onEmojiSelected)
                        val stableOnEmojiSelected = remember(viewModel, context) {
                            { finalEmoji: String ->
                                viewModel?.saveRecentEmoji(context, finalEmoji)
                                currentOnEmojiSelected(finalEmoji)
                            }
                        }
                        LazyVerticalGrid(
                            state = gridState,
                            columns = GridCells.Adaptive(minSize = 44.dp),
                            userScrollEnabled = !isEmojiLongPressActive,
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (isProgrammaticScroll) {
                                        Modifier.graphicsLayer {
                                            alpha = gridTransitionAlpha.value
                                            translationY = gridTransitionOffsetY.value
                                        }
                                    } else {
                                        Modifier
                                    }
                                ),
                            contentPadding = PaddingValues(top = topPadding, bottom = bottomPadding)
                        ) {
                            items(
                                items = emojiList,
                                key = { item ->
                                    when(item) {
                                        is EmojiProvider.EmojiGridItem.Header -> "header_${item.name}"
                                        is EmojiProvider.EmojiGridItem.Emoji -> "${item.category}_${item.code}"
                                    }
                                },
                                span = { item -> GridItemSpan(if (item is EmojiProvider.EmojiGridItem.Header) maxLineSpan else 1) },
                                contentType = { item -> if (item is EmojiProvider.EmojiGridItem.Header) "header" else "emoji" }
                            ) { item ->
                                when (item) {
                                    is EmojiProvider.EmojiGridItem.Header -> EmojiHeader(name = item.name, theme = theme)
                                    is EmojiProvider.EmojiGridItem.Emoji -> {
                                        val stickyVariant = stickyVariants[item.canonical]
                                        val displayEmoji = if (item.category == "Recientes") {
                                            stickyVariant ?: item.code
                                        } else {
                                            stickyVariant ?: item.canonical
                                        }
                                        EmojiItem(
                                            canonical = item.canonical,
                                            displayEmoji = displayEmoji,
                                            hasVariations = item.family.allVariations.size > 1,
                                            emojiTextStyle = emojiTextStyle,
                                            longPressTimeoutMs = longPressTimeoutMs,
                                            onLongPressActiveChange = stableOnLongPressActiveChange,
                                            onEmojiSelected = stableOnEmojiSelected,
                                            theme = theme,
                                            context = context,
                                            hostView = hostView,
                                            service = keyboardService,
                                            scope = scope,
                                            viewConfiguration = viewConfiguration,
                                            trianglePath = sharedTrianglePath,
                                            indicatorColor = variationIndicatorColor,
                                            bounceEnabled = emojiBounceEnabled
                                        )
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = searchQuery.isNotEmpty() && emojiList.isEmpty(),
                            enter = fadeIn(tween(160, easing = FastOutSlowInEasing)) +
                                scaleIn(initialScale = 0.94f, animationSpec = tween(160, easing = FastOutSlowInEasing)),
                            exit = fadeOut(tween(110)) + scaleOut(targetScale = 0.94f, animationSpec = tween(110))
                        ) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        imageVector = Icons.Default.SearchOff,
                                        contentDescription = null,
                                        modifier = Modifier.size(48.dp),
                                        tint = Color(theme.keyTextColor)
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = keyboardStringResource(R.string.emoji_no_results),
                                        color = Color(theme.keyTextColor),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                        }
                    }
                }
            }
            }

            if (!effectiveInlineSearch) {
                val totalBottomHazeHeight = (bottomOffset + navBarBottomDp + 16).dp
                if (totalBottomHazeHeight > 0.dp) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(totalBottomHazeHeight)
                            .background(bottomShadowMaskBrush)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { /* Absorbe toques */ }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(topShadowMaskBrush)
                    .padding(start = 8.dp, end = 8.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (viewModel != null) {
                    EmojiSearchBar(
                        viewModel = viewModel,
                        theme = theme,
                        query = searchQuery,
                        modifier = Modifier.weight(1f),
                        glassConfig = glassConfig,
                        showBackButton = effectiveInlineSearch
                    )
                }
                if (!effectiveInlineSearch && searchQuery.isEmpty()) {
                    EmojiModeSwitcher(
                        activeTab = activeTab,
                        onTabSelected = { activeTab = it },
                        theme = theme,
                        glassConfig = glassConfig
                    )
                }
            }

            if (searchQuery.isEmpty() && !effectiveInlineSearch) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(start = 8.dp, end = 8.dp, bottom = (bottomOffset + navBarBottomDp + 0).dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EmojiBackButton(
                        onBack = onBack,
                        theme = theme,
                        glassConfig = glassConfig
                    )

                    Spacer(modifier = Modifier.width(6.dp))

                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = activeTab == EmojiPanelTab.EMOJIS,
                            enter = if (animationsEnabled) {
                                fadeIn(tween(durationMillis = 190, easing = FastOutSlowInEasing)) +
                                    scaleIn(
                                        initialScale = 0.94f,
                                        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
                                    )
                            } else {
                                fadeIn(snap())
                            },
                            exit = if (animationsEnabled) {
                                fadeOut(tween(durationMillis = 140, easing = FastOutSlowInEasing)) +
                                    scaleOut(
                                        targetScale = 0.94f,
                                        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing)
                                    )
                            } else {
                                fadeOut(snap())
                            }
                        ) {
                            EmojiCategoryTabs(
                                modifier = Modifier.fillMaxWidth(),
                            selectedTabIndex = selectedCategoryTabIndex,
                            onCategoryClick = { categoryName ->
                                viewModel?.commitPendingRecentEmojis()
                                val updatedList = viewModel?.filteredEmojiList?.value ?: emojiList
                                val index = updatedList.indexOfFirst { it is EmojiProvider.EmojiGridItem.Header && it.name == categoryName }
                                if (index >= 0) {
                                    val targetCategoryIndex = (updatedList[index] as? EmojiProvider.EmojiGridItem.Header)?.categoryIndex
                                        ?: EmojiProvider.categoriesFlow.value.indexOfFirst { it.name == categoryName }.coerceAtLeast(0)
                                    val token = ++categoryScrollToken
                                    pendingCategoryIndex = targetCategoryIndex
                                    pinnedCategoryIndex = null
                                    isProgrammaticScroll = true
                                    categoryScrollJob?.cancel()
                                    categoryScrollJob = scope.launch {
                                        try {
                                            val visibleItems = gridState.layoutInfo.visibleItemsInfo
                                            val currentAnchor = visibleItems.firstOrNull { item ->
                                                item.offset.y + (item.size.height / 2) >= 0
                                            }?.index ?: gridState.firstVisibleItemIndex
                                            val distance = kotlin.math.abs(currentAnchor - index)

                                            if (!animationsEnabled) {
                                                gridTransitionAlpha.snapTo(1f)
                                                gridTransitionOffsetY.snapTo(0f)
                                                gridState.scrollToItem(index)
                                            } else if (distance <= 56) {
                                                if (gridTransitionAlpha.value < 1f || gridTransitionOffsetY.value != 0f) {
                                                    coroutineScope {
                                                        launch {
                                                            gridTransitionAlpha.animateTo(
                                                                targetValue = 1f,
                                                                animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing)
                                                            )
                                                        }
                                                        launch {
                                                            gridTransitionOffsetY.animateTo(
                                                                targetValue = 0f,
                                                                animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing)
                                                            )
                                                        }
                                                    }
                                                }
                                                gridState.animateScrollToItem(index)
                                            } else {
                                                val direction = if (index > currentAnchor) 1f else -1f
                                                val shiftPx = with(density) { 10.dp.toPx() }
                                                coroutineScope {
                                                    launch {
                                                        gridTransitionAlpha.animateTo(
                                                            targetValue = 0f,
                                                            animationSpec = tween(durationMillis = 85, easing = FastOutSlowInEasing)
                                                        )
                                                    }
                                                    launch {
                                                        gridTransitionOffsetY.animateTo(
                                                            targetValue = -direction * shiftPx,
                                                            animationSpec = tween(durationMillis = 85, easing = FastOutSlowInEasing)
                                                        )
                                                    }
                                                }
                                                gridState.scrollToItem(index)
                                                gridTransitionOffsetY.snapTo(direction * shiftPx * 1.2f)
                                                coroutineScope {
                                                    launch {
                                                        gridTransitionAlpha.animateTo(
                                                            targetValue = 1f,
                                                            animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing)
                                                        )
                                                    }
                                                    launch {
                                                        gridTransitionOffsetY.animateTo(
                                                            targetValue = 0f,
                                                            animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)
                                                        )
                                                    }
                                                }
                                            }
                                        } finally {
                                            if (categoryScrollToken == token) {
                                                isProgrammaticScroll = false
                                                pendingCategoryIndex = null
                                                if (!gridState.canScrollForward && currentCategoryIndex != targetCategoryIndex) {
                                                    pinnedCategoryIndex = targetCategoryIndex
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                            theme = theme,
                            glassConfig = glassConfig
                        )
                        }
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    EmojiDeleteButton(
                        onDelete = {
                            val service = context as? KeyboardService
                            service?.handleDelete()
                        },
                        theme = theme,
                        glassConfig = glassConfig
                    )
                }
            }
        }
    }
}

@Composable
private fun EmojiModeSwitcher(
    activeTab: EmojiPanelTab,
    onTabSelected: (EmojiPanelTab) -> Unit,
    theme: KeyboardTheme,
    glassConfig: GlassEffectConfig = LocalGlassEffectConfig.current
) {
    val context = LocalContext.current
    val capsuleShape = remember { CircleShape }
    val selectedPillBg = remember(theme) {
        val accent = theme.individualKeyColors["ENTER"] ?: theme.keyShiftActiveColor ?: theme.keyBackgroundSpecialColor
        Color(accent).copy(alpha = 1f)
    }
    val selectedIconColor = remember(theme, selectedPillBg) {
        if (wcagContrastRatio(Color.White, selectedPillBg) >= 3.0f) {
            Color.White
        } else {
            Color(0xFF1A1A1A)
        }
    }
    val unselectedIconColor = rememberKeyboardPanelIconColor(theme = theme, glassConfig = glassConfig).copy(alpha = 0.85f)
    val animationsEnabled = LocalInspectionMode.current || ValueAnimator.areAnimatorsEnabled()
    val animationScope = rememberCoroutineScope()
    val interactiveHighlight = remember(animationScope) {
        InteractiveHighlight(
            animationScope = animationScope,
            sheenAlpha = 0.10f,
            spotAlpha = 0.22f,
            stopOnConsumed = false,
            pressProgressAnimationSpec = spring(0.75f, 650f, 0.001f),
        )
    }
    val capsuleLayerBlock = rememberInteractiveLayerBlock(
        interactiveHighlight = interactiveHighlight,
        pressScaleDp = 1.5.dp,
        applyTranslation = false,
    )

    val modeButtons: List<Triple<EmojiPanelTab, Any, String>> = listOf(
        Triple(EmojiPanelTab.EMOJIS, R.drawable.ic_emoji, keyboardStringResource(R.string.emoji_tab_emojis)),
        Triple(EmojiPanelTab.KAOMOJIS, R.drawable.ic_kaomoji, keyboardStringResource(R.string.emoji_tab_kaomojis)),
        Triple(EmojiPanelTab.SYMBOLS, Icons.Default.EmojiSymbols, keyboardStringResource(R.string.emoji_tab_symbols))
    )

    val animatedIndexState = animateFloatAsState(
        targetValue = activeTab.ordinal.toFloat(),
        animationSpec = if (animationsEnabled) {
            spring(dampingRatio = 0.84f, stiffness = 620f)
        } else {
            snap()
        },
        label = "emoji_mode_pill_index"
    )

    val slotWidth = 36.dp
    val horizontalPadding = 4.dp
    val pillWidth = 34.dp
    val pillHeight = 34.dp
    val density = LocalDensity.current
    val slotWidthPx = with(density) { slotWidth.toPx() }
    val pillWidthPx = with(density) { pillWidth.toPx() }

    Surface(
        modifier = Modifier
            .height(42.dp)
            .width(slotWidth * modeButtons.size + horizontalPadding * 2)
            .liquidGlassSurface(
                config = glassConfig,
                shape = capsuleShape,
                highlightAlpha = 0.3f,
                layerBlock = capsuleLayerBlock,
                fallbackColor = keyboardGlassButtonFallbackColor(theme, glassConfig),
            )
            .then(interactiveHighlight.gestureModifier),
        color = Color.Transparent,
        shape = capsuleShape,
        shadowElevation = 0.dp
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(capsuleShape)
                    .then(interactiveHighlight.modifier)
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = horizontalPadding),
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            translationX = animatedIndexState.value * slotWidthPx + (slotWidthPx - pillWidthPx) / 2f
                        }
                        .size(width = pillWidth, height = pillHeight)
                        .background(color = selectedPillBg, shape = CircleShape)
                )

                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    modeButtons.forEach { (tab, icon, label) ->
                        val isSelected = activeTab == tab
                        val iconTint by animateColorAsState(
                            targetValue = if (isSelected) selectedIconColor else unselectedIconColor,
                            animationSpec = if (animationsEnabled) tween(durationMillis = 170) else snap(),
                            label = "emoji_mode_icon_tint"
                        )
                        val iconScaleState = animateFloatAsState(
                            targetValue = if (isSelected) 1.06f else 0.94f,
                            animationSpec = if (animationsEnabled) {
                                spring(dampingRatio = 0.78f, stiffness = 520f)
                            } else {
                                snap()
                            },
                            label = "emoji_mode_icon_scale"
                        )
                        Box(
                            modifier = Modifier
                                .width(slotWidth)
                                .fillMaxHeight()
                                .semantics {
                                    selected = isSelected
                                    contentDescription = label
                                }
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Tab
                                ) {
                                    if (!isSelected) {
                                        FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                        onTabSelected(tab)
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            val iconModifier = Modifier
                                .size(20.dp)
                                .graphicsLayer {
                                    val s = iconScaleState.value
                                    scaleX = s
                                    scaleY = s
                                }
                            when (icon) {
                                is Int -> Icon(
                                    painter = painterResource(id = icon),
                                    contentDescription = label,
                                    tint = iconTint,
                                    modifier = iconModifier
                                )
                                is ImageVector -> Icon(
                                    imageVector = icon,
                                    contentDescription = label,
                                    tint = iconTint,
                                    modifier = iconModifier
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EmojiBackButton(
    onBack: () -> Unit,
    theme: KeyboardTheme,
    glassConfig: GlassEffectConfig = LocalGlassEffectConfig.current
) {
    val context = LocalContext.current
    val buttonShape = CircleShape
    val iconColor = rememberKeyboardPanelIconColor(theme = theme, glassConfig = glassConfig)

    LiquidGlassSurfaceBox(
        onClick = {
            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
            onBack()
        },
        modifier = Modifier.size(45.dp),
        config = glassConfig,
        shape = buttonShape,
        highlightAlpha = 0.3f,
        pressScaleDp = 3.5.dp,
        fallbackColor = keyboardGlassButtonFallbackColor(theme, glassConfig),
    ) {
        Icon(
            imageVector = Icons.Default.Keyboard,
            contentDescription = keyboardStringResource(R.string.btn_back),
            tint = iconColor,
            modifier = Modifier.size(24.dp)
        )
    }
}

@Composable
private fun localizedEmojiCategoryName(name: String): String = when (name) {
    "Recientes" -> keyboardStringResource(R.string.emoji_cat_recent)
    "Principales" -> keyboardStringResource(R.string.emoji_cat_smileys)
    "Personas" -> keyboardStringResource(R.string.emoji_cat_people)
    "Animales" -> keyboardStringResource(R.string.emoji_cat_animals)
    "Comida" -> keyboardStringResource(R.string.emoji_cat_food)
    "Actividades" -> keyboardStringResource(R.string.emoji_cat_activities)
    "Lugares" -> keyboardStringResource(R.string.emoji_cat_places)
    "Objetos" -> keyboardStringResource(R.string.emoji_cat_objects)
    "Símbolos" -> keyboardStringResource(R.string.emoji_cat_symbols)
    "Banderas" -> keyboardStringResource(R.string.emoji_cat_flags)
    "Resultados" -> keyboardStringResource(R.string.emoji_cat_results)
    else -> name
}

@Composable
fun EmojiHeader(name: String, theme: KeyboardTheme) {
    val textColor = Color(theme.keyTextColor)

    Text(
        text = localizedEmojiCategoryName(name),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Medium,
        color = textColor,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp)
    )
}

@Composable
fun EmojiCategoryTabs(
    selectedTabIndex: Int,
    onCategoryClick: (String) -> Unit,
    theme: KeyboardTheme,
    modifier: Modifier = Modifier,
    glassConfig: GlassEffectConfig = LocalGlassEffectConfig.current
) {
    val context = LocalContext.current
    val categoryIcons = remember {
        mapOf(
            "Recientes" to Icons.Default.History, "Principales" to R.drawable.ic_emoji,
            "Personas" to Icons.Default.EmojiPeople, "Animales" to Icons.Default.Pets,
            "Comida" to Icons.Default.Restaurant, "Actividades" to Icons.Default.EmojiEvents,
            "Lugares" to Icons.Default.Public, "Objetos" to Icons.Default.Lightbulb,
            "Símbolos" to Icons.Default.EmojiSymbols, "Banderas" to Icons.Default.Flag
        )
    }

    val isDark = Color(theme.keyTextColor).luminance() > 0.5f
    val selectedPillBg = remember(theme, isDark) {
        val raw = when {
            theme.id == "glass" -> if (isDark) Color(0xFF64B5F6) else Color(0xFF007AFF)
            theme.keyShiftActiveColor != null && theme.keyShiftActiveColor != theme.keyboardIconTint -> Color(theme.keyShiftActiveColor)
            theme.individualKeyColors["ENTER"] != null -> Color(theme.individualKeyColors["ENTER"]!!)
            theme.keyTextColor != theme.keyboardIconTint -> Color(theme.keyTextColor)
            isDark -> Color(0xFF4285F4)
            else -> Color(0xFF1A73E8)
        }
        raw.copy(alpha = 1f)
    }
    val selectedIconTint = remember(theme, selectedPillBg) {
        val shiftText = theme.keyShiftActiveTextColor
        if (shiftText != null && theme.keyShiftActiveColor != null &&
            Color(theme.keyShiftActiveColor).copy(alpha = 1f) == selectedPillBg &&
            wcagContrastRatio(Color(shiftText), selectedPillBg) >= 3.0f
        ) {
            Color(shiftText)
        } else if (wcagContrastRatio(Color.White, selectedPillBg) >= 3.0f) {
            Color.White
        } else {
            Color(0xFF1A1A1A)
        }
    }
    val adaptivePanelIconColor = rememberKeyboardPanelIconColor(theme = theme, glassConfig = glassConfig)
    val unselectedColor = adaptivePanelIconColor.copy(alpha = 0.85f)
    val categoryShape = remember { CircleShape }
    val animationsEnabled = LocalInspectionMode.current || ValueAnimator.areAnimatorsEnabled()
    val bounceEnabled = LocalKeyBounceEnabled.current && animationsEnabled
    val animationScope = rememberCoroutineScope()
    val interactiveHighlight = remember(animationScope) {
        InteractiveHighlight(
            animationScope = animationScope,
            sheenAlpha = 0.10f,
            spotAlpha = 0.22f,
            stopOnConsumed = false,
            pressProgressAnimationSpec = spring(0.75f, 650f, 0.001f),
        )
    }

    val tabBarLayerBlock = rememberInteractiveLayerBlock(
        interactiveHighlight = interactiveHighlight,
        pressScaleDp = 1.5.dp,
        applyTranslation = false,
    )

    Surface(
        modifier = modifier
            .height(44.dp)
            .liquidGlassSurface(
                config = glassConfig,
                shape = categoryShape,
                highlightAlpha = 0.3f,
                layerBlock = tabBarLayerBlock,
                fallbackColor = keyboardGlassButtonFallbackColor(theme, glassConfig),
            )
            .then(interactiveHighlight.gestureModifier),
        color = Color.Transparent,
        shape = categoryShape,
        shadowElevation = 0.dp
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(categoryShape)
                    .then(interactiveHighlight.modifier)
            )
            val categories by EmojiProvider.categoriesFlow.collectAsState()
            if (categories.isNotEmpty()) {
                val safeSelectedTabIndex = selectedTabIndex.coerceIn(0, categories.lastIndex)
                val scrollState = rememberScrollState()
                val density = LocalDensity.current

            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.CenterStart
            ) {
                val horizontalPadding = 4.dp
                val availableWidth = (maxWidth - horizontalPadding * 2).coerceAtLeast(0.dp)
                val tabWidth = maxOf(36.dp, availableWidth / categories.size)
                val pillSize = 34.dp
                val tabWidthPx = with(density) { tabWidth.toPx() }
                val pillWidthPx = with(density) { pillSize.toPx() }
                val containerWidthPx = with(density) { maxWidth.toPx() }
                val horizontalPaddingPx = with(density) { horizontalPadding.toPx() }

                LaunchedEffect(safeSelectedTabIndex, tabWidthPx, containerWidthPx, animationsEnabled) {
                    if (containerWidthPx > 0f && tabWidthPx > 0f) {
                        val targetCenterPx = horizontalPaddingPx + (safeSelectedTabIndex + 0.5f) * tabWidthPx
                        val targetScrollPx = (targetCenterPx - containerWidthPx / 2f)
                            .roundToInt()
                            .coerceIn(0, scrollState.maxValue)
                        if (kotlin.math.abs(scrollState.value - targetScrollPx) > 1) {
                            if (animationsEnabled) {
                                scrollState.animateScrollTo(
                                    value = targetScrollPx,
                                    animationSpec = tween(durationMillis = 210, easing = FastOutSlowInEasing)
                                )
                            } else {
                                scrollState.scrollTo(targetScrollPx)
                            }
                        }
                    }
                }

                val animatedTabIndexState = animateFloatAsState(
                    targetValue = safeSelectedTabIndex.toFloat(),
                    animationSpec = if (animationsEnabled) {
                        spring(dampingRatio = 0.86f, stiffness = 680f)
                    } else {
                        snap()
                    },
                    label = "emoji_tab_pill_index"
                )

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .horizontalScroll(scrollState)
                        .padding(horizontal = horizontalPadding),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Box(
                        modifier = Modifier
                            .width(tabWidth * categories.size)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Box(
                            modifier = Modifier
                                .graphicsLayer {
                                    translationX = animatedTabIndexState.value * tabWidthPx + (tabWidthPx - pillWidthPx) / 2f
                                }
                                .size(pillSize)
                                .background(color = selectedPillBg, shape = CircleShape)
                        )

                        Row(
                            modifier = Modifier.fillMaxSize(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            categories.forEachIndexed { index, category ->
                                val isSelected = index == safeSelectedTabIndex
                                EmojiCategoryTabItem(
                                    category = category,
                                    localizedTitle = localizedEmojiCategoryName(category.name),
                                    iconData = categoryIcons[category.name],
                                    isSelected = isSelected,
                                    selectedIconTint = selectedIconTint,
                                    unselectedColor = unselectedColor,
                                    animationsEnabled = animationsEnabled,
                                    bounceEnabled = bounceEnabled,
                                    modifier = Modifier
                                        .width(tabWidth)
                                        .fillMaxHeight(),
                                    onClick = {
                                        FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                        onCategoryClick(category.name)
                                    }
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
private fun EmojiCategoryTabItem(
    category: EmojiProvider.EmojiCategory,
    localizedTitle: String,
    iconData: Any?,
    isSelected: Boolean,
    selectedIconTint: Color,
    unselectedColor: Color,
    animationsEnabled: Boolean,
    bounceEnabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val tint by animateColorAsState(
        targetValue = if (isSelected) selectedIconTint else unselectedColor,
        animationSpec = if (animationsEnabled) {
            tween(durationMillis = 110, easing = FastOutSlowInEasing)
        } else {
            snap()
        },
        label = "emoji_tab_tint"
    )
    val iconScaleState = animateFloatAsState(
        targetValue = when {
            bounceEnabled && isPressed -> 0.88f
            animationsEnabled && isSelected -> 1.06f
            animationsEnabled -> 0.94f
            else -> 1.0f
        },
        animationSpec = if (animationsEnabled) {
            spring(dampingRatio = 0.80f, stiffness = 780f)
        } else {
            snap()
        },
        label = "emoji_tab_scale"
    )

    Box(
        modifier = modifier
            .semantics {
                selected = isSelected
                contentDescription = localizedTitle
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick
            )
            .graphicsLayer {
                val s = iconScaleState.value
                scaleX = s
                scaleY = s
                alpha = if (!bounceEnabled && isPressed) 0.62f else 1f
            },
        contentAlignment = Alignment.Center
    ) {
        when (iconData) {
            is ImageVector -> Icon(
                imageVector = iconData,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
                tint = tint
            )
            is Int -> Icon(
                painter = painterResource(iconData),
                contentDescription = null,
                modifier = Modifier.size(19.dp),
                tint = tint
            )
            else -> Text(category.icon, fontSize = 17.sp, color = tint)
        }
    }
}

@Composable
fun EmojiDeleteButton(
    onDelete: () -> Unit,
    theme: KeyboardTheme,
    glassConfig: GlassEffectConfig = LocalGlassEffectConfig.current
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    var didRepeat by remember { mutableStateOf(false) }

    LaunchedEffect(isPressed) {
        if (isPressed) {
            didRepeat = false
            delay(400.milliseconds)
            var count = 0
            while (isActive) {
                didRepeat = true
                onDelete()
                count++
                val nextInterval = when {
                    count < 5 -> 80L
                    count < 15 -> 60L
                    else -> 45L
                }
                delay(nextInterval.milliseconds)
            }
        }
    }

    val buttonShape = CircleShape
    val defaultIconColor = rememberKeyboardPanelIconColor(theme = theme, glassConfig = glassConfig)
    val iconColor = if (isPressed) Color.Red else defaultIconColor

    LiquidGlassSurfaceBox(
        onClick = {
            if (!didRepeat) {
                onDelete()
            }
            didRepeat = false
        },
        modifier = Modifier.size(45.dp),
        config = glassConfig,
        interactionSource = interactionSource,
        shape = buttonShape,
        highlightAlpha = 0.3f,
        pressScaleDp = 3.5.dp,
        fallbackColor = keyboardGlassButtonFallbackColor(theme, glassConfig),
    ) {
        Icon(
            imageVector = if (isPressed) Icons.AutoMirrored.Filled.Backspace else Icons.AutoMirrored.Outlined.Backspace,
            contentDescription = keyboardStringResource(R.string.menu_delete),
            tint = iconColor,
            modifier = Modifier.size(24.dp).offset(x = (-1).dp)
        )
    }
}

private class EmojiCoordsHolder(var coordinates: LayoutCoordinates? = null)

@Composable
fun EmojiItem(
    canonical: String,
    displayEmoji: String,
    hasVariations: Boolean = false,
    emojiTextStyle: TextStyle = remember { TextStyle(fontSize = 35.sp, lineHeight = 42.sp, textAlign = TextAlign.Center) },
    longPressTimeoutMs: Int = 259,
    onLongPressActiveChange: (Boolean) -> Unit,
    onEmojiSelected: (String) -> Unit,
    theme: KeyboardTheme,
    context: android.content.Context? = null,
    hostView: android.view.View? = null,
    service: KeyboardService? = null,
    scope: kotlinx.coroutines.CoroutineScope? = null,
    viewConfiguration: androidx.compose.ui.platform.ViewConfiguration? = null,
    trianglePath: Path? = null,
    indicatorColor: Color = Color.Unspecified,
    bounceEnabled: Boolean = LocalKeyBounceEnabled.current &&
        (LocalInspectionMode.current || ValueAnimator.areAnimatorsEnabled())
) {
    val resolvedContext = context ?: LocalContext.current
    val resolvedHostView = hostView ?: LocalView.current
    val resolvedService = service ?: (resolvedContext as? KeyboardService)
    val resolvedScope = scope ?: rememberCoroutineScope()
    val resolvedViewConfiguration = viewConfiguration ?: LocalViewConfiguration.current

    val currentDisplayEmoji by rememberUpdatedState(displayEmoji)
    val currentOnEmojiSelected by rememberUpdatedState(onEmojiSelected)
    val currentOnLongPressActiveChange by rememberUpdatedState(onLongPressActiveChange)
    val currentLongPressTimeoutMs by rememberUpdatedState(longPressTimeoutMs)
    val currentBounceEnabled by rememberUpdatedState(bounceEnabled)

    // Solo reservar EmojiCoordsHolder + onPlaced en celdas con variaciones (ahorra ~85% de callbacks de layout)
    val coordsHolder = remember(hasVariations) { if (hasVariations) EmojiCoordsHolder() else null }

    // Animatable y RenderNode (graphicsLayer) perezosos: 0 asignaciones al abrir o hacer scroll en el grid
    var scaleAnim by remember { mutableStateOf<Animatable<Float, AnimationVector1D>?>(null) }
    var isPressed by remember { mutableStateOf(false) }

    val resolvedTrianglePath = remember(trianglePath, hasVariations) {
        if (hasVariations) (trianglePath ?: Path()) else null
    }
    val resolvedIndicatorColor = remember(indicatorColor, theme.keyTextColor, hasVariations) {
        if (!hasVariations) Color.Unspecified
        else if (indicatorColor != Color.Unspecified) indicatorColor
        else Color(theme.keyTextColor).copy(alpha = 0.3f)
    }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .then(
                if (coordsHolder != null) {
                    Modifier.onPlaced { coordinates -> coordsHolder.coordinates = coordinates }
                } else {
                    Modifier
                }
            )
            .clip(RoundedCornerShape(12.dp))
            .pointerInput(canonical, hasVariations) {
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (down.isConsumed) continue

                        val kbView = resolvedService?.mKeyboardView
                        // Si había un popup sticky abierto o recién cerrado al tocar fuera, solo lo cerramos sin disparar este emoji
                        if (kbView?.isLongPressPopupShowing == true || kbView?.wasPopupRecentlyDismissedByOutsideTouch() == true) {
                            kbView.hidePopup(immediate = true)
                            down.consume()
                            waitForUpOrCancellation()
                            continue
                        }

                        val activeAnim = if (currentBounceEnabled) {
                            scaleAnim ?: Animatable(KeyBouncePhysics.SCALE_REST).also { scaleAnim = it }
                        } else {
                            null
                        }
                        if (activeAnim != null) {
                            resolvedScope.launch {
                                if (activeAnim.value > KeyBouncePhysics.INSTANT_PRESS_SCALE) {
                                    activeAnim.snapTo(KeyBouncePhysics.INSTANT_PRESS_SCALE)
                                }
                                activeAnim.animateTo(
                                    targetValue = KeyBouncePhysics.SCALE_PRESSED,
                                    animationSpec = spring(
                                        dampingRatio = KeyBouncePhysics.PRESS_DAMPING_RATIO,
                                        stiffness = KeyBouncePhysics.PRESS_STIFFNESS
                                    )
                                )
                            }
                        } else {
                            isPressed = true
                        }
                        val downPos = down.position
                        var lastLocalPos = downPos
                        var isLongPressActive = false

                        val longPressJob = if (hasVariations) {
                            resolvedScope.launch {
                                delay(currentLongPressTimeoutMs.milliseconds)
                                if (isActive) {
                                    // Evaluación diferida de variantes únicamente al mantener pulsado (0 hasGlyph al abrir/scrollear)
                                    val variationGrid = EmojiProvider.getEmojiVariationGrid(canonical)
                                    val keyboardView = resolvedService?.mKeyboardView
                                    val cellCoords = coordsHolder?.coordinates
                                    if (variationGrid.isNotEmpty() && keyboardView != null && cellCoords != null && cellCoords.isAttached) {
                                        currentOnLongPressActiveChange(true)
                                        FeedbackManager.triggerFeedback(resolvedContext, FeedbackManager.HapticType.LONG_PRESS)

                                        val boundsInWin = cellCoords.boundsInWindow()
                                        val fingerInWin = cellCoords.localToWindow(lastLocalPos)

                                        keyboardView.showEmojiVariationPopup(
                                            anchorView = resolvedHostView,
                                            variationRows = variationGrid,
                                            currentVariant = currentDisplayEmoji,
                                            cellWindowCenterX = boundsInWin.center.x,
                                            cellWindowCenterY = boundsInWin.center.y,
                                            cellWidthPx = boundsInWin.width,
                                            cellHeightPx = boundsInWin.height,
                                            fingerWindowX = fingerInWin.x,
                                            fingerWindowY = fingerInWin.y,
                                            onSelect = { pickedVariant ->
                                                FeedbackManager.triggerFeedback(resolvedContext, FeedbackManager.HapticType.KEY_CLICK)
                                                resolvedService.saveStickyVariant(canonical, pickedVariant)
                                                currentOnEmojiSelected(pickedVariant)
                                            }
                                        )
                                        isLongPressActive = true
                                    }
                                }
                            }
                        } else {
                            null
                        }

                        val pointerId = down.id
                        var isUpOrCancelled = false

                        try {
                            while (!isUpOrCancelled) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == pointerId }
                                if (change == null) break

                                if (change.pressed) {
                                    lastLocalPos = change.position
                                    if (!isLongPressActive) {
                                        val dist = (change.position - downPos).getDistance()
                                        if (dist > resolvedViewConfiguration.touchSlop) {
                                            longPressJob?.cancel()
                                        }
                                    } else {
                                        change.consume()
                                        val cellCoords = coordsHolder?.coordinates
                                        if (cellCoords != null && cellCoords.isAttached) {
                                            val winPos = cellCoords.localToWindow(change.position)
                                            resolvedService?.mKeyboardView?.onLongPressDrag(winPos.x, winPos.y)
                                        }
                                    }
                                } else {
                                    isUpOrCancelled = true
                                    longPressJob?.cancel()
                                    if (isLongPressActive) {
                                        change.consume()
                                        resolvedService?.mKeyboardView?.onLongPressRelease()
                                    } else {
                                        val dist = (change.position - downPos).getDistance()
                                        if (!change.isConsumed && dist <= resolvedViewConfiguration.touchSlop) {
                                            FeedbackManager.triggerFeedback(resolvedContext, FeedbackManager.HapticType.KEY_CLICK)
                                            currentOnEmojiSelected(currentDisplayEmoji)
                                        }
                                    }
                                }
                            }
                        } finally {
                            isPressed = false
                            if (activeAnim != null) {
                                resolvedScope.launch {
                                    if (activeAnim.value > KeyBouncePhysics.QUICK_TAP_MIN_RELEASE_THRESHOLD) {
                                        activeAnim.snapTo(KeyBouncePhysics.QUICK_TAP_RELEASE_SCALE)
                                    }
                                    activeAnim.animateTo(
                                        targetValue = KeyBouncePhysics.SCALE_REST,
                                        animationSpec = spring(
                                            dampingRatio = KeyBouncePhysics.RELEASE_DAMPING_RATIO,
                                            stiffness = KeyBouncePhysics.RELEASE_STIFFNESS
                                        )
                                    )
                                }
                            }
                            longPressJob?.cancel()
                            if (isLongPressActive) {
                                currentOnLongPressActiveChange(false)
                            }
                        }
                    }
                }
            }
            .then(
                if (scaleAnim != null || isPressed) {
                    Modifier.graphicsLayer {
                        val anim = scaleAnim
                        if (anim != null) {
                            val s = anim.value
                            scaleX = s
                            scaleY = s
                            alpha = 1f
                        } else {
                            scaleX = 1f
                            scaleY = 1f
                            alpha = if (isPressed) 0.58f else 1f
                        }
                    }
                } else {
                    Modifier
                }
            )
            .then(
                if (hasVariations && resolvedTrianglePath != null) {
                    Modifier.drawWithContent {
                        drawContent()
                        val pad = 4.dp.toPx()
                        val tri = 6.dp.toPx()
                        val right = size.width - pad
                        val bottom = size.height - pad
                        resolvedTrianglePath.reset()
                        resolvedTrianglePath.moveTo(right, bottom - tri)
                        resolvedTrianglePath.lineTo(right, bottom)
                        resolvedTrianglePath.lineTo(right - tri, bottom)
                        resolvedTrianglePath.close()
                        drawPath(path = resolvedTrianglePath, color = resolvedIndicatorColor)
                    }
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        BasicText(
            text = displayEmoji,
            style = emojiTextStyle,
            maxLines = 1,
            softWrap = false
        )
    }
}