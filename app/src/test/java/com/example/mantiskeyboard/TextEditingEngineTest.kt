package com.example.mantiskeyboard

import android.content.Context
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnectionWrapper
import androidx.test.core.app.ApplicationProvider
import com.example.mantiskeyboard.logic.engine.PredictionEngine
import com.example.mantiskeyboard.logic.engine.TouchPoint
import com.example.mantiskeyboard.service.TextEditingEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class TextEditingEngineTest {

    private lateinit var context: Context
    private lateinit var predictionEngine: PredictionEngine
    private lateinit var textEditingEngine: TextEditingEngine
    private lateinit var inputConnection: RecordingInputConnection

    private class RecordingInputConnection(view: View) : BaseInputConnection(view, true) {
        var lastPerformedEditorAction: Int? = null

        override fun performEditorAction(editorCode: Int): Boolean {
            lastPerformedEditorAction = editorCode
            return true
        }

        override fun sendKeyEvent(event: KeyEvent?): Boolean {
            if (event?.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DEL) {
                deleteSurroundingText(1, 0)
                return true
            }
            return super.sendKeyEvent(event)
        }

        fun text(): String = editable.toString()
    }

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        predictionEngine = PredictionEngine(context)
        predictionEngine.initialize("es")
        textEditingEngine = TextEditingEngine(context, predictionEngine) { block -> block() }
        inputConnection = RecordingInputConnection(View(context))
    }

    @Test
    fun testEnglishCaseOnlyAutocorrectionsInHandleChar() = runBlocking {
        predictionEngine.initialize("en")
        val touchPoints = CopyOnWriteArrayList<TouchPoint>()

        inputConnection.commitText("i", 1)
        textEditingEngine.handleChar(
            text = " ",
            ic = inputConnection,
            keyboardView = null,
            autoCorrect = true,
            autoCorrectForField = true,
            doubleSpacePeriod = false,
            allowPersonalizedLearning = false,
            currentWordTouchPoints = touchPoints,
            symbolsTypedCount = 0,
            onSymbolsTypedCountChanged = {},
            onStateUpdated = {}
        )
        assertEquals("I ", inputConnection.text())

        listOf("i", "'", "m", " ").forEach { ch ->
            textEditingEngine.handleChar(
                text = ch,
                ic = inputConnection,
                keyboardView = null,
                autoCorrect = true,
                autoCorrectForField = true,
                doubleSpacePeriod = false,
                allowPersonalizedLearning = false,
                currentWordTouchPoints = touchPoints,
                symbolsTypedCount = 0,
                onSymbolsTypedCountChanged = {},
                onStateUpdated = {}
            )
        }
        assertEquals("I I'm ", inputConnection.text())

        predictionEngine.initialize("es")
    }

    @Test
    fun testHandleEnterAutocorrectsWithPunctuationWithoutTrailingSpace() {
        val touchPoints = CopyOnWriteArrayList<TouchPoint>()
        val editorInfo = EditorInfo().apply {
            imeOptions = EditorInfo.IME_ACTION_NONE
        }

        inputConnection.commitText("¿cancion?", 1)
        textEditingEngine.handleEnter(
            ic = inputConnection,
            editorInfo = editorInfo,
            allowPersonalizedLearning = false,
            autoCorrect = true,
            autoCorrectForField = true,
            currentWordTouchPoints = touchPoints,
            onStateUpdated = {}
        )

        assertEquals("¿canción?\n", inputConnection.text())
    }

    @Test
    fun testUndoAutocorrectWithLeadingPunctuationDoesNotDuplicatePunctuation() {
        val touchPoints = CopyOnWriteArrayList<TouchPoint>()
        inputConnection.commitText("¿cancion", 1)

        textEditingEngine.handleChar(
            text = " ",
            ic = inputConnection,
            keyboardView = null,
            autoCorrect = true,
            autoCorrectForField = true,
            doubleSpacePeriod = false,
            allowPersonalizedLearning = false,
            currentWordTouchPoints = touchPoints,
            symbolsTypedCount = 0,
            onSymbolsTypedCountChanged = {},
            onStateUpdated = {}
        )
        assertEquals("¿canción ", inputConnection.text())

        textEditingEngine.handleDelete(
            ic = inputConnection,
            keyboardView = null,
            undoCorrectionOnBackspace = true,
            currentWordTouchPoints = touchPoints,
            symbolsTypedCount = 0,
            allowPersonalizedLearning = false,
            onSymbolsTypedCountChanged = {},
            onStateUpdated = {}
        )
        assertEquals("¿cancion", inputConnection.text())
    }

    @Test
    fun testHandleDeleteWordDeletesWholeWordsAndTrailingSpaces() {
        val touchPoints = CopyOnWriteArrayList<TouchPoint>()
        inputConnection.commitText("hola don't  ", 1)

        textEditingEngine.handleDeleteWord(
            ic = inputConnection,
            keyboardView = null,
            currentWordTouchPoints = touchPoints,
            onStateUpdated = {}
        )
        assertEquals("hola ", inputConnection.text())

        textEditingEngine.handleDeleteWord(
            ic = inputConnection,
            keyboardView = null,
            currentWordTouchPoints = touchPoints,
            onStateUpdated = {}
        )
        assertEquals("", inputConnection.text())
    }

    @Test
    fun testDeleteResetsLastKeyWasSpacePreventsDoubleSpacePeriod() {
        val touchPoints = CopyOnWriteArrayList<TouchPoint>()
        inputConnection.commitText("hola", 1)

        textEditingEngine.handleChar(
            text = " ",
            ic = inputConnection,
            keyboardView = null,
            autoCorrect = true,
            autoCorrectForField = true,
            doubleSpacePeriod = true,
            allowPersonalizedLearning = false,
            currentWordTouchPoints = touchPoints,
            symbolsTypedCount = 0,
            onSymbolsTypedCountChanged = {},
            onStateUpdated = {}
        )
        assertEquals("hola ", inputConnection.text())

        textEditingEngine.handleDelete(
            ic = inputConnection,
            keyboardView = null,
            undoCorrectionOnBackspace = false,
            currentWordTouchPoints = touchPoints,
            symbolsTypedCount = 0,
            allowPersonalizedLearning = false,
            onSymbolsTypedCountChanged = {},
            onStateUpdated = {}
        )
        assertEquals("hola", inputConnection.text())

        textEditingEngine.handleChar(
            text = " ",
            ic = inputConnection,
            keyboardView = null,
            autoCorrect = true,
            autoCorrectForField = true,
            doubleSpacePeriod = true,
            allowPersonalizedLearning = false,
            currentWordTouchPoints = touchPoints,
            symbolsTypedCount = 0,
            onSymbolsTypedCountChanged = {},
            onStateUpdated = {}
        )
        assertEquals("hola ", inputConnection.text())
    }

    @Test
    fun testSentenceBoundaryAndEmojiIsolationInHandleChar() {
        val touchPoints = CopyOnWriteArrayList<TouchPoint>()
        inputConnection.commitText("¿Dónde está? ¿que", 1)

        textEditingEngine.handleChar(
            text = " ",
            ic = inputConnection,
            keyboardView = null,
            autoCorrect = true,
            autoCorrectForField = true,
            doubleSpacePeriod = false,
            allowPersonalizedLearning = false,
            currentWordTouchPoints = touchPoints,
            symbolsTypedCount = 0,
            onSymbolsTypedCountChanged = {},
            onStateUpdated = {}
        )
        assertEquals("¿Dónde está? ¿qué ", inputConnection.text())

        inputConnection.commitText("😀cancion", 1)
        textEditingEngine.handleChar(
            text = " ",
            ic = inputConnection,
            keyboardView = null,
            autoCorrect = true,
            autoCorrectForField = true,
            doubleSpacePeriod = false,
            allowPersonalizedLearning = false,
            currentWordTouchPoints = touchPoints,
            symbolsTypedCount = 0,
            onSymbolsTypedCountChanged = {},
            onStateUpdated = {}
        )
        assertEquals("¿Dónde está? ¿qué 😀canción ", inputConnection.text())
    }

    @Test
    fun testUndoAutocorrectDoesNotImmortalizeTypoUntilConfirmedWithSpace() {
        val touchPoints = CopyOnWriteArrayList<TouchPoint>()
        val typo = "hkla"
        predictionEngine.removeLearnedWord(typo)
        inputConnection.commitText(typo, 1)

        textEditingEngine.handleChar(
            text = " ",
            ic = inputConnection,
            keyboardView = null,
            autoCorrect = true,
            autoCorrectForField = true,
            doubleSpacePeriod = false,
            allowPersonalizedLearning = true,
            currentWordTouchPoints = touchPoints,
            symbolsTypedCount = 0,
            onSymbolsTypedCountChanged = {},
            onStateUpdated = {}
        )
        assertEquals("hola ", inputConnection.text())

        // Un único Backspace deshace la autocorrección sin inmortalizar el error en el diccionario personal
        textEditingEngine.handleDelete(
            ic = inputConnection,
            keyboardView = null,
            undoCorrectionOnBackspace = true,
            currentWordTouchPoints = touchPoints,
            symbolsTypedCount = 0,
            allowPersonalizedLearning = true,
            onSymbolsTypedCountChanged = {},
            onStateUpdated = {}
        )
        assertEquals("hkla", inputConnection.text())
        assertFalse(
            "Deshacer autocorrección no debe guardar inmediatamente el posible error en UserDictionary",
            predictionEngine.getUserWords().any { it.equals(typo, ignoreCase = true) }
        )

        // Si el usuario confirma explícitamente con espacio después de deshacer, entonces sí se aprende
        textEditingEngine.handleChar(
            text = " ",
            ic = inputConnection,
            keyboardView = null,
            autoCorrect = true,
            autoCorrectForField = true,
            doubleSpacePeriod = false,
            allowPersonalizedLearning = true,
            currentWordTouchPoints = touchPoints,
            symbolsTypedCount = 0,
            onSymbolsTypedCountChanged = {},
            onStateUpdated = {}
        )
        assertTrue(
            "Confirmar la palabra deshecha con espacio debe aprenderla",
            predictionEngine.getUserWords().any { it.equals(typo, ignoreCase = true) }
        )
        predictionEngine.removeLearnedWord(typo)
    }

    @Test
    fun testTextEditingEngineReturnsFalseWhenInputConnectionRejectsWrites() {
        val touchPoints = CopyOnWriteArrayList<TouchPoint>()
        val failingIc = object : BaseInputConnection(View(context), false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean = false
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean = false
            override fun getTextBeforeCursor(length: Int, flags: Int): CharSequence = "hola"
            override fun sendKeyEvent(event: KeyEvent?): Boolean = false
        }

        assertFalse(
            textEditingEngine.handleChar(
                text = "a",
                ic = failingIc,
                keyboardView = null,
                autoCorrect = false,
                autoCorrectForField = false,
                doubleSpacePeriod = false,
                allowPersonalizedLearning = false,
                currentWordTouchPoints = touchPoints,
                symbolsTypedCount = 0,
                onSymbolsTypedCountChanged = {},
                onStateUpdated = {}
            )
        )
        assertFalse(
            textEditingEngine.handleDelete(
                ic = failingIc,
                keyboardView = null,
                undoCorrectionOnBackspace = false,
                currentWordTouchPoints = touchPoints,
                symbolsTypedCount = 0,
                allowPersonalizedLearning = false,
                onSymbolsTypedCountChanged = {},
                onStateUpdated = {}
            )
        )
        assertFalse(
            textEditingEngine.handleDeleteWord(
                ic = failingIc,
                keyboardView = null,
                currentWordTouchPoints = touchPoints,
                onStateUpdated = {}
            )
        )
        assertFalse(textEditingEngine.replaceLastWord("hola", failingIc))
        assertFalse(
            textEditingEngine.handleEnter(
                ic = failingIc,
                editorInfo = EditorInfo().apply { imeOptions = EditorInfo.IME_ACTION_NONE },
                allowPersonalizedLearning = false,
                onStateUpdated = {}
            )
        )
    }

    @Test
    fun testPlainCharsSkipBatchEditAndAutocorrectNeverNestsBatchEdits() {
        val touchPoints = CopyOnWriteArrayList<TouchPoint>()
        var currentDepth = 0
        var maxDepth = 0
        var beginCalls = 0
        var endCalls = 0

        val delegateIc = BaseInputConnection(View(context), true)
        val trackingIc = object : InputConnectionWrapper(delegateIc, true) {
            override fun beginBatchEdit(): Boolean {
                beginCalls++
                currentDepth++
                if (currentDepth > maxDepth) maxDepth = currentDepth
                super.beginBatchEdit()
                return true
            }

            override fun endBatchEdit(): Boolean {
                endCalls++
                currentDepth--
                super.endBatchEdit()
                return true
            }
        }

        // Plain characters must NOT invoke beginBatchEdit/endBatchEdit directly
        listOf("c", "a", "n", "c", "i", "o", "n").forEach { ch ->
            assertTrue(
                textEditingEngine.handleChar(
                    text = ch,
                    ic = trackingIc,
                    keyboardView = null,
                    autoCorrect = true,
                    autoCorrectForField = true,
                    doubleSpacePeriod = true,
                    allowPersonalizedLearning = false,
                    currentWordTouchPoints = touchPoints,
                    symbolsTypedCount = 0,
                    onSymbolsTypedCountChanged = {},
                    onStateUpdated = {}
                )
            )
        }
        assertEquals("Plain characters should not open batch edits", 0, beginCalls)
        assertEquals(0, endCalls)

        // Autocorrect on space should use at most 1 flat batch edit (never nested)
        assertTrue(
            textEditingEngine.handleChar(
                text = " ",
                ic = trackingIc,
                keyboardView = null,
                autoCorrect = true,
                autoCorrectForField = true,
                doubleSpacePeriod = true,
                allowPersonalizedLearning = false,
                currentWordTouchPoints = touchPoints,
                symbolsTypedCount = 0,
                onSymbolsTypedCountChanged = {},
                onStateUpdated = {}
            )
        )
        assertEquals("canción ", delegateIc.editable.toString())
        assertEquals("Batch edit depth must return to 0", 0, currentDepth)
        assertEquals("Autocorrect should use exactly 1 flat batch edit", 1, beginCalls)
        assertTrue("Batch edits must never nest (maxDepth=$maxDepth)", maxDepth <= 1)
        assertEquals(beginCalls, endCalls)
    }

    @Test
    fun testBatchEditAlwaysBalancesWhenInputConnectionThrows() {
        var currentDepth = 0
        val throwingIc = object : BaseInputConnection(View(context), true) {
            init {
                editable?.append("cancion")
            }

            override fun beginBatchEdit(): Boolean {
                currentDepth++
                return true
            }

            override fun endBatchEdit(): Boolean {
                currentDepth--
                return true
            }

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                throw IllegalStateException("Simulated remote editor failure")
            }
        }

        val replaced = textEditingEngine.replaceLastWord("canción ", throwingIc)
        assertFalse(replaced)
        assertEquals("endBatchEdit must run in finally even when commitText throws", 0, currentDepth)

        val enterOk = textEditingEngine.handleEnter(
            ic = throwingIc,
            editorInfo = EditorInfo().apply { imeOptions = EditorInfo.IME_ACTION_NONE },
            allowPersonalizedLearning = false,
            autoCorrect = true,
            autoCorrectForField = true,
            onStateUpdated = {}
        )
        assertFalse(enterOk)
        assertEquals("endBatchEdit must balance after handleEnter exception", 0, currentDepth)
    }

    @Test
    fun testWithBatchEditDoesNotCallEndBatchEditWhenBeginReturnsFalse() {
        var endCalls = 0
        val rejectedBatchIc = object : BaseInputConnection(View(context), true) {
            init {
                editable?.append("cancion")
            }

            override fun beginBatchEdit(): Boolean = false

            override fun endBatchEdit(): Boolean {
                endCalls++
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean = true

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean = true
        }

        assertTrue(textEditingEngine.replaceLastWord("canción ", rejectedBatchIc))
        assertEquals("endBatchEdit must not be called if beginBatchEdit returned false", 0, endCalls)
    }

    @Test
    fun testDeleteFailureShortCircuitsCommitInBatchEdits() {
        val touchPoints = CopyOnWriteArrayList<TouchPoint>()
        var commitCalls = 0
        val noDeleteIc = object : BaseInputConnection(View(context), true) {
            init {
                editable?.append("hola ")
            }

            override fun getTextBeforeCursor(length: Int, flags: Int): CharSequence =
                editable.toString().takeLast(length)

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean = false

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                commitCalls++
                return super.commitText(text, newCursorPosition)
            }
        }

        // 1. Double-space period (in normal prose field where autoCorrectForField = true)
        textEditingEngine.lastKeyWasSpace = true
        textEditingEngine.lastKeyTime = System.currentTimeMillis()
        assertFalse(
            textEditingEngine.handleChar(
                text = " ",
                ic = noDeleteIc,
                keyboardView = null,
                autoCorrect = false,
                autoCorrectForField = true,
                doubleSpacePeriod = true,
                allowPersonalizedLearning = false,
                currentWordTouchPoints = touchPoints,
                symbolsTypedCount = 0,
                onSymbolsTypedCountChanged = {},
                onStateUpdated = {}
            )
        )
        assertEquals("commitText must not run if double-space delete fails", 0, commitCalls)

        // 2. Non-autocorrect punctuation trim
        assertFalse(
            textEditingEngine.handleChar(
                text = ".",
                ic = noDeleteIc,
                keyboardView = null,
                autoCorrect = false,
                autoCorrectForField = false,
                doubleSpacePeriod = false,
                allowPersonalizedLearning = false,
                currentWordTouchPoints = touchPoints,
                symbolsTypedCount = 0,
                onSymbolsTypedCountChanged = {},
                onStateUpdated = {}
            )
        )
        assertEquals("commitText must not run if punctuation space trim fails", 0, commitCalls)

        // 3. Undo autocorrect
        textEditingEngine.lastAutoCorrection = TextEditingEngine.LastCorrection(
            original = "hola",
            corrected = "hola",
            separator = " "
        )
        noDeleteIc.editable?.clear()
        noDeleteIc.editable?.append("hola ")
        assertFalse(
            textEditingEngine.handleDelete(
                ic = noDeleteIc,
                keyboardView = null,
                undoCorrectionOnBackspace = true,
                currentWordTouchPoints = touchPoints,
                symbolsTypedCount = 0,
                allowPersonalizedLearning = false,
                onSymbolsTypedCountChanged = {},
                onStateUpdated = {}
            )
        )
        assertEquals("commitText must not run if undo delete fails", 0, commitCalls)
    }

    @Test
    fun testHandleEnterDoesNotCommitNewlineOrLearnWhenReplacementOrCommitFails() {
        val uniqueWord = "cancion"
        val uniqueTypo = "hkla"
        predictionEngine.removeLearnedWord(uniqueTypo)

        val committedTexts = mutableListOf<String>()
        val failNewlineIc = object : BaseInputConnection(View(context), true) {
            init {
                editable?.append(uniqueWord)
            }

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                committedTexts.add(text?.toString() ?: "")
                if (text?.toString() == "\n") return false
                return super.commitText(text, newCursorPosition)
            }
        }

        val accepted = textEditingEngine.handleEnter(
            ic = failNewlineIc,
            editorInfo = EditorInfo().apply { imeOptions = EditorInfo.IME_ACTION_NONE },
            allowPersonalizedLearning = true,
            autoCorrect = true,
            autoCorrectForField = true,
            onStateUpdated = {}
        )
        assertFalse(accepted)
        assertEquals(null, textEditingEngine.lastAutoCorrection)

        // If replacement itself fails, newline must not be committed
        committedTexts.clear()
        val failReplaceIc = object : BaseInputConnection(View(context), true) {
            init {
                editable?.append(uniqueWord)
            }

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                committedTexts.add(text?.toString() ?: "")
                return false
            }
        }

        val replacedAndEntered = textEditingEngine.handleEnter(
            ic = failReplaceIc,
            editorInfo = EditorInfo().apply { imeOptions = EditorInfo.IME_ACTION_NONE },
            allowPersonalizedLearning = true,
            autoCorrect = true,
            autoCorrectForField = true,
            onStateUpdated = {}
        )
        assertFalse(replacedAndEntered)
        assertFalse("Newline must not be committed when word replacement failed", committedTexts.contains("\n"))
        assertEquals(null, textEditingEngine.lastAutoCorrection)
    }

    @Test
    fun testSoftKeyboardKeyEventsKeepTouchMode() {
        val sentEvents = mutableListOf<KeyEvent>()
        val recordingIc = object : BaseInputConnection(View(context), true) {
            init {
                editable?.append("a")
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                sentEvents.add(event)
                return true
            }
        }

        assertTrue(TextEditingEngine.sendSoftDownUpKeyEvents(recordingIc, KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(2, sentEvents.size)
        val expectedFlags = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        assertEquals(KeyEvent.ACTION_DOWN, sentEvents[0].action)
        assertEquals(KeyEvent.ACTION_UP, sentEvents[1].action)
        sentEvents.forEach { ev ->
            assertEquals(KeyEvent.KEYCODE_DPAD_LEFT, ev.keyCode)
            assertEquals(KeyCharacterMap.VIRTUAL_KEYBOARD, ev.deviceId)
            assertEquals(expectedFlags, ev.flags and expectedFlags)
        }

        sentEvents.clear()
        val touchPoints = CopyOnWriteArrayList<TouchPoint>()
        assertTrue(
            textEditingEngine.handleDelete(
                ic = recordingIc,
                keyboardView = null,
                undoCorrectionOnBackspace = false,
                currentWordTouchPoints = touchPoints,
                symbolsTypedCount = 0,
                allowPersonalizedLearning = false,
                onSymbolsTypedCountChanged = {},
                onStateUpdated = {}
            )
        )
        assertEquals(2, sentEvents.size)
        sentEvents.forEach { ev ->
            assertEquals(KeyEvent.KEYCODE_DEL, ev.keyCode)
            assertEquals(KeyCharacterMap.VIRTUAL_KEYBOARD, ev.deviceId)
            assertEquals(expectedFlags, ev.flags and expectedFlags)
        }
    }

    @Test
    fun testMoveCursorDirectionSkipsWhenNoTextOrAtBoundary() {
        val sentEvents = mutableListOf<KeyEvent>()
        fun createIc(text: String, selStart: Int, selEnd: Int = selStart): BaseInputConnection {
            return object : BaseInputConnection(View(context), true) {
                init {
                    editable?.append(text)
                    setSelection(selStart, selEnd)
                }

                override fun sendKeyEvent(event: KeyEvent): Boolean {
                    sentEvents.add(event)
                    return true
                }
            }
        }

        // Campo vacío: ninguno de los 4 botones direccionales debe mover ni disparar feedback
        val emptyIc = createIc("", 0)
        assertFalse(textEditingEngine.moveCursorDirection(emptyIc, -1, 0, false))
        assertFalse(textEditingEngine.moveCursorDirection(emptyIc, 1, 0, false))
        assertFalse(textEditingEngine.moveCursorDirection(emptyIc, 0, -1, false))
        assertFalse(textEditingEngine.moveCursorDirection(emptyIc, 0, 1, false))
        assertTrue(sentEvents.isEmpty())

        // Inicio del texto ("|hola"): izquierda y arriba bloqueados; derecha y abajo permitidos
        val startIc = createIc("hola", 0)
        assertFalse(textEditingEngine.moveCursorDirection(startIc, -1, 0, false))
        assertFalse(textEditingEngine.moveCursorDirection(startIc, 0, -1, false))
        assertTrue(sentEvents.isEmpty())
        assertTrue(textEditingEngine.moveCursorDirection(startIc, 1, 0, false))
        assertTrue(textEditingEngine.moveCursorDirection(startIc, 0, 1, false))
        assertEquals(4, sentEvents.size)

        // Final del texto ("hola|"): derecha y abajo bloqueados; izquierda y arriba permitidos
        sentEvents.clear()
        val endIc = createIc("hola", 4)
        assertFalse(textEditingEngine.moveCursorDirection(endIc, 1, 0, false))
        assertFalse(textEditingEngine.moveCursorDirection(endIc, 0, 1, false))
        assertTrue(sentEvents.isEmpty())
        assertTrue(textEditingEngine.moveCursorDirection(endIc, -1, 0, false))
        assertTrue(textEditingEngine.moveCursorDirection(endIc, 0, -1, false))
        assertEquals(4, sentEvents.size)

        // Medio del texto ("ho|la") y texto seleccionado ("[hola]"): las 4 direcciones permitidas
        sentEvents.clear()
        val middleIc = createIc("hola", 2)
        assertTrue(textEditingEngine.moveCursorDirection(middleIc, -1, 0, false))
        assertTrue(textEditingEngine.moveCursorDirection(middleIc, 1, 0, false))
        assertTrue(textEditingEngine.moveCursorDirection(middleIc, 0, -1, false))
        assertTrue(textEditingEngine.moveCursorDirection(middleIc, 0, 1, false))
        assertEquals(8, sentEvents.size)

        sentEvents.clear()
        val selectedIc = createIc("hola", 0, 4)
        assertTrue(textEditingEngine.moveCursorDirection(selectedIc, -1, 0, true))
        assertTrue(textEditingEngine.moveCursorDirection(selectedIc, 1, 0, true))
        assertTrue(textEditingEngine.moveCursorDirection(selectedIc, 0, -1, true))
        assertTrue(textEditingEngine.moveCursorDirection(selectedIc, 0, 1, true))
        assertTrue(sentEvents.isNotEmpty())
    }
}
