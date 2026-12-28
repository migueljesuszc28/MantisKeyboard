package com.example.mantiskeyboard.logic.managers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Message
import android.os.Process
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.ContextCompat
import com.example.mantiskeyboard.data.repository.ThemeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.pow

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
        val soundVolume: Float,
        val soundProfile: String
    )

    private data class PendingPreview(
        val gain: Float,
        val rate: Float
    )

    @Volatile private var appContextRef: Context? = null
    @Volatile private var vibrator: Vibrator? = null
    @Volatile private var audioManager: AudioManager? = null
    @Volatile private var cachedRingerMode: Int = AudioManager.RINGER_MODE_NORMAL

    @Volatile private var vibrationEnabled: Boolean = true
    @Volatile private var vibrationIntensity: Int = 30
    @Volatile private var soundEnabled: Boolean = true
    @Volatile private var soundVolume: Float = 0.5f
    @Volatile private var soundProfile: String = ThemeUtils.DEFAULT_SOUND_PROFILE
    @Volatile private var isInitialized = false

    private const val MSG_VIBRATE = 1
    private const val MSG_IDLE_RELEASE_SOUND_POOL = 2
    private const val SOUND_POOL_IDLE_RELEASE_MS = 45_000L

    private val managerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val feedbackThread: HandlerThread by lazy {
        HandlerThread("MantisFeedback", Process.THREAD_PRIORITY_URGENT_AUDIO).apply { start() }
    }
    private val feedbackHandler: Handler by lazy {
        object : Handler(feedbackThread.looper) {
            override fun handleMessage(msg: Message) {
                when (msg.what) {
                    MSG_VIBRATE -> {
                        val effect = msg.obj as? VibrationEffect ?: return
                        try {
                            vibrator?.vibrate(effect)
                        } catch (_: Exception) {}
                    }
                    MSG_IDLE_RELEASE_SOUND_POOL -> {
                        releaseSoundPool()
                    }
                }
            }
        }
    }

    @Volatile private var primitiveClickSupported = false
    @Volatile private var primitiveTickSupported = false
    @Volatile private var primitiveLowTickSupported = false

    private val effectCacheLock = Any()
    @Volatile private var cachedIntensityForEffects: Int = -1
    @Volatile private var cachedEffects: Array<VibrationEffect?> = arrayOfNulls(HapticType.entries.size)

    private val soundPoolLock = Any()
    @Volatile private var soundPool: SoundPool? = null
    private val loadedSoundIds = ConcurrentHashMap<String, Int>()
    private val readySoundIds: MutableSet<Int> = Collections.newSetFromMap(ConcurrentHashMap())
    private val loadingProfiles: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val pendingPreviewPlays = ConcurrentHashMap<Int, PendingPreview>()
    private val pitchVariationCounter = AtomicInteger(0)
    private val pitchRates = floatArrayOf(0.975f, 0.99f, 1.0f, 1.012f, 1.025f)

    fun initialize(context: Context) {
        if (isInitialized) return
        synchronized(this) {
            if (isInitialized) return
            val appContext = context.applicationContext ?: context
            appContextRef = appContext

            val resolvedVibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vibratorManager?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator = resolvedVibrator
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audioManager = am
            cachedRingerMode = am?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
            try {
                val ringerReceiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: Intent?) {
                        val mode = intent?.getIntExtra(
                            AudioManager.EXTRA_RINGER_MODE,
                            audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
                        ) ?: AudioManager.RINGER_MODE_NORMAL
                        cachedRingerMode = mode
                    }
                }
                ContextCompat.registerReceiver(
                    appContext,
                    ringerReceiver,
                    IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
            } catch (_: Exception) {}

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
                            soundVolume = (prefs[ThemeUtils.KEYBOARD_SOUND_VOLUME] ?: 50) / 100f,
                            soundProfile = ThemeUtils.getSoundProfile(prefs)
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
                        soundProfile = cfg.soundProfile
                        if (cfg.soundEnabled && KeyboardSoundSynthesizer.isCustomProfile(cfg.soundProfile)) {
                            unloadUnusedProfiles(keepPrimary = cfg.soundProfile)
                            preloadProfileAsync(appContext, cfg.soundProfile)
                        } else {
                            releaseSoundPool()
                        }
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

    private fun getOrCreateSoundPool(): SoundPool {
        soundPool?.let { return it }
        synchronized(soundPoolLock) {
            soundPool?.let { return it }
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val created = SoundPool.Builder()
                .setMaxStreams(6)
                .setAudioAttributes(attrs)
                .build()
            created.setOnLoadCompleteListener { pool, sampleId, status ->
                if (status == 0) {
                    readySoundIds.add(sampleId)
                    pendingPreviewPlays.remove(sampleId)?.let { pending ->
                        pool.play(sampleId, pending.gain, pending.gain, 1, 0, pending.rate)
                    }
                } else {
                    pendingPreviewPlays.remove(sampleId)
                }
            }
            soundPool = created
            return created
        }
    }

    private fun soundKey(profileId: String, keyType: KeyboardSoundSynthesizer.KeySoundType): String =
        "${profileId}_${keyType.name}"

    private fun unloadUnusedProfiles(keepPrimary: String?, keepSecondary: String? = null) {
        synchronized(soundPoolLock) {
            val pool = soundPool ?: return
            val iterator = loadedSoundIds.entries.iterator()
            while (iterator.hasNext()) {
                val (key, sampleId) = iterator.next()
                val keepByPrimary = keepPrimary != null && key.startsWith("${keepPrimary}_")
                val keepBySecondary = keepSecondary != null && key.startsWith("${keepSecondary}_")
                if (!keepByPrimary && !keepBySecondary) {
                    iterator.remove()
                    readySoundIds.remove(sampleId)
                    pendingPreviewPlays.remove(sampleId)
                    try {
                        pool.unload(sampleId)
                    } catch (_: Exception) {}
                }
            }
        }
    }

    fun onKeyboardHidden() {
        if (!isInitialized) return
        feedbackHandler.removeMessages(MSG_IDLE_RELEASE_SOUND_POOL)
        feedbackHandler.sendEmptyMessageDelayed(MSG_IDLE_RELEASE_SOUND_POOL, SOUND_POOL_IDLE_RELEASE_MS)
    }

    fun releaseSoundPool() {
        if (isInitialized) {
            feedbackHandler.removeMessages(MSG_IDLE_RELEASE_SOUND_POOL)
        }
        synchronized(soundPoolLock) {
            val pool = soundPool
            soundPool = null
            loadedSoundIds.clear()
            readySoundIds.clear()
            pendingPreviewPlays.clear()
            loadingProfiles.clear()
            try {
                pool?.release()
            } catch (_: Exception) {}
        }
    }

    private fun preloadProfileAsync(
        context: Context,
        profileId: String,
        previewKeyType: KeyboardSoundSynthesizer.KeySoundType? = null,
        previewGain: Float = 0f
    ) {
        if (!KeyboardSoundSynthesizer.isCustomProfile(profileId)) return
        val appCtx = context.applicationContext ?: context
        val alreadyAllLoaded = KeyboardSoundSynthesizer.KeySoundType.entries.all {
            loadedSoundIds.containsKey(soundKey(profileId, it))
        }
        if (alreadyAllLoaded) {
            if (previewKeyType != null && previewGain > 0f) {
                val sid = loadedSoundIds[soundKey(profileId, previewKeyType)]
                val pool = soundPool
                if (sid != null && pool != null) {
                    if (readySoundIds.contains(sid)) {
                        pool.play(sid, previewGain, previewGain, 1, 0, 1.0f)
                    } else {
                        pendingPreviewPlays[sid] = PendingPreview(previewGain, 1.0f)
                    }
                }
            }
            return
        }
        if (!loadingProfiles.add(profileId) && previewKeyType == null) return

        managerScope.launch {
            try {
                val activeProfile = soundProfile
                unloadUnusedProfiles(
                    keepPrimary = profileId,
                    keepSecondary = activeProfile.takeIf { soundEnabled && KeyboardSoundSynthesizer.isCustomProfile(it) }
                )
                val pool = getOrCreateSoundPool()
                val cacheRoot = appCtx.cacheDir
                for (keyType in KeyboardSoundSynthesizer.KeySoundType.entries) {
                    val mapKey = soundKey(profileId, keyType)
                    val existingId = loadedSoundIds[mapKey]
                    val soundId = if (existingId != null) {
                        existingId
                    } else {
                        val wavFile = KeyboardSoundSynthesizer.ensureWavFile(cacheRoot, profileId, keyType)
                        if (wavFile != null && wavFile.exists()) {
                            synchronized(soundPoolLock) {
                                if (soundPool !== pool) {
                                    0
                                } else {
                                    val loaded = pool.load(wavFile.absolutePath, 1)
                                    if (loaded > 0) {
                                        loadedSoundIds[mapKey] = loaded
                                    }
                                    loaded
                                }
                            }
                        } else {
                            0
                        }
                    }
                    if (previewKeyType == keyType && previewGain > 0f && soundId > 0) {
                        if (readySoundIds.contains(soundId)) {
                            pool.play(soundId, previewGain, previewGain, 1, 0, 1.0f)
                        } else {
                            pendingPreviewPlays[soundId] = PendingPreview(previewGain, 1.0f)
                        }
                    }
                }
            } catch (_: Exception) {
                // Fallback seguro: si falla caché o audio, se usará el sonido del sistema
            } finally {
                loadingProfiles.remove(profileId)
            }
        }
    }

    private fun perceptualGain(volume: Float): Float {
        val clamped = volume.coerceIn(0f, 1f)
        if (clamped <= 0f) return 0f
        return (0.14f + 0.86f * clamped.pow(1.45f)).coerceIn(0f, 1f)
    }

    internal fun systemSoundEffectFor(soundType: KeyboardSoundSynthesizer.KeySoundType): Int = when (soundType) {
        KeyboardSoundSynthesizer.KeySoundType.SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR
        KeyboardSoundSynthesizer.KeySoundType.DELETE -> AudioManager.FX_KEYPRESS_DELETE
        KeyboardSoundSynthesizer.KeySoundType.ENTER -> AudioManager.FX_KEYPRESS_RETURN
        KeyboardSoundSynthesizer.KeySoundType.STANDARD -> AudioManager.FX_KEYPRESS_STANDARD
    }

    fun triggerFeedback(
        context: Context,
        type: HapticType = HapticType.KEY_CLICK,
        soundType: KeyboardSoundSynthesizer.KeySoundType? = null
    ) {
        if (!isInitialized) initialize(context)
        triggerVibration(context, type)
        val resolvedSoundType = soundType ?: when (type) {
            HapticType.DELETE -> KeyboardSoundSynthesizer.KeySoundType.DELETE
            else -> KeyboardSoundSynthesizer.KeySoundType.STANDARD
        }
        triggerSound(context, resolvedSoundType)
    }

    fun triggerVibration(context: Context, type: HapticType = HapticType.KEY_CLICK) {
        if (!isInitialized) initialize(context)

        val intensity = vibrationIntensity
        if ((!vibrationEnabled) || (intensity <= 0)) return
        if (vibrator == null) return

        val effect = getOrCreateEffect(type, intensity)
        // Coalesce pending clicks on dedicated high-priority audio/haptic thread to keep Main Thread IPC-free
        feedbackHandler.removeMessages(MSG_VIBRATE)
        feedbackHandler.sendMessage(feedbackHandler.obtainMessage(MSG_VIBRATE, effect))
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
        val clamped = intensity.coerceIn(1, 100)
        val duration = when (type) {
            HapticType.KEY_CLICK -> (6L + (clamped * 9L) / 100L).coerceIn(6L, 15L)
            HapticType.LONG_PRESS -> (12L + (clamped * 16L) / 100L).coerceIn(12L, 28L)
            HapticType.DELETE -> (5L + (clamped * 7L) / 100L).coerceIn(5L, 12L)
            HapticType.TICK -> (4L + (clamped * 5L) / 100L).coerceIn(4L, 9L)
        }
        val amplitude = (clamped * 2.55).toInt().coerceIn(1, 255)
        return VibrationEffect.createOneShot(duration, amplitude)
    }

    fun triggerSound(
        context: Context,
        soundType: KeyboardSoundSynthesizer.KeySoundType = KeyboardSoundSynthesizer.KeySoundType.STANDARD
    ) {
        if (!isInitialized) initialize(context)
        val volume = soundVolume
        if (!soundEnabled || volume <= 0f) return

        if (cachedRingerMode != AudioManager.RINGER_MODE_NORMAL) {
            return
        }

        feedbackHandler.removeMessages(MSG_IDLE_RELEASE_SOUND_POOL)

        val profile = soundProfile
        if (!KeyboardSoundSynthesizer.isCustomProfile(profile)) {
            val fx = systemSoundEffectFor(soundType)
            feedbackHandler.post {
                try {
                    audioManager?.playSoundEffect(fx, volume)
                } catch (_: Exception) {}
            }
            return
        }

        val pool = soundPool
        val sid = loadedSoundIds[soundKey(profile, soundType)]
        if (pool != null && sid != null && readySoundIds.contains(sid)) {
            val gain = perceptualGain(volume)
            val rate = if (soundType == KeyboardSoundSynthesizer.KeySoundType.STANDARD) {
                val idx = (pitchVariationCounter.getAndIncrement() and 0x7FFFFFFF) % pitchRates.size
                pitchRates[idx]
            } else {
                1.0f
            }
            feedbackHandler.post {
                try {
                    pool.play(sid, gain, gain, 1, 0, rate)
                } catch (_: Exception) {}
            }
        } else {
            preloadProfileAsync(appContextRef ?: context, profile)
            val fx = systemSoundEffectFor(soundType)
            feedbackHandler.post {
                try {
                    audioManager?.playSoundEffect(fx, volume)
                } catch (_: Exception) {}
            }
        }
    }

    /**
     * Reproduce una muestra del perfil seleccionado desde Ajustes.
     */
    fun previewSoundProfile(
        context: Context,
        profileId: String,
        soundType: KeyboardSoundSynthesizer.KeySoundType = KeyboardSoundSynthesizer.KeySoundType.STANDARD
    ) {
        if (!isInitialized) initialize(context)
        val previewVol = soundVolume.coerceAtLeast(0.55f)
        if (!KeyboardSoundSynthesizer.isCustomProfile(profileId)) {
            audioManager?.playSoundEffect(systemSoundEffectFor(soundType), previewVol)
            return
        }
        val gain = perceptualGain(previewVol)
        preloadProfileAsync(
            context = appContextRef ?: context,
            profileId = profileId,
            previewKeyType = soundType,
            previewGain = gain
        )
    }
}
