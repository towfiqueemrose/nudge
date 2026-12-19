package com.example.assistantmenu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuItemsTest {

    @Test
    fun `defaults include navigation and device controls`() {
        assertTrue(MenuAction.DEFAULT_KEYS.containsAll(listOf("back", "home", "recents", "volume", "ringer", "power")))
        assertEquals(14, MenuAction.DEFAULT_KEYS.size)
        assertFalse(MenuAction.DEFAULT_KEYS.contains("volume_up"))
        assertFalse(MenuAction.DEFAULT_KEYS.contains("pointer"))
        assertTrue(MenuAction.DEFAULT_KEYS.contains("magnifier"))
    }

    @Test
    fun `ordered keeps declaration order and unknown keys are ignored`() {
        val keys = setOf("home", "back", "not_a_real_key")
        assertEquals(listOf(MenuAction.BACK, MenuAction.HOME), MenuAction.ordered(keys))
        assertEquals(listOf("Back", "Home"), MenuAction.labels(keys))
    }

    @Test
    fun `ordered by custom order`() {
        val selected = setOf("home", "back", "volume")
        assertEquals(
            listOf(MenuAction.HOME, MenuAction.BACK, MenuAction.VOLUME),
            MenuAction.orderedBy(listOf("home", "back"), selected),
        )
    }

    @Test
    fun `fromKey returns null for unknown keys`() {
        assertNull(MenuAction.fromKey("nope"))
        assertEquals(MenuAction.SCREENSHOT, MenuAction.fromKey("screenshot"))
        assertFalse(MenuAction.DEFAULT_KEYS.isEmpty())
    }
}
