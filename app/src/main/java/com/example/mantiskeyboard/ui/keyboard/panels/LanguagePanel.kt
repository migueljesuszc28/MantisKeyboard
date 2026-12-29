package com.example.mantiskeyboard.ui.keyboard.panels

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.edit
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardString
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.ui.component.LiquidGlassSurfaceBox
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.ui.component.rememberAdaptiveGlassContentColor
import com.example.mantiskeyboard.ui.keyboard.components.PanelHeader
import com.example.mantiskeyboard.ui.keyboard.components.keyboardGlassBehindColor
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
fun LanguagePanel(
    onBack: () -> Unit = {},
    theme: KeyboardTheme,
    viewModel: KeyboardViewModel? = null,
    bottomOffset: Int = 0,
    navBarBottomDp: Int = 0
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dataStore = remember { ThemeUtils.getDataStore(context) }

    val primaryLangFlow = remember(dataStore) {
        dataStore.data.map { it[ThemeUtils.KEYBOARD_LANGUAGE] ?: "es" }.distinctUntilChanged()
    }
    val primaryLang by primaryLangFlow.collectAsState("es")

    val secLangFlow = remember(dataStore) {
        dataStore.data.map { it[ThemeUtils.SECONDARY_LANGUAGE] ?: "" }.distinctUntilChanged()
    }
    val secLang by secLangFlow.collectAsState("")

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
                0.4f to baseThemeColor.copy(alpha = 0.05f),
                1.0f to baseThemeColor.copy(alpha = 0.15f)
            )
        )
    }

    val accentColor = remember(theme) {
        val raw = theme.keyShiftActiveColor
            ?: theme.individualKeyColors["ENTER"]
            ?: theme.keyboardIconTint
        if (raw != 0) Color(raw) else Color(theme.keyTextColor)
    }
    val baseColor = Color(theme.keyBackgroundColor)
    val cardColor = if (baseColor.alpha == 0f || baseColor == Color.Transparent) {
        Color.Transparent
    } else {
        baseColor.copy(alpha = (baseColor.alpha * theme.keysOpacity).coerceIn(0f, 1f))
    }

    val topPadding = 52.dp
    val bottomPadding = (70 + bottomOffset + navBarBottomDp).dp

    CompositionLocalProvider(
        LocalAppBackdrop provides if (glassConfig.globalEnabled) combinedBackdrop else parentBackdrop,
        LocalGlassEffectConfig provides glassConfig
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent)
        ) {
            val canRecordScrollBackdrop = com.example.mantiskeyboard.ui.component.canRecordGlassBackdrop(glassConfig)
        Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (canRecordScrollBackdrop) Modifier.layerBackdrop(scrollBackdrop) else Modifier
                    )
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = topPadding,
                        bottom = bottomPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item(key = "header_primary", contentType = "section_header") {
                        Crossfade(
                            targetState = context.getKeyboardString(R.string.lang_primary, primaryLang),
                            animationSpec = tween(150),
                            label = "primary_lang_label"
                        ) { label ->
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(theme.keyTextColor).copy(alpha = 0.7f),
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 2.dp)
                            )
                        }
                    }

                    items(
                        items = listOf(
                            "es" to context.getKeyboardString(R.string.lang_spanish, primaryLang),
                            "en" to context.getKeyboardString(R.string.lang_english, primaryLang)
                        ),
                        key = { "primary_${it.first}" },
                        contentType = { "lang_option" }
                    ) { (code, name) ->
                        LanguageOptionCard(
                            label = name,
                            isSelected = primaryLang == code,
                            theme = theme,
                            accentColor = accentColor,
                            fallbackUnselectedColor = cardColor,
                            backdrop = parentBackdrop,
                            onClick = {
                                scope.launch {
                                    dataStore.edit { prefs ->
                                        prefs[ThemeUtils.KEYBOARD_LANGUAGE] = code
                                    }
                                }
                            }
                        )
                    }

                    item(key = "header_secondary", contentType = "section_header") {
                        Spacer(Modifier.height(6.dp))
                        Crossfade(
                            targetState = context.getKeyboardString(R.string.lang_secondary, primaryLang),
                            animationSpec = tween(150),
                            label = "secondary_lang_label"
                        ) { label ->
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(theme.keyTextColor).copy(alpha = 0.7f),
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 2.dp)
                            )
                        }
                    }

                    items(
                        items = listOf(
                            "" to context.getKeyboardString(R.string.lang_disabled, primaryLang),
                            "es" to context.getKeyboardString(R.string.lang_spanish, primaryLang),
                            "en" to context.getKeyboardString(R.string.lang_english, primaryLang)
                        ),
                        key = { "secondary_${it.first}" },
                        contentType = { "lang_option" }
                    ) { (code, name) ->
                        LanguageOptionCard(
                            label = name,
                            isSelected = secLang == code,
                            theme = theme,
                            accentColor = accentColor,
                            fallbackUnselectedColor = cardColor,
                            backdrop = parentBackdrop,
                            onClick = {
                                scope.launch {
                                    dataStore.edit { prefs ->
                                        prefs[ThemeUtils.SECONDARY_LANGUAGE] = code
                                        prefs[ThemeUtils.MULTILINGUAL_ENABLED] = code.isNotEmpty()
                                    }
                                }
                            }
                        )
                    }
                }
            }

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

            // Máscara de Sombra discreta superior para suavizar el scroll debajo de la barra de sugerencias
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(58.dp)
                    .background(topShadowMaskBrush)
            )

            // Encabezado flotante con botón Atrás y título "Idioma"
            PanelHeader(
                title = context.getKeyboardString(R.string.panel_title_languages, primaryLang),
                theme = theme,
                glassConfig = glassConfig,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(start = 8.dp, end = 8.dp, top = 4.dp),
                onBack = onBack
            )
        }
    }
}

@Composable
private fun LanguageOptionCard(
    label: String,
    isSelected: Boolean,
    theme: KeyboardTheme,
    accentColor: Color,
    fallbackUnselectedColor: Color,
    backdrop: Backdrop,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val shape = remember { RoundedCornerShape(16.dp) }
    val baseGlassConfig = LocalGlassEffectConfig.current
    val isGlassTheme = theme.id == "glass"
    val baseTintColor = if (isGlassTheme) baseGlassConfig.surfaceTintColor else Color(theme.keyBackgroundColor)

    val targetTintColor = if (isSelected) {
        lerp(baseTintColor, accentColor, if (isGlassTheme) 0.24f else 0.16f)
    } else {
        baseTintColor
    }
    // Pasar targetTintColor directamente: Modifier.liquidGlass ya anima surfaceTintColor en fase de dibujo
    // sin provocar recomposiciones por frame ni doble interpolación.
    val tileGlassConfig = remember(baseGlassConfig, targetTintColor, isSelected) {
        baseGlassConfig.copy(
            surfaceTintColor = targetTintColor,
            surfaceOpacity = if (isSelected) {
                (baseGlassConfig.surfaceOpacity + 0.08f).coerceIn(0f, 1f)
            } else {
                baseGlassConfig.surfaceOpacity
            }
        )
    }

    val fallbackBg = if (baseGlassConfig.globalEnabled) {
        fallbackUnselectedColor
    } else if (isSelected) {
        accentColor.copy(alpha = if (isGlassTheme) 0.18f else 0.12f)
    } else {
        fallbackUnselectedColor
    }
    val behindColor = remember(theme) { keyboardGlassBehindColor(theme) }
    val textColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = Color(theme.keyTextColor),
        tintColor = targetTintColor,
        config = tileGlassConfig,
        behindColor = behindColor
    )

    LiquidGlassSurfaceBox(
        onClick = {
            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
            onClick()
        },
        backdrop = backdrop,
        config = tileGlassConfig,
        shape = shape,
        highlightAlpha = 0.30f,
        pressScaleDp = 2.5.dp,
        fallbackColor = fallbackBg,
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                color = textColor,
                fontSize = 14.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
            )
            RadioButton(
                selected = isSelected,
                onClick = null,
                colors = RadioButtonDefaults.colors(
                    selectedColor = accentColor,
                    unselectedColor = textColor.copy(alpha = 0.55f)
                )
            )
        }
    }
}
