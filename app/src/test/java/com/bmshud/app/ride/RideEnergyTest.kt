package com.bmshud.app.ride

import com.bmshud.app.model.BmsMetrics
import com.bmshud.app.model.AppRuntimeState
import com.bmshud.app.model.AppSettings
import com.bmshud.app.model.ConnectionPhase
import com.bmshud.app.model.ConnectionStatus
import com.bmshud.app.model.CapacityReading
import com.bmshud.app.model.CapacityStatus
import com.bmshud.app.model.RideRecord
import com.bmshud.app.model.capacityDeviation
import com.bmshud.app.ui.screens.offlineCapacity
import org.junit.Assert.*
import org.junit.Test

class RideEnergyTest {
    private val start = 1_700_000_000_000L
    private fun sample(ms: Long, amps: Double, ah: Double, moving: Boolean = true) = RideUpdateInput(
        timestamp = start + ms, controllerMoving = moving, speedKmh = if (moving) 36.0 else 0.0,
        online = true, startRecognitionEnabled = true, voltageV = 80.0, currentA = amps,
        capacity = CapacityReading(ah, start + ms, CapacityStatus.VALID), batteryAddress = "battery-A",
    )

    @Test fun startReplayAndParkingRollbackUseSameTimeWindowForBothMethods() {
        lateinit var saved: RideRecord
        val rides = RideManager(onRideEnd = { _, record -> saved = record }, stopHoldMs = 2_000)
        for (i in 0L..6L) rides.update(sample(i * 1000, 36.0, 72.0 - i * 0.01))
        rides.update(sample(7500, -12.0, 71.945).copy(voltageV = 82.0))
        rides.update(sample(8500, 0.3, 71.944, false))
        assertEquals(71.945, rides.pendingRecord(emptyList())!!.capacity!!.end.validAh!!, 1e-9)
        rides.update(sample(9500, 0.3, 71.942, false))
        rides.update(sample(10500, 0.3, 71.940, false))
        assertEquals(start, saved.startTime)
        assertEquals(start + 7500, saved.endTime)
        val energy = saved.energy!!
        assertEquals(0.06, energy.dischargedAh, 1e-12)
        assertEquals(0.005, energy.recoveredAh, 1e-12)
        assertEquals(4.8, saved.consumedWh, 1e-12)
        assertEquals(0.41, energy.recoveredWh, 1e-12)
        assertEquals(4.39, energy.netWh, 1e-12)
        assertEquals(100 * 0.41 / 4.8, energy.recoveryPercent!!, 1e-12)
        val capacity = saved.capacity!!
        assertEquals(72.0, capacity.start.validAh!!, 1e-9)
        assertEquals(71.945, capacity.end.validAh!!, 1e-9)
        assertEquals(71.940, capacity.confirmation!!.validAh!!, 1e-9)
        assertEquals(0.055, capacity.netAh!!, 1e-12)
        assertEquals(0.0, saved.capacityDeviation()!!.absoluteAh, 1e-12)
        assertFalse(saved.energyIncomplete)
    }

    @Test fun interruptedReplayAndFastReconnectNeverBridgeGaps() {
        val rides = RideManager()
        for (i in 0L..10L) {
            if (i == 3L || i == 9L) rides.interruptPower()
            rides.update(sample(i * 1000, 36.0, 72.0 - i * 0.01))
        }
        val saved = rides.pendingRecord(emptyList())!!
        assertTrue(saved.energyIncomplete)
        assertEquals(0.08, saved.energy!!.netAh, 1e-12)
        assertEquals(0.1, saved.capacity!!.netAh!!, 1e-12)
        assertNull(saved.capacityDeviation())
    }

    @Test fun bmsOnlyRetainsTrueZeroAndNoFabricatedPower() {
        val rides = RideManager()
        for (i in 0L..10L) rides.update(sample(i * 1000, 36.0, 0.1 - i * 0.01).copy(currentA = null))
        val saved = rides.pendingRecord(emptyList())!!
        assertTrue(saved.energyIncomplete)
        assertNull(saved.energy)
        assertEquals(0.1, saved.capacity!!.netAh!!, 1e-12)
        assertNull(saved.capacityDeviation())
    }

    @Test fun changedPackAndSuspiciousJumpSuppressComparison() {
        val rides = RideManager()
        for (i in 0L..7L) rides.update(sample(i * 1000, 0.0, 70.0))
        val idle = rides.pendingRecord(emptyList())!!
        assertNull(idle.capacityDeviation()!!.relativePercent)
        assertNull(idle.energy!!.recoveryPercent)
        rides.update(sample(8000, 36.0, 69.985))
        val deviation = rides.pendingRecord(emptyList())!!.capacityDeviation()!!
        assertEquals(0.005, deviation.absoluteAh, 1e-10)
        assertEquals(50.0, deviation.relativePercent!!, 1e-8)
        rides.update(sample(9000, 36.0, 55.0).copy(capacityJump = true))
        val jump = rides.pendingRecord(emptyList())!!
        assertEquals(15.0, jump.capacity!!.netAh!!, 1e-10)
        assertNull(jump.capacityDeviation())
        rides.update(sample(10000, 36.0, 60.0).copy(batteryAddress = "battery-B"))
        assertNull(rides.pendingRecord(emptyList())!!.capacity!!.netAh)
    }

    @Test fun capacityAndPowerExpireIndependentlyAndSocDoesNotRefreshThem() {
        val cache = RideBatterySamples()
        val soc = BmsMetrics(remainingAh = 64.8, remainingFromSoc = true)
        cache.receive(soc, start)
        assertEquals(CapacityStatus.SOC_ONLY, cache.capacityAt(start).status)
        assertTrue(cache.latest!!.estimated)
        cache.receive(BmsMetrics(remainingAh = 65.0, capacityAh = 72.0, voltageV = 80.0, currentA = 8.0), start)
        cache.receive(soc, start + 4000)
        assertTrue(cache.powerFresh(start + 4000))
        assertEquals(65.0, cache.capacityAt(start + 4000).validAh!!, 0.0)
        cache.receive(BmsMetrics(currentA = 10.0), start + 5100)
        assertFalse(cache.powerFresh(start + 5100))
        assertEquals(CapacityStatus.STALE, cache.capacityAt(start + 5100).status)
        assertNull(cache.capacityAt(start + 5100).validAh)
        cache.receive(BmsMetrics(remainingAh = 64.95), start + 5200)
        assertFalse(cache.takeJump())
        cache.receive(BmsMetrics(remainingAh = 60.0), start + 5300)
        assertTrue(cache.takeJump())
        assertFalse(cache.takeJump())
        cache.receive(BmsMetrics(remainingAh = 90.0), start + 5400)
        assertEquals(CapacityStatus.INVALID, cache.capacityAt(start + 5400).status)
        assertEquals(64.95, cache.latest!!.ah, 0.0)
        assertEquals(start + 5200, cache.latest!!.receivedAt)
    }

    @Test fun offlineDashboardUsesLastReadingOnlyForBoundBattery() {
        val cache = RideBatterySamples()
        cache.receive(BmsMetrics(remainingAh = 25.1234), start)
        val cold = AppRuntimeState(settings = AppSettings(lastDeviceAddress = "battery-A"), lastBatteryCapacity = cache.latest)
        assertEquals(25.1234, cold.offlineCapacity(start + 900_000)!!.ah, 0.0)
        val live = cold.copy(serviceRunning = true, metrics = BmsMetrics(remainingAh = 25.1234),
            connection = ConnectionStatus(phase = ConnectionPhase.CONNECTED, connected = true, deviceAddress = "battery-A"))
        assertNull(live.offlineCapacity(start + 1000))
        assertEquals(cache.latest, live.offlineCapacity(start + 6000))
        assertEquals(cache.latest, live.copy(connection = ConnectionStatus(phase = ConnectionPhase.SLEEPING)).offlineCapacity(start))
        assertNull(cold.copy(connection = ConnectionStatus(deviceAddress = "battery-B")).offlineCapacity(start))
        assertNull(cold.copy(settings = AppSettings()).offlineCapacity(start))
    }
}
