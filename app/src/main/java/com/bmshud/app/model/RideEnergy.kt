package com.bmshud.app.model

import kotlin.math.abs

/** 只累计有效的采样区间。没有一个有效区间时，整组统计为空。 */
data class RideEnergy(
    val dischargedAh: Double = 0.0,
    val recoveredAh: Double = 0.0,
    val dischargedWh: Double = 0.0,
    val recoveredWh: Double = 0.0,
    val reconstructed: Boolean = false,
    val estimated: Boolean = false,
) {
    val netAh get() = dischargedAh - recoveredAh
    val netWh get() = dischargedWh - recoveredWh
    val recoveryPercent get() = dischargedWh.takeIf { it > 0 }?.let { 100 * recoveredWh / it }

    fun integrate(volts: Double, amps: Double, hours: Double): RideEnergy {
        val ah = abs(amps) * hours
        val wh = volts * ah
        return if (amps >= 0) copy(dischargedAh = dischargedAh + ah, dischargedWh = dischargedWh + wh)
        else copy(recoveredAh = recoveredAh + ah, recoveredWh = recoveredWh + wh)
    }
}

enum class CapacityStatus { VALID, MISSING, STALE, INVALID, SOC_ONLY }

data class CapacityReading(
    val ah: Double? = null,
    val receivedAt: Long? = null,
    val status: CapacityStatus = CapacityStatus.MISSING,
) {
    val validAh get() = ah?.takeIf { status == CapacityStatus.VALID && it.isFinite() && it >= 0 }
}

data class RideCapacity(
    val start: CapacityReading,
    val end: CapacityReading,
    val confirmation: CapacityReading? = null,
    val suspectedJump: Boolean = false,
    val batteryChanged: Boolean = false,
) {
    val netAh: Double? get() {
        if (batteryChanged) return null
        val initial = start.validAh ?: return null
        return initial - (end.validAh ?: return null)
    }
}

data class CapacityDeviation(val absoluteAh: Double, val relativePercent: Double?)

fun RideRecord.capacityDeviation(): CapacityDeviation? {
    val integration = energy ?: return null
    val bms = capacity ?: return null
    if (energyIncomplete || integration.estimated || bms.suspectedJump) return null
    val difference = abs(integration.netAh - (bms.netAh ?: return null))
    // 以积分净消耗的绝对值为分母。显示精度以下的净消耗不计算百分比。
    val denominator = abs(integration.netAh).takeIf { it >= 0.0005 }
    return CapacityDeviation(difference, denominator?.let { 100 * difference / it })
}
