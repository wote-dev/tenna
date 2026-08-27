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
    private var closed = false

    init(_ connection: NWConnection) {
        self.connection = connection
    }

    func start(queue: DispatchQueue) {
        connection.stateUpdateHandler = { [weak self] state in
            guard let self else { return }
            switch state {
            case .ready:
                self.receiveLoop()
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
        connection.cancel()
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
        connection.cancel()
        onClosed?(error)
    }
}
