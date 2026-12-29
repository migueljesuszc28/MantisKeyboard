package com.example.mantiskeyboard.data.repository

import android.content.Context
import android.util.Log
import com.example.mantiskeyboard.data.model.TextShortcut
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Gestiona los atajos de texto (snippets / expansión de abreviaturas) del usuario.
 * Mantiene un mapa concurrente en memoria para consultas O(1) sin bloquear el hilo principal.
 */
object TextShortcutsManager {

    private const val TAG = "TextShortcutsManager"
    const val SHORTCUTS_FILENAME = "text_shortcuts.json"

    private val lock = Any()
    @Volatile
    private var loaded = false

    @Volatile
    private var triggerLookup: Map<String, TextShortcut> = emptyMap()
    private val _shortcuts = MutableStateFlow<List<TextShortcut>>(emptyList())
    val shortcuts: StateFlow<List<TextShortcut>> = _shortcuts.asStateFlow()

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            loadFromDiskLocked(context)
            loaded = true
        }
    }

    fun reloadFromDisk(context: Context) {
        synchronized(lock) {
            loadFromDiskLocked(context)
            loaded = true
        }
    }

    private fun getFile(context: Context): File {
        val appCtx = context.applicationContext ?: context
        return File(appCtx.filesDir, SHORTCUTS_FILENAME)
    }

    private fun loadFromDiskLocked(context: Context) {
        val file = getFile(context)
        val parsed = if (file.exists() && file.isFile) {
            try {
                val raw = file.readText(Charsets.UTF_8)
                if (raw.isBlank()) emptyList() else ThemeUtils.json.decodeFromString<List<TextShortcut>>(raw)
            } catch (e: Exception) {
                Log.e(TAG, "Error leyendo atajos de texto: ${e.message}")
                emptyList()
            }
        } else {
            emptyList()
        }
        rebuildCachesLocked(parsed)
    }

    private fun rebuildCachesLocked(list: List<TextShortcut>) {
        val sorted = list.sortedBy { it.trigger.lowercase(Locale.ROOT) }
        val nextLookup = HashMap<String, TextShortcut>(sorted.size)
        for (item in sorted) {
            val key = item.trigger.trim().lowercase(Locale.ROOT)
            if (key.isNotEmpty() && item.expansion.isNotBlank()) {
                nextLookup[key] = item
            }
        }
        triggerLookup = nextLookup
        _shortcuts.value = sorted
    }

    private fun persistLocked(context: Context, list: List<TextShortcut>) {
        val target = getFile(context)
        val temp = File(target.parentFile, "$SHORTCUTS_FILENAME.tmp")
        try {
            temp.writeText(ThemeUtils.json.encodeToString(list), Charsets.UTF_8)
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error guardando atajos de texto: ${e.message}")
        }
    }

    /**
     * Consulta O(1) sin I/O para expandir un disparador exacto (insensible a mayúsculas).
     */
    fun findExpansion(rawTrigger: String): String? {
        val key = rawTrigger.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return null
        return triggerLookup[key]?.expansion
    }

    /**
     * Indica si el texto corresponde a una expansión exacta conocida (para evitar re-aprenderla como typo).
     */
    fun hasTrigger(rawTrigger: String): Boolean {
        val key = rawTrigger.trim().lowercase(Locale.ROOT)
        return key.isNotEmpty() && triggerLookup.containsKey(key)
    }

    suspend fun getAllShortcuts(context: Context): List<TextShortcut> = withContext(Dispatchers.IO) {
        ensureLoaded(context)
        _shortcuts.value
    }

    suspend fun saveShortcut(context: Context, shortcut: TextShortcut) = withContext(Dispatchers.IO) {
        val normalizedTrigger = shortcut.trigger.trim()
        val normalizedExpansion = shortcut.expansion.trim()
        if (normalizedTrigger.isEmpty() || normalizedExpansion.isEmpty()) return@withContext

        synchronized(lock) {
            if (!loaded) {
                loadFromDiskLocked(context)
                loaded = true
            }
            val current = _shortcuts.value.toMutableList()
            val cleaned = shortcut.copy(trigger = normalizedTrigger, expansion = normalizedExpansion)
            val existingIdx = current.indexOfFirst {
                it.id == cleaned.id || it.trigger.equals(normalizedTrigger, ignoreCase = true)
            }
            if (existingIdx >= 0) {
                current[existingIdx] = cleaned
            } else {
                current.add(cleaned)
            }
            rebuildCachesLocked(current)
            persistLocked(context, _shortcuts.value)
        }
    }

    suspend fun deleteShortcut(context: Context, id: String) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (!loaded) {
                loadFromDiskLocked(context)
                loaded = true
            }
            val updated = _shortcuts.value.filterNot { it.id == id }
            if (updated.size != _shortcuts.value.size) {
                rebuildCachesLocked(updated)
                persistLocked(context, _shortcuts.value)
            }
        }
    }

    suspend fun clearAllShortcuts(context: Context) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            rebuildCachesLocked(emptyList())
            persistLocked(context, emptyList())
            loaded = true
        }
    }
}
