package com.tennanova.net

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.tennanova.core.ConnectionPreference
import com.tennanova.core.Settings
import org.json.JSONObject

/**
 * Races direct transports without allowing two application sessions to become active.
 * LAN gets the short tie-break, Bluetooth makes isolated Wi-Fi irrelevant, and USB is
 * deliberately delayed unless the user explicitly gives the cable priority.
 */
internal class ConnectionCoordinator(
    private val context: Context,
    private val settings: Settings,
    private val onMessage: (JSONObject) -> Unit,
    private val onBinary: (ByteArray) -> Unit,
    private val onStateChange: (SocketClient.State) -> Unit,
    private val discoveredEndpoints: () -> List<ConnectionEndpoint> = { emptyList() },
    private val onLanExhausted: () -> Unit = {},
    private val onManualBluetoothAttemptChanged: (Boolean) -> Unit = {}
) : SessionLane {

    override val transport: ConnectionTransport
        get() = synchronized(lock) { active?.transport ?: ConnectionTransport.NONE }
    override val queuedBytes: Long get() = synchronized(lock) { active?.queuedBytes ?: 0L }
    override val isConnected: Boolean get() = synchronized(lock) { active?.isConnected == true }

    private val handler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var running = false
    private var fatal = false
    private var round = 0L
    private var attemptMode = ConnectionAttemptMode.AUTOMATIC
    private var manualBluetoothAttemptActive = false
    private var active: SessionLane? = null
    private val lanes = linkedMapOf<ConnectionTransport, SessionLane>()
    private val finished = mutableSetOf<ConnectionTransport>()
    private var backoffMs = 1_000L
    private var delayedBluetoothClaim: Runnable? = null
    private var delayedFallback: Runnable? = null
    private var reconnect: Runnable? = null
    private var authenticationTimeout: Runnable? = null

    override fun start() {
        synchronized(lock) {
            if (running) return
            running = true
            fatal = false
            backoffMs = 1_000L
        }
        beginRound()
    }

    override fun stop() {
        val old = synchronized(lock) {
            if (!running && lanes.isEmpty()) return
            running = false
            round++
            cancelTimersLocked()
            active = null
            lanes.values.toList().also { lanes.clear(); finished.clear() }
        }
        old.forEach(SessionLane::stop)
        setManualBluetoothAttempt(false)
        onStateChange(SocketClient.State.DISCONNECTED)
    }

    override fun retryNow() {
        synchronized(lock) {
            if (!running || active != null || fatal) return
            backoffMs = 1_000L
        }
        beginRound()
    }

    /**
     * Cancels an offline automatic round and spends one foreground, low-latency attempt
     * on Bluetooth. A selected session is never disturbed; the dashboard action is a
     * recovery control, not a transport switch.
     */
    fun connectBluetoothNow(): Boolean {
        val readiness = BluetoothClient.readiness(context)
        val old: List<SessionLane>
        val id: Long
        synchronized(lock) {
            if (!TransportElectionPolicy.manualBluetoothAllowed(
                    readiness = readiness,
                    running = running,
                    fatal = fatal,
                    hasActiveSession = active != null,
                    attemptAlreadyActive = manualBluetoothAttemptActive
                )
            ) return false
            round++
            id = round
            attemptMode = ConnectionAttemptMode.BLUETOOTH_NOW
            manualBluetoothAttemptActive = true
            backoffMs = 1_000L
            cancelTimersLocked()
            old = lanes.values.toList()
            lanes.clear()
            finished.clear()
        }
        old.forEach(SessionLane::stop)
        onManualBluetoothAttemptChanged(true)
        onStateChange(SocketClient.State.CONNECTING)
        launchBluetooth(id, ConnectionAttemptMode.BLUETOOTH_NOW)
        return true
    }

    fun preferenceChanged() {
        val old = synchronized(lock) {
            if (!running) return
            round++
            cancelTimersLocked()
            active = null
            lanes.values.toList().also { lanes.clear(); finished.clear() }
        }
        old.forEach(SessionLane::stop)
        setManualBluetoothAttempt(false)
        beginRound()
    }

    override fun sessionAuthenticated() {
        val selected = synchronized(lock) {
            authenticationTimeout?.let(handler::removeCallbacks)
            authenticationTimeout = null
            backoffMs = 1_000L
            active
        }
        selected?.sessionAuthenticated()
    }

    override fun failAuthentication() {
        val selected = synchronized(lock) {
            fatal = true
            running = false
            active
        }
        selected?.failAuthentication()
        setManualBluetoothAttempt(false)
        onStateChange(SocketClient.State.AUTH_FAILED)
    }

    override fun send(json: JSONObject): Boolean =
        synchronized(lock) { active }?.send(json) == true

    override fun sendBinary(bytes: ByteArray): Boolean =
        synchronized(lock) { active }?.sendBinary(bytes) == true

    override fun sendBinary(header: JSONObject, bytes: ByteArray): Boolean =
        synchronized(lock) { active }?.sendBinary(header, bytes) == true

    private fun beginRound(mode: ConnectionAttemptMode = ConnectionAttemptMode.AUTOMATIC) {
        val old: List<SessionLane>
        val id: Long
        synchronized(lock) {
            if (!running || fatal || active != null) return
            round++
            id = round
            attemptMode = mode
            cancelTimersLocked()
            old = lanes.values.toList()
            lanes.clear()
            finished.clear()
        }
        old.forEach(SessionLane::stop)
        if (mode == ConnectionAttemptMode.AUTOMATIC) setManualBluetoothAttempt(false)
        onStateChange(SocketClient.State.CONNECTING)
        if (mode == ConnectionAttemptMode.BLUETOOTH_NOW) {
            launchBluetooth(id, mode)
            return
        }
        if (settings.connectionPreference == ConnectionPreference.USB_FIRST) {
            launchUsb(id)
            delayedFallback = Runnable { launchWireless(id) }.also {
                handler.postDelayed(it, TransportElectionPolicy.USB_HEAD_START_MS)
            }
        } else {
            launchWireless(id)
            delayedFallback = Runnable { launchUsb(id) }.also {
                handler.postDelayed(it, TransportElectionPolicy.USB_FALLBACK_MS)
            }
        }
    }

    private fun launchWireless(id: Long) {
        if (!isCurrent(id)) return
        lateinit var lan: SocketClient
        lan = SocketClient(
            context = context,
            settings = settings,
            onMessage = { if (isSelected(id, lan)) onMessage(it) },
            onBinary = { if (isSelected(id, lan)) onBinary(it) },
            onStateChange = { laneState(id, lan, ConnectionTransport.LAN, it) },
            discoveredEndpoints = discoveredEndpoints,
            endpointMode = EndpointMode.LAN_ONLY,
            manageReconnect = false,
            onEndpointsExhausted = onLanExhausted
        )
        val bluetooth = bluetoothLane(id, ConnectionAttemptMode.AUTOMATIC)
        synchronized(lock) {
            if (round != id || !running || active != null) return
            lanes[ConnectionTransport.LAN] = lan
            lanes[ConnectionTransport.BLUETOOTH] = bluetooth
        }
        lan.start()
        bluetooth.start()
    }

    private fun launchBluetooth(id: Long, mode: ConnectionAttemptMode) {
        if (!isCurrent(id)) return
        val bluetooth = bluetoothLane(id, mode)
        synchronized(lock) {
            if (round != id || !running || active != null) return
            lanes[ConnectionTransport.BLUETOOTH] = bluetooth
        }
        bluetooth.start()
    }

    private fun bluetoothLane(id: Long, mode: ConnectionAttemptMode) = BluetoothClient(
        context, settings,
        onMessage = {
            if (isSelected(id, lane = null, transport = ConnectionTransport.BLUETOOTH)) {
                onMessage(it)
            }
        },
        onBinary = {
            if (isSelected(id, lane = null, transport = ConnectionTransport.BLUETOOTH)) {
                onBinary(it)
            }
        },
        onStateChange = { state ->
            synchronized(lock) { lanes[ConnectionTransport.BLUETOOTH] }?.let {
                laneState(id, it, ConnectionTransport.BLUETOOTH, state)
            }
        },
        lowLatencyScan = TransportElectionPolicy.usesLowLatencyBluetoothScan(mode)
    )

    private fun launchUsb(id: Long) {
        if (!isCurrent(id)) return
        lateinit var usb: SocketClient
        usb = SocketClient(
            context = context,
            settings = settings,
            onMessage = { if (isSelected(id, usb)) onMessage(it) },
            onBinary = { if (isSelected(id, usb)) onBinary(it) },
            onStateChange = { laneState(id, usb, ConnectionTransport.USB, it) },
            endpointMode = EndpointMode.USB_ONLY,
            manageReconnect = false
        )
        synchronized(lock) {
            if (round != id || !running || active != null) return
            if (lanes.containsKey(ConnectionTransport.USB)) return
            delayedFallback?.let(handler::removeCallbacks)
            delayedFallback = null
            lanes[ConnectionTransport.USB] = usb
        }
        usb.start()
    }

    private fun laneState(
        id: Long,
        lane: SessionLane,
        declaredTransport: ConnectionTransport,
        state: SocketClient.State
    ) {
        handler.post {
            // SocketClient deliberately clears its live transport before reporting a
            // disconnect. Election ownership is tied to the lane family created for this
            // round, not to that mutable live-session value; otherwise a failed LAN/USB
            // lane looks like NONE here and the whole round wedges forever.
            if (!isRound(id) ||
                synchronized(lock) { lanes[declaredTransport] !== lane }) return@post
            when (state) {
                SocketClient.State.CONNECTED -> when (declaredTransport) {
                    ConnectionTransport.LAN, ConnectionTransport.USB -> select(id, lane)
                    ConnectionTransport.BLUETOOTH -> {
                        val delay = synchronized(lock) {
                            TransportElectionPolicy.claimDelay(declaredTransport, attemptMode)
                        }
                        delayedBluetoothClaim?.let(handler::removeCallbacks)
                        if (delay == 0L) {
                            select(id, lane)
                        } else {
                            delayedBluetoothClaim = Runnable { select(id, lane) }.also {
                                handler.postDelayed(it, delay)
                            }
                        }
                    }
                    ConnectionTransport.NONE -> Unit
                }
                SocketClient.State.PIN_MISMATCH ->
                    finishCandidate(id, lane, declaredTransport, pinMismatch = true)
                SocketClient.State.DISCONNECTED, SocketClient.State.UNPAIRED ->
                    finishCandidate(id, lane, declaredTransport, pinMismatch = false)
                SocketClient.State.AUTH_FAILED -> {
                    if (isSelected(id, lane)) failAuthentication()
                    else finishCandidate(id, lane, declaredTransport, pinMismatch = false)
                }
                SocketClient.State.CONNECTING -> Unit
            }
        }
    }

    private fun select(id: Long, winner: SessionLane) {
        val losers = synchronized(lock) {
            if (round != id || !running || active != null || !winner.isConnected) return
            active = winner
            delayedBluetoothClaim?.let(handler::removeCallbacks)
            delayedBluetoothClaim = null
            delayedFallback?.let(handler::removeCallbacks)
            delayedFallback = null
            lanes.values.filter { it !== winner }
        }
        losers.forEach(SessionLane::stop)
        onStateChange(SocketClient.State.CONNECTED)
        setManualBluetoothAttempt(false)
        authenticationTimeout = Runnable {
            if (isSelected(id, winner)) {
                winner.stop()
                onActiveLost(id, winner)
            }
        }.also { handler.postDelayed(it, AUTH_TIMEOUT_MS) }
    }

    private fun finishCandidate(
        id: Long,
        lane: SessionLane,
        declaredTransport: ConnectionTransport,
        pinMismatch: Boolean
    ) {
        if (isSelected(id, lane)) {
            onActiveLost(id, lane)
            return
        }
        val result = synchronized(lock) {
            if (round != id || !running) return
            finished += declaredTransport
            if (attemptMode == ConnectionAttemptMode.BLUETOOTH_NOW) {
                return@synchronized CandidateResult.RESUME_AUTOMATIC
            }
            val wirelessDone = finished.containsAll(
                setOf(ConnectionTransport.LAN, ConnectionTransport.BLUETOOTH)
            )
            if (pinMismatch && lanes.keys.all { it in finished }) {
                onStateChange(SocketClient.State.PIN_MISMATCH)
            }
            if (wirelessDone && !lanes.containsKey(ConnectionTransport.USB)) {
                CandidateResult.LAUNCH_USB
            } else {
                CandidateResult.CONTINUE
            }
        }
        when (result) {
            CandidateResult.RESUME_AUTOMATIC -> {
                setManualBluetoothAttempt(false)
                beginRound(TransportElectionPolicy.modeAfterFailure(attemptMode))
                return
            }
            CandidateResult.LAUNCH_USB -> launchUsb(id)
            CandidateResult.CONTINUE -> Unit
        }
        maybeReconnect(id)
    }

    private fun onActiveLost(id: Long, lane: SessionLane) {
        synchronized(lock) {
            if (round != id || active !== lane) return
            active = null
            authenticationTimeout?.let(handler::removeCallbacks)
            authenticationTimeout = null
        }
        onStateChange(SocketClient.State.DISCONNECTED)
        scheduleReconnect(id)
    }

    private fun maybeReconnect(id: Long) {
        val allDone = synchronized(lock) {
            round == id && active == null && lanes.isNotEmpty() && lanes.keys.all { it in finished }
        }
        if (allDone) {
            onStateChange(SocketClient.State.DISCONNECTED)
            scheduleReconnect(id)
        }
    }

    private fun scheduleReconnect(id: Long) {
        val task: Runnable
        val delay: Long
        synchronized(lock) {
            if (round != id || !running || fatal || reconnect != null) return
            delay = backoffMs
            backoffMs = TransportElectionPolicy.nextBackoff(backoffMs)
            task = Runnable {
                synchronized(lock) { reconnect = null }
                beginRound()
            }
            reconnect = task
        }
        handler.postDelayed(task, delay)
    }

    private fun isCurrent(id: Long): Boolean =
        synchronized(lock) { running && !fatal && round == id && active == null }

    private fun isRound(id: Long): Boolean =
        synchronized(lock) { running && !fatal && round == id }

    private fun isSelected(
        id: Long,
        lane: SessionLane?,
        transport: ConnectionTransport? = null
    ): Boolean = synchronized(lock) {
        round == id && active != null &&
            (if (lane != null) active === lane else active?.transport == transport)
    }

    private fun isSelected(id: Long, lane: SessionLane): Boolean = isSelected(id, lane, null)

    private fun cancelTimersLocked() {
        listOfNotNull(delayedBluetoothClaim, delayedFallback, reconnect, authenticationTimeout)
            .forEach(handler::removeCallbacks)
        delayedBluetoothClaim = null
        delayedFallback = null
        reconnect = null
        authenticationTimeout = null
    }

    private fun setManualBluetoothAttempt(active: Boolean) {
        val changed = synchronized(lock) {
            if (manualBluetoothAttemptActive == active) false
            else {
                manualBluetoothAttemptActive = active
                true
            }
        }
        if (changed) onManualBluetoothAttemptChanged(active)
    }

    private enum class CandidateResult { CONTINUE, LAUNCH_USB, RESUME_AUTOMATIC }

    private companion object {
        const val AUTH_TIMEOUT_MS = 10_000L
    }
}
