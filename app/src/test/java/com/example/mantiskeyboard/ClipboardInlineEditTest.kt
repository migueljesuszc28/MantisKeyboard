package com.example.mantiskeyboard

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.mantiskeyboard.logic.managers.ClipboardItem
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class ClipboardInlineEditTest {

    @Test
    fun startClipboardEdit_initializesTextAndCursor_andIgnoresImages() {
        val viewModel = KeyboardViewModel()
        val imageItem = ClipboardItem(
            text = "img",
            imageUri = "content://example/img.png",
            mimeType = "image/png",
            timestamp = 100L
        )
        viewModel.startClipboardEdit(imageItem)
        assertFalse(viewModel.isClipboardEditActive)

        val textItem = ClipboardItem(text = "Hola mundo", timestamp = 200L)
        viewModel.setCurrentView("clipboard")
        viewModel.setClipboardItemWithOptions(textItem)
        viewModel.startClipboardEdit(textItem)

        assertTrue(viewModel.isClipboardEditActive)
        assertTrue(viewModel.isSearchModeActive())
        assertNull(viewModel.clipboardItemWithOptions.value)
        assertEquals("Hola mundo", viewModel.clipboardEditText.value)
        assertEquals(10, viewModel.clipboardEditCursor.value)
    }

    @Test
    fun onCharTyped_andOnEnter_insertAtCursorPosition() {
        val viewModel = KeyboardViewModel()
        val item = ClipboardItem(text = "Hola mundo", timestamp = 1L)
        viewModel.setCurrentView("clipboard")
        viewModel.startClipboardEdit(item)

        viewModel.setClipboardEditCursor(4)
        viewModel.onCharTyped(" bonito")
        assertEquals("Hola bonito mundo", viewModel.clipboardEditText.value)
        assertEquals(11, viewModel.clipboardEditCursor.value)

        viewModel.onEnter()
        assertEquals("Hola bonito\n mundo", viewModel.clipboardEditText.value)
        assertEquals(12, viewModel.clipboardEditCursor.value)
    }

    @Test
    fun moveCursor_andDelete_handleGraphemesSafely() {
        val viewModel = KeyboardViewModel()
        val emoji = "\uD83D\uDC68\u200D\uD83D\uDCBB" // 👨‍💻 ZWJ grapheme cluster
        val item = ClipboardItem(text = "A${emoji}B", timestamp = 2L)
        viewModel.setCurrentView("clipboard")
        viewModel.startClipboardEdit(item)

        assertEquals(item.text.length, viewModel.clipboardEditCursor.value)

        // Move left past 'B', then past full ZWJ emoji cluster
        viewModel.moveClipboardEditCursor(-1)
        assertEquals(1 + emoji.length, viewModel.clipboardEditCursor.value)
        viewModel.moveClipboardEditCursor(-1)
        assertEquals(1, viewModel.clipboardEditCursor.value)

        // Move right past full ZWJ emoji cluster, then delete it as one grapheme
        viewModel.moveClipboardEditCursor(1)
        assertEquals(1 + emoji.length, viewModel.clipboardEditCursor.value)
        viewModel.onDelete()
        assertEquals("AB", viewModel.clipboardEditText.value)
        assertEquals(1, viewModel.clipboardEditCursor.value)
    }

    @Test
    fun onDeleteWord_removesPreviousWord_andClearResetsText() {
        val viewModel = KeyboardViewModel()
        val item = ClipboardItem(text = "uno dos tres", timestamp = 3L)
        viewModel.setCurrentView("clipboard")
        viewModel.startClipboardEdit(item)

        viewModel.onDeleteWord()
        assertEquals("uno dos ", viewModel.clipboardEditText.value)
        assertEquals(8, viewModel.clipboardEditCursor.value)

        viewModel.onDeleteWord()
        assertEquals("uno ", viewModel.clipboardEditText.value)
        assertEquals(4, viewModel.clipboardEditCursor.value)

        viewModel.clearClipboardEditText()
        assertEquals("", viewModel.clipboardEditText.value)
        assertEquals(0, viewModel.clipboardEditCursor.value)
    }

    @Test
    fun saveClipboardEdit_dispatchesUpdateActionAndClosesEditor_unlessBlank() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val viewModel = KeyboardViewModel()
        val dispatched = mutableListOf<KeyboardViewModel.Action>()
        viewModel.onActionRequested = { dispatched.add(it) }

        val item = ClipboardItem(text = "Original", timestamp = 4L)
        viewModel.setCurrentView("clipboard")
        viewModel.startClipboardEdit(item)

        // Blank text should not save or close editor
        viewModel.clearClipboardEditText()
        viewModel.onCharTyped("   ")
        viewModel.saveClipboardEdit(context)
        assertTrue(viewModel.isClipboardEditActive)
        assertTrue(dispatched.none { it is KeyboardViewModel.Action.UpdateClipboardItem })

        // Valid trimmed text dispatches UpdateClipboardItem and resets edit state
        viewModel.clearClipboardEditText()
        viewModel.onCharTyped("  Editado  ")
        viewModel.saveClipboardEdit(context)

        assertFalse(viewModel.isClipboardEditActive)
        val updateAction = dispatched.filterIsInstance<KeyboardViewModel.Action.UpdateClipboardItem>().single()
        assertEquals(item, updateAction.oldItem)
        assertEquals("Editado", updateAction.newText)
    }

    @Test
    fun leavingClipboardView_orCanceling_clearsEditState() {
        val viewModel = KeyboardViewModel()
        val item = ClipboardItem(text = "Prueba", timestamp = 5L)
        viewModel.setCurrentView("clipboard")
        viewModel.startClipboardEdit(item)
        assertTrue(viewModel.isClipboardEditActive)

        viewModel.cancelClipboardEdit()
        assertFalse(viewModel.isClipboardEditActive)
        assertEquals("", viewModel.clipboardEditText.value)

        viewModel.startClipboardEdit(item)
        assertTrue(viewModel.isClipboardEditActive)
        viewModel.setCurrentView("keyboard")
        assertFalse(viewModel.isClipboardEditActive)
        assertEquals("", viewModel.clipboardEditText.value)
    }

    @Test
    fun isClipboardEditActive_isFalseWhenCurrentViewIsNotClipboard() {
        val viewModel = KeyboardViewModel()
        val item = ClipboardItem(text = "Prueba", timestamp = 6L)
        viewModel.setCurrentView("keyboard")
        viewModel.startClipboardEdit(item)

        assertFalse(viewModel.isClipboardEditActive)
        assertFalse(viewModel.isSearchModeActive())
    }
}
