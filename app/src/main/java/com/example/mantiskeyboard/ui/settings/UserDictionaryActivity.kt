package com.example.mantiskeyboard.ui.settings

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kyant.backdrop.backdrops.layerBackdrop
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.model.TextShortcut
import com.example.mantiskeyboard.data.repository.ThemeUtils.enableMaxRefreshRate
import com.example.mantiskeyboard.di.KeyboardModule
import com.example.mantiskeyboard.logic.engine.PredictionEngine
import com.example.mantiskeyboard.ui.component.LiquidGlassFloatingActionButton
import com.example.mantiskeyboard.ui.component.LiquidGlassIconButton
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.ui.theme.MantisKeyboardTheme
import com.example.mantiskeyboard.viewmodel.UserDictionaryTab
import com.example.mantiskeyboard.viewmodel.UserDictionaryViewModel
import dagger.hilt.android.EntryPointAccessors

class UserDictionaryActivity : ComponentActivity() {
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

                    // Selector de pestañas: Palabras | Atajos
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val wordsSelected = uiState.selectedTab == UserDictionaryTab.WORDS
                            val shortcutsSelected = uiState.selectedTab == UserDictionaryTab.SHORTCUTS
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { viewModel.selectTab(UserDictionaryTab.WORDS) },
                                shape = RoundedCornerShape(14.dp),
                                color = if (wordsSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 10.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.Book,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = if (wordsSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.dict_tab_words),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (wordsSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (wordsSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { viewModel.selectTab(UserDictionaryTab.SHORTCUTS) },
                                shape = RoundedCornerShape(14.dp),
                                color = if (shortcutsSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 10.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.Bolt,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = if (shortcutsSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.dict_tab_shortcuts),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (shortcutsSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (shortcutsSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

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
                                    key = { _, item -> item.id }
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
                                            .clickable { viewModel.openShortcutDialog(shortcut) }
                                    ) {
                                        ListItem(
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
                                                IconButton(onClick = { viewModel.removeShortcut(shortcut.id) }) {
                                                    Icon(
                                                        imageVector = Icons.Default.Delete,
                                                        contentDescription = stringResource(R.string.delete),
                                                        tint = MaterialTheme.colorScheme.error
                                                    )
                                                }
                                            },
                                            colors = ListItemDefaults.colors(
                                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                                            )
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
                                key = { _, word -> word }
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
                                        onDelete = { viewModel.removeWord(word) }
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
        AddWordDialog(
            errorResId = uiState.newWordErrorResId,
            onDismiss = { viewModel.toggleAddDialog(false) },
            onConfirm = viewModel::addWord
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeableWordItem(
    word: String,
    onDelete: () -> Unit
) {
    var isDismissed by remember(word) { mutableStateOf(false) }
    val currentOnDelete by rememberUpdatedState(onDelete)

    val dismissState = rememberSwipeToDismissBoxState()

    LaunchedEffect(dismissState.currentValue) {
        if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
            isDismissed = true
            currentOnDelete()
            dismissState.reset()
        }
    }

    if (isDismissed) return

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            val color = when (dismissState.dismissDirection) {
                SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.errorContainer
                else -> Color.Transparent
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(color)
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = stringResource(R.string.delete),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    ) {
        ListItem(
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
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.error
                    )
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
fun AddWordDialog(
    errorResId: Int?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_word_dialog_title), fontWeight = FontWeight.Bold) },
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
