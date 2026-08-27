import Foundation

/// One connected Android device over any message-preserving transport.
final class PeerSession {

    let id = UUID()
    private let connection: FramedConnection
    private let queue: DispatchQueue

    /// A decoded text message: the envelope plus the raw bytes so the handler can
    /// decode the concrete type it wants.
    var onMessage: ((Envelope, Data) -> Void)?
    var onBinary: ((Data) -> Void)?
    var onReady: (() -> Void)?
    var onClosed: ((Error?) -> Void)?

    private var closed = false

    init(connection: FramedConnection, queue: DispatchQueue) {
        self.connection = connection
        self.queue = queue
    }

    func start() {
        connection.onReady = { [weak self] in
            guard let self else { return }
            Log.info("peer \(self.id.uuidString.prefix(8)) ready")
            self.onReady?()
        }
        connection.onFrame = { [weak self] kind, data in self?.receive(kind, data: data) }
        connection.onClosed = { [weak self] error in self?.finish(error) }
        connection.start(queue: queue)
    }

    func close() {
        guard !closed else { return }
        connection.close()
    }

    // MARK: - Sending

    /// `then` runs once the frame has been handed to the transport, successfully or not.
    ///
    /// Any caller that closes straight after sending *must* use it. `close()` cancels the
    /// connection synchronously on `queue`, while the frame is only queued on it, so a
    /// plain `send` followed by `close` is cancelled before it ever leaves the Mac — which
    /// is exactly how every `hello.nack` used to be lost.
    func send<T: Encodable>(_ message: T, then: (() -> Void)? = nil) {
        do {
            let data = try Wire.encode(message)
            queue.async { [weak self] in
                self?.sendFrame(data, kind: .text, then: then)
            }
        } catch {
            Log.error("encode failed: \(error.localizedDescription)")
            then?()
        }
    }

    func sendBinary(_ data: Data) {
        queue.async { [weak self] in
            self?.sendFrame(data, kind: .binary)
        }
    }

    /// Queues a metadata frame and its binary body as one indivisible pair. Other
    /// producers (notification icons, clipboard images and file chunks) cannot interleave
    /// them, which is what lets a receiver attribute a binary frame to the header before
    /// it without any id inside the frame itself.
    ///
    /// `then` fires once the body has been handed to the transport. A file transfer sends
    /// its next chunk from there: it is the only backpressure signal `NWConnection`
    /// offers, and without it a whole file is queued into memory at once.
    func sendBinary<T: Encodable>(header: T, data: Data, then: (() -> Void)? = nil) {
        do {
            let encoded = try Wire.encode(header)
            queue.async { [weak self] in
                guard let self else { return }
                self.sendFrame(encoded, kind: .text)
                self.sendFrame(data, kind: .binary, then: then)
            }
        } catch {
            Log.error("binary header encode failed: \(error.localizedDescription)")
            then?()
        }
    }

    private func sendFrame(_ data: Data, kind: FrameKind,
                           then: (() -> Void)? = nil) {
        connection.send(data, kind: kind) { [weak self] error in
            if let error {
                Log.warn("send failed: \(error.localizedDescription)")
                self?.finish(error)
            }
            then?()
        }
    }

    // MARK: - Receiving

    private func receive(_ kind: FrameKind, data: Data) {
        switch kind {
        case .ping, .pong:
            break
        case .text:
            if let env = Wire.peek(data) {
                guard env.v == Proto.version else {
                    Log.warn("dropping message with unsupported version \(env.v)")
                    return
                }
                onMessage?(env, data)
            } else {
                Log.warn("received a text frame that isn't valid protocol JSON")
            }
        case .binary:
            onBinary?(data)
        }
    }

    private func finish(_ error: Error?) {
        guard !closed else { return }
        closed = true
        if let error {
            Log.warn("peer \(id.uuidString.prefix(8)) closed: \(error.localizedDescription)")
        } else {
            Log.info("peer \(id.uuidString.prefix(8)) closed")
        }
        connection.close()
        onClosed?(error)
    }
}
