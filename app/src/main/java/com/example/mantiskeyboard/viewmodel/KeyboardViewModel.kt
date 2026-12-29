package com.example.mantiskeyboard.viewmodel

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.mantiskeyboard.data.model.CredentialItem
import com.example.mantiskeyboard.data.model.QuickActionId
import com.example.mantiskeyboard.data.repository.CredentialsManager
import com.example.mantiskeyboard.data.repository.EmojiProvider
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.logic.engine.QuickMathEvaluator
import com.example.mantiskeyboard.logic.managers.ClipboardItem
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.BreakIterator
import javax.inject.Inject

sealed class TextEditCommand {
    data class MoveCursor(val dx: Int, val dy: Int, val extendSelection: Boolean) : TextEditCommand()
    data class MoveLineEdge(val toEnd: Boolean, val extendSelection: Boolean) : TextEditCommand()
    object SelectAll : TextEditCommand()
    object Copy : TextEditCommand()
    object Cut : TextEditCommand()
    object Paste : TextEditCommand()
    object Undo : TextEditCommand()
    object Redo : TextEditCommand()
    object DeleteBackward : TextEditCommand()
}

data class ClipboardMenuAnchor(
    val boundsInRoot: androidx.compose.ui.geometry.Rect? = null,
    val isOnRight: Boolean = true
)

@HiltViewModel
class KeyboardViewModel @Inject constructor() : ViewModel() {

    // --- Estado de la UI ---
    private val _suggestions = MutableStateFlow<List<String>>(emptyList())
    val suggestions: StateFlow<List<String>> = _suggestions.asStateFlow()

    private val _undoDeletedText = MutableStateFlow<String?>(null)
    val undoDeletedText: StateFlow<String?> = _undoDeletedText.asStateFlow()

    private val _hasTextSelection = MutableStateFlow(false)
    val hasTextSelection: StateFlow<Boolean> = _hasTextSelection.asStateFlow()

    fun setHasTextSelection(hasSelection: Boolean) {
        if (_hasTextSelection.value != hasSelection) {
            _hasTextSelection.value = hasSelection
        }
    }

    fun setUndoDeletedText(text: String?) {
        _undoDeletedText.value = text?.takeIf { it.isNotEmpty() }
    }

    fun clearUndoDeletedText() {
        if (_undoDeletedText.value != null) {
            _undoDeletedText.value = null
        }
    }

    private val _inlineSuggestionViews = MutableStateFlow<List<android.view.View>>(emptyList())
    val inlineSuggestionViews: StateFlow<List<android.view.View>> = _inlineSuggestionViews.asStateFlow()

    private val _pinnedInlineSuggestionView = MutableStateFlow<android.view.View?>(null)
    val pinnedInlineSuggestionView: StateFlow<android.view.View?> = _pinnedInlineSuggestionView.asStateFlow()

    fun updateInlineSuggestionViews(
        views: List<android.view.View>,
        pinnedView: android.view.View? = null
    ) {
        _inlineSuggestionViews.value = views
        _pinnedInlineSuggestionView.value = pinnedView
    }

    fun clearInlineSuggestionViews() {
        if (_inlineSuggestionViews.value.isNotEmpty()) {
            _inlineSuggestionViews.value = emptyList()
        }
        if (_pinnedInlineSuggestionView.value != null) {
            _pinnedInlineSuggestionView.value = null
        }
    }

    private val _clipboardHistory = MutableStateFlow<List<ClipboardItem>>(emptyList())
    val clipboardHistory: StateFlow<List<ClipboardItem>> = _clipboardHistory.asStateFlow()

    private val _clipboardItemWithOptions = MutableStateFlow<ClipboardItem?>(null)
    val clipboardItemWithOptions: StateFlow<ClipboardItem?> = _clipboardItemWithOptions.asStateFlow()

    private val _clipboardMenuAnchor = MutableStateFlow<ClipboardMenuAnchor?>(null)
    val clipboardMenuAnchor: StateFlow<ClipboardMenuAnchor?> = _clipboardMenuAnchor.asStateFlow()

    fun setClipboardItemWithOptions(item: ClipboardItem?, anchor: ClipboardMenuAnchor? = null) {
        if (item != null) {
            _clipboardMenuAnchor.value = anchor
        }
        _clipboardItemWithOptions.value = item
    }

    private val _credentials = MutableStateFlow<List<CredentialItem>>(emptyList())
    val credentials: StateFlow<List<CredentialItem>> = _credentials.asStateFlow()

    fun loadCredentials(context: Context) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                _credentials.value = CredentialsManager.getAllCredentials(context)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                _credentials.value = emptyList()
            }
        }
    }

    private val _keyboardTheme = MutableStateFlow<KeyboardTheme?>(null)
    val keyboardTheme: StateFlow<KeyboardTheme?> = _keyboardTheme.asStateFlow()

    private val _currentView = MutableStateFlow("keyboard")
    val currentView: StateFlow<String> = _currentView.asStateFlow()

    private val _pendingView = MutableStateFlow<String?>(null)
    val pendingView: StateFlow<String?> = _pendingView.asStateFlow()

    fun setPendingView(view: String?) {
        _pendingView.value = view
    }

    private val _currentLocale = MutableStateFlow("es")
    val currentLocale: StateFlow<String> = _currentLocale.asStateFlow()

    private val _emojiSearchQuery = MutableStateFlow("")
    val emojiSearchQuery: StateFlow<String> = _emojiSearchQuery.asStateFlow()

    // Variantes guardadas por emoji individual (estilo iOS: tono de piel y género uno por uno)
    private val _stickyEmojiVariants = MutableStateFlow<Map<String, String>>(emptyMap())
    val stickyEmojiVariants: StateFlow<Map<String, String>> = _stickyEmojiVariants.asStateFlow()

    private val _isEmojiSearchActive = MutableStateFlow(false)
    val isEmojiSearchActive: StateFlow<Boolean> = _isEmojiSearchActive.asStateFlow()

    private val _credentialsSearchQuery = MutableStateFlow("")
    val credentialsSearchQuery: StateFlow<String> = _credentialsSearchQuery.asStateFlow()

    private val _isCredentialsSearchActive = MutableStateFlow(false)
    val isCredentialsSearchActive: StateFlow<Boolean> = _isCredentialsSearchActive.asStateFlow()

    // --- Estado del Panel de Calculadora ---
    private val _calculatorExpression = MutableStateFlow("")
    val calculatorExpression: StateFlow<String> = _calculatorExpression.asStateFlow()

    private val _calculatorLastAnswer = MutableStateFlow("")
    val calculatorLastAnswer: StateFlow<String> = _calculatorLastAnswer.asStateFlow()

    private val _calculatorIsScientific = MutableStateFlow(false)
    val calculatorIsScientific: StateFlow<Boolean> = _calculatorIsScientific.asStateFlow()

    private val _calculatorAngleUnit = MutableStateFlow(QuickMathEvaluator.AngleUnit.DEG)
    val calculatorAngleUnit: StateFlow<QuickMathEvaluator.AngleUnit> = _calculatorAngleUnit.asStateFlow()

    private var calculatorJustEvaluated: Boolean = false

    fun onCalculatorAppend(token: String) {
        val current = _calculatorExpression.value
        val isOperator = token in setOf("+", "-", "×", "÷", "^", "%", "²", "³", "!")
        val base = if (calculatorJustEvaluated && !isOperator) "" else current
        calculatorJustEvaluated = false

        // Evitar duplicar operadores binarios consecutivos (reemplazar el anterior)
        val binaryOps = setOf('+', '-', '×', '÷', '^')
        val updated = if (token.length == 1 && token[0] in binaryOps) {
            when {
                base.isEmpty() -> if (token == "-") "-" else ""
                base.last() in binaryOps -> {
                    if (token == "-" && base.last() in setOf('×', '÷', '^')) {
                        base + token
                    } else if (base.length > 1 || token != "-") {
                        base.dropLast(1) + token
                    } else {
                        base
                    }
                }
                base.last() == '(' && token != "-" -> base
                else -> base + token
            }
        } else if (token == ".") {
            val lastSeg = base.takeLastWhile { it.isDigit() || it == '.' }
            when {
                lastSeg.contains('.') -> base
                lastSeg.isEmpty() -> "${base}0."
                else -> "$base."
            }
        } else {
            base + token
        }

        if (updated.length <= 120) {
            _calculatorExpression.value = updated
        }
    }

    fun onCalculatorBackspace(): Boolean {
        calculatorJustEvaluated = false
        val current = _calculatorExpression.value
        if (current.isEmpty()) return false
        // Borrar funciones completas como "sin(", "cos(", "tan(", "sqrt(", "log(", "ln(", "abs("
        val funcSuffix = listOf("sqrt(", "sin(", "cos(", "tan(", "log(", "abs(", "ln(")
            .firstOrNull { current.endsWith(it) }
        _calculatorExpression.value = if (funcSuffix != null) {
            current.dropLast(funcSuffix.length)
        } else {
            current.dropLast(1)
        }
        return true
    }

    fun onCalculatorClear(): String? {
        calculatorJustEvaluated = false
        val previous = _calculatorExpression.value
        if (previous.isEmpty()) return null
        _calculatorExpression.value = ""
        return previous
    }

    fun onCalculatorRestoreExpression(expression: String) {
        calculatorJustEvaluated = false
        _calculatorExpression.value = expression
    }

    fun onCalculatorSmartParenthesis() {
        val current = if (calculatorJustEvaluated) {
            calculatorJustEvaluated = false
            ""
        } else {
            _calculatorExpression.value
        }
        val openCount = current.count { it == '(' }
        val closeCount = current.count { it == ')' }
        val last = current.lastOrNull()
        val canClose = openCount > closeCount && last != null &&
            (last.isDigit() || last == ')' || last == 'π' || last == 'e' ||
                last == '%' || last == '²' || last == '³' || last == '!')
        val token = if (canClose) ")" else "("
        if (current.length < 120) {
            _calculatorExpression.value = current + token
        }
    }

    fun onCalculatorToggleSign() {
        calculatorJustEvaluated = false
        val current = _calculatorExpression.value
        if (current.isEmpty()) {
            _calculatorExpression.value = "-"
            return
        }
        if (current == "-") {
            _calculatorExpression.value = ""
            return
        }
        val eval = QuickMathEvaluator.evaluatePanel(
            current,
            angleUnit = _calculatorAngleUnit.value,
            allowSingleConstantOrNumber = true
        )
        if (eval != null && current.all { it.isDigit() || it == '.' || it == '-' }) {
            _calculatorExpression.value = if (current.startsWith("-")) current.drop(1) else "-$current"
            return
        }
        _calculatorExpression.value = if (current.endsWith("(-")) {
            current.dropLast(2)
        } else {
            "$current(-"
        }
    }

    /**
     * Evalúa la expresión activa. Si ya es un número plano evaluado, devuelve ese número para
     * insertarlo en el campo de texto; si acaba de evaluar una operación, retorna null.
     */
    fun onCalculatorEqualsOrInsert(): String? {
        val current = _calculatorExpression.value
        if (current.isEmpty()) return null
        val opEval = QuickMathEvaluator.evaluatePanel(
            current,
            angleUnit = _calculatorAngleUnit.value,
            allowSingleConstantOrNumber = false
        )
        if (opEval != null) {
            _calculatorLastAnswer.value = opEval.formattedResult
            _calculatorExpression.value = opEval.formattedResult
            calculatorJustEvaluated = true
            return null
        }
        val plainEval = QuickMathEvaluator.evaluatePanel(
            current,
            angleUnit = _calculatorAngleUnit.value,
            allowSingleConstantOrNumber = true
        )
        return plainEval?.formattedResult
    }

    fun onCalculatorInsertAnswer() {
        val ans = _calculatorLastAnswer.value
        if (ans.isNotEmpty()) {
            onCalculatorAppend(ans)
        }
    }

    fun onCalculatorToggleScientific() {
        _calculatorIsScientific.value = !_calculatorIsScientific.value
    }

    fun onCalculatorToggleAngleUnit() {
        _calculatorAngleUnit.value = if (_calculatorAngleUnit.value == QuickMathEvaluator.AngleUnit.DEG) {
            QuickMathEvaluator.AngleUnit.RAD
        } else {
            QuickMathEvaluator.AngleUnit.DEG
        }
    }

    private val _editingClipboardItem = MutableStateFlow<ClipboardItem?>(null)
    val editingClipboardItem: StateFlow<ClipboardItem?> = _editingClipboardItem.asStateFlow()

    private val _clipboardEditText = MutableStateFlow("")
    val clipboardEditText: StateFlow<String> = _clipboardEditText.asStateFlow()

    private val _clipboardEditCursor = MutableStateFlow(0)
    val clipboardEditCursor: StateFlow<Int> = _clipboardEditCursor.asStateFlow()

    val isClipboardEditActive: Boolean
        get() = isClipboardEditCapturing()

    private val _recentEmojis = MutableStateFlow<List<String>>(emptyList())
    val recentEmojis: StateFlow<List<String>> = _recentEmojis.asStateFlow()

    private val _recentSymbols = MutableStateFlow<List<String>>(emptyList())
    val recentSymbols: StateFlow<List<String>> = _recentSymbols.asStateFlow()
    private var recentSymbolsLoaded = false

    // Lista pendiente de emojis recientes para diferir el reordenamiento visual (estilo Gboard)
    // hasta cambiar de categoría o cerrar el panel de emojis.
    private var pendingRecentEmojis: List<String>? = null

    private val _filteredEmojiList = MutableStateFlow<List<EmojiProvider.EmojiGridItem>>(
        if (EmojiProvider.flatGridItems.isNotEmpty()) EmojiProvider.flatGridItems else emptyList()
    )
    val filteredEmojiList: StateFlow<List<EmojiProvider.EmojiGridItem>> = _filteredEmojiList.asStateFlow()

    init {
        viewModelScope.launch {
            EmojiProvider.isLoaded.collect { loaded ->
                if (loaded) {
                    updateFilteredEmojiList()
                }
            }
        }
        viewModelScope.launch {
            EmojiProvider.catalogVersion.collect { version ->
                if (version > 0 && EmojiProvider.isLoaded.value) {
                    updateFilteredEmojiList()
                }
            }
        }
        viewModelScope.launch {
            EmojiProvider.searchIndexVersion.collect { version ->
                if (version > 0 && _emojiSearchQuery.value.isNotEmpty()) {
                    updateFilteredEmojiList()
                }
            }
        }
    }

    // --- Estado Teclado Flotante ---
    private val _isFloatingMode = MutableStateFlow(false)
    val isFloatingMode: StateFlow<Boolean> = _isFloatingMode.asStateFlow()

    // --- Estado Teclado Dividido ---
    private val _isSplitMode = MutableStateFlow(false)
    val isSplitMode: StateFlow<Boolean> = _isSplitMode.asStateFlow()

    // --- Estado Modo Una Mano ("off", "left", "right") ---
    private val _oneHandedMode = MutableStateFlow(ThemeUtils.ONE_HANDED_OFF)
    val oneHandedMode: StateFlow<String> = _oneHandedMode.asStateFlow()

    // --- Estado Modo Incógnito Manual ---
    private val _isIncognitoMode = MutableStateFlow(false)
    val isIncognitoMode: StateFlow<Boolean> = _isIncognitoMode.asStateFlow()

    // --- Estado Tipo de Distribución (Hexagonal / QWERTY) ---
    private val _layoutType = MutableStateFlow(ThemeUtils.DEFAULT_LAYOUT_TYPE)
    val layoutType: StateFlow<String> = _layoutType.asStateFlow()
    private var lastPersistedLayoutType: String? = null

    // --- Estado de Accesos Rápidos (Panel de Funciones + Barra de Sugerencias) ---
    private val _panelQuickActions = MutableStateFlow(QuickActionId.DEFAULT_PANEL_ORDER)
    val panelQuickActions: StateFlow<List<QuickActionId>> = _panelQuickActions.asStateFlow()

    private val _barQuickActions = MutableStateFlow(QuickActionId.DEFAULT_BAR_SLOTS)
    val barQuickActions: StateFlow<List<QuickActionId>> = _barQuickActions.asStateFlow()
    private var quickActionsObserverStarted = false

    // --- Estado Redimensionado (Resize) estilo Gboard ---
    private val _isResizeMode = MutableStateFlow(false)
    val isResizeMode: StateFlow<Boolean> = _isResizeMode.asStateFlow()

    private val _tempKeyboardHeight = MutableStateFlow(50)
    val tempKeyboardHeight: StateFlow<Int> = _tempKeyboardHeight.asStateFlow()

    private val _appliedResizeKeyboardHeight = MutableStateFlow(50)
    val appliedResizeKeyboardHeight: StateFlow<Int> = _appliedResizeKeyboardHeight.asStateFlow()

    private val _tempBottomOffset = MutableStateFlow(30)
    val tempBottomOffset: StateFlow<Int> = _tempBottomOffset.asStateFlow()

    private val _committedKeyboardHeight = MutableStateFlow<Int?>(null)
    val committedKeyboardHeight: StateFlow<Int?> = _committedKeyboardHeight.asStateFlow()

    private val _committedBottomOffset = MutableStateFlow<Int?>(null)
    val committedBottomOffset: StateFlow<Int?> = _committedBottomOffset.asStateFlow()

    private val _dockedCardHeightPx = MutableStateFlow(0)
    val dockedCardHeightPx: StateFlow<Int> = _dockedCardHeightPx.asStateFlow()

    private val _lockedResizeCardHeightPx = MutableStateFlow(0)
    val lockedResizeCardHeightPx: StateFlow<Int> = _lockedResizeCardHeightPx.asStateFlow()

    // Layout y tamaño de tecla vigentes al entrar en modo resize. Se cargan antes de activar el modo, de forma que
    // el overlay nunca se compone con un valor por defecto incorrecto.
    private val _resizeLayoutType = MutableStateFlow(ThemeUtils.DEFAULT_LAYOUT_TYPE)
    val resizeLayoutType: StateFlow<String> = _resizeLayoutType.asStateFlow()

    private val _resizeKeySizePercent = MutableStateFlow(90)
    val resizeKeySizePercent: StateFlow<Int> = _resizeKeySizePercent.asStateFlow()

    private val _resizeShowNumberRow = MutableStateFlow(true)
    val resizeShowNumberRow: StateFlow<Boolean> = _resizeShowNumberRow.asStateFlow()

    private val _isPasswordField = MutableStateFlow(false)
    val isPasswordField: StateFlow<Boolean> = _isPasswordField.asStateFlow()

    fun setIsPasswordField(isPassword: Boolean) {
        _isPasswordField.value = isPassword
    }

    private val _floatingOffsetX = MutableStateFlow(0f)
    val floatingOffsetX: StateFlow<Float> = _floatingOffsetX.asStateFlow()

    private val _floatingOffsetY = MutableStateFlow(0f)
    val floatingOffsetY: StateFlow<Float> = _floatingOffsetY.asStateFlow()

    private val _floatingScale = MutableStateFlow(0.85f)
    val floatingScale: StateFlow<Float> = _floatingScale.asStateFlow()

    private val _floatingCardRect = MutableStateFlow<android.graphics.Rect?>(null)
    val floatingCardRect: StateFlow<android.graphics.Rect?> = _floatingCardRect.asStateFlow()

    fun updateFloatingCardRect(rect: android.graphics.Rect) {
        _floatingCardRect.value = rect
        onActionRequested?.invoke(Action.UpdateFloatingCardRect(rect))
    }

    // --- Callbacks para comunicación con el Service ---
    var onActionRequested: ((Action) -> Unit)? = null

    sealed class Action {
        data class InsertText(val text: String) : Action()
        data class UseClipboardItem(val item: ClipboardItem) : Action()
        data class DismissClipboardSuggestion(val item: ClipboardItem) : Action()
        data class UpdateClipboardItem(val oldItem: ClipboardItem, val newText: String) : Action()
        object DeleteBackward : Action()
        object DeleteWordBackward : Action()
        object DeleteSwipeStart : Action()
        object DeleteSwipeUndoStep : Action()
        object DeleteSwipeEnd : Action()
        data class RestoreDeletedText(val text: String) : Action()
        data class PerformTextEdit(val command: TextEditCommand) : Action()
        object RefreshSelectionState : Action()
        object InsertNewLine : Action()
        data class ReplaceLastWord(val newWord: String, val isLiteralFallback: Boolean = false) : Action()
        data class DeleteLearnedWord(val word: String) : Action()
        data class OpenSettings(val type: SettingsType) : Action()
        object RefreshClipboard : Action()
        object SwitchToNextLanguage : Action()
        object ShowLanguagePicker : Action()
        data class ToggleFloatingMode(val enabled: Boolean) : Action()
        data class UpdateFloatingCardRect(val rect: android.graphics.Rect) : Action()
    }

    enum class SettingsType { GENERAL, THEMES, PERMISSIONS }

    // --- Lógica de Negocio / UI ---

    fun loadFloatingSettings(context: Context) {
        val appContext = context.applicationContext
        val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        viewModelScope.launch(Dispatchers.IO) {
            val prefs = ThemeUtils.getDataStore(appContext).data.first()
            val autoLandscape = prefs[ThemeUtils.AUTO_FLOATING_IN_LANDSCAPE] ?: true

            val targetFloating = if (autoLandscape && isLandscape) {
                true
            } else {
                prefs[ThemeUtils.FLOATING_KEYBOARD_ENABLED] ?: false
            }
            _isFloatingMode.value = targetFloating
            _floatingOffsetX.value = prefs[ThemeUtils.FLOATING_KEYBOARD_X] ?: 0f
            _floatingOffsetY.value = prefs[ThemeUtils.FLOATING_KEYBOARD_Y] ?: 0f
            _floatingScale.value = prefs[ThemeUtils.FLOATING_KEYBOARD_SCALE] ?: 0.85f
            _isSplitMode.value = prefs[ThemeUtils.SPLIT_KEYBOARD_ENABLED] ?: false
            _oneHandedMode.value = prefs[ThemeUtils.ONE_HANDED_MODE] ?: ThemeUtils.ONE_HANDED_OFF
            syncPersistedLayoutType(ThemeUtils.getLayoutType(prefs))
            _panelQuickActions.value = QuickActionId.parsePanelOrder(prefs[ThemeUtils.FUNCTIONS_PANEL_ORDER])
            _barQuickActions.value = QuickActionId.parseBarSlots(prefs[ThemeUtils.SUGGESTIONS_BAR_SHORTCUTS])
            withContext(Dispatchers.Main) {
                onActionRequested?.invoke(Action.ToggleFloatingMode(targetFloating))
            }
        }
        observeQuickActionsConfig(appContext)
    }

    fun observeQuickActionsConfig(context: Context) {
        if (quickActionsObserverStarted) return
        quickActionsObserverStarted = true
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            ThemeUtils.getDataStore(appContext).data
                .map { prefs ->
                    Triple(
                        ThemeUtils.getLayoutType(prefs),
                        prefs[ThemeUtils.FUNCTIONS_PANEL_ORDER],
                        prefs[ThemeUtils.SUGGESTIONS_BAR_SHORTCUTS]
                    )
                }
                .distinctUntilChanged()
                .collect { (layoutType, panelOrderRaw, barShortcutsRaw) ->
                    syncPersistedLayoutType(layoutType)
                    _panelQuickActions.value = QuickActionId.parsePanelOrder(panelOrderRaw)
                    _barQuickActions.value = QuickActionId.parseBarSlots(barShortcutsRaw)
                }
        }
    }

    fun syncPersistedLayoutType(persistedLayout: String) {
        if (lastPersistedLayoutType != persistedLayout) {
            lastPersistedLayoutType = persistedLayout
            _layoutType.value = persistedLayout
        }
    }

    fun updatePanelQuickActionsOrder(newOrder: List<QuickActionId>, context: Context) {
        val sanitized = QuickActionId.parsePanelOrder(QuickActionId.serialize(newOrder))
        _panelQuickActions.value = sanitized
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            ThemeUtils.getDataStore(appContext).edit { prefs ->
                prefs[ThemeUtils.FUNCTIONS_PANEL_ORDER] = QuickActionId.serialize(sanitized)
            }
        }
    }

    fun assignBarShortcutSlot(slotIndex: Int, action: QuickActionId, context: Context) {
        val updated = QuickActionId.assignSlot(_barQuickActions.value, slotIndex, action)
        _barQuickActions.value = updated
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            ThemeUtils.getDataStore(appContext).edit { prefs ->
                prefs[ThemeUtils.SUGGESTIONS_BAR_SHORTCUTS] = QuickActionId.serialize(updated)
            }
        }
    }

    fun setFloatingMode(enabled: Boolean, context: Context? = null) {
        _isFloatingMode.value = enabled
        if (enabled && _oneHandedMode.value != ThemeUtils.ONE_HANDED_OFF) {
            _oneHandedMode.value = ThemeUtils.ONE_HANDED_OFF
        }
        val appContext = context?.applicationContext
        if (appContext != null) {
            viewModelScope.launch(Dispatchers.IO) {
                ThemeUtils.getDataStore(appContext).edit { prefs ->
                    prefs[ThemeUtils.FLOATING_KEYBOARD_ENABLED] = enabled
                    if (enabled) prefs[ThemeUtils.ONE_HANDED_MODE] = ThemeUtils.ONE_HANDED_OFF
                }
            }
        }
        onActionRequested?.invoke(Action.ToggleFloatingMode(enabled))
    }

    fun toggleFloatingMode(context: Context) {
        val newState = !_isFloatingMode.value
        setFloatingMode(newState, context)
        setCurrentView("keyboard")
    }

    fun toggleSplitMode(context: Context) {
        val newState = !_isSplitMode.value
        _isSplitMode.value = newState
        if (newState && _oneHandedMode.value != ThemeUtils.ONE_HANDED_OFF) {
            _oneHandedMode.value = ThemeUtils.ONE_HANDED_OFF
        }
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            ThemeUtils.getDataStore(appContext).edit { prefs ->
                prefs[ThemeUtils.SPLIT_KEYBOARD_ENABLED] = newState
                if (newState) prefs[ThemeUtils.ONE_HANDED_MODE] = ThemeUtils.ONE_HANDED_OFF
            }
        }
        setCurrentView("keyboard")
    }

    fun toggleOneHandedMode(context: Context) {
        val nextMode = if (_oneHandedMode.value == ThemeUtils.ONE_HANDED_OFF) {
            ThemeUtils.ONE_HANDED_RIGHT
        } else {
            ThemeUtils.ONE_HANDED_OFF
        }
        setOneHandedMode(nextMode, context)
        setCurrentView("keyboard")
    }

    fun switchOneHandedSide(context: Context) {
        val nextMode = if (_oneHandedMode.value == ThemeUtils.ONE_HANDED_LEFT) {
            ThemeUtils.ONE_HANDED_RIGHT
        } else {
            ThemeUtils.ONE_HANDED_LEFT
        }
        setOneHandedMode(nextMode, context)
    }

    fun exitOneHandedMode(context: Context) {
        setOneHandedMode(ThemeUtils.ONE_HANDED_OFF, context)
    }

    private fun setOneHandedMode(mode: String, context: Context) {
        _oneHandedMode.value = mode
        val turningOn = mode != ThemeUtils.ONE_HANDED_OFF
        if (turningOn) {
            if (_isFloatingMode.value) {
                _isFloatingMode.value = false
                onActionRequested?.invoke(Action.ToggleFloatingMode(false))
            }
            if (_isSplitMode.value) {
                _isSplitMode.value = false
            }
        }
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            ThemeUtils.getDataStore(appContext).edit { prefs ->
                prefs[ThemeUtils.ONE_HANDED_MODE] = mode
                if (turningOn) {
                    prefs[ThemeUtils.FLOATING_KEYBOARD_ENABLED] = false
                    prefs[ThemeUtils.SPLIT_KEYBOARD_ENABLED] = false
                }
            }
        }
    }

    fun toggleIncognitoMode() {
        _isIncognitoMode.value = !_isIncognitoMode.value
        setCurrentView("keyboard")
    }

    fun onTextEditCommand(command: TextEditCommand) {
        onActionRequested?.invoke(Action.PerformTextEdit(command))
    }

    fun toggleLayoutType(context: Context) {
        val currentLayout = _layoutType.value
        val newLayout = if (currentLayout == "qwerty") "default" else "qwerty"
        _layoutType.value = newLayout
        setCurrentView("keyboard")
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            ThemeUtils.getDataStore(appContext).edit { prefs ->
                prefs[ThemeUtils.KEYBOARD_LAYOUT_TYPE] = newLayout
            }
        }
    }

    // --- Métodos de Redimensionado (Resize Mode) ---
    fun startResizeMode(context: Context, isButtonNav: Boolean = isButtonNavigation(context)) {
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            val prefs = ThemeUtils.getDataStore(appContext).data.first()
            val storedHeight = prefs[ThemeUtils.KEYBOARD_HEIGHT] ?: 50
            val defaultOffset = if (isButtonNav) 0 else 30
            val savedOffset = prefs[ThemeUtils.KEYBOARD_BOTTOM_OFFSET]
            val resolvedStoredOffset = if (isButtonNav && savedOffset == 30) 0 else (savedOffset ?: defaultOffset)
            val layout = ThemeUtils.getLayoutType(prefs)
            val keySizePercent = ThemeUtils.getKeySizeForLayout(prefs, layout)
            val numberRowMode = ThemeUtils.getNumberRowMode(prefs)
            withContext(Dispatchers.Main) {
                val initialHeight = _committedKeyboardHeight.value ?: storedHeight
                _tempKeyboardHeight.value = initialHeight
                _appliedResizeKeyboardHeight.value = initialHeight
                _tempBottomOffset.value = _committedBottomOffset.value ?: resolvedStoredOffset
                _resizeLayoutType.value = layout
                _resizeKeySizePercent.value = keySizePercent
                _resizeShowNumberRow.value = (numberRowMode == ThemeUtils.NUMBER_ROW_ALWAYS)
                _lockedResizeCardHeightPx.value = _dockedCardHeightPx.value
                clearInternalInputCapture()
                _isResizeMode.value = true
                _currentView.value = "keyboard"
            }
        }
    }

    fun updateTempHeight(height: Int) {
        val clamped = height.coerceIn(30, 100)
        if (_tempKeyboardHeight.value != clamped) {
            _tempKeyboardHeight.value = clamped
        }
        if (_appliedResizeKeyboardHeight.value != clamped) {
            _appliedResizeKeyboardHeight.value = clamped
        }
    }

    fun updateTempBottomOffset(bottomOffset: Int) {
        val clamped = bottomOffset.coerceIn(0, 100)
        if (_tempBottomOffset.value != clamped) {
            _tempBottomOffset.value = clamped
        }
    }

    fun commitResizeHeightPreview() {
        _appliedResizeKeyboardHeight.value = _tempKeyboardHeight.value
    }

    fun updateDockedCardHeightPx(heightPx: Int) {
        if (_dockedCardHeightPx.value != heightPx) {
            _dockedCardHeightPx.value = heightPx
        }
    }

    fun resetResizeToDefaults(isButtonNav: Boolean = false) {
        _tempKeyboardHeight.value = 50
        _appliedResizeKeyboardHeight.value = 50
        _tempBottomOffset.value = if (isButtonNav) 0 else 30
    }

    private var saveResizeJob: kotlinx.coroutines.Job? = null

    fun saveResizeAndExit(context: Context) {
        val h = _tempKeyboardHeight.value
        val offset = _tempBottomOffset.value
        _appliedResizeKeyboardHeight.value = h
        _committedKeyboardHeight.value = h
        _committedBottomOffset.value = offset
        _isResizeMode.value = false
        _lockedResizeCardHeightPx.value = 0

        val appContext = context.applicationContext
        saveResizeJob?.cancel()
        saveResizeJob = viewModelScope.launch(Dispatchers.IO) {
            val dataStore = ThemeUtils.getDataStore(appContext)
            dataStore.edit { prefs ->
                prefs[ThemeUtils.KEYBOARD_HEIGHT] = h
                prefs[ThemeUtils.KEYBOARD_BOTTOM_OFFSET] = offset
            }
            _committedKeyboardHeight.compareAndSet(h, null)
            _committedBottomOffset.compareAndSet(offset, null)
        }
    }

    fun cancelResizeMode() {
        _isResizeMode.value = false
        _lockedResizeCardHeightPx.value = 0
    }

    private var floatingPositionPersistJob: kotlinx.coroutines.Job? = null
    private var floatingScalePersistJob: kotlinx.coroutines.Job? = null

    fun flushPendingFloatingPrefs(context: Context) {
        val hasPendingPos = floatingPositionPersistJob?.isActive == true
        val hasPendingScale = floatingScalePersistJob?.isActive == true
        if (!hasPendingPos && !hasPendingScale) return
        floatingPositionPersistJob?.cancel()
        floatingPositionPersistJob = null
        floatingScalePersistJob?.cancel()
        floatingScalePersistJob = null
        val appContext = context.applicationContext
        val x = _floatingOffsetX.value
        val y = _floatingOffsetY.value
        val scale = _floatingScale.value
        viewModelScope.launch(Dispatchers.IO) {
            ThemeUtils.getDataStore(appContext).edit { prefs ->
                if (hasPendingPos) {
                    prefs[ThemeUtils.FLOATING_KEYBOARD_X] = x
                    prefs[ThemeUtils.FLOATING_KEYBOARD_Y] = y
                }
                if (hasPendingScale) {
                    prefs[ThemeUtils.FLOATING_KEYBOARD_SCALE] = scale
                }
            }
        }
    }

    fun updateFloatingPosition(x: Float, y: Float, context: Context? = null) {
        _floatingOffsetX.value = x
        _floatingOffsetY.value = y
        val appContext = context?.applicationContext
        if (appContext != null) {
            floatingPositionPersistJob?.cancel()
            floatingPositionPersistJob = viewModelScope.launch(Dispatchers.IO) {
                kotlinx.coroutines.delay(250L)
                ThemeUtils.getDataStore(appContext).edit { prefs ->
                    prefs[ThemeUtils.FLOATING_KEYBOARD_X] = _floatingOffsetX.value
                    prefs[ThemeUtils.FLOATING_KEYBOARD_Y] = _floatingOffsetY.value
                }
            }
        }
    }

    fun updateFloatingScale(scale: Float, context: Context? = null) {
        val clampedScale = scale.coerceIn(0.60f, 1.25f)
        _floatingScale.value = clampedScale
        val appContext = context?.applicationContext
        if (appContext != null) {
            floatingScalePersistJob?.cancel()
            floatingScalePersistJob = viewModelScope.launch(Dispatchers.IO) {
                kotlinx.coroutines.delay(250L)
                ThemeUtils.getDataStore(appContext).edit { prefs ->
                    prefs[ThemeUtils.FLOATING_KEYBOARD_SCALE] = _floatingScale.value
                }
            }
        }
    }

    fun resetFloatingPosition(context: Context? = null) {
        updateFloatingPosition(0f, 0f, context)
        updateFloatingScale(0.85f, context)
    }

    // --- Lógica de Negocio / UI ---

    fun updateSuggestions(newList: List<String>) {
        _suggestions.value = newList
    }

    fun updateClipboardHistory(newList: List<ClipboardItem>) {
        _clipboardHistory.value = newList
    }

    fun updateKeyboardTheme(theme: KeyboardTheme?) {
        _keyboardTheme.value = theme
    }

    fun updateCurrentLocale(locale: String) {
        _currentLocale.value = locale
        if (_emojiSearchQuery.value.isNotEmpty()) {
            updateFilteredEmojiList()
        }
    }

    fun setCurrentView(view: String, context: Context? = null) {
        if (_currentView.value == "emoji" && view != "emoji") {
            commitPendingRecentEmojis()
        }
        _currentView.value = view
        _isResizeMode.value = false
        _clipboardItemWithOptions.value = null
        if (view == "clipboard") {
            onActionRequested?.invoke(Action.RefreshClipboard)
        }
        if (view == "text_edit") {
            onActionRequested?.invoke(Action.RefreshSelectionState)
        }
        if (view == "credentials" && context != null) {
            loadCredentials(context)
        }
        if (view != "emoji") {
            val needsEmojiReset = _emojiSearchQuery.value.isNotEmpty() ||
                _isEmojiSearchActive.value ||
                isShowingStaleEmojiSearchList()
            _emojiSearchQuery.value = ""
            _isEmojiSearchActive.value = false
            if (needsEmojiReset) {
                updateFilteredEmojiList()
            }
        } else {
            commitPendingRecentEmojis()
            ensureEmojiListPopulated()
        }
        if (view != "clipboard") {
            _editingClipboardItem.value = null
            _clipboardEditText.value = ""
            _clipboardEditCursor.value = 0
        }
        if (view != "credentials") {
            _credentialsSearchQuery.value = ""
            _isCredentialsSearchActive.value = false
            CredentialsManager.setKeyboardUnlocked(false)
            _pendingView.value = null
        }
    }

    fun startClipboardEdit(item: ClipboardItem) {
        if (item.isImage) return
        _clipboardItemWithOptions.value = null
        _editingClipboardItem.value = item
        _clipboardEditText.value = item.text
        _clipboardEditCursor.value = item.text.length
    }

    fun cancelClipboardEdit() {
        _editingClipboardItem.value = null
        _clipboardEditText.value = ""
        _clipboardEditCursor.value = 0
    }

    fun setClipboardEditCursor(offset: Int) {
        _clipboardEditCursor.value = offset.coerceIn(0, _clipboardEditText.value.length)
    }

    fun moveClipboardEditCursor(direction: Int) {
        val text = _clipboardEditText.value
        val cursor = _clipboardEditCursor.value.coerceIn(0, text.length)
        if (direction < 0 && cursor > 0) {
            val it = BreakIterator.getCharacterInstance()
            it.setText(text)
            val prev = it.preceding(cursor)
            _clipboardEditCursor.value = if (prev != BreakIterator.DONE) prev else (cursor - 1).coerceAtLeast(0)
        } else if (direction > 0 && cursor < text.length) {
            val it = BreakIterator.getCharacterInstance()
            it.setText(text)
            val next = it.following(cursor)
            _clipboardEditCursor.value = if (next != BreakIterator.DONE) next else (cursor + 1).coerceAtMost(text.length)
        }
    }

    fun clearClipboardEditText() {
        _clipboardEditText.value = ""
        _clipboardEditCursor.value = 0
    }

    fun saveClipboardEdit(context: Context) {
        val oldItem = _editingClipboardItem.value ?: return
        val trimmed = _clipboardEditText.value.trim()
        if (trimmed.isEmpty()) return

        val actionHandler = onActionRequested
        if (actionHandler != null) {
            actionHandler.invoke(Action.UpdateClipboardItem(oldItem, trimmed))
        } else {
            val appContext = context.applicationContext
            viewModelScope.launch(Dispatchers.IO) {
                com.example.mantiskeyboard.logic.managers.ClipboardHistoryManager.updateItem(
                    appContext,
                    oldItem,
                    trimmed
                )
            }
        }
        cancelClipboardEdit()
    }

    private fun isShowingStaleEmojiSearchList(): Boolean {
        val current = _filteredEmojiList.value
        if (current.isEmpty()) return EmojiProvider.flatGridItems.isNotEmpty()
        val first = current.firstOrNull()
        return first is EmojiProvider.EmojiGridItem.Header && first.name == "Resultados"
    }

    fun ensureEmojiListPopulated() {
        if (_emojiSearchQuery.value.isEmpty() && isShowingStaleEmojiSearchList()) {
            updateFilteredEmojiList()
        }
    }

    fun setEmojiSearchActive(active: Boolean) {
        _isEmojiSearchActive.value = active
        if (!active) {
            val hadQuery = _emojiSearchQuery.value.isNotEmpty()
            _emojiSearchQuery.value = ""
            if (hadQuery || isShowingStaleEmojiSearchList()) {
                updateFilteredEmojiList()
            }
        }
    }

    fun setCredentialsSearchActive(active: Boolean) {
        _isCredentialsSearchActive.value = active
        if (!active) _credentialsSearchQuery.value = ""
    }

    fun updateCredentialsSearchQuery(query: String) {
        _credentialsSearchQuery.value = query
    }

    fun onEmojiSelected(emoji: String) {
        onActionRequested?.invoke(Action.InsertText(emoji))
    }

    fun clearInternalInputCapture(preserveCredentialsSearch: Boolean = false) {
        if (_isEmojiSearchActive.value || _emojiSearchQuery.value.isNotEmpty() || isShowingStaleEmojiSearchList()) {
            _isEmojiSearchActive.value = false
            _emojiSearchQuery.value = ""
            updateFilteredEmojiList()
        }
        if (_editingClipboardItem.value != null || _clipboardEditText.value.isNotEmpty()) {
            _editingClipboardItem.value = null
            _clipboardEditText.value = ""
            _clipboardEditCursor.value = 0
        }
        if (!preserveCredentialsSearch && (_isCredentialsSearchActive.value || _credentialsSearchQuery.value.isNotEmpty())) {
            _isCredentialsSearchActive.value = false
            _credentialsSearchQuery.value = ""
        }
    }

    private fun isClipboardEditCapturing(): Boolean =
        _editingClipboardItem.value != null && _currentView.value == "clipboard"

    private fun isEmojiSearchCapturing(): Boolean =
        _isEmojiSearchActive.value && _currentView.value == "emoji"

    private fun isCredentialsSearchCapturing(): Boolean =
        _isCredentialsSearchActive.value && _currentView.value == "credentials"

    fun isSearchModeActive(): Boolean {
        return isEmojiSearchCapturing() || isCredentialsSearchCapturing() || isClipboardEditCapturing()
    }

    private fun clearStaleCaptureIfOnKeyboard() {
        if (_currentView.value == "keyboard" &&
            (_editingClipboardItem.value != null || _isEmojiSearchActive.value || _isCredentialsSearchActive.value)
        ) {
            clearInternalInputCapture()
        }
    }

    fun onCharTyped(text: String) {
        if (isClipboardEditCapturing()) {
            val current = _clipboardEditText.value
            val cursor = _clipboardEditCursor.value.coerceIn(0, current.length)
            _clipboardEditText.value = current.substring(0, cursor) + text + current.substring(cursor)
            _clipboardEditCursor.value = cursor + text.length
        } else if (isEmojiSearchCapturing()) {
            updateEmojiSearchQuery(_emojiSearchQuery.value + text)
        } else if (isCredentialsSearchCapturing()) {
            updateCredentialsSearchQuery(_credentialsSearchQuery.value + text)
        } else if (_currentView.value == "keyboard") {
            clearStaleCaptureIfOnKeyboard()
            clearUndoDeletedText()
            onActionRequested?.invoke(Action.InsertText(text))
        }
    }

    fun onDelete() {
        if (isClipboardEditCapturing()) {
            val current = _clipboardEditText.value
            val cursor = _clipboardEditCursor.value.coerceIn(0, current.length)
            if (cursor > 0) {
                val it = BreakIterator.getCharacterInstance()
                it.setText(current)
                val prev = it.preceding(cursor)
                val deleteStart = if (prev != BreakIterator.DONE) prev else (cursor - 1).coerceAtLeast(0)
                _clipboardEditText.value = current.removeRange(deleteStart, cursor)
                _clipboardEditCursor.value = deleteStart
            }
        } else if (isEmojiSearchCapturing()) {
            val current = _emojiSearchQuery.value
            if (current.isNotEmpty()) {
                updateEmojiSearchQuery(current.dropLast(1))
            } else {
                setEmojiSearchActive(false)
            }
        } else if (isCredentialsSearchCapturing()) {
            val current = _credentialsSearchQuery.value
            if (current.isNotEmpty()) {
                updateCredentialsSearchQuery(current.dropLast(1))
            } else {
                setCredentialsSearchActive(false)
            }
        } else if (_currentView.value == "keyboard" || _currentView.value == "text_edit") {
            clearStaleCaptureIfOnKeyboard()
            clearUndoDeletedText()
            onActionRequested?.invoke(Action.DeleteBackward)
        }
    }

    fun onDeleteSwipeStart() {
        if ((_currentView.value == "keyboard" || _currentView.value == "text_edit") && !isSearchModeActive()) {
            clearUndoDeletedText()
            onActionRequested?.invoke(Action.DeleteSwipeStart)
        }
    }

    fun onDeleteSwipeUndoStep() {
        if ((_currentView.value == "keyboard" || _currentView.value == "text_edit") && !isSearchModeActive()) {
            onActionRequested?.invoke(Action.DeleteSwipeUndoStep)
        }
    }

    fun onDeleteSwipeEnd() {
        if ((_currentView.value == "keyboard" || _currentView.value == "text_edit") && !isSearchModeActive()) {
            onActionRequested?.invoke(Action.DeleteSwipeEnd)
        }
    }

    fun restoreUndoDeletedText() {
        val text = _undoDeletedText.value ?: return
        _undoDeletedText.value = null
        onActionRequested?.invoke(Action.RestoreDeletedText(text))
    }

    fun onDeleteWord() {
        if (isClipboardEditCapturing()) {
            val current = _clipboardEditText.value
            val cursor = _clipboardEditCursor.value.coerceIn(0, current.length)
            if (cursor > 0) {
                var idx = cursor
                if (current[idx - 1] == '\n') {
                    idx--
                } else {
                    while (idx > 0 && (current[idx - 1] == ' ' || current[idx - 1] == '\t')) {
                        idx--
                    }
                    if (idx > 0 && current[idx - 1] != '\n') {
                        val lastCh = current[idx - 1]
                        if (lastCh.isLetterOrDigit() || lastCh == '\'' || lastCh == '’') {
                            while (idx > 0 && (current[idx - 1].isLetterOrDigit() || current[idx - 1] == '\'' || current[idx - 1] == '’')) {
                                idx--
                            }
                        } else {
                            val it = BreakIterator.getCharacterInstance()
                            it.setText(current)
                            val prev = it.preceding(idx)
                            idx = if (prev != BreakIterator.DONE) prev else (idx - 1).coerceAtLeast(0)
                        }
                    }
                }
                _clipboardEditText.value = current.removeRange(idx, cursor)
                _clipboardEditCursor.value = idx
            }
        } else if (isSearchModeActive()) {
            onDelete()
        } else if (_currentView.value == "keyboard" || _currentView.value == "text_edit") {
            clearStaleCaptureIfOnKeyboard()
            onActionRequested?.invoke(Action.DeleteWordBackward)
        }
    }

    fun onEnter() {
        if (isClipboardEditCapturing()) {
            onCharTyped("\n")
        } else if (isEmojiSearchCapturing()) {
            setEmojiSearchActive(false)
        } else if (isCredentialsSearchCapturing()) {
            setCredentialsSearchActive(false)
        } else if (_currentView.value == "keyboard") {
            clearStaleCaptureIfOnKeyboard()
            onActionRequested?.invoke(Action.InsertNewLine)
        }
    }

    private val _learnedWordToDelete = MutableStateFlow<String?>(null)
    val learnedWordToDelete: StateFlow<String?> = _learnedWordToDelete.asStateFlow()

    fun setLearnedWordToDelete(word: String?) {
        _learnedWordToDelete.value = word
    }

    fun deleteLearnedWord(word: String) {
        onActionRequested?.invoke(Action.DeleteLearnedWord(word))
        _learnedWordToDelete.value = null
    }

    fun onSuggestionClick(suggestion: String, isLiteralFallback: Boolean = false) {
        onActionRequested?.invoke(Action.ReplaceLastWord("$suggestion ", isLiteralFallback))
    }

    fun onClipboardItemClick(item: ClipboardItem) {
        onActionRequested?.invoke(Action.UseClipboardItem(item))
        setCurrentView("keyboard")
    }

    fun dismissClipboardSuggestion(item: ClipboardItem) {
        onActionRequested?.invoke(Action.DismissClipboardSuggestion(item))
    }

    fun updateStickyEmojiVariants(variants: Map<String, String>) {
        if (_stickyEmojiVariants.value != variants) {
            _stickyEmojiVariants.value = variants
        }
    }

    fun setStickyEmojiVariant(canonical: String, variant: String) {
        if (_stickyEmojiVariants.value[canonical] == variant) return
        _stickyEmojiVariants.value = _stickyEmojiVariants.value + (canonical to variant)
    }

    fun updateRecentEmojis(emojis: List<String>) {
        val effective = pendingRecentEmojis ?: emojis
        pendingRecentEmojis = null
        if (_recentEmojis.value == effective && _filteredEmojiList.value.isNotEmpty()) return
        _recentEmojis.value = effective
        updateFilteredEmojiList()
    }

    fun commitPendingRecentEmojis() {
        val pending = pendingRecentEmojis ?: return
        pendingRecentEmojis = null
        if (_recentEmojis.value != pending) {
            _recentEmojis.value = pending
            updateFilteredEmojiList()
        }
    }

    private var saveRecentEmojisJob: Job? = null
    private var saveRecentSymbolsJob: Job? = null

    fun loadRecentSymbolsIfNeeded(context: Context, delimiter: String) {
        if (recentSymbolsLoaded) return
        recentSymbolsLoaded = true
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            ThemeUtils.ensureTransientDataMigrated(appContext)
            val saved = (ThemeUtils.getTransientDataStore(appContext).data.first()[ThemeUtils.RECENT_SYMBOLS] ?: "")
                .split(delimiter)
                .filter { it.isNotEmpty() }
            if (saved.isNotEmpty() && _recentSymbols.value.isEmpty()) {
                _recentSymbols.value = saved
            }
        }
    }

    fun saveRecentSymbol(context: Context, symbol: String, delimiter: String, maxCount: Int) {
        val updated = (listOf(symbol) + _recentSymbols.value.filterNot { it == symbol }).take(maxCount)
        _recentSymbols.value = updated
        recentSymbolsLoaded = true
        val appContext = context.applicationContext
        saveRecentSymbolsJob?.cancel()
        saveRecentSymbolsJob = viewModelScope.launch(Dispatchers.IO) {
            ThemeUtils.getTransientDataStore(appContext).edit { prefs ->
                prefs[ThemeUtils.RECENT_SYMBOLS] = updated.joinToString(delimiter)
            }
        }
    }

    fun saveRecentEmoji(context: Context, emoji: String) {
        val current = pendingRecentEmojis ?: _recentEmojis.value
        val targetCanonical = EmojiProvider.getCanonicalEmoji(emoji)
        val filtered = current.filter { EmojiProvider.getCanonicalEmoji(it) != targetCanonical }
        val newList = (listOf(emoji) + filtered).take(30)
        pendingRecentEmojis = newList
        val appContext = context.applicationContext
        saveRecentEmojisJob?.cancel()
        saveRecentEmojisJob = viewModelScope.launch(Dispatchers.IO) {
            val snapshot = pendingRecentEmojis ?: _recentEmojis.value
            ThemeUtils.ensureTransientDataMigrated(appContext)
            ThemeUtils.getTransientDataStore(appContext).edit { prefs ->
                prefs[ThemeUtils.RECENT_EMOJIS] = snapshot.joinToString(",")
            }
        }
    }

    fun updateEmojiSearchQuery(query: String) {
        _emojiSearchQuery.value = query
        updateFilteredEmojiList()
    }

    private var emojiFilterJob: Job? = null

    private fun updateFilteredEmojiList() {
        emojiFilterJob?.cancel()
        val query = _emojiSearchQuery.value
        val recents = _recentEmojis.value
        val locale = _currentLocale.value

        if (query.isEmpty() && recents.isEmpty() && EmojiProvider.flatGridItems.isNotEmpty()) {
            _filteredEmojiList.value = EmojiProvider.flatGridItems
            return
        }

        emojiFilterJob = viewModelScope.launch {
            val list = withContext(Dispatchers.Default) {
                val result = mutableListOf<EmojiProvider.EmojiGridItem>()
                if (query.isEmpty()) {
                    val supportedRecents = recents.filter { EmojiProvider.isEmojiSupported(it) }
                    if (supportedRecents.isNotEmpty()) {
                        result.add(EmojiProvider.EmojiGridItem.Header("Recientes", 0))
                        supportedRecents.forEach {
                            val canonical = EmojiProvider.getCanonicalEmoji(it)
                            val family = EmojiProvider.getEmojiFamily(canonical)
                            result.add(EmojiProvider.EmojiGridItem.Emoji(it, "Recientes", 0, canonical, family))
                        }
                    }
                    result.addAll(EmojiProvider.flatGridItems)
                } else {
                    ensureActive()
                    val filtered = EmojiProvider.searchEmojis(query, locale)
                    ensureActive()
                    val collapsed = filtered.map { EmojiProvider.getEmojiFamily(it).neutral ?: it }.distinct()

                    if (collapsed.isNotEmpty()) {
                        result.add(EmojiProvider.EmojiGridItem.Header("Resultados", 0))
                        collapsed.forEach {
                            val family = EmojiProvider.getEmojiFamily(it)
                            result.add(EmojiProvider.EmojiGridItem.Emoji(it, "Search", 0, it, family))
                        }
                    }
                }
                result
            }
            if (isActive &&
                _emojiSearchQuery.value == query &&
                _currentLocale.value == locale &&
                _recentEmojis.value == recents
            ) {
                _filteredEmojiList.value = list
            }
        }
    }

    fun onSettingsClick() {
        onActionRequested?.invoke(Action.OpenSettings(SettingsType.GENERAL))
    }

    fun onThemesClick() {
        onActionRequested?.invoke(Action.OpenSettings(SettingsType.THEMES))
    }

    fun switchToNextLanguage() {
        onActionRequested?.invoke(Action.SwitchToNextLanguage)
    }

    fun showLanguagePicker() {
        onActionRequested?.invoke(Action.ShowLanguagePicker)
    }

    companion object {
        @SuppressLint("DiscouragedApi")
        fun isButtonNavigation(context: Context): Boolean {
            // 1. Resource check: config_navBarInteractionMode (0: 3-button, 1: 2-button, 2: gestures)
            try {
                val resId = context.resources.getIdentifier("config_navBarInteractionMode", "integer", "android")
                if (resId > 0) {
                    val mode = context.resources.getInteger(resId)
                    if (mode == 0 || mode == 1) return true
                    if (mode == 2) return false
                }
            } catch (_: Exception) {}

            // 2. Settings.Secure check: navigation_mode (0: 3-button, 1: 2-button, 2: gestures)
            try {
                val mode = android.provider.Settings.Secure.getInt(context.contentResolver, "navigation_mode", -1)
                if (mode == 0 || mode == 1) return true
                if (mode == 2) return false
            } catch (_: Exception) {}

            return false
        }
    }
}
