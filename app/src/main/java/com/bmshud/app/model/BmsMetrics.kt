package com.bmshud.app.model

import kotlin.math.roundToInt

data class BmsMetrics(
    val voltageV: Double? = null,
    val currentA: Double? = null,
    val powerW: Double? = null,
    val soc: Double? = null,
    val remainingAh: Double? = null,
    val capacityAh: Double? = null,
    val nominalCapacityAh: Double? = null,
    val deltaV: Double? = null,
    val highCellV: Double? = null,
    val lowCellV: Double? = null,
    val averageCellV: Double? = null,
    val temperatureC: Double? = null,
    val balanceTemperatureC: Double? = null,
    val speedKmh: Double? = null,
    val cells: List<Double> = emptyList(),
    val alarms: List<String> = emptyList(),
    val sensorTemperaturesC: List<Double> = emptyList(),
    val mosTemperatureC: Double? = null,
    val soh: Double? = null,
    val chargeMosState: Boolean? = null,
    val dischargeMosState: Boolean? = null,
    val balanceState: Boolean? = null,
    val totalWh: Double? = null,
    val totalCycleCapacityAh: Double? = null,
    val runtimeSeconds: Long? = null,
    val seriesCount: Int? = null,
    val cycleCount: Int? = null,
    val batteryType: Int? = null,
    val remainingMileageKm: Double? = null,
    val remainingFromSoc: Boolean = false,
)

fun BmsMetrics.merge(incoming: BmsMetrics): BmsMetrics {
    val mergedCells = incoming.cells.ifEmpty { cells }
    val validCells = mergedCells.filter { it.isFinite() && it > 0.0 }
    val derivedHigh = validCells.maxOrNull()
    val derivedLow = validCells.minOrNull()
    val derivedAverage = validCells.takeIf { it.isNotEmpty() }?.average()
    val mergedVoltage = incoming.voltageV ?: voltageV
    val mergedCurrent = incoming.currentA ?: currentA
    val derivedPower = if (mergedVoltage != null && mergedCurrent != null) {
        (mergedVoltage * mergedCurrent).roundToInt().toDouble()
    } else {
        incoming.powerW ?: powerW
    }

    return BmsMetrics(
        voltageV = mergedVoltage,
        currentA = mergedCurrent,
        powerW = derivedPower,
        soc = incoming.soc ?: soc,
        remainingAh = incoming.remainingAh ?: remainingAh,
        remainingFromSoc = if (incoming.remainingAh != null) incoming.remainingFromSoc else remainingFromSoc,
        capacityAh = incoming.capacityAh ?: capacityAh,
        nominalCapacityAh = incoming.nominalCapacityAh ?: nominalCapacityAh,
        deltaV = if (derivedHigh != null && derivedLow != null) derivedHigh - derivedLow else incoming.deltaV ?: deltaV,
        highCellV = derivedHigh ?: incoming.highCellV ?: highCellV,
        lowCellV = derivedLow ?: incoming.lowCellV ?: lowCellV,
        averageCellV = derivedAverage ?: incoming.averageCellV ?: averageCellV,
        temperatureC = incoming.temperatureC ?: temperatureC,
        balanceTemperatureC = incoming.balanceTemperatureC ?: balanceTemperatureC,
        speedKmh = incoming.speedKmh ?: speedKmh,
        cells = mergedCells,
        alarms = incoming.alarms.ifEmpty { alarms },
        sensorTemperaturesC = incoming.sensorTemperaturesC.ifEmpty { sensorTemperaturesC },
        mosTemperatureC = incoming.mosTemperatureC ?: mosTemperatureC,
        soh = incoming.soh ?: soh,
        chargeMosState = incoming.chargeMosState ?: chargeMosState,
        dischargeMosState = incoming.dischargeMosState ?: dischargeMosState,
        balanceState = incoming.balanceState ?: balanceState,
        totalWh = incoming.totalWh ?: totalWh,
        totalCycleCapacityAh = incoming.totalCycleCapacityAh ?: totalCycleCapacityAh,
        runtimeSeconds = incoming.runtimeSeconds ?: runtimeSeconds,
        seriesCount = incoming.seriesCount ?: seriesCount,
        cycleCount = incoming.cycleCount ?: cycleCount,
        batteryType = incoming.batteryType ?: batteryType,
        remainingMileageKm = incoming.remainingMileageKm ?: remainingMileageKm,
    )
}
