package com.example.mantiskeyboard.service

import android.content.Context
import android.text.InputType
import android.util.Log
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.example.mantiskeyboard.logic.engine.PredictionEngine
import com.example.mantiskeyboard.logic.engine.TouchPoint
import com.example.mantiskeyboard.logic.engine.WordSanitizer
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.ui.keyboard.components.KeyboardLayoutEngine
import com.example.mantiskeyboard.ui.keyboard.components.KeyboardView
import java.text.BreakIterator
import java.util.concurrent.CopyOnWriteArrayList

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

    fun calculateLastGraphemeLength(text: String): Int {
        if (text.isEmpty()) return 0
        val it = BreakIterator.getCharacterInstance()
        it.setText(text)
        val last = it.last()
        val previous = it.previous()
        if (previous == BreakIterator.DONE) return 0
        return last - previous
    }

    fun calculateGraphemeLengthInChars(text: String): Int {
        if (text.isEmpty()) return 0
        var length = 0
        val it = BreakIterator.getCharacterInstance()
        it.setText(text)
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) {
            length += (end - start)
            start = end
            end = it.next()
        }
        return length
    }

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

        if (action == EditorInfo.IME_ACTION_DONE && isTextClass) {
            return EditorInfo.IME_ACTION_NONE
        }

        return action
    }

    fun handleChar(
        text: String,
        ic: InputConnection,
        keyboardView: KeyboardView?,
        autoCorrect: Boolean,
        autoCorrectForField: Boolean,
        doubleSpacePeriod: Boolean,
        allowPersonalizedLearning: Boolean,
        currentWordTouchPoints: CopyOnWriteArrayList<TouchPoint>,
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

        ic.beginBatchEdit()

        if (text in listOf(".", ",", "!", "?", ";", ":")) {
            val textBefore = ic.getTextBeforeCursor(2, 0)
            if (textBefore != null && textBefore.endsWith(" ")) {
                ic.deleteSurroundingText(1, 0)
            }
            lastSwipedWord = null
        } else {
            lastSwipedWord = null
        }

        if (text == " " && lastKeyWasSpace && (System.currentTimeMillis() - lastKeyTime < 500)) {
            if (doubleSpacePeriod) {
                ic.deleteSurroundingText(1, 0)
                val committed = ic.commitText(". ", 1)
                ic.endBatchEdit()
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

        val isPunctuation = text in listOf(".", ",", "!", "?", ";", ":")
        val isSeparator = text == " " || isPunctuation || text == "\n"
        var performedAutocorrect = false

        val beforeNow = if (isSeparator) ic.getTextBeforeCursor(80, 0)?.toString() ?: "" else ""
        val effectivelyRepeatingSpace = lastKeyWasSpace && (beforeNow.isEmpty() || beforeNow.last().isWhitespace())
        val hasActiveToken = isSeparator && beforeNow.isNotEmpty() && !beforeNow.last().isWhitespace()
        val rawActiveToken = if (hasActiveToken) {
            var idx = beforeNow.length - 1
            while (idx >= 0 && beforeNow[idx] != ' ' && beforeNow[idx] != '\n' && beforeNow[idx] != '\t') {
                idx--
            }
            beforeNow.substring(idx + 1)
        } else ""

        if (isSeparator && autoCorrect && autoCorrectForField && !effectivelyRepeatingSpace && hasActiveToken && rawActiveToken.isNotEmpty()) {
            val currentClean = WordSanitizer.sanitizeToken(rawActiveToken).cleanWord
            val isSkippableToken = currentClean.isEmpty() ||
                (currentClean.length == 1 && !currentClean[0].isLetter()) ||
                (currentClean.length >= 2 && WordSanitizer.isAutocorrectImmune(rawActiveToken, currentClean))
            val textAfter = if (!isSkippableToken) ic.getTextAfterCursor(1, 0)?.toString() ?: "" else ""
            val isMidWord = textAfter.firstOrNull()?.isLetterOrDigit() == true

            if (!isSkippableToken && !isMidWord) {
                val (prev1Clean, prev2Clean) = WordSanitizer.extractPreviousContext(beforeNow, hasActiveCurrentToken = true)
                if (rawActiveToken == lastUndoneCorrection || currentClean == lastUndoneCorrection) {
                    lastUndoneCorrection = null
                } else {
                    val correction = predictionEngine.getAutocorrection(
                        typedWord = rawActiveToken,
                        previousWord = prev1Clean,
                        prev2 = prev2Clean,
                        touchPoints = ArrayList(currentWordTouchPoints)
                    )

                    if (correction != null && correction.text != currentClean) {
                        val replacement = if (text == " ") correction.text + " " else correction.text
                        val replaced = replaceLastWord(replacement, ic)
                        if (replaced) {
                            lastAutoCorrection = LastCorrection(currentClean, correction.text, separator = text, prev1 = prev1Clean, prev2 = prev2Clean)
                            lastUndoneCorrection = null
                            val touchSnapshot = ArrayList(currentWordTouchPoints)
                            currentWordTouchPoints.clear()
                            val shouldLearn = allowPersonalizedLearning
                            dispatchLearning {
                                if (shouldLearn) {
                                    predictionEngine.learnFromInput(correction.text, prev1Clean, prev2Clean)
                                }
                                if (touchSnapshot.isNotEmpty()) {
                                    predictionEngine.registerConfirmedWordTouch(touchSnapshot, correction.text)
                                }
                            }
                            performedAutocorrect = true

                            if (text == " ") {
                                ic.endBatchEdit()
                                lastKeyTime = System.currentTimeMillis()
                                lastKeyWasSpace = true
                                onStateUpdated()
                                return true
                            }
                        } else if (text == " ") {
                            ic.endBatchEdit()
                            Log.w(TAG, "handleChar(autocorrect) failed: replaceLastWord returned false")
                            return false
                        }
                    }
                }
            }
        }

        if (isSeparator && !performedAutocorrect && !lastKeyWasSpace && hasActiveToken && rawActiveToken.isNotEmpty()) {
            val currentClean = WordSanitizer.sanitizeToken(rawActiveToken).cleanWord
            val (prev1Clean, prev2Clean) = WordSanitizer.extractPreviousContext(beforeNow, hasActiveCurrentToken = true)

            val touchSnapshot = ArrayList(currentWordTouchPoints)
            val isEmail = rawActiveToken.contains('@') && Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$").matches(rawActiveToken)
            val shouldLearn = allowPersonalizedLearning
            if (currentClean.isNotEmpty() || isEmail) {
                dispatchLearning {
                    if (currentClean.isNotEmpty() && touchSnapshot.isNotEmpty()) {
                        predictionEngine.registerConfirmedWordTouch(touchSnapshot, currentClean)
                    }
                    if (isEmail) {
                        predictionEngine.addUserWord(rawActiveToken)
                    } else if (currentClean.isNotEmpty() && shouldLearn) {
                        predictionEngine.learnFromInput(currentClean, prev1Clean, prev2Clean)
                    }
                }
            }
        }

        if (isSeparator) {
            currentWordTouchPoints.clear()
        }

        if (text == " ") {
            lastAutoCorrection = null
            lastUndoneCorrection = null
        }

        val committed = ic.commitText(text, 1)
        ic.endBatchEdit()

        if (!committed) {
            Log.w(TAG, "handleChar failed: commitText returned false for textLength=${text.length}")
            return false
        }

        lastKeyTime = System.currentTimeMillis()
        lastKeyWasSpace = (text == " ")

        onStateUpdated()
        return true
    }

    fun handleDelete(
        ic: InputConnection,
        keyboardView: KeyboardView?,
        undoCorrectionOnBackspace: Boolean,
        currentWordTouchPoints: CopyOnWriteArrayList<TouchPoint>,
        symbolsTypedCount: Int,
        allowPersonalizedLearning: Boolean = true,
        onSymbolsTypedCountChanged: (Int) -> Unit,
        onStateUpdated: () -> Unit
    ): Boolean {
        if (lastSwipedWord != null) {
            val sw = lastSwipedWord!!
            val textBefore = ic.getTextBeforeCursor(sw.length + 1, 0)
            if (textBefore != null && textBefore.toString() == "$sw ") {
                keyboardView?.triggerVibration(FeedbackManager.HapticType.DELETE)
                keyboardView?.triggerSound()
                ic.beginBatchEdit()
                val deleted = ic.deleteSurroundingText(sw.length + 1, 0)
                ic.endBatchEdit()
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
                val textBefore = ic.getTextBeforeCursor(expectedSuffix.length, 0)
                if (textBefore != null && textBefore.toString() == expectedSuffix) {
                    keyboardView?.triggerVibration(FeedbackManager.HapticType.DELETE)
                    keyboardView?.triggerSound()
                    ic.beginBatchEdit()
                    val deleted = ic.deleteSurroundingText(expectedSuffix.length, 0)
                    val committed = ic.commitText(correction.original, 1)
                    ic.endBatchEdit()
                    if (!deleted || !committed) {
                        Log.w(TAG, "handleDelete(undoCorrection) failed: deleted=$deleted, committed=$committed")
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

        val selectedText = ic.getSelectedText(0)
        val hasSelection = !selectedText.isNullOrEmpty()
        val textBefore = ic.getTextBeforeCursor(40, 0)
        val hasTextBefore = !textBefore.isNullOrEmpty()

        if (hasSelection || hasTextBefore) {
            keyboardView?.triggerVibration(FeedbackManager.HapticType.DELETE)
            keyboardView?.triggerSound()
            val beforeAfterDelete = if (hasSelection) {
                ""
            } else {
                val textStr = textBefore.toString()
                val len = calculateLastGraphemeLength(textStr)
                textStr.dropLast(len)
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
        } else {
            return true
        }

        val succeeded = if (hasSelection) {
            ic.commitText("", 1)
        } else {
            val textStr = textBefore.toString()
            val len = calculateLastGraphemeLength(textStr)

            if (len > 1) {
                ic.deleteSurroundingText(len, 0)
            } else {
                val downSent = ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
                val upSent = ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
                downSent && upSent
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
        currentWordTouchPoints: CopyOnWriteArrayList<TouchPoint>,
        onStateUpdated: () -> Unit
    ): Boolean {
        lastAutoCorrection = null
        lastUndoneCorrection = null
        lastSwipedWord = null
        lastKeyWasSpace = false
        currentWordTouchPoints.clear()

        val selectedText = ic.getSelectedText(0)
        if (!selectedText.isNullOrEmpty()) {
            keyboardView?.triggerVibration(FeedbackManager.HapticType.DELETE)
            keyboardView?.triggerSound()
            val committed = ic.commitText("", 1)
            if (!committed) {
                Log.w(TAG, "handleDeleteWord(selection) failed: commitText returned false")
                return false
            }
            onStateUpdated()
            return true
        }

        val textBefore = ic.getTextBeforeCursor(80, 0)?.toString() ?: ""
        if (textBefore.isEmpty()) return true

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
        if (deleteLen <= 0) return true

        keyboardView?.triggerVibration(FeedbackManager.HapticType.DELETE)
        keyboardView?.triggerSound()
        ic.beginBatchEdit()
        val deleted = ic.deleteSurroundingText(deleteLen, 0)
        ic.endBatchEdit()
        if (!deleted) {
            Log.w(TAG, "handleDeleteWord failed: deleteSurroundingText returned false")
            return false
        }
        onStateUpdated()
        return true
    }

    fun replaceLastWord(newWord: String, ic: InputConnection): Boolean {
        ic.beginBatchEdit()
        val textBefore = ic.getTextBeforeCursor(50, 0)
        val textAfter = ic.getTextAfterCursor(30, 0)?.toString() ?: ""
        val afterWordLen = textAfter.takeWhile { it.isLetterOrDigit() || it == '\'' || it == '’' || it == '-' }.length
        val hasTrailingSpaceAfterWord = textAfter.drop(afterWordLen).startsWith(" ")

        var leadingPunctuation = ""
        var trailingPunctuation = ""
        var replacedSwiped = false
        val beforeStr = textBefore?.toString() ?: ""

        if (beforeStr.isNotEmpty() && !beforeStr.last().isWhitespace()) {
            val lastToken = beforeStr.split(" ", "\n", "\t").last()
            val sanitized = WordSanitizer.sanitizeToken(lastToken)
            leadingPunctuation = sanitized.leadingPunctuation
            trailingPunctuation = sanitized.trailingPunctuation
            val deleteLen = calculateGraphemeLengthInChars(lastToken)
            ic.deleteSurroundingText(deleteLen, afterWordLen)
        } else if (beforeStr.isNotEmpty() && lastSwipedWord != null && beforeStr.endsWith("${lastSwipedWord} ")) {
            val deleteLen = calculateGraphemeLengthInChars(lastSwipedWord!!) + 1
            ic.deleteSurroundingText(deleteLen, afterWordLen)
            replacedSwiped = true
        } else if (afterWordLen > 0) {
            ic.deleteSurroundingText(0, afterWordLen)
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

        val committed = ic.commitText(replacementText, 1)
        ic.endBatchEdit()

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
        autoCorrect: Boolean = false,
        autoCorrectForField: Boolean = true,
        currentWordTouchPoints: CopyOnWriteArrayList<TouchPoint>? = null,
        onStateUpdated: () -> Unit
    ): Boolean {
        ic.beginBatchEdit()

        val before = ic.getTextBeforeCursor(80, 0)?.toString() ?: ""
        val hasPendingToken = before.isNotEmpty() && !before.last().isWhitespace()
        val rawTokens = before.split(" ", "\n", "\t").filter { it.isNotEmpty() }

        if (hasPendingToken && rawTokens.isNotEmpty()) {
            val rawOriginalToken = rawTokens.last()
            val currentClean = WordSanitizer.sanitizeToken(rawOriginalToken).cleanWord
            val (prev1Clean, prev2Clean) = WordSanitizer.extractPreviousContext(before, hasActiveCurrentToken = true)

            val touchSnapshot = currentWordTouchPoints?.let { ArrayList(it) } ?: emptyList()
            var performedAutocorrect = false

            if (autoCorrect && autoCorrectForField) {
                val textAfter = ic.getTextAfterCursor(1, 0)?.toString() ?: ""
                val isMidWord = textAfter.firstOrNull()?.isLetterOrDigit() == true
                if (!isMidWord && rawOriginalToken != lastUndoneCorrection && !(currentClean.isNotEmpty() && currentClean == lastUndoneCorrection)) {
                    val correction = predictionEngine.getAutocorrection(
                        typedWord = rawOriginalToken,
                        previousWord = prev1Clean,
                        prev2 = prev2Clean,
                        touchPoints = touchSnapshot
                    )
                    if (correction != null && currentClean.isNotEmpty() && correction.text != currentClean) {
                        val replaced = replaceLastWord(correction.text, ic)
                        if (replaced) {
                            lastAutoCorrection = LastCorrection(
                                original = currentClean,
                                corrected = correction.text,
                                separator = "\n",
                                prev1 = prev1Clean,
                                prev2 = prev2Clean
                            )
                            lastUndoneCorrection = null
                            val shouldLearn = allowPersonalizedLearning
                            dispatchLearning {
                                if (shouldLearn) {
                                    predictionEngine.learnFromInput(correction.text, prev1Clean, prev2Clean)
                                }
                                if (touchSnapshot.isNotEmpty()) {
                                    predictionEngine.registerConfirmedWordTouch(touchSnapshot, correction.text)
                                }
                            }
                            performedAutocorrect = true
                        }
                    }
                }
            }

            if (!performedAutocorrect) {
                val emailRegex = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
                val isEmail = emailRegex.matches(rawOriginalToken)
                val shouldLearn = allowPersonalizedLearning
                if (currentClean.isNotEmpty() || isEmail) {
                    dispatchLearning {
                        if (currentClean.isNotEmpty() && touchSnapshot.isNotEmpty()) {
                            predictionEngine.registerConfirmedWordTouch(touchSnapshot, currentClean)
                        }
                        if (isEmail) {
                            predictionEngine.addUserWord(rawOriginalToken)
                        } else if (currentClean.isNotEmpty() && shouldLearn) {
                            predictionEngine.learnFromInput(currentClean, prev1Clean, prev2Clean)
                        }
                    }
                }
            }
        }

        currentWordTouchPoints?.clear()
        lastSwipedWord = null

        val effectiveAction = getEffectiveImeAction(editorInfo)

        var inputAccepted = true
        if (effectiveAction != EditorInfo.IME_ACTION_NONE && effectiveAction != EditorInfo.IME_ACTION_UNSPECIFIED) {
            lastAutoCorrection = null
            lastUndoneCorrection = null
            ic.performEditorAction(effectiveAction)
        } else {
            inputAccepted = ic.commitText("\n", 1)
            if (!inputAccepted) {
                Log.w(TAG, "handleEnter failed: commitText(\\n) returned false")
            }
        }

        ic.endBatchEdit()

        if (!inputAccepted) {
            return false
        }

        onStateUpdated()
        return true
    }
}
