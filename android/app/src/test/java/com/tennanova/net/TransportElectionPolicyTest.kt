package com.tennanova.net

import com.tennanova.core.ConnectionPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransportElectionPolicyTest {
    @Test fun wirelessFirstLaunchesLanAndBluetoothTogetherAndDelaysUsb() {
        assertEquals(0L, delay(ConnectionPreference.WIRELESS_FIRST, ConnectionTransport.LAN))
        assertEquals(0L, delay(ConnectionPreference.WIRELESS_FIRST, ConnectionTransport.BLUETOOTH))
        assertEquals(4_000L, delay(ConnectionPreference.WIRELESS_FIRST, ConnectionTransport.USB))
    }

    @Test fun lanWinsImmediatelyWhileBluetoothWaitsForAnOpeningLan() {
        assertEquals(0L, TransportElectionPolicy.claimDelay(ConnectionTransport.LAN))
        assertEquals(350L, TransportElectionPolicy.claimDelay(ConnectionTransport.BLUETOOTH))
    }

    @Test fun bluetoothOnlyStillClaimsAfterItsBoundedGrace() {
        assertEquals(350L, TransportElectionPolicy.claimDelay(ConnectionTransport.BLUETOOTH))
        assertTrue(TransportElectionPolicy.bluetoothAllowed(BluetoothReadiness(true, true, true)))
    }

    @Test fun manualBluetoothAttemptLaunchesOnlyBluetoothAndClaimsImmediately() {
        val mode = ConnectionAttemptMode.BLUETOOTH_NOW
        assertNull(TransportElectionPolicy.startDelay(
            ConnectionPreference.WIRELESS_FIRST, ConnectionTransport.LAN, mode
        ))
        assertEquals(0L, TransportElectionPolicy.startDelay(
            ConnectionPreference.WIRELESS_FIRST, ConnectionTransport.BLUETOOTH, mode
        ))
        assertNull(TransportElectionPolicy.startDelay(
            ConnectionPreference.WIRELESS_FIRST, ConnectionTransport.USB, mode
        ))
        assertEquals(0L, TransportElectionPolicy.claimDelay(ConnectionTransport.BLUETOOTH, mode))
        assertTrue(TransportElectionPolicy.usesLowLatencyBluetoothScan(mode))
        assertEquals(
            ConnectionAttemptMode.AUTOMATIC,
            TransportElectionPolicy.modeAfterFailure(mode)
        )
    }

    @Test fun manualBluetoothAttemptCannotDisruptOrDuplicateAnActiveSession() {
        val ready = BluetoothReadiness(true, true, true)
        assertTrue(TransportElectionPolicy.manualBluetoothAllowed(
            ready, running = true, fatal = false,
            hasActiveSession = false, attemptAlreadyActive = false
        ))
        assertFalse(TransportElectionPolicy.manualBluetoothAllowed(
            ready, running = true, fatal = false,
            hasActiveSession = true, attemptAlreadyActive = false
        ))
        assertFalse(TransportElectionPolicy.manualBluetoothAllowed(
            ready, running = true, fatal = false,
            hasActiveSession = false, attemptAlreadyActive = true
        ))
        assertFalse(TransportElectionPolicy.manualBluetoothAllowed(
            ready, running = true, fatal = true,
            hasActiveSession = false, attemptAlreadyActive = false
        ))
        assertFalse(TransportElectionPolicy.manualBluetoothAllowed(
            BluetoothReadiness(true, false, true), running = true, fatal = false,
            hasActiveSession = false, attemptAlreadyActive = false
        ))
    }

    @Test fun preferUsbGivesTheCableExactlyOneSecondHeadStart() {
        assertEquals(0L, delay(ConnectionPreference.USB_FIRST, ConnectionTransport.USB))
        assertEquals(1_000L, delay(ConnectionPreference.USB_FIRST, ConnectionTransport.LAN))
        assertEquals(1_000L, delay(ConnectionPreference.USB_FIRST, ConnectionTransport.BLUETOOTH))
    }

    @Test fun bluetoothDisabledOrDeniedLeavesOtherRoutesEligible() {
        assertFalse(TransportElectionPolicy.bluetoothAllowed(BluetoothReadiness(true, false, true)))
        assertFalse(TransportElectionPolicy.bluetoothAllowed(BluetoothReadiness(true, true, false)))
        assertTrue(TransportElectionPolicy.supportsMirroring(ConnectionTransport.LAN))
        assertTrue(TransportElectionPolicy.supportsMirroring(ConnectionTransport.USB))
        assertFalse(TransportElectionPolicy.supportsMirroring(ConnectionTransport.BLUETOOTH))
    }

    @Test fun reconnectBackoffIsBounded() {
        assertEquals(2_000L, TransportElectionPolicy.nextBackoff(1_000L))
        assertEquals(120_000L, TransportElectionPolicy.nextBackoff(60_000L))
        assertEquals(120_000L, TransportElectionPolicy.nextBackoff(120_000L))
    }

    private fun delay(preference: ConnectionPreference, transport: ConnectionTransport) =
        requireNotNull(TransportElectionPolicy.startDelay(preference, transport))
}
