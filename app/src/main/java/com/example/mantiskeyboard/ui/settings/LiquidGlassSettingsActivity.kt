package com.example.mantiskeyboard.ui.settings

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.R

// --- IMPORTACIONES DEL SISTEMA LIQUID GLASS Y BACKDROP DE TU PROYECTO ---
import com.example.mantiskeyboard.ui.component.*

import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.data.repository.ThemeUtils.enableMaxRefreshRate
import com.example.mantiskeyboard.ui.theme.MantisKeyboardTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class LiquidGlassSettingsActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: android.content.Context) {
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
            MantisKeyboardTheme {
                LiquidGlassSettingsScreen(onBack = { finish() })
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
fun LiquidGlassSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val sharedGlassFlow = remember(context) { ThemeUtils.observeGlassEffectConfig(context) }
    val persistedConfig by sharedGlassFlow.collectAsState()
    var draggingConfig by remember { mutableStateOf<GlassEffectConfig?>(null) }
    val currentConfig = draggingConfig ?: persistedConfig

    val persistConfig: (GlassEffectConfig) -> Unit = { configToSave ->
        scope.launch {
            ThemeUtils.saveGlassEffectConfig(context, configToSave)
            if (draggingConfig == configToSave) {
                draggingConfig = null
            }
        }
    }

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
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val screenBackdrop = rememberLayerBackdrop()

    CompositionLocalProvider(LocalAppBackdrop provides screenBackdrop) {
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
                            stringResource(R.string.setting_liquid_glass_title),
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
                            modifier = Modifier.padding(start = 4.dp).size(48.dp)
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
                .layerBackdrop(screenBackdrop)
                .background(MaterialTheme.colorScheme.background)
        ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding()),
            contentPadding = PaddingValues(
                bottom = padding.calculateBottomPadding() + 88.dp
            )
        ) {
            // --- HEROS PREVIEW SECTION ---
            stickyHeader {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(vertical = 4.dp)
                ) {
                    LiquidGlassLivePreviewCard(config = currentConfig)
                }
            }

            val glassEnabled = currentConfig.globalEnabled
            val blurAndVibrancyEnabled = glassEnabled && currentConfig.style != GlassStyle.TRANSPARENT
            val directLightEnabled = blurAndVibrancyEnabled && currentConfig.gyroscopeHighlightEnabled
            val lensControlsEnabled = glassEnabled && currentConfig.style == GlassStyle.LIQUID
            val lensEffectsEnabled = lensControlsEnabled && (currentConfig.lensHeight > 0f || currentConfig.lensAmount > 0f)

            // --- SECCIÓN 1: Estado y Estilo del Cristal ---
            item { CategoryHeader(stringResource(R.string.section_glass_status_style), Icons.Default.AutoAwesome) }
            item {
                SettingsCardContainer {
                    SwitchPreference(
                        title = stringResource(R.string.setting_liquid_glass_title),
                        subtitle = stringResource(R.string.glass_enabled_summary),
                        key = ThemeUtils.GLASS_GLOBAL_ENABLED,
                        defaultValue = true,
                        icon = Icons.Default.WaterDrop,
                        context = context
                    )

                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    var showStyleDialog by remember { mutableStateOf(false) }
                    val styleAlpha by animateFloatAsState(
                        targetValue = if (glassEnabled) 1f else 0.38f,
                        animationSpec = tween(durationMillis = 180),
                        label = "glassStyleAlpha"
                    )

                    ListItem(
                        headlineContent = { Text(stringResource(R.string.glass_style_title), fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            Text(
                                when (currentConfig.style) {
                                    GlassStyle.LIQUID -> stringResource(R.string.glass_style_liquid_summary)
                                    GlassStyle.FROSTED -> stringResource(R.string.glass_style_frosted_summary)
                                    GlassStyle.TRANSPARENT -> stringResource(R.string.glass_style_transparent_summary)
                                }
                            )
                        },
                        leadingContent = { Icon(Icons.Default.Style, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier
                            .alpha(styleAlpha)
                            .clickable(enabled = glassEnabled) { showStyleDialog = true }
                    )

                    if (showStyleDialog) {
                        AlertDialog(
                            onDismissRequest = { showStyleDialog = false },
                            title = { Text(stringResource(R.string.select_glass_style_dialog)) },
                            text = {
                                Column {
                                    listOf(
                                        GlassStyle.LIQUID to stringResource(R.string.glass_style_liquid_option),
                                        GlassStyle.FROSTED to stringResource(R.string.glass_style_frosted_option),
                                        GlassStyle.TRANSPARENT to stringResource(R.string.glass_style_transparent_summary)
                                    ).forEach { (styleOption, label) ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    scope.launch {
                                                        ThemeUtils.setGlassStyle(context, styleOption)
                                                    }
                                                    showStyleDialog = false
                                                }
                                                .padding(16.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            RadioButton(
                                                selected = currentConfig.style == styleOption,
                                                onClick = null
                                            )
                                            Spacer(Modifier.width(16.dp))
                                            Text(label)
                                        }
                                    }
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = { showStyleDialog = false }) { Text(stringResource(R.string.btn_cancel)) }
                            }
                        )
                    }
                }
            }

            // --- SECCIÓN 2: Desenfoque y Refracción ---
            item { CategoryHeader(stringResource(R.string.section_blur_refraction), Icons.Default.BlurOn) }
            item {
                SettingsCardContainer {
                    FloatSliderPreference(
                        title = stringResource(R.string.glass_blur_radius),
                        subtitle = stringResource(R.string.glass_blur_radius_summary),
                        value = currentConfig.blurRadius,
                        min = 0f,
                        max = 50f,
                        unit = " dp",
                        icon = Icons.Default.BlurOn,
                        enabled = blurAndVibrancyEnabled,
                        onValueChange = { newValue: Float ->
                            draggingConfig = currentConfig.copy(blurRadius = newValue)
                        },
                        onValueChangeFinished = {
                            draggingConfig?.let(persistConfig)
                        }
                    )

                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    FloatSliderPreference(
                        title = stringResource(R.string.glass_vibrancy),
                        subtitle = stringResource(R.string.glass_vibrancy_summary),
                        value = currentConfig.vibrancy * 100f / 1.2f,
                        min = 0f,
                        max = 166f,
                        unit = "%",
                        icon = Icons.Default.ColorLens,
                        enabled = blurAndVibrancyEnabled,
                        onValueChange = { newValue: Float ->
                            val vibrancyVal = (newValue / 100f) * 1.2f
                            draggingConfig = currentConfig.copy(vibrancy = vibrancyVal)
                        },
                        onValueChangeFinished = {
                            draggingConfig?.let(persistConfig)
                        }
                    )

                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    FloatSliderPreference(
                        title = stringResource(R.string.glass_lens_height),
                        subtitle = stringResource(R.string.glass_lens_height_summary),
                        value = currentConfig.lensHeight * 100f,
                        min = 0f,
                        max = 100f,
                        unit = "%",
                        icon = Icons.Default.Lens,
                        enabled = lensControlsEnabled,
                        onValueChange = { newValue: Float ->
                            draggingConfig = currentConfig.copy(lensHeight = newValue / 100f)
                        },
                        onValueChangeFinished = {
                            draggingConfig?.let(persistConfig)
                        }
                    )

                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    FloatSliderPreference(
                        title = stringResource(R.string.glass_lens_amount),
                        subtitle = stringResource(R.string.glass_lens_amount_summary),
                        value = currentConfig.lensAmount * 100f,
                        min = 0f,
                        max = 100f,
                        unit = "%",
                        icon = Icons.Default.FitScreen,
                        enabled = lensControlsEnabled,
                        onValueChange = { newValue: Float ->
                            draggingConfig = currentConfig.copy(lensAmount = newValue / 100f)
                        },
                        onValueChangeFinished = {
                            draggingConfig?.let(persistConfig)
                        }
                    )
                }
            }

            // --- SECCIÓN 3: Superficie y Efectos 3D ---
            item { CategoryHeader(stringResource(R.string.section_surface_3d_effects), Icons.Default.Layers) }
            item {
                SettingsCardContainer {
                    FloatSliderPreference(
                        title = stringResource(R.string.glass_surface_opacity),
                        subtitle = stringResource(R.string.glass_surface_opacity_summary),
                        value = currentConfig.surfaceOpacity * 100f,
                        min = 0f,
                        max = 100f,
                        unit = "%",
                        icon = Icons.Default.Opacity,
                        enabled = glassEnabled,
                        onValueChange = { newValue: Float ->
                            draggingConfig = currentConfig.copy(surfaceOpacity = newValue / 100f)
                        },
                        onValueChangeFinished = {
                            draggingConfig?.let(persistConfig)
                        }
                    )

                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    SwitchPreference(
                        title = stringResource(R.string.glass_gyroscope_highlight),
                        subtitle = stringResource(R.string.glass_gyroscope_highlight_summary),
                        key = ThemeUtils.GLASS_GYROSCOPE_HIGHLIGHT,
                        defaultValue = true,
                        icon = Icons.Default.ScreenRotation,
                        enabled = blurAndVibrancyEnabled,
                        context = context
                    )

                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    SwitchPreference(
                        title = stringResource(R.string.glass_gyroscope_surface_sheen),
                        subtitle = stringResource(R.string.glass_gyroscope_surface_sheen_summary),
                        key = ThemeUtils.GLASS_GYROSCOPE_SURFACE_SHEEN,
                        defaultValue = false,
                        icon = Icons.Default.LightMode,
                        enabled = directLightEnabled,
                        context = context
                    )

                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    SwitchPreference(
                        title = stringResource(R.string.glass_depth_effect),
                        subtitle = stringResource(R.string.glass_depth_effect_summary),
                        key = ThemeUtils.GLASS_DEPTH_EFFECT,
                        defaultValue = false,
                        icon = Icons.Default.ViewInAr,
                        enabled = lensEffectsEnabled,
                        context = context
                    )

                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    SwitchPreference(
                        title = stringResource(R.string.glass_chromatic_aberration),
                        subtitle = stringResource(R.string.glass_chromatic_aberration_summary),
                        key = ThemeUtils.GLASS_CHROMATIC_ABERRATION,
                        defaultValue = false,
                        icon = Icons.Default.FilterVintage,
                        enabled = lensEffectsEnabled,
                        context = context
                    )
                }
            }

            // --- RESTABLECER AJUSTES DE CRISTAL ---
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
                            scope.launch {
                                ThemeUtils.resetGlassEffectConfig(context)
                            }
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
                        Text(stringResource(R.string.btn_reset_liquid_glass), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        }
    }
    }
}

@Composable
fun LiquidGlassLivePreviewCard(config: GlassEffectConfig) {
    val backdrop = rememberLayerBackdrop()
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    val styleLabel = when (config.style) {
        GlassStyle.LIQUID -> stringResource(R.string.glass_style_liquid_option)
        GlassStyle.FROSTED -> stringResource(R.string.glass_style_frosted_option)
        GlassStyle.TRANSPARENT -> stringResource(R.string.glass_style_transparent_summary)
    }.substringBefore(" (")

    val previewBehindColor = if (isDark) Color(0xFF102042) else Color(0xFFE3EEF9)
    val previewFallbackColor = if (config.surfaceTintColor != Color.Unspecified) {
        config.surfaceTintColor
    } else if (isDark) {
        Color(0xFF1C1C1E)
    } else {
        Color(0xFFF8F9FC)
    }
    val preferredContentColor = if (isDark) Color.White else Color(0xFF11141B)
    val adaptiveTint = if (config.surfaceTintColor != Color.Unspecified) {
        config.surfaceTintColor
    } else if (isDark) {
        Color(0xFF4A4A4E)
    } else {
        Color(0xFFFAFAFA)
    }
    val glassContentColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = preferredContentColor,
        tintColor = adaptiveTint,
        config = config,
        behindColor = previewBehindColor,
    )

    var selectedTabIndex by remember { mutableIntStateOf(0) }
    val animatedTabIndex by animateFloatAsState(
        targetValue = selectedTabIndex.toFloat(),
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 460f),
        label = "preview_dock_tab_index"
    )
    val dockScope = rememberCoroutineScope()
    val dockHighlight = remember(dockScope) {
        InteractiveHighlight(
            animationScope = dockScope,
            sheenAlpha = 0.12f,
            spotAlpha = 0.24f,
        )
    }
    val dockLayerBlock = rememberInteractiveLayerBlock(
        interactiveHighlight = dockHighlight,
        pressScaleDp = 1.5.dp,
        applyTranslation = false,
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.glass_live_preview),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )

                Spacer(Modifier.width(12.dp))

                Text(
                    text = styleLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(10.dp))

            CompositionLocalProvider(
                LocalAppBackdrop provides backdrop,
                LocalGlassEffectConfig provides config
            ) {
                val frameShape = remember { RoundedCornerShape(22.dp) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(192.dp)
                        .clip(frameShape)
                        .border(
                            width = 0.5.dp,
                            color = if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f),
                            shape = frameShape
                        )
                ) {
                    // Capa 1: Fondo orgánico fluido estilo estudio Apple (ondas de seda luminosa
                    // con crestas nítidas para apreciar refracción óptica, blur y vibración)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .layerBackdrop(backdrop)
                            .background(
                                brush = if (isDark) {
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color(0xFF040712),
                                            Color(0xFF0A142E),
                                            Color(0xFF080D1F)
                                        )
                                    )
                                } else {
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color(0xFFF6F8FD),
                                            Color(0xFFECF3FC),
                                            Color(0xFFF7F0F9)
                                        )
                                    )
                                }
                            )
                    ) {
                        val ribbon1 = remember { Path() }
                        val ribbon2 = remember { Path() }
                        val ribbon3 = remember { Path() }
                        val crestPath = remember { Path() }

                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val w = size.width
                            val h = size.height

                            // Halo ambiental suave de estudio
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = if (isDark) {
                                        listOf(Color(0xFF2563EB).copy(alpha = 0.55f), Color.Transparent)
                                    } else {
                                        listOf(Color(0xFF60A5FA).copy(alpha = 0.42f), Color.Transparent)
                                    },
                                    center = Offset(w * 0.22f, h * 0.25f),
                                    radius = w * 0.65f
                                ),
                                radius = w * 0.65f,
                                center = Offset(w * 0.22f, h * 0.25f)
                            )
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = if (isDark) {
                                        listOf(Color(0xFF9333EA).copy(alpha = 0.48f), Color.Transparent)
                                    } else {
                                        listOf(Color(0xFFC084FC).copy(alpha = 0.36f), Color.Transparent)
                                    },
                                    center = Offset(w * 0.84f, h * 0.22f),
                                    radius = w * 0.58f
                                ),
                                radius = w * 0.58f,
                                center = Offset(w * 0.84f, h * 0.22f)
                            )

                            // Pliegue de seda 1: onda profunda azul-índigo
                            ribbon1.reset()
                            ribbon1.moveTo(-w * 0.05f, h * 0.72f)
                            ribbon1.cubicTo(
                                w * 0.22f, h * 0.12f,
                                w * 0.58f, h * 0.92f,
                                w * 1.06f, h * 0.28f
                            )
                            ribbon1.lineTo(w * 1.06f, h * 1.08f)
                            ribbon1.lineTo(-w * 0.05f, h * 1.08f)
                            ribbon1.close()
                            drawPath(
                                path = ribbon1,
                                brush = Brush.linearGradient(
                                    colors = if (isDark) {
                                        listOf(
                                            Color(0xFF1E3A8A),
                                            Color(0xFF3B82F6),
                                            Color(0xFF6366F1),
                                            Color(0xFF1E1B4B)
                                        )
                                    } else {
                                        listOf(
                                            Color(0xFF93C5FD),
                                            Color(0xFF60A5FA),
                                            Color(0xFFA5B4FC),
                                            Color(0xFFDBEAFE)
                                        )
                                    },
                                    start = Offset(0f, h * 0.25f),
                                    end = Offset(w, h)
                                )
                            )

                            // Pliegue de seda 2: cinta luminosa cian-agua cruzando detrás del cristal
                            ribbon2.reset()
                            ribbon2.moveTo(-w * 0.06f, h * 0.42f)
                            ribbon2.cubicTo(
                                w * 0.26f, h * 0.78f,
                                w * 0.62f, h * 0.06f,
                                w * 1.06f, h * 0.56f
                            )
                            ribbon2.lineTo(w * 1.06f, h * 0.84f)
                            ribbon2.cubicTo(
                                w * 0.64f, h * 0.36f,
                                w * 0.28f, h * 1.04f,
                                -w * 0.06f, h * 0.68f
                            )
                            ribbon2.close()
                            drawPath(
                                path = ribbon2,
                                brush = Brush.linearGradient(
                                    colors = if (isDark) {
                                        listOf(
                                            Color(0xFF0284C7).copy(alpha = 0.92f),
                                            Color(0xFF22D3EE).copy(alpha = 0.96f),
                                            Color(0xFF38BDF8).copy(alpha = 0.90f),
                                            Color(0xFF818CF8).copy(alpha = 0.85f)
                                        )
                                    } else {
                                        listOf(
                                            Color(0xFF38BDF8).copy(alpha = 0.78f),
                                            Color(0xFF06B6D4).copy(alpha = 0.72f),
                                            Color(0xFF7DD3FC).copy(alpha = 0.84f),
                                            Color(0xFFC4B5FD).copy(alpha = 0.74f)
                                        )
                                    },
                                    start = Offset(0f, h * 0.35f),
                                    end = Offset(w, h * 0.65f)
                                )
                            )

                            // Pliegue de seda 3: acento escultórico coral-magenta en el tercio derecho
                            ribbon3.reset()
                            ribbon3.moveTo(w * 0.32f, h * 1.08f)
                            ribbon3.cubicTo(
                                w * 0.56f, h * 0.52f,
                                w * 0.80f, h * 0.22f,
                                w * 1.08f, h * 0.42f
                            )
                            ribbon3.lineTo(w * 1.08f, h * 1.08f)
                            ribbon3.close()
                            drawPath(
                                path = ribbon3,
                                brush = Brush.linearGradient(
                                    colors = if (isDark) {
                                        listOf(
                                            Color(0xFF7C3AED).copy(alpha = 0.75f),
                                            Color(0xFFEC4899).copy(alpha = 0.88f),
                                            Color(0xFFFB7185).copy(alpha = 0.72f)
                                        )
                                    } else {
                                        listOf(
                                            Color(0xFFC084FC).copy(alpha = 0.58f),
                                            Color(0xFFF472B6).copy(alpha = 0.66f),
                                            Color(0xFFFDBA74).copy(alpha = 0.60f)
                                        )
                                    },
                                    start = Offset(w * 0.38f, h),
                                    end = Offset(w, h * 0.25f)
                                )
                            )

                            // Cresta luminosa perlada nítida: resalta instantáneamente la refracción y el blur
                            crestPath.reset()
                            crestPath.moveTo(-w * 0.06f, h * 0.42f)
                            crestPath.cubicTo(
                                w * 0.26f, h * 0.78f,
                                w * 0.62f, h * 0.06f,
                                w * 1.06f, h * 0.56f
                            )
                            drawPath(
                                path = crestPath,
                                brush = Brush.horizontalGradient(
                                    colors = if (isDark) {
                                        listOf(
                                            Color.Transparent,
                                            Color(0xFFE0F2FE).copy(alpha = 0.85f),
                                            Color.White.copy(alpha = 0.92f),
                                            Color(0xFFFBCFE8).copy(alpha = 0.80f),
                                            Color.Transparent
                                        )
                                    } else {
                                        listOf(
                                            Color.Transparent,
                                            Color.White.copy(alpha = 0.92f),
                                            Color.White,
                                            Color(0xFFFEF3C7).copy(alpha = 0.88f),
                                            Color.Transparent
                                        )
                                    }
                                ),
                                style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }
                    }

                    // Capa 2: Dock flotante icónico iOS 26 (cápsula interactiva de 3 pestañas + orbe circular)
                    Row(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val dockShape = remember { CircleShape }
                        val dockIcons = remember {
                            listOf(
                                Icons.Default.Home,
                                Icons.Default.AutoAwesome,
                                Icons.Default.Tune
                            )
                        }
                        val activePillColor = if (glassContentColor.luminance() > 0.5f) {
                            Color.White.copy(alpha = 0.22f)
                        } else {
                            Color.Black.copy(alpha = 0.10f)
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                                .liquidGlassSurface(
                                    config = config,
                                    shape = dockShape,
                                    highlightAlpha = 0.36f,
                                    backdrop = backdrop,
                                    layerBlock = dockLayerBlock,
                                    fallbackColor = previewFallbackColor,
                                )
                                .then(dockHighlight.gestureModifier)
                        ) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .clip(dockShape)
                                    .then(dockHighlight.modifier)
                            )

                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(5.dp)
                            ) {
                                val slotWidth = maxWidth / dockIcons.size
                                Box(
                                    modifier = Modifier
                                        .width(slotWidth)
                                        .fillMaxHeight()
                                        .graphicsLayer {
                                            translationX = animatedTabIndex * slotWidth.toPx()
                                        }
                                        .clip(dockShape)
                                        .background(activePillColor)
                                )

                                Row(modifier = Modifier.fillMaxSize()) {
                                    dockIcons.forEachIndexed { index, icon ->
                                        val isSelected = selectedTabIndex == index
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .clip(dockShape)
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null,
                                                    onClick = { selectedTabIndex = index }
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = null,
                                                tint = if (isSelected) {
                                                    glassContentColor
                                                } else {
                                                    glassContentColor.copy(alpha = 0.58f)
                                                },
                                                modifier = Modifier.size(21.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        LiquidGlassSurfaceBox(
                            onClick = { selectedTabIndex = (selectedTabIndex + 1) % dockIcons.size },
                            modifier = Modifier.size(54.dp),
                            config = config,
                            shape = CircleShape,
                            highlightAlpha = 0.36f,
                            pressScaleDp = 3.5.dp,
                            fallbackColor = previewFallbackColor,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = glassContentColor,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

// --- COMPONENTE AUXILIAR SLIDER PREFERENCE ---
@Composable
fun FloatSliderPreference(
    title: String,
    subtitle: String? = null,
    value: Float,
    min: Float,
    max: Float,
    unit: String = "",
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit = {}
) {
    val contentAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.38f,
        animationSpec = tween(durationMillis = 180),
        label = "floatSliderPreferenceAlpha"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.alpha(contentAlpha)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(16.dp))
            } else {
                Spacer(modifier = Modifier.width(38.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.padding(start = 8.dp)
            ) {
                Text(
                    text = "${value.roundToInt()}$unit",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = min..max,
            enabled = enabled,
            modifier = Modifier
                .padding(start = 38.dp, top = 2.dp)
                .fillMaxWidth()
        )
    }
}

@Preview(name = "Light Mode", showBackground = true, showSystemUi = true)
@Preview(
    name = "Dark Mode",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
    showSystemUi = true
)
@Composable
fun PreviewLiquidGlassSettingsScreen() {
    MantisKeyboardTheme {
        LiquidGlassSettingsScreen(onBack = {})
    }
}