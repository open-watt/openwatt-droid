package com.openwatt.droid.ui.config

import org.junit.Assert.assertEquals
import org.junit.Test

class DurationTextTest {
    private fun text(ns: Number) = durationText(mapOf("q" to ns, "u" to "ns"))

    @Test
    fun `writes a duration with units`() {
        assertEquals("5s", text(5_000_000_000))
        assertEquals("17min", text(1_020_000_000_000))
        assertEquals("1d", text(86_400_000_000_000))
        assertEquals("1h30min", text(5_400_000_000_000))
        assertEquals("1w2d3h4min5.25s", text(788_645_250_000_000))
        assertEquals("-1min10s", text(-70_000_000_000))
        assertEquals("0s", text(0))
    }

    @Test
    fun `writes less than a second in a smaller unit`() {
        assertEquals("300ms", text(300_000_000))
        assertEquals("1.5ms", text(1_500_000))
        assertEquals("350us", text(350_000))
        assertEquals("1ns", text(1))
    }

    @Test
    fun `keeps every digit`() {
        assertEquals("1.000000001s", text(1_000_000_001))
        assertEquals("15250w1d23h47min16.854775807s", text(Long.MAX_VALUE))
    }

    @Test
    fun `leaves other values alone`() {
        assertEquals("5s", durationText(mapOf("q" to 5L, "u" to "s")))
        assertEquals("5s", durationText("5s"))
        assertEquals(null, durationText(null))
    }
}
