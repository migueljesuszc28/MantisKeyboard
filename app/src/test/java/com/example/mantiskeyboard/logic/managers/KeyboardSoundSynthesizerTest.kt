package com.example.mantiskeyboard.logic.managers

import android.media.AudioManager
import com.example.mantiskeyboard.data.repository.ThemeUtils
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import kotlin.math.abs

class KeyboardSoundSynthesizerTest {

    @Test
    fun allCustomProfilesSynthesizeValidNonSilentWaveformsAndWavHeaders() {
        for (profile in KeyboardSoundSynthesizer.CUSTOM_PROFILES) {
            assertTrue("Expected custom profile: $profile", KeyboardSoundSynthesizer.isCustomProfile(profile))
            for (keyType in KeyboardSoundSynthesizer.KeySoundType.entries) {
                val samples = KeyboardSoundSynthesizer.synthesizePcm16(profile, keyType)
                assertTrue("Expected non-empty PCM for $profile/$keyType", samples.size >= 800)

                val peak = samples.maxOf { abs(it.toInt()) }
                assertTrue("Expected audible peak for $profile/$keyType, got $peak", peak > 15_000)

                val wav = KeyboardSoundSynthesizer.encodeWav(samples)
                assertEquals(44 + samples.size * 2, wav.size)
                assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
                assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
                assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
                assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
            }
        }
    }

    @Test
    fun keyTypesProduceDistinctWaveformsPerProfile() {
        for (profile in KeyboardSoundSynthesizer.CUSTOM_PROFILES) {
            val std = KeyboardSoundSynthesizer.synthesizePcm16(profile, KeyboardSoundSynthesizer.KeySoundType.STANDARD)
            val space = KeyboardSoundSynthesizer.synthesizePcm16(profile, KeyboardSoundSynthesizer.KeySoundType.SPACE)
            val del = KeyboardSoundSynthesizer.synthesizePcm16(profile, KeyboardSoundSynthesizer.KeySoundType.DELETE)
            val enter = KeyboardSoundSynthesizer.synthesizePcm16(profile, KeyboardSoundSynthesizer.KeySoundType.ENTER)

            assertFalse("STANDARD and SPACE should differ in $profile", std.contentEquals(space))
            assertFalse("STANDARD and DELETE should differ in $profile", std.contentEquals(del))
            assertFalse("STANDARD and ENTER should differ in $profile", std.contentEquals(enter))
        }
    }

    @Test
    fun ensureWavFileCachesCustomProfilesAndSkipsSystemProfile() {
        val tempDir = Files.createTempDirectory("mantis_sound_test").toFile()
        try {
            assertFalse(KeyboardSoundSynthesizer.isCustomProfile(ThemeUtils.SOUND_PROFILE_SYSTEM))
            assertNull(
                KeyboardSoundSynthesizer.ensureWavFile(
                    tempDir,
                    ThemeUtils.SOUND_PROFILE_SYSTEM,
                    KeyboardSoundSynthesizer.KeySoundType.STANDARD
                )
            )

            val wavFile = KeyboardSoundSynthesizer.ensureWavFile(
                tempDir,
                ThemeUtils.SOUND_PROFILE_MECHANICAL_THOCK,
                KeyboardSoundSynthesizer.KeySoundType.ENTER
            )
            assertNotNull(wavFile)
            assertTrue(wavFile!!.exists())
            val firstBytes = wavFile.readBytes()
            assertTrue(firstBytes.size > 44)

            val cachedFile = KeyboardSoundSynthesizer.ensureWavFile(
                tempDir,
                ThemeUtils.SOUND_PROFILE_MECHANICAL_THOCK,
                KeyboardSoundSynthesizer.KeySoundType.ENTER
            )
            assertEquals(wavFile.absolutePath, cachedFile?.absolutePath)
            assertArrayEquals(firstBytes, cachedFile!!.readBytes())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun systemProfileMapsAllFourNativeAndroidKeypressEffects() {
        assertEquals(
            AudioManager.FX_KEYPRESS_STANDARD,
            FeedbackManager.systemSoundEffectFor(KeyboardSoundSynthesizer.KeySoundType.STANDARD)
        )
        assertEquals(
            AudioManager.FX_KEYPRESS_SPACEBAR,
            FeedbackManager.systemSoundEffectFor(KeyboardSoundSynthesizer.KeySoundType.SPACE)
        )
        assertEquals(
            AudioManager.FX_KEYPRESS_DELETE,
            FeedbackManager.systemSoundEffectFor(KeyboardSoundSynthesizer.KeySoundType.DELETE)
        )
        assertEquals(
            AudioManager.FX_KEYPRESS_RETURN,
            FeedbackManager.systemSoundEffectFor(KeyboardSoundSynthesizer.KeySoundType.ENTER)
        )
    }
}
