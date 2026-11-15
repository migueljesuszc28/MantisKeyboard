package com.example.mantiskeyboard.logic.engine

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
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
        private const val SAVE_DEBOUNCE_MS = 2000L
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var saveJob: Job? = null

    // Trigramas: "w1_w2" -> { "w3" -> Frecuencia }
    private val trigrams = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()

    // Bigramas: "w1" -> { "w2" -> Frecuencia }
    private val bigrams = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()

    // Unigramas: "w" -> Frecuencia de uso del usuario
    private val unigrams = ConcurrentHashMap<String, Int>()

    init {
        loadFromDisk()
    }

    fun reloadFromDisk() {
        saveJob?.cancel()
        saveJob = null
        unigrams.clear()
        bigrams.clear()
        trigrams.clear()
        loadFromDisk()
    }

    private fun loadFromDisk() {
        scope.launch {
            try {
                val file = File(context.filesDir, FILE_NAME)
                if (!file.exists()) {
                    loadDefaultPatterns()
                    return@launch
                }

                val jsonStr = file.readText()
                if (jsonStr.isBlank()) {
                    loadDefaultPatterns()
                    return@launch
                }

                val root = JSONObject(jsonStr)

                if (root.has("unigrams")) {
                    val ugObj = root.getJSONObject("unigrams")
                    ugObj.keys().forEach { key ->
                        unigrams[key] = ugObj.getInt(key)
                    }
                }

                if (root.has("bigrams")) {
                    val bgObj = root.getJSONObject("bigrams")
                    bgObj.keys().forEach { key ->
                        val subObj = bgObj.getJSONObject(key)
                        val innerMap = ConcurrentHashMap<String, Int>()
                        subObj.keys().forEach { subKey ->
                            innerMap[subKey] = subObj.getInt(subKey)
                        }
                        bigrams[key] = innerMap
                    }
                }

                if (root.has("trigrams")) {
                    val tgObj = root.getJSONObject("trigrams")
                    tgObj.keys().forEach { key ->
                        val subObj = tgObj.getJSONObject(key)
                        val innerMap = ConcurrentHashMap<String, Int>()
                        subObj.keys().forEach { subKey ->
                            innerMap[subKey] = subObj.getInt(subKey)
                        }
                        trigrams[key] = innerMap
                    }
                }

                if (bigrams.isEmpty()) {
                    loadDefaultPatterns()
                }

                Log.d(TAG, "Patrones cargados de disco: ${bigrams.size} bigramas, ${trigrams.size} trigramas")
            } catch (e: Exception) {
                Log.e(TAG, "Error cargando patrones de disco: ${e.message}")
                loadDefaultPatterns()
            }
        }
    }

    private fun loadDefaultPatterns() {
        // Conversación habitual en español
        addBigramInternal("muchas", "gracias", 15)
        addBigramInternal("buenos", "días", 15)
        addBigramInternal("buenas", "noches", 15)
        addBigramInternal("buenas", "tardes", 15)
        addBigramInternal("hola", "cómo", 15)
        addBigramInternal("cómo", "estás", 15)
        addBigramInternal("estoy", "bien", 15)
        addBigramInternal("por", "favor", 15)
        addBigramInternal("de", "nada", 15)
        addBigramInternal("nos", "vemos", 15)
        addBigramInternal("hasta", "luego", 15)
        addBigramInternal("hasta", "mañana", 15)
        addBigramInternal("hasta", "pronto", 15)
        addBigramInternal("mucho", "gusto", 15)
        addBigramInternal("qué", "tal", 15)
        addBigramInternal("te", "quiero", 15)
        addBigramInternal("me", "gusta", 15)
        addBigramInternal("lo", "sé", 15)
        addBigramInternal("ya", "voy", 15)
        addBigramInternal("todo", "bien", 15)
        addBigramInternal("claro", "que", 15)
        addBigramInternal("de", "acuerdo", 15)

        // Semilla de contexto diacrítico (el vs él)
        addBigramInternal("en", "el", 12)
        addBigramInternal("para", "el", 12)
        addBigramInternal("por", "el", 12)
        addBigramInternal("con", "él", 15)
        addBigramInternal("para", "él", 15)
        addBigramInternal("sin", "él", 15)
        addBigramInternal("él", "dijo", 12)
        addBigramInternal("él", "es", 12)

        // Semilla de contexto diacrítico (esta vs está)
        addBigramInternal("esta", "casa", 12)
        addBigramInternal("esta", "tarde", 12)
        addBigramInternal("esta", "noche", 12)
        addBigramInternal("esta", "semana", 12)
        addBigramInternal("está", "bien", 15)
        addBigramInternal("está", "listo", 15)
        addBigramInternal("ya", "está", 15)

        // Semilla de contexto diacrítico (si vs sí)
        addBigramInternal("si", "vienes", 12)
        addBigramInternal("si", "quieres", 12)
        addBigramInternal("por", "si", 12)
        addBigramInternal("que", "sí", 15)
        addBigramInternal("sí", "quiero", 15)

        // Semilla de contexto diacrítico (tu vs tú)
        addBigramInternal("tu", "casa", 12)
        addBigramInternal("tu", "amigo", 12)
        addBigramInternal("tú", "eres", 15)
        addBigramInternal("tú", "sabes", 15)

        // Inglés habitual
        addBigramInternal("how", "are", 15)
        addBigramInternal("thank", "you", 15)
        addBigramInternal("see", "you", 15)
        addBigramInternal("good", "morning", 15)
        addBigramInternal("good", "night", 15)
        addBigramInternal("let", "me", 15)
        addBigramInternal("of", "course", 15)
        addBigramInternal("have", "a", 15)

        // Trigramas clave
        addTrigramInternal("hola", "cómo", "estás", 15)
        addTrigramInternal("espero", "que", "estés", 15)
        addTrigramInternal("que", "estés", "bien", 15)
        addTrigramInternal("que", "está", "bien", 15)
        addTrigramInternal("dijo", "que", "sí", 15)
        addTrigramInternal("muchas", "gracias", "por", 15)
        addTrigramInternal("how", "are", "you", 15)
        addTrigramInternal("thank", "you", "so", 15)
        addTrigramInternal("thank", "you", "very", 15)
        addTrigramInternal("see", "you", "later", 15)
        addTrigramInternal("see", "you", "soon", 15)
        addTrigramInternal("have", "a", "good", 15)
        addTrigramInternal("have", "a", "great", 15)
        addTrigramInternal("let", "me", "know", 15)
    }

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(SAVE_DEBOUNCE_MS)
            saveToDisk()
        }
    }

    private suspend fun saveToDisk() = withContext(Dispatchers.IO) {
        try {
            val root = JSONObject()

            val ugObj = JSONObject()
            unigrams.forEach { (k, v) -> ugObj.put(k, v) }
            root.put("unigrams", ugObj)

            val bgObj = JSONObject()
            bigrams.forEach { (key, innerMap) ->
                val subObj = JSONObject()
                innerMap.forEach { (k, v) -> subObj.put(k, v) }
                bgObj.put(key, subObj)
            }
            root.put("bigrams", bgObj)

            val tgObj = JSONObject()
            trigrams.forEach { (key, innerMap) ->
                val subObj = JSONObject()
                innerMap.forEach { (k, v) -> subObj.put(k, v) }
                tgObj.put(key, subObj)
            }
            root.put("trigrams", tgObj)

            val targetFile = File(context.filesDir, FILE_NAME)
            val tempFile = File(context.filesDir, "$FILE_NAME.tmp")
            tempFile.bufferedWriter().use { writer ->
                writer.write(root.toString())
            }
            if (tempFile.exists()) {
                if (targetFile.exists()) targetFile.delete()
                tempFile.renameTo(targetFile)
            }
            Log.d(TAG, "Patrones guardados exitosamente en disco")
        } catch (e: Exception) {
            Log.e(TAG, "Error guardando patrones en disco: ${e.message}")
        }
    }

    private fun addBigramInternal(w1: String, w2: String, weight: Int = 1) {
        val low1 = w1.lowercase()
        val low2 = w2.lowercase()
        val innerMap = bigrams.getOrPut(low1) { ConcurrentHashMap() }
        innerMap[low2] = (innerMap[low2] ?: 0) + weight

        if (bigrams.size > MAX_BIGRAMS) {
            val keysToRemove = bigrams.entries
                .map { (key, inner) -> key to inner.values.sum() }
                .sortedBy { it.second }
                .take(50)
                .map { it.first }
            keysToRemove.forEach { bigrams.remove(it) }
        }
    }

    private fun addTrigramInternal(w1: String, w2: String, w3: String, weight: Int = 1) {
        val key = "${w1.lowercase()}_${w2.lowercase()}"
        val low3 = w3.lowercase()
        val innerMap = trigrams.getOrPut(key) { ConcurrentHashMap() }
        innerMap[low3] = (innerMap[low3] ?: 0) + weight

        if (trigrams.size > MAX_TRIGRAMS) {
            val keysToRemove = trigrams.entries
                .map { (key, inner) -> key to inner.values.sum() }
                .sortedBy { it.second }
                .take(50)
                .map { it.first }
            keysToRemove.forEach { trigrams.remove(it) }
        }
    }

    /**
     * Registra una secuencia de escritura (hasta 3 palabras consecutivas) para
     * alimentar los trigramas, bigramas y unigramas.
     */
    fun recordSequence(w1: String?, w2: String?, w3: String) {
        val clean3 = WordSanitizer.sanitizeToken(w3).cleanWord.lowercase()
        if (clean3.isEmpty() || clean3.any { !it.isLetter() }) return

        unigrams[clean3] = (unigrams[clean3] ?: 0) + 1

        val clean2 = w2?.let { WordSanitizer.sanitizeToken(it).cleanWord.lowercase() }
        val clean1 = w1?.let { WordSanitizer.sanitizeToken(it).cleanWord.lowercase() }

        if (!clean2.isNullOrEmpty() && clean2.all { it.isLetter() }) {
            addBigramInternal(clean2, clean3, 1)

            if (!clean1.isNullOrEmpty() && clean1.all { it.isLetter() }) {
                addTrigramInternal(clean1, clean2, clean3, 1)
            }
            scheduleSave()
        }
    }

    /**
     * Revierte o penaliza una secuencia aprendida cuando el usuario deshace
     * una autocorrección errónea con la tecla de retroceso.
     */
    fun unlearnSequence(w1: String?, w2: String?, w3: String) {
        val clean3 = WordSanitizer.sanitizeToken(w3).cleanWord.lowercase()
        if (clean3.isEmpty()) return

        unigrams[clean3]?.let { count ->
            if (count <= 1) unigrams.remove(clean3) else unigrams[clean3] = count - 1
        }

        val clean2 = w2?.let { WordSanitizer.sanitizeToken(it).cleanWord.lowercase() }
        val clean1 = w1?.let { WordSanitizer.sanitizeToken(it).cleanWord.lowercase() }

        if (!clean2.isNullOrEmpty()) {
            bigrams[clean2]?.let { inner ->
                val count = inner[clean3] ?: 0
                if (count <= 1) inner.remove(clean3) else inner[clean3] = count - 1
                if (inner.isEmpty()) bigrams.remove(clean2)
            }

            if (!clean1.isNullOrEmpty()) {
                val key = "${clean1}_${clean2}"
                trigrams[key]?.let { inner ->
                    val count = inner[clean3] ?: 0
                    if (count <= 1) inner.remove(clean3) else inner[clean3] = count - 1
                    if (inner.isEmpty()) trigrams.remove(key)
                }
            }
            scheduleSave()
        }
    }

    /**
     * Elimina una palabra por completo de los unigramas, bigramas y trigramas
     * aprendidos (por ejemplo, cuando el usuario decide eliminarla tras pulsación larga).
     */
    fun removeWord(word: String) {
        val clean = WordSanitizer.sanitizeToken(word).cleanWord.lowercase()
        if (clean.isEmpty()) return

        unigrams.remove(clean)
        bigrams.remove(clean)
        bigrams.values.forEach { it.remove(clean) }

        val trigramKeysToRemove = trigrams.keys.filter { it.startsWith("${clean}_") || it.endsWith("_$clean") }
        trigramKeysToRemove.forEach { trigrams.remove(it) }
        trigrams.values.forEach { it.remove(clean) }

        scheduleSave()
    }

    /**
     * Obtiene palabras de alta frecuencia y conectores de fallback para asegurar
     * que la barra de sugerencias nunca quede vacía tras pulsar espacio.
     */
    fun getTopFallbackWords(language: String = "es", limit: Int = 3, exclude: Set<String> = emptySet()): List<String> {
        val result = LinkedHashSet<String>()
        val lowExclude = exclude.map { it.lowercase() }.toSet()

        // 1. Unigramas más frecuentes aprendidos del propio usuario
        val topUserWords = unigrams.entries
            .sortedByDescending { it.value }
            .map { it.key }
            .filter { it !in lowExclude }

        for (word in topUserWords) {
            if (result.size >= limit) break
            result.add(word)
        }

        // 2. Vocabulario y conectores de altísima frecuencia según el idioma
        val defaultWords = if (language.startsWith("en", ignoreCase = true)) {
            listOf("the", "to", "and", "a", "in", "is", "it", "you", "that", "he", "was", "for", "on", "are", "with", "as", "I", "his", "they", "be", "at", "one", "have", "this", "from", "or", "had", "by", "not", "but", "what", "we", "can")
        } else {
            listOf("que", "de", "no", "a", "la", "el", "y", "en", "es", "por", "me", "te", "se", "lo", "un", "una", "con", "para", "si", "ya", "yo", "tu", "su", "al", "los", "las", "pero", "más", "bien", "todo")
        }

        for (word in defaultWords) {
            if (result.size >= limit) break
            if (word !in lowExclude && word !in result) {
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
        language: String = "es"
    ): List<Pair<String, Double>> {
        val results = mutableMapOf<String, Double>()

        val clean1 = prev2?.let { WordSanitizer.sanitizeToken(it).cleanWord.lowercase() }
        val clean2 = prev1?.let { WordSanitizer.sanitizeToken(it).cleanWord.lowercase() }

        // 1. Trigramas (máxima prioridad)
        if (!clean1.isNullOrEmpty() && !clean2.isNullOrEmpty()) {
            val triKey = "${clean1}_$clean2"
            trigrams[triKey]?.entries?.forEach { (nextWord, freq) ->
                results[nextWord] = freq.toDouble() * 150.0 // Ponderación alta para trigrama
            }
        }

        // 2. Bigramas (complementarios o fallback)
        if (!clean2.isNullOrEmpty()) {
            bigrams[clean2]?.entries?.forEach { (nextWord, freq) ->
                val currentScore = results[nextWord] ?: 0.0
                results[nextWord] = currentScore + (freq.toDouble() * 100.0)
            }
        }

        // 3. Complementar con conectores y palabras de alta frecuencia si no se alcanza el límite
        if (results.size < limit) {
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
            .map { Pair(it.key, it.value) }
    }

    /**
     * Calcula la puntuación del modelo de lenguaje (Backoff N-grama: Trigrama -> Bigrama -> Unigrama)
     * para una palabra dada en el contexto de hasta dos palabras anteriores.
     */
    fun calculateContextScore(word: String, prev1: String?, prev2: String?): Double {
        val cleanWord = word.lowercase()
        val c1 = prev1?.let { WordSanitizer.sanitizeToken(it).cleanWord.lowercase() }
        val c2 = prev2?.let { WordSanitizer.sanitizeToken(it).cleanWord.lowercase() }

        var score = 1.0

        if (!c2.isNullOrEmpty() && !c1.isNullOrEmpty()) {
            val triKey = "${c2}_$c1"
            val triCount = trigrams[triKey]?.get(cleanWord) ?: 0
            if (triCount > 0) {
                score += triCount * 3.5
            }
        }

        if (!c1.isNullOrEmpty()) {
            val biCount = bigrams[c1]?.get(cleanWord) ?: 0
            if (biCount > 0) {
                score += biCount * 2.0
            }
        }

        return score
    }
}
