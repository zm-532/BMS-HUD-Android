package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile

internal class DunenControllerProtocol : ControllerProtocol {
    override val profile = ControllerProfile.DUNEN
    override val pollIntervalMs = 250L
    private val pending = ArrayList<Byte>()
    override fun reset() = pending.clear()
    override fun nextCommand() = withCrc(byteArrayOf(1, 3, 3, 0xfe.toByte(), 0, 0x1c))

    override fun pushNotification(chunk: ByteArray): List<ControllerFrameResult> {
        pending.addAll(chunk.toList()); val output = mutableListOf<ControllerFrameResult>()
        while (pending.size >= 5) {
            val function = pending[1].toInt() and 0xff
            val length = when { function and 0x80 != 0 -> 5; function == 3 -> (pending[2].toInt() and 0xff) + 5; function == 0x10 -> 8; else -> -1 }
            if (length !in 5..260) { pending.removeAt(0); continue }
            if (pending.size < length) break
            val frame = ByteArray(length) { pending[it] }
            if (crc(frame) == 0) { output += ControllerFrameResult(frame, parse(frame)); repeat(length) { pending.removeAt(0) } }
            else pending.removeAt(0)
        }
        return output
    }

    private fun parse(frame: ByteArray): ControllerMetrics? {
        if (frame.size != 61 || frame[1].toInt() and 0xff != 3 || frame[2].toInt() and 0xff != 56) return null
        val data = frame.copyOfRange(3, 59)
        val slots = LongArray(14) { index ->
            val offset = index * 4
            val low = ((data[offset].toInt() and 0xff) shl 8) or (data[offset + 1].toInt() and 0xff)
            val high = ((data[offset + 2].toInt() and 0xff) shl 8) or (data[offset + 3].toInt() and 0xff)
            ((high.toLong() shl 16) or low.toLong()) and 0xffffffffL
        }
        fun high(index: Int) = (slots[index].toInt() shr 16).toShort().toInt()
        val rpm = high(0).toDouble(); val status = (slots[2] and 0xffff).toInt()
        val voltage = high(2).toDouble(); val current = high(9).toDouble()
        val warning = (if (slots[13] > 0) slots[13] else slots[12]).toInt()
        val gear = when (status and 7) { 0 -> "P 档"; 2 -> "D 档"; 4 -> "R 档"; else -> "未知 ${status and 7}" }
        val reversing = gear == "R 档" || status and 0x100 != 0 || rpm < 0
        val braking = status and 0x40 != 0; val parked = gear == "P 档" || status and 0x80 != 0
        val speedMode = when (status ushr 3 and 0x03) { 0 -> "低速"; 1 -> "中速"; 2 -> "高速"; else -> "未知" }
        return ControllerMetrics(
            motorRpm=rpm,busVoltageV=voltage,busCurrentA=current,powerW=voltage*current,
            phaseCurrentSingleA=high(3).toDouble(),mosTemperatureC=high(4).toDouble(),motorTemperatureC=high(5).toDouble(),
            throttleVoltageV=(slots[3].toInt()and 0xff)/256.0*5,gearText=gear,speedModeText=speedMode,
            directionText=if(reversing)"倒车" else if(rpm==0.0)"停止" else "前进",
            runtimeStateText=if(status and 0x8000!=0)"充电" else if(parked)"驻车" else if(braking)"制动" else if(rpm==0.0)"待机" else "运行",
            braking=braking,parked=parked,cruiseEnabled=status and 0x800!=0,theftProtectionEnabled=status and 0x1000!=0,
            seatBucketActive=status and 0x2000!=0,sideStandActive=status and 0x4000!=0,charging=status and 0x8000!=0,
            rawFaultCode=if(warning==0)"" else warning.toString(),faultText=warningName(warning),lastUpdatedAt=System.currentTimeMillis(),
        )
    }

    private fun warningName(code: Int) = WARNINGS[code] ?: if (code == 0) "" else "未知告警 $code"
    private fun withCrc(body: ByteArray): ByteArray { val value=crc(body);return body+byteArrayOf(value.toByte(),(value ushr 8).toByte()) }
    private fun crc(bytes: ByteArray): Int { var value=0xffff;bytes.forEach{byte->value=value xor(byte.toInt()and 0xff);repeat(8){value=if(value and 1!=0)(value ushr 1)xor 0xa001 else value ushr 1}};return value and 0xffff }
    companion object { private val WARNINGS=mapOf(1 to "过流",2 to "超速",3 to "过压",4 to "钥匙电欠压",5 to "MOS 驱动电压异常",6 to "5V 电压异常",7 to "角度信号断线",8 to "电机类故障",9 to "电流闭环失败",10 to "欠压",11 to "控制器温度高",12 to "电机过温",13 to "电流传感器异常",14 to "角度干扰",15 to "转把超限",16 to "转把未复位",17 to "电机堵转",18 to "BMS 故障",19 to "BMS 通讯断",21 to "刹车信号异常",23 to "用户参数异常",24 to "厂家参数异常",31 to "未做自学习",33 to "学习失败",98 to "程序校验失败",99 to "型号校验失败") }
}
