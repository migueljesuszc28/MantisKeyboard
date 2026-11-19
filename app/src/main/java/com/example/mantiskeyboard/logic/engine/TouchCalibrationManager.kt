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
        private const val SAVE_INTERVAL_SAMPLES = 5
    }

    private data class CalibrationOffset(var x: Float = 0.0f, var y: Float = 0.0f)

    private val profiles = ConcurrentHashMap<String, CalibrationOffset>()
    private val sampleCounter = AtomicInteger(0)

    @Volatile
    var currentLayoutType: String = ThemeUtils.DEFAULT_LAYOUT_TYPE
        private set

    @Volatile
    var isFloatingMode: Boolean = false
        private set

    @Volatile
    private var currentAvgKeyPitch: Float = DEFAULT_PITCH_PX

    private fun activeProfileKey(layoutType: String = currentLayoutType, floating: Boolean = isFloatingMode): String {
        val base = layoutType.ifBlank { ThemeUtils.DEFAULT_LAYOUT_TYPE }
        return if (floating) "${base}_floating" else base
    }

    init {
        loadFromPrefs()
    }

    val offsetX: Float
        get() = profiles[activeProfileKey()]?.x ?: 0.0f

    val offsetY: Float
        get() = profiles[activeProfileKey()]?.y ?: 0.0f

    private fun maxOffsetPx(avgKeyPitch: Float): Float {
        return (avgKeyPitch * 0.35f).coerceIn(15.0f, 60.0f)
    }

    fun setLayoutType(layoutType: String) {
        currentLayoutType = layoutType.ifBlank { ThemeUtils.DEFAULT_LAYOUT_TYPE }
    }

    fun setFloatingMode(floating: Boolean) {
        isFloatingMode = floating
    }

    fun updateAvgKeyPitch(avgKeyPitch: Float) {
        if (avgKeyPitch > 10.0f) {
            currentAvgKeyPitch = avgKeyPitch
        }
    }

    /**
     * Ajusta las coordenadas brutas del toque del usuario aplicando el sesgo calibrado.
     */
    fun calibrate(x: Float, y: Float, layoutType: String = currentLayoutType): PointF {
        val key = activeProfileKey(layoutType, isFloatingMode)
        val profile = profiles[key]
        val ox = profile?.x ?: 0.0f
        val oy = profile?.y ?: 0.0f
        return PointF(x - ox, y - oy)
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

        val key = activeProfileKey(layoutType, isFloatingMode)
        val profile = profiles.getOrPut(key) { CalibrationOffset() }
        val updatedX: Float
        val updatedY: Float
        synchronized(profile) {
            val newOffsetX = (1f - ALPHA) * profile.x + ALPHA * dx
            val newOffsetY = (1f - ALPHA) * profile.y + ALPHA * dy

            profile.x = newOffsetX.coerceIn(-maxOffset, maxOffset)
            profile.y = newOffsetY.coerceIn(-maxOffset, maxOffset)
            updatedX = profile.x
            updatedY = profile.y
        }

        if (sampleCounter.incrementAndGet() % SAVE_INTERVAL_SAMPLES == 0) {
            saveProfileToPrefs(key, updatedX, updatedY)
        }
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
        } else if (layoutType == null && floating != null) {
            val keysToRemove = profiles.keys.filter { key ->
                if (floating) key.endsWith("_floating") else !key.endsWith("_floating")
            }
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
                        baseProfile != null && (if (floating) baseProfile.endsWith("_floating") else !baseProfile.endsWith("_floating"))
                    }
                    sp.edit {
                        prefKeysToRemove.forEach { remove(it) }
                    }
                }
            } catch (_: Exception) {}
        } else if (layoutType != null) {
            val targets = when (floating) {
                null -> listOf(activeProfileKey(layoutType, false), activeProfileKey(layoutType, true))
                else -> listOf(activeProfileKey(layoutType, floating))
            }
            targets.forEach { profiles.remove(it) }
            try {
                context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit {
                    targets.forEach { key ->
                        remove("${key}_x")
                        remove("${key}_y")
                    }
                }
            } catch (_: Exception) {}
        }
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
                    profiles[profileKey] = CalibrationOffset(x, y)
                }
            }
        } catch (_: Exception) {}
    }

    private fun saveProfileToPrefs(profileKey: String, x: Float, y: Float) {
        val ctx = context ?: return
        try {
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
                putFloat("${profileKey}_x", x)
                putFloat("${profileKey}_y", y)
            }
        } catch (_: Exception) {}
    }
}
