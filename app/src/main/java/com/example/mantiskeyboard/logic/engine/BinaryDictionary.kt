package com.example.mantiskeyboard.logic.engine

import android.content.Context
import android.util.Log
import android.util.LruCache
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.Locale
import java.util.Arrays
import java.util.BitSet

/**
 * Encapsula la carga, mapeo en memoria y consultas sobre los archivos de
 * diccionario binario comprimidos en formato AOSP LatinIME v2 (.dict).
 */
class BinaryDictionary {

    internal class BigramAddressIndex(
        val addrs: IntArray,
        val words: Array<String>
    ) {
        val isEmpty: Boolean get() = addrs.isEmpty()

        fun resolve(addr: Int): String? {
            val idx = Arrays.binarySearch(addrs, addr)
            return if (idx >= 0) words[idx] else null
        }

        companion object {
            val EMPTY = BigramAddressIndex(IntArray(0), emptyArray())
        }
    }

    data class LanguageBuffer(
        val langCode: String,
        val buffer: ByteBuffer,
        val headerSize: Int,
        val isPrimary: Boolean
    ) {
        @Volatile
        internal var bigramIndex: BigramAddressIndex? = null
        internal val bigramIndexLock = Any()
    }

    data class ParsedNode(
        val word: String,
        val isTerminal: Boolean,
        val frequency: Int,
        val childrenAddr: Int?,
        val addressBase: Int,
        val nodeStartAddr: Int = addressBase
    )

    class NodeCursor {
        var isTerminal: Boolean = false
        var frequency: Int = 0
        var childrenAddr: Int? = null
        var addressBase: Int = 0
        var nodeStartAddr: Int = 0
    }

    @Volatile
    var activeBuffers: List<LanguageBuffer> = emptyList()
        private set

    private val bigramCache = LruCache<String, List<Pair<String, Double>>>(200)

    fun loadDictionaries(context: Context, primaryLang: String, secondaryLangs: List<String>) {
        val list = mutableListOf<LanguageBuffer>()

        loadDictionary(context, primaryLang, isPrimary = true)?.let { list.add(it) }

        secondaryLangs.filter { it != primaryLang }.forEach { secLang ->
            loadDictionary(context, secLang, isPrimary = false)?.let { list.add(it) }
        }

        activeBuffers = list
        bigramCache.evictAll()
    }

    private fun loadDictionary(context: Context, lang: String, isPrimary: Boolean): LanguageBuffer? {
        val fileName = "main_$lang.dict"
        return try {
            val buffer = context.assets.openFd(fileName).use { afd ->
                afd.createInputStream().use { inputStream ->
                    inputStream.channel.use { fileChannel ->
                        fileChannel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.length)
                    }
                }
            }
            buffer.order(ByteOrder.BIG_ENDIAN)

            val magic = buffer.int
            if (magic != 0x9BC13AFE.toInt()) {
                Log.e("BinaryDictionary", "Magic inválido para '$lang': ${Integer.toHexString(magic)}")
                return null
            }

            buffer.short // version
            buffer.short // flags
            val headerSize = buffer.int
            if (headerSize !in 0 until buffer.limit()) {
                Log.e("BinaryDictionary", "headerSize fuera de rango para '$lang': $headerSize (limit=${buffer.limit()})")
                return null
            }

            Log.d("BinaryDictionary", "Diccionario base '$lang' (primario=$isPrimary) mapeado en memoria")
            LanguageBuffer(langCode = lang, buffer = buffer, headerSize = headerSize, isPrimary = isPrimary)
        } catch (_: Exception) {
            // Fallback a lectura estándar si el asset está comprimido en el APK
            try {
                val bytes = context.assets.open(fileName).use { it.readBytes() }
                val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
                val magic = buffer.int
                if (magic != 0x9BC13AFE.toInt()) return null
                buffer.short
                buffer.short
                val headerSize = buffer.int
                if (headerSize !in 0 until buffer.limit()) return null
                LanguageBuffer(langCode = lang, buffer = buffer, headerSize = headerSize, isPrimary = isPrimary)
            } catch (e: Exception) {
                Log.e("BinaryDictionary", "Error cargando diccionario base '$lang': ${e.message}")
                null
            }
        }
    }

    fun readChar(buffer: ByteBuffer): Int? {
        if (!buffer.hasRemaining()) return null
        val b = buffer.get().toInt() and 0xFF
        if (b == 0x1F) return null
        if (b < 0x20) {
            if (buffer.remaining() < 2) return null
            val next = buffer.short.toInt() and 0xFFFF
            return (b shl 16) or next
        }
        return b
    }

    fun readPtNodeCount(buffer: ByteBuffer): Int {
        if (!buffer.hasRemaining()) return 0
        val msb = buffer.get().toInt() and 0xFF
        return if (msb <= 0x7F) msb else {
            if (!buffer.hasRemaining()) return 0
            ((0x7F and msb) shl 8) + (buffer.get().toInt() and 0xFF)
        }
    }

    private val scratchSb = ThreadLocal.withInitial { StringBuilder(24) }

    fun parseNextNode(buffer: ByteBuffer, prefix: String): ParsedNode {
        val nodeStartAddr = buffer.position()
        val flags = buffer.get().toInt() and 0xFF
        val addrType = flags and 0xC0
        val hasMultipleChars = (flags and 0x20) != 0
        val isTerminal = (flags and 0x10) != 0
        val hasShortcuts = (flags and 0x08) != 0
        val hasBigrams = (flags and 0x04) != 0

        val fullWord = if (hasMultipleChars) {
            val sb = scratchSb.get()!!
            sb.setLength(0)
            sb.append(prefix)
            while (true) {
                val c = readChar(buffer) ?: break
                if (Character.isValidCodePoint(c)) {
                    sb.appendCodePoint(c)
                }
            }
            sb.toString()
        } else {
            val c = readChar(buffer)
            if (c != null && Character.isValidCodePoint(c)) {
                if (c <= 0xFFFF) prefix + c.toChar() else prefix + String(Character.toChars(c))
            } else {
                prefix
            }
        }

        var freq = -1
        if (isTerminal) {
            freq = if (buffer.hasRemaining()) buffer.get().toInt() and 0xFF else 0
        }

        val addressBase = buffer.position()
        val childrenAddr: Int? = when (addrType) {
            0x00 -> null
            0x40 -> if (buffer.hasRemaining()) buffer.get().toInt() and 0xFF else null
            0x80 -> if (buffer.remaining() >= 2) buffer.short.toInt() and 0xFFFF else null
            else -> {
                if (buffer.remaining() >= 3) {
                    val b1 = buffer.get().toInt() and 0xFF
                    val b2 = buffer.get().toInt() and 0xFF
                    val b3 = buffer.get().toInt() and 0xFF
                    (b1 shl 16) or (b2 shl 8) or b3
                } else null
            }
        }

        if (isTerminal && hasShortcuts && buffer.remaining() >= 2) {
            val size = buffer.short.toInt() and 0xFFFF
            val targetPos = buffer.position() + size - 2
            if (targetPos in 0..buffer.limit()) {
                buffer.position(targetPos)
            }
        }

        if (isTerminal && hasBigrams) {
            while (buffer.hasRemaining()) {
                val bFlags = buffer.get().toInt() and 0xFF
                val bAddrType = bFlags and 0x30
                when (bAddrType) {
                    0x10 -> if (buffer.hasRemaining()) buffer.get()
                    0x20 -> if (buffer.remaining() >= 2) buffer.short
                    0x30 -> {
                        if (buffer.remaining() >= 3) {
                            buffer.get()
                            buffer.short
                        }
                    }
                }
                if ((bFlags and 0x80) == 0) break
            }
        }

        return ParsedNode(fullWord, isTerminal, freq, childrenAddr, addressBase, nodeStartAddr)
    }

    /**
     * Parsea el siguiente nodo PT escribiendo sus caracteres en [sb] sin asignar un String.
     * Los llamadores deben restaurar `sb.setLength(prefixLen)` tras procesar el nodo y sus hijos.
     */
    fun parseNextNodeInto(
        buffer: ByteBuffer,
        sb: StringBuilder,
        prefixLen: Int,
        out: NodeCursor
    ) {
        sb.setLength(prefixLen)
        out.nodeStartAddr = buffer.position()
        val flags = buffer.get().toInt() and 0xFF
        val addrType = flags and 0xC0
        val hasMultipleChars = (flags and 0x20) != 0
        out.isTerminal = (flags and 0x10) != 0
        val hasShortcuts = (flags and 0x08) != 0
        val hasBigrams = (flags and 0x04) != 0

        if (hasMultipleChars) {
            while (true) {
                val c = readChar(buffer) ?: break
                if (Character.isValidCodePoint(c)) {
                    sb.appendCodePoint(c)
                }
            }
        } else {
            readChar(buffer)?.let { c ->
                if (Character.isValidCodePoint(c)) {
                    sb.appendCodePoint(c)
                }
            }
        }

        out.frequency = if (out.isTerminal && buffer.hasRemaining()) {
            buffer.get().toInt() and 0xFF
        } else {
            -1
        }

        out.addressBase = buffer.position()
        out.childrenAddr = when (addrType) {
            0x00 -> null
            0x40 -> if (buffer.hasRemaining()) buffer.get().toInt() and 0xFF else null
            0x80 -> if (buffer.remaining() >= 2) buffer.short.toInt() and 0xFFFF else null
            else -> {
                if (buffer.remaining() >= 3) {
                    val b1 = buffer.get().toInt() and 0xFF
                    val b2 = buffer.get().toInt() and 0xFF
                    val b3 = buffer.get().toInt() and 0xFF
                    (b1 shl 16) or (b2 shl 8) or b3
                } else null
            }
        }

        if (out.isTerminal && hasShortcuts && buffer.remaining() >= 2) {
            val size = buffer.short.toInt() and 0xFFFF
            val targetPos = buffer.position() + size - 2
            if (targetPos in 0..buffer.limit()) {
                buffer.position(targetPos)
            }
        }

        if (out.isTerminal && hasBigrams) {
            while (buffer.hasRemaining()) {
                val bFlags = buffer.get().toInt() and 0xFF
                when (bFlags and 0x30) {
                    0x10 -> if (buffer.hasRemaining()) buffer.get()
                    0x20 -> if (buffer.remaining() >= 2) buffer.short
                    0x30 -> {
                        if (buffer.remaining() >= 3) {
                            buffer.get()
                            buffer.short
                        }
                    }
                }
                if ((bFlags and 0x80) == 0) break
            }
        }
    }

    fun warmBigramIndices() {
        for (langBuf in activeBuffers) {
            getOrBuildBigramIndex(langBuf)
        }
    }

    private fun getOrBuildBigramIndex(langBuf: LanguageBuffer): BigramAddressIndex {
        langBuf.bigramIndex?.let { return it }
        synchronized(langBuf.bigramIndexLock) {
            langBuf.bigramIndex?.let { return it }
            val index = buildBigramAddressIndex(langBuf)
            langBuf.bigramIndex = index
            return index
        }
    }

    private fun buildBigramAddressIndex(langBuf: LanguageBuffer): BigramAddressIndex {
        val buf = langBuf.buffer.duplicate().order(ByteOrder.BIG_ENDIAN)
        val limit = buf.limit()
        val headerSize = langBuf.headerSize
        val targets = BitSet()
        var targetCount = 0

        // Pasada 1: recorrido iterativo sin asignaciones de String para detectar qué direcciones son objetivos de bigramas
        var stack = IntArray(256)
        var stackTop = 0
        stack[stackTop++] = headerSize

        while (stackTop > 0) {
            val pos = stack[--stackTop]
            if (pos < headerSize || pos >= limit) continue
            buf.position(pos)
            val count = try { readPtNodeCount(buf) } catch (_: Exception) { 0 }

            for (i in 0 until count) {
                if (!buf.hasRemaining()) break
                val flags = buf.get().toInt() and 0xFF
                val addrType = flags and 0xC0
                val hasMultipleChars = (flags and 0x20) != 0
                val isTerminal = (flags and 0x10) != 0
                val hasShortcuts = (flags and 0x08) != 0
                val hasBigrams = (flags and 0x04) != 0

                if (hasMultipleChars) {
                    while (readChar(buf) != null) {}
                } else {
                    readChar(buf)
                }

                if (isTerminal && buf.hasRemaining()) {
                    buf.get()
                }

                val addressBase = buf.position()
                val childrenAddr: Int? = when (addrType) {
                    0x00 -> null
                    0x40 -> if (buf.hasRemaining()) buf.get().toInt() and 0xFF else null
                    0x80 -> if (buf.remaining() >= 2) buf.short.toInt() and 0xFFFF else null
                    else -> {
                        if (buf.remaining() >= 3) {
                            val b1 = buf.get().toInt() and 0xFF
                            val b2 = buf.get().toInt() and 0xFF
                            val b3 = buf.get().toInt() and 0xFF
                            (b1 shl 16) or (b2 shl 8) or b3
                        } else null
                    }
                }

                if (childrenAddr != null) {
                    val childAbs = addressBase + childrenAddr
                    if (childAbs in headerSize until limit) {
                        if (stackTop == stack.size) {
                            stack = stack.copyOf(stack.size * 2)
                        }
                        stack[stackTop++] = childAbs
                    }
                }

                if (isTerminal && hasShortcuts && buf.remaining() >= 2) {
                    val size = buf.short.toInt() and 0xFFFF
                    val targetPos = buf.position() + size - 2
                    if (targetPos in 0..limit) buf.position(targetPos)
                }

                if (isTerminal && hasBigrams) {
                    while (buf.hasRemaining()) {
                        val bFlags = buf.get().toInt() and 0xFF
                        val isNegative = (bFlags and 0x40) != 0
                        val bAddrType = bFlags and 0x30
                        val offsetBase = buf.position()

                        var offset = 0
                        when (bAddrType) {
                            0x10 -> if (buf.hasRemaining()) offset = buf.get().toInt() and 0xFF
                            0x20 -> if (buf.remaining() >= 2) offset = buf.short.toInt() and 0xFFFF
                            0x30 -> {
                                if (buf.remaining() >= 3) {
                                    val b1 = buf.get().toInt() and 0xFF
                                    val b2 = buf.get().toInt() and 0xFF
                                    val b3 = buf.get().toInt() and 0xFF
                                    offset = (b1 shl 16) or (b2 shl 8) or b3
                                }
                            }
                        }

                        if (offset > 0) {
                            val targetAddr = if (isNegative) offsetBase - offset else offsetBase + offset
                            if (targetAddr in headerSize until limit && !targets.get(targetAddr)) {
                                targets.set(targetAddr)
                                targetCount++
                            }
                        }

                        if ((bFlags and 0x80) == 0) break
                    }
                }
            }
        }

        if (targetCount == 0) return BigramAddressIndex.EMPTY

        // Pasada 2: resolver únicamente las palabras referenciadas por algún bigrama usando un único StringBuilder
        val resolved = ArrayList<Pair<Int, String>>(targetCount)
        val sb = StringBuilder(32)
        val pass2Buf = langBuf.buffer.duplicate().order(ByteOrder.BIG_ENDIAN)
        pass2Buf.position(headerSize)
        val remaining = IntArray(1) { targetCount }

        collectTargetWordsDfs(pass2Buf, targets, remaining, sb, resolved)

        resolved.sortBy { it.first }
        val addrs = IntArray(resolved.size)
        val words = Array(resolved.size) { "" }
        for (i in resolved.indices) {
            addrs[i] = resolved[i].first
            words[i] = resolved[i].second
        }
        return BigramAddressIndex(addrs, words)
    }

    private fun collectTargetWordsDfs(
        buffer: ByteBuffer,
        targets: BitSet,
        remaining: IntArray,
        sb: StringBuilder,
        out: MutableList<Pair<Int, String>>
    ) {
        if (remaining[0] <= 0) return
        val count = try { readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        val prefixLen = sb.length

        repeat(count) {
            if (!buffer.hasRemaining() || remaining[0] <= 0) {
                sb.setLength(prefixLen)
                return
            }

            sb.setLength(prefixLen)
            val nodeStartAddr = buffer.position()
            val flags = buffer.get().toInt() and 0xFF
            val addrType = flags and 0xC0
            val hasMultipleChars = (flags and 0x20) != 0
            val isTerminal = (flags and 0x10) != 0
            val hasShortcuts = (flags and 0x08) != 0
            val hasBigrams = (flags and 0x04) != 0

            if (hasMultipleChars) {
                while (true) {
                    val c = readChar(buffer) ?: break
                    if (Character.isValidCodePoint(c)) {
                        sb.appendCodePoint(c)
                    }
                }
            } else {
                readChar(buffer)?.let { c ->
                    if (Character.isValidCodePoint(c)) {
                        sb.appendCodePoint(c)
                    }
                }
            }

            if (isTerminal && buffer.hasRemaining()) {
                buffer.get()
            }

            val addressBase = buffer.position()
            val childrenAddr: Int? = when (addrType) {
                0x00 -> null
                0x40 -> if (buffer.hasRemaining()) buffer.get().toInt() and 0xFF else null
                0x80 -> if (buffer.remaining() >= 2) buffer.short.toInt() and 0xFFFF else null
                else -> {
                    if (buffer.remaining() >= 3) {
                        val b1 = buffer.get().toInt() and 0xFF
                        val b2 = buffer.get().toInt() and 0xFF
                        val b3 = buffer.get().toInt() and 0xFF
                        (b1 shl 16) or (b2 shl 8) or b3
                    } else null
                }
            }

            if (isTerminal && hasShortcuts && buffer.remaining() >= 2) {
                val size = buffer.short.toInt() and 0xFFFF
                val targetPos = buffer.position() + size - 2
                if (targetPos in 0..buffer.limit()) {
                    buffer.position(targetPos)
                }
            }

            if (isTerminal && hasBigrams) {
                while (buffer.hasRemaining()) {
                    val bFlags = buffer.get().toInt() and 0xFF
                    when (bFlags and 0x30) {
                        0x10 -> if (buffer.hasRemaining()) buffer.get()
                        0x20 -> if (buffer.remaining() >= 2) buffer.short
                        0x30 -> {
                            if (buffer.remaining() >= 3) {
                                buffer.get()
                                buffer.short
                            }
                        }
                    }
                    if ((bFlags and 0x80) == 0) break
                }
            }

            val childAbs = if (childrenAddr != null) addressBase + childrenAddr else -1
            val hitStart = targets.get(nodeStartAddr)
            val hitBase = targets.get(addressBase)
            val hitChild = childAbs >= 0 && targets.get(childAbs)

            if (hitStart || hitBase || hitChild) {
                val word = sb.toString()
                if (hitStart) {
                    out.add(nodeStartAddr to word)
                    targets.clear(nodeStartAddr)
                    remaining[0]--
                }
                if (hitBase) {
                    out.add(addressBase to word)
                    targets.clear(addressBase)
                    remaining[0]--
                }
                if (hitChild) {
                    out.add(childAbs to word)
                    targets.clear(childAbs)
                    remaining[0]--
                }
            }

            if (childAbs in 0 until buffer.limit() && remaining[0] > 0) {
                val savedPos = buffer.position()
                buffer.position(childAbs)
                collectTargetWordsDfs(buffer, targets, remaining, sb, out)
                buffer.position(savedPos)
            }
        }
        sb.setLength(prefixLen)
    }

    /**
     * Resuelve predicciones de bigramas leyendo la tabla de bigramas
     * y resolviendo en O(log N) mediante el índice precalculado.
     */
    fun getBinaryBigramPredictions(
        previousWord: String,
        limit: Int = 5,
        allowBlockingIndexBuild: Boolean = true,
        stripAccentsFn: (String) -> String
    ): List<Pair<String, Double>> {
        val cleanPrev = previousWord.trim().lowercase(Locale.ROOT)
        if (cleanPrev.isEmpty()) return emptyList()
        val targetNorm = stripAccentsFn(cleanPrev)

        val results = mutableListOf<Pair<String, Double>>()

        for (langBuf in activeBuffers) {
            val cacheKey = "${langBuf.langCode}|$cleanPrev"
            val cached = bigramCache.get(cacheKey)
            if (cached != null) {
                results.addAll(cached)
                continue
            }

            val index = if (allowBlockingIndexBuild) {
                getOrBuildBigramIndex(langBuf)
            } else {
                langBuf.bigramIndex ?: continue
            }
            if (index.isEmpty) {
                bigramCache.put(cacheKey, emptyList())
                continue
            }

            val dup = langBuf.buffer.duplicate().order(ByteOrder.BIG_ENDIAN)
            dup.position(langBuf.headerSize)
            val langWeight = if (langBuf.isPrimary) 1.0 else 0.95

            val bigrams = mutableListOf<Pair<String, Double>>()
            val sb = StringBuilder(cleanPrev.length + 8)
            val hasExplicitAccent = cleanPrev != targetNorm
            if (hasExplicitAccent) {
                findBigramsInBinary(dup, langBuf.headerSize, cleanPrev, targetNorm, langWeight, index, sb, bigrams, requireExact = true)
                if (bigrams.isEmpty()) {
                    dup.position(langBuf.headerSize)
                    sb.setLength(0)
                    findBigramsInBinary(dup, langBuf.headerSize, cleanPrev, targetNorm, langWeight, index, sb, bigrams, requireExact = false)
                }
            } else {
                findBigramsInBinary(dup, langBuf.headerSize, cleanPrev, targetNorm, langWeight, index, sb, bigrams, requireExact = false)
            }
            bigramCache.put(cacheKey, bigrams)
            results.addAll(bigrams)
        }

        return results
            .groupBy { it.first.lowercase(Locale.ROOT) }
            .mapValues { entry -> entry.value.maxOf { it.second } }
            .entries
            .map { Pair(it.key, it.value) }
            .sortedByDescending { it.second }
            .take(limit)
    }

    private fun findBigramsInBinary(
        buffer: ByteBuffer,
        rootHeaderSize: Int,
        targetWord: String,
        targetNorm: String,
        langWeight: Double,
        index: BigramAddressIndex,
        sb: StringBuilder,
        out: MutableList<Pair<String, Double>>,
        requireExact: Boolean = false
    ) {
        val count = try { readPtNodeCount(buffer) } catch (_: Exception) { 0 }
        val prefixLen = sb.length

        repeat(count) {
            if (!buffer.hasRemaining()) {
                sb.setLength(prefixLen)
                return@repeat
            }
            sb.setLength(prefixLen)
            val flags = buffer.get().toInt() and 0xFF
            val addrType = flags and 0xC0
            val hasMultipleChars = (flags and 0x20) != 0
            val isTerminal = (flags and 0x10) != 0
            val hasShortcuts = (flags and 0x08) != 0
            val hasBigrams = (flags and 0x04) != 0

            if (hasMultipleChars) {
                while (true) {
                    val c = readChar(buffer) ?: break
                    if (Character.isValidCodePoint(c)) {
                        sb.appendCodePoint(c)
                    }
                }
            } else {
                readChar(buffer)?.let { c ->
                    if (Character.isValidCodePoint(c)) {
                        sb.appendCodePoint(c)
                    }
                }
            }

            if (isTerminal && buffer.hasRemaining()) buffer.get()

            val addressBase = buffer.position()
            val childrenAddr: Int? = when (addrType) {
                0x00 -> null
                0x40 -> if (buffer.hasRemaining()) buffer.get().toInt() and 0xFF else null
                0x80 -> if (buffer.remaining() >= 2) buffer.short.toInt() and 0xFFFF else null
                else -> {
                    if (buffer.remaining() >= 3) {
                        val b1 = buffer.get().toInt() and 0xFF
                        val b2 = buffer.get().toInt() and 0xFF
                        val b3 = buffer.get().toInt() and 0xFF
                        (b1 shl 16) or (b2 shl 8) or b3
                    } else null
                }
            }

            if (isTerminal && hasShortcuts && buffer.remaining() >= 2) {
                val size = buffer.short.toInt() and 0xFFFF
                val targetPos = buffer.position() + size - 2
                if (targetPos in 0..buffer.limit()) buffer.position(targetPos)
            }

            val segLen = sb.length
            val expectedLen = if (requireExact) targetWord.length else targetNorm.length
            var prefixMatches = segLen <= expectedLen
            if (prefixMatches) {
                if (requireExact) {
                    for (i in prefixLen until segLen) {
                        if (sb[i].lowercaseChar() != targetWord[i]) {
                            prefixMatches = false
                            break
                        }
                    }
                } else {
                    for (i in prefixLen until segLen) {
                        if (PredictionEngine.normalizeCharFast(sb[i]) != targetNorm[i]) {
                            prefixMatches = false
                            break
                        }
                    }
                }
            }
            val isMatch = isTerminal && prefixMatches && segLen == expectedLen

            if (isMatch && hasBigrams) {
                while (buffer.hasRemaining()) {
                    val bFlags = buffer.get().toInt() and 0xFF
                    val isNegative = (bFlags and 0x40) != 0
                    val bAddrType = bFlags and 0x30
                    val bFreq = (bFlags and 0x0F) * 16 + 10
                    val offsetBase = buffer.position()

                    var offset = 0
                    when (bAddrType) {
                        0x10 -> if (buffer.hasRemaining()) offset = buffer.get().toInt() and 0xFF
                        0x20 -> if (buffer.remaining() >= 2) offset = buffer.short.toInt() and 0xFFFF
                        0x30 -> {
                            if (buffer.remaining() >= 3) {
                                val b1 = buffer.get().toInt() and 0xFF
                                val b2 = buffer.get().toInt() and 0xFF
                                val b3 = buffer.get().toInt() and 0xFF
                                offset = (b1 shl 16) or (b2 shl 8) or b3
                            }
                        }
                    }

                    if (offset > 0) {
                        val targetAddr = if (isNegative) offsetBase - offset else offsetBase + offset
                        if (targetAddr in rootHeaderSize until buffer.limit()) {
                            val targetWordResolved = index.resolve(targetAddr)
                            if (targetWordResolved != null) {
                                val score = (bFreq / 255.0) * langWeight
                                out.add(Pair(targetWordResolved, score))
                            }
                        }
                    }

                    if ((bFlags and 0x80) == 0) break
                }
            } else if (isTerminal && hasBigrams) {
                while (buffer.hasRemaining()) {
                    val bFlags = buffer.get().toInt() and 0xFF
                    when (bFlags and 0x30) {
                        0x10 -> if (buffer.hasRemaining()) buffer.get()
                        0x20 -> if (buffer.remaining() >= 2) buffer.short
                        0x30 -> {
                            if (buffer.remaining() >= 3) {
                                buffer.get()
                                buffer.short
                            }
                        }
                    }
                    if ((bFlags and 0x80) == 0) break
                }
            }

            if (childrenAddr != null && prefixMatches && segLen < expectedLen) {
                val targetPos = addressBase + childrenAddr
                if (targetPos in 0 until buffer.limit()) {
                    val savedPos = buffer.position()
                    buffer.position(targetPos)
                    findBigramsInBinary(buffer, rootHeaderSize, targetWord, targetNorm, langWeight, index, sb, out, requireExact)
                    buffer.position(savedPos)
                }
            }
        }
        sb.setLength(prefixLen)
    }
}
