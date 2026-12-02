import Foundation
import Network

enum FrameKind {
    case text
    case binary
    case ping
    case pong
}

/// A message-preserving carrier for the Tennanova application protocol.
protocol FramedConnection: AnyObject {
    var onReady: (() -> Void)? { get set }
    var onFrame: ((FrameKind, Data) -> Void)? { get set }
    var onClosed: ((Error?) -> Void)? { get set }

    func start(queue: DispatchQueue)
    func close()
    func send(_ data: Data, kind: FrameKind, completion: @escaping (Error?) -> Void)
}

/// TLS-pinned WebSocket transport used by LAN and the ADB reverse tunnel.
final class WebSocketFramedConnection: FramedConnection {
    var onReady: (() -> Void)?
    var onFrame: ((FrameKind, Data) -> Void)?
    var onClosed: ((Error?) -> Void)?

    private let connection: NWConnection
    private var queue: DispatchQueue?
    private var closed = false
    private var keepaliveTimer: DispatchSourceTimer?
    private var awaitingPong = false

    init(_ connection: NWConnection) {
        self.connection = connection
    }

    func start(queue: DispatchQueue) {
        self.queue = queue
        connection.stateUpdateHandler = { [weak self] state in
            guard let self else { return }
            switch state {
            case .ready:
                self.receiveLoop()
                self.startKeepalive(on: queue)
                self.onReady?()
            case .failed(let error):
                self.finish(error)
            case .cancelled:
                self.finish(nil)
            default:
                break
            }
        }
        connection.start(queue: queue)
    }

    func close() {
        finish(nil)
    }

    private func startKeepalive(on queue: DispatchQueue) {
        keepaliveTimer?.cancel()
        let timer = DispatchSource.makeTimerSource(queue: queue)
        timer.schedule(deadline: .now() + 25, repeating: 25, leeway: .seconds(2))
        timer.setEventHandler { [weak self] in
            self?.sendKeepalivePing(on: queue)
        }
        keepaliveTimer = timer
        timer.resume()
    }

    private func sendKeepalivePing(on queue: DispatchQueue) {
        guard !closed else { return }
        if awaitingPong {
            Log.warn("WebSocket peer missed keepalive pong; closing stale connection")
            finish(NWError.posix(.ETIMEDOUT))
            return
        }
        awaitingPong = true
        let metadata = NWProtocolWebSocket.Metadata(opcode: .ping)
        metadata.setPongHandler(queue) { [weak self] error in
            guard let self, !self.closed else { return }
            if let error {
                self.finish(error)
            } else {
                self.awaitingPong = false
            }
        }
        let context = NWConnection.ContentContext(identifier: "keepalive-ping", metadata: [metadata])
        connection.send(content: Data(), contentContext: context, isComplete: true,
                        completion: .contentProcessed { [weak self] error in
                            if let error { self?.finish(error) }
                        })
    }

    func send(_ data: Data, kind: FrameKind, completion: @escaping (Error?) -> Void) {
        let opcode: NWProtocolWebSocket.Opcode = switch kind {
        case .text: .text
        case .binary: .binary
        case .ping: .ping
        case .pong: .pong
        }
        let metadata = NWProtocolWebSocket.Metadata(opcode: opcode)
        let context = NWConnection.ContentContext(identifier: "frame", metadata: [metadata])
        connection.send(content: data, contentContext: context, isComplete: true,
                        completion: .contentProcessed(completion))
    }

    private func receiveLoop() {
        connection.receiveMessage { [weak self] data, context, _, error in
            guard let self else { return }
            if let error {
                self.finish(error)
                return
            }
            let opcode = (context?.protocolMetadata(definition: NWProtocolWebSocket.definition)
                          as? NWProtocolWebSocket.Metadata)?.opcode
            if opcode == .close {
                self.finish(nil)
                return
            }
            let kind: FrameKind? = switch opcode {
            case .text: .text
            case .binary: .binary
            case .ping: .ping
            case .pong: .pong
            default: nil
            }
            if let kind { self.onFrame?(kind, data ?? Data()) }
            self.receiveLoop()
        }
    }

    private func finish(_ error: Error?) {
        guard !closed else { return }
        closed = true
        keepaliveTimer?.cancel()
        keepaliveTimer = nil
        connection.cancel()
        onClosed?(error)
    }
}
