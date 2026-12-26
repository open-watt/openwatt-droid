package com.openwatt.droid.ui.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnumFieldStateTest {
    private val members = mutableMapOf<String, Any>()
    private var shown = ""

    private fun field(value: Any?) = EnumFieldState("tag", members) { shown = it }.apply { load(value) }

    private fun load(state: EnumFieldState) {
        members += mapOf("none" to 0L, "8100" to 1L, "88a8" to 2L)
        state.load(state.originalValue)
    }

    @Test
    fun `saves the member name, not its number`() {
        val state = field(2L)
        load(state)
        assertEquals("88a8", shown)
        assertFalse(state.isDirty())
        assertEquals(mapOf("tag" to "88a8"), savableValues(listOf(state)))
    }

    @Test
    fun `leaves out a value while the members are not loaded`() {
        assertTrue(savableValues(listOf(field(2L))).isEmpty())
    }

    @Test
    fun `leaves out a blank field while the members are not loaded`() {
        assertTrue(savableValues(listOf(field(null))).isEmpty())
        assertTrue(savableValues(listOf(field(""))).isEmpty())
    }

    @Test
    fun `leaves out a number that only looks like a member name`() {
        val state = field(8100L)
        load(state)
        assertEquals("8100", shown)
        assertFalse(state.isDirty())
        assertTrue(savableValues(listOf(state)).isEmpty())
    }

    @Test
    fun `saves that member once it is picked`() {
        val state = field(8100L)
        load(state)
        state.pick("8100")
        assertTrue(state.isDirty())
        assertEquals(mapOf("tag" to "8100"), savableValues(listOf(state)))
    }

    @Test
    fun `undoing a choice restores the original`() {
        val state = field(2L)
        load(state)
        state.pick("none")
        assertTrue(state.isDirty())
        state.load(state.originalValue)
        assertFalse(state.isDirty())
        assertEquals("88a8", state.getValue())
    }

    @Test
    fun `a live update clears a value that had no name`() {
        val state = field(9L)
        load(state)
        assertEquals("9", shown)
        state.refresh(null)
        assertEquals("", shown)
        assertEquals("", state.getValue())
        assertFalse(state.isDirty())
    }

    @Test
    fun `a live update leaves the user's choice alone`() {
        val state = field(2L)
        load(state)
        state.pick("none")
        state.refresh(1L)
        assertEquals("none", state.getValue())
    }

    @Test
    fun `a field with no value stays blank`() {
        val state = field(null)
        load(state)
        assertFalse(state.isDirty())
        assertEquals(mapOf("tag" to ""), savableValues(listOf(state)))
    }
}
