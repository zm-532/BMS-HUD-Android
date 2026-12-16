package com.bmshud.app.ride

import com.bmshud.app.model.BmsMetrics
import com.bmshud.app.model.CapacityReading
import com.bmshud.app.model.CapacityStatus
import com.bmshud.app.model.LastBatteryCapacity
import kotlin.math.abs

/** 仅原始帧中的字段能刷新各自的时间戳。其他帧合并出的缓存值不能续期。 */
class RideBatterySamples {
    private var voltageAt: Long? = null
    private var currentAt: Long? = null
    private var capacity = CapacityReading()
    private var lastValid: CapacityReading? = null
    private var fullAh: Double? = null
    private var jump = false
    var latest: LastBatteryCapacity? = null
        private set

    fun receive(frame: BmsMetrics, now: Long) {
        frame.voltageV?.let { volts -> voltageAt = now.takeIf { volts.isFinite() && volts > 0 } }
        frame.currentA?.let { amps -> currentAt = now.takeIf { amps.isFinite() } }
        val full = frame.capacityAh ?: frame.nominalCapacityAh
        if (full != null && full.isFinite() && full > 0) fullAh = full
        val ah = frame.remainingAh ?: return
        val limit = fullAh?.let { it * 1.05 } ?: 5000.0
        if (frame.remainingFromSoc) {
            if (capacity.receivedAt == null && ah in 0.0..limit) {
                capacity = CapacityReading(status = CapacityStatus.SOC_ONLY)
                latest = LastBatteryCapacity(ah, now, estimated = true)
            }
            return
        }
        if (ah !in 0.0..limit) {
            capacity = CapacityReading(ah.takeIf(Double::isFinite), now, CapacityStatus.INVALID)
            jump = true
            return
        }
        val previous = lastValid
        var suspicious = false
        if (previous != null) {
            val elapsed = now - requireNotNull(previous.receivedAt)
            // 给量化和延迟更新留 0.5 Ah 余量。仅作异常提示，不改写原始数据。
            val allowance = 0.5 + 1000.0 * elapsed / 3_600_000.0
            suspicious = elapsed >= 0 && abs(ah - requireNotNull(previous.ah)) > allowance
            if (suspicious) jump = true
        }
        capacity = CapacityReading(ah, now, CapacityStatus.VALID)
        lastValid = capacity
        if (!suspicious) latest = LastBatteryCapacity(ah, now, estimated = false)
    }

    fun powerFresh(now: Long): Boolean = fresh(voltageAt, now) && fresh(currentAt, now)

    fun capacityAt(now: Long): CapacityReading = when {
        capacity.receivedAt == null || fresh(capacity.receivedAt, now) -> capacity
        else -> capacity.copy(status = CapacityStatus.STALE)
    }

    fun takeJump(): Boolean = jump.also { jump = false }

    private fun fresh(time: Long?, now: Long) = time != null && now - time in 0..5_000L
}
