import Foundation
import AppKit

/// Content-addressed store of the PNGs the phone sends — app icons, contact photos and
/// media artwork alike. Each one crosses the wire once, ever.
///
/// `Sendable` by inspection rather than by construction: every stored property is a
/// `let`, and the only shared mutable thing it touches is the filesystem, which it writes
/// atomically. It has always been used from several queues at once.
final class IconCache: @unchecked Sendable {

    private let dir: URL

    init() {
        let base = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        dir = base.appendingPathComponent("com.tennanova.mac/icons", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    }

    private func url(for hash: String) -> URL {
        // Hashes come off the wire — keep them to hex so they can't escape the directory.
        let safe = hash.filter { $0.isHexDigit }
        return dir.appendingPathComponent("\(safe).png")
    }

    func has(_ hash: String) -> Bool {
        FileManager.default.fileExists(atPath: url(for: hash).path)
    }

    func store(_ data: Data, hash: String) {
        try? data.write(to: url(for: hash), options: .atomic)
    }

    func image(for hash: String) -> NSImage? {
        let url = url(for: hash)
        guard FileManager.default.fileExists(atPath: url.path) else { return nil }
        return NSImage(contentsOf: url)
    }

    /// Bounds the directory, which was unbounded — every distinct app icon the phone has
    /// ever sent stayed forever. Contact photos and album artwork make that materially
    /// worse: there can be one per sender and one per track, at larger dimensions.
    func prune(keeping limit: Int = 512) {
        let keys: [URLResourceKey] = [.contentAccessDateKey, .isRegularFileKey]
        guard let files = try? FileManager.default.contentsOfDirectory(
            at: dir, includingPropertiesForKeys: keys
        ), files.count > limit else { return }

        let byAge = files.sorted {
            let a = (try? $0.resourceValues(forKeys: [.contentAccessDateKey]))?.contentAccessDate
            let b = (try? $1.resourceValues(forKeys: [.contentAccessDateKey]))?.contentAccessDate
            return (a ?? .distantPast) < (b ?? .distantPast)
        }
        for url in byAge.prefix(files.count - limit) {
            try? FileManager.default.removeItem(at: url)
        }
    }

    /// UNNotificationAttachment *moves* the file it is handed into its own data store,
    /// so hand it a throwaway copy and keep the cached original.
    func temporaryCopy(of hash: String) -> URL? {
        let source = url(for: hash)
        guard FileManager.default.fileExists(atPath: source.path) else { return nil }
        let tmp = URL(fileURLWithPath: NSTemporaryDirectory())
            .appendingPathComponent("tenna-icon-\(UUID().uuidString).png")
        do {
            try FileManager.default.copyItem(at: source, to: tmp)
            return tmp
        } catch {
            return nil
        }
    }
}
