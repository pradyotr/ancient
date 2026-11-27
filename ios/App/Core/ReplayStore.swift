import AncientCore
import Foundation
import SwiftUI

/// A replay timeline saved on the phone.
struct SavedReplay: Codable, Identifiable, Hashable {
    var matchId: Int64
    var heroId: Int
    var won: Bool?
    var startTime: Int
    var duration: Int
    var savedAt: Date
    var size: Int64

    var id: Int64 { matchId }
}

/// Downloads timelines from the backend and keeps them (still gzipped) in Application Support.
/// Replays are only fetched when the user taps Download.
@MainActor
final class ReplayStore: ObservableObject {
    static let shared = ReplayStore()

    @Published private(set) var saved: [SavedReplay] = []
    /// Status of replays being prepared on the server, by match id.
    @Published private(set) var progress: [Int64: ReplayStatus] = [:]
    @Published private var polling: Set<Int64> = []

    private static var dir: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let d = base.appendingPathComponent("replays", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    private static var indexURL: URL { dir.appendingPathComponent("index.json") }

    private init() {
        if let d = try? Data(contentsOf: Self.indexURL),
           let list = try? JSONDecoder().decode([SavedReplay].self, from: d) {
            saved = list.sorted { $0.startTime > $1.startTime }
        }
    }

    func fileURL(_ matchID: Int64) -> URL { Self.dir.appendingPathComponent("\(matchID).json.gz") }

    func isSaved(_ matchID: Int64) -> Bool { saved.contains { $0.matchId == matchID } }

    var totalSize: Int64 { saved.reduce(0) { $0 + $1.size } }

    /// Asks the server to prepare the replay, polls until it is ready, then downloads the timeline.
    /// With `force`, a saved replay is downloaded again (the saved copy is kept until the new one arrives).
    func download(matchID: Int64, heroID: Int, won: Bool?, startTime: Int, duration: Int,
                  force: Bool = false, completion: (() -> Void)? = nil) {
        guard !polling.contains(matchID), force || !isSaved(matchID) else { return }
        polling.insert(matchID)
        Task {
            defer { polling.remove(matchID) }
            let api = APIClient()
            do {
                var status = try await api.startReplay(matchID)
                progress[matchID] = status
                while ["queued", "locating", "downloading"].contains(status.state) {
                    try await Task.sleep(nanoseconds: 1_500_000_000)
                    status = try await api.replayStatus(matchID)
                    progress[matchID] = status
                }
                guard status.state == "ready" else { return }
                let data = try await api.replayTimeline(matchID)
                try data.write(to: fileURL(matchID), options: .atomic)
                let entry = SavedReplay(matchId: matchID, heroId: heroID, won: won, startTime: startTime,
                                        duration: duration, savedAt: Date(), size: Int64(data.count))
                saved.removeAll { $0.matchId == matchID }
                saved.append(entry)
                saved.sort { $0.startTime > $1.startTime }
                persist()
                progress[matchID] = nil
                completion?()
            } catch {
                progress[matchID] = ReplayStatus(matchId: matchID, state: "failed", progress: 0,
                                                 message: error.localizedDescription, size: nil)
            }
        }
    }

    func clearStatus(_ matchID: Int64) { progress[matchID] = nil }

    /// Downloads a saved replay again, e.g. to get data added in a newer timeline format.
    func redownload(_ matchID: Int64, completion: @escaping () -> Void) {
        guard let r = saved.first(where: { $0.matchId == matchID }) else { return }
        download(matchID: matchID, heroID: r.heroId, won: r.won, startTime: r.startTime, duration: r.duration,
                 force: true, completion: completion)
    }

    func isDownloading(_ matchID: Int64) -> Bool { polling.contains(matchID) }

    func load(_ matchID: Int64) throws -> ReplayTimeline {
        let gz = try Data(contentsOf: fileURL(matchID))
        return try ReplayTimeline.decode(try Gzip.decompress(gz))
    }

    func delete(_ matchID: Int64) {
        try? FileManager.default.removeItem(at: fileURL(matchID))
        saved.removeAll { $0.matchId == matchID }
        persist()
    }

    func deleteAll() {
        for r in saved { try? FileManager.default.removeItem(at: fileURL(r.matchId)) }
        saved = []
        persist()
    }

    private func persist() {
        if let d = try? JSONEncoder().encode(saved) { try? d.write(to: Self.indexURL, options: .atomic) }
    }
}
