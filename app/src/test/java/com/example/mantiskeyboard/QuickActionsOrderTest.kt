package com.example.mantiskeyboard

import com.example.mantiskeyboard.data.model.QuickActionId
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickActionsOrderTest {

    @Test
    fun parsePanelOrder_returnsDefaultWhenBlankOrInvalid() {
        assertEquals(QuickActionId.DEFAULT_PANEL_ORDER, QuickActionId.parsePanelOrder(null))
        assertEquals(QuickActionId.DEFAULT_PANEL_ORDER, QuickActionId.parsePanelOrder(""))
        assertEquals(QuickActionId.DEFAULT_PANEL_ORDER, QuickActionId.parsePanelOrder("invalid_1,invalid_2"))
    }

    @Test
    fun parsePanelOrder_preservesCustomOrderRemovesDuplicatesAndAppendsMissing() {
        val csv = "resize,language,resize,settings"
        val parsed = QuickActionId.parsePanelOrder(csv)

        assertEquals(QuickActionId.entries.size, parsed.size)
        assertEquals(QuickActionId.RESIZE, parsed[0])
        assertEquals(QuickActionId.LANGUAGE, parsed[1])
        assertEquals(QuickActionId.SETTINGS, parsed[2])
        assertEquals(QuickActionId.entries.toSet(), parsed.toSet())
    }

    @Test
    fun parseBarSlots_alwaysReturnsThreeDistinctSlots() {
        assertEquals(QuickActionId.DEFAULT_BAR_SLOTS, QuickActionId.parseBarSlots(null))
        assertEquals(QuickActionId.DEFAULT_BAR_SLOTS, QuickActionId.parseBarSlots(""))

        val partial = QuickActionId.parseBarSlots("language")
        assertEquals(3, partial.size)
        assertEquals(3, partial.distinct().size)
        assertEquals(QuickActionId.LANGUAGE, partial[0])
    }

    @Test
    fun moveInOrder_reordersPanelItemsCorrectly() {
        val initial = listOf(
            QuickActionId.SETTINGS,
            QuickActionId.THEMES,
            QuickActionId.CLIPBOARD,
            QuickActionId.PASSWORDS
        )

        val movedForward = QuickActionId.moveInOrder(initial, fromIndex = 0, toIndex = 2)
        assertEquals(
            listOf(
                QuickActionId.THEMES,
                QuickActionId.CLIPBOARD,
                QuickActionId.SETTINGS,
                QuickActionId.PASSWORDS
            ),
            movedForward
        )

        val movedBackward = QuickActionId.moveInOrder(movedForward, fromIndex = 3, toIndex = 1)
        assertEquals(
            listOf(
                QuickActionId.THEMES,
                QuickActionId.PASSWORDS,
                QuickActionId.CLIPBOARD,
                QuickActionId.SETTINGS
            ),
            movedBackward
        )
    }

    @Test
    fun assignSlot_replacesTargetSlotWhenActionIsNotInBar() {
        val current = listOf(
            QuickActionId.THEMES,
            QuickActionId.CLIPBOARD,
            QuickActionId.PASSWORDS
        )

        val updated = QuickActionId.assignSlot(current, slotIndex = 1, action = QuickActionId.LANGUAGE)
        assertEquals(
            listOf(
                QuickActionId.THEMES,
                QuickActionId.LANGUAGE,
                QuickActionId.PASSWORDS
            ),
            updated
        )
    }

    @Test
    fun assignSlot_swapsSlotsWhenActionAlreadyExistsInAnotherBarSlot() {
        val current = listOf(
            QuickActionId.THEMES,
            QuickActionId.CLIPBOARD,
            QuickActionId.PASSWORDS
        )

        val updated = QuickActionId.assignSlot(current, slotIndex = 0, action = QuickActionId.PASSWORDS)
        assertEquals(
            listOf(
                QuickActionId.PASSWORDS,
                QuickActionId.CLIPBOARD,
                QuickActionId.THEMES
            ),
            updated
        )
    }
}
