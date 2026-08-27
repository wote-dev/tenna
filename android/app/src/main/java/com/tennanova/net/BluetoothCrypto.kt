package com.tennanova.net

import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object BluetoothCrypto {
    const val VERSION: Byte = 1
    const val MAX_FRAME_BYTES = 25 * 1024 * 1024 + 1024
    val MAGIC = byteArrayOf('T'.code.toByte(), 'N'.code.toByte(), 'B'.code.toByte(), 'T'.code.toByte())
    val CLIENT_LABEL = "tennanova-bt-client-v1".toByteArray()
    val SERVER_LABEL = "tennanova-bt-server-v1".toByteArray()
    val HKDF_INFO = "tennanova-bt-v1".toByteArray()
    const val CLIENT_DIRECTION = 0x434C4E54 // CLNT
    const val SERVER_DIRECTION = 0x53525652 // SRVR

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach(mac::update)
        return mac.doFinal()
    }

    fun hkdf(key: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmac(salt, key)
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            previous = hmac(prk, previous, info, byteArrayOf(counter.toByte()))
            val copied = minOf(previous.size, length - offset)
            previous.copyInto(out, offset, 0, copied)
            offset += copied
            counter++
        }
        return out
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    fun readExactly(
        input: InputStream,
        count: Int,
        onProgress: ((Int) -> Unit)? = null
    ): ByteArray {
        val result = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(result, offset, count - offset)
            if (read < 0) throw EOFException("Bluetooth stream ended")
            offset += read
            if (read > 0) onProgress?.invoke(read)
        }
        return result
    }

    fun uint32(value: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
        .putInt(value).array()

    fun uint64(value: Long): ByteArray = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
        .putLong(value).array()
}

/** Stateful directional AES-GCM record codec. A sequence number is accepted once only. */
internal class BluetoothRecordCodec(
    private val sendKey: ByteArray,
    private val receiveKey: ByteArray,
    private val sendDirection: Int,
    private val receiveDirection: Int
) {
    private var sendSequence = 0L
    private var receiveSequence = 0L

    @Synchronized
    fun seal(kind: Int, payload: ByteArray): ByteArray {
        require(kind in 1..4) { "invalid Bluetooth record kind" }
        require(payload.size + 1 <= BluetoothCrypto.MAX_FRAME_BYTES) { "oversized Bluetooth frame" }
        val plaintext = byteArrayOf(kind.toByte()) + payload
        val ciphertextLength = plaintext.size + 16
        val sequence = sendSequence++
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(sendKey, "AES"),
            GCMParameterSpec(128, nonce(sendDirection, sequence)))
        cipher.updateAAD(aad(sendDirection, sequence, ciphertextLength))
        return BluetoothCrypto.uint32(ciphertextLength) + cipher.doFinal(plaintext)
    }

    @Synchronized
    fun open(packet: ByteArray): Pair<Int, ByteArray> {
        require(packet.size >= 17 && packet.size <= BluetoothCrypto.MAX_FRAME_BYTES + 16) {
            "invalid Bluetooth frame length"
        }
        val sequence = receiveSequence
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(receiveKey, "AES"),
            GCMParameterSpec(128, nonce(receiveDirection, sequence)))
        cipher.updateAAD(aad(receiveDirection, sequence, packet.size))
        val plaintext = cipher.doFinal(packet)
        require(plaintext.isNotEmpty() && plaintext[0].toInt() in 1..4) {
            "invalid Bluetooth record"
        }
        receiveSequence++
        return plaintext[0].toInt() to plaintext.copyOfRange(1, plaintext.size)
    }

    private fun nonce(direction: Int, sequence: Long): ByteArray =
        BluetoothCrypto.uint32(direction) + BluetoothCrypto.uint64(sequence)

    private fun aad(direction: Int, sequence: Long, length: Int): ByteArray =
        BluetoothCrypto.MAGIC + byteArrayOf(BluetoothCrypto.VERSION) +
            BluetoothCrypto.uint32(direction) + BluetoothCrypto.uint64(sequence) +
            BluetoothCrypto.uint32(length)
}
