package com.tennanova.net

import com.tennanova.core.ConnectionPreference

/** One automatic election round, or the user's one-shot request for Bluetooth now. */
internal enum class ConnectionAttemptMode {
    AUTOMATIC,
    BLUETOOTH_NOW
}

/** Pure timing/capability policy kept separate so every election edge is deterministic. */
internal object TransportElectionPolicy {
    const val BLUETOOTH_LAN_GRACE_MS = 350L
    const val USB_FALLBACK_MS = 4_000L
    const val USB_HEAD_START_MS = 1_000L
    /**
     * Offline discovery is background work, not an interactive retry loop. Network and
     * Bonjour callbacks still retry immediately when a route changes, while this ceiling
     * prevents a powered-off Mac from making the phone reconnect every 30 seconds all day.
     */
    const val MAX_RECONNECT_MS = 120_000L

    fun startDelay(
        preference: ConnectionPreference,
        transport: ConnectionTransport,
        mode: ConnectionAttemptMode = ConnectionAttemptMode.AUTOMATIC
    ): Long? {
        if (mode == ConnectionAttemptMode.BLUETOOTH_NOW) {
            return if (transport == ConnectionTransport.BLUETOOTH) 0 else null
        }
        return when (preference) {
            ConnectionPreference.WIRELESS_FIRST -> when (transport) {
                ConnectionTransport.LAN, ConnectionTransport.BLUETOOTH -> 0
                ConnectionTransport.USB -> USB_FALLBACK_MS
                ConnectionTransport.NONE -> null
            }
            ConnectionPreference.USB_FIRST -> when (transport) {
                ConnectionTransport.USB -> 0
                ConnectionTransport.LAN, ConnectionTransport.BLUETOOTH -> USB_HEAD_START_MS
                ConnectionTransport.NONE -> null
            }
        }
    }

    fun claimDelay(
        transport: ConnectionTransport,
        mode: ConnectionAttemptMode = ConnectionAttemptMode.AUTOMATIC
    ): Long = if (transport == ConnectionTransport.BLUETOOTH &&
        mode == ConnectionAttemptMode.AUTOMATIC
    ) BLUETOOTH_LAN_GRACE_MS else 0

    fun usesLowLatencyBluetoothScan(mode: ConnectionAttemptMode): Boolean =
        mode == ConnectionAttemptMode.BLUETOOTH_NOW

    fun bluetoothAllowed(readiness: BluetoothReadiness): Boolean =
        readiness.supported && readiness.enabled && readiness.permissionGranted

    fun manualBluetoothAllowed(
        readiness: BluetoothReadiness,
        running: Boolean,
        fatal: Boolean,
        hasActiveSession: Boolean,
        attemptAlreadyActive: Boolean
    ): Boolean = bluetoothAllowed(readiness) && running && !fatal &&
        !hasActiveSession && !attemptAlreadyActive

    fun modeAfterFailure(mode: ConnectionAttemptMode): ConnectionAttemptMode =
        if (mode == ConnectionAttemptMode.BLUETOOTH_NOW) ConnectionAttemptMode.AUTOMATIC else mode

    fun supportsMirroring(transport: ConnectionTransport): Boolean =
        transport == ConnectionTransport.LAN || transport == ConnectionTransport.USB

    fun nextBackoff(current: Long): Long = (current * 2).coerceAtMost(MAX_RECONNECT_MS)
}
