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
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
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
        private const val MAX_PENDING_COUNTS = 1500
        private const val PENDING_MAX_AGE_MS = 30L * 24 * 3600 * 1000L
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
    private val pendingTimestamps = mutableMapOf<String, Long>()
    // Snapshots lock-free sincronizados bajo rwLock.write para evitar contención en el hilo principal
    private val fastUserWords = ConcurrentHashMap<String, Boolean>()
    private val fastWordCounts = ConcurrentHashMap<String, Int>()

    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile private var saveJob: Job? = null

    data class UserWordData(
        val frequency: Int,
        val timestamp: Long,
        val originalWord: String = ""
    )

    fun loadUserDictionary() {
        synchronized(saveJobLock) {
            saveJob?.cancel()
            saveJob = null
        }
        var purgedInvalidEntries = false
        synchronized(fileWriteLock) {
            rwLock.write {
                root.children.clear()
                userWordsMap.clear()
                wordCounts.clear()
                pendingTimestamps.clear()
                fastUserWords.clear()
                fastWordCounts.clear()

                val targetFile = File(context.filesDir, USER_DICT_FILE)
                val backupFile = File(context.filesDir, "$USER_DICT_FILE.bak")
                val file = when {
                    targetFile.exists() -> targetFile
                    backupFile.exists() -> backupFile
                    else -> null
                }
                if (file != null) {
                    val baseTime = System.currentTimeMillis() - 1000000L
                    file.readLines().forEachIndexed { index, line ->
                        if (line.isBlank()) return@forEachIndexed
                        val parts = unescapeLine(line)
                        if (parts.isNotEmpty()) {
                            val rawWord = parts[0].trim()
                            val word = rawWord.lowercase(Locale.ROOT)
                            if (word.isNotEmpty()) {
                                if (!WordSanitizer.hasLetter(word)) {
                                    // Purgar números puros, horas, fechas o símbolos sin letras guardados previamente
                                    purgedInvalidEntries = true
                                    return@forEachIndexed
                                }
                                val freq = parts.getOrNull(1)?.toIntOrNull() ?: 200
                                val timestamp = parts.getOrNull(2)?.toLongOrNull() ?: (baseTime + index * 1000L)
                                val count = parts.getOrNull(3)?.toIntOrNull() ?: 0

                                if (freq <= 0) {
                                    // Candidato pendiente (aún no promovido al diccionario activo)
                                    if (count > 0) {
                                        wordCounts[word] = count
                                        fastWordCounts[word] = count
                                        pendingTimestamps[word] = timestamp
                                    }
                                } else {
                                    insertLocked(word, freq, isUser = true, originalWord = rawWord)
                                    userWordsMap[word] = UserWordData(freq, timestamp, originalWord = rawWord)
                                    fastUserWords[word] = true
                                    if (count > 0) {
                                        wordCounts[word] = count
                                        fastWordCounts[word] = count
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (purgedInvalidEntries) {
                saveUserDictionaryLocked()
            }
        }
        evictOldAutoLearnedWords()
    }

    private val saveJobLock = Any()
    private val fileWriteLock = Any()

    fun saveUserDictionaryDebounced() {
        synchronized(saveJobLock) {
            saveJob?.cancel()
            saveJob = ioScope.launch {
                delay(DEBOUNCE_DELAY_MS)
                saveUserDictionaryNow()
            }
        }
    }

    fun saveUserDictionaryNow() {
        synchronized(fileWriteLock) {
            saveUserDictionaryLocked()
        }
    }

    private fun saveUserDictionaryLocked() {
        val now = System.currentTimeMillis()
        val entriesSnapshot = rwLock.read {
            val list = ArrayList<Quadruple<String, Int, Long, Int>>(userWordsMap.size + pendingTimestamps.size)
            userWordsMap.entries.forEach { (word, data) ->
                val count = wordCounts[word] ?: 0
                list.add(Quadruple(data.originalWord.ifEmpty { word }, data.frequency, data.timestamp, count))
            }
            wordCounts.entries.forEach { (word, count) ->
                if (count > 0 && !userWordsMap.containsKey(word)) {
                    list.add(Quadruple(word, 0, pendingTimestamps[word] ?: now, count))
                }
            }
            list
        }

        try {
            val targetFile = File(context.filesDir, USER_DICT_FILE)
            val tempFile = File(context.filesDir, "$USER_DICT_FILE.tmp")
            val backupFile = File(context.filesDir, "$USER_DICT_FILE.bak")

            tempFile.bufferedWriter().use { writer ->
                entriesSnapshot.forEach { (word, freq, timestamp, count) ->
                    writer.write(escapeLine(word, freq, timestamp, count))
                    writer.newLine()
                }
            }

            if (tempFile.exists()) {
                if (targetFile.exists()) {
                    if (backupFile.exists()) backupFile.delete()
                    if (!targetFile.renameTo(backupFile)) {
                        targetFile.delete()
                    }
                }
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                if (targetFile.exists() && backupFile.exists()) {
                    backupFile.delete()
                }
            }
        } catch (e: Exception) {
            Log.e("UserDictionary", "Error guardando diccionario de usuario: ${e.message}")
        }
    }

    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    fun addUserWord(word: String, frequency: Int = 800, immediateSave: Boolean = true) {
        val trimmed = word.trim()
        val w = trimmed.lowercase(Locale.ROOT)
        if (w.isEmpty() || !WordSanitizer.hasLetter(w)) return

        rwLock.write {
            val existing = userWordsMap[w]
            val effectiveFreq = if (existing != null) maxOf(existing.frequency, frequency) else frequency
            val effectiveOriginal = when {
                existing == null -> trimmed
                trimmed != w -> trimmed
                frequency >= existing.frequency -> trimmed
                else -> existing.originalWord.ifEmpty { trimmed }
            }
            if (existing == null) {
                evictIfOverCapacity()
            }
            pendingTimestamps.remove(w)
            insertLocked(w, effectiveFreq, isUser = true, originalWord = effectiveOriginal)
            userWordsMap[w] = UserWordData(effectiveFreq, System.currentTimeMillis(), originalWord = effectiveOriginal)
            fastUserWords[w] = true
        }
        if (immediateSave) {
            saveUserDictionaryNow()
        } else {
            saveUserDictionaryDebounced()
        }
    }

    fun flushPendingSave(blocking: Boolean = false) {
        val hadPending = synchronized(saveJobLock) {
            val active = saveJob?.isActive == true
            saveJob?.cancel()
            saveJob = null
            active
        }
        if (hadPending) {
            if (blocking) {
                saveUserDictionaryNow()
            } else {
                ioScope.launch { saveUserDictionaryNow() }
            }
        }
    }

    fun recordWordCount(word: String): Int {
        val lower = word.lowercase(Locale.ROOT).trim()
        if (lower.isEmpty() || !WordSanitizer.hasLetter(lower)) return 0
        var shouldScheduleSave = false
        val newCount = rwLock.write {
            val count = (wordCounts[lower] ?: 0) + 1
            wordCounts[lower] = count
            fastWordCounts[lower] = count
            if (!userWordsMap.containsKey(lower)) {
                pendingTimestamps.putIfAbsent(lower, System.currentTimeMillis())
                if (pendingTimestamps.size > MAX_PENDING_COUNTS) {
                    val toDrop = pendingTimestamps.entries
                        .sortedBy { it.value }
                        .take(100)
                        .map { it.key }
                    toDrop.forEach { key ->
                        pendingTimestamps.remove(key)
                        if (!userWordsMap.containsKey(key)) {
                            wordCounts.remove(key)
                            fastWordCounts.remove(key)
                        }
                    }
                }
                shouldScheduleSave = true
            }
            count
        }
        if (shouldScheduleSave) {
            saveUserDictionaryDebounced()
        }
        return newCount
    }

    fun getWordCount(word: String): Int {
        return fastWordCounts[word] ?: 0
    }

    fun removeUserWord(word: String) {
        val modified = rwLock.write {
            val lower = word.lowercase(Locale.ROOT).trim()
            val removedWord = userWordsMap.remove(lower) != null
            val removedCount = wordCounts.remove(lower) != null
            fastUserWords.remove(lower)
            fastWordCounts.remove(lower)
            pendingTimestamps.remove(lower)
            if (removedWord) {
                unmarkAndPruneLocked(lower)
            }
            removedWord || removedCount
        }
        if (modified) {
            saveUserDictionaryDebounced()
        }
    }

    fun updateUserWord(oldWord: String, newWord: String, immediateSave: Boolean = false): Boolean {
        val oldLower = oldWord.lowercase(Locale.ROOT).trim()
        val newTrimmed = newWord.trim()
        val newLower = newTrimmed.lowercase(Locale.ROOT)
        if (oldLower.isEmpty() || newLower.isEmpty() || !WordSanitizer.hasLetter(newTrimmed)) {
            return false
        }

        val modified = rwLock.write {
            val existingOld = userWordsMap[oldLower]
            val preservedFreq = maxOf(existingOld?.frequency ?: 380, 380)
            val preservedTimestamp = existingOld?.timestamp ?: System.currentTimeMillis()

            if (oldLower != newLower) {
                if (userWordsMap.remove(oldLower) != null) {
                    unmarkAndPruneLocked(oldLower)
                }
                wordCounts.remove(oldLower)
                fastUserWords.remove(oldLower)
                fastWordCounts.remove(oldLower)
                pendingTimestamps.remove(oldLower)
            }

            val existingTarget = userWordsMap[newLower]
            val effectiveFreq = if (existingTarget != null) {
                maxOf(existingTarget.frequency, preservedFreq)
            } else {
                preservedFreq
            }
            if (existingTarget == null) {
                evictIfOverCapacity()
            }
            pendingTimestamps.remove(newLower)
            insertLocked(newLower, effectiveFreq, isUser = true, originalWord = newTrimmed)
            userWordsMap[newLower] = UserWordData(effectiveFreq, preservedTimestamp, originalWord = newTrimmed)
            fastUserWords[newLower] = true
            true
        }

        if (modified) {
            if (immediateSave) {
                saveUserDictionaryNow()
            } else {
                saveUserDictionaryDebounced()
            }
        }
        return modified
    }

    fun removeUserWords(words: Collection<String>, immediateSave: Boolean = false): Boolean {
        if (words.isEmpty()) return false
        val modified = rwLock.write {
            var changed = false
            for (word in words) {
                val lower = word.lowercase(Locale.ROOT).trim()
                if (userWordsMap.remove(lower) != null) {
                    fastUserWords.remove(lower)
                    unmarkAndPruneLocked(lower)
                    changed = true
                }
                if (wordCounts.remove(lower) != null) {
                    fastWordCounts.remove(lower)
                    changed = true
                }
                pendingTimestamps.remove(lower)
            }
            changed
        }
        if (modified) {
            if (immediateSave) {
                saveUserDictionaryNow()
            } else {
                saveUserDictionaryDebounced()
            }
        }
        return modified
    }

    fun removeAllUserWords() {
        rwLock.write {
            userWordsMap.clear()
            wordCounts.clear()
            pendingTimestamps.clear()
            fastUserWords.clear()
            fastWordCounts.clear()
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
        return fastUserWords.containsKey(word.lowercase(Locale.ROOT))
    }

    fun isWordInTrie(word: String): Boolean {
        return fastUserWords.containsKey(word.lowercase(Locale.ROOT))
    }

    fun <R> readLock(block: (root: TrieNode) -> R): R {
        return rwLock.read { block(root) }
    }

    private fun insertLocked(word: String, freq: Int, isUser: Boolean, originalWord: String? = null) {
        var current = root
        word.lowercase(Locale.ROOT).forEach { char ->
            current = current.children.getOrPut(char) { TrieNode() }
        }
        current.isWord = true
        current.isUserWord = isUser
        current.frequency = freq
        current.originalWord = originalWord ?: word
    }

    fun unlearnAutoLearnedWord(word: String) {
        val lower = word.lowercase(Locale.ROOT).trim()
        var modified = false
        rwLock.write {
            val data = userWordsMap[lower]
            if (data != null && data.frequency <= 350) {
                val count = (wordCounts[lower] ?: 0) - 1
                if (count <= 0) {
                    userWordsMap.remove(lower)
                    wordCounts.remove(lower)
                    fastUserWords.remove(lower)
                    fastWordCounts.remove(lower)
                    unmarkAndPruneLocked(lower)
                } else {
                    wordCounts[lower] = count
                    fastWordCounts[lower] = count
                }
                modified = true
            } else if (data == null && wordCounts.containsKey(lower)) {
                val count = (wordCounts[lower] ?: 0) - 1
                if (count <= 0) {
                    wordCounts.remove(lower)
                    fastWordCounts.remove(lower)
                    pendingTimestamps.remove(lower)
                } else {
                    wordCounts[lower] = count
                    fastWordCounts[lower] = count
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
            // Proteger palabras añadidas manualmente (frequency > 350): solo caducar autoaprendidas
            val toRemove = userWordsMap.filter { (word, data) ->
                val count = wordCounts[word] ?: 0
                data.frequency <= 350 && count < 3 && (now - data.timestamp) > maxAgeMs
            }.keys.toList()

            if (toRemove.isNotEmpty()) {
                toRemove.forEach { word ->
                    userWordsMap.remove(word)
                    wordCounts.remove(word)
                    fastUserWords.remove(word)
                    fastWordCounts.remove(word)
                    unmarkAndPruneLocked(word)
                }
                removedAny = true
            }

            val expiredPending = pendingTimestamps.filterValues { ts -> (now - ts) > PENDING_MAX_AGE_MS }.keys.toList()
            if (expiredPending.isNotEmpty()) {
                expiredPending.forEach { word ->
                    pendingTimestamps.remove(word)
                    if (!userWordsMap.containsKey(word)) {
                        wordCounts.remove(word)
                        fastWordCounts.remove(word)
                    }
                }
                removedAny = true
            }
        }
        if (removedAny) {
            saveUserDictionaryDebounced()
        }
    }

    private fun evictIfOverCapacity() {
        if (userWordsMap.size >= MAX_ENTRIES) {
            // Expulsar siempre entradas autoaprendidas (frequency <= 350) antes que palabras manuales
            val toRemove = userWordsMap.entries
                .sortedWith(
                    compareBy<Map.Entry<String, UserWordData>> { it.value.frequency > 350 }
                        .thenBy { wordCounts[it.key] ?: 0 }
                        .thenBy { it.value.timestamp }
                )
                .take(100)
                .map { it.key }

            toRemove.forEach { word ->
                userWordsMap.remove(word)
                wordCounts.remove(word)
                fastUserWords.remove(word)
                fastWordCounts.remove(word)
                unmarkAndPruneLocked(word)
            }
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
