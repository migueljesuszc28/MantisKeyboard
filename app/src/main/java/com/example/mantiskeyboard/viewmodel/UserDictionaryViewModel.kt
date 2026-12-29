package com.example.mantiskeyboard.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.model.TextShortcut
import com.example.mantiskeyboard.data.repository.TextShortcutsManager
import com.example.mantiskeyboard.logic.engine.PredictionEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

enum class UserDictionarySortType {
    ALPHABETICAL,
    DATE_ADDED_DESC,
    DATE_ADDED_ASC
}

enum class UserDictionaryTab {
    WORDS,
    SHORTCUTS
}

data class UserDictionaryUiState(
    val selectedTab: UserDictionaryTab = UserDictionaryTab.WORDS,
    val entries: List<PredictionEngine.UserWordEntry> = emptyList(),
    val words: List<String> = emptyList(),
    val filteredWords: List<String> = emptyList(),
    val shortcuts: List<TextShortcut> = emptyList(),
    val filteredShortcuts: List<TextShortcut> = emptyList(),
    val searchQuery: String = "",
    val sortType: UserDictionarySortType = UserDictionarySortType.ALPHABETICAL,
    val isLoading: Boolean = true,
    val isAddDialogOpen: Boolean = false,
    val editingWord: String? = null,
    val newWordErrorResId: Int? = null,
    val isShortcutDialogOpen: Boolean = false,
    val editingShortcut: TextShortcut? = null,
    val shortcutErrorResId: Int? = null
)

class UserDictionaryViewModel(
    private val engine: PredictionEngine,
    appContext: Context? = null
) : ViewModel() {

    private val appContext: Context? = appContext?.applicationContext

    private val _uiState = MutableStateFlow(UserDictionaryUiState())
    val uiState: StateFlow<UserDictionaryUiState> = _uiState.asStateFlow()

    private var loadWordsJob: Job? = null
    private var loadShortcutsJob: Job? = null
    private var filterJob: Job? = null

    init {
        loadWords()
        loadShortcuts()
    }

    fun selectTab(tab: UserDictionaryTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    private fun loadWords(showLoading: Boolean = true) {
        loadWordsJob?.cancel()
        loadWordsJob = viewModelScope.launch {
            if (showLoading) _uiState.update { it.copy(isLoading = true) }
            val sortType = _uiState.value.sortType
            val query = _uiState.value.searchQuery
            val (entries, sortedWords, filtered) = withContext(Dispatchers.IO) {
                engine.ensureUserDictionaryLoaded()
                val loadedEntries = engine.getUserWordEntries()
                val sorted = sortEntries(loadedEntries, sortType)
                Triple(loadedEntries, sorted, filterWords(sorted, query))
            }
            _uiState.update { state ->
                val effectiveSorted = if (state.sortType == sortType) sortedWords else sortEntries(entries, state.sortType)
                val effectiveFiltered = if (state.sortType == sortType && state.searchQuery == query) {
                    filtered
                } else {
                    filterWords(effectiveSorted, state.searchQuery)
                }
                state.copy(
                    entries = entries,
                    words = effectiveSorted,
                    filteredWords = effectiveFiltered,
                    isLoading = false
                )
            }
        }
    }

    private fun loadShortcuts() {
        val ctx = appContext ?: return
        loadShortcutsJob?.cancel()
        loadShortcutsJob = viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                TextShortcutsManager.getAllShortcuts(ctx)
            }
            _uiState.update { state ->
                state.copy(
                    shortcuts = loaded,
                    filteredShortcuts = filterShortcuts(loaded, state.searchQuery)
                )
            }
        }
    }

    fun setSortType(sortType: UserDictionarySortType) {
        _uiState.update { it.copy(sortType = sortType) }
        val entriesSnapshot = _uiState.value.entries
        val querySnapshot = _uiState.value.searchQuery
        filterJob?.cancel()
        filterJob = viewModelScope.launch {
            val (sortedWords, filtered) = withContext(Dispatchers.Default) {
                val sorted = sortEntries(entriesSnapshot, sortType)
                sorted to filterWords(sorted, querySnapshot)
            }
            _uiState.update { state ->
                if (state.sortType != sortType) state
                else state.copy(
                    words = sortedWords,
                    filteredWords = if (state.searchQuery == querySnapshot) filtered else filterWords(sortedWords, state.searchQuery)
                )
            }
        }
    }

    private fun sortEntries(entries: List<PredictionEngine.UserWordEntry>, sortType: UserDictionarySortType): List<String> {
        return when (sortType) {
            UserDictionarySortType.ALPHABETICAL -> {
                val collator = Collator.getInstance(Locale.getDefault()).apply {
                    strength = Collator.PRIMARY
                }
                entries.map { it.word }.sortedWith(collator)
            }
            UserDictionarySortType.DATE_ADDED_DESC -> entries.sortedByDescending { it.timestamp }.map { it.word }
            UserDictionarySortType.DATE_ADDED_ASC -> entries.sortedBy { it.timestamp }.map { it.word }
        }
    }

    fun onSearchQueryChange(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        val wordsSnapshot = _uiState.value.words
        val shortcutsSnapshot = _uiState.value.shortcuts
        filterJob?.cancel()
        filterJob = viewModelScope.launch {
            val (filteredW, filteredS) = withContext(Dispatchers.Default) {
                filterWords(wordsSnapshot, query) to filterShortcuts(shortcutsSnapshot, query)
            }
            _uiState.update { state ->
                if (state.searchQuery != query) state
                else state.copy(
                    filteredWords = filteredW,
                    filteredShortcuts = filteredS
                )
            }
        }
    }

    fun addWord(word: String) {
        saveWord(word)
    }

    fun saveWord(word: String) {
        val trimmed = word.trim()
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(newWordErrorResId = R.string.error_word_empty) }
            return
        }
        if (!com.example.mantiskeyboard.logic.engine.WordSanitizer.hasLetter(trimmed)) {
            _uiState.update { it.copy(newWordErrorResId = R.string.error_word_invalid) }
            return
        }

        val editing = _uiState.value.editingWord
        if (editing != null) {
            if (trimmed == editing) {
                closeWordDialog()
                return
            }
            val duplicateExists = _uiState.value.words.any {
                !it.equals(editing, ignoreCase = true) && it.equals(trimmed, ignoreCase = true)
            }
            if (duplicateExists) {
                _uiState.update { it.copy(newWordErrorResId = R.string.error_word_exists) }
                return
            }
            viewModelScope.launch {
                withContext(Dispatchers.IO) {
                    engine.updateUserWord(editing, trimmed)
                    engine.flushPendingWrites(blocking = false)
                }
                loadWords(showLoading = false)
                closeWordDialog()
            }
        } else {
            if (_uiState.value.words.any { it.equals(trimmed, ignoreCase = true) }) {
                _uiState.update { it.copy(newWordErrorResId = R.string.error_word_exists) }
                return
            }
            viewModelScope.launch {
                withContext(Dispatchers.IO) {
                    engine.addUserWord(trimmed)
                }
                loadWords(showLoading = false)
                closeWordDialog()
            }
        }
    }

    fun removeWord(word: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                engine.removeUserWord(word)
                engine.flushPendingWrites(blocking = false)
            }
            loadWords(showLoading = false)
        }
    }

    fun clearAllWords() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                engine.removeAllUserWords()
                engine.flushPendingWrites(blocking = false)
            }
            loadWords(showLoading = false)
        }
    }

    override fun onCleared() {
        super.onCleared()
        engine.flushPendingWrites(blocking = false)
    }

    fun openWordDialog(editing: String? = null) {
        _uiState.update {
            it.copy(
                isAddDialogOpen = true,
                editingWord = editing,
                newWordErrorResId = null
            )
        }
    }

    fun closeWordDialog() {
        _uiState.update {
            it.copy(
                isAddDialogOpen = false,
                editingWord = null,
                newWordErrorResId = null
            )
        }
    }

    fun toggleAddDialog(open: Boolean) {
        if (open) openWordDialog(null) else closeWordDialog()
    }

    fun openShortcutDialog(editing: TextShortcut? = null) {
        _uiState.update {
            it.copy(
                isShortcutDialogOpen = true,
                editingShortcut = editing,
                shortcutErrorResId = null
            )
        }
    }

    fun closeShortcutDialog() {
        _uiState.update {
            it.copy(
                isShortcutDialogOpen = false,
                editingShortcut = null,
                shortcutErrorResId = null
            )
        }
    }

    fun saveShortcut(trigger: String, expansion: String) {
        val ctx = appContext ?: return
        val cleanTrigger = trigger.trim()
        val cleanExpansion = expansion.trim()
        when {
            cleanTrigger.isEmpty() -> {
                _uiState.update { it.copy(shortcutErrorResId = R.string.error_shortcut_trigger_empty) }
                return
            }
            cleanTrigger.any { it.isWhitespace() } -> {
                _uiState.update { it.copy(shortcutErrorResId = R.string.error_shortcut_trigger_spaces) }
                return
            }
            cleanExpansion.isEmpty() -> {
                _uiState.update { it.copy(shortcutErrorResId = R.string.error_shortcut_expansion_empty) }
                return
            }
        }

        val editing = _uiState.value.editingShortcut
        val duplicateTrigger = _uiState.value.shortcuts.any {
            it.id != editing?.id && it.trigger.equals(cleanTrigger, ignoreCase = true)
        }
        if (duplicateTrigger) {
            _uiState.update { it.copy(shortcutErrorResId = R.string.error_shortcut_trigger_exists) }
            return
        }

        val item = if (editing != null) {
            editing.copy(trigger = cleanTrigger, expansion = cleanExpansion)
        } else {
            TextShortcut(trigger = cleanTrigger, expansion = cleanExpansion)
        }

        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                TextShortcutsManager.saveShortcut(ctx, item)
            }
            loadShortcuts()
            closeShortcutDialog()
        }
    }

    fun removeShortcut(id: String) {
        val ctx = appContext ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                TextShortcutsManager.deleteShortcut(ctx, id)
            }
            loadShortcuts()
        }
    }

    fun clearAllShortcuts() {
        val ctx = appContext ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                TextShortcutsManager.clearAllShortcuts(ctx)
            }
            loadShortcuts()
        }
    }

    private fun filterWords(words: List<String>, query: String): List<String> {
        if (query.isEmpty()) return words
        return words.filter { it.contains(query, ignoreCase = true) }
    }

    private fun filterShortcuts(shortcuts: List<TextShortcut>, query: String): List<TextShortcut> {
        if (query.isEmpty()) return shortcuts
        return shortcuts.filter {
            it.trigger.contains(query, ignoreCase = true) ||
                it.expansion.contains(query, ignoreCase = true)
        }
    }
}
