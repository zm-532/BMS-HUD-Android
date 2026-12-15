package com.bmshud.app.model

data class DashboardMetricDefinition(
    val key: String,
    val label: String,
    val group: String,
)

val BMS_DASHBOARD_METRICS = listOf(
    DashboardMetricDefinition("batteryVoltage", "电池电压", "bms"),
    DashboardMetricDefinition("batteryCurrent", "电池电流", "bms"),
    DashboardMetricDefinition("batteryPower", "电池功率", "bms"),
    DashboardMetricDefinition("cellDelta", "电芯压差", "bms"),
    DashboardMetricDefinition("batteryTemperature", "电池温度", "bms"),
    DashboardMetricDefinition("balanceTemperature", "均衡温度", "bms"),
    DashboardMetricDefinition("batteryMosTemperature", "MOS温度", "bms"),
    DashboardMetricDefinition("highCell", "最高单体", "bms"),
    DashboardMetricDefinition("lowCell", "最低单体", "bms"),
    DashboardMetricDefinition("averageCell", "平均单体", "bms"),
)

private val CONTROLLER_DASHBOARD_METRICS = listOf(
    DashboardMetricDefinition("controllerVoltage", "母线电压", "controller"),
    DashboardMetricDefinition("controllerCurrent", "母线电流", "controller"),
    DashboardMetricDefinition("controllerPower", "控制器功率", "controller"),
    DashboardMetricDefinition("motorRpm", "电机转速", "controller"),
    DashboardMetricDefinition("controllerTemperature", "控制器温度", "controller"),
    DashboardMetricDefinition("motorTemperature", "电机温度", "controller"),
    DashboardMetricDefinition("phaseCurrent", "相电流", "controller"),
    DashboardMetricDefinition("phaseCurrentPeak", "峰值相电流", "controller"),
    DashboardMetricDefinition("phaseCurrentRms", "RMS 相电流", "controller"),
    DashboardMetricDefinition("phaseCurrentA", "A 相电流", "controller"),
    DashboardMetricDefinition("phaseCurrentC", "C 相电流", "controller"),
    DashboardMetricDefinition("weakeningCurrent", "弱磁电流", "controller"),
    DashboardMetricDefinition("controllerSupplyVoltage", "15V 电源", "controller"),
    DashboardMetricDefinition("throttleVoltage", "油门电压", "controller"),
    DashboardMetricDefinition("throttlePercent", "油门开度", "controller"),
    DashboardMetricDefinition("controllerGear", "当前档位", "controller"),
    DashboardMetricDefinition("controllerDirection", "行驶方向", "controller"),
)

fun availableDashboardMetrics(profile: ControllerProfile): List<DashboardMetricDefinition> {
    if (profile == ControllerProfile.NONE) return BMS_DASHBOARD_METRICS
    val controllerKeys = buildSet {
        addAll(
            listOf(
                "controllerVoltage",
                "controllerCurrent",
                "controllerPower",
                "motorRpm",
                "controllerTemperature",
                "controllerDirection",
            ),
        )
        if (profile != ControllerProfile.LANDE) add("motorTemperature")
        when (profile.phaseMode) {
            ControllerPhaseMode.DUAL -> addAll(listOf("phaseCurrentA", "phaseCurrentC", "phaseCurrentPeak", "phaseCurrentRms"))
            ControllerPhaseMode.PEAK -> add("phaseCurrentPeak")
            ControllerPhaseMode.SINGLE -> add("phaseCurrent")
            ControllerPhaseMode.NONE -> Unit
        }
        if (profile in setOf(ControllerProfile.YANXIN, ControllerProfile.GERUITE)) {
            add("weakeningCurrent")
        }
        if (profile in setOf(ControllerProfile.AUSI, ControllerProfile.YANXIN)) {
            add("controllerSupplyVoltage")
        }
        if (profile in THROTTLE_VOLTAGE_PROFILES) add("throttleVoltage")
        if (profile in THROTTLE_PERCENT_PROFILES) add("throttlePercent")
        if (profile in GEAR_PROFILES) add("controllerGear")
    }
    return BMS_DASHBOARD_METRICS + CONTROLLER_DASHBOARD_METRICS.filter { it.key in controllerKeys }
}

private val THROTTLE_VOLTAGE_PROFILES = setOf(
    ControllerProfile.APT,
    ControllerProfile.AUSI,
    ControllerProfile.YUANQU,
    ControllerProfile.DUNEN,
    ControllerProfile.ZHIKE,
    ControllerProfile.LINGBO,
    ControllerProfile.LANSHI,
    ControllerProfile.YANXIN,
    ControllerProfile.GERUITE,
    ControllerProfile.METIS,
)

private val THROTTLE_PERCENT_PROFILES = setOf(
    ControllerProfile.DATAI,
    ControllerProfile.SUNIU,
)

private val GEAR_PROFILES = setOf(
    ControllerProfile.APT,
    ControllerProfile.AUSI,
    ControllerProfile.YUANQU,
    ControllerProfile.DUNEN,
    ControllerProfile.ZHIKE,
    ControllerProfile.LINGBO,
    ControllerProfile.LANDE,
    ControllerProfile.DATAI,
    ControllerProfile.YANXIN,
    ControllerProfile.SUNIU,
    ControllerProfile.XIAOHAO,
    ControllerProfile.GERUITE,
    ControllerProfile.METIS,
)
