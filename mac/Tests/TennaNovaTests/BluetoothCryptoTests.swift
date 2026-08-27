import Testing
@testable import TennaNova

struct BluetoothCryptoTests {
    @Test func handshakeProofsMatchTheKotlinVector() {
        #expect(BluetoothTestSupport.clientProof ==
            "e91835cf0637203d20bef9116f13604644e63c3f291b2ee735b9021b440eb36c")
        #expect(BluetoothTestSupport.serverProof ==
            "cdc8f6703a519a8beb6aa73394a9c2e516141f950797f2315e33ddf7642247a2")
    }

    @Test func directionalKeysMatchTheKotlinVector() {
        #expect(BluetoothTestSupport.directionalKeys ==
            "4f14a92c766f2703d75f882c1b5fa8796006b60a4d5e909312bbf75196b7a47c" +
            "c2b9a6ba4c35047b948836b0a9fc0353e8b9961f8974b98dc061ea295ecbe59b")
    }

    @Test func encryptedFrameMatchesTheKotlinVectorAndOpens() throws {
        let result = try BluetoothTestSupport.frameVector()
        #expect(result.hex ==
            "00000026ab06ca194e980e984ff04e614d4fd421b8c27f66a1587921dea382252b781ecca418184d2015")
        #expect(result.kind == 1)
        #expect(result.payloadMatches)
    }

    @Test func tamperingReplayAndTruncationAreRejected() throws {
        #expect(try BluetoothTestSupport.rejectionChecks())
    }

    @Test func keepaliveAndTextBinaryKindsRemainOrdered() throws {
        #expect(try BluetoothTestSupport.orderedKinds() == [1, 2, 3, 4])
    }

    @Test func oversizedFramesAreRejectedBeforeDecryption() {
        #expect(BluetoothTestSupport.oversizeRejected())
    }
}
