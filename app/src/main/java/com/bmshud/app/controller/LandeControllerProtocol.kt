package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile

internal class LandeControllerProtocol : ControllerProtocol {
    override val profile = ControllerProfile.LANDE
    override val pollIntervalMs = 280L
    private val pending = ArrayList<Byte>()

    override fun reset() {
        pending.clear()
    }

    override fun nextCommand(): ByteArray = buildReadOnlyMonitorCommand()

    override fun pushNotification(chunk: ByteArray): List<ControllerFrameResult> {
        pending.addAll(chunk.toList()); val output = mutableListOf<ControllerFrameResult>()
        while (pending.size >= 2) {
            val start = pending.indexOfFirst { it.toInt() and 0xff == 0xc0 }; if (start < 0) { pending.clear(); break }
            repeat(start) { pending.removeAt(0) }; if (pending.size < 2) break
            val length = (pending[1].toInt() and 0xff) + 4
            if (length !in 5..260) { pending.removeAt(0); continue }; if (pending.size < length) break
            val frame = ByteArray(length) { pending[it] }
            if (valid(frame)) { output += ControllerFrameResult(frame, parse(frame)); repeat(length) { pending.removeAt(0) } } else pending.removeAt(0)
        }; return output
    }
    private fun valid(frame: ByteArray): Boolean {
        if (frame.size < 5 || frame[0].toInt() and 0xff !in listOf(0xc0, 0xc9) ||
            frame.size != (frame[1].toInt() and 0xff) + 4 || frame.last().toInt() and 0xff != 0x0d
        ) return false
        val expected = frame[frame.lastIndex - 1].toInt() and 0xff
        return xor(frame, 0) == expected || xor(frame, 1) == expected
    }

    private fun parse(b: ByteArray): ControllerMetrics? {
        if (!valid(b) || b.size != 24 || b[0].toInt() and 0xff != 0xc0 || b[2].toInt() and 0xff != 0x0d || b[3].toInt() and 0xff != 0x59 || b[4].toInt() and 0xff != 0x42) return null
        val voltage = b.i16be(5) / 10.0; val current = b.i16be(7) / 10.0; val rpm = b.i16be(14).toDouble()
        val fault = b.u32beLande(10); val controllerState = b[21].toInt() and 0xff
        val bits = (b[20].toInt() and 0xff) ushr 2
        val labels = if (fault == 0x04L && voltage <= 5.0 && controllerState == 7) {
            "欠压"
        } else {
            FAULTS.filterKeys { fault and (1L shl it) != 0L }.values.joinToString("、")
        }
        return ControllerMetrics(busVoltageV=voltage,busCurrentA=current,powerW=voltage*current,motorRpm=rpm,
            controllerTemperatureC=(b[16].toInt() and 0xff)-50.0,externalTemperatureC=(b[17].toInt() and 0xff)-50.0,
            gearText=((b[20].toInt() and 3)+1).toString(),directionText=if(bits and 4!=0)"倒车" else if(rpm==0.0)"停止" else "前进",
            runtimeStateText=STATES.getOrNull(controllerState)?:"状态 $controllerState",remoteControlEnabled=bits and 1!=0,
            parked=bits and 2!=0,sideStandActive=bits and 8!=0,braking=bits and 16!=0,theftProtectionEnabled=bits and 32!=0,
            rawFaultCode=if(fault==0L)"" else "0x${fault.toString(16).uppercase().padStart(8,'0')}",faultText=labels,lastUpdatedAt=System.currentTimeMillis())
    }

    private fun buildReadOnlyMonitorCommand(): ByteArray {
        return ByteArray(24).also { frame ->
            frame[0] = 0xc9.toByte()
            frame[1] = 0x14
            frame[2] = 0x02
            "SHOW".encodeToByteArray().copyInto(frame, 3)
            // Geek Control uses AA for normal monitoring and 55 for remote throttle/control.
            frame[12] = 0xaa.toByte()
            // Keep selector 00 so bytes 5..8 remain bus voltage/current telemetry.
            frame[15] = 0x00
            frame[22] = xor(frame, 0).toByte()
            frame[23] = 0x0d
        }
    }

    private fun xor(frame: ByteArray, start: Int): Int {
        var checksum = 0
        for (index in start until frame.size - 2) checksum = checksum xor (frame[index].toInt() and 0xff)
        return checksum and 0xff
    }

    companion object { private val STATES=listOf("空闲","初始化","启动","运行","停止","刹车","等待","故障"); private val FAULTS=mapOf(1 to "发电",2 to "过流",3 to "欠压",4 to "霍尔",5 to "飞车",6 to "过热",7 to "堵转",8 to "转把",12 to "过压",17 to "编程中",18 to "磁编码器",22 to "MOS 驱动故障",23 to "主接触器故障",24 to "电源驱动故障",25 to "SPI 通讯故障") }
}
private fun ByteArray.u32beLande(o:Int):Long =
    ((this[o].toLong() and 0xff) shl 24) or ((this[o+1].toLong() and 0xff) shl 16) or
        ((this[o+2].toLong() and 0xff) shl 8) or (this[o+3].toLong() and 0xff)
