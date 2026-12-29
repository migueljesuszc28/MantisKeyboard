package com.example.mantiskeyboard.service

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import com.example.mantiskeyboard.data.repository.TextShortcutsManager
import com.example.mantiskeyboard.logic.engine.PredictionEngine
import com.example.mantiskeyboard.logic.engine.QuickMathEvaluator
import com.example.mantiskeyboard.logic.engine.TouchPoint
import com.example.mantiskeyboard.logic.engine.WordSanitizer
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.logic.managers.KeyboardSoundSynthesizer
import com.example.mantiskeyboard.ui.keyboard.components.KeyboardLayoutEngine
import com.example.mantiskeyboard.ui.keyboard.components.KeyboardView
import java.text.BreakIterator

/**
 * Encapsula y desacopla la lógica de manipulación de texto, autocorrección
 * y borrado seguro para KeyboardService.
 */
class TextEditingEngine(
    private val context: Context,
    private val predictionEngine: PredictionEngine,
    private val runAsync: ((() -> Unit) -> Unit)? = null
) {

    companion object {
        private const val TAG = "TextEditingEngine"
        private const val MAX_UNDO_STACK_SIZE = 50
        private const val MAX_UNDO_SNAPSHOT_CHARS = 2_000
        private const val UNDO_COALESCE_TIMEOUT_MS = 1000L
        private const val UNDO_DELETE_CHUNK_CHARS = 12
        private val PUNCTUATION_STRINGS = setOf(".", ",", "!", "?", ";", ":")

        private fun isBoundaryChar(ch: Char): Boolean = when (ch) {
            '.', ',', '!', '?', ';', ':', '\n' -> true
            else -> ch.isWhitespace()
        }

        private fun extractLastToken(text: String): String {
            var end = text.length
            while (end > 0 && text[end - 1].isWhitespace()) end--
            if (end == 0) return ""
            var start = end - 1
            while (start >= 0 && text[start] != ' ' && text[start] != '\n' && text[start] != '\t') {
                start--
            }
            return text.substring(start + 1, end)
        }
        private val charBreakIterator: ThreadLocal<BreakIterator> = ThreadLocal.withInitial {
            BreakIterator.getCharacterInstance()
        }

        fun createSoftKeyboardKeyEvent(
            action: Int,
            keyCode: Int,
            downTime: Long,
            eventTime: Long = downTime,
            metaState: Int = 0
        ): KeyEvent = KeyEvent(
            downTime,
            eventTime,
            action,
            keyCode,
            0,
            metaState,
            KeyCharacterMap.VIRTUAL_KEYBOARD,
            0,
            KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        )

        fun sendSoftDownUpKeyEvents(ic: InputConnection, keyCode: Int, metaState: Int = 0): Boolean {
            val downTime = SystemClock.uptimeMillis()
            val downSent = try {
                ic.sendKeyEvent(createSoftKeyboardKeyEvent(KeyEvent.ACTION_DOWN, keyCode, downTime, downTime, metaState))
            } catch (t: Throwable) {
                Log.w(TAG, "sendKeyEvent(DOWN, $keyCode) failed", t)
                false
            }
            if (!downSent) return false
            val upTime = SystemClock.uptimeMillis()
            return try {
                ic.sendKeyEvent(createSoftKeyboardKeyEvent(KeyEvent.ACTION_UP, keyCode, downTime, upTime, metaState))
            } catch (t: Throwable) {
                Log.w(TAG, "sendKeyEvent(UP, $keyCode) failed", t)
                false
            }
        }
    }

    fun moveCursorDirection(ic: InputConnection, dx: Int, dy: Int, extendSelection: Boolean): Boolean {
        val keyCode = when {
            dx < 0 -> KeyEvent.KEYCODE_DPAD_LEFT
            dx > 0 -> KeyEvent.KEYCODE_DPAD_RIGHT
            dy < 0 -> KeyEvent.KEYCODE_DPAD_UP
            dy > 0 -> KeyEvent.KEYCODE_DPAD_DOWN
            else -> return false
        }
        if (!canMoveCursorDirection(ic, dx, dy)) {
            return false
        }
        return sendNavigationKeyWithOptionalShift(ic, keyCode, extendSelection)
    }

    private fun canMoveCursorDirection(ic: InputConnection, dx: Int, dy: Int): Boolean {
        val surrounding = safeGetSurroundingOrNull(ic, 1, 1)
        if (surrounding != null) {
            val hasSelection = surrounding.selected.isNotEmpty()
            return when {
                dx < 0 || dy < 0 -> hasSelection || surrounding.before.isNotEmpty()
                dx > 0 || dy > 0 -> hasSelection || surrounding.after.isNotEmpty()
                else -> false
            }
        }
        if (!safeGetSelectedText(ic).isNullOrEmpty()) return true
        return when {
            dx < 0 || dy < 0 -> !safeGetTextBeforeCursor(ic, 1).isNullOrEmpty()
            dx > 0 || dy > 0 -> !safeGetTextAfterCursor(ic, 1).isNullOrEmpty()
            else -> false
        }
    }

    fun moveCursorLineEdge(ic: InputConnection, toEnd: Boolean, extendSelection: Boolean): Boolean {
        val keyCode = if (toEnd) KeyEvent.KEYCODE_MOVE_END else KeyEvent.KEYCODE_MOVE_HOME
        return sendNavigationKeyWithOptionalShift(ic, keyCode, extendSelection)
    }

    private fun sendNavigationKeyWithOptionalShift(
        ic: InputConnection,
        keyCode: Int,
        extendSelection: Boolean
    ): Boolean {
        return if (extendSelection) {
            val now = SystemClock.uptimeMillis()
            val shiftMeta = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
            try {
                ic.sendKeyEvent(createSoftKeyboardKeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, now, now, shiftMeta))
                val sent = sendSoftDownUpKeyEvents(ic, keyCode, shiftMeta)
                ic.sendKeyEvent(createSoftKeyboardKeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, now, SystemClock.uptimeMillis(), 0))
                sent
            } catch (t: Throwable) {
                Log.w(TAG, "sendNavigationKeyWithOptionalShift($keyCode) failed", t)
                false
            }
        } else {
            sendSoftDownUpKeyEvents(ic, keyCode)
        }
    }

    fun performContextAction(ic: InputConnection, contextMenuActionId: Int): Boolean {
        val handled = try {
            ic.performContextMenuAction(contextMenuActionId)
        } catch (t: Throwable) {
            Log.w(TAG, "performContextMenuAction($contextMenuActionId) failed", t)
            false
        }
        if (handled) return true
        // Fallback Ctrl+Z / Ctrl+Y para editores que manejan Undo/Redo por atajo de teclado
        val ctrlMeta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        return when (contextMenuActionId) {
            android.R.id.undo -> sendSoftDownUpKeyEvents(ic, KeyEvent.KEYCODE_Z, ctrlMeta)
            android.R.id.redo -> sendSoftDownUpKeyEvents(ic, KeyEvent.KEYCODE_Y, ctrlMeta)
            else -> false
        }
    }

    data class UndoSnapshot(
        val text: String,
        val selectionStart: Int,
        val selectionEnd: Int
    )

    private enum class UndoEditKind { NONE, TYPING, DELETING }

    private val undoStack = ArrayDeque<UndoSnapshot>()
    private val redoStack = ArrayDeque<UndoSnapshot>()
    private var lastUndoEditKind = UndoEditKind.NONE
    private var lastUndoRecordUptimeMs = 0L
    private var startNewTypingGroupOnNextChar = false
    private var coalescedDeleteCount = 0
    private var undoSnapshotOversizedForSession = false

    private data class CachedAutocorrect(
        val typedWord: String,
        val prev1: String,
        val prev2: String,
        val correctedText: String?
    )

    @Volatile
    private var cachedAutocorrect: CachedAutocorrect? = null

    fun cacheAutocorrection(typedWord: String, prev1: String, prev2: String, correctedText: String?) {
        cachedAutocorrect = CachedAutocorrect(typedWord, prev1, prev2, correctedText)
    }

    fun clearAutocorrectionCache() {
        cachedAutocorrect = null
    }

    fun clearUndoHistory() {
        undoStack.clear()
        redoStack.clear()
        undoSnapshotOversizedForSession = false
        breakUndoCoalescing()
    }

    fun breakUndoCoalescing() {
        lastUndoEditKind = UndoEditKind.NONE
        startNewTypingGroupOnNextChar = false
        coalescedDeleteCount = 0
    }

    fun recordUndoBeforeChar(ic: InputConnection, text: String, isPasswordField: Boolean = false) {
        if (isPasswordField || text.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        val isBoundary = text.length > 1 || isBoundaryChar(text[0])
        val shouldCapture = lastUndoEditKind != UndoEditKind.TYPING ||
            startNewTypingGroupOnNextChar ||
            (now - lastUndoRecordUptimeMs) > UNDO_COALESCE_TIMEOUT_MS

        if (shouldCapture) {
            pushUndoSnapshot(captureEditorSnapshot(ic))
        } else {
            redoStack.clear()
        }
        lastUndoEditKind = UndoEditKind.TYPING
        lastUndoRecordUptimeMs = now
        startNewTypingGroupOnNextChar = isBoundary
        coalescedDeleteCount = 0
    }

    fun recordUndoBeforeDelete(
        ic: InputConnection,
        isPasswordField: Boolean = false,
        knownHasSelection: Boolean? = null
    ) {
        if (isPasswordField) return
        val now = SystemClock.uptimeMillis()
        val baseShouldCapture = lastUndoEditKind != UndoEditKind.DELETING ||
            coalescedDeleteCount >= UNDO_DELETE_CHUNK_CHARS ||
            (now - lastUndoRecordUptimeMs) > UNDO_COALESCE_TIMEOUT_MS

        if (knownHasSelection != null && !knownHasSelection && !baseShouldCapture) {
            redoStack.clear()
            coalescedDeleteCount++
            lastUndoEditKind = UndoEditKind.DELETING
            lastUndoRecordUptimeMs = now
            startNewTypingGroupOnNextChar = false
            return
        }

        val current = captureEditorSnapshot(ic) ?: return
        val hasSelection = knownHasSelection ?: (current.selectionStart != current.selectionEnd)
        val shouldCapture = hasSelection || baseShouldCapture

        if (shouldCapture) {
            pushUndoSnapshot(current)
            coalescedDeleteCount = 1
        } else {
            redoStack.clear()
            coalescedDeleteCount++
        }
        lastUndoEditKind = UndoEditKind.DELETING
        lastUndoRecordUptimeMs = now
        startNewTypingGroupOnNextChar = false
    }

    fun recordUndoBeforeAtomicEdit(ic: InputConnection, isPasswordField: Boolean = false) {
        if (isPasswordField) return
        pushUndoSnapshot(captureEditorSnapshot(ic))
        breakUndoCoalescing()
    }

    private fun pushUndoSnapshot(snapshot: UndoSnapshot?) {
        if (snapshot == null) return
        redoStack.clear()
        if (undoStack.lastOrNull() == snapshot) return
        if (undoStack.size >= MAX_UNDO_STACK_SIZE) {
            undoStack.removeFirst()
        }
        undoStack.addLast(snapshot)
    }

    fun performUndo(ic: InputConnection): Boolean {
        breakUndoCoalescing()
        lastAutoCorrection = null
        lastUndoneCorrection = null
        lastSwipedWord = null
        lastKeyWasSpace = false

        val current = captureEditorSnapshot(ic)
        if (current != null) {
            while (undoStack.isNotEmpty()) {
                val target = undoStack.removeLast()
                if (target.text != current.text ||
                    target.selectionStart != current.selectionStart ||
                    target.selectionEnd != current.selectionEnd
                ) {
                    if (applySnapshotDiff(ic, current, target)) {
                        if (redoStack.size >= MAX_UNDO_STACK_SIZE) {
                            redoStack.removeFirst()
                        }
                        redoStack.addLast(current)
                        return true
                    } else {
                        undoStack.addLast(target)
                        break
                    }
                }
            }
        }
        return performSystemUndoRedoFallback(ic, isUndo = true, beforeSnapshot = current)
    }

    fun performRedo(ic: InputConnection): Boolean {
        breakUndoCoalescing()
        lastAutoCorrection = null
        lastUndoneCorrection = null
        lastSwipedWord = null
        lastKeyWasSpace = false

        val current = captureEditorSnapshot(ic)
        if (current != null) {
            while (redoStack.isNotEmpty()) {
                val target = redoStack.removeLast()
                if (target.text != current.text ||
                    target.selectionStart != current.selectionStart ||
                    target.selectionEnd != current.selectionEnd
                ) {
                    if (applySnapshotDiff(ic, current, target)) {
                        if (undoStack.size >= MAX_UNDO_STACK_SIZE) {
                            undoStack.removeFirst()
                        }
                        undoStack.addLast(current)
                        return true
                    } else {
                        redoStack.addLast(target)
                        break
                    }
                }
            }
        }
        return performSystemUndoRedoFallback(ic, isUndo = false, beforeSnapshot = current)
    }

    private fun performSystemUndoRedoFallback(
        ic: InputConnection,
        isUndo: Boolean,
        beforeSnapshot: UndoSnapshot?
    ): Boolean {
        val actionId = if (isUndo) android.R.id.undo else android.R.id.redo
        val handled = try {
            ic.performContextMenuAction(actionId)
        } catch (t: Throwable) {
            Log.w(TAG, "performContextMenuAction($actionId) failed", t)
            false
        }
        if (handled) {
            val afterContextAction = captureEditorSnapshot(ic)
            if (beforeSnapshot == null || afterContextAction == null || afterContextAction.text != beforeSnapshot.text) {
                return true
            }
        }
        val ctrlMeta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        if (isUndo) {
            return sendSoftDownUpKeyEvents(ic, KeyEvent.KEYCODE_Z, ctrlMeta)
        }
        val sentCtrlY = sendSoftDownUpKeyEvents(ic, KeyEvent.KEYCODE_Y, ctrlMeta)
        val afterCtrlY = captureEditorSnapshot(ic)
        if (sentCtrlY && (beforeSnapshot == null || afterCtrlY == null || afterCtrlY.text != beforeSnapshot.text)) {
            return true
        }
        val ctrlShiftMeta = ctrlMeta or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        return sendSoftDownUpKeyEvents(ic, KeyEvent.KEYCODE_Z, ctrlShiftMeta)
    }

    internal fun captureEditorSnapshot(ic: InputConnection): UndoSnapshot? {
        if (undoSnapshotOversizedForSession) return null
        try {
            val req = ExtractedTextRequest().apply {
                flags = 0
                hintMaxChars = MAX_UNDO_SNAPSHOT_CHARS + 1
            }
            val et = ic.getExtractedText(req, 0)
            if (et != null && et.text != null) {
                val str = et.text.toString()
                if (et.startOffset == 0 && str.length < MAX_UNDO_SNAPSHOT_CHARS) {
                    val rawStart = if (et.selectionStart >= 0) et.selectionStart else str.length
                    val rawEnd = if (et.selectionEnd >= 0) et.selectionEnd else rawStart
                    return UndoSnapshot(
                        text = str,
                        selectionStart = rawStart.coerceIn(0, str.length),
                        selectionEnd = rawEnd.coerceIn(0, str.length)
                    )
                }
                // El editor ya reportó texto más grande que el umbral: evitar caer en getSurroundingText(2000, 2000)
                undoSnapshotOversizedForSession = true
                return null
            }
        } catch (t: Throwable) {
            Log.w(TAG, "getExtractedText failed for undo snapshot", t)
        }

        val fallbackLimit = 2000
        val surrounding = safeGetSurroundingOrNull(ic, fallbackLimit, fallbackLimit)
        if (surrounding != null) {
            if (surrounding.before.length < fallbackLimit && surrounding.after.length < fallbackLimit) {
                val combined = surrounding.before + surrounding.selected + surrounding.after
                if (combined.length <= MAX_UNDO_SNAPSHOT_CHARS) {
                    val start = surrounding.before.length
                    return UndoSnapshot(
                        text = combined,
                        selectionStart = start,
                        selectionEnd = start + surrounding.selected.length
                    )
                }
            }
            return null
        }

        val before = safeGetTextBeforeCursor(ic, fallbackLimit)?.toString() ?: return null
        val after = safeGetTextAfterCursor(ic, fallbackLimit)?.toString() ?: ""
        if (before.length >= fallbackLimit || after.length >= fallbackLimit) return null
        val selected = safeGetSelectedText(ic)?.toString() ?: ""
        val combined = before + selected + after
        if (combined.length > MAX_UNDO_SNAPSHOT_CHARS) return null
        val start = before.length
        return UndoSnapshot(
            text = combined,
            selectionStart = start,
            selectionEnd = start + selected.length
        )
    }

    private fun applySnapshotDiff(
        ic: InputConnection,
        current: UndoSnapshot,
        target: UndoSnapshot
    ): Boolean {
        val oldText = current.text
        val newText = target.text
        val targetStart = target.selectionStart.coerceIn(0, newText.length)
        val targetEnd = target.selectionEnd.coerceIn(0, newText.length)

        if (oldText == newText) {
            return try {
                ic.setSelection(targetStart, targetEnd)
            } catch (t: Throwable) {
                Log.w(TAG, "setSelection failed during undo/redo", t)
                false
            }
        }

        var prefix = 0
        val minLen = minOf(oldText.length, newText.length)
        while (prefix < minLen && oldText[prefix] == newText[prefix]) {
            prefix++
        }
        if (prefix > 0 && (
                Character.isHighSurrogate(oldText[prefix - 1]) ||
                    Character.isHighSurrogate(newText[prefix - 1])
                )
        ) {
            prefix--
        }

        var suffix = 0
        val maxSuffix = minLen - prefix
        while (suffix < maxSuffix &&
            oldText[oldText.length - 1 - suffix] == newText[newText.length - 1 - suffix]
        ) {
            suffix++
        }
        if (suffix > 0 && (
                Character.isLowSurrogate(oldText[oldText.length - suffix]) ||
                    Character.isLowSurrogate(newText[newText.length - suffix])
                )
        ) {
            suffix--
        }

        val oldReplaceEnd = oldText.length - suffix
        val replacement = newText.substring(prefix, newText.length - suffix)

        return withBatchEdit(ic) {
            try {
                ic.finishComposingText()
            } catch (_: Throwable) {
            }
            val selected = try {
                ic.setSelection(prefix, oldReplaceEnd)
            } catch (t: Throwable) {
                Log.w(TAG, "setSelection($prefix, $oldReplaceEnd) failed during undo/redo", t)
                false
            }
            if (!selected) return@withBatchEdit false
            val committed = safeCommitText(ic, replacement)
            if (!committed) return@withBatchEdit false
            try {
                ic.setSelection(targetStart, targetEnd)
            } catch (t: Throwable) {
                Log.w(TAG, "Final setSelection($targetStart, $targetEnd) failed during undo/redo", t)
            }
            true
        }
    }

    private fun dispatchLearning(block: () -> Unit) {
        if (runAsync != null) {
            runAsync.invoke(block)
        } else {
            block()
        }
    }

    data class LastCorrection(
        val original: String,
        val corrected: String,
        val separator: String = " ",
        val prev1: String? = null,
        val prev2: String? = null
    )

    var lastAutoCorrection: LastCorrection? = null
    var lastUndoneCorrection: String? = null
    var lastSwipedWord: String? = null
    var lastKeyTime: Long = 0
    var lastKeyWasSpace: Boolean = false

    private fun monotonicTimeMs(): Long {
        val uptime = SystemClock.uptimeMillis()
        return if (uptime > 0L) uptime else System.currentTimeMillis()
    }

    fun resetSessionState() {
        lastAutoCorrection = null
        lastUndoneCorrection = null
        lastSwipedWord = null
        lastKeyTime = 0L
        lastKeyWasSpace = false
        undoStack.clear()
        redoStack.clear()
        breakUndoCoalescing()
    }

    private inline fun withBatchEdit(ic: InputConnection, block: () -> Boolean): Boolean {
        val started = try {
            ic.beginBatchEdit()
        } catch (t: Throwable) {
            Log.w(TAG, "beginBatchEdit failed", t)
            false
        }
        return try {
            block()
        } catch (t: Throwable) {
            Log.w(TAG, "InputConnection operation failed inside batch edit", t)
            false
        } finally {
            if (started) {
                try {
                    ic.endBatchEdit()
                } catch (t: Throwable) {
                    Log.w(TAG, "endBatchEdit failed", t)
                }
            }
        }
    }

    private data class SurroundingSnapshot(
        val before: String,
        val selected: String,
        val after: String
    )

    private fun safeGetSurroundingOrNull(ic: InputConnection, beforeLen: Int, afterLen: Int): SurroundingSnapshot? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return try {
            val st = ic.getSurroundingText(beforeLen, afterLen, 0) ?: return null
            val text = st.text
            val selStart = minOf(st.selectionStart, st.selectionEnd).coerceIn(0, text.length)
            val selEnd = maxOf(st.selectionStart, st.selectionEnd).coerceIn(selStart, text.length)
            SurroundingSnapshot(
                before = text.subSequence(0, selStart).toString(),
                selected = if (selEnd > selStart) text.subSequence(selStart, selEnd).toString() else "",
                after = text.subSequence(selEnd, text.length).toString()
            )
        } catch (t: Throwable) {
            Log.w(TAG, "getSurroundingText failed", t)
            null
        }
    }

    private fun safeGetTextBeforeCursor(ic: InputConnection, length: Int): CharSequence? =
        try {
            ic.getTextBeforeCursor(length, 0)
        } catch (t: Throwable) {
            Log.w(TAG, "getTextBeforeCursor failed", t)
            null
        }

    private fun safeGetTextAfterCursor(ic: InputConnection, length: Int): CharSequence? =
        try {
            ic.getTextAfterCursor(length, 0)
        } catch (t: Throwable) {
            Log.w(TAG, "getTextAfterCursor failed", t)
            null
        }

    private fun safeGetSelectedText(ic: InputConnection): CharSequence? =
        try {
            ic.getSelectedText(0)
        } catch (t: Throwable) {
            Log.w(TAG, "getSelectedText failed", t)
            null
        }

    private fun safeCommitText(ic: InputConnection, text: CharSequence): Boolean =
        try {
            ic.commitText(text, 1)
        } catch (t: Throwable) {
            Log.w(TAG, "commitText failed", t)
            false
        }

    private fun safeDeleteSurroundingText(ic: InputConnection, beforeLength: Int, afterLength: Int): Boolean =
        try {
            ic.deleteSurroundingText(beforeLength, afterLength)
        } catch (t: Throwable) {
            Log.w(TAG, "deleteSurroundingText failed", t)
            false
        }

    private fun safePerformEditorAction(ic: InputConnection, action: Int): Boolean =
        try {
            ic.performEditorAction(action)
        } catch (t: Throwable) {
            Log.w(TAG, "performEditorAction failed", t)
            false
        }

    fun calculateLastGraphemeLength(text: String): Int {
        if (text.isEmpty()) return 0
        val it = charBreakIterator.get()!!
        it.setText(text)
        val last = it.last()
        val previous = it.previous()
        if (previous == BreakIterator.DONE) return 0
        return last - previous
    }

    fun calculateGraphemeLengthInChars(text: String): Int = text.length

    fun getEffectiveImeAction(info: EditorInfo?): Int {
        if (info == null) return EditorInfo.IME_ACTION_NONE

        val action = info.imeOptions and EditorInfo.IME_MASK_ACTION

        if (action == EditorInfo.IME_ACTION_SEARCH ||
            action == EditorInfo.IME_ACTION_GO ||
            action == EditorInfo.IME_ACTION_SEND) {
            return action
        }

        if ((info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) {
            return EditorInfo.IME_ACTION_NONE
        }

        val isTextClass = (info.inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT
        val isMultiLine = isTextClass && (info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0

        if (isMultiLine) {
            return EditorInfo.IME_ACTION_NONE
        }

        return action
    }

    private fun isAutocorrectSkippableToken(rawToken: String, currentClean: String): Boolean {
        return currentClean.isEmpty() ||
            (currentClean.length == 1 && !currentClean[0].isLetter()) ||
            (currentClean.length >= 2 && WordSanitizer.isAutocorrectImmune(rawToken, currentClean)) ||
            TextShortcutsManager.hasTrigger(rawToken) ||
            QuickMathEvaluator.evaluate(rawToken) != null
    }

    fun handleChar(
        text: String,
        ic: InputConnection,
        keyboardView: KeyboardView?,
        autoCorrect: Boolean,
        autoCorrectForField: Boolean,
        doubleSpacePeriod: Boolean,
        allowPersonalizedLearning: Boolean,
        allowEmailLearning: Boolean = allowPersonalizedLearning,
        currentWordTouchPoints: MutableList<TouchPoint>,
        symbolsTypedCount: Int,
        onSymbolsTypedCountChanged: (Int) -> Unit,
        onStateUpdated: () -> Unit
    ): Boolean {
        keyboardView?.let { view ->
            if (view.layoutMode == KeyboardLayoutEngine.LayoutMode.NUMERIC || view.layoutMode == KeyboardLayoutEngine.LayoutMode.SYMBOLS) {
                if (text == " ") {
                    if (symbolsTypedCount > 0) {
                        view.layoutMode = KeyboardLayoutEngine.LayoutMode.ALPHA
                        onSymbolsTypedCountChanged(0)
                    }
                } else {
                    onSymbolsTypedCountChanged(symbolsTypedCount + 1)
                }
            } else {
                onSymbolsTypedCountChanged(0)
            }
        }

        if (text != " ") {
            lastAutoCorrection = null
            lastUndoneCorrection = null
        }
        lastSwipedWord = null

        val isPunctuation = text in PUNCTUATION_STRINGS
        val isSeparator = text == " " || isPunctuation || text == "\n"

        // Doble espacio -> ". " solo tras letra/dígito/cierre + espacio (nunca en campo vacío o tras punto/salto)
        if (text == " " && lastKeyWasSpace && (monotonicTimeMs() - lastKeyTime < 500) && doubleSpacePeriod && autoCorrectForField) {
            val prevTwo = safeGetTextBeforeCursor(ic, 2)?.toString()
            val canInsertPeriod = prevTwo != null &&
                prevTwo.length == 2 &&
                prevTwo[1] == ' ' &&
                (prevTwo[0].isLetterOrDigit() || prevTwo[0] in setOf(')', ']', '}', '"', '\'', '»', '”', '’'))
            if (canInsertPeriod) {
                val committed = withBatchEdit(ic) {
                    safeDeleteSurroundingText(ic, 1, 0) && safeCommitText(ic, ". ")
                }
                if (!committed) {
                    Log.w(TAG, "handleChar(doubleSpacePeriod) failed: commitText returned false")
                    return false
                }
                lastKeyWasSpace = false
                lastAutoCorrection = null
                onStateUpdated()
                return true
            }
        }

        // Ruta rápida para caracteres normales (sin separador): un único commitText sin batchEdit.
        if (!isSeparator) {
            val committed = safeCommitText(ic, text)
            if (!committed) {
                Log.w(TAG, "handleChar failed: commitText returned false for textLength=${text.length}")
                return false
            }
            lastKeyTime = monotonicTimeMs()
            lastKeyWasSpace = false
            onStateUpdated()
            return true
        }

        val surrounding = safeGetSurroundingOrNull(ic, 80, 8)
        val rawBefore = surrounding?.before ?: safeGetTextBeforeCursor(ic, 80)?.toString() ?: ""
        val needsTrimPrecedingSpace = isPunctuation && rawBefore.endsWith(" ")
        val beforeNow = if (needsTrimPrecedingSpace) rawBefore.dropLast(1) else rawBefore
        val effectivelyRepeatingSpace = lastKeyWasSpace && (beforeNow.isEmpty() || beforeNow.last().isWhitespace())
        val hasActiveToken = beforeNow.isNotEmpty() && !beforeNow.last().isWhitespace()
        val rawActiveToken = if (hasActiveToken) {
            var idx = beforeNow.length - 1
            while (idx >= 0 && beforeNow[idx] != ' ' && beforeNow[idx] != '\n' && beforeNow[idx] != '\t') {
                idx--
            }
            beforeNow.substring(idx + 1)
        } else ""

        var pendingCorrection: Pair<String, String>? = null
        var pendingPrev1: String? = null
        var pendingPrev2: String? = null
        var cachedTextAfter: String? = surrounding?.after

        if (autoCorrect && autoCorrectForField && !effectivelyRepeatingSpace && hasActiveToken && rawActiveToken.isNotEmpty()) {
            val currentClean = WordSanitizer.sanitizeToken(rawActiveToken).cleanWord
            val isSkippableToken = isAutocorrectSkippableToken(rawActiveToken, currentClean)
            val textAfter = if (!isSkippableToken) {
                cachedTextAfter ?: (safeGetTextAfterCursor(ic, 1)?.toString() ?: "").also { cachedTextAfter = it }
            } else ""
            val isMidWord = textAfter.firstOrNull()?.isLetterOrDigit() == true

            if (!isSkippableToken && !isMidWord) {
                val (prev1Clean, prev2Clean) = WordSanitizer.extractPreviousContext(beforeNow, hasActiveCurrentToken = true)
                if (rawActiveToken == lastUndoneCorrection || currentClean == lastUndoneCorrection) {
                    lastUndoneCorrection = null
                } else {
                    val cached = cachedAutocorrect
                    val correctedText = if (
                        cached != null &&
                        cached.typedWord == rawActiveToken &&
                        cached.prev1 == prev1Clean &&
                        cached.prev2 == prev2Clean
                    ) {
                        cached.correctedText
                    } else {
                        predictionEngine.getAutocorrection(
                            typedWord = rawActiveToken,
                            previousWord = prev1Clean,
                            prev2 = prev2Clean,
                            touchPoints = ArrayList(currentWordTouchPoints)
                        )?.text
                    }
                    if (correctedText != null && correctedText != currentClean) {
                        pendingCorrection = currentClean to correctedText
                        pendingPrev1 = prev1Clean
                        pendingPrev2 = prev2Clean
                    }
                }
            }
        }

        if (pendingCorrection != null) {
            val (currentClean, correctedText) = pendingCorrection
            val replacement = if (text == " ") "$correctedText " else correctedText
            val mutationSucceeded = withBatchEdit(ic) {
                val trimmed = !needsTrimPrecedingSpace || safeDeleteSurroundingText(ic, 1, 0)
                val replaced = trimmed && replaceLastWordInternal(
                    newWord = replacement,
                    ic = ic,
                    knownBefore = beforeNow,
                    knownAfter = cachedTextAfter
                )
                if (!replaced) {
                    false
                } else if (text == " ") {
                    true
                } else {
                    safeCommitText(ic, text)
                }
            }

            if (mutationSucceeded) {
                lastAutoCorrection = LastCorrection(
                    original = currentClean,
                    corrected = correctedText,
                    separator = text,
                    prev1 = pendingPrev1,
                    prev2 = pendingPrev2
                )
                lastUndoneCorrection = null
                val touchSnapshot = ArrayList(currentWordTouchPoints)
                currentWordTouchPoints.clear()
                val shouldLearn = allowPersonalizedLearning
                val prev1 = pendingPrev1
                val prev2 = pendingPrev2
                dispatchLearning {
                    if (shouldLearn) {
                        predictionEngine.learnFromInput(correctedText, prev1, prev2)
                    }
                    if (touchSnapshot.isNotEmpty()) {
                        predictionEngine.registerConfirmedWordTouch(touchSnapshot, correctedText)
                    }
                }
                lastKeyTime = monotonicTimeMs()
                lastKeyWasSpace = (text == " ")
                onStateUpdated()
                return true
            } else {
                Log.w(TAG, "handleChar(autocorrect) failed: mutation returned false")
                return false
            }
        }

        if (!lastKeyWasSpace && hasActiveToken && rawActiveToken.isNotEmpty()) {
            val currentClean = WordSanitizer.sanitizeToken(rawActiveToken).cleanWord
            val (prev1Clean, prev2Clean) = WordSanitizer.extractPreviousContext(beforeNow, hasActiveCurrentToken = true)

            val touchSnapshot = ArrayList(currentWordTouchPoints)
            val isEmail = WordSanitizer.isEmail(rawActiveToken)
            val shouldLearn = allowPersonalizedLearning
            val shouldLearnEmail = isEmail && allowEmailLearning
            if (currentClean.isNotEmpty() || shouldLearnEmail) {
                dispatchLearning {
                    if (currentClean.isNotEmpty() && touchSnapshot.isNotEmpty()) {
                        predictionEngine.registerConfirmedWordTouch(touchSnapshot, currentClean)
                    }
                    if (shouldLearnEmail) {
                        predictionEngine.addUserWord(rawActiveToken)
                    } else if (!isEmail && currentClean.isNotEmpty() && shouldLearn) {
                        predictionEngine.learnFromInput(currentClean, prev1Clean, prev2Clean)
                    }
                }
            }
        }

        currentWordTouchPoints.clear()

        if (text == " ") {
            lastAutoCorrection = null
            lastUndoneCorrection = null
        }

        val committed = if (needsTrimPrecedingSpace) {
            withBatchEdit(ic) {
                safeDeleteSurroundingText(ic, 1, 0) && safeCommitText(ic, text)
            }
        } else {
            safeCommitText(ic, text)
        }

        if (!committed) {
            Log.w(TAG, "handleChar failed: commitText returned false for textLength=${text.length}")
            return false
        }

        lastKeyTime = monotonicTimeMs()
        lastKeyWasSpace = (text == " ")

        onStateUpdated()
        return true
    }

    private fun triggerDeleteFeedback(
        keyboardView: KeyboardView?,
        onDeleteFeedbackFallback: (() -> Unit)?
    ) {
        if (keyboardView != null) {
            keyboardView.triggerVibration(FeedbackManager.HapticType.DELETE)
            keyboardView.triggerSound(KeyboardSoundSynthesizer.KeySoundType.DELETE)
        } else {
            onDeleteFeedbackFallback?.invoke()
        }
    }

    fun handleDelete(
        ic: InputConnection,
        keyboardView: KeyboardView?,
        undoCorrectionOnBackspace: Boolean,
        currentWordTouchPoints: MutableList<TouchPoint>,
        symbolsTypedCount: Int,
        allowPersonalizedLearning: Boolean = true,
        onDeleteFeedbackFallback: (() -> Unit)? = null,
        onSymbolsTypedCountChanged: (Int) -> Unit,
        onStateUpdated: () -> Unit
    ): Boolean {
        if (lastSwipedWord != null) {
            val sw = lastSwipedWord!!
            val textBefore = safeGetTextBeforeCursor(ic, sw.length + 1)
            if (textBefore != null && textBefore.toString() == "$sw ") {
                triggerDeleteFeedback(keyboardView, onDeleteFeedbackFallback)
                val deleted = safeDeleteSurroundingText(ic, sw.length + 1, 0)
                if (!deleted) {
                    Log.w(TAG, "handleDelete(lastSwipedWord) failed: deleteSurroundingText returned false")
                    return false
                }
                lastSwipedWord = null
                lastKeyWasSpace = false
                onStateUpdated()
                return true
            }
            lastSwipedWord = null
        }

        if (undoCorrectionOnBackspace) {
            lastAutoCorrection?.let { correction ->
                val expectedSuffix = "${correction.corrected}${correction.separator}"
                val textBefore = safeGetTextBeforeCursor(ic, expectedSuffix.length)
                if (textBefore != null && textBefore.toString() == expectedSuffix) {
                    triggerDeleteFeedback(keyboardView, onDeleteFeedbackFallback)
                    val undone = withBatchEdit(ic) {
                        val deleted = safeDeleteSurroundingText(ic, expectedSuffix.length, 0)
                        deleted && safeCommitText(ic, correction.original)
                    }
                    if (!undone) {
                        Log.w(TAG, "handleDelete(undoCorrection) failed")
                        return false
                    }
                    currentWordTouchPoints.clear()
                    lastUndoneCorrection = correction.original
                    lastAutoCorrection = null
                    lastKeyWasSpace = false

                    if (allowPersonalizedLearning) {
                        dispatchLearning {
                            predictionEngine.unlearnCorrection(correction.corrected, correction.prev1, correction.prev2)
                            predictionEngine.learnFromInput(correction.original, correction.prev1, correction.prev2, boostImmediate = false)
                        }
                    }

                    onStateUpdated()
                    return true
                }
            }
        }
        lastAutoCorrection = null
        lastUndoneCorrection = null
        lastKeyWasSpace = false

        val deleteSurrounding = safeGetSurroundingOrNull(ic, 40, 0)
        val selectedText: CharSequence? = deleteSurrounding?.selected ?: safeGetSelectedText(ic)
        val hasSelection = !selectedText.isNullOrEmpty()
        val textBefore: CharSequence? = deleteSurrounding?.before ?: safeGetTextBeforeCursor(ic, 40)
        val hasTextBefore = !textBefore.isNullOrEmpty()

        var lastGraphemeLen = 0
        if (hasSelection || hasTextBefore) {
            triggerDeleteFeedback(keyboardView, onDeleteFeedbackFallback)
            val beforeAfterDelete = if (hasSelection) {
                ""
            } else {
                val textStr = textBefore.toString()
                lastGraphemeLen = calculateLastGraphemeLength(textStr)
                textStr.dropLast(lastGraphemeLen)
            }
            if (hasSelection || beforeAfterDelete.isEmpty() || beforeAfterDelete.last().isWhitespace()) {
                currentWordTouchPoints.clear()
            } else {
                val activeToken = beforeAfterDelete.substringAfterLast(' ').substringAfterLast('\n').substringAfterLast('\t')
                val remainingLetters = WordSanitizer.sanitizeToken(activeToken).cleanWord.count { it.isLetter() }
                while (currentWordTouchPoints.size > remainingLetters) {
                    currentWordTouchPoints.removeAt(currentWordTouchPoints.size - 1)
                }
            }
            if (symbolsTypedCount > 0) onSymbolsTypedCountChanged(symbolsTypedCount - 1)
        } else if (textBefore == null) {
            // Editores raw/terminal/canvas (TYPE_NULL) no reportan texto antes del cursor:
            // enviar KEYCODE_DEL igualmente para no dejar Backspace muerto.
            triggerDeleteFeedback(keyboardView, onDeleteFeedbackFallback)
            currentWordTouchPoints.clear()
        } else {
            return true
        }

        val succeeded = if (hasSelection) {
            safeCommitText(ic, "")
        } else {
            if (lastGraphemeLen > 1) {
                safeDeleteSurroundingText(ic, lastGraphemeLen, 0)
            } else {
                sendSoftDownUpKeyEvents(ic, KeyEvent.KEYCODE_DEL)
            }
        }

        if (!succeeded) {
            Log.w(TAG, "handleDelete failed: InputConnection rejected delete (hasSelection=$hasSelection)")
            return false
        }

        onStateUpdated()
        return true
    }

    fun handleDeleteWord(
        ic: InputConnection,
        keyboardView: KeyboardView?,
        currentWordTouchPoints: MutableList<TouchPoint>,
        onDeleteFeedbackFallback: (() -> Unit)? = null,
        onStateUpdated: () -> Unit
    ): Boolean {
        return handleDeleteWordReturningDeleted(
            ic = ic,
            keyboardView = keyboardView,
            currentWordTouchPoints = currentWordTouchPoints,
            onDeleteFeedbackFallback = onDeleteFeedbackFallback,
            onStateUpdated = onStateUpdated
        ).first
    }

    fun handleDeleteWordReturningDeleted(
        ic: InputConnection,
        keyboardView: KeyboardView?,
        currentWordTouchPoints: MutableList<TouchPoint>,
        onDeleteFeedbackFallback: (() -> Unit)? = null,
        onStateUpdated: () -> Unit
    ): Pair<Boolean, String?> {
        lastAutoCorrection = null
        lastUndoneCorrection = null
        lastSwipedWord = null
        lastKeyWasSpace = false
        currentWordTouchPoints.clear()

        val wordSurrounding = safeGetSurroundingOrNull(ic, 80, 0)
        val selectedText: CharSequence? = wordSurrounding?.selected ?: safeGetSelectedText(ic)
        if (!selectedText.isNullOrEmpty()) {
            val deletedSelected = selectedText.toString()
            triggerDeleteFeedback(keyboardView, onDeleteFeedbackFallback)
            val committed = safeCommitText(ic, "")
            if (!committed) {
                Log.w(TAG, "handleDeleteWord(selection) failed: commitText returned false")
                return false to null
            }
            onStateUpdated()
            return true to deletedSelected
        }

        val textBefore = wordSurrounding?.before ?: safeGetTextBeforeCursor(ic, 80)?.toString() ?: ""
        if (textBefore.isEmpty()) return true to null

        var idx = textBefore.length
        if (textBefore[idx - 1] == '\n') {
            idx--
        } else {
            while (idx > 0 && (textBefore[idx - 1] == ' ' || textBefore[idx - 1] == '\t')) {
                idx--
            }
            if (idx > 0 && textBefore[idx - 1] != '\n') {
                val lastCh = textBefore[idx - 1]
                if (lastCh.isLetterOrDigit() || lastCh == '\'' || lastCh == '’') {
                    while (idx > 0) {
                        val c = textBefore[idx - 1]
                        if (c.isLetterOrDigit() || c == '\'' || c == '’') {
                            idx--
                        } else {
                            break
                        }
                    }
                } else {
                    val graphemeLen = calculateLastGraphemeLength(textBefore.substring(0, idx)).coerceAtLeast(1)
                    idx -= graphemeLen
                }
            }
        }

        val deleteLen = (textBefore.length - idx).coerceAtLeast(calculateLastGraphemeLength(textBefore))
        if (deleteLen <= 0) return true to null
        val deletedSubstring = textBefore.substring((textBefore.length - deleteLen).coerceAtLeast(0))

        triggerDeleteFeedback(keyboardView, onDeleteFeedbackFallback)
        val deleted = safeDeleteSurroundingText(ic, deleteLen, 0)
        if (!deleted) {
            Log.w(TAG, "handleDeleteWord failed: deleteSurroundingText returned false")
            return false to null
        }
        onStateUpdated()
        return true to deletedSubstring
    }

    fun replaceLastWord(
        newWord: String,
        ic: InputConnection,
        preserveEdgePunctuation: Boolean = true
    ): Boolean {
        return withBatchEdit(ic) {
            replaceLastWordInternal(newWord, ic, preserveEdgePunctuation = preserveEdgePunctuation)
        }
    }

    private fun replaceLastWordInternal(
        newWord: String,
        ic: InputConnection,
        knownBefore: String? = null,
        knownAfter: String? = null,
        preserveEdgePunctuation: Boolean = true
    ): Boolean {
        val surrounding = if (knownBefore == null && knownAfter == null) {
            safeGetSurroundingOrNull(ic, 50, 30)
        } else {
            null
        }
        val beforeStr = knownBefore ?: surrounding?.before ?: safeGetTextBeforeCursor(ic, 50)?.toString() ?: ""
        val textAfter = knownAfter ?: surrounding?.after ?: safeGetTextAfterCursor(ic, 30)?.toString() ?: ""
        val afterWordLen = textAfter.takeWhile { it.isLetterOrDigit() || it == '\'' || it == '’' || it == '-' }.length
        val hasTrailingSpaceAfterWord = textAfter.drop(afterWordLen).startsWith(" ")

        var leadingPunctuation = ""
        var trailingPunctuation = ""
        var replacedSwiped = false

        if (beforeStr.isNotEmpty() && !beforeStr.last().isWhitespace()) {
            val lastToken = beforeStr.split(" ", "\n", "\t").last()
            if (preserveEdgePunctuation) {
                val sanitized = WordSanitizer.sanitizeToken(lastToken)
                leadingPunctuation = sanitized.leadingPunctuation
                trailingPunctuation = sanitized.trailingPunctuation
            }
            val deleteLen = calculateGraphemeLengthInChars(lastToken)
            if (!safeDeleteSurroundingText(ic, deleteLen, afterWordLen)) {
                Log.w(TAG, "replaceLastWord aborted: deleteSurroundingText returned false")
                return false
            }
        } else if (beforeStr.isNotEmpty() && lastSwipedWord != null && beforeStr.endsWith("${lastSwipedWord} ")) {
            val deleteLen = calculateGraphemeLengthInChars(lastSwipedWord!!) + 1
            if (!safeDeleteSurroundingText(ic, deleteLen, afterWordLen)) {
                Log.w(TAG, "replaceLastWord(swiped) aborted: deleteSurroundingText returned false")
                return false
            }
            replacedSwiped = true
        } else if (afterWordLen > 0) {
            if (!safeDeleteSurroundingText(ic, 0, afterWordLen)) {
                Log.w(TAG, "replaceLastWord(after) aborted: deleteSurroundingText returned false")
                return false
            }
        }

        val cleanReplacement = if (leadingPunctuation.isNotEmpty() && !newWord.startsWith(leadingPunctuation)) {
            leadingPunctuation + newWord
        } else {
            newWord
        }

        val replacementText = if (trailingPunctuation.isNotEmpty()) {
            val suffixSpace = if (newWord.endsWith(" ") && !hasTrailingSpaceAfterWord) " " else ""
            cleanReplacement.trimEnd() + trailingPunctuation + suffixSpace
        } else if (hasTrailingSpaceAfterWord && cleanReplacement.endsWith(" ")) {
            cleanReplacement.dropLast(1)
        } else {
            cleanReplacement
        }

        val committed = safeCommitText(ic, replacementText)

        if (!committed) {
            Log.w(TAG, "replaceLastWord failed: commitText returned false")
            return false
        }

        lastSwipedWord = if (replacedSwiped && replacementText.endsWith(" ")) {
            replacementText.trim()
        } else {
            null
        }
        return true
    }

    fun handleEnter(
        ic: InputConnection,
        editorInfo: EditorInfo?,
        allowPersonalizedLearning: Boolean,
        allowEmailLearning: Boolean = allowPersonalizedLearning,
        autoCorrect: Boolean = false,
        autoCorrectForField: Boolean = true,
        currentWordTouchPoints: MutableList<TouchPoint>? = null,
        onStateUpdated: () -> Unit
    ): Boolean {
        val surrounding = safeGetSurroundingOrNull(ic, 80, 8)
        val before = surrounding?.before ?: safeGetTextBeforeCursor(ic, 80)?.toString() ?: ""
        val hasPendingToken = before.isNotEmpty() && !before.last().isWhitespace()
        val rawOriginalToken = if (hasPendingToken) extractLastToken(before) else ""

        var pendingCorrection: Triple<String, String, Pair<String?, String?>>? = null
        var pendingLearnToken: Triple<String, String, Pair<String?, String?>>? = null
        val touchSnapshot = currentWordTouchPoints?.let { ArrayList(it) } ?: emptyList()
        var cachedTextAfter: String? = surrounding?.after

        if (hasPendingToken && rawOriginalToken.isNotEmpty()) {
            val currentClean = WordSanitizer.sanitizeToken(rawOriginalToken).cleanWord
            val (prev1Clean, prev2Clean) = WordSanitizer.extractPreviousContext(before, hasActiveCurrentToken = true)

            if (autoCorrect && autoCorrectForField && !isAutocorrectSkippableToken(rawOriginalToken, currentClean)) {
                val textAfter = cachedTextAfter ?: (safeGetTextAfterCursor(ic, 1)?.toString() ?: "").also { cachedTextAfter = it }
                val isMidWord = textAfter.firstOrNull()?.isLetterOrDigit() == true
                if (!isMidWord && rawOriginalToken != lastUndoneCorrection && !(currentClean.isNotEmpty() && currentClean == lastUndoneCorrection)) {
                    val cached = cachedAutocorrect
                    val correctedText = if (
                        cached != null &&
                        cached.typedWord == rawOriginalToken &&
                        cached.prev1 == prev1Clean &&
                        cached.prev2 == prev2Clean
                    ) {
                        cached.correctedText
                    } else {
                        predictionEngine.getAutocorrection(
                            typedWord = rawOriginalToken,
                            previousWord = prev1Clean,
                            prev2 = prev2Clean,
                            touchPoints = touchSnapshot
                        )?.text
                    }
                    if (correctedText != null && currentClean.isNotEmpty() && correctedText != currentClean) {
                        pendingCorrection = Triple(currentClean, correctedText, prev1Clean to prev2Clean)
                    }
                }
            }

            if (pendingCorrection == null) {
                pendingLearnToken = Triple(rawOriginalToken, currentClean, prev1Clean to prev2Clean)
            }
        }

        val effectiveAction = getEffectiveImeAction(editorInfo)
        val isEditorAction = effectiveAction != EditorInfo.IME_ACTION_NONE && effectiveAction != EditorInfo.IME_ACTION_UNSPECIFIED

        var performedAutocorrect = false
        val inputAccepted: Boolean = if (pendingCorrection != null) {
            val (currentClean, correctedText, prevPair) = pendingCorrection
            if (isEditorAction) {
                val replaced = withBatchEdit(ic) {
                    replaceLastWordInternal(correctedText, ic, knownBefore = before, knownAfter = cachedTextAfter)
                }
                performedAutocorrect = replaced
                lastAutoCorrection = null
                lastUndoneCorrection = null
                safePerformEditorAction(ic, effectiveAction)
                true
            } else {
                var replacedInBatch = false
                val committed = withBatchEdit(ic) {
                    replacedInBatch = replaceLastWordInternal(correctedText, ic, knownBefore = before, knownAfter = cachedTextAfter)
                    if (!replacedInBatch) false else safeCommitText(ic, "\n")
                }
                if (committed && replacedInBatch) {
                    performedAutocorrect = true
                    lastAutoCorrection = LastCorrection(
                        original = currentClean,
                        corrected = correctedText,
                        separator = "\n",
                        prev1 = prevPair.first,
                        prev2 = prevPair.second
                    )
                    lastUndoneCorrection = null
                }
                committed
            }
        } else if (isEditorAction) {
            lastAutoCorrection = null
            lastUndoneCorrection = null
            safePerformEditorAction(ic, effectiveAction)
            true
        } else {
            safeCommitText(ic, "\n")
        }

        if (!inputAccepted) {
            currentWordTouchPoints?.clear()
            lastSwipedWord = null
            Log.w(TAG, "handleEnter failed: commitText(\\n) returned false")
            return false
        }

        if (performedAutocorrect && pendingCorrection != null) {
            val (_, correctedText, prevPair) = pendingCorrection
            val shouldLearn = allowPersonalizedLearning
            dispatchLearning {
                if (shouldLearn) {
                    predictionEngine.learnFromInput(correctedText, prevPair.first, prevPair.second)
                }
                if (touchSnapshot.isNotEmpty()) {
                    predictionEngine.registerConfirmedWordTouch(touchSnapshot, correctedText)
                }
            }
        } else if (pendingLearnToken != null) {
            val (rawOriginalToken, currentClean, prevPair) = pendingLearnToken
            val isEmail = WordSanitizer.isEmail(rawOriginalToken)
            val shouldLearn = allowPersonalizedLearning
            val shouldLearnEmail = isEmail && allowEmailLearning
            if (currentClean.isNotEmpty() || shouldLearnEmail) {
                dispatchLearning {
                    if (currentClean.isNotEmpty() && touchSnapshot.isNotEmpty()) {
                        predictionEngine.registerConfirmedWordTouch(touchSnapshot, currentClean)
                    }
                    if (shouldLearnEmail) {
                        predictionEngine.addUserWord(rawOriginalToken)
                    } else if (!isEmail && currentClean.isNotEmpty() && shouldLearn) {
                        predictionEngine.learnFromInput(currentClean, prevPair.first, prevPair.second)
                    }
                }
            }
        }

        currentWordTouchPoints?.clear()
        lastSwipedWord = null

        onStateUpdated()
        return true
    }
}
