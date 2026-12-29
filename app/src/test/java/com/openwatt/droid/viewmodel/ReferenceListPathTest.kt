package com.openwatt.droid.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Test

class ReferenceListPathTest {
    private val paths = mapOf(
        "interface" to "/interface",
        "stream" to "/stream",
        "can" to "/interface/can",
        "ip-pool" to "/protocol/ip/pool",
    )

    @Test
    fun `a collection is listed at its schema path`() {
        assertEquals("/stream", referenceListPath("stream", paths))
        assertEquals("/interface/can", referenceListPath("can", paths))
        assertEquals("/protocol/ip/pool", referenceListPath("ip-pool", paths))
    }

    @Test
    fun `iface is listed as interface`() {
        assertEquals("/interface", referenceListPath("iface", paths))
        assertEquals("/interface", referenceListPath("interface", paths))
    }

    @Test
    fun `a list of references is listed like one reference`() {
        assertEquals("/interface", referenceListPath("iface[]", paths))
        assertEquals("/protocol/ip/pool", referenceListPath("ip-pool[]", paths))
    }

    @Test
    fun `a schema entry named iface wins over interface`() {
        assertEquals("/iface", referenceListPath("iface", paths + ("iface" to "/iface")))
    }

    @Test
    fun `a type the schema does not list keeps its own name`() {
        assertEquals("/widget", referenceListPath("widget", paths))
        assertEquals("/iface", referenceListPath("iface", emptyMap()))
    }
}
