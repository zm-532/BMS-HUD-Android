package com.bmshud.app.data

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
}
