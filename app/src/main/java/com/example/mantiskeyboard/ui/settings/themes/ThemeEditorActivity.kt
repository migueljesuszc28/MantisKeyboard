package com.example.mantiskeyboard.ui.settings.themes

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CornerBasedShape
import com.convx.music.ui.component.backdrop.backdrops.layerBackdrop
import com.convx.music.ui.component.backdrop.backdrops.rememberCanvasBackdrop
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.ui.component.LiquidGlassButton
import com.example.mantiskeyboard.ui.component.LiquidGlassExtendedFloatingActionButton
import com.example.mantiskeyboard.ui.component.LiquidGlassIconButton
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.example.mantiskeyboard.ui.component.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.ui.settings.applyPendingCloseSlideTransition
import com.example.mantiskeyboard.ui.settings.registerSettingsChildTransitions
import com.example.mantiskeyboard.ui.settings.settingsSlideEnterOptions
import com.example.mantiskeyboard.ui.theme.MantisKeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils.enableMaxRefreshRate
import com.github.skydoves.colorpicker.compose.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

// ---------------------------------------------------------------------------
// Material 3 Expressive Utils
// ---------------------------------------------------------------------------
private val GroupCornerRadius = 28.dp
private val SegmentGapHeight = 2.dp

@Composable
fun rememberMorphingShape(
    interactionSource: MutableInteractionSource,
    restCorner: Dp,
    pressedCorner: Dp
): CornerBasedShape {
    val pressed by interactionSource.collectIsPressedAsState()
    val corner by animateDpAsState(
        targetValue = if (pressed) pressedCorner else restCorner,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 800f),
        label = "shapeMorph"
    )
    return RoundedCornerShape(corner.value.coerceAtLeast(0f).dp)
}

@Composable
fun SettingsCardContainer(
    shadowElevation: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(GroupCornerRadius),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = shadowElevation
    ) {
        Column(content = content)
    }
}

private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
    start + ((stop - start) * fraction)

@Composable
private fun ThemeNameCard(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    isEditable: Boolean,
    showDoneAction: Boolean,
    shadowElevation: Dp = 0.dp,
    focusRequester: FocusRequester? = null,
    onStartEditing: (() -> Unit)? = null,
    onDone: (() -> Unit)? = null
) {
    SettingsCardContainer(shadowElevation = shadowElevation) {
        Box(modifier = Modifier.padding(16.dp)) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                readOnly = !isEditable,
                label = { Text(stringResource(R.string.theme_name_label)) },
                placeholder = { Text(stringResource(R.string.theme_name_placeholder)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = { onDone?.invoke() }
                ),
                trailingIcon = if (showDoneAction) {
                    {
                        IconButton(onClick = { onDone?.invoke() }) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = stringResource(R.string.status_completed),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                } else null,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = Color.Transparent,
                    focusedContainerColor = Color.Transparent
                )
            )
            if (!isEditable && onStartEditing != null) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onStartEditing)
                )
            }
        }
    }
}

@Composable
fun SettingsGap() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(SegmentGapHeight)
            .background(MaterialTheme.colorScheme.background)
    )
}

@Composable
fun CategoryHeader(title: String, icon: ImageVector? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 10.dp)
            .semantics { heading() }
    ) {
        if (icon != null) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(32.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}
// ---------------------------------------------------------------------------

class ThemeEditorActivity : ComponentActivity() {

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerSettingsChildTransitions()
        enableMaxRefreshRate()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )

        val themeId = intent.getStringExtra("theme_id")

        setContent {
            MantisKeyboardTheme {
                MaterialExpressiveTheme(
                    colorScheme = MaterialTheme.colorScheme
                ) {
                    ThemeEditorScreen(
                        initialThemeId = themeId,
                        onBack = { finish() },
                        onSave = { finish() }
                    )
                }
            }
        }
    }

    override fun finish() {
        super.finish()
        applyPendingCloseSlideTransition()
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ThemeEditorScreen(
    initialThemeId: String?,
    onBack: () -> Unit,
    onSave: () -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val listState = rememberLazyListState()
    val nameFocusRequester = remember { FocusRequester() }

    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val imeTargetBottomPx = WindowInsets.imeAnimationTarget.getBottom(density)
    val navBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()
    val statusTopPx = WindowInsets.statusBars.getTop(density).toFloat()
    val isImeVisible = imeBottomPx > 0
    val imeDetectionThresholdPx = with(density) { 80.dp.toPx() }

    var currentTheme by remember {
        mutableStateOf(KeyboardTheme().copy(
            id = "custom_" + UUID.randomUUID().toString(),
            name = ""
        ))
    }

    var isEditingName by remember { mutableStateOf(false) }
    var showOverlay by remember { mutableStateOf(false) }
    var wasImeTargetActive by remember { mutableStateOf(false) }
    var wasImeVisibleWhileEditingName by remember { mutableStateOf(false) }
    var imeWaitTimedOut by remember { mutableStateOf(false) }
    var nameTextFieldValue by remember { mutableStateOf(TextFieldValue("")) }

    var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var rootHeightPx by remember { mutableFloatStateOf(0f) }
    var inlineTopPx by remember { mutableFloatStateOf(0f) }
    var inlineHeightPx by remember { mutableFloatStateOf(0f) }
    var hasInlineLayout by remember { mutableStateOf(false) }

    var startTopPx by remember { mutableFloatStateOf(0f) }
    var closingFromTopPx by remember { mutableFloatStateOf(0f) }
    var closingStartProgress by remember { mutableFloatStateOf(1f) }
    var overlayHeightPx by remember { mutableFloatStateOf(0f) }
    var openedFromInline by remember { mutableStateOf(true) }
    val overlayProgress = remember { Animatable(0f) }

    var knownImeBottomPx by remember { mutableFloatStateOf(0f) }
    val defaultEstimatedImePx = with(density) { 295.dp.toPx() }

    val cardHeight = when {
        overlayHeightPx > 0f -> overlayHeightPx
        inlineHeightPx > 0f -> inlineHeightPx
        else -> with(density) { 92.dp.toPx() }
    }

    val estimatedImePx = if (knownImeBottomPx > 0f) knownImeBottomPx else defaultEstimatedImePx
    val rawTargetBottomPx = when {
        !isEditingName -> maxOf(estimatedImePx, navBottomPx)
        imeTargetBottomPx.toFloat() > navBottomPx -> maxOf(imeTargetBottomPx.toFloat(), navBottomPx)
        imeBottomPx.toFloat() > navBottomPx -> maxOf(imeBottomPx.toFloat(), navBottomPx)
        !imeWaitTimedOut -> maxOf(estimatedImePx, navBottomPx)
        else -> navBottomPx
    }
    val animatedTargetBottomPx by animateFloatAsState(
        targetValue = rawTargetBottomPx,
        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
        label = "themeNameImeBottom"
    )

    val minTopPx = statusTopPx + with(density) { 12.dp.toPx() }
    val targetAboveImeTopPx = (rootHeightPx - animatedTargetBottomPx - cardHeight - with(density) { 8.dp.toPx() })
        .coerceAtLeast(minTopPx)

    val isInlineVisible = hasInlineLayout &&
        inlineHeightPx > 0f &&
        inlineTopPx >= -inlineHeightPx * 0.5f &&
        inlineTopPx <= rootHeightPx
    val fallbackTopPx = (rootHeightPx - navBottomPx - cardHeight - with(density) { 16.dp.toPx() })
        .coerceAtLeast(minTopPx)
    val returnTopPx = if (isInlineVisible) inlineTopPx else fallbackTopPx

    val currentTopPx = if (isEditingName) {
        lerpFloat(startTopPx, targetAboveImeTopPx, overlayProgress.value)
    } else {
        val closeFraction = (overlayProgress.value / closingStartProgress).coerceIn(0f, 1f)
        lerpFloat(returnTopPx, closingFromTopPx, closeFraction)
    }

    fun startEditingName() {
        if (isEditingName) return
        nameTextFieldValue = TextFieldValue(
            text = currentTheme.name,
            selection = TextRange(currentTheme.name.length)
        )
        startTopPx = when {
            showOverlay -> currentTopPx
            isInlineVisible -> inlineTopPx
            else -> fallbackTopPx
        }
        openedFromInline = showOverlay || isInlineVisible
        wasImeTargetActive = false
        wasImeVisibleWhileEditingName = false
        imeWaitTimedOut = false
        showOverlay = true
        isEditingName = true
    }

    fun finishEditingName() {
        if (!isEditingName) return
        closingFromTopPx = currentTopPx
        closingStartProgress = overlayProgress.value.coerceAtLeast(0.01f)
        isEditingName = false
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    BackHandler(enabled = isEditingName) {
        finishEditingName()
    }

    LaunchedEffect(isEditingName) {
        if (isEditingName) {
            overlayProgress.snapTo(0f)
            overlayProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
            )
        } else if (showOverlay) {
            overlayProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
            )
            showOverlay = false
        }
    }

    LaunchedEffect(isEditingName) {
        if (isEditingName) {
            imeWaitTimedOut = false
            delay(320.milliseconds)
            imeWaitTimedOut = true
        } else {
            imeWaitTimedOut = false
        }
    }

    LaunchedEffect(isEditingName, imeTargetBottomPx, imeBottomPx) {
        if (isEditingName) {
            val measuredTarget = imeTargetBottomPx.toFloat()
            if (measuredTarget > navBottomPx + imeDetectionThresholdPx) {
                knownImeBottomPx = measuredTarget
            } else if (imeBottomPx.toFloat() > navBottomPx + imeDetectionThresholdPx && measuredTarget > 0f) {
                delay(180.milliseconds)
                knownImeBottomPx = imeBottomPx.toFloat()
            }
        }
    }

    LaunchedEffect(isEditingName, imeTargetBottomPx, isImeVisible) {
        if (!isEditingName) {
            wasImeTargetActive = false
            wasImeVisibleWhileEditingName = false
        } else {
            val targetAboveThreshold = imeTargetBottomPx.toFloat() > navBottomPx + imeDetectionThresholdPx
            if (targetAboveThreshold) {
                wasImeTargetActive = true
            }

            if (wasImeTargetActive && imeTargetBottomPx == 0) {
                wasImeTargetActive = false
                wasImeVisibleWhileEditingName = false
                finishEditingName()
            } else {
                if (isImeVisible && (targetAboveThreshold || (imeBottomPx.toFloat() > navBottomPx + imeDetectionThresholdPx && imeTargetBottomPx > 0))) {
                    wasImeVisibleWhileEditingName = true
                } else if (wasImeVisibleWhileEditingName && !isImeVisible) {
                    wasImeVisibleWhileEditingName = false
                    wasImeTargetActive = false
                    finishEditingName()
                }
            }
        }
    }

    LaunchedEffect(initialThemeId) {
        if (initialThemeId != null) {
            val theme = ThemeUtils.getAllThemes(context).find { it.id == initialThemeId }
            if (theme != null) {
                currentTheme = theme
            }
        }
    }

    var editIndividualKeys by remember { mutableStateOf(false) }
    var showColorPickerFor by remember { mutableStateOf<((Int) -> Unit)?>(null) }
    var initialColorForPicker by remember { mutableIntStateOf(android.graphics.Color.WHITE) }

    val cropLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uriString = result.data?.getStringExtra("cropped_uri")
            if (uriString != null) {
                scope.launch {
                    val baseTheme = currentTheme
                    val updatedTheme = withContext(Dispatchers.IO) {
                        val bitmap = ThemeUtils.loadBitmapFromUri(context, uriString)
                        if (bitmap != null) {
                            try {
                                ThemeUtils.extractDynamicTheme(bitmap, baseTheme).copy(
                                    backgroundImageUri = uriString,
                                    backgroundColor = android.graphics.Color.TRANSPARENT
                                )
                            } finally {
                                bitmap.recycle()
                            }
                        } else {
                            baseTheme.copy(
                                backgroundImageUri = uriString,
                                backgroundColor = android.graphics.Color.TRANSPARENT
                            )
                        }
                    }
                    currentTheme = updatedTheme
                }
            }
        }
    }

    val pickImageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            val intent = Intent(context, CropImageActivity::class.java).apply {
                putExtra("image_uri", it.toString())
                putExtra("current_theme", ThemeUtils.json.encodeToString(currentTheme))
            }
            cropLauncher.launch(intent, context.settingsSlideEnterOptions())
        }
    }

    val backInteraction = remember { MutableInteractionSource() }
    val backShape = CircleShape

    val fabInteraction = remember { MutableInteractionSource() }
    val fabShape = RoundedCornerShape(28.dp)

    val scrimAlpha by animateFloatAsState(
        targetValue = if (isEditingName) 0.28f else 0f,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "themeNameScrimAlpha"
    )
    val fabProgress by animateFloatAsState(
        targetValue = if (isEditingName) 0f else 1f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "saveFabProgress"
    )
    val overlayShadow by animateDpAsState(
        targetValue = if (isEditingName) 10.dp else 0.dp,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "themeNameOverlayShadow"
    )

    // Máscara de degradado superior (Efecto cristal)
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

    val backdrop = rememberLayerBackdrop()

    CompositionLocalProvider(LocalAppBackdrop provides backdrop) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                rootCoords = coords
                rootHeightPx = coords.size.height.toFloat()
            }
    ) {
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(brush = topBarMaskBrush)
            ) {
                LargeTopAppBar(
                    title = {
                        Text(
                            if (initialThemeId == null) stringResource(R.string.create_theme) else stringResource(R.string.edit_theme),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        LiquidGlassIconButton(
                            onClick = onBack,
                            interactionSource = backInteraction,
                            shape = backShape,
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .size(48.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.btn_back))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Color.Transparent
                    ),
                    scrollBehavior = scrollBehavior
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
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding()),
            contentPadding = PaddingValues(
                bottom = padding.calculateBottomPadding() + 88.dp
            )
        ) {
            // Live Preview (Hero Section)
            stickyHeader(key = "live_preview") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(top = 8.dp, bottom = 8.dp)
                ) {
                    SettingsCardContainer {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(bottom = 12.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Palette,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.live_preview),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            KeyboardPreview(
                                theme = currentTheme,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .wrapContentHeight(),
                                onKeyClick = { key ->
                                    if (editIndividualKeys) {
                                        initialColorForPicker = currentTheme.individualKeyColors[key.value] ?: currentTheme.keyBackgroundColor
                                        showColorPickerFor = { color ->
                                            val newMap = currentTheme.individualKeyColors.toMutableMap()
                                            newMap[key.value] = color
                                            currentTheme = currentTheme.copy(individualKeyColors = newMap)
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // Section 1: Information
            item { CategoryHeader(stringResource(R.string.theme_editor_info), Icons.Default.Edit) }
            item {
                Box(modifier = Modifier.padding(bottom = 8.dp)) {
                    Box(
                        modifier = Modifier
                            .onGloballyPositioned { coords ->
                                val root = rootCoords
                                if (root != null && root.isAttached && coords.isAttached) {
                                    inlineTopPx = root.localPositionOf(coords, Offset.Zero).y
                                    inlineHeightPx = coords.size.height.toFloat()
                                    hasInlineLayout = true
                                }
                            }
                            .alpha(if (showOverlay) 0f else 1f)
                    ) {
                        ThemeNameCard(
                            value = TextFieldValue(currentTheme.name),
                            onValueChange = {},
                            isEditable = false,
                            showDoneAction = false,
                            onStartEditing = { startEditingName() }
                        )
                    }
                }
            }

            // Section 2: Colors
            item { CategoryHeader(stringResource(R.string.theme_editor_main_colors), Icons.Outlined.Palette) }
            item {
                SettingsCardContainer {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(modifier = Modifier.weight(1f)) {
                                ExpressiveColorButton(stringResource(R.string.color_bg), currentTheme.backgroundColor) {
                                    initialColorForPicker = currentTheme.backgroundColor
                                    showColorPickerFor = { currentTheme = currentTheme.copy(backgroundColor = it) }
                                }
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                ExpressiveColorButton(stringResource(R.string.color_keys), currentTheme.keyBackgroundColor) {
                                    initialColorForPicker = currentTheme.keyBackgroundColor
                                    showColorPickerFor = { currentTheme = currentTheme.copy(keyBackgroundColor = it) }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(modifier = Modifier.weight(1f)) {
                                ExpressiveColorButton(stringResource(R.string.color_text), currentTheme.keyTextColor) {
                                    initialColorForPicker = currentTheme.keyTextColor
                                    showColorPickerFor = { currentTheme = currentTheme.copy(keyTextColor = it, isKeyTextColorCustom = true) }
                                }
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                ExpressiveColorButton(stringResource(R.string.color_borders), currentTheme.keyStrokeColor) {
                                    initialColorForPicker = currentTheme.keyStrokeColor
                                    showColorPickerFor = { currentTheme = currentTheme.copy(keyStrokeColor = it) }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(modifier = Modifier.weight(1f)) {
                                ExpressiveColorButton(stringResource(R.string.color_pressed), currentTheme.keyBackgroundPressedColor) {
                                    initialColorForPicker = currentTheme.keyBackgroundPressedColor
                                    showColorPickerFor = { currentTheme = currentTheme.copy(keyBackgroundPressedColor = it) }
                                }
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                ExpressiveColorButton(stringResource(R.string.color_icons), currentTheme.keyboardIconTint) {
                                    initialColorForPicker = currentTheme.keyboardIconTint
                                    showColorPickerFor = { currentTheme = currentTheme.copy(keyboardIconTint = it) }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(modifier = Modifier.weight(1f)) {
                                ExpressiveColorButton(stringResource(R.string.color_popup), currentTheme.popupBackgroundColor) {
                                    initialColorForPicker = currentTheme.popupBackgroundColor
                                    showColorPickerFor = { currentTheme = currentTheme.copy(popupBackgroundColor = it) }
                                }
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                ExpressiveColorButton(stringResource(R.string.color_popup_text), currentTheme.popupTextColor) {
                                    initialColorForPicker = currentTheme.popupTextColor
                                    showColorPickerFor = { currentTheme = currentTheme.copy(popupTextColor = it) }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(modifier = Modifier.weight(1f)) {
                                ExpressiveColorButton(stringResource(R.string.color_shift_active), currentTheme.keyShiftActiveColor ?: currentTheme.keyTextColor) {
                                    initialColorForPicker = currentTheme.keyShiftActiveColor ?: currentTheme.keyTextColor
                                    showColorPickerFor = { currentTheme = currentTheme.copy(keyShiftActiveColor = it) }
                                }
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                ExpressiveColorButton(stringResource(R.string.color_shift_inactive), currentTheme.keyShiftInactiveColor ?: currentTheme.keyBackgroundSpecialColor) {
                                    initialColorForPicker = currentTheme.keyShiftInactiveColor ?: currentTheme.keyBackgroundSpecialColor
                                    showColorPickerFor = { currentTheme = currentTheme.copy(keyShiftInactiveColor = it) }
                                }
                            }
                        }
                    }
                }
            }

            // Section 3: Individual Key Colors
            item { CategoryHeader(stringResource(R.string.theme_editor_individual_colors), Icons.Default.TouchApp) }
            item {
                SettingsCardContainer {
                    SwitchPreferenceItem(
                        title = stringResource(R.string.theme_editor_customize_per_key),
                        subtitle = stringResource(R.string.theme_editor_customize_per_key_summary),
                        checked = editIndividualKeys,
                        onCheckedChange = { editIndividualKeys = it },
                        icon = Icons.Default.TouchApp
                    )

                    if (editIndividualKeys && currentTheme.individualKeyColors.isNotEmpty()) {
                        SettingsGap()
                        val resetColorsInteraction = remember { MutableInteractionSource() }
                        val resetColorsShape = RoundedCornerShape(20.dp)
                        val cardBgColor = MaterialTheme.colorScheme.surfaceContainer
                        val resetColorsBackdrop = rememberCanvasBackdrop { drawRect(cardBgColor) }
                        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.CenterEnd) {
                            LiquidGlassButton(
                                onClick = { currentTheme = currentTheme.copy(individualKeyColors = emptyMap()) },
                                backdrop = resetColorsBackdrop,
                                interactionSource = resetColorsInteraction,
                                shape = resetColorsShape,
                                tintColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                behindColor = cardBgColor,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.theme_editor_reset_colors), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Section 4: Image and Effects
            item { CategoryHeader(stringResource(R.string.theme_editor_image_effects), Icons.Default.Image) }
            item {
                SettingsCardContainer {
                    ListItem(
                        headlineContent = { Text(if (currentTheme.backgroundImageUri == null) stringResource(R.string.theme_editor_no_image) else stringResource(R.string.theme_editor_image_selected), fontWeight = FontWeight.SemiBold) },
                        supportingContent = { Text(stringResource(R.string.theme_editor_pick_image_summary)) },
                        leadingContent = { Icon(Icons.Default.Image, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { pickImageLauncher.launch("image/*") }
                    )

                    if (currentTheme.backgroundImageUri != null) {
                        SettingsGap()
                        ListItem(
                            headlineContent = { Text(stringResource(R.string.theme_editor_delete_image), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold) },
                            leadingContent = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable { currentTheme = currentTheme.copy(backgroundImageUri = null) }
                        )
                    }

                    val hasBackgroundImage = currentTheme.backgroundImageUri != null

                    SettingsGap()
                    ExpressiveSliderSetting(
                        label = stringResource(R.string.theme_editor_bg_opacity),
                        value = currentTheme.backgroundOpacity,
                        range = 0f..1f,
                        enabled = hasBackgroundImage
                    ) {
                        currentTheme = currentTheme.copy(backgroundOpacity = it)
                    }
                    SettingsGap()
                    ExpressiveSliderSetting(
                        label = stringResource(R.string.theme_editor_bg_blur),
                        value = currentTheme.backgroundBlur,
                        range = 0f..25f,
                        enabled = hasBackgroundImage
                    ) {
                        currentTheme = currentTheme.copy(backgroundBlur = it)
                    }
                    SettingsGap()
                    ExpressiveSliderSetting(stringResource(R.string.theme_editor_keys_blur), currentTheme.keysBlur, 0f..25f) {
                        currentTheme = currentTheme.copy(keysBlur = it)
                    }
                    SettingsGap()
                    ExpressiveSliderSetting(stringResource(R.string.theme_editor_keys_opacity), currentTheme.keysOpacity, 0f..1f) {
                        currentTheme = currentTheme.copy(keysOpacity = it)
                    }
                    SettingsGap()
                    ExpressiveSliderSetting(stringResource(R.string.theme_editor_stroke_width), currentTheme.keyStrokeWidth, 0f..10f) {
                        currentTheme = currentTheme.copy(keyStrokeWidth = it)
                    }
                }
            }
        }
        }
    }

    if (showOverlay || scrimAlpha > 0.01f) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrimAlpha))
                .then(
                    if (isEditingName) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            finishEditingName()
                        }
                    } else {
                        Modifier
                    }
                )
        )
    }

    if (showOverlay) {
        LaunchedEffect(isEditingName) {
            if (isEditingName) {
                try {
                    nameFocusRequester.requestFocus()
                } catch (_: Exception) {}
                keyboardController?.show()
            }
        }

        val closeAlpha = if (isEditingName || isInlineVisible || openedFromInline) {
            1f
        } else {
            (overlayProgress.value / closingStartProgress).coerceIn(0f, 1f)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(0, currentTopPx.roundToInt()) }
                .onGloballyPositioned { coords ->
                    overlayHeightPx = coords.size.height.toFloat()
                }
                .graphicsLayer {
                    alpha = closeAlpha
                }
        ) {
            ThemeNameCard(
                value = nameTextFieldValue,
                onValueChange = { newValue ->
                    nameTextFieldValue = newValue
                    currentTheme = currentTheme.copy(name = newValue.text)
                },
                isEditable = isEditingName,
                showDoneAction = isEditingName,
                shadowElevation = overlayShadow,
                focusRequester = nameFocusRequester,
                onStartEditing = { startEditingName() },
                onDone = { finishEditingName() }
            )
        }
    }

    if (fabProgress > 0.01f) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(16.dp)
                .graphicsLayer {
                    alpha = fabProgress
                    val scale = 0.85f + 0.15f * fabProgress
                    scaleX = scale
                    scaleY = scale
                    translationY = (1f - fabProgress) * with(density) { 28.dp.toPx() }
                }
        ) {
            LiquidGlassExtendedFloatingActionButton(
                onClick = {
                    if (!isEditingName) {
                        if (currentTheme.name.isBlank()) {
                            Toast.makeText(context, R.string.toast_enter_theme_name, Toast.LENGTH_SHORT).show()
                            startEditingName()
                        } else {
                            scope.launch {
                                ThemeUtils.saveCustomTheme(context, currentTheme)
                                onSave()
                            }
                        }
                    }
                },
                icon = { Icon(Icons.Default.Save, contentDescription = null) },
                text = { Text(stringResource(R.string.save_theme), fontWeight = FontWeight.Bold) },
                shape = fabShape,
                interactionSource = fabInteraction
            )
        }
    }
    }
    }

    showColorPickerFor?.let { onSelected ->
        ColorPickerDialog(
            initialColor = initialColorForPicker,
            onDismiss = { showColorPickerFor = null },
            onConfirm = {
                onSelected(it)
                showColorPickerFor = null
            }
        )
    }
}

// ---------------------------------------------------------------------------
// Componentes Adaptados al Estilo Expressive
// ---------------------------------------------------------------------------

@Composable
fun SwitchPreferenceItem(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    val contentAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.38f,
        animationSpec = tween(durationMillis = 180),
        label = "switchPreferenceItemAlpha"
    )

    ListItem(
        headlineContent = {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.alpha(contentAlpha)
            )
        },
        supportingContent = subtitle?.let {
            {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.alpha(contentAlpha)
                )
            }
        },
        leadingContent = icon?.let {
            {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(22.dp)
                        .alpha(contentAlpha)
                )
            }
        },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                thumbContent = if (checked) {
                    {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.size(SwitchDefaults.IconSize)
                        )
                    }
                } else null
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange
        )
    )
}

@Composable
fun ExpressiveColorButton(label: String, color: Int, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val shape = rememberMorphingShape(
        interactionSource = interactionSource,
        restCorner = 16.dp,
        pressedCorner = 8.dp
    )

    FilledTonalButton(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = shape,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        contentPadding = PaddingValues(horizontal = 12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .background(Color(color), CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), CircleShape)
            )
            Spacer(Modifier.width(10.dp))
            Text(label, maxLines = 1, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ExpressiveSliderSetting(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit
) {
    val contentAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.38f,
        animationSpec = tween(durationMillis = 180),
        label = "expressiveSliderAlpha"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.alpha(contentAlpha)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.padding(start = 8.dp)
            ) {
                Text(
                    text = String.format("%.2f", value),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            enabled = enabled,
            modifier = Modifier
                .padding(top = 2.dp)
                .fillMaxWidth()
        )
    }
}

// ---------------------------------------------------------------------------
// El ColorPickerDialog mantiene la lógica pero se le añade RoundedCornerShape(28.dp) para consistencia
// ---------------------------------------------------------------------------
@Composable
fun ColorPickerDialog(
    initialColor: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    val controller = rememberColorPickerController()
    val initialComposeColor = remember(initialColor) { Color(initialColor) }
    var selectedColor by remember { mutableStateOf(initialComposeColor) }

    fun formatColorHex(color: Color): String = String.format("#%08X", color.toArgb())

    fun parseColorHex(input: String): Color? {
        val clean = input.trim().removePrefix("#")
        return try {
            val argb = when (clean.length) {
                6 -> (0xFF000000 or clean.toLong(16)).toInt()
                8 -> clean.toLong(16).toInt()
                else -> return null
            }
            Color(argb)
        } catch (_: Exception) {
            null
        }
    }

    var hexInputText by remember { mutableStateOf(formatColorHex(initialComposeColor)) }
    var isHexValid by remember { mutableStateOf(true) }

    val presetColors = remember {
        listOf(
            Color.Transparent, Color.White, Color(0xFFE0E0E0), Color(0xFF757575),
            Color(0xFF212121), Color.Black, Color(0xFFF44336), Color(0xFFE91E63),
            Color(0xFF9C27B0), Color(0xFF2196F3), Color(0xFF00BCD4), Color(0xFF009688),
            Color(0xFF4CAF50), Color(0xFFFFEB3B), Color(0xFFFF9800)
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = {
            Text(
                text = stringResource(R.string.color_picker_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.color_original), style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .background(initialComposeColor, CircleShape)
                                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), CircleShape)
                        )
                    }

                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.color_new), style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .background(selectedColor, CircleShape)
                                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), CircleShape)
                        )
                    }
                }

                HsvColorPicker(
                    modifier = Modifier.fillMaxWidth().height(200.dp),
                    controller = controller,
                    onColorChanged = { envelope ->
                        if (envelope.fromUser) {
                            selectedColor = envelope.color
                            hexInputText = formatColorHex(envelope.color)
                            isHexValid = true
                        }
                    },
                    initialColor = initialComposeColor
                )

                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.color_brightness), style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(2.dp))
                    BrightnessSlider(
                        modifier = Modifier.fillMaxWidth().height(30.dp).clip(RoundedCornerShape(16.dp)),
                        controller = controller
                    )
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.color_opacity), style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(2.dp))
                    AlphaSlider(
                        modifier = Modifier.fillMaxWidth().height(30.dp).clip(RoundedCornerShape(16.dp)),
                        controller = controller
                    )
                }

                OutlinedTextField(
                    value = hexInputText,
                    onValueChange = { input ->
                        hexInputText = input.uppercase()
                        val parsed = parseColorHex(input)
                        if (parsed != null) {
                            isHexValid = true
                            selectedColor = parsed
                            controller.selectByColor(parsed, false)
                        } else {
                            isHexValid = false
                        }
                    },
                    label = { Text(stringResource(R.string.color_hex_code)) },
                    singleLine = true,
                    isError = !isHexValid,
                    supportingText = if (!isHexValid) { { Text(stringResource(R.string.color_hex_hint)) } } else null,
                    trailingIcon = {
                        if (isHexValid) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        } else {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        }
                    },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                )

                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.color_quick_palette), style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(6.dp))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(presetColors) { color ->
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(color)
                                    .border(
                                        width = if (color == selectedColor) 2.dp else 1.dp,
                                        color = if (color == selectedColor) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                                        shape = CircleShape
                                    )
                                    .clickable {
                                        selectedColor = color
                                        hexInputText = formatColorHex(color)
                                        isHexValid = true
                                        controller.selectByColor(color, false)
                                    }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(selectedColor.toArgb()) }, enabled = isHexValid) {
                Text(stringResource(R.string.btn_confirm))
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
fun PreviewThemeEditorScreen() {
    MantisKeyboardTheme {
        ThemeEditorScreen(
            initialThemeId = null,
            onBack = {},
            onSave = {}
        )
    }
}