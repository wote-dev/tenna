package com.tennanova.net

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import com.tennanova.core.Proto
import com.tennanova.core.Settings
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

internal data class BluetoothReadiness(
    val supported: Boolean,
    val enabled: Boolean,
    val permissionGranted: Boolean
)

/** Filtered BLE discovery followed by an authenticated LE L2CAP credit-based channel. */
@SuppressLint("MissingPermission")
internal class BluetoothClient(
    private val context: Context,
    private val settings: Settings,
    private val onMessage: (JSONObject) -> Unit,
    private val onBinary: (ByteArray) -> Unit,
    private val onStateChange: (SocketClient.State) -> Unit,
    private val lowLatencyScan: Boolean = false
) : SessionLane {

    override val transport = ConnectionTransport.BLUETOOTH
    override val queuedBytes: Long get() = queued.get()
    override val isConnected: Boolean get() = connected

    private val handler = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = manager?.adapter
    private val lock = Any()
    private var generation = 0L
    private var running = false
    @Volatile private var connected = false
    private var gatt: BluetoothGatt? = null
    private var scanCallback: ScanCallback? = null
    private var scanTimeout: Runnable? = null
    private var setupTimeout: Runnable? = null
    private var socket: BluetoothSocket? = null
    private var output: OutputStream? = null
    private var codec: BluetoothRecordCodec? = null
    private var writer = Executors.newSingleThreadExecutor()
    private var keepalive: ScheduledExecutorService? = null
    private val queued = AtomicLong(0)
    @Volatile private var lastInbound = 0L

    override fun start() {
        synchronized(lock) {
            if (running) return
            running = true
            generation++
            if (writer.isShutdown) writer = Executors.newSingleThreadExecutor()
        }
        val readiness = readiness(context)
        if (!readiness.supported || !readiness.enabled || !readiness.permissionGranted) {
            onStateChange(SocketClient.State.DISCONNECTED)
            return
        }
        onStateChange(SocketClient.State.CONNECTING)
        scan(generation)
    }

    override fun stop() = shutdown(notify = true)

    override fun retryNow() {
        if (connected) return
        shutdown(notify = false)
        start()
    }

    override fun sessionAuthenticated() = Unit

    override fun failAuthentication() {
        shutdown(notify = false)
        onStateChange(SocketClient.State.AUTH_FAILED)
    }

    override fun send(json: JSONObject): Boolean = enqueue(1, json.toString().toByteArray())

    override fun sendBinary(bytes: ByteArray): Boolean = enqueue(2, bytes)

    override fun sendBinary(header: JSONObject, bytes: ByteArray): Boolean {
        val headerBytes = header.toString().toByteArray()
        if (!connected) return false
        val total = headerBytes.size.toLong() + bytes.size + 34L
        queued.addAndGet(total)
        writer.execute {
            try {
                writeRecord(1, headerBytes)
                writeRecord(2, bytes)
            } catch (e: Exception) {
                fail("Bluetooth send failed", e)
            } finally {
                queued.addAndGet(-total)
            }
        }
        return true
    }

    private fun enqueue(kind: Int, payload: ByteArray): Boolean {
        if (!connected) return false
        val amount = payload.size.toLong() + 17L
        queued.addAndGet(amount)
        writer.execute {
            try {
                writeRecord(kind, payload)
            } catch (e: Exception) {
                fail("Bluetooth send failed", e)
            } finally {
                queued.addAndGet(-amount)
            }
        }
        return true
    }

    private fun writeRecord(kind: Int, payload: ByteArray) {
        val frame = codec?.seal(kind, payload) ?: error("Bluetooth session is not ready")
        val stream = output ?: error("Bluetooth stream is closed")
        stream.write(frame)
        stream.flush()
    }

    private fun scan(id: Long) {
        val scanner = adapter?.bluetoothLeScanner ?: run {
            onStateChange(SocketClient.State.DISCONNECTED)
            return
        }
        val found = java.util.concurrent.atomic.AtomicBoolean(false)
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (!found.compareAndSet(false, true) || !isCurrent(id)) return
                stopScan(this)
                connectGatt(id, result.device)
            }

            override fun onScanFailed(errorCode: Int) {
                if (!isCurrent(id)) return
                stopScan(this)
                Log.w(TAG, "Bluetooth scan failed: $errorCode")
                onStateChange(SocketClient.State.DISCONNECTED)
            }
        }
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE_UUID)).build()
        val options = ScanSettings.Builder()
            // Automatic discovery is alive all day and stays cheap. A dashboard request
            // is bounded to this one attempt, so it can spend radio time to find the Mac
            // without making the user wait for the low-power scan window.
            .setScanMode(
                if (lowLatencyScan) ScanSettings.SCAN_MODE_LOW_LATENCY
                else ScanSettings.SCAN_MODE_LOW_POWER
            )
            .build()
        synchronized(lock) {
            if (!running || generation != id) return
            scanCallback = callback
            runCatching { scanner.startScan(listOf(filter), options, callback) }
                .onFailure { error ->
                    scanCallback = null
                    Log.w(TAG, "Bluetooth scan could not start: ${error.message}")
                    onStateChange(SocketClient.State.DISCONNECTED)
                    return
                }
        }
        val timeout = Runnable {
            if (isCurrent(id) && !connected && !found.get()) {
                stopScan(callback)
                onStateChange(SocketClient.State.DISCONNECTED)
            }
        }
        synchronized(lock) {
            if (!running || generation != id) return
            scanTimeout?.let(handler::removeCallbacks)
            scanTimeout = timeout
        }
        handler.postDelayed(timeout, DISCOVERY_TIMEOUT_MS)
    }

    private fun stopScan(expected: ScanCallback? = null) {
        val callback = synchronized(lock) {
            scanTimeout?.let(handler::removeCallbacks)
            scanTimeout = null
            val current = scanCallback ?: return
            if (expected != null && current !== expected) return
            scanCallback = null
            current
        }
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
    }

    private fun armSetupTimeout(id: Long) {
        val timeout = Runnable {
            if (isCurrent(id) && !connected) {
                fail("Bluetooth setup timed out", null)
            }
        }
        synchronized(lock) {
            setupTimeout?.let(handler::removeCallbacks)
            if (!running || generation != id) return
            setupTimeout = timeout
        }
        handler.postDelayed(timeout, CONNECT_TIMEOUT_MS)
    }

    private fun clearSetupTimeout() {
        synchronized(lock) {
            setupTimeout?.let(handler::removeCallbacks)
            setupTimeout = null
        }
    }

    private fun connectGatt(id: Long, device: BluetoothDevice) {
        armSetupTimeout(id)
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (this@BluetoothClient.gatt !== g) return
                if (!isCurrent(id)) { g.close(); return }
                if (status == BluetoothGatt.GATT_SUCCESS &&
                    newState == BluetoothProfile.STATE_CONNECTED) {
                    g.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    fail("Bluetooth GATT disconnected", null)
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                if (!isCurrent(id) || status != BluetoothGatt.GATT_SUCCESS) {
                    fail("Bluetooth service discovery failed", null)
                    return
                }
                val characteristic = g.getService(SERVICE_UUID)?.getCharacteristic(METADATA_UUID)
                if (characteristic == null || !g.readCharacteristic(characteristic)) {
                    fail("Tennanova Bluetooth metadata is unavailable", null)
                }
            }

            override fun onCharacteristicRead(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int
            ) {
                if (!isCurrent(id) || characteristic.uuid != METADATA_UUID ||
                    status != BluetoothGatt.GATT_SUCCESS) {
                    fail("Tennanova Bluetooth metadata could not be read", null)
                    return
                }
                openChannel(id, device, value)
            }
        }
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    private fun openChannel(id: Long, device: BluetoothDevice, metadata: ByteArray) {
        if (metadata.size != 35 || metadata[0] != BluetoothCrypto.VERSION) {
            fail("Unsupported Tennanova Bluetooth protocol", null)
            return
        }
        val psm = ((metadata[1].toInt() and 0xff) shl 8) or (metadata[2].toInt() and 0xff)
        val expected = runCatching { Base64.decode(settings.spki, Base64.DEFAULT) }.getOrNull()
        val advertised = metadata.copyOfRange(3, 35)
        if (expected == null || !BluetoothCrypto.constantTimeEquals(expected, advertised)) {
            shutdown(notify = false)
            onStateChange(SocketClient.State.PIN_MISMATCH)
            return
        }
        val metadataGatt = gatt
        gatt = null
        metadataGatt?.disconnect()
        metadataGatt?.close()
        Thread({
            try {
                val channel = device.createInsecureL2capChannel(psm)
                socket = channel
                channel.connect()
                authenticate(id, channel.inputStream, channel.outputStream, advertised)
            } catch (e: Exception) {
                fail("Bluetooth channel failed", e)
            }
        }, "tenna-bluetooth-connect").apply { isDaemon = true }.start()
    }

    private fun authenticate(id: Long, input: InputStream, output: OutputStream, spki: ByteArray) {
        val credentialText = settings.deviceToken ?: settings.pairingToken
            ?: error("No pairing credential")
        val credential = Base64.decode(credentialText, Base64.DEFAULT)
        require(credential.size == 32) { "Invalid pairing credential" }
        val kind: Byte = if (settings.deviceToken != null) 2 else 1
        val clientNonce = ByteArray(32).also(SecureRandom()::nextBytes)
        val proof = BluetoothCrypto.hmac(
            credential, BluetoothCrypto.CLIENT_LABEL, clientNonce, spki
        )
        output.write(BluetoothCrypto.MAGIC + byteArrayOf(BluetoothCrypto.VERSION, kind) +
            clientNonce + proof)
        output.flush()
        val timeout = Runnable { runCatching { socket?.close() } }
        handler.postDelayed(timeout, HANDSHAKE_TIMEOUT_MS)
        val response = BluetoothCrypto.readExactly(input, 64)
        val serverNonce = response.copyOfRange(0, 32)
        val expectedProof = BluetoothCrypto.hmac(
            credential, BluetoothCrypto.SERVER_LABEL, clientNonce, serverNonce, spki
        )
        require(BluetoothCrypto.constantTimeEquals(expectedProof, response.copyOfRange(32, 64))) {
            "Bluetooth authentication failed"
        }
        handler.removeCallbacks(timeout)
        val material = BluetoothCrypto.hkdf(
            credential, clientNonce + serverNonce, BluetoothCrypto.HKDF_INFO, 64
        )
        if (!isCurrent(id)) return
        clearSetupTimeout()
        codec = BluetoothRecordCodec(
            material.copyOfRange(0, 32), material.copyOfRange(32, 64),
            BluetoothCrypto.CLIENT_DIRECTION, BluetoothCrypto.SERVER_DIRECTION
        )
        this.output = output
        connected = true
        lastInbound = System.currentTimeMillis()
        onStateChange(SocketClient.State.CONNECTED)
        startKeepalive(id)
        readLoop(id, input)
    }

    private fun readLoop(id: Long, input: InputStream) {
        try {
            while (isCurrent(id) && connected) {
                val lengthBytes = BluetoothCrypto.readExactly(input, 4, ::noteInboundActivity)
                val length = java.nio.ByteBuffer.wrap(lengthBytes).int
                require(length in 17..BluetoothCrypto.MAX_FRAME_BYTES + 16) {
                    "invalid Bluetooth frame length"
                }
                val packet = BluetoothCrypto.readExactly(input, length, ::noteInboundActivity)
                val (kind, payload) = codec!!.open(packet)
                when (kind) {
                    1 -> {
                        val obj = JSONObject(payload.toString(Charsets.UTF_8))
                        if (obj.optInt("v") == Proto.VERSION) onMessage(obj)
                    }
                    2 -> onBinary(payload)
                    3 -> enqueue(4, payload)
                    4 -> Unit
                }
            }
        } catch (e: Exception) {
            if (isCurrent(id)) fail("Bluetooth session ended", e)
        }
    }

    private fun noteInboundActivity(@Suppress("UNUSED_PARAMETER") bytes: Int) {
        // A multi-megabyte image is one encrypted record. Counting only completed records
        // made a slow but healthy transfer look idle for 60 seconds and killed it.
        lastInbound = System.currentTimeMillis()
    }

    private fun startKeepalive(id: Long) {
        keepalive?.shutdownNow()
        keepalive = Executors.newSingleThreadScheduledExecutor().also { scheduler ->
            scheduler.scheduleWithFixedDelay({
                if (!isCurrent(id)) return@scheduleWithFixedDelay
                if (System.currentTimeMillis() - lastInbound > KEEPALIVE_TIMEOUT_MS) {
                    fail("Bluetooth keepalive timed out", null)
                } else {
                    enqueue(3, ByteArray(0))
                }
            }, KEEPALIVE_INTERVAL_MS, KEEPALIVE_INTERVAL_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun fail(message: String, error: Exception?) {
        if (error != null) Log.w(TAG, "$message: ${error.message}") else Log.w(TAG, message)
        shutdown(notify = true)
    }

    private fun shutdown(notify: Boolean) {
        val wasRunning: Boolean
        synchronized(lock) {
            wasRunning = running
            running = false
            generation++
        }
        connected = false
        clearSetupTimeout()
        // The callback used to be local to scan(), so a race won by LAN left Bluetooth
        // scanning until its timeout. Retaining it makes stop() stop radio work immediately.
        stopScan()
        keepalive?.shutdownNow()
        keepalive = null
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        runCatching { socket?.close() }
        socket = null
        output = null
        codec = null
        writer.shutdownNow()
        queued.set(0)
        if (notify && wasRunning) onStateChange(SocketClient.State.DISCONNECTED)
    }

    private fun isCurrent(id: Long): Boolean = synchronized(lock) { running && generation == id }

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("7a6e4e4f-5641-4c41-4e2d-42544c453031")
        val METADATA_UUID: UUID = UUID.fromString("7a6e4e4f-5641-4c41-4e2d-4d4554413031")
        const val HANDSHAKE_TIMEOUT_MS = 10_000L
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val DISCOVERY_TIMEOUT_MS = 10_000L
        const val KEEPALIVE_INTERVAL_MS = 20_000L
        const val KEEPALIVE_TIMEOUT_MS = 60_000L
        const val TAG = "TennaNova"

        fun readiness(context: Context): BluetoothReadiness {
            val manager = context.getSystemService(BluetoothManager::class.java)
            val adapter = manager?.adapter
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.BLUETOOTH_SCAN
            ) == PackageManager.PERMISSION_GRANTED && ContextCompat.checkSelfPermission(
                context, Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
            val enabled = if (granted) runCatching { adapter?.isEnabled == true }.getOrDefault(false)
                else adapter != null
            return BluetoothReadiness(adapter != null, enabled, granted)
        }
    }
}
