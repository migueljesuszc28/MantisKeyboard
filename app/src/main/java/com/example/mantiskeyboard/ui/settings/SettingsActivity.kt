package com.example.mantiskeyboard.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.core.os.LocaleListCompat
import androidx.datastore.preferences.core.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.example.mantiskeyboard.data.repository.BackupManager
import com.example.mantiskeyboard.data.repository.BackupPasswordRequiredException
import com.example.mantiskeyboard.data.repository.BackupWrongPasswordException
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.data.repository.ThemeUtils.enableMaxRefreshRate
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.service.KeyboardService
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import com.example.mantiskeyboard.ui.component.LiquidGlassButton
import com.example.mantiskeyboard.ui.component.LiquidGlassIconButton
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.ui.settings.fontselector.FontSelectorActivity
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.ui.settings.themes.ThemeSettingsActivity
import com.example.mantiskeyboard.ui.theme.MantisKeyboardTheme

private val LocalSettingsPrefs = compositionLocalOf<Preferences?> { null }

class SettingsBackupViewModel : ViewModel() {
    private val _isExporting = MutableStateFlow(false)
    val isExporting: StateFlow<Boolean> = _isExporting.asStateFlow()

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    private val _resultDialogMessage = MutableStateFlow<String?>(null)
    val resultDialogMessage: StateFlow<String?> = _resultDialogMessage.asStateFlow()

    private val _pendingExportUri = MutableStateFlow<Uri?>(null)
    val pendingExportUri: StateFlow<Uri?> = _pendingExportUri.asStateFlow()

    private val _pendingEncryptedImportUri = MutableStateFlow<Uri?>(null)
    val pendingEncryptedImportUri: StateFlow<Uri?> = _pendingEncryptedImportUri.asStateFlow()

    private val _importPasswordError = MutableStateFlow<Int?>(null)
    val importPasswordError: StateFlow<Int?> = _importPasswordError.asStateFlow()

    private val _toastMessageResId = MutableStateFlow<Int?>(null)
    val toastMessageResId: StateFlow<Int?> = _toastMessageResId.asStateFlow()

    fun consumeToast() {
        _toastMessageResId.value = null
    }

    fun clearResultDialog() {
        _resultDialogMessage.value = null
    }

    fun setPendingExportUri(uri: Uri?) {
        _pendingExportUri.value = uri
    }

    fun cancelPendingExport(context: Context) {
        val uri = _pendingExportUri.value
        _pendingExportUri.value = null
        if (uri != null) {
            val appCtx = context.applicationContext
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    DocumentsContract.deleteDocument(appCtx.contentResolver, uri)
                } catch (_: Exception) {}
            }
        }
    }

    fun dismissEncryptedImportDialog() {
        _pendingEncryptedImportUri.value = null
        _importPasswordError.value = null
    }

    fun clearImportPasswordError() {
        _importPasswordError.value = null
    }

    fun exportBackup(context: Context, destinationUri: Uri, password: String?) {
        if (_isExporting.value) return
        val appContext = context.applicationContext
        _pendingExportUri.value = null
        _isExporting.value = true
        viewModelScope.launch {
            val result = withContext(NonCancellable) {
                BackupManager.exportBackup(appContext, destinationUri, password)
            }
            _isExporting.value = false
            if (result.isSuccess) {
                val summary = result.getOrNull()
                _resultDialogMessage.value = appContext.getString(
                    R.string.backup_export_success_details,
                    summary?.credentialsCount ?: 0,
                    summary?.fontsCount ?: 0,
                    summary?.themesCount ?: 0,
                    summary?.preferencesCount ?: 0,
                    if (summary?.hasUserDict == true) appContext.getString(R.string.label_yes) else appContext.getString(R.string.label_no)
                )
            } else {
                _toastMessageResId.value = R.string.backup_export_failed
            }
        }
    }

    fun inspectAndImport(context: Context, sourceUri: Uri) {
        if (_isImporting.value) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            val isValid = withContext(Dispatchers.IO) {
                BackupManager.isMantisDataFile(appContext, sourceUri)
            }
            if (!isValid) {
                _toastMessageResId.value = R.string.backup_invalid_file
                return@launch
            }
            val encrypted = withContext(Dispatchers.IO) {
                BackupManager.isEncryptedBackup(appContext, sourceUri)
            }
            if (encrypted) {
                _pendingEncryptedImportUri.value = sourceUri
                _importPasswordError.value = null
            } else {
                importBackup(appContext, sourceUri, null)
            }
        }
    }

    fun importBackup(context: Context, sourceUri: Uri, password: String?) {
        if (_isImporting.value) return
        val appContext = context.applicationContext
        _isImporting.value = true
        viewModelScope.launch {
            val result = withContext(NonCancellable) {
                BackupManager.importBackup(appContext, sourceUri, password)
            }
            _isImporting.value = false
            if (result.isSuccess) {
                _pendingEncryptedImportUri.value = null
                _importPasswordError.value = null
                val summary = result.getOrNull()
                _resultDialogMessage.value = appContext.getString(
                    R.string.backup_import_success_details,
                    summary?.credentialsCount ?: 0,
                    summary?.fontsCount ?: 0,
                    summary?.themesCount ?: 0,
                    if (summary?.preferencesRestored == true) appContext.getString(R.string.label_yes) else appContext.getString(R.string.label_no),
                    if (summary?.userDictRestored == true) appContext.getString(R.string.label_yes) else appContext.getString(R.string.label_no)
                )
            } else {
                when (result.exceptionOrNull()) {
                    is BackupPasswordRequiredException -> {
                        _pendingEncryptedImportUri.value = sourceUri
                        _importPasswordError.value = null
                    }
                    is BackupWrongPasswordException -> {
                        _pendingEncryptedImportUri.value = sourceUri
                        _importPasswordError.value = R.string.backup_wrong_password
                    }
                    else -> {
                        _pendingEncryptedImportUri.value = null
                        _importPasswordError.value = null
                        _toastMessageResId.value = R.string.backup_import_failed
                    }
                }
            }
        }
    }
}

class SettingsActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(ThemeUtils.getAppLanguageContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerSettingsChildTransitions()
        enableMaxRefreshRate()

        // Se mantiene para el primer renderizado antes de que Compose tome el control
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )

        setContent {
            // 1. Obtenemos el tema guardado directamente desde el inicio del contexto de Compose
            val dataStore = ThemeUtils.getDataStore(this)
            val initialTheme = remember(this) { ThemeUtils.getAppThemeSync(this) }
            val themeValueFlow = remember { dataStore.data.map { it[ThemeUtils.APP_THEME] ?: "system" } }
            val themeValue by themeValueFlow.collectAsState(initial = initialTheme)

            // 2. Evaluamos si debe ser oscuro en base a la configuración y al sistema
            val isSystemDark = isSystemInDarkTheme()
            val isDark = when (themeValue) {
                "light" -> false
                "dark" -> true
                else -> isSystemDark
            }

            val isDynamic = themeValue == "m3_dynamic" || themeValue == "dynamic"

            // 3. Forzamos a la barra de estado y navegación a respetar el tema interno (evita íconos invisibles)
            DisposableEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { isDark },
                    navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { isDark }
                )
                onDispose {}
            }

            // 4. Inyectamos los estados directamente al tema principal
            MantisKeyboardTheme(
                darkTheme = isDark,
                dynamicColor = isDynamic
            ) {
                MaterialExpressiveTheme(
                    colorScheme = MaterialTheme.colorScheme,
                    typography = MaterialTheme.typography
                ) {
                    SettingsScreen(onBack = { finish() })
                }
            }
        }
    }

    override fun finish() {
        super.finish()
        applyPendingCloseSlideTransition()
    }
}

// ---------------------------------------------------------------------------
// Material 3 Expressive (v1.5.0-beta01)
// ---------------------------------------------------------------------------

private val GroupCornerRadius = 28.dp
private val SegmentGapHeight = 2.dp

/**
- Esquinas que se animan con un resorte "rápido espacial" al presionar,
- imitando el morph de forma de los botones expresivos.
 */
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dataStore = ThemeUtils.getDataStore(context)
    val prefs by dataStore.data.collectAsState(initial = null)
    val soundEnabled = prefs?.get(ThemeUtils.KEYBOARD_SOUND) ?: true
    val soundProfile = prefs?.let { ThemeUtils.getSoundProfile(it) } ?: ThemeUtils.DEFAULT_SOUND_PROFILE
    val vibrationEnabled = prefs?.get(ThemeUtils.KEYBOARD_VIBRATION) ?: true
    val autoCorrectEnabled = prefs?.get(ThemeUtils.AUTO_CORRECT) ?: true
    val autoDeleteEnabled = prefs?.get(ThemeUtils.CLIPBOARD_AUTO_DELETE) ?: true

    val isPreview = LocalInspectionMode.current
    val backupVm: SettingsBackupViewModel? = if (isPreview) null else viewModel()
    val isBackupExporting by backupVm?.isExporting?.collectAsState() ?: remember { mutableStateOf(false) }
    val isBackupImporting by backupVm?.isImporting?.collectAsState() ?: remember { mutableStateOf(false) }
    val backupResultDialogMessage by backupVm?.resultDialogMessage?.collectAsState() ?: remember { mutableStateOf<String?>(null) }
    val pendingExportUri by backupVm?.pendingExportUri?.collectAsState() ?: remember { mutableStateOf<Uri?>(null) }
    val pendingEncryptedImportUri by backupVm?.pendingEncryptedImportUri?.collectAsState() ?: remember { mutableStateOf<Uri?>(null) }
    val importPasswordError by backupVm?.importPasswordError?.collectAsState() ?: remember { mutableStateOf<Int?>(null) }
    val backupToastResId by backupVm?.toastMessageResId?.collectAsState() ?: remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(backupToastResId) {
        val resId = backupToastResId ?: return@LaunchedEffect
        Toast.makeText(context, resId, Toast.LENGTH_LONG).show()
        backupVm?.consumeToast()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val oemFamily = remember { BatteryOptimizationHelper.detectOemFamily() }
    var isBatteryUnrestricted by remember {
        mutableStateOf(if (isPreview) false else BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context))
    }
    var showBatteryDialog by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, isPreview) {
        if (isPreview) {
            onDispose {}
        } else {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    isBatteryUnrestricted = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }
    }

    val runImportWithPassword: (Uri, String?) -> Unit = { sourceUri, password ->
        backupVm?.importBackup(context, sourceUri, password)
    }

    // Elegir destino primero y pedir contraseña después elimina cualquier riesgo de downgrade
    // silencioso a texto plano si la Activity se recrea durante DocumentsUI.
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            backupVm?.setPendingExportUri(uri)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            backupVm?.inspectAndImport(context, uri)
        }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val backInteraction = remember { MutableInteractionSource() }
    val backShape = CircleShape

    // Máscara de sombreado: el contenido pasa por debajo de la barra y de la barra de estado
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

    CompositionLocalProvider(
        LocalAppBackdrop provides backdrop,
        LocalSettingsPrefs provides prefs
    ) {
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
                            stringResource(R.string.settings_title),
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
            // --- SECCIÓN 1: Idioma y Distribución ---
            item { CategoryHeader(stringResource(R.string.section_language_layout), Icons.Default.Language) }
            item {
                SettingsCardContainer {
                    val appLangValueFlow = remember { dataStore.data.map { it[ThemeUtils.APP_LANGUAGE] ?: "es" } }
                    val appLangValue by appLangValueFlow.collectAsState(initial = null)
                    var showAppLangDialog by remember { mutableStateOf(false) }

                    ListItem(
                        headlineContent = { Text(stringResource(R.string.setting_app_language), fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            Text(when (appLangValue ?: "es") {
                                "es" -> stringResource(R.string.lang_spanish)
                                "en" -> stringResource(R.string.lang_english)
                                else -> appLangValue ?: "es"
                            })
                        },
                        leadingContent = { Icon(Icons.Default.Translate, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { showAppLangDialog = true }
                    )

                    if (showAppLangDialog) {
                        RadioOptionDialog(
                            title = stringResource(R.string.setting_app_language_title),
                            options = listOf(
                                "es" to stringResource(R.string.lang_spanish),
                                "en" to stringResource(R.string.lang_english)
                            ),
                            selected = appLangValue ?: "es",
                            dismissLabel = stringResource(R.string.btn_cancel),
                            onSelect = { value ->
                                showAppLangDialog = false
                                scope.launch {
                                    ThemeUtils.saveAppLanguage(context, value)
                                    AppCompatDelegate.setApplicationLocales(
                                        LocaleListCompat.forLanguageTags(value)
                                    )
                                    (context as? Activity)?.recreate()
                                }
                            },
                            onDismiss = { showAppLangDialog = false }
                        )
                    }

                    SettingsGap()

                    val langValueFlow = remember { dataStore.data.map { it[ThemeUtils.KEYBOARD_LANGUAGE] ?: "es" } }
                    val langValue by langValueFlow.collectAsState(initial = null)
                    var showLangDialog by remember { mutableStateOf(false) }

                    ListItem(
                        headlineContent = { Text(stringResource(R.string.setting_keyboard_language), fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            Text(when (langValue ?: "es") {
                                "es" -> stringResource(R.string.lang_spanish)
                                "en" -> stringResource(R.string.lang_english)
                                else -> langValue ?: "es"
                            })
                        },
                        leadingContent = { Icon(Icons.Default.Language, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { showLangDialog = true }
                    )

                    if (showLangDialog) {
                        RadioOptionDialog(
                            title = stringResource(R.string.setting_keyboard_language_title),
                            options = listOf(
                                "es" to stringResource(R.string.lang_spanish),
                                "en" to stringResource(R.string.lang_english)
                            ),
                            selected = langValue ?: "es",
                            dismissLabel = stringResource(R.string.btn_cancel),
                            onSelect = { value ->
                                showLangDialog = false
                                scope.launch {
                                    dataStore.edit { it[ThemeUtils.KEYBOARD_LANGUAGE] = value }
                                }
                            },
                            onDismiss = { showLangDialog = false }
                        )
                    }

                    SettingsGap()

                    val secLangValueFlow = remember { dataStore.data.map { it[ThemeUtils.SECONDARY_LANGUAGE] ?: "" } }
                    val secLangValue by secLangValueFlow.collectAsState(initial = null)
                    var showSecLangDialog by remember { mutableStateOf(false) }

                    ListItem(
                        headlineContent = { Text(stringResource(R.string.setting_secondary_language), fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            Text(when (secLangValue ?: "") {
                                "es" -> stringResource(R.string.lang_spanish)
                                "en" -> stringResource(R.string.lang_english)
                                else -> stringResource(R.string.lang_disabled)
                            })
                        },
                        leadingContent = { Icon(Icons.Default.Language, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { showSecLangDialog = true }
                    )

                    if (showSecLangDialog) {
                        RadioOptionDialog(
                            title = stringResource(R.string.setting_secondary_language_title),
                            options = listOf(
                                "" to stringResource(R.string.lang_disabled),
                                "es" to stringResource(R.string.lang_spanish),
                                "en" to stringResource(R.string.lang_english)
                            ),
                            selected = secLangValue ?: "",
                            dismissLabel = stringResource(R.string.btn_cancel),
                            onSelect = { value ->
                                showSecLangDialog = false
                                scope.launch {
                                    dataStore.edit {
                                        it[ThemeUtils.SECONDARY_LANGUAGE] = value
                                        it[ThemeUtils.MULTILINGUAL_ENABLED] = value.isNotEmpty()
                                    }
                                }
                            },
                            onDismiss = { showSecLangDialog = false }
                        )
                    }

                    SettingsGap()

                    val layoutValueFlow = remember { dataStore.data.map { ThemeUtils.getLayoutType(it) } }
                    val layoutValue by layoutValueFlow.collectAsState(initial = null)
                    var showLayoutDialog by remember { mutableStateOf(false) }

                    ListItem(
                        headlineContent = { Text(stringResource(R.string.setting_layout_type), fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            Text(when (layoutValue ?: ThemeUtils.DEFAULT_LAYOUT_TYPE) {
                                ThemeUtils.LAYOUT_QWERTY -> stringResource(R.string.setting_layout_qwerty)
                                ThemeUtils.LAYOUT_HEXAGONAL -> stringResource(R.string.setting_layout_default)
                                else -> layoutValue ?: ThemeUtils.DEFAULT_LAYOUT_TYPE
                            })
                        },
                        leadingContent = { Icon(Icons.Default.Keyboard, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { showLayoutDialog = true }
                    )

                    if (showLayoutDialog) {
                        RadioOptionDialog(
                            title = stringResource(R.string.setting_layout_type),
                            options = listOf(
                                ThemeUtils.LAYOUT_QWERTY to stringResource(R.string.setting_layout_qwerty),
                                ThemeUtils.LAYOUT_HEXAGONAL to stringResource(R.string.setting_layout_default)
                            ),
                            selected = layoutValue ?: ThemeUtils.DEFAULT_LAYOUT_TYPE,
                            dismissLabel = stringResource(R.string.btn_cancel),
                            onSelect = { value ->
                                showLayoutDialog = false
                                scope.launch {
                                    dataStore.edit { it[ThemeUtils.KEYBOARD_LAYOUT_TYPE] = value }
                                }
                            },
                            onDismiss = { showLayoutDialog = false }
                        )
                    }

                    SettingsGap()

                    val numberRowValueFlow = remember { dataStore.data.map { ThemeUtils.getNumberRowMode(it) } }
                    val numberRowValue by numberRowValueFlow.collectAsState(initial = null)
                    var showNumberRowDialog by remember { mutableStateOf(false) }

                    ListItem(
                        headlineContent = { Text(stringResource(R.string.setting_number_row), fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            Text(when (numberRowValue ?: ThemeUtils.DEFAULT_NUMBER_ROW_MODE) {
                                ThemeUtils.NUMBER_ROW_OFF -> stringResource(R.string.setting_number_row_off)
                                ThemeUtils.NUMBER_ROW_ALWAYS -> stringResource(R.string.setting_number_row_always)
                                else -> stringResource(R.string.setting_number_row_passwords_only)
                            })
                        },
                        leadingContent = { Icon(Icons.Default.Numbers, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { showNumberRowDialog = true }
                    )

                    if (showNumberRowDialog) {
                        RadioOptionDialog(
                            title = stringResource(R.string.setting_number_row),
                            options = listOf(
                                ThemeUtils.NUMBER_ROW_OFF to stringResource(R.string.setting_number_row_off),
                                ThemeUtils.NUMBER_ROW_ALWAYS to stringResource(R.string.setting_number_row_always),
                                ThemeUtils.NUMBER_ROW_PASSWORDS_ONLY to stringResource(R.string.setting_number_row_passwords_only)
                            ),
                            selected = numberRowValue ?: ThemeUtils.DEFAULT_NUMBER_ROW_MODE,
                            dismissLabel = stringResource(R.string.btn_cancel),
                            onSelect = { value ->
                                showNumberRowDialog = false
                                scope.launch {
                                    dataStore.edit {
                                        it[ThemeUtils.NUMBER_ROW_MODE] = value
                                        it[ThemeUtils.SHOW_NUMBER_ROW] = (value != ThemeUtils.NUMBER_ROW_OFF)
                                    }
                                }
                            },
                            onDismiss = { showNumberRowDialog = false }
                        )
                    }

                    SettingsGap()

                    ListItem(
                        headlineContent = { Text(stringResource(R.string.setting_user_dictionary_title), fontWeight = FontWeight.SemiBold) },
                        supportingContent = { Text(stringResource(R.string.setting_user_dictionary_summary)) },
                        leadingContent = { Icon(Icons.Default.Book, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable {
                            context.startActivityWithSlide(Intent(context, UserDictionaryActivity::class.java))
                        }
                    )

                    SettingsGap()

                    ListItem(
                        headlineContent = { Text(stringResource(R.string.setting_credentials_title), fontWeight = FontWeight.SemiBold) },
                        supportingContent = { Text(stringResource(R.string.setting_credentials_summary)) },
                        leadingContent = { Icon(Icons.Default.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable {
                            context.startActivityWithSlide(Intent(context, CredentialsSettingsActivity::class.java))
                        }
                    )
                }
            }

            // --- SECCIÓN 2: Tema y Apariencia ---
            item { CategoryHeader(stringResource(R.string.section_theme_appearance), Icons.Outlined.Palette) }
            item {
                SettingsCardContainer {
                    val themeValueFlow = remember { dataStore.data.map { it[ThemeUtils.APP_THEME] ?: "system" } }
                    val themeValue by themeValueFlow.collectAsState(initial = null)
                    var showThemeDialog by remember { mutableStateOf(false) }

                    ListItem(
                        headlineContent = { Text(stringResource(R.string.setting_app_theme_title), fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            Text(when (themeValue ?: "system") {
                                "light" -> stringResource(R.string.theme_light)
                                "dark" -> stringResource(R.string.theme_dark)
                                "m3_dynamic", "dynamic" -> stringResource(R.string.theme_m3_dynamic)
                                else -> stringResource(R.string.theme_system)
                            })
                        },
                        leadingContent = { Icon(Icons.Outlined.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { showThemeDialog = true }
                    )

                    if (showThemeDialog) {
                        RadioOptionDialog(
                            title = stringResource(R.string.setting_select_theme_dialog),
                            options = listOf(
                                "system" to stringResource(R.string.theme_system),
                                "light" to stringResource(R.string.theme_light),
                                "dark" to stringResource(R.string.theme_dark),
                                "m3_dynamic" to stringResource(R.string.theme_m3_dynamic)
                            ),
                            selected = if ((themeValue ?: "system") == "dynamic") "m3_dynamic" else (themeValue ?: "system"),
                            dismissLabel = stringResource(R.string.btn_cancel),
                            onSelect = { value ->
                                showThemeDialog = false
                                scope.launch {
                                    ThemeUtils.saveAppTheme(context, value)
                                }
                            },
                            onDismiss = { showThemeDialog = false }
                        )
                    }

                    SettingsGap()

                    ListItem(
                        headlineContent = { Text(stringResource(R.string.setting_keyboard_theme_customization), fontWeight = FontWeight.SemiBold) },
                        supportingContent = { Text(stringResource(R.string.setting_keyboard_theme_customization_summary)) },
                        leadingContent = { Icon(Icons.Filled.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable {
                            context.startActivityWithSlide(Intent(context, ThemeSettingsActivity::class.java))
                        }
                    )

                    SettingsGap()

                    val fontPathFlow = remember { dataStore.data.map { it[ThemeUtils.CUSTOM_FONT_PATH] ?: "system" } }
                    val fontPath by fontPathFlow.collectAsState(initial = null)
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.setting_keyboard_font), fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            Text(when (fontPath ?: "system") {
                                "system" -> stringResource(R.string.font_system)
                                "nunito" -> "Nunito"
                                else -> (fontPath ?: "system").substringAfterLast("/")
                            })
                        },
                        leadingContent = { Icon(Icons.Default.FontDownload, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable {
                            context.startActivityWithSlide(Intent(context, FontSelectorActivity::class.java))
                        }
                    )

                    SettingsGap()

                    ListItem(
                        headlineContent = { Text(stringResource(R.string.setting_liquid_glass_title), fontWeight = FontWeight.SemiBold) },
                        supportingContent = { Text(stringResource(R.string.setting_liquid_glass_summary)) },
                        leadingContent = { Icon(Icons.Default.WaterDrop, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable {
                            context.startActivityWithSlide(Intent(context, LiquidGlassSettingsActivity::class.java))
                        }
                    )
                }
            }

            // --- SECCIÓN 3: Dimensiones y Tamaño ---
            item { CategoryHeader(stringResource(R.string.section_dimensions_size), Icons.Default.Height) }
            item {
                SettingsCardContainer {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.setting_dimensions_title), fontWeight = FontWeight.SemiBold) },
                        supportingContent = { Text(stringResource(R.string.setting_dimensions_summary)) },
                        leadingContent = { Icon(Icons.Default.FitScreen, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable {
                            context.startActivityWithSlide(Intent(context, DimensionsSettingsActivity::class.java))
                        }
                    )
                }
            }

            // --- SECCIÓN 4: Sonido y Vibración ---
            item { CategoryHeader(stringResource(R.string.section_sound_vibration), Icons.AutoMirrored.Filled.VolumeUp) }
            item {
                SettingsCardContainer {
                    SwitchPreference(
                        title = stringResource(R.string.setting_sound_press),
                        subtitle = stringResource(R.string.setting_sound_press_summary),
                        key = ThemeUtils.KEYBOARD_SOUND,
                        defaultValue = true,
                        icon = Icons.AutoMirrored.Filled.VolumeUp,
                        context = context
                    )
                    SettingsGap()
                    var showSoundProfileDialog by remember { mutableStateOf(false) }
                    val soundProfileLabel = when (soundProfile) {
                        ThemeUtils.SOUND_PROFILE_MECHANICAL_THOCK -> stringResource(R.string.sound_profile_mechanical_thock)
                        ThemeUtils.SOUND_PROFILE_MECHANICAL_CLICKY -> stringResource(R.string.sound_profile_mechanical_clicky)
                        ThemeUtils.SOUND_PROFILE_TYPEWRITER -> stringResource(R.string.sound_profile_typewriter)
                        ThemeUtils.SOUND_PROFILE_SOFT_POP -> stringResource(R.string.sound_profile_soft_pop)
                        ThemeUtils.SOUND_PROFILE_WATER_DROP -> stringResource(R.string.sound_profile_water_drop)
                        else -> stringResource(R.string.sound_profile_system)
                    }
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.setting_sound_profile), fontWeight = FontWeight.SemiBold) },
                        supportingContent = { Text(soundProfileLabel) },
                        leadingContent = {
                            Icon(
                                Icons.Default.GraphicEq,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier
                            .alpha(if (soundEnabled) 1f else 0.38f)
                            .clickable(enabled = soundEnabled) { showSoundProfileDialog = true }
                    )
                    if (showSoundProfileDialog) {
                        SoundProfileDialog(
                            selectedProfile = soundProfile,
                            onSelectAndPreview = { selectedId ->
                                FeedbackManager.previewSoundProfile(context, selectedId)
                                scope.launch {
                                    dataStore.edit { it[ThemeUtils.KEYBOARD_SOUND_PROFILE] = selectedId }
                                }
                            },
                            onDismiss = { showSoundProfileDialog = false }
                        )
                    }
                    SettingsGap()
                    SliderPreference(
                        title = stringResource(R.string.setting_sound_volume),
                        key = ThemeUtils.KEYBOARD_SOUND_VOLUME,
                        defaultValue = 50,
                        min = 0,
                        max = 100,
                        enabled = soundEnabled,
                        context = context
                    )
                    SettingsGap()
                    SwitchPreference(
                        title = stringResource(R.string.setting_vibration_press),
                        subtitle = stringResource(R.string.setting_vibration_press_summary),
                        key = ThemeUtils.KEYBOARD_VIBRATION,
                        defaultValue = true,
                        icon = Icons.Default.Vibration,
                        context = context
                    )
                    SettingsGap()
                    SliderPreference(
                        title = stringResource(R.string.setting_vibration_intensity),
                        key = ThemeUtils.KEYBOARD_VIBRATION_INTENSITY,
                        defaultValue = 30,
                        min = 0,
                        max = 100,
                        enabled = vibrationEnabled,
                        context = context
                    )
                }
            }

            // --- SECCIÓN 5: Escritura y Corrección ---
            item { CategoryHeader(stringResource(R.string.section_typing_correction), Icons.Default.Spellcheck) }
            item {
                SettingsCardContainer {
                    SwitchPreference(
                        title = stringResource(R.string.setting_gesture_typing),
                        subtitle = stringResource(R.string.setting_gesture_typing_summary),
                        key = ThemeUtils.GESTURE_TYPING_ENABLED,
                        defaultValue = true,
                        icon = Icons.Default.Gesture,
                        context = context
                    )
                    SettingsGap()
                    SwitchPreference(
                        title = stringResource(R.string.setting_n_swipe_enye),
                        subtitle = stringResource(R.string.setting_n_swipe_enye_summary),
                        key = ThemeUtils.N_SWIPE_ENYE_ENABLED,
                        defaultValue = true,
                        context = context
                    )
                    SettingsGap()
                    SwitchPreference(
                        title = stringResource(R.string.setting_auto_correct),
                        subtitle = stringResource(R.string.setting_auto_correct_summary),
                        key = ThemeUtils.AUTO_CORRECT,
                        defaultValue = true,
                        icon = Icons.Default.Spellcheck,
                        context = context
                    )
                    SettingsGap()
                    SwitchPreference(
                        title = stringResource(R.string.setting_undo_correction),
                        subtitle = stringResource(R.string.setting_undo_correction_summary),
                        key = ThemeUtils.UNDO_CORRECTION_ON_BACKSPACE,
                        defaultValue = true,
                        enabled = autoCorrectEnabled,
                        context = context
                    )
                    SettingsGap()
                    SwitchPreference(
                        title = stringResource(R.string.setting_auto_capitalize),
                        subtitle = stringResource(R.string.setting_auto_capitalize_summary),
                        key = ThemeUtils.AUTO_CAPITALIZE,
                        defaultValue = true,
                        context = context
                    )
                    SettingsGap()
                    SwitchPreference(
                        title = stringResource(R.string.setting_double_space_period),
                        subtitle = stringResource(R.string.setting_double_space_period_summary),
                        key = ThemeUtils.DOUBLE_SPACE_PERIOD,
                        defaultValue = true,
                        context = context
                    )
                    SettingsGap()
                    SwitchPreference(
                        title = stringResource(R.string.setting_spacebar_cursor_control),
                        subtitle = stringResource(R.string.setting_spacebar_cursor_control_summary),
                        key = ThemeUtils.SPACEBAR_CURSOR_CONTROL,
                        defaultValue = true,
                        icon = Icons.Default.SpaceBar,
                        context = context
                    )
                }
            }

            // --- SECCIÓN 6: Ajustes Avanzados ---
            item { CategoryHeader(stringResource(R.string.section_advanced), Icons.Default.Tune) }
            item {
                SettingsCardContainer {
                    SwitchPreference(
                        title = stringResource(R.string.setting_key_bounce),
                        subtitle = stringResource(R.string.setting_key_bounce_summary),
                        key = ThemeUtils.KEY_BOUNCE_ANIMATION,
                        defaultValue = true,
                        icon = Icons.Default.TouchApp,
                        context = context
                    )
                    SettingsGap()
                    SwitchPreference(
                        title = stringResource(R.string.setting_show_popup),
                        subtitle = stringResource(R.string.setting_show_popup_summary),
                        key = ThemeUtils.SHOW_KEY_POPUP,
                        defaultValue = true,
                        icon = Icons.Default.SmartButton,
                        context = context
                    )
                    SettingsGap()
                    SliderPreference(
                        title = stringResource(R.string.setting_long_press_duration),
                        subtitle = stringResource(R.string.setting_long_press_duration_summary),
                        key = ThemeUtils.LONG_PRESS_DURATION,
                        defaultValue = 259,
                        min = 100,
                        max = 1000,
                        unit = " ms",
                        icon = Icons.Default.Timer,
                        context = context
                    )
                    SettingsGap()
                    SwitchPreference(
                        title = stringResource(R.string.setting_long_press_indicators),
                        subtitle = stringResource(R.string.setting_long_press_indicators_summary),
                        key = ThemeUtils.SHOW_LONG_PRESS_INDICATORS,
                        defaultValue = true,
                        context = context
                    )
                    SettingsGap()
                    SwitchPreference(
                        title = stringResource(R.string.setting_reset_on_close),
                        subtitle = stringResource(R.string.setting_reset_on_close_summary),
                        key = ThemeUtils.RESET_ON_CLOSE,
                        defaultValue = true,
                        icon = Icons.Default.RestartAlt,
                        context = context
                    )
                    SettingsGap()
                    SwitchPreference(
                        title = stringResource(R.string.setting_auto_floating_landscape),
                        subtitle = stringResource(R.string.setting_auto_floating_landscape_summary),
                        key = ThemeUtils.AUTO_FLOATING_IN_LANDSCAPE,
                        defaultValue = true,
                        icon = Icons.Default.ScreenRotation,
                        context = context
                    )
                }
            }

            // --- SECCIÓN 7: Portapapeles ---
            item { CategoryHeader(stringResource(R.string.panel_title_clipboard), Icons.AutoMirrored.Outlined.Assignment) }
            item {
                SettingsCardContainer {
                    SwitchPreference(
                        title = stringResource(R.string.setting_auto_copy_screenshots),
                        subtitle = stringResource(R.string.setting_auto_copy_screenshots_summary),
                        key = ThemeUtils.AUTO_COPY_SCREENSHOTS,
                        defaultValue = false,
                        icon = Icons.Default.CameraAlt,
                        context = context,
                        onCheckedChange = { enabled ->
                            if (enabled && !KeyboardService.hasMediaPermission(context)) {
                                KeyboardService.requestMediaPermission(context)
                            }
                        }
                    )
                    SettingsGap()

                    SwitchPreference(
                        title = stringResource(R.string.setting_clipboard_auto_delete),
                        subtitle = stringResource(R.string.setting_clipboard_auto_delete_summary),
                        key = ThemeUtils.CLIPBOARD_AUTO_DELETE,
                        defaultValue = true,
                        icon = Icons.AutoMirrored.Outlined.Assignment,
                        context = context
                    )
                    SettingsGap()

                    val expiryValueFlow = remember { dataStore.data.map { it[ThemeUtils.CLIPBOARD_EXPIRY_HOURS] ?: "1" } }
                    val expiryValue by expiryValueFlow.collectAsState(initial = null)
                    var showExpiryDialog by remember { mutableStateOf(false) }

                    val expiryEntries = listOf(
                        "0.25" to stringResource(R.string.expiry_15m),
                        "1" to stringResource(R.string.expiry_1h),
                        "3" to stringResource(R.string.expiry_3h),
                        "6" to stringResource(R.string.expiry_6h),
                        "12" to stringResource(R.string.expiry_12h),
                        "24" to stringResource(R.string.expiry_24h)
                    )

                    val expiryAlpha by animateFloatAsState(
                        targetValue = if (autoDeleteEnabled) 1f else 0.38f,
                        animationSpec = tween(durationMillis = 180),
                        label = "clipboardExpiryAlpha"
                    )

                    ListItem(
                        headlineContent = { Text(stringResource(R.string.setting_clipboard_expiry), fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            val index = expiryEntries.indexOfFirst { it.first == (expiryValue ?: "1") }.coerceAtLeast(0)
                            Text(expiryEntries[index].second)
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier
                            .alpha(expiryAlpha)
                            .clickable(enabled = autoDeleteEnabled) { showExpiryDialog = true }
                    )

                    if (showExpiryDialog) {
                        RadioOptionDialog(
                            title = stringResource(R.string.setting_clipboard_expiry),
                            options = expiryEntries,
                            selected = expiryValue ?: "1",
                            dismissLabel = stringResource(R.string.btn_cancel),
                            onSelect = { value ->
                                showExpiryDialog = false
                                scope.launch {
                                    dataStore.edit { it[ThemeUtils.CLIPBOARD_EXPIRY_HOURS] = value }
                                }
                            },
                            onDismiss = { showExpiryDialog = false }
                        )
                    }
                }
            }

            // --- ESTABILIDAD Y BATERÍA ---
            item { CategoryHeader(stringResource(R.string.section_system_stability), Icons.Default.BatterySaver) }
            item {
                SettingsCardContainer {
                    ListItem(
                        headlineContent = {
                            Text(
                                stringResource(R.string.setting_battery_protection_title),
                                fontWeight = FontWeight.SemiBold
                            )
                        },
                        supportingContent = {
                            Text(
                                stringResource(
                                    if (isBatteryUnrestricted) {
                                        R.string.setting_battery_protection_unrestricted
                                    } else {
                                        R.string.setting_battery_protection_restricted
                                    }
                                )
                            )
                        },
                        leadingContent = {
                            Icon(
                                imageVector = if (isBatteryUnrestricted) Icons.Default.VerifiedUser else Icons.Default.BatteryAlert,
                                contentDescription = null,
                                tint = if (isBatteryUnrestricted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { showBatteryDialog = true }
                    )
                }
            }

            // --- RESTABLECER AJUSTES ---
            item {
                Spacer(modifier = Modifier.height(24.dp))
                var showResetDialog by remember { mutableStateOf(false) }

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
                        onClick = { showResetDialog = true },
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
                        Text(stringResource(R.string.btn_reset_all_settings), fontWeight = FontWeight.Bold)
                    }
                }

                if (showResetDialog) {
                    AlertDialog(
                        onDismissRequest = { showResetDialog = false },
                        icon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                        title = { Text(stringResource(R.string.reset_settings_dialog_title), fontWeight = FontWeight.Bold) },
                        text = {
                            Text(stringResource(R.string.reset_settings_dialog_desc))
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    showResetDialog = false
                                    scope.launch {
                                        ThemeUtils.resetAllSettings(context)
                                        Toast.makeText(context, R.string.reset_settings_toast, Toast.LENGTH_SHORT).show()
                                    }
                                },
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                            ) {
                                Text(stringResource(R.string.btn_reset), fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showResetDialog = false }) {
                                Text(stringResource(R.string.btn_cancel))
                            }
                        }
                    )
                }
            }

            // --- COPIA DE SEGURIDAD Y RESTAURACIÓN ---
            item { CategoryHeader(stringResource(R.string.section_backup_title), Icons.Default.Backup) }
            item {
                val backupIdle = !isBackupExporting && !isBackupImporting
                val backupActionAlpha by animateFloatAsState(
                    targetValue = if (backupIdle) 1f else 0.38f,
                    animationSpec = tween(durationMillis = 180),
                    label = "backupActionAlpha"
                )
                SettingsCardContainer {
                    ListItem(
                        headlineContent = {
                            Text(
                                stringResource(R.string.backup_export_title),
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.alpha(backupActionAlpha)
                            )
                        },
                        supportingContent = {
                            Text(
                                stringResource(R.string.backup_export_summary),
                                modifier = Modifier.alpha(backupActionAlpha)
                            )
                        },
                        leadingContent = {
                            if (isBackupExporting) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    Icons.Default.CloudUpload,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.alpha(backupActionAlpha)
                                )
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable(enabled = backupIdle) {
                            val defaultFilename = "Mantis_Backup_${System.currentTimeMillis() / 1000}.mantisdata"
                            exportLauncher.launch(defaultFilename)
                        }
                    )

                    SettingsGap()

                    ListItem(
                        headlineContent = {
                            Text(
                                stringResource(R.string.backup_import_title),
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.alpha(backupActionAlpha)
                            )
                        },
                        supportingContent = {
                            Text(
                                stringResource(R.string.backup_import_summary),
                                modifier = Modifier.alpha(backupActionAlpha)
                            )
                        },
                        leadingContent = {
                            if (isBackupImporting) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.alpha(backupActionAlpha)
                                )
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable(enabled = backupIdle) {
                            importLauncher.launch(arrayOf("*/*", "application/zip", "application/octet-stream"))
                        }
                    )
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

        pendingExportUri?.let { destinationUri ->
            var password by remember(destinationUri) { mutableStateOf("") }
            var confirmPassword by remember(destinationUri) { mutableStateOf("") }
            var mismatchError by remember(destinationUri) { mutableStateOf(false) }

            AlertDialog(
                onDismissRequest = { backupVm?.cancelPendingExport(context) },
                icon = { Icon(Icons.Default.Lock, contentDescription = null) },
                title = { Text(stringResource(R.string.backup_encrypt_dialog_title), fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = stringResource(R.string.backup_encrypt_dialog_desc),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = {
                                password = it
                                mismatchError = false
                            },
                            label = { Text(stringResource(R.string.backup_password_label)) },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (password.isNotEmpty()) {
                            OutlinedTextField(
                                value = confirmPassword,
                                onValueChange = {
                                    confirmPassword = it
                                    mismatchError = false
                                },
                                label = { Text(stringResource(R.string.backup_password_confirm_label)) },
                                visualTransformation = PasswordVisualTransformation(),
                                isError = mismatchError,
                                supportingText = if (mismatchError) {
                                    { Text(stringResource(R.string.backup_password_mismatch)) }
                                } else null,
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (password.isNotEmpty() && password != confirmPassword) {
                                mismatchError = true
                                return@TextButton
                            }
                            backupVm?.exportBackup(context, destinationUri, password.ifEmpty { null })
                        }
                    ) {
                        Text(stringResource(R.string.backup_btn_continue), fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { backupVm?.cancelPendingExport(context) }) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                }
            )
        }

        pendingEncryptedImportUri?.let { encryptedUri ->
            var password by remember(encryptedUri) { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = {
                    backupVm?.dismissEncryptedImportDialog()
                },
                icon = { Icon(Icons.Default.Lock, contentDescription = null) },
                title = { Text(stringResource(R.string.backup_decrypt_dialog_title), fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = stringResource(R.string.backup_decrypt_dialog_desc),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = {
                                password = it
                                backupVm?.clearImportPasswordError()
                            },
                            label = { Text(stringResource(R.string.backup_decrypt_password_label)) },
                            visualTransformation = PasswordVisualTransformation(),
                            isError = importPasswordError != null,
                            supportingText = importPasswordError?.let { errId ->
                                { Text(stringResource(errId)) }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = password.isNotEmpty() && !isBackupImporting,
                        onClick = { runImportWithPassword(encryptedUri, password) }
                    ) {
                        Text(stringResource(R.string.backup_btn_restore), fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            backupVm?.dismissEncryptedImportDialog()
                        }
                    ) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                }
            )
        }

        if (backupResultDialogMessage != null) {
            AlertDialog(
                onDismissRequest = { backupVm?.clearResultDialog() },
                icon = { Icon(Icons.Default.Backup, contentDescription = null) },
                title = { Text(stringResource(R.string.section_backup_title), fontWeight = FontWeight.Bold) },
                text = { Text(backupResultDialogMessage ?: "") },
                confirmButton = {
                    TextButton(onClick = { backupVm?.clearResultDialog() }) {
                        Text(stringResource(R.string.btn_ok), fontWeight = FontWeight.Bold)
                    }
                }
            )
        }
    }
    }
}

/**
- Diálogo de selección única reutilizable. La opción activa se resalta con un
- contenedor tonal (secondaryContainer) con esquinas redondeadas.
 */
@Composable
private fun RadioOptionDialog(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    dismissLabel: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                options.forEach { (value, label) ->
                    val isSelected = value == selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                                else Color.Transparent
                            )
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = { onSelect(value) }
                            )
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = isSelected, onClick = null)
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = label,
                            color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer
                            else MaterialTheme.colorScheme.onSurface,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(dismissLabel) }
        }
    )
}

@Composable
private fun SoundProfileDialog(
    selectedProfile: String,
    onSelectAndPreview: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val options = listOf(
        Triple(
            ThemeUtils.SOUND_PROFILE_SYSTEM,
            stringResource(R.string.sound_profile_system),
            stringResource(R.string.sound_profile_system_desc)
        ),
        Triple(
            ThemeUtils.SOUND_PROFILE_MECHANICAL_THOCK,
            stringResource(R.string.sound_profile_mechanical_thock),
            stringResource(R.string.sound_profile_mechanical_thock_desc)
        ),
        Triple(
            ThemeUtils.SOUND_PROFILE_MECHANICAL_CLICKY,
            stringResource(R.string.sound_profile_mechanical_clicky),
            stringResource(R.string.sound_profile_mechanical_clicky_desc)
        ),
        Triple(
            ThemeUtils.SOUND_PROFILE_TYPEWRITER,
            stringResource(R.string.sound_profile_typewriter),
            stringResource(R.string.sound_profile_typewriter_desc)
        ),
        Triple(
            ThemeUtils.SOUND_PROFILE_SOFT_POP,
            stringResource(R.string.sound_profile_soft_pop),
            stringResource(R.string.sound_profile_soft_pop_desc)
        ),
        Triple(
            ThemeUtils.SOUND_PROFILE_WATER_DROP,
            stringResource(R.string.sound_profile_water_drop),
            stringResource(R.string.sound_profile_water_drop_desc)
        )
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.setting_sound_profile_dialog)) },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                options.forEach { (id, title, desc) ->
                    val isSelected = id == selectedProfile
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                                else Color.Transparent
                            )
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = { onSelectAndPreview(id) }
                            )
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = isSelected, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer
                                else MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                            )
                            Text(
                                text = desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = null,
                            tint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_ok), fontWeight = FontWeight.Bold)
            }
        }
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

/**
- Grupo de ajustes expresivo: contenedor de esquinas grandes (28dp) con tono
- surfaceContainer. Usa [SettingsGap] entre elementos para lograr el aspecto
- de lista segmentada.
 */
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

/**
- Separador de lista segmentada: un hueco fino que deja ver el fondo de la
- pantalla, en lugar de una línea divisoria.
 */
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
fun SliderPreference(
    title: String,
    subtitle: String? = null,
    key: Preferences.Key<Int>,
    defaultValue: Int,
    min: Int,
    max: Int,
    unit: String = "",
    icon: ImageVector? = null,
    enabled: Boolean = true,
    context: Context
) {
    val dataStore = ThemeUtils.getDataStore(context)
    val scope = rememberCoroutineScope()
    val sharedPrefs = LocalSettingsPrefs.current
    val persistedValue: Int? = if (sharedPrefs != null) {
        sharedPrefs[key] ?: defaultValue
    } else {
        val valueFlow = remember(dataStore, key, defaultValue) {
            dataStore.data
                .map { prefs -> prefs[key] ?: defaultValue }
                .distinctUntilChanged()
        }
        valueFlow.collectAsState(initial = null).value
    }

    if (persistedValue == null) {
        // Reservar espacio visual mientras carga para evitar redimensiones bruscas
        Box(modifier = Modifier.fillMaxWidth().height(104.dp))
        return
    }

    var draggingValue by remember(key) { mutableStateOf<Int?>(null) }
    val displayValue = draggingValue ?: persistedValue
    val contentAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.38f,
        animationSpec = tween(durationMillis = 180),
        label = "sliderPrefAlpha"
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
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(22.dp)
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
                    text = "$displayValue$unit",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
        Slider(
            value = displayValue.toFloat(),
            onValueChange = { newValue ->
                draggingValue = newValue.roundToInt().coerceIn(min, max)
            },
            onValueChangeFinished = {
                val finalValue = draggingValue
                if (finalValue != null) {
                    scope.launch {
                        dataStore.edit { it[key] = finalValue }
                        if (draggingValue == finalValue) {
                            draggingValue = null
                        }
                    }
                }
            },
            enabled = enabled,
            valueRange = min.toFloat()..max.toFloat(),
            modifier = Modifier
                .padding(start = 38.dp, top = 2.dp)
                .fillMaxWidth()
        )
    }
}

@Composable
fun SwitchPreference(
    title: String,
    subtitle: String? = null,
    key: Preferences.Key<Boolean>,
    defaultValue: Boolean,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    context: Context,
    onCheckedChange: ((Boolean) -> Unit)? = null
) {
    val isPreview = LocalInspectionMode.current
    val dataStore = ThemeUtils.getDataStore(context)
    val scope = rememberCoroutineScope()
    val sharedPrefs = LocalSettingsPrefs.current
    val persistedChecked: Boolean? = when {
        isPreview -> defaultValue
        sharedPrefs != null -> sharedPrefs[key] ?: defaultValue
        else -> {
            val checkedFlow = remember(dataStore, key, defaultValue) {
                dataStore.data
                    .map { prefs -> prefs[key] ?: defaultValue }
                    .distinctUntilChanged()
            }
            checkedFlow.collectAsState(initial = null).value
        }
    }

    if (!isPreview && persistedChecked == null) {
        // Reservar espacio visual mientras carga
        Box(modifier = Modifier.fillMaxWidth().height(72.dp))
        return
    }

    val checked = persistedChecked ?: defaultValue
    val contentAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.38f,
        animationSpec = tween(durationMillis = 180),
        label = "switchPrefAlpha"
    )

    val onToggle: (Boolean) -> Unit = { newValue ->
        scope.launch {
            dataStore.edit { it[key] = newValue }
            onCheckedChange?.invoke(newValue)
        }
    }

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
            onValueChange = onToggle
        )
    )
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
fun PreviewSettingsScreen() {
    MantisKeyboardTheme {
        MaterialExpressiveTheme(
            colorScheme = MaterialTheme.colorScheme
        ) {
            SettingsScreen(onBack = {})
        }
    }
}