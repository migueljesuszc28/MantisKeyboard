package com.example.mantiskeyboard.ui.settings

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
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
import androidx.compose.ui.unit.sp
import com.example.mantiskeyboard.R
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.example.mantiskeyboard.data.model.CredentialItem
import com.example.mantiskeyboard.data.repository.CredentialsManager
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.data.repository.ThemeUtils.enableMaxRefreshRate
import com.example.mantiskeyboard.ui.component.ExpressiveLoadingScreen
import com.example.mantiskeyboard.ui.component.LiquidGlassButton
import com.example.mantiskeyboard.ui.component.LiquidGlassFloatingActionButton
import com.example.mantiskeyboard.ui.component.LiquidGlassIconButton
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.ui.theme.MantisKeyboardTheme
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds

sealed interface CredentialsUiEvent {
    data class ImportSuccess(val count: Int) : CredentialsUiEvent
    data class ImportError(val message: String?) : CredentialsUiEvent
    data class GenericError(val message: String?) : CredentialsUiEvent
}

class CredentialsSettingsViewModel : ViewModel() {
    private val _credentials = MutableStateFlow<List<CredentialItem>>(emptyList())
    val credentials: StateFlow<List<CredentialItem>> = _credentials.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isAuthenticated = MutableStateFlow(false)
    val isAuthenticated: StateFlow<Boolean> = _isAuthenticated.asStateFlow()

    private val _events = Channel<CredentialsUiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    fun setAuthenticated(authenticated: Boolean) {
        _isAuthenticated.value = authenticated
    }

    fun loadCredentials(context: Context) {
        val appCtx = context.applicationContext
        viewModelScope.launch {
            var isCompleted = false
            val loadingJob = launch {
                delay(150.milliseconds)
                if (!isCompleted) {
                    _isLoading.value = true
                }
            }
            try {
                val list = CredentialsManager.getAllCredentials(appCtx)
                _credentials.value = list
            } catch (t: Throwable) {
                _events.trySend(CredentialsUiEvent.GenericError(t.localizedMessage))
            } finally {
                isCompleted = true
                loadingJob.cancel()
                _isLoading.value = false
            }
        }
    }

    fun importCsv(context: Context, uri: Uri) {
        val appCtx = context.applicationContext
        _isLoading.value = true
        viewModelScope.launch {
            val result = CredentialsManager.importFromCsv(appCtx, uri)
            try {
                _credentials.value = CredentialsManager.getAllCredentials(appCtx)
            } catch (_: Throwable) {}
            _isLoading.value = false
            result.fold(
                onSuccess = { count -> _events.trySend(CredentialsUiEvent.ImportSuccess(count)) },
                onFailure = { err -> _events.trySend(CredentialsUiEvent.ImportError(err.localizedMessage)) }
            )
        }
    }

    fun saveCredential(context: Context, item: CredentialItem) {
        val appCtx = context.applicationContext
        viewModelScope.launch {
            try {
                CredentialsManager.saveCredential(appCtx, item)
                _credentials.value = CredentialsManager.getAllCredentials(appCtx)
            } catch (t: Throwable) {
                _events.trySend(CredentialsUiEvent.GenericError(t.localizedMessage))
            }
        }
    }

    fun deleteCredential(context: Context, id: String) {
        val appCtx = context.applicationContext
        viewModelScope.launch {
            try {
                CredentialsManager.deleteCredential(appCtx, id)
                _credentials.value = CredentialsManager.getAllCredentials(appCtx)
            } catch (t: Throwable) {
                _events.trySend(CredentialsUiEvent.GenericError(t.localizedMessage))
            }
        }
    }
}

class CredentialsSettingsActivity : FragmentActivity() {

    private lateinit var importCsvLauncher: ActivityResultLauncher<Array<String>>
    private val viewModel: CredentialsSettingsViewModel by viewModels()
    private var isLaunchingFilePicker: Boolean = false

    private fun allowedAuthenticators(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(ThemeUtils.getAppLanguageContext(newBase))
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        registerSettingsChildTransitions()
        enableMaxRefreshRate()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    when (event) {
                        is CredentialsUiEvent.ImportSuccess ->
                            Toast.makeText(
                                this@CredentialsSettingsActivity,
                                getString(R.string.toast_credentials_imported, event.count),
                                Toast.LENGTH_SHORT
                            ).show()
                        is CredentialsUiEvent.ImportError ->
                            Toast.makeText(
                                this@CredentialsSettingsActivity,
                                getString(R.string.toast_import_error, event.message ?: ""),
                                Toast.LENGTH_LONG
                            ).show()
                        is CredentialsUiEvent.GenericError ->
                            Toast.makeText(
                                this@CredentialsSettingsActivity,
                                event.message ?: "Error",
                                Toast.LENGTH_LONG
                            ).show()
                    }
                }
            }
        }

        importCsvLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            isLaunchingFilePicker = false
            if (uri != null) {
                viewModel.importCsv(this@CredentialsSettingsActivity, uri)
            }
        }

        if (savedInstanceState == null && !viewModel.isAuthenticated.value) {
            checkAndAuthenticate()
        }

        setContent {
            MantisKeyboardTheme {
                var showAddDialog by remember { mutableStateOf(false) }
                var editingCredential by remember { mutableStateOf<CredentialItem?>(null) }
                var searchQuery by remember { mutableStateOf("") }
                var isSearchActive by remember { mutableStateOf(false) }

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

                val uploadInteraction = remember { MutableInteractionSource() }
                val uploadShape = CircleShape

                val searchInteraction = remember { MutableInteractionSource() }
                val searchShape = CircleShape

                val fabInteraction = remember { MutableInteractionSource() }
                val fabShape = CircleShape

                val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
                val isAuthenticated by viewModel.isAuthenticated.collectAsStateWithLifecycle()
                val list by viewModel.credentials.collectAsStateWithLifecycle()
                val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
                val filteredList = remember(list, searchQuery) {
                    if (searchQuery.isBlank()) list
                    else list.filter {
                        it.title.contains(searchQuery, true) || it.username.contains(searchQuery, true)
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
                            Column {
                                LargeTopAppBar(
                                    title = { Text(stringResource(R.string.credentials_title), fontWeight = FontWeight.Bold) },
                                    navigationIcon = {
                                        LiquidGlassIconButton(
                                            onClick = { finish() },
                                            interactionSource = backInteraction,
                                            shape = backShape,
                                            modifier = Modifier.padding(start = 4.dp).size(48.dp)
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.btn_back))
                                        }
                                    },
                                    actions = {
                                        if (isAuthenticated) {
                                            LiquidGlassIconButton(
                                                onClick = {
                                                    isLaunchingFilePicker = true
                                                    importCsvLauncher.launch(arrayOf("text/comma-separated-values", "text/csv", "application/csv", "text/plain"))
                                                },
                                                interactionSource = uploadInteraction,
                                                shape = uploadShape,
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                Icon(Icons.Default.UploadFile, contentDescription = stringResource(R.string.import_csv_desc))
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            LiquidGlassIconButton(
                                                onClick = {
                                                    isSearchActive = !isSearchActive
                                                    if (!isSearchActive) searchQuery = ""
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
                                        }
                                    },
                                    colors = TopAppBarDefaults.topAppBarColors(
                                        containerColor = Color.Transparent,
                                        scrolledContainerColor = Color.Transparent
                                    ),
                                    scrollBehavior = scrollBehavior
                                )

                                AnimatedVisibility(
                                    visible = isAuthenticated && isSearchActive,
                                    enter = expandVertically() + fadeIn(),
                                    exit = shrinkVertically() + fadeOut()
                                ) {
                                    TextField(
                                        value = searchQuery,
                                        onValueChange = { searchQuery = it },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 8.dp),
                                        placeholder = { Text(stringResource(R.string.search_credentials_hint)) },
                                        leadingIcon = { Icon(Icons.Default.Search, null) },
                                        trailingIcon = {
                                            if (searchQuery.isNotEmpty()) {
                                                IconButton(onClick = { searchQuery = "" }) {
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
                        if (isAuthenticated) {
                            LiquidGlassFloatingActionButton(
                                onClick = { showAddDialog = true },
                                shape = fabShape,
                                interactionSource = fabInteraction
                            ) {
                                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.add_credential_desc))
                            }
                        }
                    }
                ) { padding ->
                    if (!isAuthenticated) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .layerBackdrop(backdrop)
                                .background(MaterialTheme.colorScheme.background)
                                .padding(padding),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(72.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Default.Lock,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(36.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.height(16.dp))
                                Text(
                                    text = stringResource(R.string.protected_access_title),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = stringResource(R.string.protected_access_summary),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                                Spacer(Modifier.height(24.dp))
                                val unlockInteraction = remember { MutableInteractionSource() }
                                val unlockShape = RoundedCornerShape(20.dp)
                                val unlockBgColor = MaterialTheme.colorScheme.background
                                val unlockBackdrop = rememberCanvasBackdrop { drawRect(unlockBgColor) }
                                LiquidGlassButton(
                                    onClick = { checkAndAuthenticate() },
                                    backdrop = unlockBackdrop,
                                    interactionSource = unlockInteraction,
                                    shape = unlockShape,
                                    tintColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                                ) {
                                    Icon(Icons.Default.Fingerprint, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.btn_unlock), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .layerBackdrop(backdrop)
                                .background(MaterialTheme.colorScheme.background)
                        ) {
                        AnimatedContent(
                            targetState = isLoading,
                            transitionSpec = {
                                fadeIn(animationSpec = tween(300)) togetherWith fadeOut(animationSpec = tween(300))
                            },
                            label = "credentials_loading_transition"
                        ) { loading ->
                            if (loading) {
                                ExpressiveLoadingScreen(
                                    title = stringResource(R.string.loading_credentials_title),
                                    subtitle = stringResource(R.string.loading_credentials_subtitle),
                                    icon = Icons.Default.Key,
                                    modifier = Modifier.padding(padding)
                                )
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = padding.calculateTopPadding() + 8.dp,
                                        bottom = padding.calculateBottomPadding() + 80.dp
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    item {
                                        Surface(
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(20.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainerLow
                                        ) {
                                            SwitchPreference(
                                                title = stringResource(R.string.setting_require_biometric_keyboard),
                                                subtitle = stringResource(R.string.setting_require_biometric_keyboard_summary),
                                                key = booleanPreferencesKey("require_biometric_keyboard"),
                                                defaultValue = false,
                                                icon = Icons.Default.Fingerprint,
                                                context = LocalContext.current
                                            )
                                        }
                                    }

                                    if (list.isEmpty()) {
                                        item {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 48.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                    Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.outline)
                                                    Spacer(Modifier.height(12.dp))
                                                    Text(stringResource(R.string.credentials_empty_title), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.outline)
                                                    Spacer(Modifier.height(4.dp))
                                                    Text(stringResource(R.string.credentials_empty_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outlineVariant)
                                                }
                                            }
                                        }
                                    } else if (filteredList.isEmpty()) {
                                        item {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 32.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(stringResource(R.string.search_no_results_for, searchQuery), color = MaterialTheme.colorScheme.outline)
                                            }
                                        }
                                    } else {
                                        items(
                                items = filteredList,
                                key = { it.id },
                                contentType = { "credential_card" }
                            ) { item ->
                                            Box(
                                                modifier = Modifier.animateItem(
                                                    placementSpec = spring(
                                                        dampingRatio = 0.80f,
                                                        stiffness = 500f
                                                    )
                                                )
                                            ) {
                                                CredentialCard(
                                                    item = item,
                                                    onEdit = { editingCredential = item },
                                                    onDelete = {
                                                        viewModel.deleteCredential(this@CredentialsSettingsActivity, item.id)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        }
                    }

                    if (showAddDialog || editingCredential != null) {
                        CredentialDialog(
                            initialItem = editingCredential,
                            onDismiss = {
                                showAddDialog = false
                                editingCredential = null
                            },
                            onSave = { newItem ->
                                viewModel.saveCredential(this@CredentialsSettingsActivity, newItem)
                                showAddDialog = false
                                editingCredential = null
                            }
                        )
                    }
                }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !isLaunchingFilePicker) {
            viewModel.setAuthenticated(false)
        }
    }

    private fun checkAndAuthenticate() {
        val biometricManager = BiometricManager.from(this)
        val authenticators = allowedAuthenticators()

        when (biometricManager.canAuthenticate(authenticators)) {
            BiometricManager.BIOMETRIC_SUCCESS -> showBiometricPrompt(authenticators)
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> {
                viewModel.setAuthenticated(true)
                loadCredentials()
            }
            else -> {
                viewModel.setAuthenticated(false)
                Toast.makeText(this, getString(R.string.biometric_auth_unavailable), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showBiometricPrompt(authenticators: Int) {
        val executor = ContextCompat.getMainExecutor(this)
        val biometricPrompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    viewModel.setAuthenticated(true)
                    loadCredentials()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    viewModel.setAuthenticated(false)
                }
            }
        )

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.biometric_prompt_title))
            .setSubtitle(getString(R.string.biometric_prompt_subtitle))
            .setAllowedAuthenticators(authenticators)
            .build()

        biometricPrompt.authenticate(promptInfo)
    }

    private fun loadCredentials() {
        viewModel.loadCredentials(this)
    }

    override fun finish() {
        super.finish()
        applyPendingCloseSlideTransition()
    }
}

@Composable
fun CredentialCard(
    item: CredentialItem,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var showPassword by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = item.username,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(
                    modifier = Modifier.wrapContentWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.edit), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (showPassword) item.password else "••••••••••••",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = if (showPassword) stringResource(R.string.btn_hide) else stringResource(R.string.btn_show),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    val passwordLabel = stringResource(R.string.credential_field_password)
                    IconButton(onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText(passwordLabel, item.password).apply {
                            val sensitiveKey = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                ClipDescription.EXTRA_IS_SENSITIVE
                            } else {
                                "android.content.extra.IS_SENSITIVE"
                            }
                            description.extras = PersistableBundle().apply {
                                putBoolean(sensitiveKey, true)
                            }
                        }
                        clipboard.setPrimaryClip(clip)
                        Toast.makeText(context, R.string.toast_password_copied, Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(
                            Icons.Default.ContentCopy,
                            contentDescription = stringResource(R.string.btn_copy_password),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CredentialDialog(
    initialItem: CredentialItem?,
    onDismiss: () -> Unit,
    onSave: (CredentialItem) -> Unit
) {
    var title by remember { mutableStateOf(initialItem?.title ?: "") }
    var username by remember { mutableStateOf(initialItem?.username ?: "") }
    var password by remember { mutableStateOf(initialItem?.password ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialItem == null) stringResource(R.string.credential_dialog_new) else stringResource(R.string.credential_dialog_edit), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text(stringResource(R.string.credential_field_title)) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text(stringResource(R.string.credential_field_username)) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.credential_field_password)) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            val canSave = title.isNotBlank() && username.isNotBlank() && password.isNotBlank()
            Button(
                onClick = {
                    if (canSave) {
                        onSave(
                            CredentialItem(
                                id = initialItem?.id ?: UUID.randomUUID().toString(),
                                title = title.trim(),
                                username = username.trim(),
                                password = password
                            )
                        )
                    }
                },
                enabled = canSave,
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(stringResource(R.string.btn_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel))
            }
        },
        shape = RoundedCornerShape(28.dp)
    )
}

@Preview(name = "Light Mode", showBackground = true, showSystemUi = true)
@Preview(
    name = "Dark Mode",
    uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
    showSystemUi = true
)
@Composable
fun PreviewCredentialsSettingsScreen() {
    MantisKeyboardTheme {
        Surface {
            Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    SwitchPreference(
                        title = stringResource(R.string.setting_require_biometric_keyboard),
                        subtitle = stringResource(R.string.setting_require_biometric_keyboard_summary),
                        key = booleanPreferencesKey("require_biometric_keyboard"),
                        defaultValue = false,
                        icon = Icons.Default.Fingerprint,
                        context = LocalContext.current
                    )
                }
            }
        }
    }
}
