package com.example.mantiskeyboard

import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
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
}
