package com.example.mantiskeyboard.logic.engine

import android.content.Context
import android.graphics.PointF
import androidx.core.content.edit
import com.example.mantiskeyboard.data.repository.ThemeUtils
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * Gestor de calibración biomecánica táctil adaptativa estilo Gboard.
 * Registra los sesgos sistemáticos por distribución y modo (anclado o flotante),
 * y los persiste de forma ligera en SharedPreferences para no perder el aprendizaje.
 */
class TouchCalibrationManager(private val context: Context? = null) {

    companion object {
        private const val ALPHA = 0.05f // Factor de suavizado exponencial (EMA)
        private const val DEFAULT_PITCH_PX = 100.0f
        private const val PREFS_NAME = "mantis_touch_calibration"
        private const val SAVE_INTERVAL_SAMPLES = 25
    }

    private data class CalibrationOffset(val x: Float = 0.0f, val y: Float = 0.0f, val samples: Int = 0)

    private data class CachedProfileKeys(
        val layoutType: String,
        val floating: Boolean,
        val landscape: Boolean,
        val baseKey: String,
        val leftKey: String,
        val rightKey: String
    )

    private val profiles = ConcurrentHashMap<String, CalibrationOffset>()
    private val sampleCounter = AtomicInteger(0)

    @Volatile
    var currentLayoutType: String = ThemeUtils.DEFAULT_LAYOUT_TYPE
        private set

    @Volatile
    var isFloatingMode: Boolean = false
        private set

    @Volatile
    var isLandscapeMode: Boolean = false
        private set

    @Volatile
    private var currentAvgKeyPitch: Float = DEFAULT_PITCH_PX

    @Volatile
    private var keyboardCenterX: Float? = null

    @Volatile
    private var cachedKeys: CachedProfileKeys = buildProfileKeys(
        ThemeUtils.DEFAULT_LAYOUT_TYPE,
        floating = false,
        landscape = false
    )

    private fun buildProfileKeys(layoutType: String, floating: Boolean, landscape: Boolean): CachedProfileKeys {
        val base = layoutType.ifBlank { ThemeUtils.DEFAULT_LAYOUT_TYPE }
        val orientSuffix = if (landscape) "_land" else ""
        val floatSuffix = if (floating) "_floating" else ""
        val baseKey = "${base}${orientSuffix}${floatSuffix}"
        return CachedProfileKeys(
            layoutType = base,
            floating = floating,
            landscape = landscape,
            baseKey = baseKey,
            leftKey = "${baseKey}_L",
            rightKey = "${baseKey}_R"
        )
    }

    private fun resolveProfileKeys(
        layoutType: String = currentLayoutType,
        floating: Boolean = isFloatingMode,
        landscape: Boolean = isLandscapeMode
    ): CachedProfileKeys {
        val base = layoutType.ifBlank { ThemeUtils.DEFAULT_LAYOUT_TYPE }
        val current = cachedKeys
        if (current.layoutType == base && current.floating == floating && current.landscape == landscape) {
            return current
        }
        return buildProfileKeys(base, floating, landscape)
    }

    private fun activeProfileKey(
        layoutType: String = currentLayoutType,
        floating: Boolean = isFloatingMode,
        landscape: Boolean = isLandscapeMode
    ): String = resolveProfileKeys(layoutType, floating, landscape).baseKey

    @Volatile
    private var isLoaded: Boolean = false

    fun ensureLoaded() {
        if (isLoaded) return
        synchronized(this) {
            if (isLoaded) return
            loadFromPrefs()
            isLoaded = true
        }
    }

    val offsetX: Float
        get() = profiles[activeProfileKey()]?.x ?: 0.0f

    val offsetY: Float
        get() = profiles[activeProfileKey()]?.y ?: 0.0f

    private fun maxOffsetPx(avgKeyPitch: Float): Float {
        return (avgKeyPitch * 0.35f).coerceIn(15.0f, 60.0f)
    }

    fun setLayoutType(layoutType: String) {
        val normalized = layoutType.ifBlank { ThemeUtils.DEFAULT_LAYOUT_TYPE }
        currentLayoutType = normalized
        cachedKeys = buildProfileKeys(normalized, isFloatingMode, isLandscapeMode)
    }

    fun setFloatingMode(floating: Boolean) {
        isFloatingMode = floating
        cachedKeys = buildProfileKeys(currentLayoutType, floating, isLandscapeMode)
    }

    fun setLandscapeMode(landscape: Boolean) {
        isLandscapeMode = landscape
        cachedKeys = buildProfileKeys(currentLayoutType, isFloatingMode, landscape)
    }

    fun updateAvgKeyPitch(avgKeyPitch: Float) {
        if (avgKeyPitch > 10.0f) {
            currentAvgKeyPitch = avgKeyPitch
        }
    }

    fun updateKeyboardCenterX(centerX: Float?) {
        keyboardCenterX = centerX
    }

    /**
     * Ajusta las coordenadas brutas del toque del usuario aplicando el sesgo calibrado
     * (combinando el perfil general con el perfil de zona izquierda/derecha cuando está disponible).
     */
    fun calibrate(x: Float, y: Float, layoutType: String = currentLayoutType): PointF {
        val keys = resolveProfileKeys(layoutType, isFloatingMode, isLandscapeMode)
        val baseProfile = profiles[keys.baseKey]
        val center = keyboardCenterX
        val zoneProfile = if (center != null) {
            profiles[if (x < center) keys.leftKey else keys.rightKey]
        } else {
            null
        }

        val ox: Float
        val oy: Float
        if (zoneProfile != null && zoneProfile.samples >= 2) {
            ox = zoneProfile.x
            oy = zoneProfile.y
        } else {
            ox = baseProfile?.x ?: 0.0f
            oy = baseProfile?.y ?: 0.0f
        }
        return PointF(x - ox, y - oy)
    }

    private fun updateProfileOffset(key: String, dx: Float, dy: Float, maxOffset: Float): Pair<Float, Float> {
        val updated = profiles.compute(key) { _, prev ->
            val cur = prev ?: CalibrationOffset()
            val newOffsetX = ((1f - ALPHA) * cur.x + ALPHA * dx).coerceIn(-maxOffset, maxOffset)
            val newOffsetY = ((1f - ALPHA) * cur.y + ALPHA * dy).coerceIn(-maxOffset, maxOffset)
            CalibrationOffset(newOffsetX, newOffsetY, cur.samples + 1)
        }!!
        return updated.x to updated.y
    }

    /**
     * Registra una pulsación confirmada y actualiza la estimación del sesgo del usuario.
     */
    fun registerTouchSample(
        touchX: Float,
        touchY: Float,
        keyCenterX: Float,
        keyCenterY: Float,
        layoutType: String = currentLayoutType,
        avgKeyPitch: Float = currentAvgKeyPitch
    ) {
        val maxOffset = maxOffsetPx(avgKeyPitch)
        val dx = touchX - keyCenterX
        val dy = touchY - keyCenterY

        // Ignorar muestras extremadamente alejadas (posibles toques accidentales)
        if (abs(dx) > maxOffset * 2.5f || abs(dy) > maxOffset * 2.5f) return

        val keys = resolveProfileKeys(layoutType, isFloatingMode, isLandscapeMode)
        val baseKey = keys.baseKey
        val (updatedX, updatedY) = updateProfileOffset(baseKey, dx, dy, maxOffset)

        val center = keyboardCenterX
        val zKey = if (center != null) (if (keyCenterX < center) keys.leftKey else keys.rightKey) else null
        val zoneUpdated = if (zKey != null) updateProfileOffset(zKey, dx, dy, maxOffset) else null

        if (sampleCounter.incrementAndGet() % SAVE_INTERVAL_SAMPLES == 0) {
            saveProfilesBatchToPrefs(baseKey, updatedX, updatedY, zKey, zoneUpdated)
        }
    }

    private fun saveProfilesBatchToPrefs(
        baseKey: String,
        baseX: Float,
        baseY: Float,
        zoneKey: String?,
        zoneUpdated: Pair<Float, Float>?
    ) {
        val ctx = context ?: return
        try {
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
                putFloat("${baseKey}_x", baseX)
                putFloat("${baseKey}_y", baseY)
                if (zoneKey != null && zoneUpdated != null) {
                    putFloat("${zoneKey}_x", zoneUpdated.first)
                    putFloat("${zoneKey}_y", zoneUpdated.second)
                }
            }
        } catch (_: Exception) {}
    }

    private fun matchesFilter(profileKey: String, layoutType: String?, floating: Boolean?): Boolean {
        val strippedZone = profileKey.removeSuffix("_L").removeSuffix("_R")
        val isFloatKey = strippedZone.endsWith("_floating")
        if (floating != null && isFloatKey != floating) return false
        if (layoutType != null) {
            val base = layoutType.ifBlank { ThemeUtils.DEFAULT_LAYOUT_TYPE }
            val strippedFloat = strippedZone.removeSuffix("_floating")
            val strippedOrient = strippedFloat.removeSuffix("_land")
            if (strippedOrient != base) return false
        }
        return true
    }

    /**
     * Restablece la calibración al estado inicial sin sesgo.
     */
    fun reset(layoutType: String? = null, floating: Boolean? = null) {
        if (layoutType == null && floating == null) {
            profiles.clear()
            try {
                context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit { clear() }
            } catch (_: Exception) {}
            return
        }

        val keysToRemove = profiles.keys.filter { matchesFilter(it, layoutType, floating) }
        keysToRemove.forEach { profiles.remove(it) }
        try {
            val prefs = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs?.let { sp ->
                val prefKeysToRemove = sp.all.keys.filter { prefKey ->
                    val baseProfile = when {
                        prefKey.endsWith("_x") -> prefKey.removeSuffix("_x")
                        prefKey.endsWith("_y") -> prefKey.removeSuffix("_y")
                        else -> null
                    }
                    baseProfile != null && matchesFilter(baseProfile, layoutType, floating)
                }
                if (prefKeysToRemove.isNotEmpty()) {
                    sp.edit {
                        prefKeysToRemove.forEach { remove(it) }
                    }
                }
            }
        } catch (_: Exception) {}
    }

    private fun loadFromPrefs() {
        val ctx = context ?: return
        try {
            val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val all = prefs.all
            val keys = all.keys.mapNotNull { k ->
                when {
                    k.endsWith("_x") -> k.removeSuffix("_x")
                    k.endsWith("_y") -> k.removeSuffix("_y")
                    else -> null
                }
            }.toSet()
            for (profileKey in keys) {
                val x = prefs.getFloat("${profileKey}_x", 0f)
                val y = prefs.getFloat("${profileKey}_y", 0f)
                if (x != 0f || y != 0f) {
                    val loadedSamples = if (profileKey.endsWith("_L") || profileKey.endsWith("_R")) 2 else 0
                    profiles[profileKey] = CalibrationOffset(x, y, samples = loadedSamples)
                }
            }
        } catch (_: Exception) {}
    }
}
