package com.bmshud.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardMetricCatalogTest {
    @Test
    fun aptOnlyExposesItsSupportedOptionalMetrics() {
        val keys = controllerKeys(ControllerProfile.APT)

        assertTrue("phaseCurrentPeak" in keys)
        assertTrue("throttleVoltage" in keys)
        assertTrue("controllerGear" in keys)
        assertFalse("phaseCurrent" in keys)
        assertFalse("weakeningCurrent" in keys)
        assertFalse("controllerSupplyVoltage" in keys)
        assertFalse("throttlePercent" in keys)
    }

    @Test
    fun profileSpecificMetricsMatchMiniProgramCapabilities() {
        assertEquals(
            setOf("weakeningCurrent", "controllerSupplyVoltage", "throttleVoltage", "controllerGear"),
            extras(ControllerProfile.YANXIN),
        )
        assertEquals(
            setOf("weakeningCurrent", "throttleVoltage", "controllerGear"),
            extras(ControllerProfile.GERUITE),
        )
        assertEquals(setOf("throttlePercent", "controllerGear"), extras(ControllerProfile.DATAI))
        assertEquals(emptySet<String>(), extras(ControllerProfile.JINGHUI))
    }

    @Test
    fun phaseAndTemperatureCapabilitiesDifferByProtocol() {
        val yuanqu = controllerKeys(ControllerProfile.YUANQU)
        assertTrue(setOf("phaseCurrentA", "phaseCurrentC", "phaseCurrentPeak", "phaseCurrentRms").all(yuanqu::contains))

        val lande = controllerKeys(ControllerProfile.LANDE)
        assertFalse("motorTemperature" in lande)
        assertFalse("phaseCurrent" in lande)

        val jinghui = controllerKeys(ControllerProfile.JINGHUI)
        assertTrue("phaseCurrent" in jinghui)
        assertTrue("motorTemperature" in jinghui)
        assertFalse("controllerGear" in jinghui)
    }

    private fun controllerKeys(profile: ControllerProfile): Set<String> =
        availableDashboardMetrics(profile).filter { it.group == "controller" }.mapTo(linkedSetOf()) { it.key }

    private fun extras(profile: ControllerProfile): Set<String> = controllerKeys(profile).intersect(
        setOf("weakeningCurrent", "controllerSupplyVoltage", "throttleVoltage", "throttlePercent", "controllerGear"),
    )
}
