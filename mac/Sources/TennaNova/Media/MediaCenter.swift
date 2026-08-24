import Foundation
import Observation

/// The Android session currently represented on this Mac. It is deliberately transient:
/// a disconnected phone cannot still have working buttons here.
struct MirroredMedia: Identifiable, Equatable {
    var id: String { sessionId }
    var sessionId: String
    var pkg: String
    var appLabel: String
    var appIconHash: String?
    var artworkHash: String?
    var title: String?
    var artist: String?
    var album: String?
    var playback: MediaPlaybackKind
    var positionMs: Int64?
    var durationMs: Int64?
    var speed: Double
    var actions: Set<MediaActionKind>
    var receivedAt: Date
    var failure: String?

    init(_ message: MediaStateMessage, at now: Date = Date()) {
        sessionId = message.sessionId
        pkg = message.pkg
        appLabel = message.appLabel
        appIconHash = message.appIconHash
        artworkHash = message.artworkHash
        title = message.title?.nilIfBlank
        artist = message.artist?.nilIfBlank
        album = message.album?.nilIfBlank
        playback = MediaPlaybackKind(rawValue: message.state) ?? .stopped
        positionMs = message.positionMs
        durationMs = message.durationMs
        speed = message.speed ?? 0
        actions = Set(message.actions.compactMap(MediaActionKind.init(rawValue:)))
        receivedAt = now
        failure = nil
    }

    var displayTitle: String { title ?? appLabel }

    var displaySubtitle: String {
        if let artist { return artist }
        if let album { return album }
        return appLabel
    }

    var isPlaying: Bool { playback == .playing || playback == .buffering }
    var canPlay: Bool { actions.contains(.play) }
    var canPause: Bool { actions.contains(.pause) }
    var canPrevious: Bool { actions.contains(.previous) }
    var canNext: Bool { actions.contains(.next) }
    var canSeek: Bool {
        actions.contains(.seek) && positionMs != nil && durationMs.map { $0 > 0 } == true
    }

    /// Advances the position from the receive anchor without asking the phone once a second.
    /// Buffering is held still: Android will publish a fresh anchor when playback resumes.
    func position(at now: Date = Date()) -> Int64? {
        guard var value = positionMs else { return nil }
        if playback == .playing && speed != 0 {
            let elapsedMs = now.timeIntervalSince(receivedAt) * 1_000 * speed
            value += Int64(elapsedMs.rounded())
        }
        value = max(0, value)
        if let durationMs { value = min(value, durationMs) }
        return value
    }
}

/// Pure reducer for media snapshots and command results.
struct MediaLog: Equatable {
    private struct Pending: Equatable {
        var sessionId: String
        var action: MediaActionKind
    }

    private(set) var current: MirroredMedia?
    private var pending: [String: Pending] = [:]

    mutating func apply(_ message: MediaStateMessage, at now: Date = Date()) {
        let changedSession = current?.sessionId != message.sessionId
        current = MirroredMedia(message, at: now)
        if changedSession { pending.removeAll() }
    }

    mutating func clear() {
        current = nil
        pending.removeAll()
    }

    mutating func began(clientId: String, action: MediaActionKind) {
        guard let current else { return }
        pending[clientId] = Pending(sessionId: current.sessionId, action: action)
    }

    mutating func failedToSend(clientId: String, message: String) {
        guard let command = pending.removeValue(forKey: clientId),
              command.sessionId == current?.sessionId else { return }
        current?.failure = message
    }

    mutating func apply(_ result: MediaCommandResult) {
        guard let command = pending.removeValue(forKey: result.clientId),
              command.sessionId == result.sessionId,
              command.action.rawValue == result.action,
              current?.sessionId == result.sessionId else { return }
        if !result.ok {
            current?.failure = result.error?.nilIfBlank ?? "The phone could not control this player."
        }
    }
}

@MainActor
@Observable
final class MediaCenter {
    private(set) var log = MediaLog()

    nonisolated init() {}

    var current: MirroredMedia? { log.current }

    nonisolated func apply(_ message: MediaStateMessage) {
        onMain { self.log.apply(message) }
    }

    nonisolated func apply(_ result: MediaCommandResult) {
        onMain { self.log.apply(result) }
    }

    nonisolated func clear() {
        onMain { self.log.clear() }
    }

    func began(clientId: String, action: MediaActionKind) {
        log.began(clientId: clientId, action: action)
    }

    func failedToSend(clientId: String, message: String) {
        log.failedToSend(clientId: clientId, message: message)
    }

    private nonisolated func onMain(_ work: @escaping @MainActor () -> Void) {
        DispatchQueue.main.async { MainActor.assumeIsolated(work) }
    }
}

private extension String {
    var nilIfBlank: String? {
        let value = trimmingCharacters(in: .whitespacesAndNewlines)
        return value.isEmpty ? nil : value
    }
}
