package com.example.mantiskeyboard.ui.settings

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.model.TextShortcut
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.data.repository.ThemeUtils.enableMaxRefreshRate
import com.example.mantiskeyboard.di.KeyboardModule
import com.example.mantiskeyboard.logic.engine.PredictionEngine
import com.example.mantiskeyboard.ui.component.InteractiveHighlight
import com.example.mantiskeyboard.ui.component.LiquidGlassFloatingActionButton
import com.example.mantiskeyboard.ui.component.LiquidGlassIconButton
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.example.mantiskeyboard.ui.component.liquidGlassSurface
import com.example.mantiskeyboard.ui.component.rememberAdaptiveGlassContentColor
import com.example.mantiskeyboard.ui.component.rememberAppButtonGlassConfig
import com.example.mantiskeyboard.ui.component.rememberInteractiveLayerBlock
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.ui.theme.MantisKeyboardTheme
import com.example.mantiskeyboard.viewmodel.UserDictionaryTab
import com.example.mantiskeyboard.viewmodel.UserDictionaryViewModel
import dagger.hilt.android.EntryPointAccessors

class UserDictionaryActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(ThemeUtils.getAppLanguageContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerSettingsChildTransitions()
        enableMaxRefreshRate()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )

        val engine = EntryPointAccessors.fromApplication(
            applicationContext,
            KeyboardModule.PredictionEngineEntryPoint::class.java
        ).predictionEngine()

        setContent {
            MantisKeyboardTheme {
                val viewModel: UserDictionaryViewModel = viewModel(
                    factory = object : ViewModelProvider.Factory {
                        @Suppress("UNCHECKED_CAST")
                        override fun <T : ViewModel> create(modelClass: Class<T>): T {
                            return UserDictionaryViewModel(engine, applicationContext) as T
                        }
                    }
                )

                UserDictionaryScreen(
                    viewModel = viewModel,
                    onBack = { finish() }
                )
            }
        }
    }

    override fun finish() {
        super.finish()
        applyPendingCloseSlideTransition()
    }
}

private enum class UserDictionaryContentState { LOADING, EMPTY, CONTENT }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserDictionaryScreen(
    viewModel: UserDictionaryViewModel,
    onBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val surfaceColor = MaterialTheme.colorScheme.surface
    val isDark = surfaceColor.luminance() < 0.5f

    val topBarMaskBrush = remember(isDark, surfaceColor) {
        if (isDark) {
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to Color.Black.copy(alpha = 0.55f),
                    0.6f to Color.Black.copy(alpha = 0.20f),
                    1.0f to Color.Transparent
                )
            )
        } else {
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to surfaceColor.copy(alpha = 0.92f),
                    0.6f to surfaceColor.copy(alpha = 0.50f),
                    1.0f to Color.Transparent
                )
            )
        }
    }

    val backInteraction = remember { MutableInteractionSource() }
    val backShape = CircleShape

    val sortInteraction = remember { MutableInteractionSource() }
    val sortShape = CircleShape

    val deleteInteraction = remember { MutableInteractionSource() }
    val deleteShape = CircleShape

    val searchInteraction = remember { MutableInteractionSource() }
    val searchShape = CircleShape

    val fabInteraction = remember { MutableInteractionSource() }
    val fabShape = CircleShape

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var isSearchActive by remember { mutableStateOf(false) }
    var showDeleteAllConfirm by remember { mutableStateOf(false) }
    var wordPendingDelete by remember { mutableStateOf<String?>(null) }
    var shortcutPendingDelete by remember { mutableStateOf<TextShortcut?>(null) }
    val backdrop = rememberLayerBackdrop()

    CompositionLocalProvider(LocalAppBackdrop provides backdrop) {
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(brush = topBarMaskBrush)
            ) {
                Column {
                    LargeTopAppBar(
                        title = { Text(stringResource(R.string.setting_user_dictionary_title), fontWeight = FontWeight.Bold) },
                        navigationIcon = {
                            LiquidGlassIconButton(
                                onClick = onBack,
                                interactionSource = backInteraction,
                                shape = backShape,
                                modifier = Modifier.padding(start = 4.dp).size(48.dp)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.btn_back)
                                )
                            }
                        },
                        actions = {
                            val isWordsTab = uiState.selectedTab == UserDictionaryTab.WORDS
                            val hasCurrentItems = if (isWordsTab) uiState.words.isNotEmpty() else uiState.shortcuts.isNotEmpty()
                            if (hasCurrentItems) {
                                if (isWordsTab) {
                                    var showSortMenu by remember { mutableStateOf(false) }
                                    Box {
                                        LiquidGlassIconButton(
                                            onClick = { showSortMenu = true },
                                            interactionSource = sortInteraction,
                                            shape = sortShape,
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(
                                                Icons.AutoMirrored.Filled.Sort,
                                                contentDescription = stringResource(R.string.sort_words_desc)
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = showSortMenu,
                                            onDismissRequest = { showSortMenu = false },
                                            shape = RoundedCornerShape(20.dp),
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.sort_alphabetical)) },
                                                leadingIcon = {
                                                    RadioButton(
                                                        selected = uiState.sortType == com.example.mantiskeyboard.viewmodel.UserDictionarySortType.ALPHABETICAL,
                                                        onClick = null
                                                    )
                                                },
                                                onClick = {
                                                    viewModel.setSortType(com.example.mantiskeyboard.viewmodel.UserDictionarySortType.ALPHABETICAL)
                                                    showSortMenu = false
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.sort_date_desc)) },
                                                leadingIcon = {
                                                    RadioButton(
                                                        selected = uiState.sortType == com.example.mantiskeyboard.viewmodel.UserDictionarySortType.DATE_ADDED_DESC,
                                                        onClick = null
                                                    )
                                                },
                                                onClick = {
                                                    viewModel.setSortType(com.example.mantiskeyboard.viewmodel.UserDictionarySortType.DATE_ADDED_DESC)
                                                    showSortMenu = false
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.sort_date_asc)) },
                                                leadingIcon = {
                                                    RadioButton(
                                                        selected = uiState.sortType == com.example.mantiskeyboard.viewmodel.UserDictionarySortType.DATE_ADDED_ASC,
                                                        onClick = null
                                                    )
                                                },
                                                onClick = {
                                                    viewModel.setSortType(com.example.mantiskeyboard.viewmodel.UserDictionarySortType.DATE_ADDED_ASC)
                                                    showSortMenu = false
                                                }
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                }
                                LiquidGlassIconButton(
                                    onClick = { showDeleteAllConfirm = true },
                                    interactionSource = deleteInteraction,
                                    shape = deleteShape,
                                    tintColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        Icons.Default.DeleteForever,
                                        contentDescription = stringResource(R.string.btn_delete_all)
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                            }
                            LiquidGlassIconButton(
                                onClick = {
                                    isSearchActive = !isSearchActive
                                    if (!isSearchActive) viewModel.onSearchQueryChange("")
                                },
                                interactionSource = searchInteraction,
                                shape = searchShape,
                                modifier = Modifier.padding(end = 4.dp).size(48.dp)
                            ) {
                                Icon(
                                    if (isSearchActive) Icons.Default.Close else Icons.Default.Search,
                                    contentDescription = stringResource(R.string.key_action_search)
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent,
                            scrolledContainerColor = Color.Transparent
                        ),
                        scrollBehavior = scrollBehavior
                    )

                    // Selector de pestañas con efecto Liquid Glass: Palabras | Atajos
                    LiquidGlassDictionaryTabBar(
                        selectedTab = uiState.selectedTab,
                        onSelectTab = viewModel::selectTab,
                        backdrop = backdrop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    )

                    AnimatedVisibility(
                        visible = isSearchActive,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        TextField(
                            value = uiState.searchQuery,
                            onValueChange = viewModel::onSearchQueryChange,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            placeholder = { Text(stringResource(R.string.search_dictionary_hint)) },
                            leadingIcon = { Icon(Icons.Default.Search, null) },
                            trailingIcon = {
                                if (uiState.searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { viewModel.onSearchQueryChange("") }) {
                                        Icon(Icons.Default.Clear, null)
                                    }
                                }
                            },
                            colors = TextFieldDefaults.colors(
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                            ),
                            shape = RoundedCornerShape(16.dp),
                            singleLine = true
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            LiquidGlassFloatingActionButton(
                onClick = {
                    if (uiState.selectedTab == UserDictionaryTab.WORDS) {
                        viewModel.toggleAddDialog(true)
                    } else {
                        viewModel.openShortcutDialog(null)
                    }
                },
                shape = fabShape,
                interactionSource = fabInteraction
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = if (uiState.selectedTab == UserDictionaryTab.WORDS) {
                        stringResource(R.string.add_word_desc)
                    } else {
                        stringResource(R.string.add_shortcut_desc)
                    }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
                .background(MaterialTheme.colorScheme.background)
        ) {
            val isWordsTab = uiState.selectedTab == UserDictionaryTab.WORDS
            val contentState = when {
                isWordsTab && uiState.isLoading -> UserDictionaryContentState.LOADING
                isWordsTab && uiState.filteredWords.isEmpty() -> UserDictionaryContentState.EMPTY
                !isWordsTab && uiState.filteredShortcuts.isEmpty() -> UserDictionaryContentState.EMPTY
                else -> UserDictionaryContentState.CONTENT
            }

            AnimatedContent(
                targetState = contentState to uiState.selectedTab,
                transitionSpec = {
                    (fadeIn(tween(200)) + scaleIn(initialScale = 0.98f, animationSpec = tween(200)))
                        .togetherWith(fadeOut(tween(140)))
                },
                label = "user_dict_content_state"
            ) { (state, activeTab) ->
                when (state) {
                    UserDictionaryContentState.LOADING -> {
                        Box(modifier = Modifier.fillMaxSize()) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(bottom = padding.calculateBottomPadding())
                            )
                        }
                    }
                    UserDictionaryContentState.EMPTY -> {
                        Box(modifier = Modifier.fillMaxSize()) {
                            EmptyState(
                                isSearching = uiState.searchQuery.isNotEmpty(),
                                isShortcutsTab = activeTab == UserDictionaryTab.SHORTCUTS,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(bottom = padding.calculateBottomPadding())
                            )
                        }
                    }
                    UserDictionaryContentState.CONTENT -> {
                        if (activeTab == UserDictionaryTab.SHORTCUTS) {
                            val shortcutsList = uiState.filteredShortcuts
                            val lastIndex = shortcutsList.lastIndex
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = padding.calculateTopPadding() + 8.dp,
                                    bottom = padding.calculateBottomPadding() + 8.dp
                                )
                            ) {
                                item(key = "shortcuts_header_stats_card") {
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 16.dp),
                                        shape = RoundedCornerShape(20.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        tonalElevation = 1.dp
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(16.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                modifier = Modifier.size(44.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        Icons.Default.Bolt,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                        modifier = Modifier.size(22.dp)
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.width(16.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = stringResource(R.string.shortcuts_card_title),
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    text = stringResource(R.string.shortcuts_card_summary),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.secondaryContainer
                                            ) {
                                                Text(
                                                    text = "${uiState.shortcuts.size}",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }
                                }

                                itemsIndexed(
                                    items = shortcutsList,
                                    key = { _, item -> item.id },
                                    contentType = { _, _ -> "shortcut_item" }
                                ) { index, shortcut ->
                                    val itemShape = when {
                                        lastIndex == 0 -> RoundedCornerShape(20.dp)
                                        index == 0 -> RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                                        index == lastIndex -> RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)
                                        else -> RoundedCornerShape(0.dp)
                                    }

                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .animateItem(
                                                placementSpec = spring(dampingRatio = 0.80f, stiffness = 500f)
                                            )
                                            .clip(itemShape)
                                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    ) {
                                        SwipeableShortcutItem(
                                            shortcut = shortcut,
                                            onEdit = { viewModel.openShortcutDialog(shortcut) },
                                            onSwipeDelete = { viewModel.removeShortcut(shortcut.id) },
                                            onDeleteClick = { shortcutPendingDelete = shortcut }
                                        )
                                        if (index < lastIndex) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(horizontal = 16.dp),
                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                            )
                                        }
                                    }
                                }

                                item(key = "shortcuts_bottom_spacer") {
                                    Spacer(modifier = Modifier.height(80.dp))
                                }
                            }
                            return@AnimatedContent
                        }
                        val wordsList = uiState.filteredWords
                        val lastIndex = wordsList.lastIndex

                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = padding.calculateTopPadding() + 8.dp,
                                bottom = padding.calculateBottomPadding() + 8.dp
                            )
                        ) {
                            // Header card with statistics
                            item(key = "header_stats_card") {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 16.dp),
                                    shape = RoundedCornerShape(20.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    tonalElevation = 1.dp
                                ) {
                                    Row(
                                        modifier = Modifier.padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            modifier = Modifier.size(44.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    Icons.Default.Book,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(16.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = stringResource(R.string.user_dict_card_title),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = stringResource(R.string.user_dict_card_summary),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.secondaryContainer
                                        ) {
                                            Text(
                                                text = "${uiState.words.size}",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            itemsIndexed(
                                items = wordsList,
                                key = { _, word -> word },
                                contentType = { _, _ -> "word_item" }
                            ) { index, word ->
                                val itemShape = when {
                                    lastIndex == 0 -> RoundedCornerShape(20.dp)
                                    index == 0 -> RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                                    index == lastIndex -> RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)
                                    else -> RoundedCornerShape(0.dp)
                                }

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .animateItem(
                                            placementSpec = spring(dampingRatio = 0.80f, stiffness = 500f)
                                        )
                                        .clip(itemShape)
                                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                ) {
                                    SwipeableWordItem(
                                        word = word,
                                        onEdit = { viewModel.openWordDialog(word) },
                                        onSwipeDelete = { viewModel.removeWord(word) },
                                        onDeleteClick = { wordPendingDelete = word }
                                    )
                                    if (index < lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                        )
                                    }
                                }
                            }

                            item(key = "bottom_spacer") {
                                Spacer(modifier = Modifier.height(80.dp))
                            }
                        }
                    }
                }
            }
        }
    }
    }

    if (uiState.isAddDialogOpen) {
        AddEditWordDialog(
            initial = uiState.editingWord,
            errorResId = uiState.newWordErrorResId,
            onDismiss = { viewModel.closeWordDialog() },
            onConfirm = viewModel::saveWord
        )
    }

    if (uiState.isShortcutDialogOpen) {
        AddEditShortcutDialog(
            initial = uiState.editingShortcut,
            errorResId = uiState.shortcutErrorResId,
            onDismiss = { viewModel.closeShortcutDialog() },
            onConfirm = viewModel::saveShortcut
        )
    }

    wordPendingDelete?.let { wordToDelete ->
        AlertDialog(
            onDismissRequest = { wordPendingDelete = null },
            title = { Text(stringResource(R.string.delete_word_confirm_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.delete_word_confirm_message, wordToDelete)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.removeWord(wordToDelete)
                        wordPendingDelete = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { wordPendingDelete = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    shortcutPendingDelete?.let { shortcutToDelete ->
        AlertDialog(
            onDismissRequest = { shortcutPendingDelete = null },
            title = { Text(stringResource(R.string.delete_shortcut_confirm_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.delete_shortcut_confirm_message, shortcutToDelete.trigger)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.removeShortcut(shortcutToDelete.id)
                        shortcutPendingDelete = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { shortcutPendingDelete = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    if (showDeleteAllConfirm) {
        val isWordsTab = uiState.selectedTab == UserDictionaryTab.WORDS
        AlertDialog(
            onDismissRequest = { showDeleteAllConfirm = false },
            title = {
                Text(
                    stringResource(
                        if (isWordsTab) R.string.delete_all_dict_title else R.string.delete_all_shortcuts_title
                    )
                )
            },
            text = {
                Text(
                    stringResource(
                        if (isWordsTab) R.string.delete_all_dict_message else R.string.delete_all_shortcuts_message
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (isWordsTab) viewModel.clearAllWords() else viewModel.clearAllShortcuts()
                        showDeleteAllConfirm = false
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.btn_delete_all))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllConfirm = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }
}

private const val SwipeDeleteThresholdFraction = 0.45f

@Composable
private fun LiquidGlassDictionaryTabBar(
    selectedTab: UserDictionaryTab,
    onSelectTab: (UserDictionaryTab) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
) {
    val barShape = remember { CircleShape }
    val pillShape = remember { CircleShape }
    val tintColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val glassConfig = rememberAppButtonGlassConfig(tintColor = tintColor)
    val baseContentColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        tintColor = tintColor,
        config = glassConfig,
        behindColor = MaterialTheme.colorScheme.background,
    )

    val animationScope = rememberCoroutineScope()
    val interactiveHighlight = remember(animationScope) {
        InteractiveHighlight(
            animationScope = animationScope,
            sheenAlpha = 0.12f,
            spotAlpha = 0.24f,
        )
    }
    val barLayerBlock = rememberInteractiveLayerBlock(
        interactiveHighlight = interactiveHighlight,
        pressScaleDp = 1.5.dp,
        applyTranslation = false,
    )

    val selectedIndex = if (selectedTab == UserDictionaryTab.WORDS) 0f else 1f
    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 480f),
        label = "dict_tab_indicator_index"
    )

    Box(
        modifier = modifier
            .height(48.dp)
            .liquidGlassSurface(
                config = glassConfig,
                shape = barShape,
                highlightAlpha = 0.32f,
                backdrop = backdrop,
                layerBlock = barLayerBlock,
                fallbackColor = MaterialTheme.colorScheme.surfaceContainerLow,
            )
            .then(interactiveHighlight.gestureModifier)
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(barShape)
                .then(interactiveHighlight.modifier)
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp)
        ) {
            val halfWidth = maxWidth / 2f
            Box(
                modifier = Modifier
                    .width(halfWidth)
                    .fillMaxHeight()
                    .graphicsLayer {
                        translationX = animatedIndex * halfWidth.toPx()
                    }
                    .clip(pillShape)
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.90f))
            )

            Row(modifier = Modifier.fillMaxSize()) {
                val wordsSelected = selectedTab == UserDictionaryTab.WORDS
                val shortcutsSelected = selectedTab == UserDictionaryTab.SHORTCUTS

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(pillShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelectTab(UserDictionaryTab.WORDS) }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val itemColor = if (wordsSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            baseContentColor.copy(alpha = 0.78f)
                        }
                        Icon(
                            Icons.Default.Book,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = itemColor
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.dict_tab_words),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (wordsSelected) FontWeight.Bold else FontWeight.Medium,
                            color = itemColor
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(pillShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelectTab(UserDictionaryTab.SHORTCUTS) }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val itemColor = if (shortcutsSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            baseContentColor.copy(alpha = 0.78f)
                        }
                        Icon(
                            Icons.Default.Bolt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = itemColor
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.dict_tab_shortcuts),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (shortcutsSelected) FontWeight.Bold else FontWeight.Medium,
                            color = itemColor
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SafeSwipeToDeleteContainer(
    itemKey: Any,
    onSwipeDelete: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    var isDismissed by remember(itemKey) { mutableStateOf(false) }
    val currentOnDelete by rememberUpdatedState(onSwipeDelete)
    val haptic = LocalHapticFeedback.current

    val dismissState = rememberSwipeToDismissBoxState(
        positionalThreshold = { totalDistance -> totalDistance * SwipeDeleteThresholdFraction }
    )

    val thresholdReached = dismissState.targetValue == SwipeToDismissBoxValue.EndToStart
    LaunchedEffect(thresholdReached) {
        if (thresholdReached && dismissState.currentValue == SwipeToDismissBoxValue.Settled) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    LaunchedEffect(dismissState.currentValue) {
        if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
            isDismissed = true
            currentOnDelete()
            dismissState.reset()
        }
    }

    if (isDismissed) return

    val bgColor by animateColorAsState(
        targetValue = when {
            thresholdReached -> MaterialTheme.colorScheme.error
            dismissState.dismissDirection == SwipeToDismissBoxValue.EndToStart ->
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = 140),
        label = "swipe_delete_bg"
    )
    val iconScale by animateFloatAsState(
        targetValue = if (thresholdReached) 1.18f else 0.88f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 500f),
        label = "swipe_delete_icon_scale"
    )

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bgColor)
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = stringResource(R.string.delete),
                    tint = if (thresholdReached) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.error,
                    modifier = Modifier.graphicsLayer {
                        scaleX = iconScale
                        scaleY = iconScale
                    }
                )
            }
        },
        content = content
    )
}

@Composable
fun SwipeableWordItem(
    word: String,
    onEdit: () -> Unit,
    onSwipeDelete: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    SafeSwipeToDeleteContainer(
        itemKey = word,
        onSwipeDelete = onSwipeDelete
    ) {
        ListItem(
            modifier = Modifier.clickable(onClick = onEdit),
            headlineContent = {
                Text(
                    word,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold
                )
            },
            leadingContent = {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = word.take(1).uppercase(),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onEdit) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = stringResource(R.string.edit),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onDeleteClick) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = stringResource(R.string.delete),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            colors = ListItemDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            )
        )
    }
}

@Composable
fun SwipeableShortcutItem(
    shortcut: TextShortcut,
    onEdit: () -> Unit,
    onSwipeDelete: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    SafeSwipeToDeleteContainer(
        itemKey = shortcut.id,
        onSwipeDelete = onSwipeDelete
    ) {
        ListItem(
            modifier = Modifier.clickable(onClick = onEdit),
            headlineContent = {
                Text(
                    text = shortcut.trigger,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            },
            supportingContent = {
                Text(
                    text = shortcut.expansion,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2
                )
            },
            leadingContent = {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Bolt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onEdit) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = stringResource(R.string.edit),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onDeleteClick) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = stringResource(R.string.delete),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            colors = ListItemDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            )
        )
    }
}

@Composable
fun EmptyState(isSearching: Boolean, isShortcutsTab: Boolean = false, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier
            .padding(24.dp)
            .fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier.padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                modifier = Modifier.size(72.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        when {
                            isSearching -> Icons.Default.Search
                            isShortcutsTab -> Icons.Default.Bolt
                            else -> Icons.Default.Book
                        },
                        contentDescription = null,
                        modifier = Modifier.size(36.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                when {
                    isSearching -> stringResource(R.string.search_no_results)
                    isShortcutsTab -> stringResource(R.string.shortcuts_empty_title)
                    else -> stringResource(R.string.dict_empty_title)
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(6.dp))
            Text(
                when {
                    isSearching -> stringResource(R.string.search_try_another)
                    isShortcutsTab -> stringResource(R.string.shortcuts_empty_summary)
                    else -> stringResource(R.string.dict_empty_summary)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun AddEditShortcutDialog(
    initial: TextShortcut?,
    errorResId: Int?,
    onDismiss: () -> Unit,
    onConfirm: (trigger: String, expansion: String) -> Unit
) {
    var trigger by remember(initial) { mutableStateOf(initial?.trigger ?: "") }
    var expansion by remember(initial) { mutableStateOf(initial?.expansion ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (initial == null) R.string.add_shortcut_dialog_title else R.string.edit_shortcut_dialog_title
                ),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = trigger,
                    onValueChange = { trigger = it },
                    label = { Text(stringResource(R.string.shortcut_trigger_label)) },
                    placeholder = { Text(stringResource(R.string.shortcut_trigger_placeholder)) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = expansion,
                    onValueChange = { expansion = it },
                    label = { Text(stringResource(R.string.shortcut_expansion_label)) },
                    placeholder = { Text(stringResource(R.string.shortcut_expansion_placeholder)) },
                    maxLines = 4,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorResId != null) {
                    Text(
                        text = stringResource(errorResId),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(trigger, expansion) },
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(stringResource(R.string.btn_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel))
            }
        }
    )
}

@Composable
fun AddEditWordDialog(
    initial: String?,
    errorResId: Int?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember(initial) { mutableStateOf(initial ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (initial == null) R.string.add_word_dialog_title else R.string.edit_word_dialog_title
                ),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.word_label)) },
                    placeholder = { Text(stringResource(R.string.word_placeholder)) },
                    isError = errorResId != null,
                    supportingText = { if (errorResId != null) Text(stringResource(errorResId)) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text) },
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(stringResource(R.string.btn_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel))
            }
        }
    )
}

@Preview(name = "Light Mode", showBackground = true, showSystemUi = true)
@Preview(
    name = "Dark Mode",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
    showSystemUi = true
)
@Composable
fun PreviewUserDictionaryScreen() {
    val context = LocalContext.current
    val engine = remember { PredictionEngine(context) }
    val viewModel: UserDictionaryViewModel = viewModel(
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return UserDictionaryViewModel(engine) as T
            }
        }
    )
    MantisKeyboardTheme {
        UserDictionaryScreen(
            viewModel = viewModel,
            onBack = {}
        )
    }
}
