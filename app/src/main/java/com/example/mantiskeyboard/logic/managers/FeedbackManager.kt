package com.example.mantiskeyboard.logic.managers

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.example.mantiskeyboard.data.repository.ThemeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

object FeedbackManager {
    enum class HapticType {
        KEY_CLICK,
        LONG_PRESS,
        DELETE,
        TICK
    }

    private data class FeedbackPrefs(
        val vibrationEnabled: Boolean,
        val vibrationIntensity: Int,
        val soundEnabled: Boolean,
        val soundVolume: Float
    )

    @Volatile private var vibrator: Vibrator? = null
    @Volatile private var audioManager: AudioManager? = null

    @Volatile private var vibrationEnabled: Boolean = true
    @Volatile private var vibrationIntensity: Int = 30
    @Volatile private var soundEnabled: Boolean = true
    @Volatile private var soundVolume: Float = 0.5f
    @Volatile private var isInitialized = false

    private val managerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile private var primitiveClickSupported = false
    @Volatile private var primitiveTickSupported = false
    @Volatile private var primitiveLowTickSupported = false

    private val effectCacheLock = Any()
    @Volatile private var cachedIntensityForEffects: Int = -1
    @Volatile private var cachedEffects: Array<VibrationEffect?> = arrayOfNulls(HapticType.entries.size)

    fun initialize(context: Context) {
        if (isInitialized) return
        synchronized(this) {
            if (isInitialized) return
            val appContext = context.applicationContext ?: context

            val resolvedVibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vibratorManager?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator = resolvedVibrator
            audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                resolvedVibrator?.let { v ->
                    val supported = v.arePrimitivesSupported(
                        VibrationEffect.Composition.PRIMITIVE_CLICK,
                        VibrationEffect.Composition.PRIMITIVE_TICK,
                        VibrationEffect.Composition.PRIMITIVE_LOW_TICK
                    )
                    if (supported.size >= 3) {
                        primitiveClickSupported = supported[0]
                        primitiveTickSupported = supported[1]
                        primitiveLowTickSupported = supported[2]
                    }
                }
            }

            managerScope.launch {
                ThemeUtils.getDataStore(appContext).data
                    .map { prefs ->
                        FeedbackPrefs(
                            vibrationEnabled = prefs[ThemeUtils.KEYBOARD_VIBRATION] ?: true,
                            vibrationIntensity = prefs[ThemeUtils.KEYBOARD_VIBRATION_INTENSITY] ?: 30,
                            soundEnabled = prefs[ThemeUtils.KEYBOARD_SOUND] ?: true,
                            soundVolume = (prefs[ThemeUtils.KEYBOARD_SOUND_VOLUME] ?: 50) / 100f
                        )
                    }
                    .distinctUntilChanged()
                    .collect { cfg ->
                        vibrationEnabled = cfg.vibrationEnabled
                        if (vibrationIntensity != cfg.vibrationIntensity) {
                            vibrationIntensity = cfg.vibrationIntensity
                            invalidateEffectCache()
                        }
                        soundEnabled = cfg.soundEnabled
                        soundVolume = cfg.soundVolume
                    }
            }

            isInitialized = true
        }
    }

    private fun invalidateEffectCache() {
        synchronized(effectCacheLock) {
            cachedIntensityForEffects = -1
            cachedEffects = arrayOfNulls(HapticType.entries.size)
        }
    }

    fun triggerFeedback(context: Context, type: HapticType = HapticType.KEY_CLICK) {
        if (!isInitialized) initialize(context)
        triggerVibration(context, type)
        triggerSound(context)
    }

    fun triggerVibration(context: Context, type: HapticType = HapticType.KEY_CLICK) {
        if (!isInitialized) initialize(context)

        val intensity = vibrationIntensity
        if ((!vibrationEnabled) || (intensity <= 0)) return

        val v = vibrator ?: return
        val effect = getOrCreateEffect(type, intensity)
        v.vibrate(effect)
    }

    private fun getOrCreateEffect(type: HapticType, intensity: Int): VibrationEffect {
        val currentCached = cachedEffects
        if (cachedIntensityForEffects == intensity) {
            currentCached[type.ordinal]?.let { return it }
        }
        synchronized(effectCacheLock) {
            if (cachedIntensityForEffects != intensity) {
                cachedEffects = arrayOfNulls(HapticType.entries.size)
                cachedIntensityForEffects = intensity
            }
            cachedEffects[type.ordinal]?.let { return it }
            val created = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                createModernEffect(type, intensity)
            } else {
                createFallbackEffect(type, intensity)
            }
            cachedEffects[type.ordinal] = created
            return created
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
    private fun createModernEffect(type: HapticType, intensity: Int): VibrationEffect {
        val baseIntensity = intensity / 100f
        val adjustedIntensity = (0.3f + baseIntensity * 0.7f).coerceIn(0.1f, 1f)

        val isSupported = when (type) {
            HapticType.KEY_CLICK, HapticType.LONG_PRESS -> primitiveClickSupported
            HapticType.DELETE -> primitiveTickSupported
            HapticType.TICK -> primitiveLowTickSupported
        }

        if (!isSupported) {
            return createFallbackEffect(type, intensity)
        }

        val composition = VibrationEffect.startComposition()
        when (type) {
            HapticType.KEY_CLICK -> {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, adjustedIntensity)
            }
            HapticType.LONG_PRESS -> {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, (adjustedIntensity * 1.2f).coerceAtMost(1f))
                if (primitiveTickSupported) {
                    composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, adjustedIntensity, 20)
                }
            }
            HapticType.DELETE -> {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, adjustedIntensity)
            }
            HapticType.TICK -> {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, adjustedIntensity)
            }
        }
        return composition.compose()
    }

    private fun createFallbackEffect(type: HapticType, intensity: Int): VibrationEffect {
        val duration = when (type) {
            HapticType.KEY_CLICK -> intensity.toLong().coerceAtLeast(1)
            HapticType.LONG_PRESS -> (intensity * 1.5).toLong().coerceAtLeast(1)
            HapticType.DELETE -> (intensity * 0.8).toLong().coerceAtLeast(1)
            HapticType.TICK -> (intensity * 0.5).toLong().coerceAtLeast(1)
        }
        val amplitude = (intensity * 2.55).toInt().coerceIn(1, 255)
        return VibrationEffect.createOneShot(duration, amplitude)
    }

    fun triggerSound(context: Context) {
        if (!isInitialized) initialize(context)
        if (!soundEnabled) return

        audioManager?.playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD, soundVolume)
    }
}
