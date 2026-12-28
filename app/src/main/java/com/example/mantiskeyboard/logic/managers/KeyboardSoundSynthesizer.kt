package com.example.mantiskeyboard.logic.managers

import com.example.mantiskeyboard.data.repository.ThemeUtils
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Sintetizador PCM/WAV determinista para perfiles de sonido de teclas de baja latencia.
 * Genera clips cortos (22–145 ms, 44.1 kHz, 16-bit mono) optimizados para [android.media.SoundPool].
 */
object KeyboardSoundSynthesizer {
    const val SAMPLE_RATE = 44100
    private const val CACHE_DIR_NAME = "mantis_key_sounds_v1"

    enum class KeySoundType {
        STANDARD,
        SPACE,
        DELETE,
        ENTER
    }

    val CUSTOM_PROFILES: List<String> = listOf(
        ThemeUtils.SOUND_PROFILE_MECHANICAL_THOCK,
        ThemeUtils.SOUND_PROFILE_MECHANICAL_CLICKY,
        ThemeUtils.SOUND_PROFILE_TYPEWRITER,
        ThemeUtils.SOUND_PROFILE_SOFT_POP,
        ThemeUtils.SOUND_PROFILE_WATER_DROP
    )

    fun isCustomProfile(profileId: String): Boolean = profileId in CUSTOM_PROFILES

    private val synthesisLock = Any()

    fun ensureWavFile(cacheRootDir: File, profileId: String, keyType: KeySoundType): File? {
        if (!isCustomProfile(profileId)) return null
        val soundDir = File(cacheRootDir, CACHE_DIR_NAME)
        val target = File(soundDir, "${profileId}_${keyType.name.lowercase()}.wav")
        if (target.exists() && target.length() > 44L) {
            return target
        }

        synchronized(synthesisLock) {
            if (!soundDir.exists()) soundDir.mkdirs()
            if (target.exists() && target.length() > 44L) {
                return target
            }
            val samples = synthesizePcm16(profileId, keyType)
            val wavBytes = encodeWav(samples)
            val temp = File(soundDir, "${target.name}.tmp")
            temp.writeBytes(wavBytes)
            if (!temp.renameTo(target)) {
                target.writeBytes(wavBytes)
                temp.delete()
            }
            return target
        }
    }

    internal fun synthesizePcm16(profileId: String, keyType: KeySoundType): ShortArray {
        val raw = when (profileId) {
            ThemeUtils.SOUND_PROFILE_MECHANICAL_THOCK -> synthesizeMechanicalThock(keyType)
            ThemeUtils.SOUND_PROFILE_MECHANICAL_CLICKY -> synthesizeMechanicalClicky(keyType)
            ThemeUtils.SOUND_PROFILE_TYPEWRITER -> synthesizeTypewriter(keyType)
            ThemeUtils.SOUND_PROFILE_SOFT_POP -> synthesizeSoftPop(keyType)
            ThemeUtils.SOUND_PROFILE_WATER_DROP -> synthesizeWaterDrop(keyType)
            else -> synthesizeMechanicalThock(keyType)
        }
        return normalizeAndQuantize(raw)
    }

    internal fun encodeWav(samples: ShortArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val dataSize = samples.size * 2
        val totalSize = 36 + dataSize
        val out = ByteArrayOutputStream(44 + dataSize)

        fun writeAscii(text: String) {
            for (ch in text) out.write(ch.code)
        }
        fun writeIntLE(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }
        fun writeShortLE(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
        }

        writeAscii("RIFF")
        writeIntLE(totalSize)
        writeAscii("WAVE")
        writeAscii("fmt ")
        writeIntLE(16) // PCM chunk size
        writeShortLE(1) // PCM linear
        writeShortLE(1) // Mono
        writeIntLE(sampleRate)
        writeIntLE(sampleRate * 2) // Byte rate
        writeShortLE(2) // Block align
        writeShortLE(16) // Bits per sample
        writeAscii("data")
        writeIntLE(dataSize)
        for (s in samples) {
            writeShortLE(s.toInt())
        }
        return out.toByteArray()
    }

    private fun synthesizeMechanicalThock(keyType: KeySoundType): FloatArray {
        val durationMs = when (keyType) {
            KeySoundType.SPACE -> 52
            KeySoundType.ENTER -> 48
            KeySoundType.DELETE -> 36
            KeySoundType.STANDARD -> 40
        }
        val n = (SAMPLE_RATE * durationMs) / 1000
        val out = FloatArray(n)
        val rng = Random(1001 + keyType.ordinal * 31)

        val (fStart, fEnd, bodyFreq, clickFreq, decayMs) = when (keyType) {
            KeySoundType.SPACE -> FloatArray5(245f, 148f, 540f, 1650f, 16.5f)
            KeySoundType.ENTER -> FloatArray5(290f, 180f, 680f, 2000f, 15.0f)
            KeySoundType.DELETE -> FloatArray5(385f, 255f, 940f, 2400f, 11.0f)
            KeySoundType.STANDARD -> FloatArray5(335f, 210f, 820f, 2100f, 12.5f)
        }

        val clickFilter = BiquadBandpass(clickFreq, 1.5f)
        val knockFilter = BiquadBandpass(bodyFreq, 2.4f)
        var phase = 0.0
        var bodyPhase = 0.0

        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val tMs = t * 1000.0
            val u = i.toDouble() / n

            // Resonancia grave tipo carcasa/PBT "thock" con caída rápida de tono
            val instFreq = fEnd + (fStart - fEnd) * exp(-tMs / 6.5)
            phase += 2.0 * PI * instFreq / SAMPLE_RATE
            val lowBody = sin(phase) * exp(-tMs / decayMs)

            // Cuerpo medio del golpe del keycap
            bodyPhase += 2.0 * PI * bodyFreq / SAMPLE_RATE
            val midKnock = sin(bodyPhase) * exp(-tMs / (decayMs * 0.45)) * 0.42

            // Transitorio inicial suave (contacto del vástago)
            val noise = (rng.nextFloat() * 2f - 1f)
            val filteredClick = clickFilter.process(noise) * exp(-tMs / 2.2) * 0.55
            val filteredBody = knockFilter.process(noise) * exp(-tMs / 5.5) * 0.30

            val attack = (tMs / 0.8).coerceIn(0.0, 1.0)
            val tailFade = if (u > 0.82) (1.0 - (u - 0.82) / 0.18).coerceIn(0.0, 1.0) else 1.0
            val sample = (lowBody * 0.95 + midKnock + filteredClick + filteredBody) * attack * tailFade
            out[i] = tanh(sample * 1.15).toFloat()
        }
        return out
    }

    private fun synthesizeMechanicalClicky(keyType: KeySoundType): FloatArray {
        val durationMs = when (keyType) {
            KeySoundType.SPACE -> 44
            KeySoundType.ENTER -> 42
            KeySoundType.DELETE -> 32
            KeySoundType.STANDARD -> 34
        }
        val n = (SAMPLE_RATE * durationMs) / 1000
        val out = FloatArray(n)
        val rng = Random(2002 + keyType.ordinal * 37)

        val (snapFreq, bodyFreq, thudFreq, secondDelayMs) = when (keyType) {
            KeySoundType.SPACE -> FloatArray4(2750f, 1080f, 255f, 3.0f)
            KeySoundType.ENTER -> FloatArray4(3100f, 1260f, 295f, 2.8f)
            KeySoundType.DELETE -> FloatArray4(4100f, 1520f, 370f, 2.1f)
            KeySoundType.STANDARD -> FloatArray4(3650f, 1380f, 330f, 2.4f)
        }

        val snapFilter = BiquadBandpass(snapFreq, 2.3f)
        val clackFilter = BiquadBandpass(bodyFreq, 2.0f)
        var thudPhase = 0.0
        var clackPhase = 0.0

        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val tMs = t * 1000.0
            val u = i.toDouble() / n
            val noise = (rng.nextFloat() * 2f - 1f)

            // Chasquido táctil agudo inicial (click bar / jacket)
            val clickSnap = snapFilter.process(noise) * exp(-tMs / 1.9) * 1.25

            // Segundo impacto al tocar fondo (ligeramente desplazado)
            val t2 = (tMs - secondDelayMs).coerceAtLeast(0.0)
            val hit2Gate = if (tMs >= secondDelayMs) 1.0 else 0.0
            clackPhase += 2.0 * PI * bodyFreq / SAMPLE_RATE
            thudPhase += 2.0 * PI * thudFreq / SAMPLE_RATE

            val bottomClack = (clackFilter.process(noise) * 0.75 + sin(clackPhase) * 0.35) *
                exp(-t2 / 4.2) * hit2Gate
            val housingThud = sin(thudPhase) * exp(-t2 / 9.5) * 0.50 * hit2Gate

            val attack = (tMs / 0.35).coerceIn(0.0, 1.0)
            val tailFade = if (u > 0.80) (1.0 - (u - 0.80) / 0.20).coerceIn(0.0, 1.0) else 1.0
            val sample = (clickSnap + bottomClack + housingThud) * attack * tailFade
            out[i] = tanh(sample * 1.2).toFloat()
        }
        return out
    }

    private fun synthesizeTypewriter(keyType: KeySoundType): FloatArray {
        val durationMs = when (keyType) {
            KeySoundType.ENTER -> 145
            KeySoundType.SPACE -> 54
            KeySoundType.DELETE -> 34
            KeySoundType.STANDARD -> 42
        }
        val n = (SAMPLE_RATE * durationMs) / 1000
        val out = FloatArray(n)
        val rng = Random(3003 + keyType.ordinal * 41)

        val strikeFilter = BiquadBandpass(
            when (keyType) {
                KeySoundType.SPACE -> 1450f
                KeySoundType.DELETE -> 2850f
                else -> 2400f
            },
            2.1f
        )

        var p1 = 0.0
        var p2 = 0.0
        var p3 = 0.0
        var pThump = 0.0
        var bell1 = 0.0
        var bell2 = 0.0

        val (m1, m2, m3, thumpF) = when (keyType) {
            KeySoundType.SPACE -> FloatArray4(980f, 1820f, 3150f, 225f)
            KeySoundType.DELETE -> FloatArray4(2350f, 3890f, 5420f, 410f)
            KeySoundType.ENTER -> FloatArray4(1780f, 3190f, 4920f, 320f)
            KeySoundType.STANDARD -> FloatArray4(1920f, 3410f, 5180f, 365f)
        }

        for (i in 0 until n) {
            val tMs = (i.toDouble() / SAMPLE_RATE) * 1000.0
            val u = i.toDouble() / n
            val noise = (rng.nextFloat() * 2f - 1f)

            p1 += 2.0 * PI * m1 / SAMPLE_RATE
            p2 += 2.0 * PI * m2 / SAMPLE_RATE
            p3 += 2.0 * PI * m3 / SAMPLE_RATE
            pThump += 2.0 * PI * thumpF / SAMPLE_RATE

            val metal = (sin(p1) * 0.45 * exp(-tMs / 7.5)) +
                (sin(p2) * 0.30 * exp(-tMs / 5.0)) +
                (sin(p3) * 0.18 * exp(-tMs / 3.2))
            val strike = strikeFilter.process(noise) * exp(-tMs / 3.0) * 1.15
            val platen = sin(pThump) * exp(-tMs / 9.0) * 0.55

            var bell = 0.0
            if (keyType == KeySoundType.ENTER) {
                // Campanilla sutil de retorno de carro
                val tb = (tMs - 8.0).coerceAtLeast(0.0)
                if (tMs >= 8.0) {
                    bell1 += 2.0 * PI * 2349.3 / SAMPLE_RATE
                    bell2 += 2.0 * PI * 4698.6 / SAMPLE_RATE
                    val bellAttack = (tb / 3.0).coerceIn(0.0, 1.0)
                    bell = (sin(bell1) * 0.32 * exp(-tb / 52.0) +
                        sin(bell2) * 0.12 * exp(-tb / 26.0)) * bellAttack
                }
            }

            val attack = (tMs / 0.4).coerceIn(0.0, 1.0)
            val tailFade = if (u > 0.85) (1.0 - (u - 0.85) / 0.15).coerceIn(0.0, 1.0) else 1.0
            val sample = (metal + strike + platen + bell) * attack * tailFade
            out[i] = tanh(sample * 1.1).toFloat()
        }
        return out
    }

    private fun synthesizeSoftPop(keyType: KeySoundType): FloatArray {
        val durationMs = when (keyType) {
            KeySoundType.SPACE -> 32
            KeySoundType.ENTER -> 36
            KeySoundType.DELETE -> 24
            KeySoundType.STANDARD -> 26
        }
        val n = (SAMPLE_RATE * durationMs) / 1000
        val out = FloatArray(n)

        val (fStart, fEnd) = when (keyType) {
            KeySoundType.SPACE -> 250.0 to 430.0
            KeySoundType.ENTER -> 410.0 to 720.0
            KeySoundType.DELETE -> 540.0 to 295.0 // caída sutil hacia abajo al borrar
            KeySoundType.STANDARD -> 385.0 to 670.0
        }

        var phase = 0.0
        var phase2 = 0.0
        for (i in 0 until n) {
            val u = i.toDouble() / n
            val instFreq = fStart + (fEnd - fStart) * u.pow(0.75)
            phase += 2.0 * PI * instFreq / SAMPLE_RATE
            phase2 += 2.0 * PI * (instFreq * 2.0) / SAMPLE_RATE

            val env = sin(PI * u).pow(0.85) * exp(-u * 2.1)
            val sample = (sin(phase) + 0.16 * sin(phase2)) * env
            out[i] = sample.toFloat()
        }
        return out
    }

    private fun synthesizeWaterDrop(keyType: KeySoundType): FloatArray {
        val durationMs = when (keyType) {
            KeySoundType.SPACE -> 44
            KeySoundType.ENTER -> 50
            KeySoundType.DELETE -> 26
            KeySoundType.STANDARD -> 34
        }
        val n = (SAMPLE_RATE * durationMs) / 1000
        val out = FloatArray(n)

        val (fStart, fEnd) = when (keyType) {
            KeySoundType.SPACE -> 360.0 to 940.0
            KeySoundType.ENTER -> 470.0 to 1360.0
            KeySoundType.DELETE -> 760.0 to 1560.0
            KeySoundType.STANDARD -> 560.0 to 1460.0
        }

        var phase = 0.0
        var overtonePhase = 0.0
        for (i in 0 until n) {
            val u = i.toDouble() / n
            // Curva ascendente rápida inspirada en resonancia de burbuja Minnaert
            val instFreq = fStart * (fEnd / fStart).pow(u.pow(0.72))
            phase += 2.0 * PI * instFreq / SAMPLE_RATE
            overtonePhase += 2.0 * PI * (instFreq * 2.03) / SAMPLE_RATE

            val attack = (u / 0.08).coerceIn(0.0, 1.0)
            val env = attack * exp(-u * 3.6) * sin(PI * u.coerceIn(0.0, 1.0)).pow(0.35)
            val sample = (sin(phase) + 0.13 * sin(overtonePhase)) * env
            out[i] = sample.toFloat()
        }
        return out
    }

    private fun normalizeAndQuantize(raw: FloatArray): ShortArray {
        var peak = 0f
        for (v in raw) {
            val a = abs(v)
            if (a > peak) peak = a
        }
        val gain = if (peak > 1e-5f) (0.86f / peak) else 0f
        val out = ShortArray(raw.size)
        for (i in raw.indices) {
            val scaled = (raw[i] * gain * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i] = scaled.toShort()
        }
        return out
    }

    private data class FloatArray4(val a: Float, val b: Float, val c: Float, val d: Float)
    private data class FloatArray5(val a: Float, val b: Float, val c: Float, val d: Float, val e: Float)

    /** Filtro pasa-banda biquad ligero para modelar transitorios mecánicos sin ruido áspero. */
    private class BiquadBandpass(centerFreqHz: Float, q: Float) {
        private val b0: Double
        private val b2: Double
        private val a1: Double
        private val a2: Double
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        init {
            val w0 = 2.0 * PI * centerFreqHz.coerceIn(80f, SAMPLE_RATE * 0.45f) / SAMPLE_RATE
            val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.25f))
            val a0 = 1.0 + alpha
            b0 = alpha / a0
            b2 = -alpha / a0
            a1 = (-2.0 * cos(w0)) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun process(input: Float): Double {
            val x0 = input.toDouble()
            val y0 = b0 * x0 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = x0
            y2 = y1
            y1 = y0
            return y0
        }
    }
}
