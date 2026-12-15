package com.bmshud.app.model

enum class BmsProfile(val key: String, val displayName: String) {
    ANT("ant", "蚂蚁BMS"),
    JK("jk", "极空BMS"),
    DALY("daly", "达锂BMS"),
    YYBMS("yybms", "彦阳BMS"),
    JBD("jbd", "嘉佰达BMS"),
    MTXNY("mtxny", "明唐BMS"),
    LANBAO("lanbao", "蓝宝计量"),
    FENGRUI("fengrui", "峰锐计量"),
    LUXING("luxing", "陆行计量"),
    BAOLIAN("baolian", "保锂安BMS"),
    HUAJIYUAN("huajiyuan", "华集源BMS"),
    TIANNENG("tianneng", "天能BMS");

    companion object {
        fun fromKey(value: String?): BmsProfile = entries.firstOrNull { it.key == value } ?: ANT
    }
}
