import CoreBluetooth
import Foundation
import Security

enum BluetoothServerStatus: Equatable {
    case starting
    case ready
    case unauthorized
    case poweredOff
    case unavailable
    case failed(String)

    var label: String {
        switch self {
        case .starting: "Starting Bluetooth…"
        case .ready: "Bluetooth ready — nearby phones can connect directly"
        case .unauthorized: "Bluetooth permission is required"
        case .poweredOff: "Bluetooth is off"
        case .unavailable: "Bluetooth is unavailable on this Mac"
        case .failed(let reason): "Bluetooth unavailable — \(reason)"
        }
    }

    /// The short form, for a `Form` row already labelled "Bluetooth". See
    /// `USBBridgeStatus.summary`.
    var summary: String {
        switch self {
        case .starting:     return "Starting…"
        case .ready:        return "Ready"
        case .unauthorized: return "Needs permission"
        case .poweredOff:   return "Off"
        case .unavailable:  return "Unavailable"
        case .failed:       return "Failed"
        }
    }

    var isReady: Bool { self == .ready }
}

/// Advertises the pinned Mac identity and a dynamically allocated LE L2CAP channel.
final class BluetoothPeripheral: NSObject, CBPeripheralManagerDelegate {
    static let serviceUUID = CBUUID(string: "7A6E4E4F-5641-4C41-4E2D-42544C453031")
    static let metadataUUID = CBUUID(string: "7A6E4E4F-5641-4C41-4E2D-4D4554413031")

    var onStatus: ((BluetoothServerStatus) -> Void)?
    var onConnection: ((FramedConnection) -> Void)?

    private let queue = DispatchQueue(label: "com.tennanova.bluetooth")
    private let spki: Data
    private let credential: (UInt8) -> Data?
    private var manager: CBPeripheralManager?
    private var psm: CBL2CAPPSM?
    private var metadata = Data()
    private var status: BluetoothServerStatus = .starting

    init?(spkiHash: String, credential: @escaping (UInt8) -> Data?) {
        guard let spki = Data(base64Encoded: spkiHash), spki.count == 32 else { return nil }
        self.spki = spki
        self.credential = credential
        super.init()
    }

    func start() {
        emit(.starting)
        manager = CBPeripheralManager(delegate: self, queue: queue)
    }

    func stop() {
        queue.async { [weak self] in
            guard let self, let manager else { return }
            manager.stopAdvertising()
            manager.removeAllServices()
            if let psm { manager.unpublishL2CAPChannel(psm) }
            self.psm = nil
            self.manager = nil
        }
    }

    func ensureAdvertising() {
        queue.async { [weak self] in
            guard let self, let manager = self.manager, manager.state == .poweredOn else { return }
            if self.psm == nil {
                manager.publishL2CAPChannel(withEncryption: false)
            } else if !manager.isAdvertising {
                manager.startAdvertising([
                    CBAdvertisementDataServiceUUIDsKey: [Self.serviceUUID],
                    CBAdvertisementDataLocalNameKey: "Tennanova"
                ])
            }
        }
    }

    func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
        switch peripheral.state {
        case .poweredOn:
            if psm == nil { peripheral.publishL2CAPChannel(withEncryption: false) }
            else if !peripheral.isAdvertising {
                peripheral.startAdvertising([
                    CBAdvertisementDataServiceUUIDsKey: [Self.serviceUUID],
                    CBAdvertisementDataLocalNameKey: "Tennanova"
                ])
            }
        case .unauthorized:
            psm = nil
            metadata = Data()
            emit(.unauthorized)
        case .poweredOff:
            // macOS drops published L2CAP channels and GATT services when Bluetooth powers
            // off or resets. Clearing `psm` ensures `.poweredOn` re-publishes and advertises.
            psm = nil
            metadata = Data()
            emit(.poweredOff)
        case .unsupported:
            emit(.unavailable)
        case .resetting, .unknown:
            psm = nil
            metadata = Data()
            emit(.starting)
        @unknown default: emit(.unavailable)
        }
    }

    func peripheralManager(_ peripheral: CBPeripheralManager,
                           didPublishL2CAPChannel PSM: CBL2CAPPSM,
                           error: (any Error)?) {
        if let error {
            emit(.failed(error.localizedDescription))
            return
        }
        psm = PSM
        metadata = Data([BluetoothCrypto.version, UInt8(PSM >> 8), UInt8(PSM & 0xff)]) + spki
        let characteristic = CBMutableCharacteristic(
            type: Self.metadataUUID,
            properties: [.read],
            value: metadata,
            permissions: [.readable]
        )
        let service = CBMutableService(type: Self.serviceUUID, primary: true)
        service.characteristics = [characteristic]
        peripheral.add(service)
    }

    func peripheralManager(_ peripheral: CBPeripheralManager,
                           didAdd service: CBService,
                           error: (any Error)?) {
        if let error {
            emit(.failed(error.localizedDescription))
            return
        }
        peripheral.startAdvertising([
            CBAdvertisementDataServiceUUIDsKey: [Self.serviceUUID],
            CBAdvertisementDataLocalNameKey: "Tennanova"
        ])
    }

    func peripheralManagerDidStartAdvertising(_ peripheral: CBPeripheralManager,
                                              error: (any Error)?) {
        if let error { emit(.failed(error.localizedDescription)) }
        else { emit(.ready) }
    }

    func peripheralManager(_ peripheral: CBPeripheralManager,
                           didOpen channel: CBL2CAPChannel?,
                           error: (any Error)?) {
        if let error {
            Log.warn("Bluetooth channel failed: \(error.localizedDescription)")
            return
        }
        guard let channel else { return }
        onConnection?(BluetoothStreamConnection(
            channel: channel,
            spki: spki,
            credential: credential
        ))
    }

    private func emit(_ next: BluetoothServerStatus) {
        guard status != next else { return }
        status = next
        onStatus?(next)
    }
}

/// Authenticates and frames one CoreBluetooth L2CAP stream with AES-256-GCM.
private final class BluetoothStreamConnection: FramedConnection {
    var onReady: (() -> Void)?
    var onFrame: ((FrameKind, Data) -> Void)?
    var onClosed: ((Error?) -> Void)?

    private let channel: CBL2CAPChannel
    private let spki: Data
    private let credential: (UInt8) -> Data?
    private let writeQueue = DispatchQueue(label: "com.tennanova.bluetooth.write")
    private let lock = NSLock()
    private var eventQueue: DispatchQueue?
    private var codec: BluetoothRecordCodec?
    private var closed = false
    private var ready = false
    private var lastInbound = DispatchTime.now()

    init(channel: CBL2CAPChannel, spki: Data, credential: @escaping (UInt8) -> Data?) {
        self.channel = channel
        self.spki = spki
        self.credential = credential
    }

    func start(queue: DispatchQueue) {
        eventQueue = queue
        channel.inputStream.open()
        channel.outputStream.open()
        queue.asyncAfter(deadline: .now() + 10) { [weak self] in
            guard let self, !self.ready else { return }
            self.finish(BluetoothCryptoError.invalid("Bluetooth handshake timed out"))
        }
        Thread { [weak self] in self?.authenticateAndRead() }.start()
    }

    func close() { finish(nil) }

    func send(_ data: Data, kind: FrameKind, completion: @escaping (Error?) -> Void) {
        let recordKind: UInt8 = switch kind {
        case .text: 1
        case .binary: 2
        case .ping: 3
        case .pong: 4
        }
        writeQueue.async { [weak self] in
            guard let self else { return }
            do {
                guard let codec = self.codec else {
                    throw BluetoothCryptoError.invalid("Bluetooth session is not ready")
                }
                try self.writeAll(codec.seal(kind: recordKind, payload: data))
                self.eventQueue?.async { completion(nil) }
            } catch {
                self.eventQueue?.async { completion(error) }
                self.finish(error)
            }
        }
    }

    private func authenticateAndRead() {
        do {
            let request = try readExactly(70)
            guard request.prefix(4) == BluetoothCrypto.magic,
                  request[4] == BluetoothCrypto.version else {
                throw BluetoothCryptoError.invalid("unsupported Bluetooth handshake")
            }
            let kind = request[5]
            guard let key = credential(kind), key.count == 32 else {
                throw BluetoothCryptoError.invalid("unknown Bluetooth credential")
            }
            let clientNonce = request.subdata(in: 6..<38)
            let proof = request.subdata(in: 38..<70)
            let expected = BluetoothCrypto.hmac(
                key: key, parts: BluetoothCrypto.clientLabel, clientNonce, spki
            )
            guard BluetoothCrypto.constantTimeEqual(proof, expected) else {
                throw BluetoothCryptoError.invalid("Bluetooth authentication failed")
            }
            var serverNonce = Data(count: 32)
            let result = serverNonce.withUnsafeMutableBytes {
                SecRandomCopyBytes(kSecRandomDefault, 32, $0.baseAddress!)
            }
            guard result == errSecSuccess else {
                throw BluetoothCryptoError.invalid("could not generate Bluetooth nonce")
            }
            let serverProof = BluetoothCrypto.hmac(
                key: key,
                parts: BluetoothCrypto.serverLabel, clientNonce, serverNonce, spki
            )
            try writeAll(serverNonce + serverProof)
            let material = BluetoothCrypto.hkdf(
                key: key,
                salt: clientNonce + serverNonce,
                info: BluetoothCrypto.hkdfInfo,
                count: 64
            )
            codec = BluetoothRecordCodec(
                sendKey: material.subdata(in: 32..<64),
                receiveKey: material.subdata(in: 0..<32),
                sendDirection: BluetoothCrypto.serverDirection,
                receiveDirection: BluetoothCrypto.clientDirection
            )
            ready = true
            noteInboundActivity()
            eventQueue?.async { [weak self] in self?.onReady?() }
            scheduleKeepalive()
            try readRecords()
        } catch {
            finish(error)
        }
    }

    private func readRecords() throws {
        while !isClosed {
            let lengthData = try readExactly(4)
            let length = lengthData.reduce(UInt32(0)) { ($0 << 8) | UInt32($1) }
            guard length >= 17, length <= UInt32(BluetoothCrypto.maxFrameBytes + 16) else {
                throw BluetoothCryptoError.invalid("invalid Bluetooth frame length")
            }
            guard let codec else { throw BluetoothCryptoError.invalid("missing record codec") }
            let (kind, payload) = try codec.open(readExactly(Int(length)))
            switch kind {
            case 1: eventQueue?.async { [weak self] in self?.onFrame?(.text, payload) }
            case 2: eventQueue?.async { [weak self] in self?.onFrame?(.binary, payload) }
            case 3: send(Data(), kind: .pong) { _ in }
            case 4: break
            default: throw BluetoothCryptoError.invalid("invalid Bluetooth record kind")
            }
        }
    }

    private func scheduleKeepalive() {
        eventQueue?.asyncAfter(deadline: .now() + 20) { [weak self] in
            guard let self, !self.isClosed else { return }
            if self.inboundIdleNanoseconds > 60_000_000_000 {
                self.finish(BluetoothCryptoError.invalid("Bluetooth keepalive timed out"))
                return
            }
            self.send(Data(), kind: .ping) { _ in }
            self.scheduleKeepalive()
        }
    }

    private func readExactly(_ count: Int) throws -> Data {
        var result = Data(count: count)
        var offset = 0
        while offset < count && !isClosed {
            let read = result.withUnsafeMutableBytes { raw in
                channel.inputStream.read(
                    raw.baseAddress!.advanced(by: offset).assumingMemoryBound(to: UInt8.self),
                    maxLength: count - offset
                )
            }
            if read < 0 { throw channel.inputStream.streamError ?? BluetoothCryptoError.ended }
            if read == 0 { Thread.sleep(forTimeInterval: 0.005); continue }
            offset += read
            // A clipboard image is one encrypted record. Progress inside that record is
            // live traffic too; waiting for the whole image before moving the keepalive
            // clock disconnected slow but healthy Bluetooth transfers at 60 seconds.
            noteInboundActivity()
        }
        if offset != count { throw BluetoothCryptoError.ended }
        return result
    }

    private func writeAll(_ data: Data) throws {
        var offset = 0
        while offset < data.count && !isClosed {
            let written = data.withUnsafeBytes { raw in
                channel.outputStream.write(
                    raw.baseAddress!.advanced(by: offset).assumingMemoryBound(to: UInt8.self),
                    maxLength: data.count - offset
                )
            }
            if written < 0 { throw channel.outputStream.streamError ?? BluetoothCryptoError.ended }
            if written == 0 { Thread.sleep(forTimeInterval: 0.005); continue }
            offset += written
        }
        if offset != data.count { throw BluetoothCryptoError.ended }
    }

    private var isClosed: Bool {
        lock.lock(); defer { lock.unlock() }
        return closed
    }

    private func noteInboundActivity() {
        lock.lock()
        lastInbound = .now()
        lock.unlock()
    }

    private var inboundIdleNanoseconds: UInt64 {
        let now = DispatchTime.now().uptimeNanoseconds
        lock.lock()
        let last = lastInbound.uptimeNanoseconds
        lock.unlock()
        return now >= last ? now - last : 0
    }

    private func finish(_ error: Error?) {
        lock.lock()
        if closed { lock.unlock(); return }
        closed = true
        lock.unlock()
        channel.inputStream.close()
        channel.outputStream.close()
        eventQueue?.async { [weak self] in self?.onClosed?(error) }
    }
}
