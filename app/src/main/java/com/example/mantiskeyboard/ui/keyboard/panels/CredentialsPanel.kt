package com.example.mantiskeyboard.ui.keyboard.panels

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.model.CredentialItem
import com.example.mantiskeyboard.data.repository.CredentialsManager
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardString
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.ui.component.LiquidGlassSurfaceBox
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.example.mantiskeyboard.ui.component.rememberAdaptiveGlassContentColor
import com.example.mantiskeyboard.ui.keyboard.components.CredentialsSearchBar
import com.example.mantiskeyboard.ui.keyboard.components.PanelHeader
import com.example.mantiskeyboard.ui.keyboard.components.keyboardGlassBehindColor
import com.example.mantiskeyboard.ui.keyboard.components.rememberKeyBorderStroke
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
fun CredentialsPanel(
    credentials: List<CredentialItem>,
    onInsertText: (String) -> Unit,
    onBack: () -> Unit = {},
    theme: KeyboardTheme,
    viewModel: KeyboardViewModel? = null,
    bottomOffset: Int = 0,
    navBarBottomDp: Int = 0,
    isInlineSlot: Boolean = false
) {
    val context = LocalContext.current
    val currentLocaleFlow = remember(viewModel) { viewModel?.currentLocale ?: MutableStateFlow("es") }
    val currentLocale by currentLocaleFlow.collectAsState("es")

    val searchQueryFlow = remember(viewModel) { viewModel?.credentialsSearchQuery ?: MutableStateFlow("") }
    val searchQuery by searchQueryFlow.collectAsState()
    val isCredentialsSearchActiveFlow = remember(viewModel) { viewModel?.isCredentialsSearchActive ?: MutableStateFlow(false) }
    val isCredentialsSearchActive by isCredentialsSearchActiveFlow.collectAsState()
    val effectiveInlineSearch = isCredentialsSearchActive || isInlineSlot

    val filteredCredentials = remember(credentials, searchQuery) {
        if (searchQuery.isBlank()) {
            credentials
        } else {
            credentials.filter { item ->
                item.title.contains(searchQuery, ignoreCase = true) ||
                item.username.contains(searchQuery, ignoreCase = true)
            }
        }
    }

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

    val requireBiometricFlow = remember(context) { CredentialsManager.getRequireBiometricKeyboardFlow(context) }
    val requireBiometricKeyboard by requireBiometricFlow.collectAsState(initial = false)
    val isKeyboardUnlocked by CredentialsManager.isKeyboardUnlocked.collectAsState()
    val isLocked = requireBiometricKeyboard && !isKeyboardUnlocked

    LaunchedEffect(isLocked, isCredentialsSearchActive) {
        if (isLocked && isCredentialsSearchActive) {
            viewModel?.setCredentialsSearchActive(false)
        }
    }

    val listState = rememberLazyListState()

    LaunchedEffect(filteredCredentials, isLocked) {
        if (!isLocked && filteredCredentials.isNotEmpty()) {
            listState.scrollToItem(0)
        }
    }

    CompositionLocalProvider(
        LocalAppBackdrop provides if (glassConfig.globalEnabled) combinedBackdrop else parentBackdrop,
        LocalGlassEffectConfig provides glassConfig
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent)
        ) {
            // Capa del Backdrop registrada para capturar y difuminar dinámicamente las tarjetas al hacer scroll
            val canRecordScrollBackdrop = com.example.mantiskeyboard.ui.component.canRecordGlassBackdrop(glassConfig)
        Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (canRecordScrollBackdrop) Modifier.layerBackdrop(scrollBackdrop) else Modifier
                    )
            ) {
                val credentialsUiState = when {
                    isLocked -> CredentialsPanelState.LOCKED
                    filteredCredentials.isEmpty() -> CredentialsPanelState.EMPTY
                    else -> CredentialsPanelState.LIST
                }
                AnimatedContent(
                    targetState = credentialsUiState,
                    transitionSpec = {
                        (fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                            scaleIn(initialScale = 0.96f, animationSpec = tween(180, easing = FastOutSlowInEasing)))
                            .togetherWith(fadeOut(tween(120)))
                    },
                    label = "credentials_panel_state"
                ) { panelState ->
                    when (panelState) {
                        CredentialsPanelState.LOCKED -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(top = 44.dp, bottom = (bottomOffset + navBarBottomDp + 8).dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = Color(theme.keyTextColor).copy(alpha = 0.12f),
                                        modifier = Modifier.size(42.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Default.Lock,
                                                contentDescription = null,
                                                tint = Color(theme.keyTextColor),
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = context.getKeyboardString(R.string.credentials_locked_title, currentLocale),
                                        color = Color(theme.keyTextColor),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = context.getKeyboardString(R.string.credentials_locked_subtitle, currentLocale),
                                        color = Color(theme.keyTextColor).copy(alpha = 0.7f),
                                        fontSize = 12.sp,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    val unlockTint = if (isGlassTheme) glassConfig.surfaceTintColor else Color(theme.keyBackgroundColor)
                                    val unlockConfig = remember(glassConfig, unlockTint) {
                                        glassConfig.copy(surfaceTintColor = unlockTint)
                                    }
                                    val unlockContentColor = rememberAdaptiveGlassContentColor(
                                        preferredContentColor = Color(theme.keyTextColor),
                                        tintColor = unlockTint,
                                        config = unlockConfig,
                                        behindColor = keyboardGlassBehindColor(theme)
                                    )
                                    LiquidGlassSurfaceBox(
                                        onClick = {
                                            val intent = Intent(context, com.example.mantiskeyboard.ui.settings.BiometricAuthActivity::class.java).apply {
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                            context.startActivity(intent)
                                        },
                                        backdrop = parentBackdrop,
                                        config = unlockConfig,
                                        shape = RoundedCornerShape(12.dp),
                                        highlightAlpha = 0.30f,
                                        pressScaleDp = 1.5.dp,
                                        fallbackColor = Color(theme.keyTextColor).copy(alpha = 0.18f),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                Icons.Default.Fingerprint,
                                                contentDescription = null,
                                                tint = unlockContentColor,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                context.getKeyboardString(R.string.btn_unlock, currentLocale),
                                                color = unlockContentColor,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        CredentialsPanelState.EMPTY -> {
                            val emptyBottomPadding = if (effectiveInlineSearch) 8.dp else (70 + bottomOffset + navBarBottomDp).dp
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(top = 52.dp, bottom = emptyBottomPadding),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    if (searchQuery.isNotEmpty()) {
                                        Icon(
                                            imageVector = Icons.Default.SearchOff,
                                            contentDescription = null,
                                            modifier = Modifier.size(38.dp),
                                            tint = Color(theme.keyTextColor).copy(alpha = 0.7f)
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                    }
                                    Text(
                                        text = if (searchQuery.isNotEmpty()) {
                                            context.getKeyboardString(R.string.cred_search_empty, currentLocale)
                                        } else {
                                            context.getKeyboardString(R.string.cred_empty, currentLocale)
                                        },
                                        color = Color(theme.keyTextColor).copy(alpha = 0.7f),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                        CredentialsPanelState.LIST -> {
                            val bottomPadding = if (effectiveInlineSearch) 8.dp else (70 + bottomOffset + navBarBottomDp).dp
                            val btnShape = remember { RoundedCornerShape(12.dp) }
                            val baseKeyBg = Color(theme.keyBackgroundColor)
                            val cardBgColor = remember(baseKeyBg, theme.keysOpacity) {
                                if (baseKeyBg.alpha == 0f || baseKeyBg == Color.Transparent) {
                                    Color.Transparent
                                } else {
                                    baseKeyBg.copy(alpha = (baseKeyBg.alpha * theme.keysOpacity).coerceIn(0f, 1f))
                                }
                            }
                            val buttonBgColor = remember(isGlassTheme, isDark, theme.keysOpacity, theme.backgroundColor, theme.keyTextColor) {
                                if (isGlassTheme) {
                                    if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f)
                                } else if (theme.keysOpacity >= 0.95f) {
                                    Color(theme.backgroundColor)
                                } else {
                                    Color(theme.keyTextColor).copy(alpha = 0.12f)
                                }
                            }
                            val btnTint = remember(isGlassTheme, isDark, theme.keysOpacity, theme.backgroundColor, theme.keyTextColor) {
                                when {
                                    isGlassTheme -> if (isDark) Color(0xFF3A3A3C) else Color(0xFFE5E5EA)
                                    theme.keysOpacity >= 0.95f -> Color(theme.backgroundColor)
                                    else -> Color(theme.keyTextColor)
                                }
                            }
                            val btnOpacity = remember(isGlassTheme, isDark, theme.keysOpacity, glassConfig.surfaceOpacity) {
                                when {
                                    isGlassTheme -> if (isDark) 0.35f else 0.45f
                                    theme.keysOpacity >= 0.95f -> glassConfig.surfaceOpacity
                                    else -> (glassConfig.surfaceOpacity * 0.30f).coerceIn(0.12f, 0.45f)
                                }
                            }
                            val btnGlassConfig = remember(glassConfig, btnTint, btnOpacity) {
                                glassConfig.copy(
                                    surfaceTintColor = btnTint,
                                    surfaceOpacity = btnOpacity
                                )
                            }
                            val behindColor = remember(theme) {
                                keyboardGlassBehindColor(theme)
                            }
                            val resolvedBtnContentColor = rememberAdaptiveGlassContentColor(
                                preferredContentColor = Color(theme.keyTextColor),
                                tintColor = btnTint,
                                config = btnGlassConfig,
                                behindColor = behindColor
                            )
                            val borderStroke = rememberKeyBorderStroke(theme)

                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 12.dp,
                                    end = 12.dp,
                                    top = 52.dp,
                                    bottom = bottomPadding
                                ),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(
                                    items = filteredCredentials,
                                    key = { it.id },
                                    contentType = { "credential" }
                                ) { item ->
                                    CredentialKeyboardCard(
                                        item = item,
                                        theme = theme,
                                        modifier = Modifier.animateItem(
                                            placementSpec = spring(
                                                dampingRatio = 0.80f,
                                                stiffness = 500f
                                            )
                                        ),
                                        backdrop = parentBackdrop,
                                        cardBgColor = cardBgColor,
                                        buttonBgColor = buttonBgColor,
                                        btnShape = btnShape,
                                        btnGlassConfig = btnGlassConfig,
                                        resolvedBtnContentColor = resolvedBtnContentColor,
                                        borderStroke = borderStroke,
                                        hasPrecomputedStyle = true,
                                        onInsert = onInsertText
                                    )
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

            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(58.dp)
                    .background(topShadowMaskBrush)
            )

            // Encabezado flotante: PanelHeader al estar bloqueado, CredentialsSearchBar al estar desbloqueado
            if (viewModel != null) {
                AnimatedContent(
                    targetState = isLocked,
                    transitionSpec = {
                        fadeIn(tween(150)).togetherWith(fadeOut(tween(110)))
                    },
                    label = "credentials_header_transition",
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(start = 8.dp, end = 8.dp, top = 4.dp)
                ) { locked ->
                    if (locked) {
                        PanelHeader(
                            title = context.getKeyboardString(R.string.panel_title_credentials, currentLocale),
                            theme = theme,
                            glassConfig = glassConfig,
                            onBack = { viewModel.setCurrentView("keyboard") }
                        )
                    } else {
                        CredentialsSearchBar(
                            viewModel = viewModel,
                            theme = theme,
                            query = searchQuery,
                            glassConfig = glassConfig
                        )
                    }
                }
            }
        }
    }
}

private enum class CredentialsPanelState {
    LOCKED,
    EMPTY,
    LIST
}

@Composable
fun CredentialKeyboardCard(
    item: CredentialItem,
    theme: KeyboardTheme,
    modifier: Modifier = Modifier,
    backdrop: Backdrop = LocalAppBackdrop.current,
    cardBgColor: Color = Color.Unspecified,
    buttonBgColor: Color = Color.Unspecified,
    btnShape: RoundedCornerShape? = null,
    btnGlassConfig: com.example.mantiskeyboard.ui.component.GlassEffectConfig? = null,
    resolvedBtnContentColor: Color = Color.Unspecified,
    borderStroke: androidx.compose.foundation.BorderStroke? = null,
    hasPrecomputedStyle: Boolean = false,
    onInsert: (String) -> Unit
) {
    val context = LocalContext.current
    val isGlassTheme = theme.id == "glass"

    val effectiveBtnShape: RoundedCornerShape
    val effectiveCardBgColor: Color
    val effectiveButtonBgColor: Color
    val effectiveBtnGlassConfig: com.example.mantiskeyboard.ui.component.GlassEffectConfig
    val effectiveBtnContentColor: Color
    val effectiveBorderStroke: androidx.compose.foundation.BorderStroke?

    if (hasPrecomputedStyle && btnShape != null && btnGlassConfig != null) {
        effectiveBtnShape = btnShape
        effectiveCardBgColor = cardBgColor
        effectiveButtonBgColor = buttonBgColor
        effectiveBtnGlassConfig = btnGlassConfig
        effectiveBtnContentColor = resolvedBtnContentColor
        effectiveBorderStroke = borderStroke
    } else {
        effectiveBtnShape = remember { RoundedCornerShape(12.dp) }
        val baseGlassConfig = LocalGlassEffectConfig.current
        val isDark = Color(theme.keyTextColor).luminance() > 0.5f

        val baseKeyBg = Color(theme.keyBackgroundColor)
        effectiveCardBgColor = if (baseKeyBg.alpha == 0f || baseKeyBg == Color.Transparent) {
            Color.Transparent
        } else {
            baseKeyBg.copy(alpha = (baseKeyBg.alpha * theme.keysOpacity).coerceIn(0f, 1f))
        }
        effectiveButtonBgColor = if (isGlassTheme) {
            if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f)
        } else if (theme.keysOpacity >= 0.95f) {
            Color(theme.backgroundColor)
        } else {
            Color(theme.keyTextColor).copy(alpha = 0.12f)
        }

        val btnTint = when {
            isGlassTheme -> if (isDark) Color(0xFF3A3A3C) else Color(0xFFE5E5EA)
            theme.keysOpacity >= 0.95f -> Color(theme.backgroundColor)
            else -> Color(theme.keyTextColor)
        }
        val btnOpacity = when {
            isGlassTheme -> if (isDark) 0.35f else 0.45f
            theme.keysOpacity >= 0.95f -> baseGlassConfig.surfaceOpacity
            else -> (baseGlassConfig.surfaceOpacity * 0.30f).coerceIn(0.12f, 0.45f)
        }
        effectiveBtnGlassConfig = remember(baseGlassConfig, btnTint, btnOpacity) {
            baseGlassConfig.copy(
                surfaceTintColor = btnTint,
                surfaceOpacity = btnOpacity
            )
        }
        val behindColor = keyboardGlassBehindColor(theme)
        effectiveBtnContentColor = rememberAdaptiveGlassContentColor(
            preferredContentColor = Color(theme.keyTextColor),
            tintColor = btnTint,
            config = effectiveBtnGlassConfig,
            behindColor = behindColor
        )
        effectiveBorderStroke = rememberKeyBorderStroke(theme)
    }

    val cardShape = remember { RoundedCornerShape(16.dp) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = effectiveCardBgColor,
        shape = cardShape,
        border = effectiveBorderStroke,
        tonalElevation = if (isGlassTheme) 0.dp else 2.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Text(
                text = item.title,
                color = Color(theme.keyTextColor),
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Botón Usuario / Correo
                LiquidGlassSurfaceBox(
                    onClick = {
                        FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                        onInsert(item.username)
                    },
                    backdrop = backdrop,
                    config = effectiveBtnGlassConfig,
                    shape = effectiveBtnShape,
                    highlightAlpha = 0.28f,
                    pressScaleDp = 1.5.dp,
                    fallbackColor = effectiveButtonBgColor,
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .then(
                            if (!effectiveBtnGlassConfig.globalEnabled) {
                                Modifier.border(1.dp, Color(theme.keyTextColor).copy(alpha = 0.14f), effectiveBtnShape)
                            } else {
                                Modifier
                            }
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            Icons.Default.Person,
                            contentDescription = null,
                            tint = effectiveBtnContentColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = item.username,
                            color = effectiveBtnContentColor,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                }

                // Botón Contraseña
                LiquidGlassSurfaceBox(
                    onClick = {
                        FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                        onInsert(item.password)
                    },
                    backdrop = backdrop,
                    config = effectiveBtnGlassConfig,
                    shape = effectiveBtnShape,
                    highlightAlpha = 0.28f,
                    pressScaleDp = 1.5.dp,
                    fallbackColor = effectiveButtonBgColor,
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .then(
                            if (!effectiveBtnGlassConfig.globalEnabled) {
                                Modifier.border(1.dp, Color(theme.keyTextColor).copy(alpha = 0.14f), effectiveBtnShape)
                            } else {
                                Modifier
                            }
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            Icons.Default.Key,
                            contentDescription = null,
                            tint = effectiveBtnContentColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "••••••••",
                            color = effectiveBtnContentColor,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
