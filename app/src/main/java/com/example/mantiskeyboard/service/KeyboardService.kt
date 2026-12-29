package com.example.mantiskeyboard.service

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.PointF
import android.graphics.Typeface
import android.inputmethodservice.InputMethodService
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.text.InputType
import android.text.TextUtils
import android.util.Log
import android.util.Size
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import android.widget.Toast
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.example.mantiskeyboard.R
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.mantiskeyboard.data.repository.CredentialsManager
import com.example.mantiskeyboard.data.repository.EmojiProvider
import com.example.mantiskeyboard.data.repository.TextShortcutsManager
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardString
import com.example.mantiskeyboard.logic.engine.PredictionEngine
import com.example.mantiskeyboard.logic.engine.QuickMathEvaluator
import com.example.mantiskeyboard.logic.engine.TouchPoint
import com.example.mantiskeyboard.logic.engine.WordSanitizer
import com.example.mantiskeyboard.logic.managers.ClipboardHistoryManager
import com.example.mantiskeyboard.logic.managers.ClipboardItem
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.logic.managers.VoiceRecognitionHelper
import com.example.mantiskeyboard.ui.keyboard.KeyboardScreen
import com.example.mantiskeyboard.ui.keyboard.components.KeyboardView
import com.example.mantiskeyboard.ui.keyboard.components.KeyboardLayoutEngine
import com.example.mantiskeyboard.ui.keyboard.components.LayoutRegistry
import com.example.mantiskeyboard.ui.keyboard.panels.ClipboardThumbnailCache
import com.example.mantiskeyboard.ui.settings.PermissionActivity
import com.example.mantiskeyboard.ui.settings.SettingsActivity
import com.example.mantiskeyboard.ui.settings.themes.ThemeSettingsActivity
import com.example.mantiskeyboard.ui.theme.MantisKeyboardTheme
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

@AndroidEntryPoint
class KeyboardService : InputMethodService(),
    LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    companion object {
        private const val CLIPBOARD_SUGGESTION_MAX_AGE_MS = 15 * 60 * 1000L // 15 minutos

        internal fun resolveClipboardSuggestionPayload(
            topHistoryItem: ClipboardItem?,
            lastUsedOrDismissedIdentifier: String?,
            now: Long,
            copiedImageLabel: String,
            screenshotLabel: String
        ): String? {
            if (topHistoryItem == null) return null
            val topClipIdentifier = if (topHistoryItem.isImage) {
                topHistoryItem.imageUri
            } else {
                topHistoryItem.text.trim().takeIf { it.isNotEmpty() }
            }
            if (topClipIdentifier.isNullOrEmpty()) return null
            val isRecentClip = (now - topHistoryItem.timestamp) < CLIPBOARD_SUGGESTION_MAX_AGE_MS
            if (!isRecentClip) return null
            if (topClipIdentifier == lastUsedOrDismissedIdentifier?.trim()) return null

            val displayLabel = if (topHistoryItem.isImage) {
                val rawCaption = topHistoryItem.text.trim()
                when {
                    rawCaption.isEmpty() -> copiedImageLabel
                    rawCaption == "Captura de pantalla" -> screenshotLabel
                    else -> rawCaption
                }
            } else {
                topHistoryItem.text.trim()
            }
            return "CLIPBOARD:${topHistoryItem.timestamp}#$displayLabel"
        }

        fun hasMediaPermission(context: Context): Boolean {
            val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                android.Manifest.permission.READ_MEDIA_IMAGES
            } else {
                android.Manifest.permission.READ_EXTERNAL_STORAGE
            }
            return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }

        fun requestMediaPermission(context: Context) {
            val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                android.Manifest.permission.READ_MEDIA_IMAGES
            } else {
                android.Manifest.permission.READ_EXTERNAL_STORAGE
            }
            val intent = Intent(context, PermissionActivity::class.java).apply {
                putExtra("request_permission", permission)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        internal fun isScreenshotMetadata(name: String, relativePath: String, bucket: String): Boolean {
            val combined = "$name $relativePath $bucket".lowercase(Locale.ROOT)
            return combined.contains("screenshot") ||
                combined.contains("screen_shot") ||
                combined.contains("screen-shot") ||
                combined.contains("captura") ||
                combined.contains("pantallazo")
        }

        internal fun isClipSensitive(description: ClipDescription?): Boolean {
            val extras = description?.extras ?: return false
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false)
            } else {
                extras.getBoolean("android.content.extra.IS_SENSITIVE", false)
            }
        }
    }

    @Inject lateinit var dataStore: DataStore<Preferences>
    @Inject lateinit var predictionEngine: PredictionEngine
    @Inject lateinit var feedbackManager: FeedbackManager
    @Inject lateinit var emojiProvider: EmojiProvider
    @Inject lateinit var voiceRecognitionHelper: VoiceRecognitionHelper

    private val mViewModelStore = ViewModelStore()
    private val mSavedStateRegistryController = SavedStateRegistryController.create(this)
    private val mLifecycleRegistry = LifecycleRegistry(this)

    private lateinit var clipboardManager: ClipboardManager
    @Volatile private var isSettingInternalClip = false
    @Volatile private var internalClipSetTimestamp: Long = 0L
    @Volatile private var lastImportedTextClipSignature: String? = null
    @Volatile private var lastImportedTextClipTimestamp: Long = 0L
    @Volatile private var lastImportedImageClipSignature: String? = null
    @Volatile private var lastImportedImageClipTimestamp: Long = 0L
    @Volatile private var inMemoryLastProcessedScreenshotUri: String? = null
    private var checkScreenshotJob: Job? = null
    private var postEnterSuggestionsJob: Job? = null
    private val screenshotLock = Mutex()
    private val clipboardSyncLock = Mutex()

    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (isSettingInternalClip || (SystemClock.uptimeMillis() - internalClipSetTimestamp < 800L)) {
            isSettingInternalClip = false
            return@OnPrimaryClipChangedListener
        }
        syncSystemClipboard(fromListener = true)
    }

    private fun resolveImageMimeType(uri: Uri, description: ClipDescription?): String? {
        val descMime = description?.let { d ->
            (0 until d.mimeTypeCount)
                .map { d.getMimeType(it) }
                .firstOrNull { it.startsWith("image/", ignoreCase = true) }
        }
        if (descMime != null && descMime != "image/*") {
            return descMime.lowercase()
        }

        try {
            val resolverType = contentResolver.getType(uri)
            if (resolverType != null && resolverType.startsWith("image/", ignoreCase = true)) {
                return resolverType.lowercase()
            }
        } catch (_: Exception) {}

        val path = uri.toString().lowercase()
        return when {
            path.contains(".png") || path.contains("format=png") -> "image/png"
            path.contains(".webp") || path.contains("format=webp") -> "image/webp"
            path.contains(".gif") || path.contains("format=gif") -> "image/gif"
            path.contains(".jpg") || path.contains(".jpeg") || path.contains("format=jpeg") -> "image/jpeg"
            descMime != null -> "image/png"
            path.contains("/images/") || path.contains("screenshot") || path.contains("clipboard") -> "image/png"
            else -> null
        }
    }

    private fun syncSystemClipboard(fromListener: Boolean = false) {
        if (::viewModel.isInitialized && viewModel.isIncognitoMode.value) return
        serviceScope.launch(Dispatchers.IO) {
            clipboardSyncLock.withLock {
                val clip = try {
                    if (::clipboardManager.isInitialized && clipboardManager.hasPrimaryClip()) {
                        clipboardManager.primaryClip
                    } else null
                } catch (_: Exception) {
                    null
                }

                if (clip == null || clip.itemCount <= 0) {
                    return@withLock
                }

                val desc = clip.description
                if (isClipSensitive(desc)) {
                    return@withLock
                }

                val clipTimestamp = desc?.timestamp ?: 0L
                var foundUri: Uri? = null
                var foundText = ""

                for (i in 0 until clip.itemCount) {
                    val item = clip.getItemAt(i) ?: continue
                    if (foundUri == null && item.uri != null) {
                        foundUri = item.uri
                    }
                    val itemText = item.text?.toString()
                        ?: try { item.coerceToText(this@KeyboardService)?.toString() } catch (_: Exception) { null }
                    if (foundText.isBlank() && !itemText.isNullOrBlank()) {
                        foundText = itemText
                    }
                }

                // Evitar re-importar nuestro propio FileProvider URI
                if (foundUri?.authority == "${this@KeyboardService.packageName}.fileprovider") {
                    return@withLock
                }

                val mimeType = foundUri?.let { resolveImageMimeType(it, desc) }
                if (foundUri != null && mimeType != null) {
                    val uriToSave = foundUri
                    val label = desc?.label?.toString().orEmpty()
                    val uriLower = uriToSave.toString().lowercase()
                    val isScreenshotClip = label.contains("screenshot", ignoreCase = true) ||
                        label.contains("captura", ignoreCase = true) ||
                        uriLower.contains("screenshot") ||
                        uriLower.contains("captura")
                    val caption = when {
                        foundText.isNotBlank() -> foundText
                        isScreenshotClip -> "Captura de pantalla"
                        else -> ""
                    }

                    val signature = "${uriToSave}#$caption"
                    if (signature == lastImportedImageClipSignature && (clipTimestamp == 0L || clipTimestamp == lastImportedImageClipTimestamp)) {
                        return@withLock
                    }

                    if (isScreenshotClip) {
                        val autoCopyScreenshots = ThemeUtils.getDataStore(this@KeyboardService)
                            .data.first()[ThemeUtils.AUTO_COPY_SCREENSHOTS] ?: true
                        if (!autoCopyScreenshots) return@withLock

                        val mediaId = try { ContentUris.parseId(uriToSave) } catch (_: Exception) { null }
                        if (ClipboardHistoryManager.isRecentScreenshotCached(this@KeyboardService, uriToSave, mediaId)) {
                            lastImportedImageClipSignature = signature
                            lastImportedImageClipTimestamp = clipTimestamp
                            return@withLock
                        }
                    }

                    val cachedUri = ClipboardHistoryManager.saveImageToCache(this@KeyboardService, uriToSave, mimeType)
                    if (cachedUri != null) {
                        lastImportedImageClipSignature = signature
                        lastImportedImageClipTimestamp = clipTimestamp
                        val mediaId = try { ContentUris.parseId(uriToSave) } catch (_: Exception) { null }
                        val added = ClipboardHistoryManager.addImageItem(
                            this@KeyboardService,
                            cachedUri,
                            mimeType,
                            caption,
                            sourceUri = uriToSave,
                            mediaStoreId = mediaId
                        )
                        if (added) {
                            lastUsedClipboardText = null
                            refreshClipboardHistory(triggerSuggestionsUpdate = true)
                        }
                    }
                } else if (foundText.isNotBlank()) {
                    val signature = "#${foundText.trim()}"
                    if (signature == lastImportedTextClipSignature && (clipTimestamp == 0L || clipTimestamp == lastImportedTextClipTimestamp)) {
                        return@withLock
                    }

                    val effectiveTimestamp = if (clipTimestamp > 0L) clipTimestamp else System.currentTimeMillis()
                    val currentHistory = ClipboardHistoryManager.getHistoryRaw(this@KeyboardService)
                    val topItem = currentHistory.firstOrNull()

                    // Si no es un evento directo de copia de usuario (sync pasivo) y el texto ya existe en historial,
                    // no lo desplazamos al índice 0 para no tapar capturas recientes.
                    val alreadyExists = currentHistory.any { !it.isImage && it.text == foundText }
                    if (!fromListener && alreadyExists) {
                        lastImportedTextClipSignature = signature
                        lastImportedTextClipTimestamp = clipTimestamp
                        return@withLock
                    }

                    // Si hay un item superior más reciente (ej. captura) y este clip tiene timestamp más antiguo, no desplazar
                    if (topItem != null && clipTimestamp > 0L && clipTimestamp < topItem.timestamp && alreadyExists) {
                        lastImportedTextClipSignature = signature
                        lastImportedTextClipTimestamp = clipTimestamp
                        return@withLock
                    }

                    lastImportedTextClipSignature = signature
                    lastImportedTextClipTimestamp = clipTimestamp

                    ClipboardHistoryManager.addItem(
                        this@KeyboardService,
                        foundText,
                        timestamp = effectiveTimestamp,
                        fromUserCopy = fromListener
                    )

                    if (fromListener || foundText.trim() != lastUsedClipboardText?.trim()) {
                        lastUsedClipboardText = null
                    }
                    refreshClipboardHistory(triggerSuggestionsUpdate = true)
                }
            }
        }
    }

    private var screenshotObserver: ContentObserver? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var hasLoadedLastProcessedScreenshotUri: Boolean = false

    private var lastProcessedScreenshotUri: String?
        get() {
            if (hasLoadedLastProcessedScreenshotUri) return inMemoryLastProcessedScreenshotUri
            return try {
                val prefs = getSharedPreferences("mantis_keyboard_prefs", MODE_PRIVATE)
                val stored = prefs.getString("last_processed_screenshot_uri", null)
                inMemoryLastProcessedScreenshotUri = stored
                hasLoadedLastProcessedScreenshotUri = true
                stored
            } catch (_: Exception) {
                null
            }
        }
        set(value) {
            inMemoryLastProcessedScreenshotUri = value
            hasLoadedLastProcessedScreenshotUri = true
            serviceScope.launch(Dispatchers.IO) {
                try {
                    val prefs = getSharedPreferences("mantis_keyboard_prefs", MODE_PRIVATE)
                    prefs.edit {
                        if (value == null) {
                            remove("last_processed_screenshot_uri")
                        } else {
                            putString("last_processed_screenshot_uri", value)
                        }
                    }
                } catch (_: Exception) {}
            }
        }

    fun scheduleScreenshotCheck(delayMs: Long = 300L, retryCount: Int = 0) {
        checkScreenshotJob?.cancel()
        checkScreenshotJob = serviceScope.launch(Dispatchers.IO) {
            if (delayMs > 0) {
                delay(delayMs.milliseconds)
            }
            if (!isActive) return@launch
            checkLatestScreenshot(retryCount)
        }
    }

    private suspend fun checkLatestScreenshot(retryCount: Int = 0) {
        if (::viewModel.isInitialized && viewModel.isIncognitoMode.value) return
        if (!hasMediaPermission(this@KeyboardService)) return

        screenshotLock.withLock {
            try {
                val enabled = ThemeUtils.getDataStore(this@KeyboardService).data.first()[ThemeUtils.AUTO_COPY_SCREENSHOTS] ?: true
                if (!enabled) return

                val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    arrayOf(
                        MediaStore.Images.Media._ID,
                        MediaStore.Images.Media.DISPLAY_NAME,
                        MediaStore.Images.Media.DATE_ADDED,
                        MediaStore.Images.Media.DATE_MODIFIED,
                        MediaStore.Images.Media.MIME_TYPE,
                        MediaStore.Images.Media.RELATIVE_PATH,
                        MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
                        MediaStore.Images.Media.IS_PENDING
                    )
                } else {
                    arrayOf(
                        MediaStore.Images.Media._ID,
                        MediaStore.Images.Media.DISPLAY_NAME,
                        MediaStore.Images.Media.DATE_ADDED,
                        MediaStore.Images.Media.DATE_MODIFIED,
                        MediaStore.Images.Media.MIME_TYPE
                    )
                }
                val cursorQuery = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val queryArgs = Bundle().apply {
                        putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.Images.Media.DATE_ADDED))
                        putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
                        putInt(ContentResolver.QUERY_ARG_LIMIT, 1)
                    }
                    contentResolver.query(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        projection,
                        queryArgs,
                        null
                    )
                } else {
                    val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"
                    contentResolver.query(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        projection,
                        null,
                        null,
                        sortOrder
                    )
                }

                cursorQuery?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idColumn = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                        val nameColumn = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                        val dateColumn = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                        val dateModColumn = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
                        val mimeColumn = cursor.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
                        val relPathColumn = cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                        val bucketColumn = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                        val pendingColumn = cursor.getColumnIndex(MediaStore.Images.Media.IS_PENDING)

                        if (idColumn != -1) {
                            val id = cursor.getLong(idColumn)
                            val name = if (nameColumn != -1) cursor.getString(nameColumn) ?: "" else ""
                            val rawDateAdded = if (dateColumn != -1) cursor.getLong(dateColumn) else 0L
                            val rawDateMod = if (dateModColumn != -1) cursor.getLong(dateModColumn) else 0L
                            val mimeType = if (mimeColumn != -1) cursor.getString(mimeColumn) ?: "image/png" else "image/png"
                            val relPath = if (relPathColumn != -1) cursor.getString(relPathColumn) ?: "" else ""
                            val bucket = if (bucketColumn != -1) cursor.getString(bucketColumn) ?: "" else ""
                            val isPending = if (pendingColumn != -1) cursor.getInt(pendingColumn) else 0

                            val dateAddedSec = if (rawDateAdded > 10_000_000_000L) rawDateAdded / 1000L else rawDateAdded
                            val dateModSec = if (rawDateMod > 10_000_000_000L) rawDateMod / 1000L else rawDateMod
                            val effectiveDateSec = maxOf(dateAddedSec, dateModSec)
                            val currentTimeSeconds = System.currentTimeMillis() / 1000L
                            val isRecent = (currentTimeSeconds - effectiveDateSec) in -30L..300L

                            val isScreenshot = isScreenshotMetadata(name, relPath, bucket)

                            val contentUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                            val screenshotKey = id.toString()

                            if (isRecent && isScreenshot && screenshotKey != lastProcessedScreenshotUri) {
                                if (isPending == 1) {
                                    if (retryCount < 5) {
                                        scheduleScreenshotCheck(delayMs = 400L, retryCount = retryCount + 1)
                                    }
                                    return
                                }

                                if (ClipboardHistoryManager.isRecentScreenshotCached(this@KeyboardService, contentUri, id)) {
                                    lastProcessedScreenshotUri = screenshotKey
                                    return
                                }

                                val cachedUri = ClipboardHistoryManager.saveImageToCache(this@KeyboardService, contentUri, mimeType)
                                if (cachedUri != null) {
                                    lastProcessedScreenshotUri = screenshotKey
                                    clipboardSyncLock.withLock {
                                        lastImportedImageClipSignature = "${contentUri}#Captura de pantalla"
                                        lastImportedImageClipTimestamp = System.currentTimeMillis()
                                    }
                                    val added = ClipboardHistoryManager.addImageItem(
                                        this@KeyboardService,
                                        cachedUri,
                                        mimeType,
                                        "Captura de pantalla",
                                        sourceUri = contentUri,
                                        mediaStoreId = id
                                    )
                                    if (added) {
                                        lastUsedClipboardText = null
                                        refreshClipboardHistory(triggerSuggestionsUpdate = true)
                                    }
                                } else if (retryCount < 4) {
                                    scheduleScreenshotCheck(delayMs = 500L, retryCount = retryCount + 1)
                                }
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("KeyboardService", "Error checking latest screenshot", e)
            }
        }
    }

    private fun registerScreenshotObserver() {
        if (screenshotObserver != null) return
        screenshotObserver = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                super.onChange(selfChange, uri)
                scheduleScreenshotCheck(delayMs = 300L)
            }
        }

        try {
            contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                screenshotObserver!!
            )
        } catch (e: Exception) {
            android.util.Log.e("KeyboardService", "Error registering screenshot observer", e)
        }
    }

    private fun unregisterScreenshotObserver() {
        checkScreenshotJob?.cancel()
        screenshotObserver?.let {
            try {
                contentResolver.unregisterContentObserver(it)
            } catch (_: Exception) {}
            screenshotObserver = null
        }
    }

    internal var mKeyboardView: KeyboardView? = null
    private var mComposeView: ComposeView? = null

    private lateinit var viewModel: KeyboardViewModel

    @Volatile private var cachedLastUsedClipboardText: String? = null
    @Volatile private var hasLoadedLastUsedClipboardText: Boolean = false
    private var lastUsedClipboardSaveJob: Job? = null

    private var lastUsedClipboardText: String?
        get() = cachedLastUsedClipboardText
        set(value) {
            cachedLastUsedClipboardText = value
            hasLoadedLastUsedClipboardText = true
            lastUsedClipboardSaveJob?.cancel()
            lastUsedClipboardSaveJob = serviceScope.launch(Dispatchers.IO) {
                try {
                    val prefs = getSharedPreferences("mantis_keyboard_prefs", MODE_PRIVATE)
                    prefs.edit {
                        if (value == null) {
                            remove("last_used_clipboard_text")
                        } else {
                            putString("last_used_clipboard_text", value)
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    internal var symbolsTypedCount = 0

    private data class LiveGestureRequest(
        val points: List<PointF>,
        val charPoints: List<PredictionEngine.CharPoint>,
        val timestamps: List<Long>,
        val prev1: String,
        val prev2: String,
        val sessionId: Long
    )

    private val currentWordTouchPoints = ArrayList<TouchPoint>(16)
    private val liveGestureLock = Any()
    private var liveGestureSessionId: Long = 0L
    private var pendingLiveGestureRequest: LiveGestureRequest? = null
    private var isLiveGestureWorkerActive: Boolean = false
    private var liveGestureJob: Job? = null
    private var commitGestureJob: Job? = null
    private val activeGestureCommitJobs = ArrayDeque<Job>()
    @Volatile private var gestureSessionEpoch: Long = 0L
    @Volatile private var clipboardTrimmed: Boolean = false
    @Volatile private var emojiProviderPreloadTriggered: Boolean = false
    private var autoCorrectForField = true
    private var allowPersonalizedLearning = true
    private var allowEmailLearning = true
    private var isEmailField = false
    @Volatile private var isAutoLandscapeFloating = false

    private fun cancelPendingGestureCommits() {
        gestureSessionEpoch++
        commitGestureJob?.cancel()
        commitGestureJob = null
        while (activeGestureCommitJobs.isNotEmpty()) {
            activeGestureCommitJobs.removeFirst().cancel()
        }
    }

    private fun isEffectivePersonalizedLearningAllowed(): Boolean =
        allowPersonalizedLearning && !(::viewModel.isInitialized && viewModel.isIncognitoMode.value)

    private fun isEffectiveEmailLearningAllowed(): Boolean =
        allowEmailLearning && !(::viewModel.isInitialized && viewModel.isIncognitoMode.value)

    private fun learnFromInputSafely(word: String, prev1: String? = null, prev2: String? = null, boostImmediate: Boolean = false) {
        if (isEffectivePersonalizedLearningAllowed()) {
            serviceScope.launch(Dispatchers.IO) {
                predictionEngine.learnFromInput(word, prev1, prev2, boostImmediate = boostImmediate)
            }
        }
    }

    fun recordTouchPoint(text: String, x: Float, y: Float) {
        if (text.isNotEmpty()) {
            val char = text.first()
            if (char.isLetter()) {
                currentWordTouchPoints.add(TouchPoint(char = char, x = x, y = y))
            }
        }
    }

    fun updateKeyCenters(centers: Map<Char, PointF>) {
        predictionEngine.updateKeyCenters(centers)
    }

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private var autoCapitalize = true
    private var autoCorrect = true
    private var doubleSpacePeriod = true
    private var undoCorrectionOnBackspace = true
    @Volatile
    private var resetOnCloseEnabled = true
    private var isInputSessionActive = false
    private var currentFieldKey: String? = null

    var isCurrentFieldPassword = false
        private set

    fun isPasswordField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputType = info.inputType
        val classMask = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return (classMask == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        )) || (classMask == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    fun switchToNextLanguage() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val token = window?.window?.attributes?.token ?: return

        val list = imm.enabledInputMethodList.find { it.id.contains(packageName) }?.let { 
            imm.getEnabledInputMethodSubtypeList(it, true) 
        } ?: return

        if (list.size <= 1) return

        val currentSubtype = imm.currentInputMethodSubtype
        var nextIndex = 0
        for (i in list.indices) {
            if (list[i] == currentSubtype) {
                nextIndex = (i + 1) % list.size
                break
            }
        }
        
        val nextSubtype = list[nextIndex]
        @Suppress("DEPRECATION")
        imm.setInputMethodAndSubtype(token, null, nextSubtype)
    }

    fun showLanguagePicker() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showInputMethodPicker()
    }

    val longPressAlternatives = LayoutRegistry.longPressAlternatives
    val symbolPages = LayoutRegistry.symbolPages
    val fontPages = LayoutRegistry.fontPages


    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        ThemeUtils.clearLocalizedResourcesCache()
        ThemeUtils.notifyDynamicColorsChanged()
        handleOrientationFloatingMode(newConfig)
    }

    override fun onEvaluateInputViewShown(): Boolean {
        val baseShown = super.onEvaluateInputViewShown()
        val config = resources.configuration
        val hasActiveHardwareKeyboard =
            config.keyboard != Configuration.KEYBOARD_NOKEYS &&
                config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
        if (!hasActiveHardwareKeyboard) return baseShown
        val showWithHardware = runCatching {
            android.provider.Settings.Secure.getInt(contentResolver, "show_ime_with_hard_keyboard", 0) == 1
        }.getOrDefault(false)
        return baseShown && showWithHardware
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (event != null && event.deviceId > 0 && (event.flags and KeyEvent.FLAG_SOFT_KEYBOARD) == 0) {
            // Al escribir con teclado físico, limpiar estado transitorio de gestos/sugerencias táctiles
            currentWordTouchPoints.clear()
            pendingGestureState = null
            cachedLiveGestureContext = null
            if (::viewModel.isInitialized) {
                viewModel.clearUndoDeletedText()
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (event != null && event.deviceId > 0 && (event.flags and KeyEvent.FLAG_SOFT_KEYBOARD) == 0) {
            if (isInputViewShown) {
                updateShiftState()
                updateSuggestions()
            }
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun handleOrientationFloatingMode(config: Configuration) {
        predictionEngine.setLandscapeMode(config.orientation == Configuration.ORIENTATION_LANDSCAPE)
        val autoLandscape = autoFloatingInLandscape
        val isFloating = viewModel.isFloatingMode.value
        if (autoLandscape) {
            if (config.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                if (!isFloating) {
                    isAutoLandscapeFloating = true
                    viewModel.setFloatingMode(true)
                }
            } else if (config.orientation == Configuration.ORIENTATION_PORTRAIT) {
                if (isAutoLandscapeFloating) {
                    isAutoLandscapeFloating = false
                    viewModel.setFloatingMode(portraitFloatingEnabled)
                }
            }
        }
    }

    override fun onCurrentInputMethodSubtypeChanged(newSubtype: InputMethodSubtype) {
        super.onCurrentInputMethodSubtypeChanged(newSubtype)
        val lang = newSubtype.languageTag.split("-")[0]
        
        serviceScope.launch {
            ThemeUtils.getDataStore(this@KeyboardService).edit { prefs ->
                if (prefs[ThemeUtils.KEYBOARD_LANGUAGE] != lang) {
                    prefs[ThemeUtils.KEYBOARD_LANGUAGE] = lang
                }
            }
        }

        viewModel.updateCurrentLocale(lang)
        mKeyboardView?.let { view ->
            view.post { 
                view.language = lang
                view.buildLayoutExternally() 
            }
        }
    }

    private fun buildFieldKey(info: EditorInfo?): String? {
        if (info == null) return null
        return "${info.packageName.orEmpty()}:${info.fieldId}:${info.inputType}"
    }

    private val wallpaperReceiver = object : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_WALLPAPER_CHANGED -> ThemeUtils.notifyDynamicColorsChanged()
                Intent.ACTION_SCREEN_OFF -> CredentialsManager.setKeyboardUnlocked(false)
            }
        }
    }

    private data class EngineServicePrefs(
        val lang: String,
        val secondaryLangs: List<String>,
        val layoutType: String,
        val numberRowMode: String,
        val autoCapitalize: Boolean,
        val autoCorrect: Boolean,
        val doubleSpacePeriod: Boolean,
        val undoCorrectionOnBackspace: Boolean,
        val resetOnClose: Boolean,
        val autoFloatingInMultiWindow: Boolean,
        val autoFloatingInLandscape: Boolean,
        val portraitFloatingEnabled: Boolean
    )

    @Volatile private var lastPassiveSyncElapsedMs: Long = 0L
    @Volatile private var lastClipboardCleanupElapsedMs: Long = 0L
    @Volatile private var lastWarmedLangs: Pair<String, List<String>>? = null
    @Volatile private var cachedLiveGestureContext: Pair<String, String>? = null
    @Volatile private var cachedNumberRowMode: String = ThemeUtils.DEFAULT_NUMBER_ROW_MODE
    @Volatile private var cachedLayoutType: String = ThemeUtils.DEFAULT_LAYOUT_TYPE
    @Volatile private var autoFloatingInMultiWindow: Boolean = false
    @Volatile private var autoFloatingInLandscape: Boolean = true
    @Volatile private var portraitFloatingEnabled: Boolean = false

    override fun onCreate() {
        super.onCreate()
        viewModel = ViewModelProvider(this)[KeyboardViewModel::class.java]
        setupViewModelCallbacks()

        @Suppress("DEPRECATION")
        val filter = IntentFilter(Intent.ACTION_WALLPAPER_CHANGED).apply {
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        try {
            ContextCompat.registerReceiver(this, wallpaperReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (e: Exception) {
            Log.e("KeyboardService", "Error registering wallpaper receiver", e)
        }

        serviceScope.launch(Dispatchers.IO) {
            TextShortcutsManager.ensureLoaded(this@KeyboardService)
            try {
                val prefs = getSharedPreferences("mantis_keyboard_prefs", MODE_PRIVATE)
                if (!hasLoadedLastUsedClipboardText) {
                    cachedLastUsedClipboardText = prefs.getString("last_used_clipboard_text", null)
                    hasLoadedLastUsedClipboardText = true
                }
                if (!hasLoadedLastProcessedScreenshotUri) {
                    inMemoryLastProcessedScreenshotUri = prefs.getString("last_processed_screenshot_uri", null)
                    hasLoadedLastProcessedScreenshotUri = true
                }
            } catch (_: Exception) {}
        }

        // Colector dedicado para la inicialización de diccionarios: evita que un cambio de otra
        // preferencia cancele predictionEngine.initialize() y lo deje sin reintentar.
        serviceScope.launch {
            var lastInitializedLangPair: Pair<String, List<String>>? = null
            dataStore.data
                .map { prefs ->
                    val lang = prefs[ThemeUtils.KEYBOARD_LANGUAGE] ?: "es"
                    val secLang = prefs[ThemeUtils.SECONDARY_LANGUAGE] ?: ""
                    val multilingualEnabled = prefs[ThemeUtils.MULTILINGUAL_ENABLED] ?: true
                    val secondaryLangs = if (multilingualEnabled && secLang.isNotBlank() && secLang != lang) listOf(secLang) else emptyList()
                    lang to secondaryLangs
                }
                .distinctUntilChanged()
                .collect { langPair ->
                    if (lastInitializedLangPair != langPair) {
                        predictionEngine.initialize(lang = langPair.first, secondaryLangs = langPair.second)
                        lastInitializedLangPair = langPair
                    }
                    if (lastWarmedLangs != langPair) {
                        lastWarmedLangs = langPair
                        serviceScope.launch(Dispatchers.IO) {
                            predictionEngine.warmBigramIndices()
                        }
                    }
                }
        }

        serviceScope.launch {
            var lastEngineLayoutType: String? = null
            dataStore.data
                .map { prefs ->
                    ThemeUtils.updateCachedPrefs(prefs)
                    val lang = prefs[ThemeUtils.KEYBOARD_LANGUAGE] ?: "es"
                    val secLang = prefs[ThemeUtils.SECONDARY_LANGUAGE] ?: ""
                    val multilingualEnabled = prefs[ThemeUtils.MULTILINGUAL_ENABLED] ?: true
                    val secondaryLangs = if (multilingualEnabled && secLang.isNotBlank() && secLang != lang) listOf(secLang) else emptyList()
                    EngineServicePrefs(
                        lang = lang,
                        secondaryLangs = secondaryLangs,
                        layoutType = ThemeUtils.getLayoutType(prefs),
                        numberRowMode = ThemeUtils.getNumberRowMode(prefs),
                        autoCapitalize = prefs[ThemeUtils.AUTO_CAPITALIZE] ?: true,
                        autoCorrect = prefs[ThemeUtils.AUTO_CORRECT] ?: true,
                        doubleSpacePeriod = prefs[ThemeUtils.DOUBLE_SPACE_PERIOD] ?: true,
                        undoCorrectionOnBackspace = prefs[ThemeUtils.UNDO_CORRECTION_ON_BACKSPACE] ?: true,
                        resetOnClose = prefs[ThemeUtils.RESET_ON_CLOSE] ?: true,
                        autoFloatingInMultiWindow = prefs[ThemeUtils.AUTO_FLOATING_IN_MULTIWINDOW] ?: false,
                        autoFloatingInLandscape = prefs[ThemeUtils.AUTO_FLOATING_IN_LANDSCAPE] ?: true,
                        portraitFloatingEnabled = prefs[ThemeUtils.FLOATING_KEYBOARD_ENABLED] ?: false
                    )
                }
                .distinctUntilChanged()
                .collectLatest { cfg ->
                    cachedNumberRowMode = cfg.numberRowMode
                    cachedLayoutType = cfg.layoutType
                    autoFloatingInMultiWindow = cfg.autoFloatingInMultiWindow
                    autoFloatingInLandscape = cfg.autoFloatingInLandscape
                    portraitFloatingEnabled = cfg.portraitFloatingEnabled
                    val showNumberRow = ThemeUtils.isNumberRowEffective(cfg.numberRowMode, isCurrentFieldPassword)

                    autoCapitalize = cfg.autoCapitalize
                    autoCorrect = cfg.autoCorrect
                    doubleSpacePeriod = cfg.doubleSpacePeriod
                    undoCorrectionOnBackspace = cfg.undoCorrectionOnBackspace
                    resetOnCloseEnabled = cfg.resetOnClose

                    viewModel.updateCurrentLocale(cfg.lang)
                    viewModel.syncPersistedLayoutType(cfg.layoutType)

                    if (lastEngineLayoutType != cfg.layoutType) {
                        lastEngineLayoutType = cfg.layoutType
                        predictionEngine.setLayoutType(cfg.layoutType)
                    }

                    withContext(Dispatchers.Main) {
                        mKeyboardView?.let { view ->
                            if (view.language != cfg.lang || view.layoutType != cfg.layoutType || view.showNumberRow != showNumberRow) {
                                view.language = cfg.lang
                                view.layoutType = cfg.layoutType
                                view.showNumberRow = showNumberRow
                            }
                        }
                    }
                }
        }

        clipboardManager = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboardManager.addPrimaryClipChangedListener(clipboardListener)

        serviceScope.launch {
            ThemeUtils.getKeyboardThemeFlow(this@KeyboardService).collect { theme ->
                viewModel.updateKeyboardTheme(theme)
            }
        }

        serviceScope.launch(Dispatchers.IO) {
            ThemeUtils.ensureTransientDataMigrated(this@KeyboardService)
            val transientPrefs = ThemeUtils.getTransientDataStore(this@KeyboardService).data.first()
            val loadedSticky = mutableMapOf<String, String>()
            for ((prefKey, prefValue) in transientPrefs.asMap()) {
                if (prefKey.name.startsWith("sticky_emoji_") && prefValue is String && prefValue.isNotEmpty()) {
                    val canonical = prefKey.name.removePrefix("sticky_emoji_")
                    loadedSticky[canonical] = prefValue
                }
            }
            for ((canonical, variant) in loadedSticky) {
                stickyEmojiCache.putIfAbsent(canonical, variant)
            }
            val mergedSticky = stickyEmojiCache.toMap()
            withContext(Dispatchers.Main) {
                viewModel.updateStickyEmojiVariants(mergedSticky)
                if (isInputViewShown) {
                    updateSuggestions(force = true)
                }
            }
        }

        serviceScope.launch(Dispatchers.IO) {
            ClipboardHistoryManager.getHistoryFlow(this@KeyboardService).collect { history ->
                withContext(Dispatchers.Main) {
                    viewModel.updateClipboardHistory(history)
                }
            }
        }
        
        mSavedStateRegistryController.performRestore(null)
        mLifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    private fun setupViewModelCallbacks() {
        viewModel.onActionRequested = { action ->
            when (action) {
                is KeyboardViewModel.Action.InsertText -> handleChar(action.text)
                is KeyboardViewModel.Action.UseClipboardItem -> useClipboardItem(action.item)
                is KeyboardViewModel.Action.DismissClipboardSuggestion -> dismissClipboardSuggestion(action.item)
                is KeyboardViewModel.Action.UpdateClipboardItem -> updateClipboardItem(action.oldItem, action.newText)
                is KeyboardViewModel.Action.DeleteBackward -> handleDelete()
                is KeyboardViewModel.Action.DeleteWordBackward -> handleDeleteWord()
                KeyboardViewModel.Action.DeleteSwipeStart -> handleDeleteSwipeStart()
                KeyboardViewModel.Action.DeleteSwipeUndoStep -> handleDeleteSwipeUndoStep()
                KeyboardViewModel.Action.DeleteSwipeEnd -> handleDeleteSwipeEnd()
                is KeyboardViewModel.Action.RestoreDeletedText -> handleRestoreDeletedText(action.text)
                is KeyboardViewModel.Action.PerformTextEdit -> handleTextEditCommand(action.command)
                KeyboardViewModel.Action.RefreshSelectionState -> refreshHasTextSelectionFromIc(currentInputConnection)
                is KeyboardViewModel.Action.InsertNewLine -> handleEnter()
                is KeyboardViewModel.Action.ReplaceLastWord -> replaceLastWord(action.newWord, action.isLiteralFallback)
                is KeyboardViewModel.Action.DeleteLearnedWord -> {
                    predictionEngine.removeLearnedWord(action.word)
                    updateSuggestions(force = true)
                    FeedbackManager.triggerFeedback(this@KeyboardService, FeedbackManager.HapticType.DELETE)
                }
                is KeyboardViewModel.Action.OpenSettings -> {
                    val intent = when (action.type) {
                        KeyboardViewModel.SettingsType.GENERAL -> Intent(this, SettingsActivity::class.java)
                        KeyboardViewModel.SettingsType.THEMES -> Intent(this, ThemeSettingsActivity::class.java)
                        KeyboardViewModel.SettingsType.PERMISSIONS -> Intent(this, PermissionActivity::class.java)
                    }.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    startActivity(intent)
                }
                KeyboardViewModel.Action.RefreshClipboard -> {
                    syncSystemClipboard(fromListener = false)
                    refreshClipboardHistory(triggerSuggestionsUpdate = false)
                }
                KeyboardViewModel.Action.SwitchToNextLanguage -> switchToNextLanguage()
                KeyboardViewModel.Action.ShowLanguagePicker -> showLanguagePicker()
                is KeyboardViewModel.Action.ToggleFloatingMode -> {
                    if (!action.enabled) {
                        isAutoLandscapeFloating = false
                    }
                    updateImeWindowForFloatingMode(action.enabled)
                }
                is KeyboardViewModel.Action.UpdateFloatingCardRect -> {
                    window?.window?.decorView?.post {
                        window?.window?.decorView?.requestLayout()
                    }
                }
            }
        }
    }

    private var lastAppliedFloatingWindowMode: Boolean? = null

    private fun getSystemNavBarBottomPx(): Int {
        val decor = window?.window?.decorView ?: return 0
        val rootInsets = decor.rootWindowInsets ?: return 0
        return WindowInsetsCompat.toWindowInsetsCompat(rootInsets, decor)
            .getInsets(WindowInsetsCompat.Type.navigationBars())
            .bottom
            .coerceAtLeast(0)
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val navBarBottomPx = getSystemNavBarBottomPx()
        if (viewModel.isFloatingMode.value) {
            val decorHeight = window?.window?.decorView?.height ?: 0
            outInsets.contentTopInsets = decorHeight
            outInsets.visibleTopInsets = decorHeight

            val density = resources.displayMetrics.density
            val screenWidth = resources.displayMetrics.widthPixels
            val screenHeight = resources.displayMetrics.heightPixels
            val maxTouchableBottom = (screenHeight - navBarBottomPx).coerceAtLeast(0)

            val cardRect = viewModel.floatingCardRect.value
            if (cardRect != null && !cardRect.isEmpty) {
                outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION

                if (viewModel.clipboardItemWithOptions.value != null) {
                    // Capturar pantalla sin bloquear la barra de navegación inferior de 3 botones
                    outInsets.touchableRegion.set(0, 0, screenWidth, maxTouchableBottom)
                } else {
                    // Margen superior holgado (300dp) para cubrir emergentes grandes de long press de emojis y teclas
                    val topMarginPx = (300 * density).toInt()
                    val sideMarginPx = (40 * density).toInt()

                    val top = maxOf(0, cardRect.top - topMarginPx)
                    val bottom = minOf(maxTouchableBottom, cardRect.bottom + sideMarginPx).coerceAtLeast(top)
                    val expandedRect = android.graphics.Rect(
                        maxOf(0, cardRect.left - sideMarginPx),
                        top,
                        minOf(screenWidth, cardRect.right + sideMarginPx),
                        bottom
                    )
                    outInsets.touchableRegion.set(expandedRect)
                }
            } else {
                outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
                val cardWidthPx = (310 * density).toInt()
                val cardHeightPx = (280 * density).toInt()
                val centerX = screenWidth / 2
                val centerY = screenHeight / 2
                val topMarginPx = (300 * density).toInt()
                val sideMarginPx = (40 * density).toInt()

                val top = maxOf(0, centerY - cardHeightPx / 2 - topMarginPx)
                val bottom = minOf(maxTouchableBottom, centerY + cardHeightPx / 2 + sideMarginPx).coerceAtLeast(top)
                outInsets.touchableRegion.set(
                    maxOf(0, centerX - cardWidthPx / 2 - sideMarginPx),
                    top,
                    minOf(screenWidth, centerX + cardWidthPx / 2 + sideMarginPx),
                    bottom
                )
            }
        } else if (viewModel.isResizeMode.value) {
            val decorHeight = window?.window?.decorView?.height ?: 0
            val lockedHeight = viewModel.lockedResizeCardHeightPx.value
                .takeIf { it > 0 } ?: viewModel.dockedCardHeightPx.value
            val screenWidth = resources.displayMetrics.widthPixels
            if (decorHeight > 0 && lockedHeight in 1 until decorHeight) {
                val top = decorHeight - lockedHeight
                outInsets.contentTopInsets = top
                outInsets.visibleTopInsets = top
            }
            if (decorHeight > 0 && screenWidth > 0) {
                val maxTouchableBottom = (decorHeight - navBarBottomPx).coerceAtLeast(0)
                outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
                outInsets.touchableRegion.set(0, 0, screenWidth, maxTouchableBottom)
            }
        }
    }

    private data class WindowVisualState(
        val isFloating: Boolean,
        val navBarColor: Int,
        val blurRadius: Int,
        val isLightNavBars: Boolean?
    )

    private var lastWindowVisualState: WindowVisualState? = null
    private var handledStartInputViewForCurrentShow: Boolean = false

    private fun updateImeWindowForFloatingMode(isFloating: Boolean) {
        predictionEngine.setFloatingMode(isFloating)
        val win = window?.window ?: return
        val wasFloating = lastAppliedFloatingWindowMode
        if (wasFloating == isFloating) {
            return
        }
        lastAppliedFloatingWindowMode = isFloating
        lastWindowVisualState = null

        if (isFloating) {
            // Modo Flotante Real: Ventana de pantalla completa con Insets Region para passthrough perfecto
            win.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            win.setGravity(android.view.Gravity.FILL)
            win.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            win.decorView.setBackgroundColor(Color.TRANSPARENT)
            @Suppress("DEPRECATION")
            win.navigationBarColor = Color.TRANSPARENT
            @Suppress("DEPRECATION")
            win.statusBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                win.setBackgroundBlurRadius(0)
            }

            win.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
            win.clearFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)

            val params = win.attributes
            if (params.x != 0 || params.y != 0) {
                params.x = 0
                params.y = 0
                win.attributes = params
            }
        } else {
            // Modo Anclado (Docked): aplicar configuración inicial o al volver desde modo flotante
            win.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            win.setGravity(android.view.Gravity.BOTTOM)
            win.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            win.decorView.setBackgroundColor(Color.TRANSPARENT)
            win.clearFlags(
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            )
            val params = win.attributes
            params.x = 0
            params.y = 0
            win.attributes = params
            win.decorView.post {
                win.decorView.requestLayout()
                win.decorView.requestApplyInsets()
            }
        }

        // Garantizar en ambos modos (flotante y anclado) que la ventana del IME nunca oscurezca el fondo
        win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        win.setDimAmount(0f)
    }

    override fun onCreateInputView(): View {
        lastAppliedFloatingWindowMode = null
        lastWindowVisualState = null
        mKeyboardView = null
        mComposeView?.disposeComposition()
        mComposeView = null
        window?.window?.let { win ->
            WindowCompat.setDecorFitsSystemWindows(win, false)
            win.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            win.setDimAmount(0f)
            win.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            win.decorView.setBackgroundColor(Color.TRANSPARENT)
        }
        
        val composeView = ComposeView(this).apply {
            mComposeView = this
            setViewCompositionStrategy(
                androidx.compose.ui.platform.ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
            )
            setBackgroundColor(Color.TRANSPARENT)

            setViewTreeLifecycleOwner(this@KeyboardService)
            setViewTreeViewModelStoreOwner(this@KeyboardService)
            setViewTreeSavedStateRegistryOwner(this@KeyboardService)
            
            setContent {
                val keyboardTheme by viewModel.keyboardTheme.collectAsState()
                CompositionLocalProvider(
                    LocalLifecycleOwner provides this@KeyboardService
                ) {
                    MantisKeyboardTheme(dynamicColor = keyboardTheme?.id == "m3_dynamic") {
                        KeyboardScreen(viewModel = viewModel)
                    }
                }
            }
        }

        window?.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeViewModelStoreOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
        }

        return composeView
    }

    override fun onDestroy() {
        super.onDestroy()
        CredentialsManager.setKeyboardUnlocked(false)
        unregisterScreenshotObserver()
        try {
            unregisterReceiver(wallpaperReceiver)
        } catch (_: Exception) {}
        if (::clipboardManager.isInitialized) {
            try {
                clipboardManager.removePrimaryClipChangedListener(clipboardListener)
            } catch (_: Exception) {}
        }
        voiceRecognitionHelper.destroy()
        mainHandler.removeCallbacksAndMessages(null)
        postEnterSuggestionsJob?.cancel()
        postEnterSuggestionsJob = null
        FeedbackManager.releaseSoundPool()
        if (::predictionEngine.isInitialized) {
            predictionEngine.flushPendingWrites(blocking = false)
        }
        if (::viewModel.isInitialized) {
            viewModel.clearInlineSuggestionViews()
            viewModel.clearUndoDeletedText()
            viewModel.onActionRequested = null
        }
        serviceScope.cancel()
        
        lastAppliedFloatingWindowMode = null
        mKeyboardView = null
        mComposeView?.disposeComposition()
        mComposeView = null
        window?.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(null)
            decor.setViewTreeViewModelStoreOwner(null)
            decor.setViewTreeSavedStateRegistryOwner(null)
        }
        
        if (mLifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED) &&
            mLifecycleRegistry.currentState != Lifecycle.State.DESTROYED
        ) {
            mLifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        mViewModelStore.clear()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        consecutiveInputConnectionFailures = 0
        if (!mLifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            mLifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        }
        if (!mLifecycleRegistry.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            mLifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        registerScreenshotObserver()
        FeedbackManager.onKeyboardShown(this)
        val alreadyHandledStartInputView = handledStartInputViewForCurrentShow
        handledStartInputViewForCurrentShow = false
        if (!alreadyHandledStartInputView) {
            updateShiftState()
        }
        val nowElapsed = SystemClock.elapsedRealtime()
        if (nowElapsed - lastPassiveSyncElapsedMs > 1500L) {
            lastPassiveSyncElapsedMs = nowElapsed
            syncSystemClipboard(fromListener = false)
            scheduleScreenshotCheck(delayMs = 280L)
            updateSuggestions(force = true)
        }

        val config = resources.configuration
        handleOrientationFloatingMode(config)

        val isTrueMultiWindow = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = getSystemService(WindowManager::class.java)
            val maxBounds = wm?.maximumWindowMetrics?.bounds
            val curBounds = wm?.currentWindowMetrics?.bounds
            if (maxBounds != null && curBounds != null && maxBounds.width() > 0 && maxBounds.height() > 0) {
                curBounds.width() < (maxBounds.width() * 0.85f).toInt() ||
                    curBounds.height() < (maxBounds.height() * 0.85f).toInt()
            } else {
                false
            }
        } else {
            config.screenHeightDp in 1..420 && config.orientation == Configuration.ORIENTATION_PORTRAIT
        }
        if (isTrueMultiWindow && autoFloatingInMultiWindow && !viewModel.isFloatingMode.value) {
            // Activar flotante transitoriamente sin sobreescribir la preferencia persistida de retrato
            viewModel.setFloatingMode(true)
        }

        val effectiveFloating = viewModel.isFloatingMode.value
        updateImeWindowForFloatingMode(effectiveFloating)

        val shouldReloadTrimmedClipboard = clipboardTrimmed
        if (shouldReloadTrimmedClipboard || nowElapsed - lastClipboardCleanupElapsedMs > 30_000L) {
            clipboardTrimmed = false
            lastClipboardCleanupElapsedMs = nowElapsed
            serviceScope.launch(Dispatchers.IO) {
                ClipboardHistoryManager.cleanUpExpiredItems(this@KeyboardService)
                if (shouldReloadTrimmedClipboard || viewModel.clipboardHistory.value.isEmpty()) {
                    val history = ClipboardHistoryManager.getHistory(this@KeyboardService)
                    withContext(Dispatchers.Main) {
                        viewModel.updateClipboardHistory(history)
                    }
                }
            }
        }

        val theme = viewModel.keyboardTheme.value
        val desiredNavBarColor = when {
            effectiveFloating -> Color.TRANSPARENT
            theme != null -> {
                val isGlassOrImage = theme.id == "glass" || theme.backgroundImageUri != null
                if (isGlassOrImage) Color.TRANSPARENT else theme.backgroundColor
            }
            else -> Color.TRANSPARENT
        }
        val desiredBlurRadius = if (!effectiveFloating && theme?.id == "glass") 42 else 0
        val desiredLightNavBars = theme?.let {
            val isDark = if (it.id == "glass") {
                ColorUtils.calculateLuminance(it.keyTextColor) > 0.5
            } else {
                ColorUtils.calculateLuminance(it.backgroundColor) < 0.5
            }
            !isDark
        }
        val desiredState = WindowVisualState(
            isFloating = effectiveFloating,
            navBarColor = desiredNavBarColor,
            blurRadius = desiredBlurRadius,
            isLightNavBars = desiredLightNavBars
        )
        if (lastWindowVisualState != desiredState) {
            val prevState = lastWindowVisualState
            lastWindowVisualState = desiredState
            window?.window?.let { win ->
                if (prevState == null) {
                    WindowCompat.setDecorFitsSystemWindows(win, false)
                    win.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                    win.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                    win.decorView.setBackgroundColor(Color.TRANSPARENT)
                }
                if (prevState == null || prevState.navBarColor != desiredNavBarColor) {
                    @Suppress("DEPRECATION")
                    win.navigationBarColor = desiredNavBarColor
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (prevState == null || prevState.blurRadius != desiredBlurRadius)
                ) {
                    win.setBackgroundBlurRadius(desiredBlurRadius)
                }
                if (desiredLightNavBars != null &&
                    (prevState == null || prevState.isLightNavBars != desiredLightNavBars)
                ) {
                    WindowCompat.getInsetsController(win, win.decorView).apply {
                        isAppearanceLightNavigationBars = desiredLightNavBars
                    }
                }
            }
        }
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        handledStartInputViewForCurrentShow = false
        consecutiveInputConnectionFailures = 0
        lastPassiveSyncElapsedMs = 0L
        cachedLiveGestureContext = null
        inlineSuggestionRequestId++
        unregisterScreenshotObserver()
        postEnterSuggestionsJob?.cancel()
        postEnterSuggestionsJob = null
        updateSuggestionsDebounceJob?.cancel()
        updateSuggestionsComputeJob?.cancel()
        cancelLiveGestureJob()
        cancelPendingGestureCommits()
        viewModel.cancelResizeMode()
        viewModel.flushPendingFloatingPrefs(this)
        viewModel.clearInlineSuggestionViews()
        textEditingEngine.clearAutocorrectionCache()
        voiceRecognitionHelper.stopListening()
        FeedbackManager.onKeyboardHidden()
        predictionEngine.flushPendingWrites(blocking = false)
        // Rebloquear siempre la bóveda de credenciales al ocultar el teclado, incluso si resetOnClose == false
        CredentialsManager.setKeyboardUnlocked(false)

        symbolsTypedCount = 0
        viewModel.clearInternalInputCapture()
        if (resetOnCloseEnabled) {
            mKeyboardView?.let {
                it.capsLock = false
                it.shifted = false
                it.resetState()
            }
            viewModel.setCurrentView("keyboard")
        } else {
            if (viewModel.currentView.value == "credentials") {
                viewModel.setCurrentView("keyboard")
            }
            mKeyboardView?.resetState()
        }
        mKeyboardView?.trimHiddenBitmaps()
        if (mLifecycleRegistry.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            mLifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        }
        if (mLifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            mLifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        if (finishingInput) {
            isCurrentFieldPassword = false
            viewModel.setIsPasswordField(false)
            viewModel.clearInlineSuggestionViews()
            inlineSuggestionRequestId++
        }
        viewModel.cancelResizeMode()
        viewModel.setClipboardItemWithOptions(null)
        viewModel.clearUndoDeletedText()
        deleteSwipeDeletedChunks.clear()
        isDeleteSwipeSessionActive = false
        mKeyboardView?.resetState()
        val preserveCredsSearch = viewModel.currentView.value == "credentials" && viewModel.isCredentialsSearchActive.value
        if (resetOnCloseEnabled && finishingInput && !preserveCredsSearch) {
            viewModel.setCurrentView("keyboard")
        } else if (finishingInput) {
            viewModel.clearInternalInputCapture(
                preserveCredentialsSearch = preserveCredsSearch
            )
        }
    }

    override fun onFinishInput() {
        super.onFinishInput()
        isInputSessionActive = false
        consecutiveInputConnectionFailures = 0
        inlineSuggestionRequestId++
        viewModel.clearInlineSuggestionViews()
        pendingGestureState = null
        cachedLiveGestureContext = null
        currentWordTouchPoints.clear()
        lastProcessedTextBefore = null
        updateSuggestionsDebounceJob?.cancel()
        updateSuggestionsComputeJob?.cancel()
        cancelLiveGestureJob()
        cancelPendingGestureCommits()
        voiceRecognitionHelper.stopListening()
        textEditingEngine.resetSessionState()
        mKeyboardView?.resetState()
        viewModel.clearInternalInputCapture(
            preserveCredentialsSearch = viewModel.currentView.value == "credentials" && viewModel.isCredentialsSearchActive.value
        )
    }

    override fun onUnbindInput() {
        super.onUnbindInput()
        isInputSessionActive = false
        currentFieldKey = null
        consecutiveInputConnectionFailures = 0
        inlineSuggestionRequestId++
        viewModel.clearInlineSuggestionViews()
        pendingGestureState = null
        cachedLiveGestureContext = null
        currentWordTouchPoints.clear()
        lastProcessedTextBefore = null
        updateSuggestionsDebounceJob?.cancel()
        updateSuggestionsComputeJob?.cancel()
        cancelLiveGestureJob()
        cancelPendingGestureCommits()
        voiceRecognitionHelper.stopListening()
        CredentialsManager.setKeyboardUnlocked(false)
        textEditingEngine.resetSessionState()
        mKeyboardView?.resetState()
        viewModel.clearInternalInputCapture()
        if (isInputViewShown) {
            requestHideSelf(0)
        }
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        consecutiveInputConnectionFailures = 0
        isInputSessionActive = attribute != null
        if (attribute == null) {
            currentFieldKey = null
            cachedLiveGestureContext = null
            inlineSuggestionRequestId++
            cancelLiveGestureJob()
            cancelPendingGestureCommits()
            voiceRecognitionHelper.stopListening()
            viewModel.clearInlineSuggestionViews()
            textEditingEngine.resetSessionState()
            viewModel.setHasTextSelection(false)
            viewModel.clearInternalInputCapture()
            return
        }
        viewModel.setHasTextSelection(
            attribute.initialSelStart >= 0 &&
                attribute.initialSelEnd >= 0 &&
                attribute.initialSelStart != attribute.initialSelEnd
        )
        val newFieldKey = buildFieldKey(attribute)
        val switchedField = !restarting || newFieldKey != currentFieldKey
        currentFieldKey = newFieldKey

        val isPasswordForField = isPasswordField(attribute)
        isCurrentFieldPassword = isPasswordForField
        viewModel.setIsPasswordField(isPasswordForField)
        val effectiveAction = getEffectiveImeAction(attribute)
        mKeyboardView?.setImeAction(effectiveAction)
        if (switchedField) {
            postEnterSuggestionsJob?.cancel()
            postEnterSuggestionsJob = null
            inlineSuggestionRequestId++
            viewModel.clearInlineSuggestionViews()
            viewModel.clearUndoDeletedText()
            deleteSwipeDeletedChunks.clear()
            isDeleteSwipeSessionActive = false
            pendingGestureState = null
            cachedLiveGestureContext = null
            cancelLiveGestureJob()
            cancelPendingGestureCommits()
            voiceRecognitionHelper.stopListening()
            currentWordTouchPoints.clear()
            lastProcessedTextBefore = null
            textEditingEngine.resetSessionState()
            viewModel.clearInternalInputCapture(
                preserveCredentialsSearch = CredentialsManager.isKeyboardUnlocked.value && viewModel.currentView.value == "credentials"
            )
            if (!restarting) {
                mKeyboardView?.resetState()
            }
            if (isInputViewShown) {
                updateSuggestions(force = true)
            }
        } else if (restarting) {
            pendingGestureState = null
            cachedLiveGestureContext = null
            currentWordTouchPoints.clear()
            lastProcessedTextBefore = null
            if (isInputViewShown) {
                updateSuggestions(force = true)
            }
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        consecutiveInputConnectionFailures = 0
        isInputSessionActive = info != null
        if (info == null) {
            viewModel.setHasTextSelection(false)
            return
        }
        viewModel.setHasTextSelection(
            info.initialSelStart >= 0 &&
                info.initialSelEnd >= 0 &&
                info.initialSelStart != info.initialSelEnd
        )

        val newFieldKey = buildFieldKey(info)
        val switchedField = !restarting || newFieldKey != currentFieldKey
        currentFieldKey = newFieldKey
        if (switchedField) {
            textEditingEngine.resetSessionState()
            viewModel.clearInternalInputCapture(
                preserveCredentialsSearch = CredentialsManager.isKeyboardUnlocked.value && viewModel.currentView.value == "credentials"
            )
        }

        val isPasswordForField = isPasswordField(info)
        isCurrentFieldPassword = isPasswordForField
        viewModel.setIsPasswordField(isPasswordForField)

        val effectiveAction = getEffectiveImeAction(info)
        val inputType = info.inputType
        val classMask = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val isTextClass = classMask == InputType.TYPE_CLASS_TEXT
        val isMultiLine = isTextClass &&
                (inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0) &&
                (effectiveAction == EditorInfo.IME_ACTION_NONE || effectiveAction == EditorInfo.IME_ACTION_UNSPECIFIED)

        val isPassword = isPasswordForField ||
                classMask == InputType.TYPE_CLASS_NUMBER ||
                classMask == InputType.TYPE_CLASS_PHONE ||
                classMask == InputType.TYPE_CLASS_DATETIME

        isEmailField = isTextClass && (
            variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
        )

        val isUrlOrEmail = (isTextClass && variation == InputType.TYPE_TEXT_VARIATION_URI) || isEmailField
        val noSuggestionsFlag = isTextClass && (inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0

        val noPersonalizedLearning = (info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
        autoCorrectForField = !isPassword && !isUrlOrEmail && !noSuggestionsFlag
        allowPersonalizedLearning = !isPassword && !isUrlOrEmail && !noPersonalizedLearning
        allowEmailLearning = !isPassword && !noPersonalizedLearning
        pendingGestureState = null
        cachedLiveGestureContext = null
        currentWordTouchPoints.clear()
        lastProcessedTextBefore = null

        mKeyboardView?.setImeAction(effectiveAction)
        mKeyboardView?.isMultiLine = isMultiLine

        if ((classMask == InputType.TYPE_CLASS_NUMBER) ||
            (classMask == InputType.TYPE_CLASS_PHONE)) {
            mKeyboardView?.layoutMode = KeyboardLayoutEngine.LayoutMode.PURE_NUMERIC
        } else {
            mKeyboardView?.layoutMode = KeyboardLayoutEngine.LayoutMode.ALPHA
        }

        lastPassiveSyncElapsedMs = SystemClock.elapsedRealtime()
        handledStartInputViewForCurrentShow = true
        syncSystemClipboard(fromListener = false)
        scheduleScreenshotCheck(delayMs = 280L)
        updateShiftState()
        updateSuggestions(force = true)

        if (CredentialsManager.isKeyboardUnlocked.value) {
            viewModel.setCurrentView("credentials", this)
        }

        val effectiveNumberRow = ThemeUtils.isNumberRowEffective(cachedNumberRowMode, isCurrentFieldPassword)
        val effectiveLayoutType = cachedLayoutType
        viewModel.syncPersistedLayoutType(effectiveLayoutType)
        mKeyboardView?.let { view ->
            if (view.layoutType != effectiveLayoutType || view.showNumberRow != effectiveNumberRow) {
                view.layoutType = effectiveLayoutType
                view.showNumberRow = effectiveNumberRow
            }
        }
    }

    private var lastProcessedTextBefore: String? = null
    private var lastProcessedShouldCapitalize: Boolean = false
    private var activeComputeKey: Pair<String, Boolean>? = null
    private var updateSuggestionsDebounceJob: Job? = null
    private var updateSuggestionsComputeJob: Job? = null

    private data class PendingGestureState(
        val alternatives: List<String>,
        val afterText: String
    )

    @Volatile
    private var pendingGestureState: PendingGestureState? = null

    fun updateSuggestions(force: Boolean = false, immediate: Boolean = false, knownTextBefore: String? = null) {
        if (force) {
            lastProcessedTextBefore = null
            activeComputeKey = null
            updateSuggestionsDebounceJob?.cancel()
            updateSuggestionsComputeJob?.cancel()
        } else {
            updateSuggestionsDebounceJob?.cancel()
        }

        if (immediate) {
            dispatchSuggestionsUpdateIfNeeded(force, knownTextBefore)
            return
        }

        updateSuggestionsDebounceJob = serviceScope.launch {
            delay(15.milliseconds)
            dispatchSuggestionsUpdateIfNeeded(force, knownTextBefore)
        }
    }

    private var lastInternalTextMutationUptimeMs: Long = 0L

    private fun dispatchSuggestionsUpdateIfNeeded(force: Boolean, knownTextBefore: String? = null) {
        val ic = currentInputConnection
        val textBefore = knownTextBefore ?: (ic?.getTextBeforeCursor(100, 0)?.toString() ?: "")
        val isShifted = mKeyboardView?.shifted == true
        val isMidWord = textBefore.isNotEmpty() && !textBefore.last().isWhitespace()
        val shouldCapitalize = when {
            isShifted -> true
            isMidWord -> false
            else -> (ic?.getCursorCapsMode(TextUtils.CAP_MODE_SENTENCES or TextUtils.CAP_MODE_WORDS) ?: 0) != 0
        }
        val queryKey = textBefore to shouldCapitalize

        if (!force && textBefore == lastProcessedTextBefore && shouldCapitalize == lastProcessedShouldCapitalize) {
            return
        }
        if (!force && updateSuggestionsComputeJob?.isActive == true && activeComputeKey == queryKey) {
            return
        }

        updateSuggestionsComputeJob?.cancel()
        activeComputeKey = queryKey
        if (textBefore.isEmpty()) {
            currentWordTouchPoints.clear()
        }
        val touchPointsSnapshot = if (currentWordTouchPoints.isEmpty()) emptyList() else ArrayList(currentWordTouchPoints)
        val shouldPrecomputeAutocorrect = autoCorrect && autoCorrectForField
        updateSuggestionsComputeJob = serviceScope.launch(Dispatchers.Default) {

            val history = viewModel.clipboardHistory.value
            val topHistoryItem = history.firstOrNull()
            val locale = viewModel.currentLocale.value
            val clipSuggestionPayload = if (topHistoryItem != null) {
                val isImage = topHistoryItem.isImage
                resolveClipboardSuggestionPayload(
                    topHistoryItem = topHistoryItem,
                    lastUsedOrDismissedIdentifier = lastUsedClipboardText,
                    now = System.currentTimeMillis(),
                    copiedImageLabel = if (isImage) getKeyboardString(R.string.clip_copied_image, locale) else "",
                    screenshotLabel = if (isImage) getKeyboardString(R.string.clip_screenshot, locale) else ""
                )
            } else {
                null
            }

            val hasActiveToken = textBefore.isNotEmpty() && !textBefore.last().isWhitespace()
            val rawLastToken = if (hasActiveToken) {
                var idx = textBefore.length - 1
                while (idx >= 0 && textBefore[idx] != ' ' && textBefore[idx] != '\n' && textBefore[idx] != '\t') {
                    idx--
                }
                textBefore.substring(idx + 1)
            } else ""

            val sanitizedLast = WordSanitizer.sanitizeToken(rawLastToken)
            val cleanLastWord = sanitizedLast.cleanWord

            val (prev1, prev2) = WordSanitizer.extractPreviousContext(
                textBefore,
                hasActiveCurrentToken = rawLastToken.isNotEmpty()
            )

            val localSuggestions = mutableListOf<String>()

            // 1. Atajos de texto (snippets) y calculadora rápida sobre el token activo
            val shortcutExpansion = if (rawLastToken.isNotEmpty()) {
                TextShortcutsManager.findExpansion(rawLastToken)
                    ?: cleanLastWord.takeIf { it.isNotEmpty() }?.let { TextShortcutsManager.findExpansion(it) }
            } else null

            val mathEval = when {
                rawLastToken.isNotEmpty() -> QuickMathEvaluator.evaluate(rawLastToken)
                    ?: QuickMathEvaluator.extractTrailingExpression(textBefore)
                else -> null
            }

            if (shortcutExpansion != null) {
                localSuggestions.add(shortcutExpansion)
                if (rawLastToken.isNotEmpty() && rawLastToken != shortcutExpansion) {
                    localSuggestions.add(rawLastToken)
                }
            } else if (mathEval != null) {
                val mathChip = if (mathEval.endsWithEquals) mathEval.formattedResult else "= ${mathEval.formattedResult}"
                localSuggestions.add(mathChip)
                val originalDisplay = mathEval.rawExpression.ifEmpty { rawLastToken }
                if (originalDisplay.isNotEmpty() && originalDisplay != mathChip) {
                    localSuggestions.add(originalDisplay)
                }
                val rightChip = when {
                    mathEval.formattedGrouped != null -> {
                        if (mathEval.endsWithEquals) mathEval.formattedGrouped else "= ${mathEval.formattedGrouped}"
                    }
                    originalDisplay.isNotEmpty() -> "$originalDisplay = ${mathEval.formattedResult}"
                    else -> null
                }
                if (rightChip != null && rightChip != mathChip && rightChip != originalDisplay) {
                    localSuggestions.add(rightChip)
                }
            } else if (cleanLastWord.isNotEmpty()) {
                val isImmune = WordSanitizer.isAutocorrectImmune(rawLastToken, cleanLastWord)
                val rawPredictions = predictionEngine.getSuggestions(
                    cleanLastWord,
                    previousWord = prev1,
                    prev2 = prev2,
                    touchPoints = touchPointsSnapshot,
                    limit = 15,
                    isEmailField = isEmailField
                )
                if (shouldPrecomputeAutocorrect && !isImmune) {
                    val precomputed = predictionEngine.getAutocorrectionFromCandidates(
                        typedWord = rawLastToken,
                        candidates = rawPredictions,
                        previousWord = prev1,
                        prev2 = prev2
                    )?.text
                    textEditingEngine.cacheAutocorrection(rawLastToken, prev1, prev2, precomputed)
                } else {
                    textEditingEngine.clearAutocorrectionCache()
                }
                var rawCandidates = rawPredictions.map { it.text }.distinct()

                if (shouldCapitalize) {
                    rawCandidates = rawCandidates.map { word ->
                        if (word.contains('@')) {
                            word
                        } else {
                            word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
                        }
                    }.distinct()
                }

                if (isImmune) {
                    // Para palabras o tokens inmunes (correos, palabras con números, etc.), no autocorrige.
                    // Mantiene la palabra escrita intacta en primera posición.
                    localSuggestions.add(cleanLastWord)
                    val matchingPredictions = rawCandidates.filter { it.lowercase() != cleanLastWord.lowercase() }
                    localSuggestions.addAll(matchingPredictions.take(2))
                } else {
                    if (rawCandidates.isNotEmpty()) {
                        val primaryCandidate = rawCandidates.first()

                        val fallbackCandidate = if (cleanLastWord.lowercase() != primaryCandidate.lowercase()) {
                            cleanLastWord
                        } else {
                            rawCandidates.getOrNull(1) ?: cleanLastWord
                        }

                        val alternativeCandidate = rawCandidates.find { 
                            it.lowercase() != primaryCandidate.lowercase() && it.lowercase() != fallbackCandidate.lowercase()
                        } ?: rawCandidates.getOrNull(2)

                        localSuggestions.add(primaryCandidate)
                        if (fallbackCandidate.isNotEmpty()) {
                            localSuggestions.add(fallbackCandidate)
                        }
                        if (!alternativeCandidate.isNullOrEmpty()) {
                            localSuggestions.add(alternativeCandidate)
                        }
                    } else {
                        localSuggestions.add(cleanLastWord)
                    }
                }
            } else {
                val gestureState = pendingGestureState
                if (gestureState != null && gestureState.alternatives.size > 1 && textBefore.endsWith(gestureState.afterText)) {
                    localSuggestions.addAll(gestureState.alternatives)
                } else if (textBefore.isEmpty()) {
                    if (clipSuggestionPayload != null) {
                        localSuggestions.add(clipSuggestionPayload)
                    }
                    // Si el campo está vacío y no hay portapapeles reciente, localSuggestions queda vacío
                    // para que SuggestionsBar muestre los 3 accesos directos personalizables sin sugerencias residuales.
                } else {
                    if (clipSuggestionPayload != null) {
                        localSuggestions.add(clipSuggestionPayload)
                    } else if (prev1.isNotEmpty()) {
                        val nextWordPredictions = predictionEngine.getSuggestions("", previousWord = prev1, prev2 = prev2, limit = 3).map { it.text }.distinct()
                        localSuggestions.addAll(nextWordPredictions.take(3))
                    }
                }
            }
            
            if (cleanLastWord.length >= 3) {
                val primary = localSuggestions.firstOrNull() ?: ""
                val canShowContextualEmoji = localSuggestions.size < 3 ||
                    primary.equals(cleanLastWord, ignoreCase = true) ||
                    PredictionEngine.stripAccents(primary.lowercase()) == PredictionEngine.stripAccents(cleanLastWord.lowercase())
                if (canShowContextualEmoji) {
                    if (!EmojiProvider.isLoaded.value) {
                        if (!emojiProviderPreloadTriggered) {
                            emojiProviderPreloadTriggered = true
                            serviceScope.launch(Dispatchers.IO) {
                                emojiProvider.initialize(applicationContext)
                            }
                        }
                    } else {
                        try {
                            val matchingEmojis = emojiProvider.searchContextualEmojis(
                                query = cleanLastWord,
                                locale = viewModel.currentLocale.value,
                                limit = 1,
                                stickyVariants = stickyEmojiCache
                            )
                            if (matchingEmojis.isNotEmpty()) {
                                val emojiToAdd = matchingEmojis.first()
                                if (!localSuggestions.contains(emojiToAdd)) {
                                    if (localSuggestions.size < 3) {
                                        localSuggestions.add(emojiToAdd)
                                    } else {
                                        localSuggestions[2] = emojiToAdd
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.util.Log.e("KeyboardService", "Error en emoji contextual: ${e.message}")
                        }
                    }
                }
            }

            val finalSuggestions = localSuggestions.distinct().take(3)
            withContext(Dispatchers.Main) {
                lastProcessedTextBefore = textBefore
                lastProcessedShouldCapitalize = shouldCapitalize
                if (activeComputeKey == queryKey) {
                    activeComputeKey = null
                }
                viewModel.updateSuggestions(finalSuggestions)
            }
        }
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int,
        newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        postEnterSuggestionsJob?.cancel()
        postEnterSuggestionsJob = null
        viewModel.setHasTextSelection(newSelStart >= 0 && newSelEnd >= 0 && newSelStart != newSelEnd)
        if (newSelStart == 0 && newSelEnd == 0) {
            updateShiftState()
            currentWordTouchPoints.clear()
            updateSuggestions(force = true)
            return
        }
        // Evitar tormenta de IPCs duplicados cuando la app destino simplemente hace eco
        // de nuestra propia escritura reciente (handleChar/handleDelete ya actualizaron estado y sugerencias).
        val recentlyMutatedInternally = newSelStart == newSelEnd &&
            (android.os.SystemClock.uptimeMillis() - lastInternalTextMutationUptimeMs) < 90L
        if (recentlyMutatedInternally) {
            return
        }
        textEditingEngine.breakUndoCoalescing()
        updateShiftState()
        updateSuggestions(force = false)
    }

    private var consecutiveInputConnectionFailures = 0

    private fun handleInputConnectionResult(
        operation: String,
        icPresent: Boolean,
        succeeded: Boolean
    ): Boolean {
        val editorInfo = currentInputEditorInfo
        val sessionDisconnected = !isInputSessionActive || editorInfo == null
        if (succeeded && !sessionDisconnected) {
            consecutiveInputConnectionFailures = 0
            return true
        }
        consecutiveInputConnectionFailures++
        val pkg = editorInfo?.packageName
        val hasFocus = window?.window?.decorView?.hasWindowFocus()
        Log.w(
            "KeyboardService",
            "InputConnection fallo en $operation (icPresent=$icPresent, succeeded=$succeeded, sessionActive=$isInputSessionActive, hasEditorInfo=${editorInfo != null}, pkg=$pkg, shown=$isInputViewShown, windowFocus=$hasFocus, view=${viewModel.currentView.value}, capture=${viewModel.isSearchModeActive()}, failures=$consecutiveInputConnectionFailures)"
        )
        if (isInputViewShown && (!icPresent || sessionDisconnected || consecutiveInputConnectionFailures >= 2)) {
            Log.w("KeyboardService", "Ocultando teclado huérfano tras pérdida de InputConnection ($operation)")
            consecutiveInputConnectionFailures = 0
            requestHideSelf(0)
        }
        return false
    }

    private val textEditingEngine by lazy {
        TextEditingEngine(this, predictionEngine) { block ->
            serviceScope.launch(Dispatchers.IO) { block() }
        }
    }

    fun handleChar(text: String) {
        val ic = currentInputConnection
        if (ic == null) {
            handleInputConnectionResult("handleChar", icPresent = false, succeeded = false)
            return
        }
        pendingGestureState = null
        cachedLiveGestureContext = null
        val isSeparator = text == " " || text == "\n"
        val isSingleLetter = text.length == 1 && text[0].isLetter()
        textEditingEngine.recordUndoBeforeChar(ic, text, isPasswordField = isCurrentFieldPassword)
        val succeeded = textEditingEngine.handleChar(
            text = text,
            ic = ic,
            keyboardView = mKeyboardView,
            autoCorrect = autoCorrect,
            autoCorrectForField = autoCorrectForField,
            doubleSpacePeriod = doubleSpacePeriod,
            allowPersonalizedLearning = isEffectivePersonalizedLearningAllowed(),
            allowEmailLearning = isEffectiveEmailLearningAllowed(),
            currentWordTouchPoints = currentWordTouchPoints,
            symbolsTypedCount = symbolsTypedCount,
            onSymbolsTypedCountChanged = { symbolsTypedCount = it },
            onStateUpdated = {
                lastInternalTextMutationUptimeMs = android.os.SystemClock.uptimeMillis()
                if (isSingleLetter) {
                    updateShiftStateAfterLetter()
                } else {
                    updateShiftState()
                }
                updateSuggestions(immediate = isSeparator)
            }
        )
        handleInputConnectionResult("handleChar", icPresent = true, succeeded = succeeded)
    }

    fun handleDelete() {
        val ic = currentInputConnection
        if (ic == null) {
            handleInputConnectionResult("handleDelete", icPresent = false, succeeded = false)
            return
        }
        pendingGestureState = null
        cachedLiveGestureContext = null
        textEditingEngine.recordUndoBeforeDelete(
            ic = ic,
            isPasswordField = isCurrentFieldPassword,
            knownHasSelection = viewModel.hasTextSelection.value
        )
        val succeeded = textEditingEngine.handleDelete(
            ic = ic,
            keyboardView = mKeyboardView,
            undoCorrectionOnBackspace = undoCorrectionOnBackspace,
            currentWordTouchPoints = currentWordTouchPoints,
            symbolsTypedCount = symbolsTypedCount,
            allowPersonalizedLearning = isEffectivePersonalizedLearningAllowed(),
            onDeleteFeedbackFallback = {
                FeedbackManager.triggerFeedback(this@KeyboardService, FeedbackManager.HapticType.DELETE)
            },
            onSymbolsTypedCountChanged = { symbolsTypedCount = it },
            onStateUpdated = {
                lastInternalTextMutationUptimeMs = android.os.SystemClock.uptimeMillis()
                updateShiftState()
                updateSuggestions()
            }
        )
        handleInputConnectionResult("handleDelete", icPresent = true, succeeded = succeeded)
    }

    private val deleteSwipeDeletedChunks = ArrayDeque<String>()
    private var isDeleteSwipeSessionActive: Boolean = false
    private var inlineSuggestionRequestId: Long = 0L

    @android.annotation.SuppressLint("RestrictedApi")
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        return try {
            val density = resources.displayMetrics.density
            val minHeightPx = (30 * density).toInt().coerceAtLeast(1)
            val maxHeightPx = (38 * density).toInt().coerceAtLeast(minHeightPx)
            val minWidthPx = (34 * density).toInt().coerceAtLeast(1)
            val maxWidthPx = (resources.displayMetrics.widthPixels * 0.78f).toInt().coerceAtLeast(minWidthPx)
            val hPad = (10 * density).toInt()
            val singleIconPad = (8 * density).toInt()
            val elemGap = (6 * density).toInt()
            val iconSize = (18 * density).toInt()
            val endIconSize = (16 * density).toInt()

            val theme = viewModel.keyboardTheme.value
            val isM3Dynamic = theme?.id == "m3_dynamic"
            val textColor = if (isM3Dynamic && theme.keySpecialTextColor != null) {
                theme.keySpecialTextColor
            } else {
                theme?.keyTextColor ?: Color.WHITE
            }
            val subtitleColor = ColorUtils.setAlphaComponent(textColor, 185)
            val iconTintColor = if (isM3Dynamic && theme.keySpecialTextColor != null) {
                theme.keySpecialTextColor
            } else {
                theme?.keyboardIconTint ?: textColor
            }
            val iconTint = ColorStateList.valueOf(iconTintColor)

            // Fondo transparente en la superficie remota: el contenedor del IME dibuja exactamente
            // el mismo chip (fondo, radio 18dp y borde) que las cápsulas de sugerencias/portapapeles.
            val style = InlineSuggestionUi.newStyleBuilder()
                .setLayoutDirection(resources.configuration.layoutDirection)
                .setSingleIconChipStyle(
                    ViewStyle.Builder()
                        .setBackgroundColor(Color.TRANSPARENT)
                        .setPadding(singleIconPad, 0, singleIconPad, 0)
                        .setLayoutMargin(0, 0, 0, 0)
                        .build()
                )
                .setSingleIconChipIconStyle(
                    ImageViewStyle.Builder()
                        .setMaxWidth(iconSize)
                        .setMaxHeight(iconSize)
                        .setTintList(iconTint)
                        .build()
                )
                .setChipStyle(
                    ViewStyle.Builder()
                        .setBackgroundColor(Color.TRANSPARENT)
                        .setPadding(hPad, 0, hPad, 0)
                        .setLayoutMargin(0, 0, 0, 0)
                        .build()
                )
                .setStartIconStyle(
                    ImageViewStyle.Builder()
                        .setMaxWidth(iconSize)
                        .setMaxHeight(iconSize)
                        .setLayoutMargin(0, 0, elemGap, 0)
                        .build()
                )
                .setTitleStyle(
                    TextViewStyle.Builder()
                        .setTextColor(textColor)
                        .setTextSize(14f)
                        .setTypeface("sans-serif-medium", Typeface.NORMAL)
                        .setLayoutMargin(0, 0, 0, 0)
                        .build()
                )
                .setSubtitleStyle(
                    TextViewStyle.Builder()
                        .setTextColor(subtitleColor)
                        .setTextSize(11.5f)
                        .setLayoutMargin(elemGap / 2, 0, 0, 0)
                        .build()
                )
                .setEndIconStyle(
                    ImageViewStyle.Builder()
                        .setMaxWidth(endIconSize)
                        .setMaxHeight(endIconSize)
                        .setLayoutMargin(elemGap, 0, 0, 0)
                        .build()
                )
                .build()

            val stylesBundle = UiVersions.newStylesBuilder()
                .addStyle(style)
                .build()

            val spec = InlinePresentationSpec.Builder(
                Size(minWidthPx, minHeightPx),
                Size(maxWidthPx, maxHeightPx)
            )
                .setStyle(stylesBundle)
                .build()

            InlineSuggestionsRequest.Builder(listOf(spec))
                .setMaxSuggestionCount(6)
                .setSupportedLocales(resources.configuration.locales)
                .build()
        } catch (t: Throwable) {
            Log.w("KeyboardService", "onCreateInlineSuggestionsRequest failed: ${t.message}")
            null
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        val reqId = ++inlineSuggestionRequestId
        val suggestions = response.inlineSuggestions
        if (suggestions.isEmpty()) {
            viewModel.clearInlineSuggestionViews()
            return true
        }

        val regularSuggestions = suggestions.filterNot { it.info.isPinned }.take(6)
        val pinnedSuggestion = suggestions.firstOrNull { it.info.isPinned }

        val density = resources.displayMetrics.density
        val chipHeight = (34 * density).toInt().coerceAtLeast(1)
        val regularSize = Size(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, chipHeight)
        val pinnedSize = Size(chipHeight, chipHeight)

        val inflatedRegular = arrayOfNulls<View>(regularSuggestions.size)
        var inflatedPinned: View? = null
        var remaining = regularSuggestions.size + if (pinnedSuggestion != null) 1 else 0

        fun publishProgress() {
            if (reqId != inlineSuggestionRequestId) return
            viewModel.updateInlineSuggestionViews(
                views = inflatedRegular.filterNotNull(),
                pinnedView = inflatedPinned
            )
        }

        regularSuggestions.forEachIndexed { index, inlineSuggestion ->
            try {
                inlineSuggestion.inflate(this, regularSize, mainExecutor) { contentView ->
                    if (reqId != inlineSuggestionRequestId) return@inflate
                    contentView?.isZOrderedOnTop = true
                    inflatedRegular[index] = contentView
                    remaining--
                    if (contentView != null || remaining <= 0) {
                        publishProgress()
                    }
                }
            } catch (t: Throwable) {
                Log.w("KeyboardService", "InlineSuggestion.inflate failed: ${t.message}")
                remaining--
                if (remaining <= 0) publishProgress()
            }
        }

        if (pinnedSuggestion != null) {
            try {
                pinnedSuggestion.inflate(this, pinnedSize, mainExecutor) { contentView ->
                    if (reqId != inlineSuggestionRequestId) return@inflate
                    contentView?.isZOrderedOnTop = true
                    inflatedPinned = contentView
                    remaining--
                    if (contentView != null || remaining <= 0) {
                        publishProgress()
                    }
                }
            } catch (t: Throwable) {
                Log.w("KeyboardService", "Pinned InlineSuggestion.inflate failed: ${t.message}")
                remaining--
                if (remaining <= 0) publishProgress()
            }
        }
        return true
    }

    private fun handleDeleteSwipeStart() {
        deleteSwipeDeletedChunks.clear()
        isDeleteSwipeSessionActive = true
        viewModel.clearUndoDeletedText()
        currentInputConnection?.let { ic ->
            textEditingEngine.recordUndoBeforeAtomicEdit(ic, isPasswordField = isCurrentFieldPassword)
        }
    }

    private fun handleDeleteSwipeUndoStep() {
        val ic = currentInputConnection ?: return
        if (deleteSwipeDeletedChunks.isEmpty()) return
        val lastDeleted = deleteSwipeDeletedChunks.removeLast()
        if (lastDeleted.isEmpty()) return
        val committed = try {
            ic.commitText(lastDeleted, 1)
        } catch (_: Throwable) {
            false
        }
        if (committed) {
            if (mKeyboardView != null) {
                mKeyboardView?.triggerVibration(FeedbackManager.HapticType.TICK)
            } else {
                FeedbackManager.triggerFeedback(this, FeedbackManager.HapticType.TICK)
            }
            lastInternalTextMutationUptimeMs = android.os.SystemClock.uptimeMillis()
            updateShiftState()
            updateSuggestions(force = true)
            refreshHasTextSelectionFromIc(ic)
        } else {
            deleteSwipeDeletedChunks.addLast(lastDeleted)
        }
    }

    private fun handleDeleteSwipeEnd() {
        isDeleteSwipeSessionActive = false
        if (deleteSwipeDeletedChunks.isNotEmpty()) {
            val restored = buildString {
                for (i in deleteSwipeDeletedChunks.lastIndex downTo 0) {
                    append(deleteSwipeDeletedChunks[i])
                }
            }
            deleteSwipeDeletedChunks.clear()
            if (restored.isNotEmpty()) {
                viewModel.setUndoDeletedText(restored)
            }
        }
    }

    private fun handleRestoreDeletedText(text: String) {
        val ic = currentInputConnection ?: return
        if (text.isEmpty()) return
        textEditingEngine.recordUndoBeforeAtomicEdit(ic, isPasswordField = isCurrentFieldPassword)
        val committed = try {
            ic.commitText(text, 1)
        } catch (_: Throwable) {
            false
        }
        if (committed) {
            lastInternalTextMutationUptimeMs = android.os.SystemClock.uptimeMillis()
            updateShiftState()
            updateSuggestions(force = true)
            refreshHasTextSelectionFromIc(ic)
        }
    }

    private fun refreshHasTextSelectionFromIc(ic: android.view.inputmethod.InputConnection?) {
        if (ic == null) {
            viewModel.setHasTextSelection(false)
            return
        }
        val hasSel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val surrounding = ic.getSurroundingText(0, 0, 0)
                if (surrounding != null) {
                    surrounding.selectionStart != surrounding.selectionEnd
                } else {
                    !ic.getSelectedText(0).isNullOrEmpty()
                }
            } catch (_: Throwable) {
                try { !ic.getSelectedText(0).isNullOrEmpty() } catch (_: Throwable) { false }
            }
        } else {
            try { !ic.getSelectedText(0).isNullOrEmpty() } catch (_: Throwable) { false }
        }
        viewModel.setHasTextSelection(hasSel)
    }

    private fun handleTextEditCommand(command: com.example.mantiskeyboard.viewmodel.TextEditCommand) {
        val ic = currentInputConnection ?: return
        pendingGestureState = null
        cachedLiveGestureContext = null
        when (command) {
            is com.example.mantiskeyboard.viewmodel.TextEditCommand.MoveCursor -> {
                textEditingEngine.breakUndoCoalescing()
                val moved = textEditingEngine.moveCursorDirection(ic, command.dx, command.dy, command.extendSelection)
                if (moved) {
                    FeedbackManager.triggerFeedback(this@KeyboardService, FeedbackManager.HapticType.TICK)
                    updateShiftState()
                    updateSuggestions()
                    refreshHasTextSelectionFromIc(ic)
                }
            }
            is com.example.mantiskeyboard.viewmodel.TextEditCommand.MoveLineEdge -> {
                textEditingEngine.breakUndoCoalescing()
                textEditingEngine.moveCursorLineEdge(ic, command.toEnd, command.extendSelection)
                updateShiftState()
                updateSuggestions()
                refreshHasTextSelectionFromIc(ic)
            }
            com.example.mantiskeyboard.viewmodel.TextEditCommand.SelectAll -> {
                textEditingEngine.breakUndoCoalescing()
                textEditingEngine.performContextAction(ic, android.R.id.selectAll)
                refreshHasTextSelectionFromIc(ic)
            }
            com.example.mantiskeyboard.viewmodel.TextEditCommand.Copy -> {
                textEditingEngine.performContextAction(ic, android.R.id.copy)
                refreshHasTextSelectionFromIc(ic)
            }
            com.example.mantiskeyboard.viewmodel.TextEditCommand.Cut -> {
                viewModel.clearUndoDeletedText()
                textEditingEngine.recordUndoBeforeAtomicEdit(ic, isPasswordField = isCurrentFieldPassword)
                textEditingEngine.performContextAction(ic, android.R.id.cut)
                lastInternalTextMutationUptimeMs = android.os.SystemClock.uptimeMillis()
                updateShiftState()
                updateSuggestions(force = true)
                refreshHasTextSelectionFromIc(ic)
            }
            com.example.mantiskeyboard.viewmodel.TextEditCommand.Paste -> {
                viewModel.clearUndoDeletedText()
                textEditingEngine.recordUndoBeforeAtomicEdit(ic, isPasswordField = isCurrentFieldPassword)
                textEditingEngine.performContextAction(ic, android.R.id.paste)
                lastInternalTextMutationUptimeMs = android.os.SystemClock.uptimeMillis()
                updateShiftState()
                updateSuggestions(force = true)
                refreshHasTextSelectionFromIc(ic)
            }
            com.example.mantiskeyboard.viewmodel.TextEditCommand.Undo -> {
                viewModel.clearUndoDeletedText()
                textEditingEngine.performUndo(ic)
                lastInternalTextMutationUptimeMs = android.os.SystemClock.uptimeMillis()
                updateShiftState()
                updateSuggestions(force = true)
                refreshHasTextSelectionFromIc(ic)
            }
            com.example.mantiskeyboard.viewmodel.TextEditCommand.Redo -> {
                viewModel.clearUndoDeletedText()
                textEditingEngine.performRedo(ic)
                lastInternalTextMutationUptimeMs = android.os.SystemClock.uptimeMillis()
                updateShiftState()
                updateSuggestions(force = true)
                refreshHasTextSelectionFromIc(ic)
            }
            com.example.mantiskeyboard.viewmodel.TextEditCommand.DeleteBackward -> {
                viewModel.clearUndoDeletedText()
                handleDelete()
            }
        }
    }

    fun handleDeleteWord() {
        val ic = currentInputConnection
        if (ic == null) {
            handleInputConnectionResult("handleDeleteWord", icPresent = false, succeeded = false)
            return
        }
        pendingGestureState = null
        cachedLiveGestureContext = null
        if (!isDeleteSwipeSessionActive) {
            textEditingEngine.recordUndoBeforeAtomicEdit(ic, isPasswordField = isCurrentFieldPassword)
        }
        val (succeeded, deletedText) = textEditingEngine.handleDeleteWordReturningDeleted(
            ic = ic,
            keyboardView = mKeyboardView,
            currentWordTouchPoints = currentWordTouchPoints,
            onDeleteFeedbackFallback = {
                FeedbackManager.triggerFeedback(this@KeyboardService, FeedbackManager.HapticType.DELETE)
            },
            onStateUpdated = {
                lastInternalTextMutationUptimeMs = android.os.SystemClock.uptimeMillis()
                updateShiftState()
                updateSuggestions()
            }
        )
        if (succeeded && isDeleteSwipeSessionActive && !deletedText.isNullOrEmpty()) {
            deleteSwipeDeletedChunks.addLast(deletedText)
        }
        handleInputConnectionResult("handleDeleteWord", icPresent = true, succeeded = succeeded)
        if (succeeded) {
            refreshHasTextSelectionFromIc(ic)
        }
    }

    fun replaceLastWord(newWord: String, isLiteralFallback: Boolean = false) {
        val ic = currentInputConnection
        if (ic == null) {
            handleInputConnectionResult("replaceLastWord", icPresent = false, succeeded = false)
            return
        }
        pendingGestureState = null
        cachedLiveGestureContext = null
        val previousSwiped = textEditingEngine.lastSwipedWord
        val latestClip = viewModel.clipboardHistory.value.firstOrNull()?.text ?: ""
        if (newWord.trim() == latestClip.trim()) {
            lastUsedClipboardText = latestClip
        }
        if (currentWordTouchPoints.isNotEmpty()) {
            val touchSnapshot = ArrayList(currentWordTouchPoints)
            currentWordTouchPoints.clear()
            serviceScope.launch(Dispatchers.IO) {
                predictionEngine.registerConfirmedWordTouch(touchSnapshot, newWord.trim())
            }
        }
        val preBefore = ic.getTextBeforeCursor(80, 0)?.toString() ?: ""
        val rawBeforeToken = if (preBefore.isNotEmpty() && !preBefore.last().isWhitespace()) {
            preBefore.split(" ", "\n", "\t").lastOrNull() ?: ""
        } else ""
        val activeMathEval = if (rawBeforeToken.isNotEmpty()) {
            QuickMathEvaluator.evaluate(rawBeforeToken)
                ?: QuickMathEvaluator.extractTrailingExpression(preBefore)
        } else null

        val trimmedInput = newWord.trim()
        val isPrefixedMathChip = trimmedInput.startsWith("= ") &&
            trimmedInput.removePrefix("= ").trim().let { candidate ->
                candidate.isNotEmpty() && candidate.all {
                    it.isDigit() || it == '.' || it == ',' || it == '-' || it == 'e' || it == 'E' || it == '+'
                }
            }
        val isMathChip = isPrefixedMathChip || (activeMathEval != null && (
            trimmedInput == activeMathEval.formattedResult ||
                trimmedInput == activeMathEval.formattedGrouped ||
                trimmedInput == "${activeMathEval.rawExpression} = ${activeMathEval.formattedResult}"
            ))
        val effectiveNewWord = if (isPrefixedMathChip) {
            val numeric = trimmedInput.removePrefix("= ").trim()
            if (newWord.endsWith(" ")) "$numeric " else numeric
        } else {
            newWord
        }
        val isMultiWordSnippet = trimmedInput.contains(' ') && !isMathChip

        val isReplacingShortcutOrMath = isMathChip ||
            (rawBeforeToken.isNotEmpty() && TextShortcutsManager.hasTrigger(rawBeforeToken)) ||
            activeMathEval != null

        textEditingEngine.recordUndoBeforeAtomicEdit(ic, isPasswordField = isCurrentFieldPassword)
        val succeeded = if (isMathChip && activeMathEval != null && activeMathEval.rawSpanLength > rawBeforeToken.length) {
            ic.beginBatchEdit()
            val deleted = ic.deleteSurroundingText(activeMathEval.rawSpanLength, 0)
            val committed = if (deleted) ic.commitText(effectiveNewWord, 1) else false
            ic.endBatchEdit()
            deleted && committed
        } else {
            textEditingEngine.replaceLastWord(
                newWord = effectiveNewWord,
                ic = ic,
                preserveEdgePunctuation = !isReplacingShortcutOrMath
            )
        }
        if (!handleInputConnectionResult("replaceLastWord", icPresent = true, succeeded = succeeded)) {
            return
        }
        val cleanWord = WordSanitizer.sanitizeToken(effectiveNewWord.trim()).cleanWord
        val textBefore = ic.getTextBeforeCursor(80, 0)?.toString() ?: ""
        val (prev1, prev2) = WordSanitizer.extractPreviousContext(textBefore, hasActiveCurrentToken = true)
        if (previousSwiped != null && cleanWord.isNotEmpty() && previousSwiped.lowercase() != cleanWord.lowercase() && isEffectivePersonalizedLearningAllowed()) {
            serviceScope.launch(Dispatchers.IO) {
                predictionEngine.unlearnCorrection(previousSwiped, prev1, prev2)
            }
        }
        if (cleanWord.isNotEmpty() && !isMathChip && !isMultiWordSnippet) {
            learnFromInputSafely(cleanWord, prev1, prev2, boostImmediate = isLiteralFallback)
        }
        lastInternalTextMutationUptimeMs = SystemClock.uptimeMillis()
        updateShiftState()
        updateSuggestions(force = true, knownTextBefore = textBefore)
    }

    fun getEffectiveImeAction(info: EditorInfo?): Int {
        return textEditingEngine.getEffectiveImeAction(info)
    }

    fun handleEnter() {
        val ic = currentInputConnection
        val ei = currentInputEditorInfo
        if (ic == null || ei == null) {
            handleInputConnectionResult("handleEnter", icPresent = ic != null, succeeded = false)
            return
        }
        pendingGestureState = null
        cachedLiveGestureContext = null
        val action = getEffectiveImeAction(ei)
        val isEditorAction = action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED
        if (!isEditorAction) {
            textEditingEngine.recordUndoBeforeAtomicEdit(ic, isPasswordField = isCurrentFieldPassword)
        }

        val succeeded = textEditingEngine.handleEnter(
            ic = ic,
            editorInfo = ei,
            allowPersonalizedLearning = isEffectivePersonalizedLearningAllowed(),
            allowEmailLearning = isEffectiveEmailLearningAllowed(),
            autoCorrect = autoCorrect,
            autoCorrectForField = autoCorrectForField,
            currentWordTouchPoints = currentWordTouchPoints,
            onStateUpdated = {
                lastInternalTextMutationUptimeMs = SystemClock.uptimeMillis()
                updateShiftState()
                if (isEditorAction) {
                    currentWordTouchPoints.clear()
                    lastProcessedTextBefore = null
                    viewModel.updateSuggestions(emptyList())
                    postEnterSuggestionsJob?.cancel()
                    postEnterSuggestionsJob = serviceScope.launch {
                        delay(120.milliseconds)
                        updateSuggestions(force = true)
                    }
                } else {
                    updateSuggestions()
                }
            }
        )
        handleInputConnectionResult("handleEnter", icPresent = true, succeeded = succeeded)
    }

    fun isLearnedWord(word: String): Boolean = predictionEngine.isLearnedWord(word)

    @Volatile
    private var cachedGestureLayoutGen: Long = -1L
    @Volatile
    private var cachedGestureKeysIdentity: Int = 0
    @Volatile
    private var cachedGestureCharPoints: List<PredictionEngine.CharPoint> = emptyList()

    private fun resolveGestureCharPoints(
        keys: List<KeyboardLayoutEngine.Key>,
        layoutGeneration: Long
    ): List<PredictionEngine.CharPoint> {
        val keysIdentity = System.identityHashCode(keys)
        if (layoutGeneration > 0L &&
            layoutGeneration == cachedGestureLayoutGen &&
            keysIdentity == cachedGestureKeysIdentity &&
            cachedGestureCharPoints.isNotEmpty()
        ) {
            return cachedGestureCharPoints
        }
        val computed = keys
            .filter { it.type == KeyboardLayoutEngine.KeyType.CHAR && it.value.length == 1 && it.value[0].isLetter() }
            .map { PredictionEngine.CharPoint(it.value[0], it.cx, it.cy) }
        if (layoutGeneration > 0L) {
            cachedGestureCharPoints = computed
            cachedGestureLayoutGen = layoutGeneration
            cachedGestureKeysIdentity = keysIdentity
        }
        return computed
    }

    private fun cancelLiveGestureJob() {
        synchronized(liveGestureLock) {
            liveGestureSessionId++
            pendingLiveGestureRequest = null
            isLiveGestureWorkerActive = false
        }
        liveGestureJob?.cancel()
        liveGestureJob = null
    }

    fun handleLiveGesture(
        points: List<PointF>,
        keys: List<KeyboardLayoutEngine.Key>,
        timestamps: List<Long> = emptyList(),
        layoutGeneration: Long = -1L
    ) {
        if (points.size < 2) return

        val (prev1, prev2) = cachedLiveGestureContext ?: run {
            val beforeNow = currentInputConnection?.getTextBeforeCursor(80, 0)?.toString() ?: ""
            WordSanitizer.extractPreviousContext(beforeNow, hasActiveCurrentToken = false).also {
                cachedLiveGestureContext = it
            }
        }
        val charPoints = resolveGestureCharPoints(keys, layoutGeneration)

        val shouldStartWorker: Boolean
        synchronized(liveGestureLock) {
            pendingLiveGestureRequest = LiveGestureRequest(
                points = points,
                charPoints = charPoints,
                timestamps = timestamps,
                prev1 = prev1,
                prev2 = prev2,
                sessionId = liveGestureSessionId
            )
            if (isLiveGestureWorkerActive && liveGestureJob?.isActive == true) {
                shouldStartWorker = false
            } else {
                isLiveGestureWorkerActive = true
                shouldStartWorker = true
            }
        }
        if (!shouldStartWorker) return

        liveGestureJob = serviceScope.launch(Dispatchers.IO) {
            try {
                while (isActive) {
                    val req = synchronized(liveGestureLock) {
                        val next = pendingLiveGestureRequest
                        pendingLiveGestureRequest = null
                        if (next == null || next.sessionId != liveGestureSessionId) {
                            isLiveGestureWorkerActive = false
                            null
                        } else {
                            next
                        }
                    } ?: break

                    val suggestions = predictionEngine.getGestureSuggestions(
                        points = req.points,
                        keyMap = req.charPoints,
                        limit = 4,
                        previousWord = req.prev1,
                        prev2 = req.prev2,
                        timestamps = req.timestamps,
                        livePreview = true
                    )

                    if (!isActive) break
                    val stillValid = synchronized(liveGestureLock) { req.sessionId == liveGestureSessionId }
                    if (!stillValid) break

                    withContext(Dispatchers.Main) {
                        val activeForUi = synchronized(liveGestureLock) { req.sessionId == liveGestureSessionId }
                        if (activeForUi && mKeyboardView?.isGestureInProgress == true) {
                            val top = suggestions.firstOrNull()
                            if (top != null && top.confidence >= 0.06f) {
                                mKeyboardView?.livePredictedWord = top.text
                                val isCaps = mKeyboardView?.capsLock == true
                                val isShifted = mKeyboardView?.shifted == true
                                viewModel.updateSuggestions(
                                    suggestions.map { applyGestureCasing(it.text, isCaps, isShifted) }
                                )
                            } else {
                                mKeyboardView?.livePredictedWord = ""
                            }
                        }
                    }
                }
            } finally {
                synchronized(liveGestureLock) {
                    if (pendingLiveGestureRequest == null) {
                        isLiveGestureWorkerActive = false
                    }
                }
            }
        }
    }

    private fun applyGestureCasing(word: String, capsLock: Boolean, shifted: Boolean): String {
        return when {
            capsLock -> word.uppercase(Locale.getDefault())
            shifted -> word.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
            }
            else -> word
        }
    }

    fun handleGesture(
        points: List<PointF>,
        keys: List<KeyboardLayoutEngine.Key>,
        timestamps: List<Long> = emptyList(),
        layoutGeneration: Long = -1L
    ) {
        if (points.size < 2) return

        cachedLiveGestureContext = null
        val beforeSnapshot = currentInputConnection?.getTextBeforeCursor(80, 0)?.toString() ?: ""
        val (prev1Context, prev2Context) = WordSanitizer.extractPreviousContext(beforeSnapshot, hasActiveCurrentToken = false)
        val charPoints = resolveGestureCharPoints(keys, layoutGeneration)

        val isCapsAtGesture = mKeyboardView?.capsLock == true
        val isShiftAtGesture = mKeyboardView?.shifted == true
        cancelLiveGestureJob()
        mKeyboardView?.livePredictedWord = ""
        val capturedEpoch = gestureSessionEpoch
        val previousCommit = commitGestureJob
        val newCommitJob = serviceScope.launch(Dispatchers.IO) {
            val suggestions = predictionEngine.getGestureSuggestions(
                points = points,
                keyMap = charPoints,
                limit = 5,
                previousWord = prev1Context,
                prev2 = prev2Context,
                timestamps = timestamps
            )

            // Serializar commits de gestos rápidos consecutivos para preservar orden exacto
            previousCommit?.join()
            if (!isActive || capturedEpoch != gestureSessionEpoch) return@launch

            withContext(Dispatchers.Main) {
                if (!isActive || capturedEpoch != gestureSessionEpoch || isCurrentFieldPassword) return@withContext
                if (suggestions.isNotEmpty()) {
                    val best = suggestions.first()
                    val textToCommit = applyGestureCasing(best.text, isCapsAtGesture, isShiftAtGesture)

                    if (best.confidence >= 0.08f) {
                        val ic = currentInputConnection
                        if (ic == null) {
                            handleInputConnectionResult("handleGesture", icPresent = false, succeeded = false)
                            return@withContext
                        }
                        val textBeforeCommit = ic.getTextBeforeCursor(40, 0)?.toString() ?: ""
                        val lastCh = textBeforeCommit.lastOrNull()
                        val isClosingQuote = (lastCh == '"' || lastCh == '\'') &&
                            textBeforeCommit.length >= 2 &&
                            !textBeforeCommit[textBeforeCommit.length - 2].isWhitespace()
                        val needsLeadingSpace = lastCh != null && !lastCh.isWhitespace() &&
                            (lastCh.isLetterOrDigit() || isClosingQuote ||
                                lastCh in setOf('.', ',', '!', '?', ';', ':', ')', ']', '}'))
                        val commitPayload = if (needsLeadingSpace) " $textToCommit " else "$textToCommit "
                        textEditingEngine.recordUndoBeforeAtomicEdit(ic, isPasswordField = isCurrentFieldPassword)

                        val committed = try {
                            ic.commitText(commitPayload, 1)
                        } catch (t: Throwable) {
                            Log.w("KeyboardService", "handleGesture commitText failed", t)
                            false
                        }
                        if (!handleInputConnectionResult("handleGesture", icPresent = true, succeeded = committed)) {
                            return@withContext
                        }
                        textEditingEngine.lastSwipedWord = textToCommit

                        val altList = suggestions.map { cand ->
                            applyGestureCasing(cand.text, isCapsAtGesture, isShiftAtGesture)
                        }.distinct().take(3)

                        val textBefore = ic.getTextBeforeCursor(80, 0)?.toString() ?: ""
                        pendingGestureState = if (altList.size > 1) {
                            PendingGestureState(altList, textBefore)
                        } else {
                            null
                        }
                        learnFromInputSafely(textToCommit, prev1Context, prev2Context)
                        cachedLiveGestureContext = null
                        currentWordTouchPoints.clear()

                        if (mKeyboardView?.shifted == true && mKeyboardView?.capsLock == false) {
                            mKeyboardView?.shifted = false
                        }
                        lastInternalTextMutationUptimeMs = SystemClock.uptimeMillis()
                        updateShiftState()
                        updateSuggestions(force = true, knownTextBefore = textBefore)
                    }
                }
            }
        }
        commitGestureJob = newCommitJob
        activeGestureCommitJobs.addLast(newCommitJob)
        newCommitJob.invokeOnCompletion {
            serviceScope.launch(Dispatchers.Main.immediate) {
                activeGestureCommitJobs.remove(newCommitJob)
                if (commitGestureJob === newCommitJob) {
                    commitGestureJob = null
                }
            }
        }
    }

    fun moveCursor(direction: Int) {
        if (viewModel.isClipboardEditActive) {
            viewModel.moveClipboardEditCursor(direction)
            return
        }
        val ic = currentInputConnection
        if (ic == null) {
            handleInputConnectionResult("moveCursor", icPresent = false, succeeded = false)
            return
        }
        pendingGestureState = null
        currentWordTouchPoints.clear()
        // Evitar enviar DPAD_LEFT/RIGHT en los extremos del texto para no desplazar el foco D-pad fuera del campo.
        // En Android 12+ usamos getSurroundingText(1, 1, 0) para resolver selección y borde en un único IPC.
        var checkedViaSurrounding = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val surrounding = try { ic.getSurroundingText(1, 1, 0) } catch (_: Throwable) { null }
            if (surrounding != null) {
                checkedViaSurrounding = true
                val text = surrounding.text
                val selStart = minOf(surrounding.selectionStart, surrounding.selectionEnd).coerceIn(0, text.length)
                val selEnd = maxOf(surrounding.selectionStart, surrounding.selectionEnd).coerceIn(selStart, text.length)
                val hasSelection = selEnd > selStart
                if (!hasSelection) {
                    if (direction < 0 && selStart == 0) return
                    if (direction > 0 && selEnd >= text.length) return
                }
            }
        }
        if (!checkedViaSurrounding) {
            val hasSelection = try { !ic.getSelectedText(0).isNullOrEmpty() } catch (_: Throwable) { false }
            if (!hasSelection) {
                if (direction < 0) {
                    val before = try { ic.getTextBeforeCursor(1, 0) } catch (_: Throwable) { null }
                    if (before != null && before.isEmpty()) return
                } else if (direction > 0) {
                    val after = try { ic.getTextAfterCursor(1, 0) } catch (_: Throwable) { null }
                    if (after != null && after.isEmpty()) return
                }
            }
        }
        val keyCode = if (direction > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        val sent = TextEditingEngine.sendSoftDownUpKeyEvents(ic, keyCode)
        if (!sent && (!isInputSessionActive || currentInputEditorInfo == null)) {
            handleInputConnectionResult("moveCursor", icPresent = true, succeeded = false)
        }
    }

    fun dismissClipboardSuggestion(item: ClipboardItem) {
        val itemIdentifier = if (item.isImage) item.imageUri else item.text.trim()
        if (itemIdentifier.isNullOrEmpty()) return
        pendingGestureState = null
        lastUsedClipboardText = itemIdentifier
        currentWordTouchPoints.clear()
        updateSuggestions(force = true, immediate = true)
    }

    fun useClipboardItem(item: ClipboardItem) {
        pendingGestureState = null
        cachedLiveGestureContext = null
        if (item.isImage) {
            commitImageContent(item)
        } else {
            val itemIdentifier = if (item.isImage) item.imageUri else item.text.trim()
            lastUsedClipboardText = itemIdentifier
            val ic = currentInputConnection
            if (ic == null) {
                handleInputConnectionResult("useClipboardItem", icPresent = false, succeeded = false)
                return
            }
            textEditingEngine.recordUndoBeforeAtomicEdit(ic, isPasswordField = isCurrentFieldPassword)
            val committed = try {
                ic.commitText(item.text, 1)
            } catch (t: Throwable) {
                Log.w("KeyboardService", "useClipboardItem commitText failed", t)
                false
            }
            if (!handleInputConnectionResult("useClipboardItem", icPresent = true, succeeded = committed)) {
                return
            }
            lastInternalTextMutationUptimeMs = SystemClock.uptimeMillis()
            currentWordTouchPoints.clear()
            updateShiftState()
            lastProcessedTextBefore = null
            updateSuggestions()
        }
    }

    fun commitImageContent(item: ClipboardItem) {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo ?: return
        val imageUriString = item.imageUri ?: return
        val mimeType = item.mimeType ?: "image/png"

        try {
            val imageUri = imageUriString.toUri()
            val editorMimeTypes = EditorInfoCompat.getContentMimeTypes(info)
            val isSupported = editorMimeTypes.any { editorMime ->
                ClipDescription.compareMimeTypes(mimeType, editorMime) ||
                    ClipDescription.compareMimeTypes(editorMime, mimeType) ||
                    editorMime == "*/*" ||
                    editorMime.equals("image/*", ignoreCase = true)
            }

            if (!info.packageName.isNullOrBlank()) {
                try {
                    grantUriPermission(info.packageName, imageUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {}
            }

            val inputContentInfo = InputContentInfoCompat(
                imageUri,
                ClipDescription(item.text.ifBlank { "Clipboard Image" }, arrayOf(mimeType)),
                null
            )
            val flags = InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION

            if (isSupported || editorMimeTypes.isEmpty()) {
                val committed = InputConnectionCompat.commitContent(ic, info, inputContentInfo, flags, null)
                if (committed) {
                    lastUsedClipboardText = item.imageUri
                    updateSuggestions(force = true)
                    return
                }
            }

            val clipData = ClipData.newUri(contentResolver, "Clipboard Image", imageUri)
            isSettingInternalClip = true
            internalClipSetTimestamp = SystemClock.uptimeMillis()
            @Suppress("UsePropertyAccessSyntax")
            clipboardManager.setPrimaryClip(clipData)
            lastUsedClipboardText = item.imageUri
            updateSuggestions(force = true)
            Toast.makeText(this, getString(R.string.toast_image_copied_use_paste), Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, getString(R.string.toast_image_insert_failed), Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateShiftStateAfterLetter() {
        val ei = currentInputEditorInfo ?: return
        if (!autoCapitalize) return
        val view = mKeyboardView ?: return
        if (view.layoutMode != KeyboardLayoutEngine.LayoutMode.ALPHA || view.capsLock) return
        val inputType = ei.inputType
        val isAllCapsField = (inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT &&
            (inputType and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0
        if (isAllCapsField) {
            if (!view.shifted) view.shifted = true
        } else if (view.shifted) {
            view.shifted = false
        }
    }

    fun updateShiftState() {
        val ic = currentInputConnection ?: return
        val ei = currentInputEditorInfo ?: return
        if (!autoCapitalize) return

        val view = mKeyboardView ?: return
        if (view.layoutMode != KeyboardLayoutEngine.LayoutMode.ALPHA) return

        var reqModes = 0
        val inputType = ei.inputType
        if ((inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT) {
            if ((inputType and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0) reqModes = reqModes or TextUtils.CAP_MODE_CHARACTERS
            if ((inputType and InputType.TYPE_TEXT_FLAG_CAP_WORDS) != 0) reqModes = reqModes or TextUtils.CAP_MODE_WORDS
            if ((inputType and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0) reqModes = reqModes or TextUtils.CAP_MODE_SENTENCES

            if (reqModes == 0) reqModes = TextUtils.CAP_MODE_SENTENCES
        }

        if (reqModes != 0) {
            val caps = ic.getCursorCapsMode(reqModes) != 0
            if (view.shifted != caps && !view.capsLock) {
                view.shifted = caps
            }
        } else {
            if (view.shifted && !view.capsLock) {
                view.shifted = false
            }
        }
    }

    fun clearSystemClipboardIfMatches(item: ClipboardItem) {
        try {
            if (!::clipboardManager.isInitialized || !clipboardManager.hasPrimaryClip()) return
            val clip = clipboardManager.primaryClip ?: return
            if (clip.itemCount == 0) return
            val clipItem = clip.getItemAt(0)
            val clipText = clipItem.text?.toString()?.trim()
            val clipUri = clipItem.uri?.toString()

            val textMatches = item.text.isNotBlank() && clipText == item.text.trim()
            val uriMatches = !item.imageUri.isNullOrEmpty() && (clipUri == item.imageUri || clipText == item.imageUri)

            if (textMatches || uriMatches) {
                isSettingInternalClip = true
                internalClipSetTimestamp = SystemClock.uptimeMillis()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    clipboardManager.clearPrimaryClip()
                } else {
                    @Suppress("UsePropertyAccessSyntax")
                    clipboardManager.setPrimaryClip(ClipData.newPlainText("", ""))
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun updateClipboardItem(oldItem: ClipboardItem, newText: String) {
        serviceScope.launch(Dispatchers.IO) {
            ClipboardHistoryManager.updateItem(this@KeyboardService, oldItem, newText)
            try {
                if (::clipboardManager.isInitialized) {
                    clipboardSyncLock.withLock {
                        lastImportedTextClipSignature = "#${newText.trim()}"
                        lastImportedTextClipTimestamp = System.currentTimeMillis()
                    }
                    withContext(Dispatchers.Main) {
                        isSettingInternalClip = true
                        internalClipSetTimestamp = SystemClock.uptimeMillis()
                        clipboardManager.setPrimaryClip(ClipData.newPlainText("Copied", newText))
                    }
                }
            } catch (_: Exception) {}
            if (lastUsedClipboardText?.trim() == oldItem.text.trim()) {
                lastUsedClipboardText = null
            }
            refreshClipboardHistory(triggerSuggestionsUpdate = true)
        }
    }

    fun deleteClipboardItem(item: ClipboardItem) {
        serviceScope.launch(Dispatchers.IO) {
            clearSystemClipboardIfMatches(item)
            ClipboardHistoryManager.deleteItem(this@KeyboardService, item)
            val itemIdentifier = item.imageUri ?: item.text.trim()
            if (lastUsedClipboardText == itemIdentifier) {
                lastUsedClipboardText = null
            }
            refreshClipboardHistory(triggerSuggestionsUpdate = true)
        }
    }

    fun refreshClipboardHistory(triggerSuggestionsUpdate: Boolean = true) {
        serviceScope.launch(Dispatchers.IO) {
            ClipboardHistoryManager.cleanUpExpiredItems(this@KeyboardService)
            val history = ClipboardHistoryManager.getHistory(this@KeyboardService)
            withContext(Dispatchers.Main) {
                clipboardTrimmed = false
                viewModel.updateClipboardHistory(history)
                if (triggerSuggestionsUpdate) {
                    updateSuggestions(force = true)
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            mKeyboardView?.clearCaches()
            ClipboardThumbnailCache.clear()
            FeedbackManager.onKeyboardHidden()
        }
        if (level >= TRIM_MEMORY_BACKGROUND) {
            textEditingEngine.clearUndoHistory()
            textEditingEngine.clearAutocorrectionCache()
            FeedbackManager.releaseSoundPool()
            if (::predictionEngine.isInitialized) {
                predictionEngine.clearCaches()
            }
            if (::viewModel.isInitialized) {
                clipboardTrimmed = true
                viewModel.updateSuggestions(emptyList())
                viewModel.updateClipboardHistory(emptyList())
            }
        }
    }

    private val stickyEmojiCache = ConcurrentHashMap<String, String>()

    fun saveStickyVariant(canonicalEmoji: String, variant: String) {
        stickyEmojiCache[canonicalEmoji] = variant
        viewModel.setStickyEmojiVariant(canonicalEmoji, variant)
        if (isInputViewShown) {
            updateSuggestions(force = true)
        }
        serviceScope.launch(Dispatchers.IO) {
            ThemeUtils.ensureTransientDataMigrated(this@KeyboardService)
            ThemeUtils.getTransientDataStore(this@KeyboardService).edit { prefs ->
                prefs[stringPreferencesKey("sticky_emoji_$canonicalEmoji")] = variant
            }
        }
    }

    override val viewModelStore: ViewModelStore get() = mViewModelStore
    override val savedStateRegistry: SavedStateRegistry get() = mSavedStateRegistryController.savedStateRegistry
    override val lifecycle: Lifecycle = mLifecycleRegistry
}
