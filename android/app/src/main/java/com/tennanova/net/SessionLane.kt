package com.tennanova.net

import org.json.JSONObject

/** One ready-or-dialling carrier for the shared Tennanova application protocol. */
internal interface SessionLane {
    val transport: ConnectionTransport
    val queuedBytes: Long
    val isConnected: Boolean

    fun start()
    fun stop()
    fun retryNow()
    fun sessionAuthenticated()
    fun failAuthentication()
    fun send(json: JSONObject): Boolean
    fun sendBinary(bytes: ByteArray): Boolean
    fun sendBinary(header: JSONObject, bytes: ByteArray): Boolean
}
