package com.bmshud.app.connection

import com.bmshud.app.model.AppSettings
import com.bmshud.app.model.ControllerProfile
import org.junit.Assert.*
import org.junit.Test

class ConnectionCoordinatorTest {
    private val original = DeviceBinding("AA:22:33:44:55:66", "LB", true)

    @Test fun retryLimitsDoNotChangeBindingOrBlockNextSession() {
        val settings = AppSettings(controllerProfile = ControllerProfile.LINGBO).withBinding(DeviceRole.CONTROLLER, original)
        val link = ConnectionCoordinator()
        val delays = (1..7).map {
            assertTrue(link.begin())
            assertFalse(link.begin())
            link.failed(settings.canRestore(DeviceRole.CONTROLLER))
        }
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 12000L, 20000L, null), delays)
        assertTrue(link.waiting)
        assertTrue(settings.canRestore(DeviceRole.CONTROLLER))
        assertTrue(link.begin())
        link.validData(original, original.address, original.name)
        assertEquals(0, link.failures)
        link.reset(pause = true)
        assertFalse(link.begin())
        assertTrue(link.begin(manual = true))
        assertTrue(ConnectionCoordinator().begin())
    }

    @Test fun bindingRequiresMatchingTelemetryAndPreservesExplicitOff() {
        val link = ConnectionCoordinator()
        val other = "AA:22:33:44:55:88"
        assertFalse(original.matches(other))
        assertTrue(link.begin(manual = true, selected = other))
        assertNull(link.validData(original, original.address, original.name))
        link.failed(false)
        assertNull(link.validData(original, other, original.name))
        link.begin(manual = true, selected = original.address)
        assertFalse(link.validData(original.copy(enabled = false), original.address, original.name)!!.enabled)
        link.reset()
        link.begin(manual = true, selected = other)
        assertTrue(link.validData(DeviceBinding("", "", false), other, "LB")!!.enabled)
    }
}
