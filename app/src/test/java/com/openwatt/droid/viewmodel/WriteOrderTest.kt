package com.openwatt.droid.viewmodel

import com.openwatt.droid.model.CollectionSchema
import com.openwatt.droid.model.PropertySchema
import org.junit.Assert.assertEquals
import org.junit.Test

class WriteOrderTest {
    private fun prop(access: String) = PropertySchema(listOf("str"), access, null, null, null)

    @Test
    fun `auto-negotiate goes last`() {
        val changes = linkedMapOf<String, Any?>("auto-negotiate" to true, "speed" to "100", "full-duplex" to true)
        assertEquals(listOf("speed", "full-duplex", "auto-negotiate"), writeOrder(changes, null).map { it.first })
    }

    @Test
    fun `read-only properties are never sent`() {
        val schema = CollectionSchema("/x", mapOf("mode" to prop("r"), "mtu" to prop("rw")), true, false, 0)
        val changes = mapOf<String, Any?>("mode" to "ap", "mtu" to 1400L)
        assertEquals(listOf("mtu" to 1400L), writeOrder(changes, schema))
    }
}
