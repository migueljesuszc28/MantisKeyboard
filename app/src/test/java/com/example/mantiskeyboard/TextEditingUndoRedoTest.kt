package com.example.mantiskeyboard

import android.content.Context
import android.text.Editable
import android.text.Selection
import android.text.SpannableStringBuilder
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import androidx.test.core.app.ApplicationProvider
import com.example.mantiskeyboard.logic.engine.PredictionEngine
import com.example.mantiskeyboard.service.TextEditingEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class TextEditingUndoRedoTest {

    private lateinit var context: Context
    private lateinit var engine: TextEditingEngine

    private class TestUndoInputConnection(
        targetView: View,
        initialText: String = ""
    ) : BaseInputConnection(targetView, true) {
        private val buffer = SpannableStringBuilder(initialText)
        val receivedKeyEvents = mutableListOf<KeyEvent>()
        var contextActionNoOpReturnsTrue = true

        init {
            Selection.setSelection(buffer, buffer.length)
        }

        override fun getEditable(): Editable = buffer

        fun text(): String = buffer.toString()
        fun selStart(): Int = Selection.getSelectionStart(buffer)
        fun selEnd(): Int = Selection.getSelectionEnd(buffer)

        override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText {
            return ExtractedText().apply {
                text = buffer.toString()
                startOffset = 0
                selectionStart = Selection.getSelectionStart(buffer)
                selectionEnd = Selection.getSelectionEnd(buffer)
            }
        }

        override fun performContextMenuAction(id: Int): Boolean {
            return when (id) {
                android.R.id.undo, android.R.id.redo -> contextActionNoOpReturnsTrue
                else -> super.performContextMenuAction(id)
            }
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            receivedKeyEvents.add(event)
            if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DEL) {
                val start = Selection.getSelectionStart(buffer)
                val end = Selection.getSelectionEnd(buffer)
                if (start != end && start >= 0 && end >= 0) {
                    val min = minOf(start, end)
                    val max = maxOf(start, end)
                    buffer.delete(min, max)
                    Selection.setSelection(buffer, min)
                } else if (start > 0) {
                    buffer.delete(start - 1, start)
                    Selection.setSelection(buffer, start - 1)
                }
            }
            return true
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        engine = TextEditingEngine(context, PredictionEngine(context))
    }

    private fun typeText(ic: TestUndoInputConnection, input: String, isPassword: Boolean = false) {
        for (ch in input) {
            val str = ch.toString()
            engine.recordUndoBeforeChar(ic, str, isPasswordField = isPassword)
            engine.handleChar(
                text = str,
                ic = ic,
                keyboardView = null,
                autoCorrect = false,
                autoCorrectForField = false,
                doubleSpacePeriod = false,
                allowPersonalizedLearning = false,
                currentWordTouchPoints = CopyOnWriteArrayList(),
                symbolsTypedCount = 0,
                onSymbolsTypedCountChanged = {},
                onStateUpdated = {}
            )
        }
    }

    @Test
    fun undoAndRedo_revertsAndRestoresTypedWordsAndCursorPositions() {
        val ic = TestUndoInputConnection(View(context))

        typeText(ic, "Hola mundo")
        assertEquals("Hola mundo", ic.text())

        assertTrue(engine.performUndo(ic))
        assertEquals("Hola ", ic.text())
        assertEquals(5, ic.selStart())

        assertTrue(engine.performUndo(ic))
        assertEquals("", ic.text())
        assertEquals(0, ic.selStart())

        assertTrue(engine.performRedo(ic))
        assertEquals("Hola ", ic.text())
        assertEquals(5, ic.selStart())

        assertTrue(engine.performRedo(ic))
        assertEquals("Hola mundo", ic.text())
        assertEquals(10, ic.selStart())
    }

    @Test
    fun undoAndRedo_restoresDeletedSelectionAndAtomicEdits() {
        val ic = TestUndoInputConnection(View(context), "Texto importante")
        ic.setSelection(6, 16)

        engine.recordUndoBeforeDelete(ic)
        engine.handleDelete(
            ic = ic,
            keyboardView = null,
            undoCorrectionOnBackspace = false,
            currentWordTouchPoints = CopyOnWriteArrayList(),
            symbolsTypedCount = 0,
            allowPersonalizedLearning = false,
            onSymbolsTypedCountChanged = {},
            onStateUpdated = {}
        )
        assertEquals("Texto ", ic.text())

        assertTrue(engine.performUndo(ic))
        assertEquals("Texto importante", ic.text())
        assertEquals(6, ic.selStart())
        assertEquals(16, ic.selEnd())

        assertTrue(engine.performRedo(ic))
        assertEquals("Texto ", ic.text())
        assertEquals(6, ic.selStart())
    }

    @Test
    fun undoAndRedo_preservesEmojiSurrogatePairs() {
        val ic = TestUndoInputConnection(View(context), "Hola ")

        engine.recordUndoBeforeAtomicEdit(ic)
        ic.commitText("😀🎉", 1)
        assertEquals("Hola 😀🎉", ic.text())

        assertTrue(engine.performUndo(ic))
        assertEquals("Hola ", ic.text())

        assertTrue(engine.performRedo(ic))
        assertEquals("Hola 😀🎉", ic.text())
    }

    @Test
    fun passwordFieldsDoNotRecordUndoSnapshotsAndEmptyStackFallsBackToShortcuts() {
        val ic = TestUndoInputConnection(View(context))

        typeText(ic, "secreto", isPassword = true)
        assertEquals("secreto", ic.text())

        ic.receivedKeyEvents.clear()
        engine.performUndo(ic)
        // Stack vacío + performContextMenuAction no-op => debe enviar Ctrl+Z
        assertTrue(
            ic.receivedKeyEvents.any {
                it.action == KeyEvent.ACTION_DOWN &&
                    it.keyCode == KeyEvent.KEYCODE_Z &&
                    (it.metaState and KeyEvent.META_CTRL_ON) != 0
            }
        )

        ic.receivedKeyEvents.clear()
        engine.performRedo(ic)
        // Stack vacío + performContextMenuAction no-op => debe enviar Ctrl+Y y/o Ctrl+Shift+Z
        assertTrue(
            ic.receivedKeyEvents.any {
                it.action == KeyEvent.ACTION_DOWN &&
                    (it.keyCode == KeyEvent.KEYCODE_Y || it.keyCode == KeyEvent.KEYCODE_Z) &&
                    (it.metaState and KeyEvent.META_CTRL_ON) != 0
            }
        )
    }

    @Test
    fun resetSessionStateClearsUndoAndRedoHistory() {
        val ic = TestUndoInputConnection(View(context))
        typeText(ic, "uno dos")
        assertEquals("uno dos", ic.text())

        engine.resetSessionState()
        ic.receivedKeyEvents.clear()
        engine.performUndo(ic)
        // Al estar limpio el historial, no altera el texto por stack propio y recurre al fallback
        assertEquals("uno dos", ic.text())
        assertTrue(ic.receivedKeyEvents.any { it.keyCode == KeyEvent.KEYCODE_Z })
    }
}
