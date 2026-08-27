package com.tennanova.net

/**
 * Which route is carrying the session.
 *
 * Worth surfacing rather than collapsing into "connected": screen mirroring is available
 * on LAN and USB, while Bluetooth deliberately carries the everyday control plane only.
 */
enum class ConnectionTransport {
    NONE, LAN, BLUETOOTH, USB;

    val wire: String?
        get() = when (this) {
            LAN -> "lan"
            BLUETOOTH -> "bluetooth"
            USB -> "usb"
            NONE -> null
        }
}
