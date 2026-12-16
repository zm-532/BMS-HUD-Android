package com.bmshud.app.data

import com.bmshud.app.model.CapacityReading
import com.bmshud.app.model.CapacityStatus
import com.bmshud.app.model.RideCapacity
import com.bmshud.app.model.RideEnergy
import com.bmshud.app.model.RideRecord
import com.bmshud.app.model.RideTelemetryPoint
import com.bmshud.app.model.TrackPoint
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HistoryStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private fun ride(start: Long) = RideRecord(start, start + 2000, 2000, 1.23, 25.0, 10.0, 520.0, 300.0, 88.5,
        listOf(TrackPoint(30.0, 120.0, start, 18.0, 5.0)), listOf(RideTelemetryPoint(start, 18.0, 72.2, 5.0)))

    @Test fun importV1TwiceAndRecoverInterruptedWrite() {
        val store = HistoryStore(temp.newFolder(), "1.2.0")
        val original = ride(12345)
        store.saveRides(listOf(original))
        val json = store.exportBackup("ride")
        val old = JSONObject(json)
        old.getJSONArray("records").getJSONObject(0).remove("telemetry")
        store.saveRides(emptyList())
        assertEquals(1, store.importBackup("ride", old.toString()).ridesAdded)
        repeat(2) { assertEquals(0, store.importBackup("ride", json).ridesAdded) }
        assertEquals(listOf(original), store.loadRides())
        store.savePending(ride(30000))
        repeat(2) { store.recoverRide() }
        assertEquals(listOf(ride(30000), original), store.loadRides())
    }

    @Test fun invalidAndOversizedBackupsLeaveHistoryIntact() {
        val store = HistoryStore(temp.newFolder(), "1.2.0")
        store.saveRides(listOf(ride(1)))
        val json = store.exportBackup("ride")
        val history = List(100) { ride(100_000L + it * 3000) }
        store.saveRides(history)
        for (invalid in listOf(json, "{}", json.replace("startTime", "broken"))) {
            assertTrue(runCatching { store.importBackup("ride", invalid) }.isFailure)
            assertEquals(history, store.loadRides())
        }
        assertThrows(IllegalArgumentException::class.java) { HistoryStore.readBackup(ByteArray(5242881).inputStream()) }
    }

    @Test fun failedAtomicWriteLeavesOldHistoryReadable() {
        val directory = temp.newFolder()
        val store = HistoryStore(directory, "1.2.0")
        val previous = ride(1)
        store.saveRides(listOf(previous))
        assertTrue(directory.resolve("rides.json.tmp").mkdir())
        assertTrue(runCatching { store.prependRide(ride(12345)) }.isFailure)
        assertEquals(listOf(previous), store.loadRides())
    }

    @Test fun backfillsLegacySamplesAndPrefersOriginalCountersOnDuplicateImport() {
        val store = HistoryStore(temp.newFolder(), "1.2.1")
        val old = ride(1000).copy(telemetry = listOf(
            RideTelemetryPoint(1000, 10.0, 78.0, 1.0),
            RideTelemetryPoint(2000, 12.0, 78.0, 36.0),
            RideTelemetryPoint(3000, 13.0, 80.0, -18.0),
        ), consumedWh = 0.78)
        store.saveRides(listOf(old))
        val legacy = store.loadRides().single()
        assertNull(legacy.capacity)
        assertTrue(legacy.energy!!.reconstructed)
        assertEquals(0.005, legacy.energy!!.netAh, 1e-12)
        assertEquals(0.4, legacy.energy!!.recoveredWh, 1e-12)
        val start = CapacityReading(70.0, 1000, CapacityStatus.VALID)
        val current = old.copy(energy = RideEnergy(0.0100123456, 0.005, 0.78, 0.4),
            capacity = RideCapacity(start, start.copy(ah = 69.995, receivedAt = 3000),
                CapacityReading(69.99, 183000, CapacityStatus.STALE)))
        val other = HistoryStore(temp.newFolder(), "1.2.1")
        other.savePending(current)
        other.recoverRide()
        repeat(2) { store.importBackup("all", other.exportBackup("all")) }
        assertEquals(current, store.loadRides().single())
        store.saveRides(listOf(old.copy(energyIncomplete = true, energy = null, capacity = RideCapacity(start, start))))
        assertNull(store.loadRides().single().energy)
    }

    @Test fun legacyDoesNotBridgeMissingIntervalsAndLabelsCompressedCurves() {
        val store = HistoryStore(temp.newFolder(), "1.2.1")
        fun point(time: Long) = RideTelemetryPoint(time, 10.0, 78.0, 36.0)
        val sparse = ride(1000).copy(endTime = 8000, telemetry = listOf(point(1000), point(2000), point(8000)))
        val compressed = ride(1000).copy(endTime = 1000 + 11999 * 4000L,
            telemetry = List(12000) { point(1000 + it * 4000L) })
        store.saveRides(listOf(sparse, compressed))
        val (partial, estimate) = store.loadRides()
        assertTrue(partial.energyIncomplete)
        assertEquals(0.01, partial.energy!!.netAh, 1e-12)
        assertTrue(estimate.energy!!.estimated)
        assertFalse(estimate.energyIncomplete)
        assertEquals(11999 * 0.04, estimate.energy!!.netAh, 1e-8)
    }
}
