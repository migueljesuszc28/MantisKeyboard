package com.example.mantiskeyboard.ui.settings.themes

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.PredefinedThemeCategory
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.data.repository.ThemeUtils.enableMaxRefreshRate
import com.example.mantiskeyboard.ui.component.LiquidGlassExtendedFloatingActionButton
import com.example.mantiskeyboard.ui.component.LiquidGlassIconButton
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.example.mantiskeyboard.ui.theme.MantisKeyboardTheme
import kotlinx.coroutines.launch

// Importamos las funciones utilitarias de Material 3 Expressive que ya definiste en SettingsActivity
import com.example.mantiskeyboard.ui.settings.CategoryHeader
import com.example.mantiskeyboard.ui.settings.SettingsCardContainer
import com.example.mantiskeyboard.ui.settings.SettingsGap
import com.example.mantiskeyboard.ui.settings.applyPendingCloseSlideTransition
import com.example.mantiskeyboard.ui.settings.registerSettingsChildTransitions
import com.example.mantiskeyboard.ui.settings.startActivityWithSlide

class ThemeSettingsActivity : ComponentActivity() {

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
            MantisKeyboardTheme {
                ThemeSettingsScreen(
                    onBack = { finish() },
                    onEditTheme = { themeId ->
                        val intent = Intent(this@ThemeSettingsActivity, ThemeEditorActivity::class.java).apply {
                            putExtra("theme_id", themeId)
                        }
                        startActivityWithSlide(intent)
                    },
                    onCreateTheme = {
                        startActivityWithSlide(Intent(this@ThemeSettingsActivity, ThemeEditorActivity::class.java))
                    }
                )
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
fun ThemeSettingsScreen(
    onBack: () -> Unit,
    onEditTheme: (String) -> Unit,
    onCreateTheme: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val initialTheme = remember(context) { ThemeUtils.getKeyboardThemeSync(context) }
    val initialThemes = remember(context) { ThemeUtils.getAllThemesSync(context) }
    val initialPrefs = remember(context) { ThemeUtils.getPreferencesSync(context) }
    val prefsFlow = remember(context) { ThemeUtils.getDataStore(context).data }
    val keyboardThemeFlow = remember(context) { ThemeUtils.getKeyboardThemeFlow(context) }
    val allThemesFlow = remember(context) { ThemeUtils.getAllThemesFlow(context) }
    val prefs by prefsFlow.collectAsState(initial = initialPrefs)
    val isHexagonal = ThemeUtils.getLayoutType(prefs) != ThemeUtils.LAYOUT_QWERTY
    val autoDayNightEnabled = prefs[ThemeUtils.AUTO_DAY_NIGHT_THEME_ENABLED] ?: false
    val dayThemeId = prefs[ThemeUtils.DAY_THEME_ID] ?: ThemeUtils.DEFAULT_DAY_THEME_ID
    val nightThemeId = prefs[ThemeUtils.NIGHT_THEME_ID] ?: ThemeUtils.DEFAULT_NIGHT_THEME_ID
    val currentTheme by keyboardThemeFlow.collectAsState(initial = initialTheme)
    val themes by allThemesFlow.collectAsState(initial = initialThemes)
    var showDeleteDialog by remember { mutableStateOf<KeyboardTheme?>(null) }
    var pickingDayNightSlot by remember { mutableStateOf<String?>(null) } // "day" | "night"
    var isPredefinedExpanded by rememberSaveable { mutableStateOf(true) }

    val systemThemes = remember(themes) { themes.filter { !it.id.startsWith("custom_") } }
    val groupedSystemThemes = remember(systemThemes) {
        val grouped = systemThemes.groupBy { ThemeUtils.getPredefinedThemeCategory(it.id) }
        PredefinedThemeCategory.entries.mapNotNull { category ->
            grouped[category]?.takeIf { it.isNotEmpty() }?.let { category to it }
        }
    }
    val customThemes = remember(themes) { themes.filter { it.id.startsWith("custom_") } }

    val backInteraction = remember { MutableInteractionSource() }
    val backShape = CircleShape

    val fabInteraction = remember { MutableInteractionSource() }
    val fabShape = RoundedCornerShape(28.dp)

    // Máscara superior corregida sin arrayOf()
    val surfaceColor = MaterialTheme.colorScheme.surface
    val isDark = surfaceColor.luminance() < 0.5f
    val topBarMaskBrush = remember(isDark, surfaceColor) {
        if (isDark) {
            Brush.verticalGradient(
                0.0f to Color.Black.copy(alpha = 0.55f),
                0.6f to Color.Black.copy(alpha = 0.20f),
                1.0f to Color.Transparent
            )
        } else {
            Brush.verticalGradient(
                0.0f to surfaceColor.copy(alpha = 0.92f),
                0.6f to surfaceColor.copy(alpha = 0.50f),
                1.0f to Color.Transparent
            )
        }
    }

    val backdrop = rememberLayerBackdrop()

    CompositionLocalProvider(LocalAppBackdrop provides backdrop) {
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Box(modifier = Modifier.fillMaxWidth().background(brush = topBarMaskBrush)) {
                LargeTopAppBar(
                    title = {
                        Text(stringResource(R.string.theme_settings_title), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    navigationIcon = {
                        LiquidGlassIconButton(
                            onClick = onBack,
                            interactionSource = backInteraction,
                            shape = backShape,
                            modifier = Modifier.padding(start = 4.dp).size(48.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.btn_back))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
                    scrollBehavior = scrollBehavior
                )
            }
        },
        floatingActionButton = {
            LiquidGlassExtendedFloatingActionButton(
                onClick = onCreateTheme,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.create_theme), fontWeight = FontWeight.Bold) },
                shape = fabShape,
                interactionSource = fabInteraction
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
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
            // Live Preview Hero Section
            stickyHeader {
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
                                Crossfade(
                                    targetState = getLocalizedThemeName(currentTheme),
                                    animationSpec = tween(180),
                                    label = "active_theme_label"
                                ) { localizedName ->
                                    Text(
                                        text = stringResource(R.string.theme_active_label, localizedName),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            KeyboardPreview(
                                theme = currentTheme,
                                modifier = Modifier.fillMaxWidth().wrapContentHeight()
                            )
                        }
                    }
                }
            }

            // Tema Automático Día / Noche
            item {
                val dayTheme = remember(themes, dayThemeId) {
                    themes.find { it.id == dayThemeId } ?: themes.firstOrNull()
                }
                val nightTheme = remember(themes, nightThemeId) {
                    themes.find { it.id == nightThemeId } ?: themes.firstOrNull()
                }
                SettingsCardContainer {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch { ThemeUtils.saveAutoDayNightEnabled(context, !autoDayNightEnabled) }
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.BrightnessAuto,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.theme_auto_day_night_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(R.string.theme_auto_day_night_summary),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = autoDayNightEnabled,
                            onCheckedChange = { checked ->
                                scope.launch { ThemeUtils.saveAutoDayNightEnabled(context, checked) }
                            }
                        )
                    }

                    AnimatedVisibility(visible = autoDayNightEnabled) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SettingsGap()
                            if (dayTheme != null) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { pickingDayNightSlot = "day" }
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ThemePaletteSwatch(
                                        theme = dayTheme,
                                        isHexagonal = isHexagonal
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.theme_day_label),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = getLocalizedThemeName(dayTheme),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Default.LightMode,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            SettingsGap()
                            if (nightTheme != null) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { pickingDayNightSlot = "night" }
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ThemePaletteSwatch(
                                        theme = nightTheme,
                                        isHexagonal = isHexagonal
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.theme_night_label),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = getLocalizedThemeName(nightTheme),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Default.DarkMode,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Temas Predeterminados (con botón Liquid Glass para recoger/ampliar)
            item(key = "predefined_themes_header", contentType = "predefined_header") {
                PredefinedThemesHeader(
                    title = stringResource(R.string.themes_default_section),
                    isExpanded = isPredefinedExpanded,
                    onToggleExpanded = { isPredefinedExpanded = !isPredefinedExpanded }
                )
            }
            if (isPredefinedExpanded) {
                groupedSystemThemes.forEachIndexed { groupIndex, (category, categoryThemes) ->
                    item(key = "predefined_cat_${category.name}", contentType = "predefined_category") {
                        Text(
                            text = getLocalizedThemeCategoryName(category),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(
                                start = 24.dp,
                                end = 20.dp,
                                top = if (groupIndex == 0) 4.dp else 14.dp,
                                bottom = 6.dp
                            )
                        )
                    }
                    val catLastIdx = categoryThemes.lastIndex
                    items(
                        count = categoryThemes.size,
                        key = { idx -> "predefined_${categoryThemes[idx].id}" },
                        contentType = { "predefined_theme_item" }
                    ) { index ->
                        val theme = categoryThemes[index]
                        val itemShape = when {
                            catLastIdx == 0 -> RoundedCornerShape(24.dp)
                            index == 0 -> RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
                            index == catLastIdx -> RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)
                            else -> RoundedCornerShape(0.dp)
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                        ) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = itemShape,
                                color = MaterialTheme.colorScheme.surfaceContainerLow
                            ) {
                                ThemeItem(
                                    theme = theme,
                                    isSelected = theme.id == currentTheme.id,
                                    isHexagonal = isHexagonal,
                                    onSelect = { scope.launch { ThemeUtils.saveThemeSelection(context, theme.id) } },
                                    onEdit = { onEditTheme(theme.id) },
                                    onDelete = { showDeleteDialog = theme }
                                )
                            }
                            if (index < catLastIdx) SettingsGap()
                        }
                    }
                }
            }

            // Temas Personalizados
            item(key = "custom_themes_header", contentType = "category_header") {
                CategoryHeader(stringResource(R.string.themes_custom_section), Icons.Default.Brush)
            }
            if (customThemes.isEmpty()) {
                item(key = "custom_themes_empty", contentType = "empty_card") {
                    SettingsCardContainer {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.themes_custom_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                val customLastIdx = customThemes.lastIndex
                items(
                    count = customThemes.size,
                    key = { idx -> "custom_${customThemes[idx].id}" },
                    contentType = { "custom_theme_item" }
                ) { index ->
                    val theme = customThemes[index]
                    val itemShape = when {
                        customLastIdx == 0 -> RoundedCornerShape(24.dp)
                        index == 0 -> RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
                        index == customLastIdx -> RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)
                        else -> RoundedCornerShape(0.dp)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = itemShape,
                            color = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            ThemeItem(
                                theme = theme,
                                isSelected = theme.id == currentTheme.id,
                                isHexagonal = isHexagonal,
                                onSelect = { scope.launch { ThemeUtils.saveThemeSelection(context, theme.id) } },
                                onEdit = { onEditTheme(theme.id) },
                                onDelete = { showDeleteDialog = theme }
                            )
                        }
                        if (index < customLastIdx) SettingsGap()
                    }
                }
            }
        }
        }
    }
    }

    pickingDayNightSlot?.let { slot ->
        val isDaySlot = slot == "day"
        val selectedId = if (isDaySlot) dayThemeId else nightThemeId
        AlertDialog(
            onDismissRequest = { pickingDayNightSlot = null },
            title = {
                Text(
                    stringResource(if (isDaySlot) R.string.theme_pick_day_title else R.string.theme_pick_night_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(
                        count = themes.size,
                        key = { themes[it].id },
                        contentType = { "picker_theme_row" }
                    ) { idx ->
                        val item = themes[idx]
                        val isPicked = item.id == selectedId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    scope.launch {
                                        if (isDaySlot) {
                                            ThemeUtils.saveDayThemeId(context, item.id)
                                        } else {
                                            ThemeUtils.saveNightThemeId(context, item.id)
                                        }
                                        pickingDayNightSlot = null
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ThemePaletteSwatch(
                                theme = item,
                                isHexagonal = isHexagonal
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = getLocalizedThemeName(item),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isPicked) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.weight(1f)
                            )
                            if (isPicked) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickingDayNightSlot = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    // Diálogo de eliminación
    showDeleteDialog?.let { theme ->
        AlertDialog(
            onDismissRequest = { showDeleteDialog = null },
            title = { Text(stringResource(R.string.delete_theme_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.delete_theme_message, getLocalizedThemeName(theme))) },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            ThemeUtils.deleteCustomTheme(context, theme.id)
                            showDeleteDialog = null
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = null }) { Text(stringResource(R.string.btn_cancel)) }
            }
        )
    }
}

@Composable
fun getLocalizedThemeName(theme: KeyboardTheme): String {
    return when (theme.id) {
        "default" -> stringResource(R.string.theme_default)
        "m3_dynamic", "dynamic" -> stringResource(R.string.theme_m3_dynamic)
        "light" -> stringResource(R.string.theme_light)
        "dark" -> stringResource(R.string.theme_dark)
        else -> theme.name
    }
}

@Composable
fun getLocalizedThemeCategoryName(category: PredefinedThemeCategory): String {
    return when (category) {
        PredefinedThemeCategory.ESSENTIALS -> stringResource(R.string.themes_category_essentials)
        PredefinedThemeCategory.DARK_MODERN -> stringResource(R.string.themes_category_dark_modern)
        PredefinedThemeCategory.LIGHT_WARM -> stringResource(R.string.themes_category_light_warm)
        PredefinedThemeCategory.KEYCAPS -> stringResource(R.string.themes_category_keycaps)
        PredefinedThemeCategory.AMOLED_NATURE -> stringResource(R.string.themes_category_amoled_nature)
    }
}

@Composable
private fun PredefinedThemesHeader(
    title: String,
    isExpanded: Boolean,
    onToggleExpanded: () -> Unit
) {
    val toggleInteraction = remember { MutableInteractionSource() }
    val bgColor = MaterialTheme.colorScheme.background
    val toggleBackdrop = rememberCanvasBackdrop { drawRect(bgColor) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "predefined_themes_chevron_rotation"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 16.dp, top = 24.dp, bottom = 10.dp)
            .semantics { heading() }
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(32.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.Palette,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        LiquidGlassIconButton(
            onClick = onToggleExpanded,
            backdrop = toggleBackdrop,
            interactionSource = toggleInteraction,
            shape = CircleShape,
            tintColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            behindColor = bgColor,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = stringResource(if (isExpanded) R.string.themes_collapse else R.string.themes_expand),
                modifier = Modifier
                    .size(28.dp)
                    .rotate(chevronRotation)
            )
        }
    }
}

@Composable
private fun ThemePaletteSwatch(
    theme: KeyboardTheme,
    isHexagonal: Boolean = true
) {
    val isGlass = theme.id == "glass"
    val bgColor = if (isGlass) {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    } else {
        Color(theme.backgroundColor)
    }
    val keyColor = Color(theme.keyBackgroundColor)
    val modColor = Color(theme.keyBackgroundSpecialColor)
    val accentColor = Color(
        theme.individualKeyColors["ENTER"]
            ?: theme.keyShiftActiveColor
            ?: theme.keyBackgroundSpecialColor
    )
    val hasStroke = theme.keyStrokeWidth > 0f && android.graphics.Color.alpha(theme.keyStrokeColor) > 0
    val strokeColor = if (hasStroke) Color(theme.keyStrokeColor) else Color.Transparent

    Box(
        modifier = Modifier
            .size(width = 52.dp, height = 36.dp)
            .clip(RoundedCornerShape(10.dp))
            .then(
                if (isGlass) {
                    Modifier.background(
                        Brush.linearGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.28f)
                            )
                        )
                    )
                } else {
                    Modifier.background(bgColor)
                }
            )
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                shape = RoundedCornerShape(10.dp)
            )
            .padding(if (isHexagonal) 3.dp else 4.dp)
    ) {
        if (isHexagonal) {
            HexagonalPaletteSwatchGrid(
                keyColor = keyColor,
                modColor = modColor,
                accentColor = accentColor,
                strokeColor = strokeColor,
                hasStroke = hasStroke,
                strokeAccentKey = hasStroke && theme.id == "linux"
            )
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(2.5.dp)
                ) {
                    repeat(4) {
                        SwatchMiniKey(
                            color = keyColor,
                            strokeColor = strokeColor,
                            hasStroke = hasStroke,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(2.5.dp)
                ) {
                    SwatchMiniKey(
                        color = modColor,
                        strokeColor = strokeColor,
                        hasStroke = hasStroke,
                        modifier = Modifier
                            .weight(1.1f)
                            .fillMaxHeight()
                    )
                    SwatchMiniKey(
                        color = keyColor,
                        strokeColor = strokeColor,
                        hasStroke = hasStroke,
                        modifier = Modifier
                            .weight(2.2f)
                            .fillMaxHeight()
                    )
                    SwatchMiniKey(
                        color = accentColor,
                        strokeColor = if (hasStroke && theme.id == "linux") strokeColor else Color.Transparent,
                        hasStroke = hasStroke && theme.id == "linux",
                        modifier = Modifier
                            .weight(1.2f)
                            .fillMaxHeight()
                    )
                }
            }
        }
    }
}

@Composable
private fun HexagonalPaletteSwatchGrid(
    keyColor: Color,
    modColor: Color,
    accentColor: Color,
    strokeColor: Color,
    hasStroke: Boolean,
    strokeAccentKey: Boolean
) {
    val hexPath = remember { Path() }
    Canvas(modifier = Modifier.fillMaxSize()) {
        val sqrt3 = 1.7320508f
        val rCell = minOf(size.width / (4f * sqrt3), size.height / 5f)
        if (rCell <= 0f) return@Canvas

        val dx = sqrt3 * rCell
        val dy = 1.5f * rCell
        val rDraw = rCell * 0.87f
        val startX = (size.width - 4f * dx) / 2f + dx / 2f
        val startY = (size.height - 5f * rCell) / 2f + rCell
        val strokeWidthPx = 0.75.dp.toPx()

        // Fila 1: 4 hexágonos alfabéticos
        for (col in 0..3) {
            drawRoundedHexKey(
                path = hexPath,
                cx = startX + col * dx,
                cy = startY,
                radius = rDraw,
                fillColor = keyColor,
                strokeColor = strokeColor,
                drawStroke = hasStroke,
                strokeWidthPx = strokeWidthPx
            )
        }

        // Fila 2 (desfasada): 3 hexágonos alfabéticos
        for (col in 0..2) {
            drawRoundedHexKey(
                path = hexPath,
                cx = startX + (col + 0.5f) * dx,
                cy = startY + dy,
                radius = rDraw,
                fillColor = keyColor,
                strokeColor = strokeColor,
                drawStroke = hasStroke,
                strokeWidthPx = strokeWidthPx
            )
        }

        // Fila 3: modificador + 2 teclas centrales + acento ENTER
        for (col in 0..3) {
            val fill = when (col) {
                0 -> modColor
                3 -> accentColor
                else -> keyColor
            }
            val shouldStroke = if (col == 3) strokeAccentKey else hasStroke
            drawRoundedHexKey(
                path = hexPath,
                cx = startX + col * dx,
                cy = startY + 2f * dy,
                radius = rDraw,
                fillColor = fill,
                strokeColor = strokeColor,
                drawStroke = shouldStroke,
                strokeWidthPx = strokeWidthPx
            )
        }
    }
}

private fun DrawScope.drawRoundedHexKey(
    path: Path,
    cx: Float,
    cy: Float,
    radius: Float,
    fillColor: Color,
    strokeColor: Color,
    drawStroke: Boolean,
    strokeWidthPx: Float
) {
    val halfW = radius * 0.8660254f
    val halfH = radius * 0.5f
    val vx = floatArrayOf(cx, cx + halfW, cx + halfW, cx, cx - halfW, cx - halfW)
    val vy = floatArrayOf(cy - radius, cy - halfH, cy + halfH, cy + radius, cy + halfH, cy - halfH)
    val t = 0.22f

    path.reset()
    for (i in 0..5) {
        val prev = (i + 5) % 6
        val next = (i + 1) % 6
        val sx = vx[i] + (vx[prev] - vx[i]) * t
        val sy = vy[i] + (vy[prev] - vy[i]) * t
        val ex = vx[i] + (vx[next] - vx[i]) * t
        val ey = vy[i] + (vy[next] - vy[i]) * t
        if (i == 0) path.moveTo(sx, sy) else path.lineTo(sx, sy)
        path.quadraticTo(vx[i], vy[i], ex, ey)
    }
    path.close()

    drawPath(path = path, color = fillColor)
    if (drawStroke) {
        drawPath(path = path, color = strokeColor, style = Stroke(width = strokeWidthPx))
    }
}

@Composable
private fun SwatchMiniKey(
    color: Color,
    strokeColor: Color,
    hasStroke: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(3.dp))
            .background(color)
            .then(
                if (hasStroke) Modifier.border(0.75.dp, strokeColor, RoundedCornerShape(3.dp))
                else Modifier
            )
    )
}

@Composable
fun ThemeItem(
    theme: KeyboardTheme,
    isSelected: Boolean,
    isHexagonal: Boolean = true,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val isCustom = theme.id.startsWith("custom_")
    val itemBgColor by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f) else Color.Transparent,
        animationSpec = tween(180),
        label = "theme_item_bg"
    )
    val itemTextColor by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(180),
        label = "theme_item_text"
    )

    ListItem(
        headlineContent = {
            Text(
                text = getLocalizedThemeName(theme),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                color = itemTextColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingContent = {
            ThemePaletteSwatch(theme = theme, isHexagonal = isHexagonal)
        },
        trailingContent = {
            if (isCustom) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AnimatedVisibility(
                        visible = isSelected,
                        enter = fadeIn(tween(160)) + scaleIn(initialScale = 0.7f, animationSpec = tween(160)),
                        exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.7f, animationSpec = tween(120))
                    ) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = stringResource(R.string.status_selected),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 12.dp).size(20.dp)
                        )
                    }
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.edit), tint = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error)
                    }
                }
            } else {
                AnimatedVisibility(
                    visible = isSelected,
                    enter = fadeIn(tween(160)) + scaleIn(initialScale = 0.7f, animationSpec = tween(160)),
                    exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.7f, animationSpec = tween(120))
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary
                    ) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = stringResource(R.string.status_selected),
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(4.dp).size(16.dp)
                        )
                    }
                }
            }
        },
        colors = ListItemDefaults.colors(
            containerColor = itemBgColor
        ),
        modifier = Modifier.clickable(onClick = onSelect)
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
fun PreviewThemeSettingsScreen() {
    MantisKeyboardTheme {
        ThemeSettingsScreen(
            onBack = {},
            onEditTheme = {},
            onCreateTheme = {}
        )
    }
}