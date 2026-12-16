package com.bmshud.app.ride

/** Uses elapsedRealtime so that wall clock corrections cannot extend the search window. */
class ParkingDetector {
    private var stationarySince: Long? = null

    fun wake() {
        stationarySince = null
    }

    fun shouldSleep(now: Long, moving: Boolean, riding: Boolean): Boolean {
        if (moving) {
            wake()
            return false
        }
        val start = stationarySince ?: now.also { stationarySince = it }
        return !riding && now - start >= 600_000L
    }
}
