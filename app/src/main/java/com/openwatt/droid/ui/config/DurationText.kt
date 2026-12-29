package com.openwatt.droid.ui.config

import java.math.BigDecimal

private val WHOLE_UNITS = listOf("w" to 604_800L, "d" to 86_400L, "h" to 3_600L, "min" to 60L)
private val SMALL_UNITS = listOf("ms" to 6, "us" to 3, "ns" to 0)

/**
 * A duration from the server, `{q, u}`, as the text it accepts back, such as
 * `1h30min` or `1.5s`. It does not accept a number without a unit.
 */
internal fun durationText(value: Any?): Any? {
    if (value !is Map<*, *>) return value
    val number = value["q"]?.toString()?.toBigDecimalOrNull() ?: return null
    val unit = value["u"]
    if (unit != "ns") return "${number.toPlainString()}$unit"

    val sign = if (number.signum() < 0) "-" else ""
    val ns = number.abs()
    val seconds = ns.movePointLeft(9)
    if (ns.signum() != 0 && seconds < BigDecimal.ONE) {
        val (name, digits) = SMALL_UNITS.first { (_, digits) -> ns.movePointLeft(digits) >= BigDecimal.ONE }
        return sign + ns.movePointLeft(digits).plain() + name
    }
    var rest = seconds
    val text = StringBuilder(sign)
    for ((name, size) in WHOLE_UNITS) {
        val (count, left) = rest.divideAndRemainder(size.toBigDecimal())
        if (count.signum() != 0) text.append(count.plain()).append(name)
        rest = left
    }
    if (rest.signum() != 0 || seconds.signum() == 0) text.append(rest.plain()).append("s")
    return text.toString()
}

private fun BigDecimal.plain() = stripTrailingZeros().toPlainString()
