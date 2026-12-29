package com.example.mantiskeyboard.ui.settings

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.data.repository.ThemeUtils.enableMaxRefreshRate
import com.example.mantiskeyboard.ui.component.LiquidGlassButton
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.ui.component.liquidGlass
import com.example.mantiskeyboard.ui.component.rememberAdaptiveGlassContentColor
import com.example.mantiskeyboard.ui.component.rememberAppButtonGlassConfig
import com.example.mantiskeyboard.ui.theme.MantisKeyboardTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(ThemeUtils.getAppLanguageContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableMaxRefreshRate()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )

        setContent {
            MantisKeyboardTheme {
                MainScreen(
                    onEnableClick = {
                        startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                    },
                    onSelectClick = {
                        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                        imm.showInputMethodPicker()
                    },
                    onSettingsClick = {
                        startActivityWithSlide(Intent(this@MainActivity, SettingsActivity::class.java))
                    }
                )
            }
        }
    }
}

@Composable
fun MainScreen(
    onEnableClick: () -> Unit,
    onSelectClick: () -> Unit,
    onSettingsClick: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val isPreview = LocalInspectionMode.current

    var isImeEnabled by remember { mutableStateOf(false) }
    var isImeSelected by remember { mutableStateOf(false) }
    var isBatteryUnrestricted by remember { mutableStateOf(false) }
    var showBatteryDialog by remember { mutableStateOf(false) }
    val oemFamily = remember { BatteryOptimizationHelper.detectOemFamily() }

    fun checkImeState() {
        if (isPreview) return
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val enabledList = imm?.enabledInputMethodList ?: emptyList()
        isImeEnabled = enabledList.any { it.packageName == context.packageName }

        val defaultIme = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        isImeSelected = defaultIme?.startsWith("${context.packageName}/") == true
        isBatteryUnrestricted = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
    }

    LaunchedEffect(Unit) {
        checkImeState()
    }

    DisposableEffect(lifecycleOwner) {
        var recheckJob: Job? = null
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                checkImeState()
                // Re-comprobar tras breves retrasos porque la configuración del sistema tarda unos ms en actualizarse
                recheckJob?.cancel()
                recheckJob = scope.launch {
                    delay(250)
                    checkImeState()
                    delay(500)
                    checkImeState()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            recheckJob?.cancel()
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val surfaceColor = MaterialTheme.colorScheme.surface
    val isDark = surfaceColor.luminance() < 0.5f

    val activity = context as? ComponentActivity
    DisposableEffect(isDark, activity) {
        activity?.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { isDark },
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { isDark }
        )
        onDispose {}
    }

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

    var textState by remember { mutableStateOf("") }
    val backdrop = rememberLayerBackdrop()
    val testBoxShape = remember { RoundedCornerShape(28.dp) }
    val testBoxTintColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val testBoxGlassConfig = rememberAppButtonGlassConfig(tintColor = testBoxTintColor)
    val testBoxTitleColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = MaterialTheme.colorScheme.onSurface,
        tintColor = testBoxTintColor,
        config = testBoxGlassConfig
    )
    val testBoxAccentColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = MaterialTheme.colorScheme.primary,
        tintColor = testBoxTintColor,
        config = testBoxGlassConfig
    )

    CompositionLocalProvider(LocalAppBackdrop provides backdrop) {
    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (testBoxGlassConfig.globalEnabled) {
                                Modifier.liquidGlass(
                                    config = testBoxGlassConfig,
                                    shape = testBoxShape,
                                    highlightAlpha = 0.35f,
                                    outerShadow = true,
                                    backdrop = backdrop
                                )
                            } else {
                                Modifier
                                    .clip(testBoxShape)
                                    .background(testBoxTintColor)
                            }
                        )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(bottom = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Keyboard,
                                contentDescription = null,
                                tint = testBoxAccentColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.test_keyboard_title),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = testBoxTitleColor
                            )
                        }

                        OutlinedTextField(
                            value = textState,
                            onValueChange = { textState = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp),
                            placeholder = {
                                Text(
                                    stringResource(R.string.test_keyboard_hint),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = null,
                                    tint = testBoxAccentColor,
                                    modifier = Modifier.size(20.dp)
                                )
                            },
                            trailingIcon = {
                                AnimatedVisibility(
                                    visible = textState.isNotEmpty(),
                                    enter = fadeIn(tween(140)) + scaleIn(initialScale = 0.75f, animationSpec = tween(140)),
                                    exit = fadeOut(tween(110)) + scaleOut(targetScale = 0.75f, animationSpec = tween(110))
                                ) {
                                    IconButton(onClick = { textState = "" }) {
                                        Icon(
                                            imageVector = Icons.Default.Clear,
                                            contentDescription = stringResource(R.string.btn_clear),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                unfocusedBorderColor = Color.Transparent,
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.28f),
                                focusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.42f)
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
                .background(MaterialTheme.colorScheme.background)
        ) {
            var cardsVisible by remember { mutableStateOf(isPreview) }
            LaunchedEffect(Unit) {
                cardsVisible = true
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 16.dp,
                    bottom = innerPadding.calculateBottomPadding() + 16.dp
                )
            ) {
                // --- HEROCARD / CABECERA EXPRESIVA DE BIENVENIDA ---
                item {
                    AnimatedVisibility(
                        visible = cardsVisible,
                        enter = fadeIn(tween(260)) + slideInVertically(
                            initialOffsetY = { 24 },
                            animationSpec = tween(260)
                        )
                    ) {
                        SettingsCardContainer {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(72.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_launcher_monochrome),
                                            contentDescription = "Mantis Keyboard Logo",
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(80.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(14.dp))

                                Text(
                                    text = "Mantis Keyboard",
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )

                                Spacer(modifier = Modifier.height(4.dp))

                                Text(
                                    text = stringResource(R.string.main_subtitle),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )

                                Spacer(modifier = Modifier.height(14.dp))

                                // Badge con estado dinámico
                                val isImeReady = isImeEnabled && isImeSelected
                                val badgeContainerColor by animateColorAsState(
                                    targetValue = if (isImeReady) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f)
                                    } else {
                                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
                                    },
                                    animationSpec = tween(240),
                                    label = "ime_badge_bg"
                                )
                                val badgeContentColor by animateColorAsState(
                                    targetValue = if (isImeReady) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    },
                                    animationSpec = tween(240),
                                    label = "ime_badge_content"
                                )

                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = badgeContainerColor
                                ) {
                                    AnimatedContent(
                                        targetState = isImeReady,
                                        transitionSpec = {
                                            (fadeIn(tween(180)) + scaleIn(initialScale = 0.94f, animationSpec = tween(180)))
                                                .togetherWith(fadeOut(tween(120)) + scaleOut(targetScale = 0.94f, animationSpec = tween(120)))
                                        },
                                        label = "ime_status_badge"
                                    ) { ready ->
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = if (ready) Icons.Default.CheckCircle else Icons.Default.Warning,
                                                contentDescription = null,
                                                tint = badgeContentColor,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = if (ready) {
                                                    stringResource(R.string.ime_status_ready)
                                                } else {
                                                    stringResource(R.string.ime_status_setup_required)
                                                },
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = badgeContentColor
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // --- CONFIGURACIÓN RÁPIDA ---
                item {
                    AnimatedVisibility(
                        visible = cardsVisible,
                        enter = fadeIn(tween(260, delayMillis = 55)) + slideInVertically(
                            initialOffsetY = { 24 },
                            animationSpec = tween(260, delayMillis = 55)
                        )
                    ) {
                        CategoryHeader(stringResource(R.string.quick_setup_title), Icons.Default.Tune)
                    }
                }
                item {
                    AnimatedVisibility(
                        visible = cardsVisible,
                        enter = fadeIn(tween(280, delayMillis = 85)) + slideInVertically(
                            initialOffsetY = { 28 },
                            animationSpec = tween(280, delayMillis = 85)
                        )
                    ) {
                        SettingsCardContainer {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                SetupStepButton(
                                    stepNumber = "1",
                                    text = stringResource(R.string.step_enable_title),
                                    subtitle = if (isImeEnabled) {
                                        stringResource(R.string.step_enable_done)
                                    } else {
                                        stringResource(R.string.step_enable_pending)
                                    },
                                    icon = Icons.Default.Settings,
                                    isCompleted = isImeEnabled,
                                    isTonal = true,
                                    onClick = onEnableClick
                                )

                                SetupStepButton(
                                    stepNumber = "2",
                                    text = stringResource(R.string.step_select_title),
                                    subtitle = if (isImeSelected) {
                                        stringResource(R.string.step_select_done)
                                    } else {
                                        stringResource(R.string.step_select_pending)
                                    },
                                    icon = Icons.Default.Keyboard,
                                    isCompleted = isImeSelected,
                                    isTonal = true,
                                    onClick = onSelectClick
                                )

                                SetupStepButton(
                                    stepNumber = "3",
                                    text = stringResource(R.string.step_battery_title),
                                    subtitle = if (isBatteryUnrestricted) {
                                        stringResource(R.string.step_battery_done)
                                    } else {
                                        stringResource(R.string.step_battery_pending)
                                    },
                                    icon = if (isBatteryUnrestricted) Icons.Default.VerifiedUser else Icons.Default.BatterySaver,
                                    isCompleted = isBatteryUnrestricted,
                                    isTonal = true,
                                    onClick = { showBatteryDialog = true }
                                )

                                SetupStepButton(
                                    stepNumber = "4",
                                    text = stringResource(R.string.step_customize_title),
                                    subtitle = stringResource(R.string.step_customize_subtitle),
                                    icon = Icons.Outlined.Palette,
                                    isCompleted = false,
                                    isTonal = false,
                                    onClick = onSettingsClick
                                )
                            }
                        }
                    }
                }
            }

            if (showBatteryDialog) {
                BatteryProtectionDialog(
                    isBatteryUnrestricted = isBatteryUnrestricted,
                    oemFamily = oemFamily,
                    onDismiss = { showBatteryDialog = false },
                    onRequestBatteryUnrestricted = {
                        BatteryOptimizationHelper.requestIgnoreBatteryOptimizations(context)
                    },
                    onOpenOemSettings = {
                        BatteryOptimizationHelper.openOemBackgroundSettings(context, oemFamily)
                    },
                    onOpenAppDetails = {
                        BatteryOptimizationHelper.openAppDetailsSettings(context)
                    }
                )
            }

            // Sombra / máscara de degradado superior sobre la barra de estado
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 16.dp)
                    .background(brush = topBarMaskBrush)
            )
        }
    }
    }
}

@Composable
fun SetupStepButton(
    stepNumber: String,
    text: String,
    subtitle: String? = null,
    icon: ImageVector,
    isCompleted: Boolean = false,
    isTonal: Boolean = true,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val buttonShape = RoundedCornerShape(20.dp)

    val modifier = Modifier
        .fillMaxWidth()
        .height(64.dp)

    val cardBgColor = MaterialTheme.colorScheme.surfaceContainer
    val stepBackdrop = rememberCanvasBackdrop { drawRect(cardBgColor) }
    val tintColor = if (isTonal) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primary
    val contentColor = if (isTonal) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimary

    LiquidGlassButton(
        onClick = onClick,
        modifier = modifier,
        backdrop = stepBackdrop,
        interactionSource = interactionSource,
        shape = buttonShape,
        tintColor = tintColor,
        contentColor = contentColor,
        behindColor = cardBgColor,
        contentPadding = PaddingValues(horizontal = 16.dp)
    ) {
        StepButtonContent(stepNumber, text, subtitle, icon, isCompleted)
    }
}

@Composable
fun StepButtonContent(
    stepNumber: String,
    text: String,
    subtitle: String?,
    icon: ImageVector,
    isCompleted: Boolean
) {
    val stepCircleColor by animateColorAsState(
        targetValue = if (isCompleted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.3f),
        animationSpec = tween(220),
        label = "step_circle_bg"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Surface(
            shape = CircleShape,
            color = stepCircleColor,
            modifier = Modifier.size(32.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = isCompleted,
                    transitionSpec = {
                        (fadeIn(tween(180)) + scaleIn(initialScale = 0.65f, animationSpec = tween(180)))
                            .togetherWith(fadeOut(tween(120)) + scaleOut(targetScale = 0.65f, animationSpec = tween(120)))
                    },
                    label = "step_check_icon"
                ) { completed ->
                    if (completed) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = stringResource(R.string.status_completed),
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Text(
                            text = stepNumber,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Preview(name = "Light Mode", showBackground = true, showSystemUi = true)
@Preview(name = "Dark Mode", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true, showSystemUi = true)
@Composable
fun PreviewMainScreen() {
    MantisKeyboardTheme {
        MainScreen(
            onEnableClick = {},
            onSelectClick = {},
            onSettingsClick = {}
        )
    }
}