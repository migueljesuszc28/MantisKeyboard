package com.example.mantiskeyboard.data.repository

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import androidx.core.graphics.ColorUtils
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.core.graphics.scale
import androidx.core.graphics.toColorInt
import androidx.core.net.toUri
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.example.mantiskeyboard.ui.component.GlassEffectConfig
import com.example.mantiskeyboard.ui.component.GlassStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import androidx.palette.graphics.Palette
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

@Serializable
data class KeyboardTheme(
    val id: String = "default",
    val name: String = "Default",
    val backgroundColor: Int = Color.WHITE,
    val keyBackgroundColor: Int = Color.WHITE,
    val keyBackgroundPressedColor: Int = Color.LTGRAY,
    val keyBackgroundSpecialColor: Int = -657931, // Corresponds to #F5F5F5
    val keyStrokeColor: Int = Color.BLACK,
    val keyStrokeWidth: Float = 1.0f,
    val keyTextColor: Int = Color.BLACK,
    val keySpecialTextColor: Int? = null,
    val keyShiftActiveTextColor: Int? = null,
    val keyboardIconTint: Int = Color.BLACK,
    val keyShiftActiveColor: Int? = null,
    val keyShiftInactiveColor: Int? = null,
    val deletePressedIconColor: Int? = null,
    val popupBackgroundColor: Int = Color.WHITE,
    val popupTextColor: Int = Color.BLACK,
    val popupSelectedBackgroundColor: Int = Color.BLACK,
    val popupSelectedTextColor: Int = Color.WHITE,
    val individualKeyColors: Map<String, Int> = emptyMap(),
    val backgroundImageUri: String? = null,
    val backgroundOpacity: Float = 1.0f,
    val backgroundBlur: Float = 0f,
    val keysBlur: Float = 0f,
    val keysOpacity: Float = 1.0f,
    val isKeyTextColorCustom: Boolean = false,
)

enum class PredefinedThemeCategory {
    ESSENTIALS,
    DARK_MODERN,
    LIGHT_WARM,
    KEYCAPS,
    AMOLED_NATURE
}

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    produceMigrations = { context ->
        listOf(SharedPreferencesMigration(context, context.packageName + "_preferences"))
    }
)

private val Context.transientDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "keyboard_transient_data"
)

object ThemeUtils {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    // Keys
    val APP_THEME = stringPreferencesKey("app_theme")
    val APP_LANGUAGE = stringPreferencesKey("app_language")
    val KEYBOARD_THEME = stringPreferencesKey("keyboard_theme")
    val AUTO_DAY_NIGHT_THEME_ENABLED = booleanPreferencesKey("auto_day_night_theme_enabled")
    val DAY_THEME_ID = stringPreferencesKey("day_theme_id")
    val NIGHT_THEME_ID = stringPreferencesKey("night_theme_id")
    const val DEFAULT_DAY_THEME_ID = "light_minimal"
    const val DEFAULT_NIGHT_THEME_ID = "dark_minimal"
    val CUSTOM_THEMES = stringPreferencesKey("custom_themes")
    
    val KEYBOARD_LANGUAGE = stringPreferencesKey("keyboard_language")
    val SECONDARY_LANGUAGE = stringPreferencesKey("secondary_language")
    val MULTILINGUAL_ENABLED = booleanPreferencesKey("multilingual_enabled")
    val KEYBOARD_LAYOUT_TYPE = stringPreferencesKey("keyboard_layout_type")
    const val LAYOUT_HEXAGONAL = "default"
    const val LAYOUT_QWERTY = "qwerty"
    const val DEFAULT_LAYOUT_TYPE = LAYOUT_QWERTY

    fun getLayoutType(prefs: Preferences): String =
        prefs[KEYBOARD_LAYOUT_TYPE] ?: DEFAULT_LAYOUT_TYPE
    val SHOW_NUMBER_ROW = booleanPreferencesKey("show_number_row")
    val NUMBER_ROW_MODE = stringPreferencesKey("number_row_mode")
    const val NUMBER_ROW_OFF = "off"
    const val NUMBER_ROW_ALWAYS = "always"
    const val NUMBER_ROW_PASSWORDS_ONLY = "passwords_only"
    const val DEFAULT_NUMBER_ROW_MODE = NUMBER_ROW_PASSWORDS_ONLY

    fun getNumberRowMode(prefs: Preferences): String {
        val mode = prefs[NUMBER_ROW_MODE]
        if (mode != null) return mode
        val legacy = prefs[SHOW_NUMBER_ROW]
        if (legacy == false) return NUMBER_ROW_OFF
        if (legacy == true) return NUMBER_ROW_ALWAYS
        return DEFAULT_NUMBER_ROW_MODE
    }

    fun isNumberRowEffective(mode: String, isPassword: Boolean): Boolean {
        return when (mode) {
            NUMBER_ROW_ALWAYS -> true
            NUMBER_ROW_PASSWORDS_ONLY -> isPassword
            else -> false
        }
    }
    val CLIPBOARD_HISTORY = stringPreferencesKey("clipboard_history_json")
    val RECENT_EMOJIS = stringPreferencesKey("recent_emojis")
    val RECENT_SYMBOLS = stringPreferencesKey("recent_symbols")
    
    val KEYBOARD_VIBRATION = booleanPreferencesKey("keyboard_vibration")
    val KEYBOARD_VIBRATION_INTENSITY = intPreferencesKey("keyboard_vibration_intensity")
    val KEYBOARD_SOUND = booleanPreferencesKey("keyboard_sound")
    val KEYBOARD_SOUND_VOLUME = intPreferencesKey("keyboard_sound_volume")
    val KEYBOARD_SOUND_PROFILE = stringPreferencesKey("keyboard_sound_profile")
    const val SOUND_PROFILE_SYSTEM = "system"
    const val SOUND_PROFILE_MECHANICAL_THOCK = "mechanical_thock"
    const val SOUND_PROFILE_MECHANICAL_CLICKY = "mechanical_clicky"
    const val SOUND_PROFILE_TYPEWRITER = "typewriter"
    const val SOUND_PROFILE_SOFT_POP = "soft_pop"
    const val SOUND_PROFILE_WATER_DROP = "water_drop"
    const val DEFAULT_SOUND_PROFILE = SOUND_PROFILE_SYSTEM

    fun getSoundProfile(prefs: Preferences): String =
        prefs[KEYBOARD_SOUND_PROFILE] ?: DEFAULT_SOUND_PROFILE
    
    val KEYBOARD_HEIGHT = intPreferencesKey("keyboard_height")
    val KEYBOARD_KEY_SIZE = intPreferencesKey("keyboard_key_size")
    val HEX_KEY_SIZE = intPreferencesKey("hex_key_size")
    val QWERTY_KEY_SIZE = intPreferencesKey("qwerty_key_size")
    val HEX_KEY_CORNER_RADIUS = intPreferencesKey("hex_key_corner_radius")
    val QWERTY_KEY_CORNER_RADIUS = intPreferencesKey("qwerty_key_corner_radius")
    val HEX_POPUP_SCALE = intPreferencesKey("hex_popup_scale")
    val QWERTY_POPUP_SCALE = intPreferencesKey("qwerty_popup_scale")
    val KEYBOARD_BOTTOM_OFFSET = intPreferencesKey("keyboard_bottom_offset")
    val RESET_ON_CLOSE = booleanPreferencesKey("reset_on_close")

    const val DEFAULT_HEX_KEY_SIZE = 90
    const val DEFAULT_QWERTY_KEY_SIZE = 95
    const val DEFAULT_HEX_KEY_CORNER_RADIUS = 56
    const val DEFAULT_QWERTY_KEY_CORNER_RADIUS = 100
    const val DEFAULT_HEX_POPUP_SCALE = 95
    const val DEFAULT_QWERTY_POPUP_SCALE = 95

    fun getHexKeySize(prefs: Preferences): Int =
        (prefs[HEX_KEY_SIZE] ?: prefs[KEYBOARD_KEY_SIZE] ?: DEFAULT_HEX_KEY_SIZE).coerceIn(50, 100)

    fun getQwertyKeySize(prefs: Preferences): Int =
        (prefs[QWERTY_KEY_SIZE] ?: prefs[KEYBOARD_KEY_SIZE] ?: DEFAULT_QWERTY_KEY_SIZE).coerceIn(50, 100)

    fun getKeySizeForLayout(prefs: Preferences, layoutType: String): Int =
        if (layoutType == "qwerty") getQwertyKeySize(prefs) else getHexKeySize(prefs)

    fun getHexKeyCornerRadius(prefs: Preferences): Int =
        (prefs[HEX_KEY_CORNER_RADIUS] ?: DEFAULT_HEX_KEY_CORNER_RADIUS).coerceIn(0, 100)

    fun getQwertyKeyCornerRadius(prefs: Preferences): Int =
        (prefs[QWERTY_KEY_CORNER_RADIUS] ?: DEFAULT_QWERTY_KEY_CORNER_RADIUS).coerceIn(0, 100)

    fun getHexPopupScale(prefs: Preferences): Int =
        (prefs[HEX_POPUP_SCALE] ?: prefs[POPUP_SCALE] ?: DEFAULT_HEX_POPUP_SCALE).coerceIn(40, 150)

    fun getQwertyPopupScale(prefs: Preferences): Int =
        (prefs[QWERTY_POPUP_SCALE] ?: prefs[POPUP_SCALE] ?: DEFAULT_QWERTY_POPUP_SCALE).coerceIn(40, 150)

    fun hexCornerPercentToRounding(percent: Int): Float =
        (percent.coerceIn(0, 100) / 100f) * 0.50f

    fun qwertyCornerPercentToFactor(percent: Int): Float =
        percent.coerceIn(0, 100) / 100f
    
    val CLIPBOARD_AUTO_DELETE = booleanPreferencesKey("clipboard_auto_delete")
    val CLIPBOARD_EXPIRY_HOURS = stringPreferencesKey("clipboard_expiry_hours")
    val AUTO_COPY_SCREENSHOTS = booleanPreferencesKey("auto_copy_screenshots")

    val AUTO_CAPITALIZE = booleanPreferencesKey("auto_capitalize")
    val AUTO_CORRECT = booleanPreferencesKey("auto_correct")
    val GESTURE_TYPING_ENABLED = booleanPreferencesKey("gesture_typing_enabled")
    val N_SWIPE_ENYE_ENABLED = booleanPreferencesKey("n_swipe_enye_enabled")
    val SPACEBAR_CURSOR_CONTROL = booleanPreferencesKey("spacebar_cursor_control")
    val DOUBLE_SPACE_PERIOD = booleanPreferencesKey("double_space_period")
    val UNDO_CORRECTION_ON_BACKSPACE = booleanPreferencesKey("undo_correction_on_backspace")
    val SHOW_KEY_POPUP = booleanPreferencesKey("show_key_popup")
    val KEY_BOUNCE_ANIMATION = booleanPreferencesKey("key_bounce_animation")
    val SHOW_LONG_PRESS_INDICATORS = booleanPreferencesKey("show_long_press_indicators")
    val POPUP_SCALE = intPreferencesKey("popup_scale")
    val LONG_PRESS_DURATION = intPreferencesKey("long_press_duration")

    // Liquid Glass Keys
    val GLASS_GLOBAL_ENABLED = booleanPreferencesKey("glass_global_enabled")
    val GLASS_STYLE = stringPreferencesKey("glass_style")
    val GLASS_BLUR_RADIUS = floatPreferencesKey("glass_blur_radius")
    val GLASS_VIBRANCY = floatPreferencesKey("glass_vibrancy")
    val GLASS_LENS_HEIGHT = floatPreferencesKey("glass_lens_height")
    val GLASS_LENS_AMOUNT = floatPreferencesKey("glass_lens_amount")
    val GLASS_SURFACE_OPACITY = floatPreferencesKey("glass_surface_opacity")
    val GLASS_PREVIOUS_LIQUID_OPACITY = floatPreferencesKey("glass_previous_liquid_opacity")
    val GLASS_DEPTH_EFFECT = booleanPreferencesKey("glass_depth_effect")
    val GLASS_CHROMATIC_ABERRATION = booleanPreferencesKey("glass_chromatic_aberration")
    val GLASS_GYROSCOPE_HIGHLIGHT = booleanPreferencesKey("glass_gyroscope_highlight")
    val GLASS_GYROSCOPE_SURFACE_SHEEN = booleanPreferencesKey("glass_gyroscope_surface_sheen")
    val CUSTOM_FONT_PATH = stringPreferencesKey("custom_font_path")

    // Floating & Split Keyboard Keys
    val FLOATING_KEYBOARD_ENABLED = booleanPreferencesKey("floating_keyboard_enabled")
    val FLOATING_KEYBOARD_X = floatPreferencesKey("floating_keyboard_x")
    val FLOATING_KEYBOARD_Y = floatPreferencesKey("floating_keyboard_y")
    val FLOATING_KEYBOARD_SCALE = floatPreferencesKey("floating_keyboard_scale")
    val AUTO_FLOATING_IN_MULTIWINDOW = booleanPreferencesKey("auto_floating_in_multiwindow")
    val AUTO_FLOATING_IN_LANDSCAPE = booleanPreferencesKey("auto_floating_in_landscape")
    val SPLIT_KEYBOARD_ENABLED = booleanPreferencesKey("split_keyboard_enabled")
    val ONE_HANDED_MODE = stringPreferencesKey("one_handed_mode")
    const val ONE_HANDED_OFF = "off"
    const val ONE_HANDED_LEFT = "left"
    const val ONE_HANDED_RIGHT = "right"

    // Quick Actions & Suggestions Bar Shortcuts Keys
    val FUNCTIONS_PANEL_ORDER = stringPreferencesKey("functions_panel_order")
    val SUGGESTIONS_BAR_SHORTCUTS = stringPreferencesKey("suggestions_bar_shortcuts")

    fun getDataStore(context: Context) = context.dataStore

    fun getTransientDataStore(context: Context): DataStore<Preferences> = context.transientDataStore

    @Volatile
    private var transientDataMigrated = false
    private val transientMigrationMutex = Mutex()

    suspend fun ensureTransientDataMigrated(context: Context) {
        if (transientDataMigrated) return
        transientMigrationMutex.withLock {
            if (transientDataMigrated) return
            val appContext = context.applicationContext
            try {
                val settingsPrefs = appContext.dataStore.data.first()
                val clipboardJson = settingsPrefs[CLIPBOARD_HISTORY]
                val recentEmojis = settingsPrefs[RECENT_EMOJIS]
                val stickyEntries = settingsPrefs.asMap().entries.filter { (key, value) ->
                    key.name.startsWith("sticky_emoji_") && value is String && value.isNotEmpty()
                }
                val hasLegacyData = clipboardJson != null || recentEmojis != null || stickyEntries.isNotEmpty()
                if (hasLegacyData) {
                    appContext.transientDataStore.edit { dest ->
                        if (clipboardJson != null && dest[CLIPBOARD_HISTORY] == null) {
                            dest[CLIPBOARD_HISTORY] = clipboardJson
                        }
                        if (recentEmojis != null && dest[RECENT_EMOJIS] == null) {
                            dest[RECENT_EMOJIS] = recentEmojis
                        }
                        stickyEntries.forEach { (key, value) ->
                            val targetKey = stringPreferencesKey(key.name)
                            if (dest[targetKey] == null) {
                                dest[targetKey] = value as String
                            }
                        }
                    }
                    appContext.dataStore.edit { src ->
                        src.remove(CLIPBOARD_HISTORY)
                        src.remove(RECENT_EMOJIS)
                        stickyEntries.forEach { (key, _) ->
                            src.remove(key)
                        }
                    }
                }
                transientDataMigrated = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    private const val BOOTSTRAP_PREFS_NAME = "mantis_bootstrap_prefs"
    private const val BOOTSTRAP_KEY_APP_LANG = "app_language"
    private const val BOOTSTRAP_KEY_APP_THEME = "app_theme"

    private val backgroundCacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cacheWarmupStarted = AtomicBoolean(false)

    private fun saveBootstrapValue(context: Context, key: String, value: String) {
        try {
            val appCtx = context.applicationContext ?: context
            appCtx.getSharedPreferences(BOOTSTRAP_PREFS_NAME, Context.MODE_PRIVATE).edit {
                putString(key, value)
            }
        } catch (_: Exception) {}
    }

    private fun readBootstrapValue(context: Context, key: String): String? {
        return try {
            val appCtx = context.applicationContext ?: context
            appCtx.getSharedPreferences(BOOTSTRAP_PREFS_NAME, Context.MODE_PRIVATE).getString(key, null)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun warmUpCaches(context: Context) = withContext(Dispatchers.IO) {
        try {
            val appContext = context.applicationContext ?: context
            val prefs = appContext.dataStore.data.first()
            cachedPrefs = prefs
            val appTheme = prefs[APP_THEME] ?: "system"
            val appLang = prefs[APP_LANGUAGE] ?: "es"
            val glassCfg = parseGlassEffectConfig(prefs)
            cachedAppTheme = appTheme
            cachedAppLanguage = appLang
            cachedGlassEffectConfig = glassCfg
            _glassEffectConfigFlow.value = glassCfg
            saveBootstrapValue(appContext, BOOTSTRAP_KEY_APP_THEME, appTheme)
            saveBootstrapValue(appContext, BOOTSTRAP_KEY_APP_LANG, appLang)
            ensureTransientDataMigrated(appContext)
        } catch (_: Exception) {
        }
    }

    private fun ensureAsyncWarmUp(context: Context) {
        if (cacheWarmupStarted.compareAndSet(false, true)) {
            val appCtx = context.applicationContext ?: context
            backgroundCacheScope.launch {
                warmUpCaches(appCtx)
            }
        }
    }

    fun Activity.enableMaxRefreshRate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val maxMode = display?.supportedModes?.maxByOrNull { it.refreshRate }
                if (maxMode != null) {
                    window.attributes = window.attributes.apply {
                        preferredDisplayModeId = maxMode.modeId
                    }
                }
            } catch (_: Exception) {}
        }
    }

    /**
     * Trigger manual para forzar la recomposición del tema cuando algo externo
     * al DataStore cambia (p. ej. el fondo de pantalla / Material You).
     *
     * Llama a [notifyDynamicColorsChanged] desde tu InputMethodService cuando
     * detectes un cambio de wallpaper (Intent.ACTION_WALLPAPER_CHANGED) o en
     * onConfigurationChanged(), para que el tema "m3_dynamic" se recalcule.
     */
    private val themeRefreshVersion = AtomicLong(0L)
    private val themeRefreshTrigger = MutableSharedFlow<Long>(replay = 1).apply {
        tryEmit(0L)
    }

    fun notifyDynamicColorsChanged() {
        themeRefreshTrigger.tryEmit(themeRefreshVersion.incrementAndGet())
    }

    @Volatile
    private var cachedPrefs: Preferences? = null

    @Volatile
    private var cachedAppTheme: String? = null

    @Volatile
    var cachedAppLanguage: String? = null

    fun updateCachedPrefs(prefs: Preferences) {
        cachedPrefs = prefs
    }

    fun getCachedPrefs(): Preferences? = cachedPrefs

    fun getPreferencesSync(context: Context): Preferences {
        cachedPrefs?.let { return it }
        ensureAsyncWarmUp(context)
        return emptyPreferences()
    }

    fun getAppThemeSync(context: Context): String {
        cachedAppTheme?.let { return it }
        val bootstrap = readBootstrapValue(context, BOOTSTRAP_KEY_APP_THEME)
        if (bootstrap != null) {
            cachedAppTheme = bootstrap
            return bootstrap
        }
        val theme = getPreferencesSync(context)[APP_THEME] ?: "system"
        return theme
    }

    fun getAppThemeFlow(context: Context): Flow<String> = context.dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map {
            cachedPrefs = it
            val theme = it[APP_THEME] ?: "system"
            cachedAppTheme = theme
            theme
        }
        .distinctUntilChanged()

    private data class ThemePrefsSnapshot(
        val manualThemeId: String,
        val autoDayNightEnabled: Boolean,
        val dayThemeId: String,
        val nightThemeId: String,
        val customThemesJson: String?
    )

    fun isSystemNightMode(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun resolveEffectiveThemeId(prefs: Preferences, isNightMode: Boolean): String {
        val autoEnabled = prefs[AUTO_DAY_NIGHT_THEME_ENABLED] ?: false
        return if (autoEnabled) {
            if (isNightMode) prefs[NIGHT_THEME_ID] ?: DEFAULT_NIGHT_THEME_ID
            else prefs[DAY_THEME_ID] ?: DEFAULT_DAY_THEME_ID
        } else {
            prefs[KEYBOARD_THEME] ?: "default"
        }
    }

    fun getKeyboardThemeSync(context: Context): KeyboardTheme {
        val prefs = getPreferencesSync(context)
        val themeId = resolveEffectiveThemeId(prefs, isSystemNightMode(context))
        return getThemeById(context, themeId, prefs)
    }

    fun getKeyboardThemeFlow(context: Context): Flow<KeyboardTheme> {
        val appContext = context.applicationContext ?: context
        val themeKeyFlow = appContext.dataStore.data
            .catch { exception ->
                if (exception is IOException) emit(emptyPreferences()) else throw exception
            }
            .map { prefs ->
                cachedPrefs = prefs
                val manualId = prefs[KEYBOARD_THEME] ?: "default"
                val autoEnabled = prefs[AUTO_DAY_NIGHT_THEME_ENABLED] ?: false
                val dayId = prefs[DAY_THEME_ID] ?: DEFAULT_DAY_THEME_ID
                val nightId = prefs[NIGHT_THEME_ID] ?: DEFAULT_NIGHT_THEME_ID
                val needsCustom = manualId.startsWith("custom_") ||
                    (autoEnabled && (dayId.startsWith("custom_") || nightId.startsWith("custom_")))
                val customJson = if (needsCustom) prefs[CUSTOM_THEMES] else null
                ThemePrefsSnapshot(manualId, autoEnabled, dayId, nightId, customJson)
            }
            .distinctUntilChanged()

        return combine(themeKeyFlow, themeRefreshTrigger) { snap, _ ->
            val themeId = if (snap.autoDayNightEnabled) {
                if (isSystemNightMode(appContext)) snap.nightThemeId else snap.dayThemeId
            } else {
                snap.manualThemeId
            }
            getThemeById(appContext, themeId, snap.customThemesJson)
        }
            .flowOn(Dispatchers.Default)
            .distinctUntilChanged()
    }

    private fun getThemeById(context: Context, themeId: String, prefs: Preferences): KeyboardTheme {
        val customJson = if (themeId.startsWith("custom_")) prefs[CUSTOM_THEMES] else null
        return getThemeById(context, themeId, customJson)
    }

    private fun getThemeById(context: Context, themeId: String, customThemesJson: String?): KeyboardTheme {
        return when (themeId) {
            "default" -> getDefaultTheme(context)
            "light" -> KeyboardTheme(
                id = "light",
                name = "Claro",
                backgroundColor = Color.WHITE,
                keyBackgroundColor = Color.WHITE,
                keyBackgroundPressedColor = Color.WHITE,
                keyBackgroundSpecialColor = Color.WHITE,
                keyStrokeColor = Color.BLACK,
                keyStrokeWidth = 2.0f,
                keyTextColor = Color.BLACK,
                keyboardIconTint = Color.BLACK,
                keyShiftActiveColor = Color.BLACK,
                keyShiftInactiveColor = Color.WHITE,
                deletePressedIconColor = Color.RED,
                popupBackgroundColor = Color.WHITE,
                popupTextColor = Color.BLACK,
                popupSelectedBackgroundColor = Color.BLACK,
                popupSelectedTextColor = Color.WHITE,
                individualKeyColors = mapOf(
                    "ENTER" to "#2196F3".toColorInt(),
                    "DELETE" to Color.RED
                )
            )
            "dark" -> KeyboardTheme(
                id = "dark",
                name = "Oscuro",
                backgroundColor = Color.BLACK,
                keyBackgroundColor = Color.BLACK, //"#1A1A1A"
                keyBackgroundPressedColor = Color.BLACK,
                keyBackgroundSpecialColor = Color.BLACK,
                keyStrokeColor = Color.WHITE,
                keyStrokeWidth = 2.0f,
                keyTextColor = Color.WHITE,
                keyboardIconTint = Color.WHITE,
                keyShiftActiveColor = Color.WHITE,
                keyShiftInactiveColor = Color.BLACK,
                deletePressedIconColor = Color.RED,
                popupBackgroundColor = Color.BLACK,
                popupTextColor = Color.WHITE,
                popupSelectedBackgroundColor = Color.WHITE,
                popupSelectedTextColor = Color.BLACK,
                individualKeyColors = mapOf(
                    "ENTER" to "#1976D2".toColorInt(),
                    "DELETE" to "#E31212".toColorInt()
                )
            )
            "glass" -> {
                val isDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

                if (isDark) {
                    KeyboardTheme(
                        id = "glass",
                        name = "Glass",
                        backgroundColor = Color.TRANSPARENT,
                        keyBackgroundColor = Color.argb(80, 255, 255, 255),
                        keyBackgroundPressedColor = Color.argb(160, 255, 255, 255),
                        keyBackgroundSpecialColor = Color.argb(48, 255, 255, 255),
                        keyStrokeColor = Color.argb(85, 255, 255, 255),
                        keyStrokeWidth = 1.0f,
                        keyTextColor = Color.WHITE,
                        keyboardIconTint = Color.WHITE,
                        keyShiftActiveColor = Color.argb(220, 255, 255, 255),
                        keyShiftActiveTextColor = "#101216".toColorInt(),
                        keyShiftInactiveColor = Color.argb(48, 255, 255, 255),
                        popupBackgroundColor = 0xEE1E222A.toInt(),
                        popupTextColor = Color.WHITE,
                        popupSelectedBackgroundColor = Color.argb(120, 255, 255, 255),
                        popupSelectedTextColor = Color.WHITE,
                        deletePressedIconColor = "#FF5252".toColorInt(),
                        individualKeyColors = mapOf(
                            "ENTER" to Color.argb(145, 33, 150, 243),
                            "DELETE" to Color.argb(120, 244, 67, 54)
                        )
                    )
                } else {
                    KeyboardTheme(
                        id = "glass",
                        name = "Glass",
                        backgroundColor = Color.TRANSPARENT,
                        keyBackgroundColor = Color.argb(215, 255, 255, 255),
                        keyBackgroundPressedColor = Color.argb(255, 255, 255, 255),
                        keyBackgroundSpecialColor = Color.argb(145, 255, 255, 255),
                        keyStrokeColor = Color.argb(45, 0, 0, 0),
                        keyStrokeWidth = 1.0f,
                        keyTextColor = "#1C1C1E".toColorInt(),
                        keyboardIconTint = "#1C1C1E".toColorInt(),
                        keyShiftActiveColor = "#1C1C1E".toColorInt(),
                        keyShiftActiveTextColor = Color.WHITE,
                        keyShiftInactiveColor = Color.argb(145, 255, 255, 255),
                        popupBackgroundColor = 0xF8FFFFFF.toInt(),
                        popupTextColor = "#1C1C1E".toColorInt(),
                        popupSelectedBackgroundColor = Color.argb(55, 0, 122, 255),
                        popupSelectedTextColor = "#007AFF".toColorInt(),
                        deletePressedIconColor = "#E02424".toColorInt(),
                        individualKeyColors = mapOf(
                            "ENTER" to Color.argb(150, 0, 122, 255),
                            "DELETE" to Color.argb(120, 255, 59, 48)
                        )
                    )
                }
            }
            "m3_dynamic" -> getDynamicTheme(context)
            "linux" -> KeyboardTheme(
                id = "linux",
                name = "Linux",
                backgroundColor = Color.BLACK,
                keyBackgroundColor = Color.BLACK,
                keyBackgroundPressedColor = Color.BLACK,
                keyBackgroundSpecialColor = Color.BLACK,
                keyStrokeColor = "#00FF00".toColorInt(), // Verde Neón
                keyStrokeWidth = 2.0f,
                keyTextColor = "#00FF00".toColorInt(),
                keyboardIconTint = "#00FF00".toColorInt(),
                keyShiftActiveColor = "#00FF00".toColorInt(),
                keyShiftInactiveColor = Color.BLACK,
                deletePressedIconColor = Color.RED,
                popupBackgroundColor = Color.BLACK,
                popupTextColor = "#00FF00".toColorInt(),
                popupSelectedBackgroundColor = "#00FF00".toColorInt(),
                popupSelectedTextColor = Color.BLACK
            )
            else -> {
                curatedPredefinedThemesById[themeId]
                    ?: if (themeId.startsWith("custom_")) {
                        val rawJson = customThemesJson ?: "[]"
                        val customThemes: List<KeyboardTheme> = try {
                            json.decodeFromString(rawJson)
                        } catch (_: Exception) { emptyList() }
                        customThemes.find { it.id == themeId } ?: getDefaultTheme(context)
                    } else {
                        getDefaultTheme(context)
                    }
            }
        }
    }

    private val curatedPredefinedThemes: List<KeyboardTheme> by lazy {
        listOf(
            // --- Oscuros Modernos & Desarrollador ---
            KeyboardTheme(
                id = "catppuccin_mocha",
                name = "Catppuccin Mocha",
                backgroundColor = "#181825".toColorInt(),
                keyBackgroundColor = "#313244".toColorInt(),
                keyBackgroundPressedColor = "#45475A".toColorInt(),
                keyBackgroundSpecialColor = "#242436".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyStrokeWidth = 0f,
                keyTextColor = "#CDD6F4".toColorInt(),
                keySpecialTextColor = "#A6ADC8".toColorInt(),
                keyShiftActiveTextColor = "#181825".toColorInt(),
                keyboardIconTint = "#BAC2DE".toColorInt(),
                keyShiftActiveColor = "#CBA6F7".toColorInt(),
                keyShiftInactiveColor = "#242436".toColorInt(),
                deletePressedIconColor = "#F38BA8".toColorInt(),
                popupBackgroundColor = "#1E1E2E".toColorInt(),
                popupTextColor = "#CDD6F4".toColorInt(),
                popupSelectedBackgroundColor = "#CBA6F7".toColorInt(),
                popupSelectedTextColor = "#181825".toColorInt(),
                individualKeyColors = mapOf("ENTER" to "#CBA6F7".toColorInt())
            ),
            KeyboardTheme(
                id = "tokyo_night",
                name = "Tokyo Night",
                backgroundColor = "#16161E".toColorInt(),
                keyBackgroundColor = "#24283B".toColorInt(),
                keyBackgroundPressedColor = "#343B58".toColorInt(),
                keyBackgroundSpecialColor = "#1F2335".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyStrokeWidth = 0f,
                keyTextColor = "#C0CAF5".toColorInt(),
                keySpecialTextColor = "#9AA5CE".toColorInt(),
                keyShiftActiveTextColor = "#15161E".toColorInt(),
                keyboardIconTint = "#A9B1D6".toColorInt(),
                keyShiftActiveColor = "#7AA2F7".toColorInt(),
                keyShiftInactiveColor = "#1F2335".toColorInt(),
                deletePressedIconColor = "#F7768E".toColorInt(),
                popupBackgroundColor = "#1F2335".toColorInt(),
                popupTextColor = "#C0CAF5".toColorInt(),
                popupSelectedBackgroundColor = "#7AA2F7".toColorInt(),
                popupSelectedTextColor = "#15161E".toColorInt(),
                individualKeyColors = mapOf("ENTER" to "#7AA2F7".toColorInt())
            ),
            KeyboardTheme(
                id = "nord_frost",
                name = "Nord Frost",
                backgroundColor = "#242933".toColorInt(),
                keyBackgroundColor = "#3B4252".toColorInt(),
                keyBackgroundPressedColor = "#4C566A".toColorInt(),
                keyBackgroundSpecialColor = "#2E3440".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyStrokeWidth = 0f,
                keyTextColor = "#ECEFF4".toColorInt(),
                keySpecialTextColor = "#D8DEE9".toColorInt(),
                keyShiftActiveTextColor = "#242933".toColorInt(),
                keyboardIconTint = "#D8DEE9".toColorInt(),
                keyShiftActiveColor = "#88C0D0".toColorInt(),
                keyShiftInactiveColor = "#2E3440".toColorInt(),
                deletePressedIconColor = "#BF616A".toColorInt(),
                popupBackgroundColor = "#2E3440".toColorInt(),
                popupTextColor = "#ECEFF4".toColorInt(),
                popupSelectedBackgroundColor = "#88C0D0".toColorInt(),
                popupSelectedTextColor = "#242933".toColorInt(),
                individualKeyColors = mapOf("ENTER" to "#88C0D0".toColorInt())
            ),
            KeyboardTheme(
                id = "dracula",
                name = "Dracula",
                backgroundColor = "#21222C".toColorInt(),
                keyBackgroundColor = "#343746".toColorInt(),
                keyBackgroundPressedColor = "#44475A".toColorInt(),
                keyBackgroundSpecialColor = "#282A36".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyStrokeWidth = 0f,
                keyTextColor = "#F8F8F2".toColorInt(),
                keySpecialTextColor = "#BD93F9".toColorInt(),
                keyShiftActiveTextColor = "#21222C".toColorInt(),
                keyboardIconTint = "#F8F8F2".toColorInt(),
                keyShiftActiveColor = "#FF79C6".toColorInt(),
                keyShiftInactiveColor = "#282A36".toColorInt(),
                deletePressedIconColor = "#FF5555".toColorInt(),
                popupBackgroundColor = "#282A36".toColorInt(),
                popupTextColor = "#F8F8F2".toColorInt(),
                popupSelectedBackgroundColor = "#BD93F9".toColorInt(),
                popupSelectedTextColor = "#21222C".toColorInt(),
                individualKeyColors = mapOf("ENTER" to "#BD93F9".toColorInt())
            ),

            // --- Claros, Cálidos & Papel ---
            KeyboardTheme(
                id = "catppuccin_latte",
                name = "Catppuccin Latte",
                backgroundColor = "#E6E9EF".toColorInt(),
                keyBackgroundColor = "#FFFFFF".toColorInt(),
                keyBackgroundPressedColor = "#DCE0E8".toColorInt(),
                keyBackgroundSpecialColor = "#CCD0DA".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyStrokeWidth = 0f,
                keyTextColor = "#4C4F69".toColorInt(),
                keySpecialTextColor = "#4C4F69".toColorInt(),
                keyShiftActiveTextColor = "#FFFFFF".toColorInt(),
                keyboardIconTint = "#5C5F77".toColorInt(),
                keyShiftActiveColor = "#8839EF".toColorInt(),
                keyShiftInactiveColor = "#CCD0DA".toColorInt(),
                deletePressedIconColor = "#D20F39".toColorInt(),
                popupBackgroundColor = "#EFF1F5".toColorInt(),
                popupTextColor = "#4C4F69".toColorInt(),
                popupSelectedBackgroundColor = "#8839EF".toColorInt(),
                popupSelectedTextColor = "#FFFFFF".toColorInt(),
                individualKeyColors = mapOf("ENTER" to "#8839EF".toColorInt())
            ),
            KeyboardTheme(
                id = "rose_pine_dawn",
                name = "Rosé Pine Dawn",
                backgroundColor = "#F2E9E1".toColorInt(),
                keyBackgroundColor = "#FFFAF3".toColorInt(),
                keyBackgroundPressedColor = "#EAE0D6".toColorInt(),
                keyBackgroundSpecialColor = "#DFDAD9".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyStrokeWidth = 0f,
                keyTextColor = "#575279".toColorInt(),
                keySpecialTextColor = "#575279".toColorInt(),
                keyShiftActiveTextColor = "#FFFFFF".toColorInt(),
                keyboardIconTint = "#575279".toColorInt(),
                keyShiftActiveColor = "#C86A6E".toColorInt(),
                keyShiftInactiveColor = "#DFDAD9".toColorInt(),
                deletePressedIconColor = "#B4637A".toColorInt(),
                popupBackgroundColor = "#FFFAF3".toColorInt(),
                popupTextColor = "#575279".toColorInt(),
                popupSelectedBackgroundColor = "#C86A6E".toColorInt(),
                popupSelectedTextColor = "#FFFFFF".toColorInt(),
                individualKeyColors = mapOf("ENTER" to "#C86A6E".toColorInt())
            ),
            KeyboardTheme(
                id = "solarized_paper",
                name = "Solarized Paper",
                backgroundColor = "#EEE8D5".toColorInt(),
                keyBackgroundColor = "#FDF6E3".toColorInt(),
                keyBackgroundPressedColor = "#E4DEC9".toColorInt(),
                keyBackgroundSpecialColor = "#DDD6C1".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyStrokeWidth = 0f,
                keyTextColor = "#3D4E56".toColorInt(),
                keySpecialTextColor = "#4A5D66".toColorInt(),
                keyShiftActiveTextColor = "#FFFFFF".toColorInt(),
                keyboardIconTint = "#4A5D66".toColorInt(),
                keyShiftActiveColor = "#1E7CC2".toColorInt(),
                keyShiftInactiveColor = "#DDD6C1".toColorInt(),
                deletePressedIconColor = "#DC322F".toColorInt(),
                popupBackgroundColor = "#FDF6E3".toColorInt(),
                popupTextColor = "#3D4E56".toColorInt(),
                popupSelectedBackgroundColor = "#1E7CC2".toColorInt(),
                popupSelectedTextColor = "#FFFFFF".toColorInt(),
                individualKeyColors = mapOf("ENTER" to "#1E7CC2".toColorInt())
            ),

            // --- Inspirados en Keycaps Mecánicos (GMK & Retro) ---
            KeyboardTheme(
                id = "olivia",
                name = "Olivia",
                backgroundColor = "#E3DFDC".toColorInt(),
                keyBackgroundColor = "#FAF8F6".toColorInt(),
                keyBackgroundPressedColor = "#E8E3DF".toColorInt(),
                keyBackgroundSpecialColor = "#2E2D2F".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyStrokeWidth = 0f,
                keyTextColor = "#242325".toColorInt(),
                keySpecialTextColor = "#E8B4B8".toColorInt(),
                keyShiftActiveTextColor = "#242325".toColorInt(),
                keyboardIconTint = "#2E2D2F".toColorInt(),
                keyShiftActiveColor = "#E8B4B8".toColorInt(),
                keyShiftInactiveColor = "#2E2D2F".toColorInt(),
                deletePressedIconColor = "#E8B4B8".toColorInt(),
                popupBackgroundColor = "#2E2D2F".toColorInt(),
                popupTextColor = "#FAF8F6".toColorInt(),
                popupSelectedBackgroundColor = "#E8B4B8".toColorInt(),
                popupSelectedTextColor = "#242325".toColorInt(),
                individualKeyColors = mapOf("ENTER" to "#E8B4B8".toColorInt())
            ),
            KeyboardTheme(
                id = "botanical",
                name = "Botanical",
                backgroundColor = "#DCE3DC".toColorInt(),
                keyBackgroundColor = "#F7FAF7".toColorInt(),
                keyBackgroundPressedColor = "#E2EBE2".toColorInt(),
                keyBackgroundSpecialColor = "#5C7A6D".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyStrokeWidth = 0f,
                keyTextColor = "#25332E".toColorInt(),
                keySpecialTextColor = "#F7FAF7".toColorInt(),
                keyShiftActiveTextColor = "#F7FAF7".toColorInt(),
                keyboardIconTint = "#2D4039".toColorInt(),
                keyShiftActiveColor = "#365449".toColorInt(),
                keyShiftInactiveColor = "#5C7A6D".toColorInt(),
                deletePressedIconColor = "#E07A7A".toColorInt(),
                popupBackgroundColor = "#365449".toColorInt(),
                popupTextColor = "#F7FAF7".toColorInt(),
                popupSelectedBackgroundColor = "#6E8B7D".toColorInt(),
                popupSelectedTextColor = "#FFFFFF".toColorInt(),
                individualKeyColors = mapOf("ENTER" to "#365449".toColorInt())
            ),
            KeyboardTheme(
                id = "retro_9009",
                name = "Retro 9009",
                backgroundColor = "#C9C2B5".toColorInt(),
                keyBackgroundColor = "#EFEAE0".toColorInt(),
                keyBackgroundPressedColor = "#DFD9CC".toColorInt(),
                keyBackgroundSpecialColor = "#D6CFC3".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyStrokeWidth = 0f,
                keyTextColor = "#3A3835".toColorInt(),
                keySpecialTextColor = "#3A3835".toColorInt(),
                keyShiftActiveTextColor = "#FFFFFF".toColorInt(),
                keyboardIconTint = "#3A3835".toColorInt(),
                keyShiftActiveColor = "#5B8C6E".toColorInt(),
                keyShiftInactiveColor = "#D6CFC3".toColorInt(),
                deletePressedIconColor = "#A83E3A".toColorInt(),
                popupBackgroundColor = "#EFEAE0".toColorInt(),
                popupTextColor = "#3A3835".toColorInt(),
                popupSelectedBackgroundColor = "#5B8C6E".toColorInt(),
                popupSelectedTextColor = "#FFFFFF".toColorInt(),
                individualKeyColors = mapOf(
                    "ENTER" to "#5B8C6E".toColorInt(),
                    "DELETE" to "#C86A65".toColorInt()
                )
            ),
            KeyboardTheme(
                id = "red_samurai",
                name = "Red Samurai",
                backgroundColor = "#1B1416".toColorInt(),
                keyBackgroundColor = "#5E1D24".toColorInt(),
                keyBackgroundPressedColor = "#782730".toColorInt(),
                keyBackgroundSpecialColor = "#2A2528".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyStrokeWidth = 0f,
                keyTextColor = "#F3D58D".toColorInt(),
                keySpecialTextColor = "#D4A843".toColorInt(),
                keyShiftActiveTextColor = "#1B1416".toColorInt(),
                keyboardIconTint = "#F3D58D".toColorInt(),
                keyShiftActiveColor = "#D4A843".toColorInt(),
                keyShiftInactiveColor = "#2A2528".toColorInt(),
                deletePressedIconColor = "#FF6B6B".toColorInt(),
                popupBackgroundColor = "#2A2528".toColorInt(),
                popupTextColor = "#F3D58D".toColorInt(),
                popupSelectedBackgroundColor = "#D4A843".toColorInt(),
                popupSelectedTextColor = "#1B1416".toColorInt(),
                individualKeyColors = mapOf("ENTER" to "#D4A843".toColorInt())
            ),

            // --- AMOLED, Neón & Naturaleza ---
            KeyboardTheme(
                id = "cyberpunk_laser",
                name = "Cyberpunk Laser",
                backgroundColor = "#0A0814".toColorInt(),
                keyBackgroundColor = "#17122B".toColorInt(),
                keyBackgroundPressedColor = "#291E4D".toColorInt(),
                keyBackgroundSpecialColor = "#120D24".toColorInt(),
                keyStrokeColor = "#332666".toColorInt(),
                keyStrokeWidth = 1.2f,
                keyTextColor = "#00E5FF".toColorInt(),
                keySpecialTextColor = "#FF4D9E".toColorInt(),
                keyShiftActiveTextColor = "#0A0814".toColorInt(),
                keyboardIconTint = "#00E5FF".toColorInt(),
                keyShiftActiveColor = "#00E5FF".toColorInt(),
                keyShiftInactiveColor = "#120D24".toColorInt(),
                deletePressedIconColor = "#FF2A85".toColorInt(),
                popupBackgroundColor = "#120D24".toColorInt(),
                popupTextColor = "#00E5FF".toColorInt(),
                popupSelectedBackgroundColor = "#FF2A85".toColorInt(),
                popupSelectedTextColor = "#FFFFFF".toColorInt(),
                individualKeyColors = mapOf("ENTER" to "#FF2A85".toColorInt())
            ),
            KeyboardTheme(
                id = "amoled_ember",
                name = "AMOLED Ember",
                backgroundColor = "#000000".toColorInt(),
                keyBackgroundColor = "#111113".toColorInt(),
                keyBackgroundPressedColor = "#222226".toColorInt(),
                keyBackgroundSpecialColor = "#0B0B0D".toColorInt(),
                keyStrokeColor = "#26262B".toColorInt(),
                keyStrokeWidth = 1.2f,
                keyTextColor = "#F5F5F7".toColorInt(),
                keySpecialTextColor = "#A1A1AA".toColorInt(),
                keyShiftActiveTextColor = "#120A07".toColorInt(),
                keyboardIconTint = "#E4E4E7".toColorInt(),
                keyShiftActiveColor = "#FF6B35".toColorInt(),
                keyShiftInactiveColor = "#0B0B0D".toColorInt(),
                deletePressedIconColor = "#FF5252".toColorInt(),
                popupBackgroundColor = "#141417".toColorInt(),
                popupTextColor = "#F5F5F7".toColorInt(),
                popupSelectedBackgroundColor = "#FF6B35".toColorInt(),
                popupSelectedTextColor = "#120A07".toColorInt(),
                individualKeyColors = mapOf("ENTER" to "#FF6B35".toColorInt())
            ),
            KeyboardTheme(
                id = "matcha_latte",
                name = "Matcha Latte",
                backgroundColor = "#E3E8DC".toColorInt(),
                keyBackgroundColor = "#F7F9F4".toColorInt(),
                keyBackgroundPressedColor = "#D9E2CE".toColorInt(),
                keyBackgroundSpecialColor = "#C7D3BA".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyStrokeWidth = 0f,
                keyTextColor = "#2F3E2E".toColorInt(),
                keySpecialTextColor = "#2F3E2E".toColorInt(),
                keyShiftActiveTextColor = "#FFFFFF".toColorInt(),
                keyboardIconTint = "#3B4E3A".toColorInt(),
                keyShiftActiveColor = "#567B48".toColorInt(),
                keyShiftInactiveColor = "#C7D3BA".toColorInt(),
                deletePressedIconColor = "#C96A5B".toColorInt(),
                popupBackgroundColor = "#F7F9F4".toColorInt(),
                popupTextColor = "#2F3E2E".toColorInt(),
                popupSelectedBackgroundColor = "#567B48".toColorInt(),
                popupSelectedTextColor = "#FFFFFF".toColorInt(),
                individualKeyColors = mapOf("ENTER" to "#567B48".toColorInt())
            ),
            KeyboardTheme(
                id = "espresso",
                name = "Espresso",
                backgroundColor = "#1C1613".toColorInt(),
                keyBackgroundColor = "#2E241F".toColorInt(),
                keyBackgroundPressedColor = "#40332C".toColorInt(),
                keyBackgroundSpecialColor = "#241C18".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyStrokeWidth = 0f,
                keyTextColor = "#EFE5DC".toColorInt(),
                keySpecialTextColor = "#C7B2A3".toColorInt(),
                keyShiftActiveTextColor = "#1C1613".toColorInt(),
                keyboardIconTint = "#DFD0C3".toColorInt(),
                keyShiftActiveColor = "#C88A55".toColorInt(),
                keyShiftInactiveColor = "#241C18".toColorInt(),
                deletePressedIconColor = "#E0634F".toColorInt(),
                popupBackgroundColor = "#241C18".toColorInt(),
                popupTextColor = "#EFE5DC".toColorInt(),
                popupSelectedBackgroundColor = "#C88A55".toColorInt(),
                popupSelectedTextColor = "#1C1613".toColorInt(),
                individualKeyColors = mapOf("ENTER" to "#C88A55".toColorInt())
            ),
            KeyboardTheme(
                id = "sakura",
                name = "Sakura",
                backgroundColor = "#FCEEF2".toColorInt(),
                keyBackgroundColor = "#FFFFFF".toColorInt(),
                keyBackgroundPressedColor = "#F8DDE5".toColorInt(),
                keyBackgroundSpecialColor = "#F6D7E0".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyStrokeWidth = 0f,
                keyTextColor = "#4A2B36".toColorInt(),
                keySpecialTextColor = "#4A2B36".toColorInt(),
                keyShiftActiveTextColor = "#FFFFFF".toColorInt(),
                keyboardIconTint = "#633947".toColorInt(),
                keyShiftActiveColor = "#C95275".toColorInt(),
                keyShiftInactiveColor = "#F6D7E0".toColorInt(),
                deletePressedIconColor = "#C23B61".toColorInt(),
                popupBackgroundColor = "#FFFFFF".toColorInt(),
                popupTextColor = "#4A2B36".toColorInt(),
                popupSelectedBackgroundColor = "#C95275".toColorInt(),
                popupSelectedTextColor = "#FFFFFF".toColorInt(),
                individualKeyColors = mapOf("ENTER" to "#C95275".toColorInt())
            )
        )
    }

    private val curatedPredefinedThemesById: Map<String, KeyboardTheme> by lazy {
        curatedPredefinedThemes.associateBy { it.id }
    }

    fun getPredefinedThemeCategory(themeId: String): PredefinedThemeCategory = when (themeId) {
        "catppuccin_mocha", "tokyo_night", "nord_frost", "dracula" -> PredefinedThemeCategory.DARK_MODERN
        "catppuccin_latte", "rose_pine_dawn", "solarized_paper" -> PredefinedThemeCategory.LIGHT_WARM
        "olivia", "botanical", "retro_9009", "red_samurai" -> PredefinedThemeCategory.KEYCAPS
        "cyberpunk_laser", "amoled_ember", "matcha_latte", "espresso", "sakura" -> PredefinedThemeCategory.AMOLED_NATURE
        else -> PredefinedThemeCategory.ESSENTIALS
    }

    private fun getDefaultTheme(context: Context): KeyboardTheme {
        val isDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        return if (isDark) {
            val numericKeyColor = "#45454B".toColorInt()
            KeyboardTheme(
                id = "default",
                name = "Predeterminado",
                backgroundColor = Color.BLACK,
                keyBackgroundColor = "#323236".toColorInt(),
                keyBackgroundPressedColor = "#323236".toColorInt(),
                keyBackgroundSpecialColor = "#323236".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyTextColor = Color.WHITE,
                keyboardIconTint = Color.WHITE,
                keyShiftActiveColor = "#F7F2F2".toColorInt(),
                keyShiftInactiveColor = "#323236".toColorInt(),
                deletePressedIconColor = "#E31212".toColorInt(),
                popupBackgroundColor = "#323236".toColorInt(),
                popupTextColor = Color.WHITE,
                popupSelectedBackgroundColor = Color.WHITE,
                popupSelectedTextColor = Color.BLACK,
                individualKeyColors = mapOf(
                    "ENTER" to "#1976D2".toColorInt(),
                    "DELETE" to "#E31212".toColorInt(),
                    "SHIFT" to "#323236".toColorInt() // Will be updated dynamically for active state if needed, or kept as spec
                ) + ('0'..'9').associate { it.toString() to numericKeyColor }
            )
        } else {
            val numericKeyColor = "#DDE3EA".toColorInt()
            KeyboardTheme(
                id = "default",
                name = "Predeterminado",
                backgroundColor = Color.WHITE,
                keyBackgroundColor = "#F1F3F5".toColorInt(),
                keyBackgroundPressedColor = "#F1F3F5".toColorInt(),
                keyBackgroundSpecialColor = "#F1F3F5".toColorInt(),
                keyStrokeColor = Color.TRANSPARENT,
                keyTextColor = Color.BLACK,
                keyboardIconTint = Color.BLACK,
                keyShiftActiveColor = Color.BLACK,
                keyShiftInactiveColor = "#F1F3F5".toColorInt(),
                deletePressedIconColor = Color.RED,
                individualKeyColors = mapOf(
                    "ENTER" to "#2196F3".toColorInt(),
                    "DELETE" to Color.RED,
                    "SHIFT" to "#F1F3F5".toColorInt()
                ) + ('0'..'9').associate { it.toString() to numericKeyColor }
            )
        }
    }

    /**
     * Genera el tema Material You dinámico.
     */
    private fun getDynamicTheme(context: Context): KeyboardTheme {
        val isDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        
        // Usamos los esquemas de Compose para obtener colores precisos de Material 3
        val colorScheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (isDark) dynamicDarkColorScheme(context)
            else dynamicLightColorScheme(context)
        } else {
            // Fallback si no hay soporte dinámico
            return getDefaultTheme(context)
        }
        val backgroundColor = if (isDark) {
            colorScheme.surfaceContainerLow.toArgb()
        } else {
            colorScheme.surfaceContainer.toArgb()
        }
        val keyBackgroundColor = if (isDark) {
            colorScheme.surfaceBright.toArgb()
        } else {
            colorScheme.surfaceContainerLowest.toArgb()
        }
        val actionKeyBackground = colorScheme.secondaryContainer.toArgb()
        val actionKeyTextColor = colorScheme.onSecondaryContainer.toArgb()
        val keyBackgroundPressedColor = colorScheme.surfaceContainerHighest.toArgb()
        val keyTextColor = colorScheme.onSurface.toArgb()
        val keyboardIconTint = colorScheme.onSurfaceVariant.toArgb()
        val keyShiftActiveColor = colorScheme.primary.toArgb()
        val colorOnPrimary = colorScheme.onPrimary.toArgb()

        return KeyboardTheme(
            id = "m3_dynamic",
            name = "Material 3 Dinámico",
            backgroundColor = backgroundColor,
            keyBackgroundColor = keyBackgroundColor,
            keyBackgroundPressedColor = keyBackgroundPressedColor,
            keyBackgroundSpecialColor = actionKeyBackground,
            keyStrokeColor = Color.TRANSPARENT,
            keyTextColor = keyTextColor,
            keySpecialTextColor = actionKeyTextColor,
            keyShiftActiveTextColor = colorOnPrimary,
            keyboardIconTint = keyboardIconTint,
            keyShiftActiveColor = keyShiftActiveColor,
            popupBackgroundColor = colorScheme.surfaceContainerHighest.toArgb(),
            popupTextColor = keyTextColor,
            popupSelectedBackgroundColor = keyShiftActiveColor,
            popupSelectedTextColor = colorOnPrimary,
            keyShiftInactiveColor = actionKeyBackground,
            deletePressedIconColor = colorScheme.error.toArgb(),
            individualKeyColors = mapOf(
                "ENTER" to actionKeyBackground,
                "DELETE" to actionKeyBackground,
                "SHIFT" to actionKeyBackground,
                "123" to actionKeyBackground,
                "?123" to actionKeyBackground,
                "→" to actionKeyBackground,
                "FONT_PAGE" to actionKeyBackground,
                "SYMBOL_PAGE" to actionKeyBackground,
                "EMOJI" to actionKeyBackground
            )
        )
    }

    suspend fun saveThemeSelection(context: Context, themeId: String) {
        context.dataStore.edit {
            it[KEYBOARD_THEME] = themeId
            it[AUTO_DAY_NIGHT_THEME_ENABLED] = false
        }
    }

    suspend fun saveAutoDayNightEnabled(context: Context, enabled: Boolean) {
        context.dataStore.edit {
            it[AUTO_DAY_NIGHT_THEME_ENABLED] = enabled
        }
        notifyDynamicColorsChanged()
    }

    suspend fun saveDayThemeId(context: Context, themeId: String) {
        context.dataStore.edit {
            it[DAY_THEME_ID] = themeId
        }
        notifyDynamicColorsChanged()
    }

    suspend fun saveNightThemeId(context: Context, themeId: String) {
        context.dataStore.edit {
            it[NIGHT_THEME_ID] = themeId
        }
        notifyDynamicColorsChanged()
    }

    suspend fun saveAppTheme(context: Context, theme: String) {
        cachedAppTheme = theme
        saveBootstrapValue(context, BOOTSTRAP_KEY_APP_THEME, theme)
        context.dataStore.edit { it[APP_THEME] = theme }
    }

    suspend fun saveAppLanguage(context: Context, lang: String) {
        cachedAppLanguage = lang
        saveBootstrapValue(context, BOOTSTRAP_KEY_APP_LANG, lang)
        context.dataStore.edit { it[APP_LANGUAGE] = lang }
    }

    private fun buildAllThemes(context: Context, customThemesJson: String): List<KeyboardTheme> {
        val themes = mutableListOf<KeyboardTheme>()
        themes.add(getDefaultTheme(context))
        themes.add(getThemeById(context, "light", null))
        themes.add(getThemeById(context, "dark", null))
        themes.add(getThemeById(context, "glass", null))
        themes.add(getThemeById(context, "m3_dynamic", null))
        themes.add(getThemeById(context, "linux", null))
        themes.addAll(curatedPredefinedThemes)

        val customThemes: List<KeyboardTheme> = try {
            json.decodeFromString(customThemesJson)
        } catch (_: Exception) { emptyList() }
        themes.addAll(customThemes)
        return themes
    }

    fun getAllThemesSync(context: Context): List<KeyboardTheme> =
        buildAllThemes(context, getPreferencesSync(context)[CUSTOM_THEMES] ?: "[]")

    fun getAllThemesFlow(context: Context): Flow<List<KeyboardTheme>> {
        val appContext = context.applicationContext ?: context
        val customJsonFlow = appContext.dataStore.data
            .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
            .map { prefs ->
                cachedPrefs = prefs
                prefs[CUSTOM_THEMES] ?: "[]"
            }
            .distinctUntilChanged()

        return combine(customJsonFlow, themeRefreshTrigger) { customJson, _ ->
            buildAllThemes(appContext, customJson)
        }
            .flowOn(Dispatchers.Default)
            .distinctUntilChanged()
    }

    suspend fun getAllThemes(context: Context): List<KeyboardTheme> = withContext(Dispatchers.IO) {
        val prefs = context.dataStore.data.first()
        cachedPrefs = prefs
        buildAllThemes(context, prefs[CUSTOM_THEMES] ?: "[]")
    }

    suspend fun saveCustomTheme(context: Context, theme: KeyboardTheme) {
        saveCustomThemesBatch(context, listOf(theme))
    }

    suspend fun saveCustomThemesBatch(context: Context, themes: List<KeyboardTheme>) {
        if (themes.isEmpty()) return
        context.dataStore.edit { prefs ->
            val customThemesJson = prefs[CUSTOM_THEMES] ?: "[]"
            val customThemes: MutableList<KeyboardTheme> = try {
                json.decodeFromString<List<KeyboardTheme>>(customThemesJson).toMutableList()
            } catch (_: Exception) { mutableListOf() }

            themes.forEach { theme ->
                val existingIndex = customThemes.indexOfFirst { it.id == theme.id }
                if (existingIndex >= 0) {
                    customThemes[existingIndex] = theme
                } else {
                    customThemes.add(theme)
                }
            }

            prefs[CUSTOM_THEMES] = json.encodeToString(customThemes)
        }
        cleanupOrphanedBackgroundImages(context)
    }

    suspend fun deleteCustomTheme(context: Context, themeId: String) {
        context.dataStore.edit { prefs ->
            val customThemesJson = prefs[CUSTOM_THEMES] ?: "[]"
            val customThemes: MutableList<KeyboardTheme> = try {
                json.decodeFromString<List<KeyboardTheme>>(customThemesJson).toMutableList()
            } catch (_: Exception) { mutableListOf() }

            customThemes.removeAll { it.id == themeId }

            prefs[CUSTOM_THEMES] = json.encodeToString(customThemes)
            if (prefs[KEYBOARD_THEME] == themeId) {
                prefs[KEYBOARD_THEME] = "default"
            }
        }
        cleanupOrphanedBackgroundImages(context)
    }

    private val backgroundCleanupMutex = Mutex()

    fun scheduleOrphanedBackgroundCleanup(context: Context) {
        val appCtx = context.applicationContext ?: context
        backgroundCacheScope.launch {
            cleanupOrphanedBackgroundImages(appCtx)
        }
    }

    suspend fun cleanupOrphanedBackgroundImages(
        context: Context,
        activeThemeImageUris: Set<String> = emptySet()
    ) = withContext(Dispatchers.IO) {
        backgroundCleanupMutex.withLock {
            try {
                val appCtx = context.applicationContext ?: context
                val prefs = appCtx.dataStore.data.first()
                val customThemesJson = prefs[CUSTOM_THEMES] ?: "[]"
                val customThemes: List<KeyboardTheme> = try {
                    json.decodeFromString(customThemesJson)
                } catch (_: Exception) { emptyList() }

                val referencedPaths = buildSet {
                    customThemes.mapNotNull { it.backgroundImageUri }.forEach { uriStr ->
                        uriStr.toUri().path?.let { add(it) }
                    }
                    activeThemeImageUris.forEach { uriStr ->
                        uriStr.toUri().path?.let { add(it) }
                    }
                }

                appCtx.filesDir.listFiles { file ->
                    file.isFile && file.name.startsWith("keyboard_bg_") && file.name.endsWith(".jpg")
                }?.forEach { file ->
                    if (file.absolutePath !in referencedPaths) {
                        file.delete()
                    }
                }
            } catch (_: Exception) {}
        }
    }

    fun loadBitmapFromUri(context: Context, uriString: String): Bitmap? {
        return try {
            val uri = uriString.toUri()

            // 1. Obtener dimensiones originales
            val options = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }

            // 2. Calcular inSampleSize para no exceder un tamaño razonable (ej. 1280px)
            val maxDim = 1280
            var inSampleSize = 1
            if ((options.outHeight > maxDim) || (options.outWidth > maxDim)) {
                val halfHeight = options.outHeight / 2
                val halfWidth = options.outWidth / 2
                while ((halfHeight / inSampleSize >= maxDim) || (halfWidth / inSampleSize >= maxDim)) {
                    inSampleSize *= 2
                }
            }

            // 3. Decodificar con el tamaño reducido
            val decodeOptions = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                BitmapFactory.decodeStream(inputStream, null, decodeOptions)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun blurBitmap(bitmap: Bitmap, radius: Float): Bitmap {
        if (radius <= 0) return bitmap

        val scale = if (radius > 15) 0.3f else 0.5f
        val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(1)

        val small = bitmap.scale(w, h, filter = true)
        val blurred = if (small !== bitmap && small.isMutable && small.config == Bitmap.Config.ARGB_8888) {
            small
        } else {
            val copied = small.copy(Bitmap.Config.ARGB_8888, true)
            if (copied == null) return small
            if (small !== bitmap) small.recycle()
            copied
        }

        val r = (radius * scale).toInt().coerceAtLeast(1)
        stackBlur(blurred, r)

        // Devolver el bitmap desenfocado en escala reducida: el escalado bilineal por GPU/Canvas
        // preserva la misma calidad visual suave ahorrando ~4x-11x de RAM.
        return blurred
    }

    private fun stackBlur(bitmap: Bitmap, radius: Int) {
        val w = bitmap.width
        val h = bitmap.height
        val pix = IntArray(w * h)
        bitmap.getPixels(pix, 0, w, 0, 0, w, h)

        val wm = w - 1
        val hm = h - 1
        val wh = w * h
        val div = radius + radius + 1

        val r = IntArray(wh)
        val g = IntArray(wh)
        val b = IntArray(wh)
        var rsum: Int; var gsum: Int; var bsum: Int
        var p: Int; var yp: Int; var yi: Int; var yw: Int

        val vmin = IntArray(maxOf(w, h))
        val vmax = IntArray(maxOf(w, h))

        val divSum = (radius + 1) * (radius + 1)
        val dv = IntArray(256 * divSum)
        for (i in 0 until 256 * divSum) {
            dv[i] = i / divSum
        }

        yw = 0
        yi = 0

        val stack = Array(div) { IntArray(3) }
        var stackpointer: Int; var stackstart: Int; var sir: IntArray; var rbs: Int
        val r1 = radius + 1
        var routsum: Int; var goutsum: Int; var boutsum: Int
        var rinsum: Int; var ginsum: Int; var binsum: Int

        for (y in 0 until h) {
            rinsum = 0; ginsum = 0; binsum = 0
            routsum = 0; goutsum = 0; boutsum = 0
            rsum = 0; gsum = 0; bsum = 0
            for (i in -radius..radius) {
                p = pix[yi + minOf(wm, maxOf(i, 0))]
                sir = stack[i + radius]
                sir[0] = (p shr 16) and 0xff
                sir[1] = (p shr 8) and 0xff
                sir[2] = p and 0xff
                rbs = r1 - abs(i)
                rsum += sir[0] * rbs
                gsum += sir[1] * rbs
                bsum += sir[2] * rbs
                if (i > 0) {
                    rinsum += sir[0]
                    ginsum += sir[1]
                    binsum += sir[2]
                } else {
                    routsum += sir[0]
                    goutsum += sir[1]
                    boutsum += sir[2]
                }
            }
            stackpointer = radius

            for (x in 0 until w) {
                r[yi] = dv[rsum]
                g[yi] = dv[gsum]
                b[yi] = dv[bsum]

                rsum -= routsum
                gsum -= goutsum
                bsum -= boutsum

                stackstart = stackpointer - radius + div
                sir = stack[stackstart % div]

                routsum -= sir[0]
                goutsum -= sir[1]
                boutsum -= sir[2]

                if (y == 0) {
                    vmax[x] = minOf(x + radius + 1, wm)
                }
                p = pix[yw + vmax[x]]

                sir[0] = (p shr 16) and 0xff
                sir[1] = (p shr 8) and 0xff
                sir[2] = p and 0xff

                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]

                rsum += rinsum
                gsum += ginsum
                bsum += binsum

                stackpointer = (stackpointer + 1) % div
                sir = stack[stackpointer % div]

                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]

                rinsum -= sir[0]
                ginsum -= sir[1]
                binsum -= sir[2]

                yi++
            }
            yw += w
        }

        for (x in 0 until w) {
            rinsum = 0; ginsum = 0; binsum = 0
            routsum = 0; goutsum = 0; boutsum = 0
            rsum = 0; gsum = 0; bsum = 0
            yp = -radius * w
            for (i in -radius..radius) {
                yi = maxOf(0, yp) + x
                sir = stack[i + radius]
                sir[0] = r[yi]
                sir[1] = g[yi]
                sir[2] = b[yi]
                rbs = r1 - abs(i)
                rsum += r[yi] * rbs
                gsum += g[yi] * rbs
                bsum += b[yi] * rbs
                if (i > 0) {
                    rinsum += sir[0]
                    ginsum += sir[1]
                    binsum += sir[2]
                } else {
                    routsum += sir[0]
                    goutsum += sir[1]
                    boutsum += sir[2]
                }
                if (i < hm) {
                    yp += w
                }
            }
            yi = x
            stackpointer = radius
            for (y in 0 until h) {
                pix[yi] = (0xff shl 24) or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum]
                rsum -= routsum
                gsum -= goutsum
                bsum -= boutsum
                stackstart = stackpointer - radius + div
                sir = stack[stackstart % div]
                routsum -= sir[0]
                goutsum -= sir[1]
                boutsum -= sir[2]
                if (x == 0) {
                    vmin[y] = minOf(y + r1, hm) * w
                }
                p = x + vmin[y]
                sir[0] = r[p]
                sir[1] = g[p]
                sir[2] = b[p]
                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]
                rsum += rinsum
                gsum += ginsum
                bsum += binsum
                stackpointer = (stackpointer + 1) % div
                sir = stack[stackpointer % div]
                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]
                rinsum -= sir[0]
                ginsum -= sir[1]
                binsum -= sir[2]
                yi += w
            }
        }
        bitmap.setPixels(pix, 0, w, 0, 0, w, h)
    }

    fun computeKeyboardAspectRatio(context: Context, hPref: Int = 50, ksPref: Int = 90, boPref: Int = 0): Float {
        val f = 0.7f + (hPref / 100f) * 0.6f
        val keyScale = ksPref / 100f

        val r = (1000f / 8.0f) / 1.73205f
        val rows = 4f
        val dr = r * keyScale
        val dry = dr * f
        val tp = r * 0.05f * f
        val keysHeight = tp + 2 * dry + rows * r * 1.5f * f + r * 0.15f * f

        val density = context.resources.displayMetrics.density
        val screenWidthPx = context.resources.displayMetrics.widthPixels
        val screenWidthDp = screenWidthPx / density

        val unitsPerDp = 1000f / screenWidthDp
        val suggestionsHeightUnits = 46f * unitsPerDp
        val bottomMarginUnits = boPref * unitsPerDp

        val totalHeight = keysHeight + suggestionsHeightUnits + bottomMarginUnits

        return 1000f / totalHeight
    }

    suspend fun getKeyboardAspectRatio(context: Context): Float = withContext(Dispatchers.IO) {
        val prefs = context.dataStore.data.first()
        val hPref = prefs[KEYBOARD_HEIGHT] ?: 50
        val layoutType = getLayoutType(prefs)
        val ksPref = getKeySizeForLayout(prefs, layoutType)
        val boPref = prefs[KEYBOARD_BOTTOM_OFFSET] ?: 0
        computeKeyboardAspectRatio(context, hPref, ksPref, boPref)
    }

    /**
     * Genera colores dinámicos basados en un Bitmap usando Palette.
     */
    fun extractDynamicTheme(bitmap: Bitmap, baseTheme: KeyboardTheme): KeyboardTheme {
        val palette = Palette.from(bitmap).generate()
        
        val isDarkImage = ColorUtils.calculateLuminance(palette.getDominantColor(Color.GRAY)) < 0.5
        
        // Colores de Palette (vibrant, muted, etc.)
        val dominant = palette.getDominantColor(if (isDarkImage) Color.BLACK else Color.WHITE)
        val vibrant = palette.getVibrantColor(dominant)
        val lightVibrant = palette.getLightVibrantColor(vibrant)
        val darkVibrant = palette.getDarkVibrantColor(vibrant)
        
        // Decidir colores según la luminancia de la imagen
        val keyBgColor = if (isDarkImage) {
            ColorUtils.blendARGB(dominant, Color.BLACK, 0.4f)
        } else {
            ColorUtils.blendARGB(dominant, Color.WHITE, 0.6f)
        }
        
        val textColor = if (isDarkImage) Color.WHITE else Color.BLACK
        val iconTint = if (isDarkImage) lightVibrant else darkVibrant
        
        // Color para el Shift activo (usamos un tono vibrante)
        val shiftActive = if (isDarkImage) lightVibrant else vibrant
        
        // Color para el ENTER (usamos un tono contrastado)
        val enterColor = if (isDarkImage) vibrant else darkVibrant

        return baseTheme.copy(
            backgroundColor = Color.TRANSPARENT,
            keyBackgroundColor = ColorUtils.setAlphaComponent(keyBgColor, 180),
            keyBackgroundPressedColor = ColorUtils.setAlphaComponent(keyBgColor, 230),
            keyBackgroundSpecialColor = ColorUtils.setAlphaComponent(keyBgColor, 200),
            keyTextColor = textColor,
            keyboardIconTint = iconTint,
            keyShiftActiveColor = shiftActive,
            keyShiftInactiveColor = ColorUtils.setAlphaComponent(keyBgColor, 200),
            popupBackgroundColor = ColorUtils.blendARGB(keyBgColor, if (isDarkImage) Color.BLACK else Color.WHITE, 0.2f),
            popupTextColor = textColor,
            popupSelectedBackgroundColor = shiftActive,
            popupSelectedTextColor = if (ColorUtils.calculateLuminance(shiftActive) > 0.5) Color.BLACK else Color.WHITE,
            individualKeyColors = mapOf(
                "ENTER" to enterColor,
                "DELETE" to "#E31212".toColorInt()
            ),
            isKeyTextColorCustom = true
        )
    }

    @Volatile
    private var cachedGlassEffectConfig: GlassEffectConfig? = null

    private fun parseGlassEffectConfig(prefs: Preferences): GlassEffectConfig {
        val enabled = prefs[GLASS_GLOBAL_ENABLED] ?: true
        val styleStr = prefs[GLASS_STYLE] ?: "LIQUID"
        val style = try { GlassStyle.valueOf(styleStr) } catch (_: Exception) { GlassStyle.LIQUID }
        val blurRadius = prefs[GLASS_BLUR_RADIUS] ?: 3f
        val vibrancy = prefs[GLASS_VIBRANCY] ?: 1.4f
        val lensHeight = prefs[GLASS_LENS_HEIGHT] ?: 0.38f
        val lensAmount = prefs[GLASS_LENS_AMOUNT] ?: 0.55f
        val surfaceOpacity = prefs[GLASS_SURFACE_OPACITY] ?: 0.80f
        val depthEffect = prefs[GLASS_DEPTH_EFFECT] ?: false
        val chromaticAberration = prefs[GLASS_CHROMATIC_ABERRATION] ?: false
        val gyroscopeHighlight = prefs[GLASS_GYROSCOPE_HIGHLIGHT] ?: true
        val gyroscopeSurfaceSheen = prefs[GLASS_GYROSCOPE_SURFACE_SHEEN] ?: false

        return GlassEffectConfig(
            globalEnabled = enabled,
            style = style,
            blurRadius = blurRadius,
            vibrancy = vibrancy,
            lensHeight = lensHeight,
            lensAmount = lensAmount,
            surfaceOpacity = surfaceOpacity,
            depthEffect = depthEffect,
            chromaticAberration = chromaticAberration,
            gyroscopeHighlightEnabled = gyroscopeHighlight,
            gyroscopeSurfaceSheenEnabled = gyroscopeSurfaceSheen
        )
    }

    private val defaultGlassConfig = GlassEffectConfig()
    private val _glassEffectConfigFlow = MutableStateFlow(defaultGlassConfig)
    private val glassConfigCollectorStarted = AtomicBoolean(false)

    fun observeGlassEffectConfig(context: Context): StateFlow<GlassEffectConfig> {
        cachedGlassEffectConfig?.let { current ->
            if (_glassEffectConfigFlow.value != current) {
                _glassEffectConfigFlow.value = current
            }
        }
        if (glassConfigCollectorStarted.compareAndSet(false, true)) {
            val appCtx = context.applicationContext ?: context
            backgroundCacheScope.launch {
                appCtx.dataStore.data
                    .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
                    .map { parseGlassEffectConfig(it) }
                    .distinctUntilChanged()
                    .collect { config ->
                        cachedGlassEffectConfig = config
                        _glassEffectConfigFlow.value = config
                    }
            }
        }
        return _glassEffectConfigFlow.asStateFlow()
    }

    fun getGlassEffectConfigSync(context: Context): GlassEffectConfig {
        cachedGlassEffectConfig?.let { return it }
        ensureAsyncWarmUp(context)
        return _glassEffectConfigFlow.value
    }

    fun getGlassEffectConfigFlow(context: Context): Flow<GlassEffectConfig> = context.dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { prefs -> parseGlassEffectConfig(prefs) }
        .distinctUntilChanged()
        .map { config ->
            cachedGlassEffectConfig = config
            _glassEffectConfigFlow.value = config
            config
        }
        .flowOn(Dispatchers.Default)

    suspend fun saveGlassEffectConfig(context: Context, config: GlassEffectConfig) {
        cachedGlassEffectConfig = config
        _glassEffectConfigFlow.value = config
        context.dataStore.edit { prefs ->
            prefs[GLASS_GLOBAL_ENABLED] = config.globalEnabled
            prefs[GLASS_STYLE] = config.style.name
            prefs[GLASS_BLUR_RADIUS] = config.blurRadius
            prefs[GLASS_VIBRANCY] = config.vibrancy
            prefs[GLASS_LENS_HEIGHT] = config.lensHeight
            prefs[GLASS_LENS_AMOUNT] = config.lensAmount
            prefs[GLASS_SURFACE_OPACITY] = config.surfaceOpacity
            prefs[GLASS_DEPTH_EFFECT] = config.depthEffect
            prefs[GLASS_CHROMATIC_ABERRATION] = config.chromaticAberration
            prefs[GLASS_GYROSCOPE_HIGHLIGHT] = config.gyroscopeHighlightEnabled
            prefs[GLASS_GYROSCOPE_SURFACE_SHEEN] = config.gyroscopeSurfaceSheenEnabled
        }
    }

    suspend fun setGlassStyle(context: Context, newStyle: GlassStyle) {
        var updatedConfig: GlassEffectConfig? = null
        context.dataStore.edit { prefs ->
            val current = parseGlassEffectConfig(prefs)
            if (current.style == newStyle) return@edit

            val newOpacity = when (newStyle) {
                GlassStyle.TRANSPARENT -> {
                    prefs[GLASS_PREVIOUS_LIQUID_OPACITY] = current.surfaceOpacity
                    0.90f
                }
                GlassStyle.LIQUID, GlassStyle.FROSTED -> {
                    val previousOpacity = prefs[GLASS_PREVIOUS_LIQUID_OPACITY]
                    prefs.remove(GLASS_PREVIOUS_LIQUID_OPACITY)
                    previousOpacity ?: current.surfaceOpacity
                }
            }
            prefs[GLASS_STYLE] = newStyle.name
            prefs[GLASS_SURFACE_OPACITY] = newOpacity
            updatedConfig = current.copy(style = newStyle, surfaceOpacity = newOpacity)
        }
        updatedConfig?.let {
            cachedGlassEffectConfig = it
            _glassEffectConfigFlow.value = it
        }
    }

    suspend fun resetGlassEffectConfig(context: Context) {
        cachedGlassEffectConfig = defaultGlassConfig
        _glassEffectConfigFlow.value = defaultGlassConfig
        context.dataStore.edit { prefs ->
            prefs.remove(GLASS_GLOBAL_ENABLED)
            prefs.remove(GLASS_STYLE)
            prefs.remove(GLASS_BLUR_RADIUS)
            prefs.remove(GLASS_VIBRANCY)
            prefs.remove(GLASS_LENS_HEIGHT)
            prefs.remove(GLASS_LENS_AMOUNT)
            prefs.remove(GLASS_SURFACE_OPACITY)
            prefs.remove(GLASS_PREVIOUS_LIQUID_OPACITY)
            prefs.remove(GLASS_DEPTH_EFFECT)
            prefs.remove(GLASS_CHROMATIC_ABERRATION)
            prefs.remove(GLASS_GYROSCOPE_HIGHLIGHT)
            prefs.remove(GLASS_GYROSCOPE_SURFACE_SHEEN)
        }
    }

    suspend fun resetDimensionsSettings(context: Context) {
        context.dataStore.edit { prefs ->
            prefs.remove(KEYBOARD_KEY_SIZE)
            prefs.remove(HEX_KEY_SIZE)
            prefs.remove(QWERTY_KEY_SIZE)
            prefs.remove(HEX_KEY_CORNER_RADIUS)
            prefs.remove(QWERTY_KEY_CORNER_RADIUS)
            prefs.remove(POPUP_SCALE)
            prefs.remove(HEX_POPUP_SCALE)
            prefs.remove(QWERTY_POPUP_SCALE)
        }
    }

    suspend fun resetAllSettings(context: Context) {
        cachedAppTheme = "system"
        cachedAppLanguage = "es"
        cachedGlassEffectConfig = defaultGlassConfig
        _glassEffectConfigFlow.value = defaultGlassConfig
        saveBootstrapValue(context, BOOTSTRAP_KEY_APP_THEME, "system")
        saveBootstrapValue(context, BOOTSTRAP_KEY_APP_LANG, "es")
        context.dataStore.edit { prefs ->
            prefs.remove(APP_THEME)
            prefs.remove(APP_LANGUAGE)
            prefs.remove(KEYBOARD_THEME)
            prefs.remove(AUTO_DAY_NIGHT_THEME_ENABLED)
            prefs.remove(DAY_THEME_ID)
            prefs.remove(NIGHT_THEME_ID)
            prefs.remove(KEYBOARD_LANGUAGE)
            prefs.remove(SECONDARY_LANGUAGE)
            prefs.remove(MULTILINGUAL_ENABLED)
            prefs.remove(KEYBOARD_LAYOUT_TYPE)
            prefs.remove(SHOW_NUMBER_ROW)
            prefs.remove(NUMBER_ROW_MODE)
            prefs.remove(KEYBOARD_VIBRATION)
            prefs.remove(KEYBOARD_VIBRATION_INTENSITY)
            prefs.remove(KEYBOARD_SOUND)
            prefs.remove(KEYBOARD_SOUND_VOLUME)
            prefs.remove(KEYBOARD_SOUND_PROFILE)
            prefs.remove(KEYBOARD_HEIGHT)
            prefs.remove(KEYBOARD_KEY_SIZE)
            prefs.remove(HEX_KEY_SIZE)
            prefs.remove(QWERTY_KEY_SIZE)
            prefs.remove(HEX_KEY_CORNER_RADIUS)
            prefs.remove(QWERTY_KEY_CORNER_RADIUS)
            prefs.remove(KEYBOARD_BOTTOM_OFFSET)
            prefs.remove(RESET_ON_CLOSE)
            prefs.remove(CLIPBOARD_AUTO_DELETE)
            prefs.remove(CLIPBOARD_EXPIRY_HOURS)
            prefs.remove(AUTO_COPY_SCREENSHOTS)
            prefs.remove(AUTO_CAPITALIZE)
            prefs.remove(AUTO_CORRECT)
            prefs.remove(GESTURE_TYPING_ENABLED)
            prefs.remove(N_SWIPE_ENYE_ENABLED)
            prefs.remove(SPACEBAR_CURSOR_CONTROL)
            prefs.remove(DOUBLE_SPACE_PERIOD)
            prefs.remove(UNDO_CORRECTION_ON_BACKSPACE)
            prefs.remove(SHOW_KEY_POPUP)
            prefs.remove(KEY_BOUNCE_ANIMATION)
            prefs.remove(SHOW_LONG_PRESS_INDICATORS)
            prefs.remove(POPUP_SCALE)
            prefs.remove(HEX_POPUP_SCALE)
            prefs.remove(QWERTY_POPUP_SCALE)
            prefs.remove(LONG_PRESS_DURATION)
            prefs.remove(FUNCTIONS_PANEL_ORDER)
            prefs.remove(SUGGESTIONS_BAR_SHORTCUTS)
            prefs.remove(FLOATING_KEYBOARD_ENABLED)
            prefs.remove(FLOATING_KEYBOARD_X)
            prefs.remove(FLOATING_KEYBOARD_Y)
            prefs.remove(FLOATING_KEYBOARD_SCALE)
            prefs.remove(AUTO_FLOATING_IN_MULTIWINDOW)
            prefs.remove(AUTO_FLOATING_IN_LANDSCAPE)
            prefs.remove(SPLIT_KEYBOARD_ENABLED)
            prefs.remove(ONE_HANDED_MODE)
            prefs.remove(GLASS_GLOBAL_ENABLED)
            prefs.remove(GLASS_STYLE)
            prefs.remove(GLASS_BLUR_RADIUS)
            prefs.remove(GLASS_VIBRANCY)
            prefs.remove(GLASS_LENS_HEIGHT)
            prefs.remove(GLASS_LENS_AMOUNT)
            prefs.remove(GLASS_SURFACE_OPACITY)
            prefs.remove(GLASS_PREVIOUS_LIQUID_OPACITY)
            prefs.remove(GLASS_DEPTH_EFFECT)
            prefs.remove(GLASS_CHROMATIC_ABERRATION)
            prefs.remove(GLASS_GYROSCOPE_HIGHLIGHT)
            prefs.remove(GLASS_GYROSCOPE_SURFACE_SHEEN)
            prefs.remove(CUSTOM_FONT_PATH)
        }
        notifyDynamicColorsChanged()
    }

    private val localizedResourcesCache = ConcurrentHashMap<String, Resources>()
    private val localeCache = ConcurrentHashMap<String, Locale>()

    fun getCachedLocale(langCode: String): Locale {
        val tag = langCode.ifEmpty { "es" }
        localeCache[tag]?.let { return it }
        val created = Locale.forLanguageTag(tag)
        return localeCache.putIfAbsent(tag, created) ?: created
    }

    fun clearLocalizedResourcesCache() {
        localizedResourcesCache.clear()
    }

    fun Context.getKeyboardString(@StringRes id: Int, langCode: String): String {
        val tag = langCode.ifEmpty { "es" }
        localizedResourcesCache[tag]?.let { return it.getString(id) }
        val appCtx = applicationContext ?: this
        val config = Configuration(appCtx.resources.configuration)
        config.setLocale(getCachedLocale(tag))
        val created = appCtx.createConfigurationContext(config).resources
        val res = localizedResourcesCache.putIfAbsent(tag, created) ?: created
        return res.getString(id)
    }

    fun getAppLanguageContext(context: Context): Context {
        val lang = cachedAppLanguage
            ?: readBootstrapValue(context, BOOTSTRAP_KEY_APP_LANG)?.also { cachedAppLanguage = it }
            ?: run {
                ensureAsyncWarmUp(context)
                "es"
            }
        if (lang.isEmpty()) return context
        val config = Configuration(context.resources.configuration)
        config.setLocale(getCachedLocale(lang))
        return context.createConfigurationContext(config)
    }
}
