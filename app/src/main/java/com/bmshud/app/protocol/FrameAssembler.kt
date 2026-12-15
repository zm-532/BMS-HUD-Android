package com.bmshud.app.protocol

import com.bmshud.app.model.BmsProfile

internal class FrameAssembler {
    private var antQuery = byteArrayOf()
    private var antLegacy = byteArrayOf()
    private var jk = byteArrayOf()
    private var daly = byteArrayOf()
    private var jbd = byteArrayOf()
    private var yybms = byteArrayOf()
    private var mtxny = byteArrayOf()
    private var lanbao = byteArrayOf()
    private var fengrui = byteArrayOf()
    private var luxing = byteArrayOf()

    fun reset() {
        antQuery = byteArrayOf()
        antLegacy = byteArrayOf()
        jk = byteArrayOf()
        daly = byteArrayOf()
        jbd = byteArrayOf()
        yybms = byteArrayOf()
        mtxny = byteArrayOf()
        lanbao = byteArrayOf(); fengrui = byteArrayOf(); luxing = byteArrayOf()
    }

    fun push(chunk: ByteArray, profile: BmsProfile): List<ByteArray> = when (profile) {
        BmsProfile.ANT -> pushAnt(chunk)
        BmsProfile.JK -> pushJk(chunk)
        BmsProfile.DALY -> pushDaly(chunk)
        BmsProfile.JBD -> pushJbd(chunk)
        BmsProfile.YYBMS -> pushYybms(chunk)
        BmsProfile.MTXNY -> pushMtxny(chunk)
        BmsProfile.LANBAO -> pushLanbao(chunk)
        BmsProfile.FENGRUI -> pushFengrui(chunk)
        BmsProfile.LUXING -> pushLuxing(chunk)
        BmsProfile.BAOLIAN, BmsProfile.HUAJIYUAN, BmsProfile.TIANNENG -> emptyList()
    }

    private fun pushFengrui(chunk: ByteArray): List<ByteArray> {
        fengrui += chunk
        val size = 3 + 74 + 2
        val frames = mutableListOf<ByteArray>()
        while (fengrui.size >= size) {
            val start = fengrui.indexOfSequence(byteArrayOf(0x55, 0x03))
            if (start < 0) { fengrui = fengrui.takeLast(1).toByteArray(); break }
            if (start > 0) fengrui = fengrui.copyOfRange(start, fengrui.size)
            if (fengrui.size < size) break
            val candidate = fengrui.copyOfRange(0, size)
            if (FengruiProtocol.parse(candidate) != null) { frames += candidate; fengrui = fengrui.copyOfRange(size, fengrui.size) }
            else fengrui = fengrui.drop(1).toByteArray()
        }
        return frames
    }

    private fun pushLuxing(chunk: ByteArray): List<ByteArray> {
        luxing += chunk; val frames = mutableListOf<ByteArray>()
        while (luxing.size >= 3) {
            val start = luxing.indexOfSequence(byteArrayOf(1, 3)); if (start < 0) { luxing = luxing.takeLast(1).toByteArray(); break }
            if (start > 0) luxing = luxing.copyOfRange(start, luxing.size)
            val size = 3 + luxing.u8(2) + 2
            if (size !in 5..128) { luxing = luxing.drop(1).toByteArray(); continue }
            if (luxing.size < size) break
            val candidate = luxing.copyOfRange(0, size)
            if (LuxingProtocol.parse(candidate) != null) { frames += candidate; luxing = luxing.copyOfRange(size, luxing.size) } else luxing = luxing.drop(1).toByteArray()
        }
        return frames
    }

    private fun pushLanbao(chunk: ByteArray): List<ByteArray> {
        lanbao += chunk; val frames = mutableListOf<ByteArray>()
        while (lanbao.size >= 7) {
            val start = lanbao.indexOfSequence(byteArrayOf(0xfa.toByte(), 0x50)); if (start < 0) { lanbao = lanbao.takeLast(1).toByteArray(); break }
            if (start > 0) lanbao = lanbao.copyOfRange(start, lanbao.size)
            val payload = lanbao.readU16BE(5); val size = 7 + payload + 3
            if (payload <= 0 || size > 600) { lanbao = lanbao.drop(1).toByteArray(); continue }
            if (lanbao.size < size) break
            val candidate = lanbao.copyOfRange(0, size)
            if (LanbaoProtocol.parse(candidate) != null) { frames += candidate; lanbao = lanbao.copyOfRange(size, lanbao.size) } else lanbao = lanbao.drop(1).toByteArray()
        }
        return frames
    }

    private fun pushAnt(chunk: ByteArray): List<ByteArray> {
        val frames = mutableListOf<ByteArray>()
        antQuery += chunk
        antLegacy += chunk
        while (antQuery.size >= 2) {
            val headerIndex = findAntQueryHeader(antQuery)
            if (headerIndex < 0) {
                antQuery = antQuery.takeLast(1).toByteArray()
                break
            }
            if (headerIndex > 0) antQuery = antQuery.copyOfRange(headerIndex, antQuery.size)
            if (antQuery.size < 6) break
            val expected = AntProtocol.getQueryExpectedLength(antQuery)
            if (expected !in 10..AntProtocol.QUERY_FRAME_MAX_LENGTH) {
                antQuery = antQuery.drop(1).toByteArray()
                continue
            }
            if (antQuery.size < expected) {
                val recovery = findCompleteAntQueryStart(antQuery, 1)
                if (recovery > 0) {
                    antQuery = antQuery.copyOfRange(recovery, antQuery.size)
                    continue
                }
                break
            }
            val candidate = antQuery.copyOfRange(0, expected)
            if (AntProtocol.hasValidQueryChecksum(candidate)) {
                frames += candidate
                antQuery = antQuery.copyOfRange(expected, antQuery.size)
            } else {
                antQuery = antQuery.drop(1).toByteArray()
            }
        }

        val legacyHeader = byteArrayOf(0xaa.toByte(), 0x55)
        while (antLegacy.size >= legacyHeader.size) {
            val headerIndex = antLegacy.indexOfSequence(legacyHeader)
            if (headerIndex < 0) {
                antLegacy = antLegacy.takeLast(legacyHeader.size - 1).toByteArray()
                break
            }
            if (headerIndex > 0) antLegacy = antLegacy.copyOfRange(headerIndex, antLegacy.size)
            if (antLegacy.size < AntProtocol.LEGACY_FRAME_SIZE) break
            val candidate = antLegacy.copyOfRange(0, AntProtocol.LEGACY_FRAME_SIZE)
            if (AntProtocol.hasValidLegacyChecksum(candidate)) {
                frames += candidate
                antLegacy = antLegacy.copyOfRange(AntProtocol.LEGACY_FRAME_SIZE, antLegacy.size)
            } else {
                antLegacy = antLegacy.drop(1).toByteArray()
            }
        }
        return frames
    }

    private fun findAntQueryHeader(bytes: ByteArray, startIndex: Int = 0): Int {
        for (index in startIndex.coerceAtLeast(0) until bytes.size - 1) {
            if (bytes.u8(index) == 0x7e && bytes.u8(index + 1) in listOf(0xa1, 0xc1)) return index
        }
        return -1
    }

    private fun findCompleteAntQueryStart(bytes: ByteArray, startIndex: Int): Int {
        var index = findAntQueryHeader(bytes, startIndex)
        while (index >= 0) {
            val candidate = bytes.copyOfRange(index, bytes.size)
            val expected = AntProtocol.getQueryExpectedLength(candidate)
            if (expected >= 10 && expected <= candidate.size &&
                AntProtocol.hasValidQueryChecksum(candidate.copyOfRange(0, expected))
            ) return index
            index = findAntQueryHeader(bytes, index + 1)
        }
        return -1
    }

    private fun pushJk(chunk: ByteArray): List<ByteArray> {
        val frames = mutableListOf<ByteArray>()
        jk += chunk
        while (jk.size >= JkProtocol.HEADER.size) {
            val headerIndex = jk.indexOfSequence(JkProtocol.HEADER)
            if (headerIndex < 0) {
                jk = jk.takeLast(JkProtocol.HEADER.size - 1).toByteArray()
                break
            }
            if (headerIndex > 0) jk = jk.copyOfRange(headerIndex, jk.size)
            if (jk.size < JkProtocol.RESPONSE_SIZE) break
            val nested = jk.indexOfSequence(JkProtocol.HEADER, 1)
            if (nested in 1 until JkProtocol.RESPONSE_SIZE && JkProtocol.isKnownCommand(jk.u8(nested + 4))) {
                jk = jk.copyOfRange(nested, jk.size)
                continue
            }
            val candidate = jk.copyOfRange(0, JkProtocol.RESPONSE_SIZE)
            if (JkProtocol.isKnownCommand(candidate.u8(4))) {
                frames += candidate
                jk = jk.copyOfRange(JkProtocol.RESPONSE_SIZE, jk.size)
            } else {
                jk = jk.drop(1).toByteArray()
            }
        }
        if (jk.size > JkProtocol.FRAME_MAX_LENGTH) jk = jk.takeLast(JkProtocol.HEADER.size - 1).toByteArray()
        return frames
    }

    private fun pushDaly(chunk: ByteArray): List<ByteArray> {
        val frames = mutableListOf<ByteArray>()
        daly += chunk
        while (daly.isNotEmpty()) {
            val start = findDalyStart(daly)
            if (start < 0) {
                daly = daly.takeLast(1).toByteArray()
                break
            }
            if (start > 0) daly = daly.copyOfRange(start, daly.size)
            val expected = DalyProtocol.expectedLength(daly)
            if (expected == 0) break
            if (expected !in 5..DalyProtocol.FRAME_MAX_LENGTH) {
                daly = daly.drop(1).toByteArray()
                continue
            }
            if (daly.size < expected) {
                val recovery = findCompleteDalyStart(daly, 1)
                if (recovery > 0) {
                    daly = daly.copyOfRange(recovery, daly.size)
                    continue
                }
                break
            }
            val candidate = daly.copyOfRange(0, expected)
            if (DalyProtocol.hasValidChecksum(candidate)) {
                frames += candidate
                daly = daly.copyOfRange(expected, daly.size)
            } else {
                daly = daly.drop(1).toByteArray()
            }
        }
        if (daly.size > DalyProtocol.FRAME_MAX_LENGTH) daly = daly.takeLast(2).toByteArray()
        return frames
    }

    private fun findDalyStart(bytes: ByteArray, startIndex: Int = 0): Int {
        for (index in startIndex.coerceAtLeast(0) until bytes.size) {
            val first = bytes.u8(index)
            if (first == 0xa5) return index
            if (first !in listOf(0xd2, 0x51, 0x81)) continue
            if (index + 1 >= bytes.size || bytes.u8(index + 1) in listOf(0x03, 0x06, 0x10)) return index
        }
        return -1
    }

    private fun findCompleteDalyStart(bytes: ByteArray, startIndex: Int): Int {
        var index = findDalyStart(bytes, startIndex)
        while (index >= 0) {
            val candidate = bytes.copyOfRange(index, bytes.size)
            val expected = DalyProtocol.expectedLength(candidate)
            if (expected > 0 && expected <= candidate.size &&
                DalyProtocol.hasValidChecksum(candidate.copyOfRange(0, expected))
            ) return index
            index = findDalyStart(bytes, index + 1)
        }
        return -1
    }

    private fun pushJbd(chunk: ByteArray): List<ByteArray> {
        val frames = mutableListOf<ByteArray>()
        jbd += chunk
        while (jbd.isNotEmpty()) {
            val start = findJbdStart(jbd)
            if (start < 0) {
                jbd = jbd.takeLast(1).toByteArray()
                break
            }
            if (start > 0) jbd = jbd.copyOfRange(start, jbd.size)
            if (jbd.size < 4) break
            val expected = JbdProtocol.streamExpectedLength(jbd)
            val minimum = if (jbd.u8(0) == 0xff) 5 else 7
            if (expected !in minimum..JbdProtocol.FRAME_MAX_LENGTH) {
                jbd = jbd.drop(1).toByteArray()
                continue
            }
            if (jbd.size < expected) {
                val recovery = findCompleteJbdStart(jbd, 1)
                if (recovery > 0) {
                    jbd = jbd.copyOfRange(recovery, jbd.size)
                    continue
                }
                break
            }
            val candidate = jbd.copyOfRange(0, expected)
            if (JbdProtocol.hasValidStreamChecksum(candidate)) {
                frames += candidate
                jbd = jbd.copyOfRange(expected, jbd.size)
            } else {
                jbd = jbd.drop(1).toByteArray()
            }
        }
        if (jbd.size > JbdProtocol.FRAME_MAX_LENGTH) jbd = jbd.takeLast(3).toByteArray()
        return frames
    }

    private fun findJbdStart(bytes: ByteArray, startIndex: Int = 0): Int {
        for (index in startIndex.coerceAtLeast(0) until bytes.size) {
            if (bytes.u8(index) == 0xff && (index + 1 >= bytes.size || bytes.u8(index + 1) == 0xaa)) return index
            if (bytes.u8(index) != 0xdd) continue
            val commandValid = index + 1 >= bytes.size || bytes.u8(index + 1) in listOf(0x03, 0x04)
            val statusValid = index + 2 >= bytes.size || bytes.u8(index + 2) in listOf(0x00, 0x80)
            if (commandValid && statusValid) return index
        }
        return -1
    }

    private fun findCompleteJbdStart(bytes: ByteArray, startIndex: Int): Int {
        var index = findJbdStart(bytes, startIndex)
        while (index >= 0) {
            val candidate = bytes.copyOfRange(index, bytes.size)
            val expected = JbdProtocol.streamExpectedLength(candidate)
            val minimum = if (candidate.u8(0) == 0xff) 5 else 7
            if (expected >= minimum && expected <= candidate.size &&
                JbdProtocol.hasValidStreamChecksum(candidate.copyOfRange(0, expected))
            ) return index
            index = findJbdStart(bytes, index + 1)
        }
        return -1
    }

    private fun pushYybms(chunk: ByteArray): List<ByteArray> {
        val frames = mutableListOf<ByteArray>()
        yybms += chunk
        while (yybms.size >= 3) {
            if (yybms.u8(1) != 0x03) {
                yybms = yybms.drop(1).toByteArray()
                continue
            }
            val expected = yybms.u8(2) + 5
            if (expected !in 5..YybmsProtocol.FRAME_MAX_LENGTH) {
                yybms = yybms.drop(1).toByteArray()
                continue
            }
            if (yybms.size < expected) {
                val recovery = findCompleteYybmsStart(yybms, 1)
                if (recovery > 0) {
                    yybms = yybms.copyOfRange(recovery, yybms.size)
                    continue
                }
                break
            }
            val candidate = yybms.copyOfRange(0, expected)
            if (YybmsProtocol.isReadFrame(candidate)) {
                frames += candidate
                yybms = yybms.copyOfRange(expected, yybms.size)
            } else {
                yybms = yybms.drop(1).toByteArray()
            }
        }
        if (yybms.size > YybmsProtocol.FRAME_MAX_LENGTH) yybms = yybms.takeLast(2).toByteArray()
        return frames
    }

    private fun findCompleteYybmsStart(bytes: ByteArray, startIndex: Int): Int {
        for (index in startIndex.coerceAtLeast(0) until bytes.size - 2) {
            if (bytes.u8(index + 1) != 0x03) continue
            val expected = bytes.u8(index + 2) + 5
            if (expected !in 5..YybmsProtocol.FRAME_MAX_LENGTH || index + expected > bytes.size) continue
            if (YybmsProtocol.isReadFrame(bytes.copyOfRange(index, index + expected))) return index
        }
        return -1
    }

    private fun pushMtxny(chunk: ByteArray): List<ByteArray> {
        val frames = mutableListOf<ByteArray>()
        mtxny += chunk
        var marker = mtxny.indexOfSequence(MtxnyProtocol.END_MARKER)
        while (marker >= 0) {
            val frame = mtxny.copyOfRange(0, marker)
            if (frame.isNotEmpty() && frame.size <= MtxnyProtocol.FRAME_MAX_LENGTH) frames += frame
            mtxny = mtxny.copyOfRange(marker + MtxnyProtocol.END_MARKER.size, mtxny.size)
            marker = mtxny.indexOfSequence(MtxnyProtocol.END_MARKER)
        }
        if (mtxny.size > MtxnyProtocol.FRAME_MAX_LENGTH) {
            mtxny = mtxny.takeLast(MtxnyProtocol.END_MARKER.size - 1).toByteArray()
        }
        return frames
    }
}
