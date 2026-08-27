import CryptoKit
import Foundation

enum BluetoothCryptoError: LocalizedError {
    case invalid(String)
    case ended

    var errorDescription: String? {
        switch self {
        case .invalid(let message): message
        case .ended: "Bluetooth stream ended"
        }
    }
}

enum BluetoothCrypto {
    static let version: UInt8 = 1
    static let magic = Data("TNBT".utf8)
    static let clientLabel = Data("tennanova-bt-client-v1".utf8)
    static let serverLabel = Data("tennanova-bt-server-v1".utf8)
    static let hkdfInfo = Data("tennanova-bt-v1".utf8)
    static let clientDirection: UInt32 = 0x434C4E54 // CLNT
    static let serverDirection: UInt32 = 0x53525652 // SRVR
    static let maxFrameBytes = Proto.maxImageBytes + 1024

    static func hmac(key: Data, parts: Data...) -> Data {
        let message = parts.reduce(into: Data()) { $0.append($1) }
        return Data(HMAC<SHA256>.authenticationCode(
            for: message, using: SymmetricKey(data: key)
        ))
    }

    static func hkdf(key: Data, salt: Data, info: Data, count: Int) -> Data {
        let derived = HKDF<SHA256>.deriveKey(
            inputKeyMaterial: SymmetricKey(data: key),
            salt: salt,
            info: info,
            outputByteCount: count
        )
        return derived.withUnsafeBytes { Data($0) }
    }

    static func constantTimeEqual(_ lhs: Data, _ rhs: Data) -> Bool {
        guard lhs.count == rhs.count else { return false }
        var difference: UInt8 = 0
        for (a, b) in zip(lhs, rhs) { difference |= a ^ b }
        return difference == 0
    }

    static func uint32(_ value: UInt32) -> Data {
        var big = value.bigEndian
        return withUnsafeBytes(of: &big) { Data($0) }
    }

    static func uint64(_ value: UInt64) -> Data {
        var big = value.bigEndian
        return withUnsafeBytes(of: &big) { Data($0) }
    }
}

/// Stateful directional AES-GCM record codec. A receive sequence advances only on success.
final class BluetoothRecordCodec {
    private let sendKey: SymmetricKey
    private let receiveKey: SymmetricKey
    private let sendDirection: UInt32
    private let receiveDirection: UInt32
    private var sendSequence: UInt64 = 0
    private var receiveSequence: UInt64 = 0

    init(sendKey: Data, receiveKey: Data, sendDirection: UInt32, receiveDirection: UInt32) {
        self.sendKey = SymmetricKey(data: sendKey)
        self.receiveKey = SymmetricKey(data: receiveKey)
        self.sendDirection = sendDirection
        self.receiveDirection = receiveDirection
    }

    func seal(kind: UInt8, payload: Data) throws -> Data {
        guard (1...4).contains(kind), payload.count + 1 <= BluetoothCrypto.maxFrameBytes else {
            throw BluetoothCryptoError.invalid("oversized or invalid Bluetooth record")
        }
        var plaintext = Data([kind])
        plaintext.append(payload)
        let length = plaintext.count + 16
        let sequence = sendSequence
        sendSequence += 1
        let nonce = try AES.GCM.Nonce(data: self.nonce(sendDirection, sequence))
        let box = try AES.GCM.seal(
            plaintext,
            using: sendKey,
            nonce: nonce,
            authenticating: aad(sendDirection, sequence, length)
        )
        var packet = BluetoothCrypto.uint32(UInt32(length))
        packet.append(box.ciphertext)
        packet.append(box.tag)
        return packet
    }

    func open(_ packet: Data) throws -> (UInt8, Data) {
        guard packet.count >= 17, packet.count <= BluetoothCrypto.maxFrameBytes + 16 else {
            throw BluetoothCryptoError.invalid("invalid Bluetooth frame length")
        }
        let sequence = receiveSequence
        let nonce = try AES.GCM.Nonce(data: self.nonce(receiveDirection, sequence))
        let split = packet.count - 16
        let box = try AES.GCM.SealedBox(
            nonce: nonce,
            ciphertext: packet.prefix(split),
            tag: packet.suffix(16)
        )
        let plaintext = try AES.GCM.open(
            box,
            using: receiveKey,
            authenticating: aad(receiveDirection, sequence, packet.count)
        )
        guard let kind = plaintext.first, (1...4).contains(kind) else {
            throw BluetoothCryptoError.invalid("invalid Bluetooth record kind")
        }
        receiveSequence += 1
        return (kind, plaintext.dropFirst())
    }

    private func nonce(_ direction: UInt32, _ sequence: UInt64) -> Data {
        BluetoothCrypto.uint32(direction) + BluetoothCrypto.uint64(sequence)
    }

    private func aad(_ direction: UInt32, _ sequence: UInt64, _ length: Int) -> Data {
        BluetoothCrypto.magic + Data([BluetoothCrypto.version]) +
            BluetoothCrypto.uint32(direction) + BluetoothCrypto.uint64(sequence) +
            BluetoothCrypto.uint32(UInt32(length))
    }
}
