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
}
