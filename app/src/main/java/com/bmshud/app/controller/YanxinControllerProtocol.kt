package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile
import kotlin.math.abs

internal class YanxinControllerProtocol(password: String = "") : ControllerProtocol {
    override val profile = ControllerProfile.YANXIN
    override val pollIntervalMs = 1_000L
    private val pending = ArrayList<Byte>(); private val message = ArrayList<Byte>()
    private var expected = 0; private var ready = false; private var heartbeat = 0
    private var handshakeIndex = 0; private var waitTicks = 0
    private val passwordBytes = password.filter { it.code in 0x20..0x7e }.take(4)
        .map(Char::code).map(Int::toByte).toMutableList()
        .apply { while (size < 4) add(0) }
        .toByteArray()

    override fun reset() { pending.clear(); message.clear(); expected=0; ready=false; heartbeat=0; handshakeIndex=0; waitTicks=0 }
    override fun initialCommands() = listOf(handshake())
    override fun nextCommand(): ByteArray? {
        if (ready) return heartbeat().also { heartbeat = (heartbeat + 1) and 0xff }
        waitTicks += 1
        if (waitTicks < 4) return null
        waitTicks = 0; handshakeIndex = (handshakeIndex + 1) % ATTEMPTS.size
        return handshake()
    }

    override fun pushNotification(chunk: ByteArray): List<ControllerFrameResult> {
        pending.addAll(chunk.toList()); val output = mutableListOf<ControllerFrameResult>()
        while (pending.isNotEmpty()) {
            while (pending.isNotEmpty() && pending[0].toInt() and 0xff != 0xaa) pending.removeAt(0)
            if (pending.size < 2) break
            val length = (pending[1].toInt() and 0xff) + 2
            if (length < 7) { pending.removeAt(0); continue }
            if (pending.size < length) break
            val frame = ByteArray(length) { pending[it] }
            if (valid(frame)) { output += ControllerFrameResult(frame, consume(frame)); repeat(length) { pending.removeAt(0) } }
            else pending.removeAt(0)
        }
        return output
    }

    private fun consume(frame: ByteArray): ControllerMetrics? {
        val sequence = frame[2].toInt() and 0xff
        if (sequence == 0) { message.clear(); expected = 0 }
        if (sequence != expected) { message.clear(); expected = 0; return null }
        message.addAll(frame.copyOfRange(4, frame.size - 2).toList()); expected = (expected + 1) and 0xff
        if (frame[3].toInt() and 2 != 0) return null
        val payload = message.toByteArray(); message.clear(); expected = 0
        if (payload.size < 2 || payload[0].toInt() and 0xff != 1) return null
        val command = payload[1].toInt() and 0xff
        if (command == 0x0f || command == 0x1f) { ready = true; return null }
        if (command != 1 || payload.size < 40) return null
        ready = true
        val fault = payload.u32leYanxin(4); val run = payload.u32leYanxin(24); val io = payload.u32leYanxin(28)
        val validCurrent = io ushr 22 and 1L != 0L
        val decodedCurrent = payload.u16le(10) / 10.0 - 1500
        val decodedPhase = payload.u16le(14) / 10.0 - 3000
        val decodedWeakening = payload.u16le(16) / 10.0 - 3000
        val current = decodedCurrent.takeIf { validCurrent }
        val phase = decodedPhase.takeIf { validCurrent }
        val weakening = decodedWeakening.takeIf { validCurrent }
        val rpm = payload.u16le(12) - 20000; val word1 = run.toInt() and 0xffff; val word2 = (run ushr 16).toInt()
        val gear = word1 and 0x0f; val braking = word1 and 0x80 != 0 || word2 and 0x8000 != 0; val charging = word2 and 4 != 0
        val faultText = FAULTS.filterIndexed { bit, _ -> fault ushr bit and 1L != 0L }.joinToString("、")
        val voltage = payload.u16le(8) / 10.0
        return ControllerMetrics(
            busVoltageV=voltage,busCurrentA=current,powerW=current?.let { voltage*it },motorRpm=rpm.toDouble(),phaseCurrentSingleA=phase,
            weakeningCurrentA=weakening,fieldWeakening=weakening?.let { abs(it)>0.05 },
            currentDataValid=validCurrent,decodedBusCurrentA=decodedCurrent,decodedPhaseCurrentA=decodedPhase,
            decodedWeakeningCurrentA=decodedWeakening,mosTemperatureC=payload.u16le(18)/10.0-60,
            motorTemperatureC=payload.u16le(20)/10.0-60,throttleVoltageV=payload.u16le(22)/100.0,
            controllerSupplyVoltageV=payload.i16le(36)/100.0,
            gearText=if(gear in 2..6) "$gear 档" else SPECIAL_GEARS[gear] ?: "未知",
            directionText=if(rpm>0)"前进" else if(rpm<0)"倒车" else "停止",
            runtimeStateText=when{word1 and 0x10!=0->"关机";charging->"充电";braking->"制动";rpm==0->"待机";else->"运行"},
            motorEnabled=word1 and 0x10==0,braking=braking,tcsEnabled=word2 and 8!=0,selfLearning=gear==10,
            theftProtectionEnabled=gear==9,sideStandActive=word2 and 2!=0,seatOccupied=word2 and 0x4000==0,
            speedLimited=word2 and 0x20!=0,cruiseEnabled=word2 and 0x400!=0,charging=charging,
            powerRecoveryActive=word2 and 1!=0,hdcEnabled=word2 and 0x10!=0,
            rawFaultCode=if(fault==0L)"" else "0x${fault.toString(16).uppercase().padStart(8,'0')}",
            faultText=faultText,lastUpdatedAt=System.currentTimeMillis(),
        )
    }

    private fun valid(frame: ByteArray): Boolean = frame.size >= 7 && frame[0].toInt() and 0xff == 0xaa &&
        frame.size == (frame[1].toInt() and 0xff) + 2 && frame.u16le(frame.size - 2) == crc(frame, 1, frame.size - 2)
    private fun handshake(): ByteArray { val (customer, command) = ATTEMPTS[handshakeIndex]; return outer(byteArrayOf(1,command.toByte()) + passwordBytes + byteArrayOf((customer ushr 8).toByte(),customer.toByte())) }
    private fun heartbeat(): ByteArray = outer(byteArrayOf(1,1,((heartbeat+1)and 0xff).toByte(),heartbeat.toByte(),0,0,0,0))
    private fun outer(payload: ByteArray): ByteArray { val frame=ByteArray(payload.size+6);frame[0]=0xaa.toByte();frame[1]=(payload.size+4).toByte();frame[3]=0x31;payload.copyInto(frame,4);val c=crc(frame,1,frame.size-2);frame[frame.lastIndex-1]=c.toByte();frame[frame.lastIndex]=(c ushr 8).toByte();return frame }
    private fun crc(bytes:ByteArray,start:Int,end:Int):Int{var value=0xffff;for(i in start until end){value=value xor(bytes[i].toInt()and 0xff);repeat(8){value=if(value and 1!=0)(value ushr 1)xor 0xa001 else value ushr 1}};return value and 0xffff}
    companion object {
        private val ATTEMPTS=listOf(0 to 0x1f,0 to 0x0f,1 to 0x1f,1 to 0x0f,2 to 0x1f,2 to 0x0f,3 to 0x1f,3 to 0x0f,4 to 0x1f,4 to 0x0f)
        private val SPECIAL_GEARS=mapOf(1 to "推车",7 to "应急",8 to "HHC",9 to "防盗",10 to "学习中",11 to "校准",12 to "诊断")
        private val FAULTS=listOf("软件","超时","防飞车","过压","欠压","母线基准","母线过流","V相基准","W相基准","缺相","相线短路","相线过流","刹车","MOS温感","MOS过温","HALL故障","电机温感","电机过温","油门","堵转","5V异常","15V异常","MOS异常","学习故障","角度故障","风扇故障","故障#27","故障#28","故障#29","故障#30","故障#31","故障#32")
    }
}

private fun ByteArray.u32leYanxin(offset:Int):Long=(u16le(offset).toLong() or (u16le(offset+2).toLong() shl 16)) and 0xffffffffL
