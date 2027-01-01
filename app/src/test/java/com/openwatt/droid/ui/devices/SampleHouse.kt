package com.openwatt.droid.ui.devices

import com.openwatt.droid.model.ComponentStructure
import com.openwatt.droid.model.Device
import com.openwatt.droid.model.ElementMeta

/**
 * A made-up house for tests and pictures: devices with no switch, one switch
 * and two, one that has not said whether its switch is on, and one that
 * cannot be reached.
 */
object SampleHouse {
    fun element(name: String? = null, unit: String? = null, access: String = "r") = ElementMeta(name, null, unit, null, access)

    fun component(
        template: String? = null,
        elements: Map<String, ElementMeta> = emptyMap(),
        components: Map<String, ComponentStructure> = emptyMap(),
        name: String? = null,
    ) = ComponentStructure(template, elements, components, name)

    private val info = component("DeviceInfo", mapOf("type" to element("Type"), "name" to element("Name"), "model" to element("Model")))
    private val status = component("DeviceStatus", mapOf("online" to element("Online"), "uptime" to element("Uptime", "s")))
    private fun switch(name: String? = null) =
        component("Switch", mapOf("switch" to element("Switch", access = "rw"), "type" to element("Type")), name = name)
    private val meter = component(
        elements = mapOf("power" to element("Power", "W"), "voltage" to element("Voltage", "V"), "import" to element("Import", "Wh")),
    )

    /** Fold [values], by path within the device, into [device] as the live feed would. */
    fun report(device: Device, values: Map<String, Any?>) {
        device.updateValues(values.mapKeys { "${device.id}.${it.key}" }.mapValues { mapOf("value" to it.value) })
        device.extractInfo()
    }

    fun device(id: String, components: Map<String, ComponentStructure>, values: Map<String, Any?>): Device =
        Device(id, ComponentStructure(null, emptyMap(), components)).also { report(it, values) }

    /** One switch, on, with settings behind the cog. */
    fun kettle() = device(
        "kettle",
        mapOf(
            "info" to info, "status" to status, "relay" to switch(), "meter" to meter,
            "config" to component(
                elements = mapOf(
                    "led" to element("Status light", access = "rw"),
                    "delay" to element("Off delay", "s", access = "rw"),
                    "version" to element("Firmware"),
                ),
            ),
        ),
        mapOf(
            "info.type" to "smart-switch", "info.name" to "Kettle", "info.model" to "Plug S",
            "status.online" to true, "status.uptime" to 93784,
            "relay.switch" to true, "relay.type" to "outlet", "meter.power" to 1850, "meter.voltage" to 239.4, "meter.import" to 412,
            "config.led" to true, "config.delay" to 5, "config.version" to "1.4.2",
        ),
    )

    /** Two switches, one of them on. */
    fun hall() = device(
        "hall",
        mapOf("info" to info, "status" to status, "left" to switch("Ceiling"), "right" to switch("Wall lamps")),
        mapOf(
            "info.type" to "smart-switch", "info.name" to "Hall lights", "status.online" to true,
            "left.switch" to true, "left.type" to "light", "right.switch" to false, "right.type" to "light",
        ),
    )

    /** A switch that has not said whether it is on, on a device that has not said what it is. */
    fun pump() = device("pump", mapOf("relay" to switch()), emptyMap())

    /** No switch: readings only. */
    fun gridMeter() = device(
        "grid-meter",
        mapOf("info" to info, "status" to status, "meter" to meter),
        mapOf(
            "info.type" to "energy-meter", "info.name" to "Grid meter", "status.online" to true,
            "meter.power" to 3240, "meter.voltage" to 240.1, "meter.import" to 18250,
        ),
    )

    /** Cannot be reached; its switch was on when it was last heard from. */
    fun waterHeater() = device(
        "boiler",
        mapOf("info" to info, "status" to status, "element" to switch(), "meter" to meter),
        mapOf(
            "info.type" to "water-heater", "info.name" to "Water heater", "status.online" to false,
            "element.switch" to true, "element.type" to "heater", "meter.power" to 0,
        ),
    )

    /** Known, with nothing reported yet. */
    fun door() = device(
        "door",
        mapOf("info" to info, "sensor" to component(elements = mapOf("open" to element("Open")))),
        mapOf("info.type" to "contact-sensor", "info.name" to "Front door"),
    )

    /** A car charger, charging: a tile that takes its kind's colour in the styles that fill by kind. */
    fun charger() = device(
        "charger",
        mapOf(
            "info" to info, "status" to status, "meter" to meter,
            "evse" to component(elements = mapOf("state" to element("State"), "session_energy" to element("Session", "Wh"))),
        ),
        mapOf(
            "info.type" to "evse", "info.name" to "Driveway charger", "status.online" to true,
            "evse.state" to "C", "evse.session_energy" to 7400, "meter.power" to 7200,
        ),
    )

    fun all(): List<Device> = listOf(kettle(), hall(), pump(), gridMeter(), waterHeater(), door(), charger())
}
