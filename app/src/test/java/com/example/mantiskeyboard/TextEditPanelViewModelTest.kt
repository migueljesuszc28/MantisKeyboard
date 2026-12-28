package com.example.mantiskeyboard

import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class TextEditPanelViewModelTest {

    @Test
    fun openingTextEditPanelRequestsSelectionRefreshAndTracksSelectionState() {
        val viewModel = KeyboardViewModel()
        val actions = mutableListOf<KeyboardViewModel.Action>()
        viewModel.onActionRequested = { actions.add(it) }

        assertFalse(viewModel.hasTextSelection.value)

        viewModel.setCurrentView("text_edit")
        assertTrue(actions.contains(KeyboardViewModel.Action.RefreshSelectionState))

        viewModel.setHasTextSelection(true)
        assertTrue(viewModel.hasTextSelection.value)

        viewModel.setHasTextSelection(false)
        assertFalse(viewModel.hasTextSelection.value)
    }

    @Test
    fun textEditViewSupportsAllMainKeyboardDeleteAndSwipeDeleteActions() {
        val viewModel = KeyboardViewModel()
        val actions = mutableListOf<KeyboardViewModel.Action>()
        viewModel.onActionRequested = { actions.add(it) }

        viewModel.setCurrentView("text_edit")
        actions.clear()

        viewModel.setUndoDeletedText("borrado previo")
        viewModel.onDelete()
        assertEquals(listOf(KeyboardViewModel.Action.DeleteBackward), actions)
        assertEquals(null, viewModel.undoDeletedText.value)

        actions.clear()
        viewModel.onDeleteSwipeStart()
        viewModel.onDeleteWord()
        viewModel.onDeleteWord()
        viewModel.onDeleteSwipeUndoStep()
        viewModel.onDeleteSwipeEnd()

        assertEquals(
            listOf(
                KeyboardViewModel.Action.DeleteSwipeStart,
                KeyboardViewModel.Action.DeleteWordBackward,
                KeyboardViewModel.Action.DeleteWordBackward,
                KeyboardViewModel.Action.DeleteSwipeUndoStep,
                KeyboardViewModel.Action.DeleteSwipeEnd
            ),
            actions
        )

        actions.clear()
        viewModel.setUndoDeletedText("hola mundo ")
        viewModel.restoreUndoDeletedText()
        assertEquals(listOf(KeyboardViewModel.Action.RestoreDeletedText("hola mundo ")), actions)
        assertEquals(null, viewModel.undoDeletedText.value)
    }

    @Test
    fun nonEditablePanelsDoNotDispatchDeleteActions() {
        val viewModel = KeyboardViewModel()
        val actions = mutableListOf<KeyboardViewModel.Action>()
        viewModel.onActionRequested = { actions.add(it) }

        viewModel.setCurrentView("functions")
        actions.clear()

        viewModel.onDelete()
        viewModel.onDeleteWord()
        viewModel.onDeleteSwipeStart()
        viewModel.onDeleteSwipeUndoStep()
        viewModel.onDeleteSwipeEnd()

        assertTrue(actions.isEmpty())
    }
}
