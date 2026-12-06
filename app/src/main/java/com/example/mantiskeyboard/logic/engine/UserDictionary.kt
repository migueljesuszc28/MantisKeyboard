package com.example.mantiskeyboard.logic.engine

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Gestiona el diccionario del usuario en memoria (Trie), el conteo de aprendizaje
 * y la persistencia atómica en disco sin bloqueos en el hilo principal.
 */
class UserDictionary(private val context: Context) {

    companion object {
        private const val MAX_ENTRIES = 5000
        private const val DEBOUNCE_DELAY_MS = 1000L
        private const val USER_DICT_FILE = "user_dict.txt"
    }

    class TrieNode {
        val children = mutableMapOf<Char, TrieNode>()
        var frequency: Int = 0
        var isWord: Boolean = false
        var isUserWord: Boolean = false
        var originalWord: String? = null
    }

    data class UserWordEntry(val word: String, val timestamp: Long)

    val root = TrieNode()
    private val rwLock = ReentrantReadWriteLock()

    private val userWordsMap = LinkedHashMap<String, UserWordData>()
    private val wordCounts = mutableMapOf<String, Int>()

    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var saveJob: Job? = null

    data class UserWordData(
        val frequency: Int,
        val timestamp: Long,
        val originalWord: String = ""
    )

    fun loadUserDictionary() {
        rwLock.write {
            root.children.clear()
            userWordsMap.clear()
            wordCounts.clear()

            val file = File(context.filesDir, USER_DICT_FILE)
            if (file.exists()) {
                val baseTime = System.currentTimeMillis() - 1000000L
                file.readLines().forEachIndexed { index, line ->
                    if (line.isBlank()) return@forEachIndexed
                    val parts = unescapeLine(line)
                    if (parts.isNotEmpty()) {
                        val rawWord = parts[0].trim()
                        val word = rawWord.lowercase()
                        if (word.isNotEmpty()) {
                            val freq = parts.getOrNull(1)?.toIntOrNull() ?: 200
                            val timestamp = parts.getOrNull(2)?.toLongOrNull() ?: (baseTime + index * 1000L)
                            val count = parts.getOrNull(3)?.toIntOrNull() ?: 0

                            insertLocked(word, freq, isUser = true, originalWord = rawWord)
                            userWordsMap[word] = UserWordData(freq, timestamp, originalWord = rawWord)
                            if (count > 0) {
                                wordCounts[word] = count
                            }
                        }
                    }
                }
            }
        }
        evictOldAutoLearnedWords()
    }

    fun saveUserDictionaryDebounced() {
        saveJob?.cancel()
        saveJob = ioScope.launch {
            delay(DEBOUNCE_DELAY_MS)
            saveUserDictionaryNow()
        }
    }

    fun saveUserDictionaryNow() {
        val entriesSnapshot = rwLock.read {
            userWordsMap.entries.map { (word, data) ->
                val count = wordCounts[word] ?: 0
                Quadruple(data.originalWord.ifEmpty { word }, data.frequency, data.timestamp, count)
            }
        }

        try {
            val targetFile = File(context.filesDir, USER_DICT_FILE)
            val tempFile = File(context.filesDir, "$USER_DICT_FILE.tmp")

            tempFile.bufferedWriter().use { writer ->
                entriesSnapshot.forEach { (word, freq, timestamp, count) ->
                    writer.write(escapeLine(word, freq, timestamp, count))
                    writer.newLine()
                }
            }

            if (tempFile.exists()) {
                if (targetFile.exists()) targetFile.delete()
                tempFile.renameTo(targetFile)
            }
        } catch (e: Exception) {
            Log.e("UserDictionary", "Error guardando diccionario de usuario: ${e.message}")
        }
    }

    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    fun addUserWord(word: String, frequency: Int = 800, immediateSave: Boolean = true) {
        val trimmed = word.trim()
        val w = trimmed.lowercase()
        if (w.isEmpty()) return

        rwLock.write {
            evictIfOverCapacity()
            insertLocked(w, frequency, isUser = true, originalWord = trimmed)
            userWordsMap[w] = UserWordData(frequency, System.currentTimeMillis(), originalWord = trimmed)
        }
        if (immediateSave) {
            saveUserDictionaryNow()
        } else {
            saveUserDictionaryDebounced()
        }
    }

    fun flushPendingSave(blocking: Boolean = false) {
        val hadPending = saveJob?.isActive == true
        saveJob?.cancel()
        saveJob = null
        if (hadPending) {
            if (blocking) {
                saveUserDictionaryNow()
            } else {
                ioScope.launch { saveUserDictionaryNow() }
            }
        }
    }

    fun recordWordCount(word: String): Int {
        return rwLock.write {
            val count = (wordCounts[word] ?: 0) + 1
            wordCounts[word] = count
            count
        }
    }

    fun getWordCount(word: String): Int {
        return rwLock.read { wordCounts[word] ?: 0 }
    }

    fun removeUserWord(word: String) {
        rwLock.write {
            val lower = word.lowercase().trim()
            if (userWordsMap.remove(lower) != null) {
                wordCounts.remove(lower)
                unmarkAndPruneLocked(lower)
            }
        }
        saveUserDictionaryDebounced()
    }

    fun removeAllUserWords() {
        rwLock.write {
            userWordsMap.clear()
            wordCounts.clear()
            root.children.clear()
        }
        saveUserDictionaryDebounced()
    }

    fun getUserWordEntries(): List<UserWordEntry> {
        return rwLock.read {
            userWordsMap.map { (word, data) -> UserWordEntry(data.originalWord.ifEmpty { word }, data.timestamp) }
        }
    }

    fun getUserWords(): List<String> {
        return rwLock.read {
            userWordsMap.map { (word, data) -> data.originalWord.ifEmpty { word } }
        }
    }

    fun contains(word: String): Boolean {
        return rwLock.read { userWordsMap.containsKey(word.lowercase()) }
    }

    fun isWordInTrie(word: String): Boolean {
        return rwLock.read {
            var current: TrieNode? = root
            for (char in word.lowercase()) {
                current = current?.children?.get(char) ?: return@read false
            }
            current?.isWord == true
        }
    }

    fun <R> readLock(block: (root: TrieNode) -> R): R {
        return rwLock.read { block(root) }
    }

    private fun insertLocked(word: String, freq: Int, isUser: Boolean, originalWord: String? = null) {
        var current = root
        word.lowercase().forEach { char ->
            current = current.children.getOrPut(char) { TrieNode() }
        }
        current.isWord = true
        current.isUserWord = isUser
        current.frequency = freq
        current.originalWord = originalWord ?: word
    }

    fun unlearnAutoLearnedWord(word: String) {
        val lower = word.lowercase().trim()
        var modified = false
        rwLock.write {
            val data = userWordsMap[lower]
            if (data != null && data.frequency <= 350) {
                val count = (wordCounts[lower] ?: 0) - 1
                if (count <= 0) {
                    userWordsMap.remove(lower)
                    wordCounts.remove(lower)
                    unmarkAndPruneLocked(lower)
                } else {
                    wordCounts[lower] = count
                }
                modified = true
            }
        }
        if (modified) {
            saveUserDictionaryDebounced()
        }
    }

    private fun unmarkAndPruneLocked(word: String) {
        if (word.isEmpty()) return
        val path = ArrayList<Pair<TrieNode, Char>>(word.length)
        var current = root
        for (ch in word) {
            val child = current.children[ch] ?: return
            path.add(current to ch)
            current = child
        }
        if (!current.isWord) return
        current.isWord = false
        current.isUserWord = false
        current.frequency = 0
        current.originalWord = null

        var node = current
        for (i in path.lastIndex downTo 0) {
            if (node.isWord || node.children.isNotEmpty()) break
            val (parent, ch) = path[i]
            parent.children.remove(ch)
            node = parent
        }
    }

    fun evictOldAutoLearnedWords(maxAgeMs: Long = 60L * 24 * 3600 * 1000L) {
        val now = System.currentTimeMillis()
        var removedAny = false
        rwLock.write {
            val toRemove = userWordsMap.filter { (word, data) ->
                val count = wordCounts[word] ?: 0
                count < 3 && (now - data.timestamp) > maxAgeMs
            }.keys.toList()

            if (toRemove.isNotEmpty()) {
                toRemove.forEach { word ->
                    userWordsMap.remove(word)
                    wordCounts.remove(word)
                }
                rebuildTrieLocked()
                removedAny = true
            }
        }
        if (removedAny) {
            saveUserDictionaryDebounced()
        }
    }

    private fun rebuildTrieLocked() {
        root.children.clear()
        userWordsMap.forEach { (word, data) ->
            insertLocked(word, data.frequency, isUser = true, originalWord = data.originalWord.ifEmpty { word })
        }
    }

    private fun evictIfOverCapacity() {
        if (userWordsMap.size >= MAX_ENTRIES) {
            val toRemove = userWordsMap.entries
                .sortedWith(compareBy<Map.Entry<String, UserWordData>> { wordCounts[it.key] ?: 0 }.thenBy { it.value.timestamp })
                .take(100)
                .map { it.key }

            toRemove.forEach { word ->
                userWordsMap.remove(word)
                wordCounts.remove(word)
            }
            rebuildTrieLocked()
        }
    }

    private fun escapeLine(word: String, freq: Int, timestamp: Long, count: Int): String {
        val safeWord = word.replace("\\", "\\\\").replace("|", "\\|").replace("\n", "\\n")
        return "$safeWord|$freq|$timestamp|$count"
    }

    private fun unescapeLine(line: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var escaped = false

        for (ch in line) {
            if (escaped) {
                when (ch) {
                    'n' -> current.append('\n')
                    else -> current.append(ch)
                }
                escaped = false
            } else when (ch) {
                '\\' -> escaped = true
                '|' -> {
                    parts.add(current.toString())
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        parts.add(current.toString())
        return parts
    }
}
