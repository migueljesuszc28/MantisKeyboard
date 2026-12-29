package com.example.mantiskeyboard.logic.engine

import android.content.Context
import android.util.JsonWriter
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.PriorityQueue
import java.util.concurrent.ConcurrentHashMap

/**
 * Gestor de aprendizaje de patrones de escritura N-Gramas (Trigramas + Bigramas).
 * Permite al teclado anticipar la siguiente palabra basándose en el historial
 * reciente del usuario y persiste los patrones aprendidos asíncronamente en disco.
 */
class PatternLearningManager(private val context: Context) {

    companion object {
        private const val TAG = "PatternLearningManager"
        private const val FILE_NAME = "learned_ngrams.json"
        private const val MAX_TRIGRAMS = 1200
        private const val MAX_BIGRAMS = 800
        private const val MAX_UNIGRAMS = 3000
        private const val MAX_PROPER_FORMS = 500
        private const val MAX_BIGRAM_INNER = 24
        private const val MAX_TRIGRAM_INNER = 16
        private const val SAVE_DEBOUNCE_MS = 12000L
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val saveJobLock = Any()
    private val fileWriteLock = Any()
    @Volatile private var saveJob: Job? = null
    @Volatile private var loadJob: Job? = null

    @Volatile
    private var activeLanguages: List<String> = listOf("es")
    @Volatile
    private var hasDiskFile: Boolean = false
    @Volatile
    private var isInitialized: Boolean = false
    private val initLock = Any()

    // Trigramas: "w1_w2" -> { "w3" -> Frecuencia }
    private val trigrams = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()

    // Bigramas: "w1" -> { "w2" -> Frecuencia }
    private val bigrams = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()

    // Unigramas: "w" -> Frecuencia de uso del usuario
    private val unigrams = ConcurrentHashMap<String, Int>()

    // Nombres propios aprendidos a mitad de oración: "juan" -> ("Juan" to conteo)
    private val properForms = ConcurrentHashMap<String, String>()
    private val properFormCounts = ConcurrentHashMap<String, Int>()

    @Volatile
    private var cachedTopUnigrams: List<String> = emptyList()
    @Volatile
    private var topUnigramsDirty: Boolean = true
    private val topUnigramsLock = Any()

    private val seededBigrams = mutableListOf<Triple<String, String, Int>>()
    private val seededTrigrams = mutableListOf<Triple<String, String, Int>>()

    init {
        loadFromDisk()
    }

    fun reloadFromDisk() {
        synchronized(saveJobLock) {
            saveJob?.cancel()
            saveJob = null
        }
        synchronized(fileWriteLock) {
            synchronized(initLock) {
                loadJob?.cancel()
                loadJob = null
                unigrams.clear()
                bigrams.clear()
                trigrams.clear()
                properForms.clear()
                properFormCounts.clear()
                seededBigrams.clear()
                seededTrigrams.clear()
                hasDiskFile = false
                isInitialized = false
                topUnigramsDirty = true
            }
        }
        loadFromDisk()
    }

    fun setActiveLanguages(languages: List<String>) {
        val cleanLangs = languages.map { it.lowercase(Locale.ROOT) }.filter { it.isNotBlank() }.distinct()
        if (cleanLangs.isNotEmpty()) {
            synchronized(initLock) {
                val changed = activeLanguages != cleanLangs
                activeLanguages = cleanLangs
                if (isInitialized && !hasDiskFile && changed) {
                    clearSeededDefaultsLocked()
                    loadDefaultPatterns(activeLanguages)
                }
            }
        }
    }

    private fun clearSeededDefaultsLocked() {
        for ((w1, w2, weight) in seededBigrams) {
            bigrams[w1]?.let { inner ->
                val remaining = (inner[w2] ?: 0) - weight
                if (remaining <= 0) inner.remove(w2) else inner[w2] = remaining
                if (inner.isEmpty()) bigrams.remove(w1)
            }
        }
        seededBigrams.clear()

        for ((triKey, w3, weight) in seededTrigrams) {
            trigrams[triKey]?.let { inner ->
                val remaining = (inner[w3] ?: 0) - weight
                if (remaining <= 0) inner.remove(w3) else inner[w3] = remaining
                if (inner.isEmpty()) trigrams.remove(triKey)
            }
        }
        seededTrigrams.clear()
    }

    private fun seedDefaultBigram(w1: String, w2: String, weight: Int) {
        addBigramInternal(w1, w2, weight)
        seededBigrams.add(Triple(w1.lowercase(Locale.ROOT), w2.lowercase(Locale.ROOT), weight))
    }

    private fun seedDefaultTrigram(w1: String, w2: String, w3: String, weight: Int) {
        addTrigramInternal(w1, w2, w3, weight)
        seededTrigrams.add(Triple("${w1.lowercase(Locale.ROOT)}_${w2.lowercase(Locale.ROOT)}", w3.lowercase(Locale.ROOT), weight))
    }

    private fun loadFromDisk() {
        synchronized(initLock) {
            loadJob?.cancel()
            loadJob = scope.launch {
                try {
                    val jsonStr = synchronized(fileWriteLock) {
                        val targetFile = File(context.filesDir, FILE_NAME)
                        val backupFile = File(context.filesDir, "$FILE_NAME.bak")
                        val sourceFile = when {
                            targetFile.exists() -> targetFile
                            backupFile.exists() -> backupFile
                            else -> null
                        }
                        sourceFile?.readText().orEmpty()
                    }
                    if (!isActive) return@launch
                    if (jsonStr.isBlank()) {
                        synchronized(initLock) {
                            if (!isActive) return@launch
                            hasDiskFile = false
                            clearSeededDefaultsLocked()
                            loadDefaultPatterns(activeLanguages)
                            isInitialized = true
                        }
                        return@launch
                    }

                    val root = JSONObject(jsonStr)
                    synchronized(initLock) {
                        if (!isActive) return@launch
                        hasDiskFile = true
                    if (root.has("unigrams")) {
                        val ugObj = root.getJSONObject("unigrams")
                        ugObj.keys().forEach { key ->
                            unigrams.merge(key, ugObj.getInt(key), Int::plus)
                        }
                    }

                    if (root.has("bigrams")) {
                        val bgObj = root.getJSONObject("bigrams")
                        bgObj.keys().forEach { key ->
                            val subObj = bgObj.getJSONObject(key)
                            val innerMap = bigrams.getOrPut(key) { ConcurrentHashMap() }
                            subObj.keys().forEach { subKey ->
                                innerMap.merge(subKey, subObj.getInt(subKey), Int::plus)
                            }
                        }
                    }

                    if (root.has("trigrams")) {
                        val tgObj = root.getJSONObject("trigrams")
                        tgObj.keys().forEach { key ->
                            val subObj = tgObj.getJSONObject(key)
                            val innerMap = trigrams.getOrPut(key) { ConcurrentHashMap() }
                            subObj.keys().forEach { subKey ->
                                innerMap.merge(subKey, subObj.getInt(subKey), Int::plus)
                            }
                        }
                    }

                    if (root.has("properForms")) {
                        val pfObj = root.getJSONObject("properForms")
                        pfObj.keys().forEach { key ->
                            val entryVal = pfObj.opt(key)
                            when (entryVal) {
                                is JSONObject -> {
                                    val form = entryVal.optString("form", "")
                                    val cnt = entryVal.optInt("count", 1)
                                    if (form.isNotEmpty()) {
                                        properForms[key] = form
                                        properFormCounts[key] = cnt
                                    }
                                }
                                is String -> if (entryVal.isNotEmpty()) {
                                    properForms[key] = entryVal
                                    properFormCounts.putIfAbsent(key, 1)
                                }
                            }
                        }
                    }

                    if (bigrams.isEmpty()) {
                        hasDiskFile = false
                        clearSeededDefaultsLocked()
                        loadDefaultPatterns(activeLanguages)
                    }
                    isInitialized = true
                    topUnigramsDirty = true
                }

                Log.d(TAG, "Patrones cargados de disco: ${bigrams.size} bigramas, ${trigrams.size} trigramas")
            } catch (e: Exception) {
                Log.e(TAG, "Error cargando patrones de disco: ${e.message}")
                synchronized(initLock) {
                    hasDiskFile = false
                    clearSeededDefaultsLocked()
                    loadDefaultPatterns(activeLanguages)
                    isInitialized = true
                }
            }
        }
        }
    }

    private fun loadDefaultPatterns(languages: List<String> = activeLanguages) {
        val includeEs = languages.isEmpty() || languages.any { it.startsWith("es") }
        val includeEn = languages.any { it.startsWith("en") }

        if (includeEs) {
            // Conversación habitual en español
            seedDefaultBigram("muchas", "gracias", 15)
            seedDefaultBigram("buenos", "días", 15)
            seedDefaultBigram("buenas", "noches", 15)
            seedDefaultBigram("buenas", "tardes", 15)
            seedDefaultBigram("hola", "cómo", 15)
            seedDefaultBigram("cómo", "estás", 15)
            seedDefaultBigram("estoy", "bien", 15)
            seedDefaultBigram("por", "favor", 15)
            seedDefaultBigram("de", "nada", 15)
            seedDefaultBigram("nos", "vemos", 15)
            seedDefaultBigram("hasta", "luego", 15)
            seedDefaultBigram("hasta", "mañana", 15)
            seedDefaultBigram("hasta", "pronto", 15)
            seedDefaultBigram("mucho", "gusto", 15)
            seedDefaultBigram("qué", "tal", 15)
            seedDefaultBigram("te", "quiero", 15)
            seedDefaultBigram("me", "gusta", 15)
            seedDefaultBigram("lo", "sé", 15)
            seedDefaultBigram("ya", "voy", 15)
            seedDefaultBigram("todo", "bien", 15)
            seedDefaultBigram("claro", "que", 15)
            seedDefaultBigram("de", "acuerdo", 15)

            // Semilla de contexto diacrítico (el vs él)
            seedDefaultBigram("en", "el", 12)
            seedDefaultBigram("para", "el", 12)
            seedDefaultBigram("por", "el", 12)
            seedDefaultBigram("con", "él", 15)
            seedDefaultBigram("para", "él", 15)
            seedDefaultBigram("sin", "él", 15)
            seedDefaultBigram("él", "dijo", 12)
            seedDefaultBigram("él", "es", 12)

            // Semilla de contexto diacrítico (esta vs está)
            seedDefaultBigram("esta", "casa", 12)
            seedDefaultBigram("esta", "tarde", 12)
            seedDefaultBigram("esta", "noche", 12)
            seedDefaultBigram("esta", "semana", 12)
            seedDefaultBigram("está", "bien", 15)
            seedDefaultBigram("está", "listo", 15)
            seedDefaultBigram("ya", "está", 15)

            // Semilla de contexto diacrítico (si vs sí)
            seedDefaultBigram("si", "vienes", 12)
            seedDefaultBigram("si", "quieres", 12)
            seedDefaultBigram("por", "si", 12)
            seedDefaultBigram("que", "sí", 15)
            seedDefaultBigram("sí", "quiero", 15)

            // Semilla de contexto diacrítico (tu vs tú)
            seedDefaultBigram("tu", "casa", 12)
            seedDefaultBigram("tu", "amigo", 12)
            seedDefaultBigram("tú", "eres", 15)
            seedDefaultBigram("tú", "sabes", 15)

            seedDefaultTrigram("hola", "cómo", "estás", 15)
            seedDefaultTrigram("espero", "que", "estés", 15)
            seedDefaultTrigram("que", "estés", "bien", 15)
            seedDefaultTrigram("que", "está", "bien", 15)
            seedDefaultTrigram("dijo", "que", "sí", 15)
            seedDefaultTrigram("muchas", "gracias", "por", 15)
        }

        if (includeEn) {
            // Inglés habitual
            seedDefaultBigram("how", "are", 15)
            seedDefaultBigram("thank", "you", 15)
            seedDefaultBigram("see", "you", 15)
            seedDefaultBigram("good", "morning", 15)
            seedDefaultBigram("good", "night", 15)
            seedDefaultBigram("let", "me", 15)
            seedDefaultBigram("of", "course", 15)
            seedDefaultBigram("have", "a", 15)

            seedDefaultTrigram("how", "are", "you", 15)
            seedDefaultTrigram("thank", "you", "so", 15)
            seedDefaultTrigram("thank", "you", "very", 15)
            seedDefaultTrigram("see", "you", "later", 15)
            seedDefaultTrigram("see", "you", "soon", 15)
            seedDefaultTrigram("have", "a", "good", 15)
            seedDefaultTrigram("have", "a", "great", 15)
            seedDefaultTrigram("let", "me", "know", 15)
        }
    }

    private fun scheduleSave() {
        synchronized(saveJobLock) {
            saveJob?.cancel()
            saveJob = scope.launch {
                delay(SAVE_DEBOUNCE_MS)
                saveToDisk()
            }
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
                saveToDiskInternal()
            } else {
                scope.launch { saveToDisk() }
            }
        }
    }

    private suspend fun saveToDisk() = withContext(Dispatchers.IO) {
        saveToDiskInternal()
    }

    private fun saveToDiskInternal() {
        synchronized(fileWriteLock) {
            saveToDiskLocked()
        }
    }

    private fun saveToDiskLocked() {
        try {
            val targetFile = File(context.filesDir, FILE_NAME)
            val tempFile = File(context.filesDir, "$FILE_NAME.tmp")
            val backupFile = File(context.filesDir, "$FILE_NAME.bak")

            tempFile.bufferedWriter().use { writer ->
                JsonWriter(writer).use { jw ->
                    jw.beginObject()

                    jw.name("unigrams").beginObject()
                    for ((k, v) in unigrams) {
                        jw.name(k).value(v)
                    }
                    jw.endObject()

                    jw.name("bigrams").beginObject()
                    for ((key, innerMap) in bigrams) {
                        if (innerMap.isEmpty()) continue
                        jw.name(key).beginObject()
                        for ((k, v) in innerMap) {
                            jw.name(k).value(v)
                        }
                        jw.endObject()
                    }
                    jw.endObject()

                    jw.name("trigrams").beginObject()
                    for ((key, innerMap) in trigrams) {
                        if (innerMap.isEmpty()) continue
                        jw.name(key).beginObject()
                        for ((k, v) in innerMap) {
                            jw.name(k).value(v)
                        }
                        jw.endObject()
                    }
                    jw.endObject()

                    if (properForms.isNotEmpty()) {
                        jw.name("properForms").beginObject()
                        for ((key, form) in properForms) {
                            jw.name(key).beginObject()
                            jw.name("form").value(form)
                            jw.name("count").value(properFormCounts[key] ?: 1)
                            jw.endObject()
                        }
                        jw.endObject()
                    }

                    jw.endObject()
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
            Log.d(TAG, "Patrones guardados exitosamente en disco")
        } catch (e: Exception) {
            Log.e(TAG, "Error guardando patrones en disco: ${e.message}")
        }
    }

    private fun evictLowestNgramKeys(
        map: ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>
    ) {
        val dropCount = 50
        val minHeap = PriorityQueue<Pair<String, Int>>(dropCount + 1, compareByDescending { it.second })
        for ((key, inner) in map.entries) {
            var total = 0
            for (v in inner.values) {
                total += v
            }
            if (minHeap.size < dropCount) {
                minHeap.offer(key to total)
            } else if ((minHeap.peek()?.second ?: Int.MIN_VALUE) > total) {
                minHeap.poll()
                minHeap.offer(key to total)
            }
        }
        for ((key, _) in minHeap) {
            map.remove(key)
        }
    }

    private fun trimInnerMapIfNeeded(innerMap: ConcurrentHashMap<String, Int>, maxInnerSize: Int) {
        if (innerMap.size <= maxInnerSize) return
        val excess = innerMap.size - maxInnerSize
        val toDrop = innerMap.entries
            .sortedBy { it.value }
            .take(excess)
            .map { it.key }
        for (k in toDrop) {
            innerMap.remove(k)
        }
    }

    private fun evictProperFormsIfNeeded() {
        if (properForms.size <= MAX_PROPER_FORMS) return
        val dropCount = (properForms.size - MAX_PROPER_FORMS + 50).coerceAtLeast(1)
        val toDrop = properForms.keys
            .sortedBy { properFormCounts[it] ?: 0 }
            .take(dropCount)
        for (k in toDrop) {
            properForms.remove(k)
            properFormCounts.remove(k)
        }
    }

    private fun addBigramInternal(w1: String, w2: String, weight: Int = 1) {
        val low1 = w1.lowercase(Locale.ROOT)
        val low2 = w2.lowercase(Locale.ROOT)
        val innerMap = bigrams.getOrPut(low1) { ConcurrentHashMap() }
        innerMap.merge(low2, weight, Int::plus)
        trimInnerMapIfNeeded(innerMap, MAX_BIGRAM_INNER)

        if (bigrams.size > MAX_BIGRAMS) {
            bigrams.values.forEach { inner ->
                inner.entries.forEach { (k, v) -> inner[k] = (v * 0.9).toInt().coerceAtLeast(1) }
            }
            evictLowestNgramKeys(bigrams)
        }
    }

    private fun addTrigramInternal(w1: String, w2: String, w3: String, weight: Int = 1) {
        val key = "${w1.lowercase(Locale.ROOT)}_${w2.lowercase(Locale.ROOT)}"
        val low3 = w3.lowercase(Locale.ROOT)
        val innerMap = trigrams.getOrPut(key) { ConcurrentHashMap() }
        innerMap.merge(low3, weight, Int::plus)
        trimInnerMapIfNeeded(innerMap, MAX_TRIGRAM_INNER)

        if (trigrams.size > MAX_TRIGRAMS) {
            trigrams.values.forEach { inner ->
                inner.entries.forEach { (k, v) -> inner[k] = (v * 0.9).toInt().coerceAtLeast(1) }
            }
            evictLowestNgramKeys(trigrams)
        }
    }

    private fun isValidWordToken(word: String): Boolean {
        if (word.isEmpty()) return false
        if (!word.first().isLetter() || !word.last().isLetter()) return false
        return word.all { it.isLetter() || it == '\'' || it == '’' || it == '-' }
    }

    fun hasUnigram(word: String): Boolean {
        val clean = WordSanitizer.sanitizeToken(word).cleanWord.lowercase(Locale.ROOT)
        return clean.isNotEmpty() && unigrams.containsKey(clean)
    }

    /**
     * Registra una secuencia de escritura (hasta 3 palabras consecutivas) para
     * alimentar los trigramas, bigramas y unigramas.
     */
    fun recordSequence(w1: String?, w2: String?, w3: String) {
        val rawClean3 = WordSanitizer.sanitizeToken(w3).cleanWord
        val clean3 = rawClean3.lowercase(Locale.ROOT)
        if (!isValidWordToken(clean3)) return

        unigrams.merge(clean3, 1, Int::plus)
        if (unigrams.size > MAX_UNIGRAMS) {
            unigrams.entries.forEach { (k, v) -> unigrams[k] = (v * 0.9).toInt().coerceAtLeast(1) }
            val dropCount = 200
            val minHeap = PriorityQueue<Pair<String, Int>>(dropCount + 1, compareByDescending { it.second })
            for ((k, v) in unigrams.entries) {
                if (minHeap.size < dropCount) {
                    minHeap.offer(k to v)
                } else if ((minHeap.peek()?.second ?: Int.MIN_VALUE) > v) {
                    minHeap.poll()
                    minHeap.offer(k to v)
                }
            }
            for ((k, _) in minHeap) {
                unigrams.remove(k)
            }
        }

        val clean2 = w2?.let { WordSanitizer.sanitizeToken(it).cleanWord.lowercase(Locale.ROOT) }
        val clean1 = w1?.let { WordSanitizer.sanitizeToken(it).cleanWord.lowercase(Locale.ROOT) }

        if (!clean2.isNullOrEmpty() && isValidWordToken(clean2)) {
            // Aprender mayúscula de nombre propio solo si se escribió a mitad de oración (no al inicio)
            if (rawClean3.length >= 2 && rawClean3[0].isUpperCase() && rawClean3.drop(1).any { it.isLowerCase() }) {
                properForms[clean3] = rawClean3
                properFormCounts.merge(clean3, 1, Int::plus)
                evictProperFormsIfNeeded()
            } else if (properForms.containsKey(clean3)) {
                val properCnt = properFormCounts[clean3] ?: 0
                val totalCnt = unigrams[clean3] ?: 0
                if (totalCnt > properCnt * 2) {
                    properForms.remove(clean3)
                    properFormCounts.remove(clean3)
                }
            }

            addBigramInternal(clean2, clean3, 1)

            if (!clean1.isNullOrEmpty() && isValidWordToken(clean1)) {
                addTrigramInternal(clean1, clean2, clean3, 1)
            }
        }
        topUnigramsDirty = true
        scheduleSave()
    }

    /**
     * Devuelve la forma con mayúscula propia aprendida a mitad de oración si es dominante
     * (por ejemplo "Juan", "Mantis"), o la palabra original si no aplica.
     */
    fun resolveProperCase(word: String): String {
        val lower = word.lowercase(Locale.ROOT)
        val proper = properForms[lower] ?: return word
        val properCnt = properFormCounts[lower] ?: 1
        val totalCnt = unigrams[lower] ?: properCnt
        return if (properCnt * 2 >= totalCnt) proper else word
    }

    /**
     * Revierte o penaliza una secuencia aprendida cuando el usuario deshace
     * una autocorrección errónea con la tecla de retroceso.
     */
    fun unlearnSequence(w1: String?, w2: String?, w3: String) {
        val clean3 = WordSanitizer.sanitizeToken(w3).cleanWord.lowercase(Locale.ROOT)
        if (clean3.isEmpty()) return

        var modified = false
        unigrams[clean3]?.let { count ->
            if (count <= 1) unigrams.remove(clean3) else unigrams[clean3] = count - 1
            topUnigramsDirty = true
            modified = true
        }
        properFormCounts[clean3]?.let { pCount ->
            if (pCount <= 1) {
                properFormCounts.remove(clean3)
                properForms.remove(clean3)
            } else {
                properFormCounts[clean3] = pCount - 1
            }
            modified = true
        }

        val clean2 = w2?.let { WordSanitizer.sanitizeToken(it).cleanWord.lowercase(Locale.ROOT) }
        val clean1 = w1?.let { WordSanitizer.sanitizeToken(it).cleanWord.lowercase(Locale.ROOT) }

        if (!clean2.isNullOrEmpty()) {
            bigrams.compute(clean2) { _, inner ->
                if (inner == null) return@compute null
                val count = inner[clean3] ?: 0
                if (count > 0) {
                    if (count <= 1) inner.remove(clean3) else inner[clean3] = count - 1
                    modified = true
                }
                if (inner.isEmpty()) null else inner
            }

            if (!clean1.isNullOrEmpty()) {
                val key = "${clean1}_${clean2}"
                trigrams.compute(key) { _, inner ->
                    if (inner == null) return@compute null
                    val count = inner[clean3] ?: 0
                    if (count > 0) {
                        if (count <= 1) inner.remove(clean3) else inner[clean3] = count - 1
                        modified = true
                    }
                    if (inner.isEmpty()) null else inner
                }
            }
        }
        if (modified) {
            scheduleSave()
        }
    }

    /**
     * Elimina una palabra por completo de los unigramas, bigramas y trigramas
     * aprendidos (por ejemplo, cuando el usuario decide eliminarla tras pulsación larga).
     */
    fun removeWord(word: String) {
        val clean = WordSanitizer.sanitizeToken(word).cleanWord.lowercase(Locale.ROOT)
        if (clean.isEmpty()) return

        unigrams.remove(clean)
        properForms.remove(clean)
        properFormCounts.remove(clean)
        topUnigramsDirty = true
        bigrams.remove(clean)
        for (k in bigrams.keys.toList()) {
            bigrams.compute(k) { _, inner ->
                if (inner == null) return@compute null
                inner.remove(clean)
                if (inner.isEmpty()) null else inner
            }
        }

        for (k in trigrams.keys.toList()) {
            if (k.startsWith("${clean}_") || k.endsWith("_$clean")) {
                trigrams.remove(k)
            } else {
                trigrams.compute(k) { _, inner ->
                    if (inner == null) return@compute null
                    inner.remove(clean)
                    if (inner.isEmpty()) null else inner
                }
            }
        }

        scheduleSave()
    }

    private fun getCachedTopUserUnigrams(): List<String> {
        if (!topUnigramsDirty) return cachedTopUnigrams
        synchronized(topUnigramsLock) {
            if (!topUnigramsDirty) return cachedTopUnigrams
            val maxKeep = 20
            val pq = PriorityQueue<Pair<String, Int>>(maxKeep + 1, compareBy { it.second })
            unigrams.entries.forEach { (word, count) ->
                if (pq.size < maxKeep) {
                    pq.offer(word to count)
                } else if ((pq.peek()?.second ?: Int.MAX_VALUE) < count) {
                    pq.poll()
                    pq.offer(word to count)
                }
            }
            val sortedTop = pq.sortedByDescending { it.second }.map { it.first }
            cachedTopUnigrams = sortedTop
            topUnigramsDirty = false
            return sortedTop
        }
    }

    /**
     * Obtiene palabras de alta frecuencia y conectores de fallback para asegurar
     * que la barra de sugerencias nunca quede vacía tras pulsar espacio.
     */
    fun getTopFallbackWords(language: String = "es", limit: Int = 3, exclude: Set<String> = emptySet()): List<String> {
        val result = LinkedHashSet<String>()
        val lowExclude = exclude.map { it.lowercase(Locale.ROOT) }.toSet()

        // 1. Unigramas más frecuentes aprendidos del propio usuario (cacheados sin reordenar todo el mapa)
        val topUserWords = getCachedTopUserUnigrams()
        for (word in topUserWords) {
            if (result.size >= limit) break
            if (word !in lowExclude) {
                result.add(word)
            }
        }

        // 2. Vocabulario y conectores de altísima frecuencia según el idioma
        val defaultWords = if (language.startsWith("en", ignoreCase = true)) {
            listOf("the", "to", "and", "a", "in", "is", "it", "you", "that", "he", "was", "for", "on", "are", "with", "as", "I", "his", "they", "be", "at", "one", "have", "this", "from", "or", "had", "by", "not", "but", "what", "we", "can")
        } else {
            listOf("que", "de", "no", "a", "la", "el", "y", "en", "es", "por", "me", "te", "se", "lo", "un", "una", "con", "para", "si", "ya", "yo", "tu", "su", "al", "los", "las", "pero", "más", "bien", "todo")
        }

        val seenLower = HashSet<String>(lowExclude.size + result.size + 4).apply {
            addAll(lowExclude)
            result.forEach { add(it.lowercase(Locale.ROOT)) }
        }
        for (word in defaultWords) {
            if (result.size >= limit) break
            val lowWord = word.lowercase(Locale.ROOT)
            if (seenLower.add(lowWord)) {
                result.add(word)
            }
        }

        return result.take(limit)
    }

    /**
     * Devuelve las predicciones de la siguiente palabra evaluando primero trigramas,
     * luego bigramas y complementando con palabras de alta frecuencia para lograr
     * una experiencia intuitiva estilo Gboard.
     */
    fun predictNextWords(
        prev2: String?,
        prev1: String?,
        limit: Int = 5,
        language: String = "es",
        includeFallbacks: Boolean = true
    ): List<Pair<String, Double>> {
        val results = mutableMapOf<String, Double>()

        val clean1 = prev2?.let { WordSanitizer.sanitizeToken(it).cleanWord.lowercase(Locale.ROOT) }
        val clean2 = prev1?.let { WordSanitizer.sanitizeToken(it).cleanWord.lowercase(Locale.ROOT) }

        // 1. Trigramas (máxima prioridad, crecimiento sublineal para evitar sobresaturación)
        if (!clean1.isNullOrEmpty() && !clean2.isNullOrEmpty()) {
            val triKey = "${clean1}_$clean2"
            trigrams[triKey]?.entries?.forEach { (nextWord, freq) ->
                val triScore = if (freq <= 1) 65.0 else 95.0 + kotlin.math.ln(freq.toDouble()) * 55.0
                results[nextWord] = triScore
            }
        }

        // 2. Bigramas (1 ocurrencia queda por debajo de bigramas fuertes del diccionario base; >=2 lo supera)
        if (!clean2.isNullOrEmpty()) {
            bigrams[clean2]?.entries?.forEach { (nextWord, freq) ->
                val currentScore = results[nextWord] ?: 0.0
                val biScore = if (freq <= 1) 35.0 else 65.0 + kotlin.math.ln(freq.toDouble()) * 45.0
                results[nextWord] = currentScore + biScore
            }
        }

        // 3. Complementar con conectores y palabras de alta frecuencia si no se alcanza el límite
        if (includeFallbacks && results.size < limit) {
            val fallbacks = getTopFallbackWords(language, limit - results.size, results.keys)
            var fallbackScore = 20.0
            for (word in fallbacks) {
                if (results.size >= limit) break
                if (!results.containsKey(word)) {
                    results[word] = fallbackScore
                    fallbackScore = maxOf(1.0, fallbackScore - 2.0)
                }
            }
        }

        return results.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { Pair(resolveProperCase(it.key), it.value) }
    }

    private fun fastCleanLower(raw: String): String {
        if (raw.isEmpty()) return ""
        var allLowerLetters = true
        for (i in raw.indices) {
            val ch = raw[i]
            if (!ch.isLetter() || ch.isUpperCase()) {
                allLowerLetters = false
                break
            }
        }
        return if (allLowerLetters) raw else WordSanitizer.sanitizeToken(raw).cleanWord.lowercase(Locale.ROOT)
    }

    fun getUnigramBoost(word: String): Double {
        val clean = fastCleanLower(word)
        val count = unigrams[clean] ?: return 1.0
        if (count < 2) return 1.0
        return 1.0 + kotlin.math.min(0.65, kotlin.math.ln(1.0 + count) * 0.14)
    }

    /**
     * Calcula la puntuación del modelo de lenguaje (Backoff N-grama: Trigrama -> Bigrama -> Unigrama)
     * para una palabra dada en el contexto de hasta dos palabras anteriores.
     */
    fun calculateContextScore(word: String, prev1: String?, prev2: String?): Double {
        val cleanWord = word.lowercase(Locale.ROOT)
        val c1 = prev1?.let { fastCleanLower(it) }
        val c2 = prev2?.let { fastCleanLower(it) }

        var score = 1.0

        if (!c2.isNullOrEmpty() && !c1.isNullOrEmpty()) {
            val triKey = "${c2}_$c1"
            val triCount = trigrams[triKey]?.get(cleanWord) ?: 0
            if (triCount > 0) {
                score += kotlin.math.min(8.0, kotlin.math.ln(1.0 + triCount) * 2.8)
            }
        }

        if (!c1.isNullOrEmpty()) {
            val biCount = bigrams[c1]?.get(cleanWord) ?: 0
            if (biCount > 0) {
                score += kotlin.math.min(5.0, kotlin.math.ln(1.0 + biCount) * 1.65)
            }
        }

        return score * getUnigramBoost(cleanWord)
    }
}
