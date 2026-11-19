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
import com.convx.music.ui.component.backdrop.backdrops.layerBackdrop
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.ThemeUtils.enableMaxRefreshRate
import com.example.mantiskeyboard.di.KeyboardModule
import com.example.mantiskeyboard.logic.engine.PredictionEngine
import com.example.mantiskeyboard.ui.component.LiquidGlassFloatingActionButton
import com.example.mantiskeyboard.ui.component.LiquidGlassIconButton
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.example.mantiskeyboard.ui.component.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.ui.theme.MantisKeyboardTheme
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
                            return UserDictionaryViewModel(engine) as T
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
                            if (uiState.words.isNotEmpty()) {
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
                onClick = { viewModel.toggleAddDialog(true) },
                shape = fabShape,
                interactionSource = fabInteraction
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.add_word_desc))
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
                .background(MaterialTheme.colorScheme.background)
        ) {
            val contentState = when {
                uiState.isLoading -> UserDictionaryContentState.LOADING
                uiState.filteredWords.isEmpty() -> UserDictionaryContentState.EMPTY
                else -> UserDictionaryContentState.CONTENT
            }

            AnimatedContent(
                targetState = contentState,
                transitionSpec = {
                    (fadeIn(tween(200)) + scaleIn(initialScale = 0.98f, animationSpec = tween(200)))
                        .togetherWith(fadeOut(tween(140)))
                },
                label = "user_dict_content_state"
            ) { state ->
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
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(bottom = padding.calculateBottomPadding())
                            )
                        }
                    }
                    UserDictionaryContentState.CONTENT -> {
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

    if (showDeleteAllConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteAllConfirm = false },
            title = { Text(stringResource(R.string.delete_all_dict_title)) },
            text = { Text(stringResource(R.string.delete_all_dict_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearAllWords()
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
fun EmptyState(isSearching: Boolean, modifier: Modifier = Modifier) {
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
                        if (isSearching) Icons.Default.Search else Icons.Default.Book,
                        contentDescription = null,
                        modifier = Modifier.size(36.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                if (isSearching) stringResource(R.string.search_no_results) else stringResource(R.string.dict_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (isSearching) stringResource(R.string.search_try_another) else stringResource(R.string.dict_empty_summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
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
