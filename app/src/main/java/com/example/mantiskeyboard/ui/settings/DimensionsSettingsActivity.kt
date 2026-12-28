package com.example.mantiskeyboard.ui.settings

import android.content.Context
import android.content.res.Configuration
import android.graphics.BlurMaskFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Hexagon
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RoundedCorner
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.toColorInt
import androidx.core.graphics.withTranslation
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.data.repository.ThemeUtils.enableMaxRefreshRate
import com.example.mantiskeyboard.ui.component.LiquidGlassButton
import com.example.mantiskeyboard.ui.component.LiquidGlassIconButton
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.ui.keyboard.components.KeyboardLayoutEngine
import com.example.mantiskeyboard.ui.keyboard.components.KeyboardRenderer
import com.example.mantiskeyboard.ui.keyboard.components.QWERTY_HEIGHT_SCALE
import com.example.mantiskeyboard.ui.theme.MantisKeyboardTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class DimensionsSettingsActivity : AppCompatActivity() {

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

        setContent {
            val dataStore = ThemeUtils.getDataStore(this)
            val initialTheme = remember(this) { ThemeUtils.getAppThemeSync(this) }
            val themeValueFlow = remember { dataStore.data.map { it[ThemeUtils.APP_THEME] ?: "system" } }
            val themeValue by themeValueFlow.collectAsState(initial = initialTheme)

            val isSystemDark = isSystemInDarkTheme()
            val isDark = when (themeValue) {
                "light" -> false
                "dark" -> true
                else -> isSystemDark
            }
            val isDynamic = themeValue == "m3_dynamic" || themeValue == "dynamic"

            DisposableEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { isDark },
                    navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { isDark }
                )
                onDispose {}
            }

            MantisKeyboardTheme(
                darkTheme = isDark,
                dynamicColor = isDynamic
            ) {
                MaterialExpressiveTheme(
                    colorScheme = MaterialTheme.colorScheme,
                    typography = MaterialTheme.typography
                ) {
                    DimensionsSettingsScreen(onBack = { finish() })
                }
            }
        }
    }

    override fun finish() {
        super.finish()
        applyPendingCloseSlideTransition()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DimensionsSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val isInspection = LocalInspectionMode.current
    val scope = rememberCoroutineScope()
    val dataStore = ThemeUtils.getDataStore(context)

    val prefsFlow = remember(dataStore) { dataStore.data }
    val prefs by if (isInspection) {
        remember { mutableStateOf(emptyPreferences()) }
    } else {
        prefsFlow.collectAsState(initial = null)
    }

    var hasLoaded by remember { mutableStateOf(isInspection) }
    if (prefs != null) {
        hasLoaded = true
    }

    val colorScheme = MaterialTheme.colorScheme
    val previewFallbackTheme = remember(colorScheme) {
        KeyboardTheme(
            id = "m3_preview",
            name = "Preview",
            backgroundColor = colorScheme.surfaceContainerLow.toArgb(),
            keyBackgroundColor = colorScheme.surfaceContainerHighest.toArgb(),
            keyBackgroundPressedColor = colorScheme.secondaryContainer.toArgb(),
            keyBackgroundSpecialColor = colorScheme.secondaryContainer.toArgb(),
            keyStrokeColor = colorScheme.outlineVariant.toArgb(),
            keyStrokeWidth = 1.5f,
            keyTextColor = colorScheme.onSurface.toArgb(),
            popupBackgroundColor = colorScheme.surfaceContainerHighest.toArgb(),
            popupTextColor = colorScheme.onSurface.toArgb(),
            popupSelectedBackgroundColor = colorScheme.primary.toArgb(),
            popupSelectedTextColor = colorScheme.onPrimary.toArgb()
        )
    }

    val activeTheme by if (isInspection) {
        remember { mutableStateOf(previewFallbackTheme) }
    } else {
        remember(context) { ThemeUtils.getKeyboardThemeFlow(context) }.collectAsState(initial = previewFallbackTheme)
    }

    val fontPath = prefs?.get(ThemeUtils.CUSTOM_FONT_PATH) ?: "system"
    val showLongPressIndicators = prefs?.get(ThemeUtils.SHOW_LONG_PRESS_INDICATORS) ?: true
    val keyboardHeightPercent = prefs?.get(ThemeUtils.KEYBOARD_HEIGHT) ?: 50
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val heightFactor = KeyboardLayoutEngine.heightFactorFor(keyboardHeightPercent, isLandscape)

    val typeface by produceState(initialValue = Typeface.DEFAULT, key1 = fontPath, key2 = isInspection) {
        value = if (isInspection) {
            Typeface.DEFAULT
        } else {
            when (fontPath) {
                "nunito" -> withContext(Dispatchers.IO) {
                    ResourcesCompat.getFont(context, R.font.nunito) ?: Typeface.DEFAULT
                }
                "system" -> Typeface.DEFAULT
                else -> withContext(Dispatchers.IO) {
                    try {
                        val file = File(fontPath)
                        if (file.exists() && file.length() > 0) {
                            Typeface.createFromFile(file) ?: Typeface.DEFAULT
                        } else {
                            Typeface.DEFAULT
                        }
                    } catch (_: Exception) {
                        Typeface.DEFAULT
                    }
                }
            }
        }
    }

    var hexSize by remember { mutableIntStateOf(ThemeUtils.DEFAULT_HEX_KEY_SIZE) }
    var hexCorner by remember { mutableIntStateOf(ThemeUtils.DEFAULT_HEX_KEY_CORNER_RADIUS) }
    var hexPopupScale by remember { mutableIntStateOf(ThemeUtils.DEFAULT_HEX_POPUP_SCALE) }
    var qwertySize by remember { mutableIntStateOf(ThemeUtils.DEFAULT_QWERTY_KEY_SIZE) }
    var qwertyCorner by remember { mutableIntStateOf(ThemeUtils.DEFAULT_QWERTY_KEY_CORNER_RADIUS) }
    var qwertyPopupScale by remember { mutableIntStateOf(ThemeUtils.DEFAULT_QWERTY_POPUP_SCALE) }
    var initializedFromPrefs by remember { mutableStateOf(isInspection) }
    var resetAnimationJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(prefs) {
        val loaded = prefs ?: return@LaunchedEffect
        if (!initializedFromPrefs) {
            hexSize = ThemeUtils.getHexKeySize(loaded)
            hexCorner = ThemeUtils.getHexKeyCornerRadius(loaded)
            hexPopupScale = ThemeUtils.getHexPopupScale(loaded)
            qwertySize = ThemeUtils.getQwertyKeySize(loaded)
            qwertyCorner = ThemeUtils.getQwertyKeyCornerRadius(loaded)
            qwertyPopupScale = ThemeUtils.getQwertyPopupScale(loaded)
            initializedFromPrefs = true
        }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val backInteraction = remember { MutableInteractionSource() }
    val backShape = CircleShape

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
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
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
                            stringResource(R.string.dimensions_settings_title),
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
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.btn_back)
                            )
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
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 32.dp
            )
        ) {
            // --- CATEGORÍA 1: HEXAGONAL ---
            item {
                CategoryHeader(
                    title = stringResource(R.string.dimensions_category_hexagonal),
                    icon = Icons.Default.Hexagon
                )
            }
            item {
                SettingsCardContainer {
                    KeyDimensionPreviewSection(
                        isRectangular = false,
                        keySizePercent = hexSize,
                        cornerPercent = hexCorner,
                        popupScalePercent = hexPopupScale,
                        heightFactor = heightFactor,
                        theme = activeTheme,
                        typeface = typeface,
                        showLongPressIndicators = showLongPressIndicators
                    )
                    SettingsGap()
                    DimensionSliderItem(
                        title = stringResource(R.string.dimensions_key_size_title),
                        subtitle = stringResource(R.string.dimensions_key_size_summary),
                        value = hexSize,
                        min = 50,
                        max = 100,
                        icon = Icons.Default.FitScreen,
                        isLoaded = hasLoaded,
                        onValueChange = {
                            resetAnimationJob?.cancel()
                            hexSize = it
                        },
                        onPersist = { finalVal ->
                            scope.launch {
                                withContext(NonCancellable) {
                                    dataStore.edit { it[ThemeUtils.HEX_KEY_SIZE] = finalVal }
                                }
                            }
                        }
                    )
                    SettingsGap()
                    DimensionSliderItem(
                        title = stringResource(R.string.dimensions_corner_curvature_title),
                        subtitle = stringResource(R.string.dimensions_corner_curvature_summary),
                        value = hexCorner,
                        min = 0,
                        max = 100,
                        icon = Icons.Default.RoundedCorner,
                        isLoaded = hasLoaded,
                        onValueChange = {
                            resetAnimationJob?.cancel()
                            hexCorner = it
                        },
                        onPersist = { finalVal ->
                            scope.launch {
                                withContext(NonCancellable) {
                                    dataStore.edit { it[ThemeUtils.HEX_KEY_CORNER_RADIUS] = finalVal }
                                }
                            }
                        }
                    )
                    SettingsGap()
                    DimensionSliderItem(
                        title = stringResource(R.string.setting_popup_scale),
                        subtitle = stringResource(R.string.setting_popup_scale_summary),
                        value = hexPopupScale,
                        min = 40,
                        max = 150,
                        icon = Icons.Default.OpenInFull,
                        isLoaded = hasLoaded,
                        onValueChange = {
                            resetAnimationJob?.cancel()
                            hexPopupScale = it
                        },
                        onPersist = { finalVal ->
                            scope.launch {
                                withContext(NonCancellable) {
                                    dataStore.edit { it[ThemeUtils.HEX_POPUP_SCALE] = finalVal }
                                }
                            }
                        }
                    )
                }
            }

            // --- CATEGORÍA 2: QWERTY ---
            item {
                CategoryHeader(
                    title = stringResource(R.string.dimensions_category_qwerty),
                    icon = Icons.Default.Keyboard
                )
            }
            item {
                SettingsCardContainer {
                    KeyDimensionPreviewSection(
                        isRectangular = true,
                        keySizePercent = qwertySize,
                        cornerPercent = qwertyCorner,
                        popupScalePercent = qwertyPopupScale,
                        heightFactor = heightFactor,
                        theme = activeTheme,
                        typeface = typeface,
                        showLongPressIndicators = showLongPressIndicators
                    )
                    SettingsGap()
                    DimensionSliderItem(
                        title = stringResource(R.string.dimensions_key_size_title),
                        subtitle = stringResource(R.string.dimensions_key_size_summary),
                        value = qwertySize,
                        min = 50,
                        max = 100,
                        icon = Icons.Default.FitScreen,
                        isLoaded = hasLoaded,
                        onValueChange = {
                            resetAnimationJob?.cancel()
                            qwertySize = it
                        },
                        onPersist = { finalVal ->
                            scope.launch {
                                withContext(NonCancellable) {
                                    dataStore.edit { it[ThemeUtils.QWERTY_KEY_SIZE] = finalVal }
                                }
                            }
                        }
                    )
                    SettingsGap()
                    DimensionSliderItem(
                        title = stringResource(R.string.dimensions_corner_curvature_title),
                        subtitle = stringResource(R.string.dimensions_corner_curvature_summary),
                        value = qwertyCorner,
                        min = 0,
                        max = 100,
                        icon = Icons.Default.RoundedCorner,
                        isLoaded = hasLoaded,
                        onValueChange = {
                            resetAnimationJob?.cancel()
                            qwertyCorner = it
                        },
                        onPersist = { finalVal ->
                            scope.launch {
                                withContext(NonCancellable) {
                                    dataStore.edit { it[ThemeUtils.QWERTY_KEY_CORNER_RADIUS] = finalVal }
                                }
                            }
                        }
                    )
                    SettingsGap()
                    DimensionSliderItem(
                        title = stringResource(R.string.setting_popup_scale),
                        subtitle = stringResource(R.string.setting_popup_scale_summary),
                        value = qwertyPopupScale,
                        min = 40,
                        max = 150,
                        icon = Icons.Default.OpenInFull,
                        isLoaded = hasLoaded,
                        onValueChange = {
                            resetAnimationJob?.cancel()
                            qwertyPopupScale = it
                        },
                        onPersist = { finalVal ->
                            scope.launch {
                                withContext(NonCancellable) {
                                    dataStore.edit { it[ThemeUtils.QWERTY_POPUP_SCALE] = finalVal }
                                }
                            }
                        }
                    )
                }
            }

            // --- RESTABLECER DIMENSIONES ---
            item {
                Spacer(modifier = Modifier.height(24.dp))
                val resetInteraction = remember { MutableInteractionSource() }
                val resetShape = RoundedCornerShape(28.dp)

                val resetBgColor = MaterialTheme.colorScheme.background
                val resetBackdrop = rememberCanvasBackdrop { drawRect(resetBgColor) }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    LiquidGlassButton(
                        onClick = {
                            resetAnimationJob?.cancel()
                            val startHexSize = hexSize
                            val startHexCorner = hexCorner
                            val startHexPopupScale = hexPopupScale
                            val startQwertySize = qwertySize
                            val startQwertyCorner = qwertyCorner
                            val startQwertyPopupScale = qwertyPopupScale

                            scope.launch {
                                withContext(NonCancellable) {
                                    ThemeUtils.resetDimensionsSettings(context)
                                }
                            }
                            resetAnimationJob = scope.launch {
                                val progress = Animatable(0f)
                                progress.animateTo(
                                    targetValue = 1f,
                                    animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
                                ) {
                                    val t = value
                                    hexSize = (startHexSize + (ThemeUtils.DEFAULT_HEX_KEY_SIZE - startHexSize) * t).roundToInt()
                                    hexCorner = (startHexCorner + (ThemeUtils.DEFAULT_HEX_KEY_CORNER_RADIUS - startHexCorner) * t).roundToInt()
                                    hexPopupScale = (startHexPopupScale + (ThemeUtils.DEFAULT_HEX_POPUP_SCALE - startHexPopupScale) * t).roundToInt()
                                    qwertySize = (startQwertySize + (ThemeUtils.DEFAULT_QWERTY_KEY_SIZE - startQwertySize) * t).roundToInt()
                                    qwertyCorner = (startQwertyCorner + (ThemeUtils.DEFAULT_QWERTY_KEY_CORNER_RADIUS - startQwertyCorner) * t).roundToInt()
                                    qwertyPopupScale = (startQwertyPopupScale + (ThemeUtils.DEFAULT_QWERTY_POPUP_SCALE - startQwertyPopupScale) * t).roundToInt()
                                }
                            }
                            Toast.makeText(context, R.string.reset_dimensions_toast, Toast.LENGTH_SHORT).show()
                        },
                        backdrop = resetBackdrop,
                        interactionSource = resetInteraction,
                        shape = resetShape,
                        tintColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.btn_reset_dimensions), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        }
    }
    }
}

@Composable
private fun DimensionSliderItem(
    title: String,
    subtitle: String,
    value: Int,
    min: Int,
    max: Int,
    icon: ImageVector,
    isLoaded: Boolean,
    onValueChange: (Int) -> Unit,
    onPersist: (Int) -> Unit
) {
    if (!isLoaded) {
        Box(modifier = Modifier.fillMaxWidth().height(104.dp))
        return
    }

    var isDragging by remember { mutableStateOf(false) }
    val latestValueRef = remember { mutableIntStateOf(value) }
    val sliderState = remember(min, max) {
        SliderState(
            value = value.toFloat(),
            trackRange = min.toFloat()..max.toFloat()
        )
    }

    LaunchedEffect(value) {
        if (!isDragging) {
            latestValueRef.intValue = value
            sliderState.value = value.toFloat()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier
                    .padding(start = 8.dp)
                    .defaultMinSize(minWidth = 62.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "$value%",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1
                    )
                }
            }
        }
        Slider(
            state = sliderState,
            onValueChange = { newValue ->
                isDragging = true
                val clamped = newValue.coerceIn(min.toFloat(), max.toFloat())
                sliderState.value = clamped
                val rounded = clamped.roundToInt().coerceIn(min, max)
                if (rounded != latestValueRef.intValue) {
                    latestValueRef.intValue = rounded
                    onValueChange(rounded)
                }
            },
            onValueChangeFinished = {
                isDragging = false
                val finalVal = latestValueRef.intValue
                sliderState.value = finalVal.toFloat()
                onPersist(finalVal)
            },
            modifier = Modifier
                .padding(start = 38.dp, top = 2.dp)
                .fillMaxWidth()
        )
    }
}

@Composable
private fun KeyDimensionPreviewSection(
    isRectangular: Boolean,
    keySizePercent: Int,
    cornerPercent: Int,
    popupScalePercent: Int,
    heightFactor: Float,
    theme: KeyboardTheme,
    typeface: Typeface,
    showLongPressIndicators: Boolean
) {
    val context = LocalContext.current
    val renderer = remember(context) { KeyboardRenderer(context) }
    DisposableEffect(renderer) {
        onDispose {
            renderer.release()
        }
    }

    val keyScale = (keySizePercent.coerceIn(50, 100)) / 100f
    val popupScale = (popupScalePercent.coerceIn(40, 150)) / 100f
    val hexRounding = ThemeUtils.hexCornerPercentToRounding(cornerPercent)
    val qwertyFactor = ThemeUtils.qwertyCornerPercentToFactor(cornerPercent)

    val previewContainerBg = if (android.graphics.Color.alpha(theme.backgroundColor) > 40) {
        Color(theme.backgroundColor)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest
    }

    val popupBgPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL } }
    val popupTextPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER } }
    val popupStrokePaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f } }
    val popupShadowPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            maskFilter = BlurMaskFilter(10f, BlurMaskFilter.Blur.NORMAL)
        }
    }
    val reusablePath = remember { Path() }
    val reusableRect = remember { RectF() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Default.Visibility,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.dimensions_preview_label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(
                    text = stringResource(R.string.dimensions_preview_mode_key),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(172.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(previewContainerBg)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(20.dp)
                )
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas

                renderer.applyThemeColors(theme)
                renderer.sharedTypeface = typeface
                renderer.hexKeyRounding = hexRounding
                renderer.qwertyKeyCornerFactor = qwertyFactor
                renderer.showLongPressIndicators = showLongPressIndicators
                renderer.layoutMode = KeyboardLayoutEngine.LayoutMode.ALPHA

                val centerX = w / 2f
                val baseRowY = h * 0.72f
                val floatingCenterY = h * 0.28f

                val labels = if (isRectangular) listOf("w", "e", "r") else listOf("a", "e", "s")
                val altsForCenter = listOf("é", "è", "ë", "ê")

                val sampleKeys: List<KeyboardLayoutEngine.Key>
                val centerKey: KeyboardLayoutEngine.Key

                if (isRectangular) {
                    val qwertyCellAspect = (10f * QWERTY_HEIGHT_SCALE / (4f * sqrt(3f))) * heightFactor
                    val cellH = min(h * 0.36f, (w / 4.2f) * qwertyCellAspect)
                    val cellW = cellH / qwertyCellAspect
                    val rx = (cellW / 2f) * 0.95f * keyScale
                    val ry = (cellH / 2f) * 0.90f * keyScale
                    sampleKeys = labels.mapIndexed { idx, label ->
                        val offset = (idx - 1) * cellW
                        KeyboardLayoutEngine.Key(
                            display = label,
                            type = KeyboardLayoutEngine.KeyType.CHAR,
                            value = label,
                            alternatives = if (idx == 1) altsForCenter else emptyList(),
                            cx = centerX + offset,
                            cy = baseRowY,
                            rx = rx,
                            ry = ry,
                            keyScale = keyScale,
                            isRectangular = true,
                            cornerFactor = qwertyFactor
                        )
                    }
                    centerKey = sampleKeys[1]
                } else {
                    val r = min(w / 7.2f, (h * 0.20f) / heightFactor.coerceAtLeast(0.7f))
                    val hw = r * sqrt(3f)
                    val dr = r * keyScale
                    val dry = dr * heightFactor
                    sampleKeys = labels.mapIndexed { idx, label ->
                        val offset = (idx - 1) * hw
                        KeyboardLayoutEngine.Key(
                            display = label,
                            type = KeyboardLayoutEngine.KeyType.CHAR,
                            value = label,
                            alternatives = if (idx == 1) altsForCenter else emptyList(),
                            cx = centerX + offset,
                            cy = baseRowY,
                            rx = dr,
                            ry = dry,
                            keyScale = keyScale,
                            isRectangular = false,
                            cornerRounding = hexRounding
                        )
                    }
                    centerKey = sampleKeys[1]
                }

                drawIntoCanvas { canvas ->
                    val nativeCanvas = canvas.nativeCanvas

                    // 1. Dibujar las 3 teclas reales para apreciar tamaño, espaciado y esquinas
                    sampleKeys.forEachIndexed { idx, key ->
                        renderer.drawSingleKey(
                            canvas = nativeCanvas,
                            key = key,
                            theme = theme,
                            pressed = idx == 1,
                            shifted = false,
                            capsLock = false,
                            appliedScale = 1.0f
                        )
                    }

                    // 2. Dibujar el Pop-up de vista previa escalado por popupScale y con la curvatura configurada
                    val bgColor = if (renderer.colorPopupBg != 0) renderer.colorPopupBg else theme.popupBackgroundColor
                    val txtColor = if (renderer.colorPopupText != 0) renderer.colorPopupText else theme.popupTextColor
                    val strokeColor = if (renderer.strokeWidth > 0f) renderer.colorStroke else android.graphics.Color.TRANSPARENT

                    popupBgPaint.color = if (bgColor != 0) bgColor else android.graphics.Color.WHITE
                    popupStrokePaint.color = strokeColor
                    popupShadowPaint.color = if (renderer.colorPopupShadow != 0) renderer.colorPopupShadow else "#40000000".toColorInt()
                    popupTextPaint.typeface = typeface

                    val rawPrx = centerKey.rx * 1.35f * popupScale
                    val rawPry = centerKey.ry * 1.35f * popupScale
                    val maxPrx = w * 0.26f
                    val maxPry = min(
                        floatingCenterY - 6f,
                        (baseRowY - centerKey.ry - 6f) - floatingCenterY
                    ).coerceAtLeast(18f)
                    val clampScale = min(1f, min(maxPrx / rawPrx.coerceAtLeast(1f), maxPry / rawPry.coerceAtLeast(1f)))
                    val prx = (rawPrx * clampScale).coerceAtLeast(18f)
                    val pry = (rawPry * clampScale).coerceAtLeast(18f)

                    reusablePath.reset()
                    if (isRectangular) {
                        val cr = min(prx, pry) * qwertyFactor
                        reusableRect.set(centerX - prx, floatingCenterY - pry, centerX + prx, floatingCenterY + pry)
                        reusablePath.addRoundRect(reusableRect, cr, cr, Path.Direction.CW)
                    } else {
                        renderer.updateHexPath(reusablePath, centerX, floatingCenterY, prx, pry, hexRounding)
                    }

                    nativeCanvas.withTranslation(0f, 4f) {
                        drawPath(reusablePath, popupShadowPaint)
                    }

                    nativeCanvas.drawPath(reusablePath, popupBgPaint)
                    if (strokeColor != android.graphics.Color.TRANSPARENT) {
                        nativeCanvas.drawPath(reusablePath, popupStrokePaint)
                    }

                    popupTextPaint.color = if (txtColor != 0) txtColor else android.graphics.Color.BLACK
                    popupTextPaint.textSize = min(prx, pry) * 1.15f
                    val ty = floatingCenterY - (popupTextPaint.ascent() + popupTextPaint.descent()) / 2f
                    nativeCanvas.drawText(centerKey.display, centerX, ty, popupTextPaint)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Preview(name = "Light Mode", showBackground = true, showSystemUi = true)
@Preview(
    name = "Dark Mode",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
    showSystemUi = true
)
@Composable
fun PreviewDimensionsSettingsScreen() {
    MantisKeyboardTheme {
        MaterialExpressiveTheme(
            colorScheme = MaterialTheme.colorScheme
        ) {
            DimensionsSettingsScreen(onBack = {})
        }
    }
}
