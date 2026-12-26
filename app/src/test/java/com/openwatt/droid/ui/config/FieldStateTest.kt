package com.openwatt.droid.ui.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldStateTest {
    private class TextField(key: String, value: Any?) : FieldState(key) {
        var text = ""
        override fun getValue(): Any? = text.toLongOrNull() ?: text
        override fun show(v: Any?) {
            text = v?.toString() ?: ""
        }

        init {
            load(value)
        }
    }

    @Test
    fun `only edited fields are changes`() {
        val mtu = TextField("mtu", 1500L)
        val comment = TextField("comment", "old").apply { text = "new" }
        assertEquals(mapOf("comment" to "new"), changedValues(listOf(mtu, comment)))
    }

    @Test
    fun `a value the field writes differently is not an edit`() {
        assertFalse(TextField("timeout", 5.0e9).isDirty())
        assertFalse(TextField("list", listOf("a", "b")).isDirty())
        assertFalse(TextField("mtu", null).isDirty())
    }

    @Test
    fun `a new item leaves out untouched defaults`() {
        val port = TextField("port", 1883L)
        val host = TextField("host", null).apply { text = "broker" }
        assertEquals(mapOf("host" to "broker"), changedValues(listOf(port, host)))
    }

    @Test
    fun `clearing a field is a change`() {
        val mtu = TextField("mtu", 1500L).apply { text = "" }
        assertEquals(mapOf("mtu" to ""), changedValues(listOf(mtu)))
    }

    @Test
    fun `a new value from the server replaces the baseline`() {
        val mtu = TextField("mtu", 1500L).apply { load(1400L) }
        assertFalse(mtu.isDirty())
        mtu.text = "1500"
        assertTrue(mtu.isDirty())
    }
}
