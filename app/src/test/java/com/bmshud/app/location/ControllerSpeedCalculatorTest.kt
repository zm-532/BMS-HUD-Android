package com.bmshud.app.location

import com.bmshud.app.model.AppSettings
import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ControllerSpeedCalculatorTest {
    @Test
    fun calculatesMechanicalRpmSpeed() {
        val settings = AppSettings(
            controllerProfile = ControllerProfile.YUANQU,
            wheelCircumferenceMm = "1500",
            controllerReductionRatio = "2",
        )

        val speed = ControllerSpeedCalculator.calculateControllerSpeed(
            ControllerMetrics(motorRpm = 2000.0),
            settings,
        )

        assertEquals(90.0, speed!!, 0.001)
    }

    @Test
    fun electricalRpmUsesPolePairs() {
        val settings = AppSettings(
            controllerProfile = ControllerProfile.YUANQU,
            wheelCircumferenceMm = "1500",
            controllerReductionRatio = "2",
            controllerRpmType = "electrical",
            controllerPolePairs = "5",
        )

        val speed = ControllerSpeedCalculator.calculateControllerSpeed(
            ControllerMetrics(motorRpm = 5000.0),
            settings,
        )

        assertEquals(45.0, speed!!, 0.001)
    }

    @Test
    fun directSpeedProtocolDoesNotNeedWheelSettings() {
        val settings = AppSettings(controllerProfile = ControllerProfile.LANSHI)
        assertEquals(
            62.5,
            ControllerSpeedCalculator.calculateControllerSpeed(
                ControllerMetrics(controllerSpeedKmh = 62.5),
                settings,
            )!!,
            0.001,
        )
    }

    @Test
    fun automaticSourceFallsBackToGps() {
        assertEquals(
            ResolvedVehicleSpeed(38.0, "gps"),
            ControllerSpeedCalculator.resolve("auto", gpsSpeedKmh = 38.0, controllerSpeedKmh = null),
        )
        assertEquals(
            ResolvedVehicleSpeed(41.0, "controller"),
            ControllerSpeedCalculator.resolve("auto", gpsSpeedKmh = 38.0, controllerSpeedKmh = 41.0),
        )
    }

    @Test
    fun invalidWheelSettingsDoNotProduceSpeed() {
        val settings = AppSettings(
            controllerProfile = ControllerProfile.APT,
            wheelCircumferenceMm = "",
            controllerReductionRatio = "1",
        )
        assertNull(
            ControllerSpeedCalculator.calculateControllerSpeed(
                ControllerMetrics(motorRpm = 2000.0),
                settings,
            ),
        )
    }
}
