package com.tennanova.clipboard

import com.tennanova.core.Proto
import com.tennanova.net.ConnectionTransport
import org.junit.Assert.assertEquals
import org.junit.Test

class ImageTransferPolicyTest {
    @Test fun bluetoothImagesUseABoundedTransferTarget() {
        assertEquals(4 * 1024 * 1024, ImageTransfer.targetBytes(ConnectionTransport.BLUETOOTH))
        assertEquals(Proto.MAX_IMAGE_BYTES, ImageTransfer.targetBytes(ConnectionTransport.LAN))
        assertEquals(Proto.MAX_IMAGE_BYTES, ImageTransfer.targetBytes(ConnectionTransport.USB))
    }
}
