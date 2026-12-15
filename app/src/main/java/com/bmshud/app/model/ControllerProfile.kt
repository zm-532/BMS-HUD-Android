package com.bmshud.app.model

enum class ControllerPhaseMode {
    NONE,
    SINGLE,
    PEAK,
    DUAL,
}

enum class ControllerProfile(
    val key: String,
    val displayName: String,
    val phaseMode: ControllerPhaseMode,
    val directSpeed: Boolean = false,
    val defaultNamePrefix: String = "",
) {
    NONE("", "未选择", ControllerPhaseMode.NONE),
    APT("apt", "APT 控制器", ControllerPhaseMode.PEAK),
    AUSI("ausi", "AUSI 玉铖", ControllerPhaseMode.SINGLE),
    YUANQU("yuanqu", "远驱控制器", ControllerPhaseMode.DUAL),
    DUNEN("dunen", "顿恩控制器", ControllerPhaseMode.SINGLE),
    ZHIKE("zhike", "智科控制器", ControllerPhaseMode.NONE),
    LINGBO("lingbo", "凌博控制器", ControllerPhaseMode.SINGLE),
    LANDE("lande", "蓝德控制器", ControllerPhaseMode.NONE),
    LANSHI("lanshi", "蓝石控制器", ControllerPhaseMode.SINGLE, directSpeed = true),
    DATAI("datai", "大泰控制器", ControllerPhaseMode.SINGLE, directSpeed = true),
    YANXIN("yanxin", "雁鑫控制器", ControllerPhaseMode.SINGLE),
    SUNIU("suniu", "速牛控制器", ControllerPhaseMode.SINGLE),
    XIAOHAO("xiaohao", "小号控制器", ControllerPhaseMode.NONE),
    METIS("metis", "美蒂斯控制器", ControllerPhaseMode.SINGLE, defaultNamePrefix = "MDS"),
    GERUITE("geruite", "格锐特调", ControllerPhaseMode.SINGLE, defaultNamePrefix = "B&Q"),
    JINGHUI("jinghui", "晶汇控制器", ControllerPhaseMode.SINGLE, defaultNamePrefix = "LDJN"),
    ;

    companion object {
        fun fromKey(value: String?): ControllerProfile {
            val normalized = when (value) {
                "apt-legacy", "apt-a8", "apt-ausi" -> "apt"
                "lande-geek" -> "lande"
                "gret" -> "geruite"
                else -> value.orEmpty()
            }
            return entries.firstOrNull { it.key == normalized } ?: NONE
        }
    }
}
