package com.example.mantiskeyboard.logic.engine

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class UserDictionaryAndPatternLearningTest {

    @After
    fun tearDown() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        File(context.filesDir, "user_dict.txt").delete()
        File(context.filesDir, "user_dict.txt.tmp").delete()
        File(context.filesDir, "user_dict.txt.bak").delete()
        File(context.filesDir, "learned_ngrams.json").delete()
        File(context.filesDir, "learned_ngrams.json.tmp").delete()
        File(context.filesDir, "learned_ngrams.json.bak").delete()
    }

    @Test
    fun userDictionary_atomicSaveAndReloadPreservesWordsWithoutTempFiles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dict = UserDictionary(context)
        dict.addUserWord("MantisKey")
        dict.saveUserDictionaryNow()

        assertTrue(File(context.filesDir, "user_dict.txt").exists())
        assertFalse(File(context.filesDir, "user_dict.txt.tmp").exists())
        assertFalse(File(context.filesDir, "user_dict.txt.bak").exists())

        val reloaded = UserDictionary(context)
        reloaded.loadUserDictionary()
        assertTrue(reloaded.contains("mantiskey"))
    }

    @Test
    fun patternLearningManager_atomicSaveAndReloadPreservesNgrams() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = PatternLearningManager(context)
        // Wait briefly for async init loadFromDisk() to settle
        Thread.sleep(200)
        repeat(3) {
            manager.recordSequence("alpha", "beta", "mantis")
        }
        manager.flushPendingSave(blocking = true)

        assertTrue(File(context.filesDir, "learned_ngrams.json").exists())
        assertFalse(File(context.filesDir, "learned_ngrams.json.tmp").exists())
        assertFalse(File(context.filesDir, "learned_ngrams.json.bak").exists())

        val reloaded = PatternLearningManager(context)
        var predictions: List<Pair<String, Double>> = emptyList()
        val deadline = System.currentTimeMillis() + 3000L
        while (System.currentTimeMillis() < deadline) {
            predictions = reloaded.predictNextWords("alpha", "beta", limit = 3, language = "es", includeFallbacks = false)
            if (predictions.any { it.first == "mantis" }) break
            Thread.sleep(25)
        }
        assertTrue("Expected 'mantis' in reloaded n-gram predictions", predictions.any { it.first == "mantis" })
        assertEquals("mantis", predictions.first().first)
    }

    @Test
    fun userDictionary_persistsPendingCountsAcrossReloadWithoutPrematurePromotion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dict = UserDictionary(context)
        assertEquals(1, dict.recordWordCount("neologismo"))
        assertFalse(dict.contains("neologismo"))
        assertFalse(dict.getUserWords().contains("neologismo"))
        dict.saveUserDictionaryNow()

        val reloaded = UserDictionary(context)
        reloaded.loadUserDictionary()
        assertFalse("Pending count=1 must not be promoted prematurely", reloaded.contains("neologismo"))
        assertFalse(reloaded.getUserWords().contains("neologismo"))
        assertEquals(1, reloaded.getWordCount("neologismo"))
        assertEquals(2, reloaded.recordWordCount("neologismo"))
    }

    @Test
    fun userDictionary_preservesCapitalizationAndHigherFrequencyWhenBoosted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dict = UserDictionary(context)
        dict.addUserWord("MantisPro", frequency = 800, immediateSave = true)
        dict.addUserWord("mantispro", frequency = 175, immediateSave = true)

        assertTrue(dict.getUserWords().contains("MantisPro"))
        dict.readLock { root ->
            var node: UserDictionary.TrieNode? = root
            for (ch in "mantispro") {
                node = node?.children?.get(ch)
            }
            assertEquals(800, node?.frequency)
        }
    }

    @Test
    fun patternLearningManager_preservesMidSentenceProperCaseAndBalancesOneOffBigram() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = PatternLearningManager(context)
        Thread.sleep(200)

        manager.recordSequence(null, "hola", "Mantis")
        val singlePred = manager.predictNextWords(null, "hola", limit = 5, language = "es", includeFallbacks = false)
        val mantisEntryOnce = singlePred.firstOrNull { it.first == "Mantis" }
        assertTrue("Proper case 'Mantis' should be preserved when typed mid-sentence: $singlePred", mantisEntryOnce != null)
        assertTrue("1-off local bigram should stay below strong binary bigram scale (<50): ${mantisEntryOnce?.second}", (mantisEntryOnce?.second ?: 999.0) < 50.0)

        repeat(2) {
            manager.recordSequence(null, "hola", "Mantis")
        }
        val repeatedPred = manager.predictNextWords(null, "hola", limit = 5, language = "es", includeFallbacks = false)
        val mantisEntryRepeated = repeatedPred.firstOrNull { it.first == "Mantis" }
        assertTrue("Repeated user bigram (3x) should surpass binary bigram scale (>90): ${mantisEntryRepeated?.second}", (mantisEntryRepeated?.second ?: 0.0) > 90.0)
    }

    @Test
    fun userDictionary_rejectsAndPurgesNumericEntriesWhilePreservingEmailsAndWords() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.filesDir, "user_dict.txt")
        val now = System.currentTimeMillis()
        file.writeText(
            listOf(
                "2026|175|$now|3",
                "100|110|$now|2",
                "10:30|110|$now|2",
                "1.500|0|$now|1",
                "miguel98@gmail.com|380|$now|1",
                "MantisKey|380|$now|1"
            ).joinToString("\n")
        )

        val dict = UserDictionary(context)
        dict.loadUserDictionary()

        assertFalse("Pure number '2026' must be purged on load", dict.contains("2026"))
        assertFalse("Pure number '100' must be purged on load", dict.contains("100"))
        assertFalse("Time token '10:30' must be purged on load", dict.contains("10:30"))
        assertEquals("Pending number '1.500' must be purged on load", 0, dict.getWordCount("1.500"))
        assertTrue("Email with digits must be preserved", dict.contains("miguel98@gmail.com"))
        assertTrue("Valid word must be preserved", dict.contains("mantiskey"))

        // Attempting to add or count pure numbers directly must be ignored
        dict.addUserWord("9999", frequency = 380, immediateSave = true)
        assertEquals(0, dict.recordWordCount("12345"))
        assertFalse(dict.contains("9999"))
        assertFalse(dict.contains("12345"))

        // Disk file should have been rewritten without purged numeric entries
        val persistedText = file.readText()
        assertFalse("Purged numbers should not remain in user_dict.txt", persistedText.contains("2026|"))
        assertFalse("Purged numbers should not remain in user_dict.txt", persistedText.contains("10:30|"))
        assertTrue("Valid email should remain persisted", persistedText.contains("miguel98@gmail.com|"))
    }

    @Test
    fun userDictionary_evictOldAutoLearnedWords_preservesManualWords() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.filesDir, "user_dict.txt")
        val oldTs = System.currentTimeMillis() - (90L * 24 * 3600 * 1000L)
        file.writeText(
            listOf(
                "ManualCustom|380|$oldTs|0",
                "AutoOld|150|$oldTs|1"
            ).joinToString("\n")
        )

        val dict = UserDictionary(context)
        dict.loadUserDictionary()
        dict.evictOldAutoLearnedWords(maxAgeMs = 60L * 24 * 3600 * 1000L)

        assertTrue("Manually added word must survive auto-learned eviction", dict.contains("manualcustom"))
        assertFalse("Old low-count auto-learned word must be evicted", dict.contains("autoold"))
    }
}
