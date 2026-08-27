package com.tennanova.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream

class BluetoothCryptoTest {
    private val psk = ByteArray(32) { it.toByte() }
    private val clientNonce = ByteArray(32) { (it + 32).toByte() }
    private val serverNonce = ByteArray(32) { (it + 64).toByte() }
    private val spki = ByteArray(32) { (it + 96).toByte() }

    @Test fun handshakeProofsMatchTheSwiftVector() {
        assertEquals(
            "e91835cf0637203d20bef9116f13604644e63c3f291b2ee735b9021b440eb36c",
            BluetoothCrypto.hmac(psk, BluetoothCrypto.CLIENT_LABEL, clientNonce, spki).hex()
        )
        assertEquals(
            "cdc8f6703a519a8beb6aa73394a9c2e516141f950797f2315e33ddf7642247a2",
            BluetoothCrypto.hmac(
                psk, BluetoothCrypto.SERVER_LABEL, clientNonce, serverNonce, spki
            ).hex()
        )
    }

    @Test fun directionalKeysMatchTheSwiftVector() {
        assertEquals(
            "4f14a92c766f2703d75f882c1b5fa8796006b60a4d5e909312bbf75196b7a47c" +
                "c2b9a6ba4c35047b948836b0a9fc0353e8b9961f8974b98dc061ea295ecbe59b",
            BluetoothCrypto.hkdf(
                psk, clientNonce + serverNonce, BluetoothCrypto.HKDF_INFO, 64
            ).hex()
        )
    }

    @Test fun encryptedFrameMatchesTheSwiftVectorAndOpens() {
        val sender = BluetoothRecordCodec(
            psk, ByteArray(32) { (it + 32).toByte() },
            BluetoothCrypto.CLIENT_DIRECTION, BluetoothCrypto.SERVER_DIRECTION
        )
        val receiver = BluetoothRecordCodec(
            ByteArray(32) { (it + 32).toByte() }, psk,
            BluetoothCrypto.SERVER_DIRECTION, BluetoothCrypto.CLIENT_DIRECTION
        )
        val payload = "{\"v\":1,\"type\":\"ping\"}".toByteArray()
        val frame = sender.seal(1, payload)
        assertEquals(
            "00000026ab06ca194e980e984ff04e614d4fd421b8c27f66a1587921dea382252b781ecca418184d2015",
            frame.hex()
        )
        val opened = receiver.open(frame.copyOfRange(4, frame.size))
        assertEquals(1, opened.first)
        assertArrayEquals(payload, opened.second)
    }

    @Test fun tamperingReplayAndTruncationAreRejected() {
        val sender = BluetoothRecordCodec(psk, psk, 1, 2)
        val receiver = BluetoothRecordCodec(psk, psk, 2, 1)
        val packet = sender.seal(2, byteArrayOf(1, 2, 3)).copyOfRange(4, 24)
        val tampered = packet.clone().also { it[it.lastIndex] = (it.last() + 1).toByte() }
        assertThrows(Exception::class.java) { receiver.open(tampered) }
        assertEquals(2, receiver.open(packet).first)
        assertThrows(Exception::class.java) { receiver.open(packet) }
        assertThrows(Exception::class.java) { receiver.open(packet.copyOf(8)) }
    }

    @Test fun pingPongAndTextBinaryOrderingRemainDistinct() {
        val sender = BluetoothRecordCodec(psk, psk, 7, 8)
        val receiver = BluetoothRecordCodec(psk, psk, 8, 7)
        val records = listOf(1 to "header".toByteArray(), 2 to byteArrayOf(9),
            3 to ByteArray(0), 4 to ByteArray(0))
        val opened = records.map { (kind, body) ->
            val frame = sender.seal(kind, body)
            receiver.open(frame.copyOfRange(4, frame.size)).first
        }
        assertEquals(listOf(1, 2, 3, 4), opened)
    }

    @Test fun oversizedFramesAreRejectedBeforeAllocationOnReceive() {
        assertThrows(IllegalArgumentException::class.java) {
            BluetoothRecordCodec(psk, psk, 1, 2)
                .open(ByteArray(BluetoothCrypto.MAX_FRAME_BYTES + 17))
        }
    }

    @Test fun longFrameReadsReportActivityBeforeTheFrameCompletes() {
        val source = ByteArray(19) { it.toByte() }
        val input = object : ByteArrayInputStream(source) {
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int =
                super.read(bytes, offset, minOf(length, 3))
        }
        val progress = mutableListOf<Int>()

        assertArrayEquals(source, BluetoothCrypto.readExactly(input, source.size, progress::add))
        assertEquals(source.size, progress.sum())
        assertEquals(true, progress.size > 1)
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
