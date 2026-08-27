import Foundation
@testable import TennaNova

enum BluetoothTestSupport {
    private static let psk = Data((0..<32).map(UInt8.init))
    private static let clientNonce = Data((32..<64).map(UInt8.init))
    private static let serverNonce = Data((64..<96).map(UInt8.init))
    private static let spki = Data((96..<128).map(UInt8.init))

    static var clientProof: String {
        BluetoothCrypto.hmac(
            key: psk, parts: BluetoothCrypto.clientLabel, clientNonce, spki
        ).hex
    }

    static var serverProof: String {
        BluetoothCrypto.hmac(
            key: psk,
            parts: BluetoothCrypto.serverLabel, clientNonce, serverNonce, spki
        ).hex
    }

    static var directionalKeys: String {
        BluetoothCrypto.hkdf(
            key: psk,
            salt: clientNonce + serverNonce,
            info: BluetoothCrypto.hkdfInfo,
            count: 64
        ).hex
    }

    static func frameVector() throws -> (hex: String, kind: UInt8, payloadMatches: Bool) {
        let other = Data((32..<64).map(UInt8.init))
        let sender = BluetoothRecordCodec(
            sendKey: psk, receiveKey: other,
            sendDirection: BluetoothCrypto.clientDirection,
            receiveDirection: BluetoothCrypto.serverDirection
        )
        let receiver = BluetoothRecordCodec(
            sendKey: other, receiveKey: psk,
            sendDirection: BluetoothCrypto.serverDirection,
            receiveDirection: BluetoothCrypto.clientDirection
        )
        let payload = Data(#"{"v":1,"type":"ping"}"#.utf8)
        let frame = try sender.seal(kind: 1, payload: payload)
        let opened = try receiver.open(frame.dropFirst(4))
        return (frame.hex, opened.0, opened.1 == payload)
    }

    static func rejectionChecks() throws -> Bool {
        let sender = BluetoothRecordCodec(
            sendKey: psk, receiveKey: psk, sendDirection: 1, receiveDirection: 2
        )
        let receiver = BluetoothRecordCodec(
            sendKey: psk, receiveKey: psk, sendDirection: 2, receiveDirection: 1
        )
        let frame = try sender.seal(kind: 2, payload: Data([1, 2, 3]))
        let packet = Data(frame.dropFirst(4))
        var tampered = packet
        tampered[tampered.index(before: tampered.endIndex)] ^= 1
        guard rejects({ try receiver.open(tampered) }) else { return false }
        guard try receiver.open(packet).0 == 2 else { return false }
        return rejects({ try receiver.open(packet) }) &&
            rejects({ try receiver.open(packet.prefix(8)) })
    }

    static func orderedKinds() throws -> [UInt8] {
        let sender = BluetoothRecordCodec(
            sendKey: psk, receiveKey: psk, sendDirection: 7, receiveDirection: 8
        )
        let receiver = BluetoothRecordCodec(
            sendKey: psk, receiveKey: psk, sendDirection: 8, receiveDirection: 7
        )
        let records: [(UInt8, Data)] = [
            (1, Data("header".utf8)), (2, Data([9])), (3, Data()), (4, Data())
        ]
        return try records.map { kind, payload in
            try receiver.open(sender.seal(kind: kind, payload: payload).dropFirst(4)).0
        }
    }

    static func oversizeRejected() -> Bool {
        let receiver = BluetoothRecordCodec(
            sendKey: psk, receiveKey: psk, sendDirection: 1, receiveDirection: 2
        )
        return rejects {
            try receiver.open(Data(count: BluetoothCrypto.maxFrameBytes + 17))
        }
    }

    private static func rejects(_ work: () throws -> Any) -> Bool {
        do { _ = try work(); return false } catch { return true }
    }
}

private extension Data {
    var hex: String {
        let digits = Array("0123456789abcdef")
        return map { String(digits[Int($0 >> 4)]) + String(digits[Int($0 & 0x0f)]) }.joined()
    }
}
