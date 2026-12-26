package com.openwatt.droid.viewmodel

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Test

class WireValueTest {
    private fun json(type: String?, value: Any?) = Gson().toJson(mapOf("value" to wireValue(type, value)))

    @Test
    fun `an enum name that looks like a number is sent as text`() {
        assertEquals("""{"value":"8100"}""", json("enum_VlanTag", "8100"))
    }

    @Test
    fun `other values are still converted`() {
        assertEquals("""{"value":8100}""", json("uint", "8100"))
        assertEquals("""{"value":true}""", json("bool", "true"))
        assertEquals("""{"value":"5s"}""", json("Duration", "5s"))
    }
}
