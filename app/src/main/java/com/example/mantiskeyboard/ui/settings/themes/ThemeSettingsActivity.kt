package com.example.mantiskeyboard.ui.settings.themes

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
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.convx.music.ui.component.backdrop.backdrops.layerBackdrop
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.data.repository.ThemeUtils.enableMaxRefreshRate
import com.example.mantiskeyboard.ui.component.LiquidGlassExtendedFloatingActionButton
import com.example.mantiskeyboard.ui.component.LiquidGlassIconButton
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.example.mantiskeyboard.ui.component.backdrop.backdrops.rememberLayerBackdrop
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

    val currentTheme by ThemeUtils.getKeyboardThemeFlow(context).collectAsState(initial = null)
    val themes by ThemeUtils.getAllThemesFlow(context).collectAsState(initial = emptyList())
    var showDeleteDialog by remember { mutableStateOf<KeyboardTheme?>(null) }

    val systemThemes = remember(themes) { themes.filter { !it.id.startsWith("custom_") } }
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
            currentTheme?.let { theme ->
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
                                        targetState = getLocalizedThemeName(theme),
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
                                    theme = theme,
                                    modifier = Modifier.fillMaxWidth().wrapContentHeight()
                                )
                            }
                        }
                    }
                }
            }

            // Temas Predeterminados
            item { CategoryHeader(stringResource(R.string.themes_default_section), Icons.Outlined.Palette) }
            item {
                SettingsCardContainer {
                    systemThemes.forEachIndexed { index, theme ->
                        ThemeItem(
                            theme = theme,
                            isSelected = theme.id == currentTheme?.id,
                            onSelect = { scope.launch { ThemeUtils.saveThemeSelection(context, theme.id) } },
                            onEdit = { onEditTheme(theme.id) },
                            onDelete = { showDeleteDialog = theme }
                        )
                        if (index < systemThemes.lastIndex) SettingsGap()
                    }
                }
            }

            // Temas Personalizados
            item { CategoryHeader(stringResource(R.string.themes_custom_section), Icons.Default.Brush) }
            item {
                SettingsCardContainer {
                    if (customThemes.isEmpty()) {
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
                    } else {
                        customThemes.forEachIndexed { index, theme ->
                            ThemeItem(
                                theme = theme,
                                isSelected = theme.id == currentTheme?.id,
                                onSelect = { scope.launch { ThemeUtils.saveThemeSelection(context, theme.id) } },
                                onEdit = { onEditTheme(theme.id) },
                                onDelete = { showDeleteDialog = theme }
                            )
                            if (index < customThemes.lastIndex) SettingsGap()
                        }
                    }
                }
            }
        }
        }
    }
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
fun ThemeItem(
    theme: KeyboardTheme,
    isSelected: Boolean,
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
                color = itemTextColor
            )
        },
        leadingContent = {
            Surface(
                modifier = Modifier.size(40.dp),
                shape = RoundedCornerShape(10.dp),
                color = Color(theme.backgroundColor),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("⬡", color = Color(theme.keyTextColor), fontWeight = FontWeight.Bold)
                }
            }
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