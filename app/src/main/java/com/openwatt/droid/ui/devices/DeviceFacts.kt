package com.openwatt.droid.ui.devices

import com.openwatt.droid.model.ComponentStructure
import com.openwatt.droid.model.Device
import com.openwatt.droid.model.ElementMeta
import com.openwatt.droid.model.ValueFormatter
import java.text.DateFormat
import java.util.Date

/**
 * What the Devices page says about a device: which group it belongs in, its
 * icon, the line under its name, and which of its parts are readings. These
 * are the web client's rules, from its `tiles.js` and `pages/devices.js`.
 */
object DeviceFacts {
    /** The groups the list is sorted into, in the order shown. */
    val KINDS = listOf(
        "lights" to "Lights and switches",
        "energy" to "Energy",
        "vehicles" to "Vehicles and charging",
        "climate" to "Heating and cooling",
        "sensors" to "Sensors",
        "other" to "Other",
    )

    private val KIND_OF_TYPE = mapOf(
        "smart-switch" to "lights",
        "inverter" to "energy", "energy-meter" to "energy", "battery" to "energy",
        "evse" to "vehicles", "vehicle" to "vehicles", "car" to "vehicles",
        "hvac" to "climate", "water-heater" to "climate",
        "contact-sensor" to "sensors",
    )
    private val ICON_OF_TYPE = mapOf(
        "inverter" to "sun", "energy-meter" to "meter", "battery" to "battery", "evse" to "charger",
        "vehicle" to "car", "car" to "car", "hvac" to "thermo", "water-heater" to "drop",
        "contact-sensor" to "door", "smart-switch" to "plug",
    )
    val ICON_OF_SWITCH = linkedMapOf(
        "light" to "bulb", "outlet" to "plug", "power" to "plug", "fan" to "fan", "heater" to "flame", "pump" to "drop",
    )

    private val TIMESTAMP_UNITS = setOf("systime", "dt")
    private val DURATION_UNITS = setOf("s", "second", "seconds")

    fun isOn(value: Any?): Boolean = value == true || value == "on" || (value is Number && value.toDouble() == 1.0)

    /** `heat_pump` as `Heat Pump`. */
    fun titleCase(id: String): String =
        id.replace(Regex("[_-]+"), " ").replace(Regex("\\b\\w")) { it.value.uppercase() }

    /** One switch of a device, with the name and state it shows. */
    data class SwitchState(val path: String, val name: String, val type: String?, val on: Boolean, val known: Boolean) {
        val text: String get() = if (!known) "Unknown" else if (on) "On" else "Off"
    }

    fun switchesOf(device: Device): List<SwitchState> = device.getSwitchComponents().map { sw ->
        val value = device.getValue("${sw.path}.switch")
        SwitchState(
            path = sw.path,
            name = sw.component.name ?: titleCase(sw.id),
            type = device.getValue("${sw.path}.type")?.toString(),
            on = isOn(value),
            known = value != null,
        )
    }

    /** Which group of the list a device belongs in. */
    fun kindOf(device: Device): String =
        KIND_OF_TYPE[device.type] ?: if (device.getSwitchComponents().isNotEmpty()) "lights" else "other"

    fun iconOf(device: Device): String {
        val types = switchesOf(device).mapNotNull { it.type }.toSet()
        if (device.type == "smart-switch" || device.type !in ICON_OF_TYPE) {
            ICON_OF_SWITCH.keys.firstOrNull { it in types }?.let { return ICON_OF_SWITCH.getValue(it) }
        }
        return ICON_OF_TYPE[device.type]
            ?: if (types.isNotEmpty() || device.getSwitchComponents().isNotEmpty()) "plug" else "box"
    }

    /** The one line under a device's name. */
    fun stateLine(device: Device): String {
        if (device.getOnlineStatus() == "offline") return "Offline"
        val switches = switchesOf(device)
        val readings = device.getSummaryMetrics().map { it.formatted }
        return when {
            switches.size == 1 -> (listOf(switches[0].text) + readings.take(1)).joinToString(" · ")
            switches.size > 1 ->
                (listOf("${switches.count { it.on }} of ${switches.size} on") + readings.take(1)).joinToString(" · ")
            else -> readings.take(2).joinToString(" · ").ifEmpty { "No readings yet" }
        }
    }

    /**
     * The parts of a device that are not readings: what it is (`info`), how it
     * is doing (`status`) and how it is set up (`settings`). They are shown
     * apart from the readings, so the readings leave them out.
     */
    fun partKind(id: String, component: ComponentStructure): String? = when {
        component.template == "DeviceInfo" -> "info"
        component.template == "DeviceStatus" -> "status"
        id == "config" || component.template?.endsWith("Config") == true -> "settings"
        else -> null
    }

    /** One such part: where it is, and the names down to it. */
    data class Part(val path: String, val component: ComponentStructure, val trail: List<String>)

    /** Those parts, wherever they sit in the device, by kind. */
    fun partsOf(device: Device): Map<String, List<Part>> {
        val found = mapOf("info" to mutableListOf<Part>(), "status" to mutableListOf(), "settings" to mutableListOf())
        fun walk(components: Map<String, ComponentStructure>, parent: String, names: List<String>) {
            for ((id, component) in components) {
                val path = if (parent.isEmpty()) id else "$parent.$id"
                val trail = names + (component.name ?: titleCase(id))
                val kind = partKind(id, component)
                if (kind != null) found.getValue(kind).add(Part(path, component, trail)) else walk(component.components, path, trail)
            }
        }
        walk(device.structure?.components.orEmpty(), "", emptyList())
        return found
    }

    /** One element of a part, with a label naming the way down to it. */
    data class Entry(val path: String, val meta: ElementMeta, val label: String)

    /** Every element under a component, flat. */
    fun elementsUnder(component: ComponentStructure, path: String, names: List<String> = emptyList()): List<Entry> =
        component.elements.map { (id, meta) -> Entry("$path.$id", meta, (names + (meta.name ?: titleCase(id))).joinToString(" › ")) } +
            component.components.flatMap { (id, inner) -> elementsUnder(inner, "$path.$id", names + (inner.name ?: titleCase(id))) }

    fun unitOf(device: Device, path: String, meta: ElementMeta): String? = device.getUnit(path) ?: meta.unit

    fun writable(meta: ElementMeta): Boolean = meta.access == "rw" || meta.access == "w"

    /** A reading as text. The element's declared unit picks the form; nothing is guessed from its name. */
    fun valueText(device: Device, path: String, meta: ElementMeta): String {
        val value = device.getValue(path) ?: return "--"
        val unit = unitOf(device, path, meta)
        return when {
            value is Boolean -> if (value) "Yes" else "No"
            unit in TIMESTAMP_UNITS -> timestamp(value)
            unit in DURATION_UNITS && value is Number && value.toDouble() > 60 -> duration(value.toDouble())
            else -> ValueFormatter.format(value, "default", unit)
        }
    }

    /** `1d 2h 3m`; seconds are shown only under an hour. */
    fun duration(seconds: Double): String {
        val total = Math.round(seconds)
        if (total == 0L) return "0s"
        val days = total / 86400
        val hours = total % 86400 / 3600
        val minutes = total % 3600 / 60
        val parts = mutableListOf<String>()
        if (days > 0) parts += "${days}d"
        if (hours > 0) parts += "${hours}h"
        if (minutes > 0) parts += "${minutes}m"
        if (parts.isEmpty() || (days == 0L && hours == 0L)) parts += "${total % 60}s"
        return parts.joinToString(" ")
    }

    private fun timestamp(value: Any): String {
        val number = (value as? Number)?.toDouble() ?: return value.toString()
        if (number == 0.0) return "--"
        // Seconds or milliseconds: anything under ten thousand million is seconds.
        val ms = if (number < 10_000_000_000.0) number * 1000 else number
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms.toLong()))
    }

    /**
     * What was typed, as the value to send. Where the element holds a number
     * only a number will do, and anything else gives null. Elsewhere yes and
     * no may be typed as words, a number stays a number, and the rest is text.
     */
    fun typed(text: String, now: Any?): Any? {
        val trimmed = text.trim()
        if (now is Number) return trimmed.toLongOrNull() ?: trimmed.toDoubleOrNull()?.takeIf { it.isFinite() }
        return when (trimmed.lowercase()) {
            "true", "on" -> true
            "false", "off" -> false
            else -> text.toLongOrNull() ?: text.toDoubleOrNull() ?: text
        }
    }
}
