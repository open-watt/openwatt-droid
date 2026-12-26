package com.openwatt.droid.viewmodel

import com.openwatt.droid.model.CollectionSchema
import com.openwatt.droid.model.PropertySchema
import org.junit.Assert.assertEquals
import org.junit.Test

class MissingValuesTest {
    private fun prop(default: Any?, vararg type: String) = PropertySchema(type.toList(), "rw", default, null, null)
    private val schema = CollectionSchema(
        "/x",
        mapOf("dir" to prop("records", "str"), "port" to prop(123L, "uint"), "pvid" to prop(1L, "str", "uint")),
        true, false, 0,
    )

    @Test
    fun `text can be cleared`() {
        assertEquals(emptySet<String>(), missingValues(mapOf("dir" to ""), schema))
    }

    @Test
    fun `other settings can't be blank`() {
        assertEquals(setOf("port", "pvid"), missingValues(mapOf("port" to "", "pvid" to ""), schema))
        assertEquals(emptySet<String>(), missingValues(mapOf("port" to 5L), schema))
    }
}
