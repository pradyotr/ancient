import AVFoundation
import Foundation
import SwiftUI

/// Plays voice lines. Lines are streamed; favourites are saved to disk so they play offline.
@MainActor
final class VoicePlayer: ObservableObject {
    static let shared = VoicePlayer()

    @Published private(set) var playingURL: String?
    @Published private(set) var favorites: [FavoriteLine] = []

    private var player: AVPlayer?
    private var endObserver: NSObjectProtocol?

    struct FavoriteLine: Codable, Hashable, Identifiable {
        var hero: String
        var text: String
        var url: String
        var id: String { url }
    }

    private static var dir: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let d = base.appendingPathComponent("voicelines", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    private static var indexURL: URL { dir.appendingPathComponent("favorites.json") }

    private init() {
        if let d = try? Data(contentsOf: Self.indexURL),
           let list = try? JSONDecoder().decode([FavoriteLine].self, from: d) {
            favorites = list
        }
    }

    private func localFile(_ url: String) -> URL {
        var name = String(url.hashValue, radix: 16)
        if let u = URL(string: url) {
            // e.g. ".../Vo_axe_axe_spawn_01.mp3/revision/latest?cb=..."
            if let comp = u.pathComponents.first(where: { $0.hasSuffix(".mp3") }) { name = comp }
        }
        return Self.dir.appendingPathComponent(name)
    }

    func toggle(_ url: String) {
        if playingURL == url {
            stop()
        } else {
            play(url)
        }
    }

    func play(_ url: String) {
        stop()
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .default)
        try? AVAudioSession.sharedInstance().setActive(true)
        let local = localFile(url)
        let source: URL
        if FileManager.default.fileExists(atPath: local.path) {
            source = local
        } else if let remote = URL(string: url) {
            source = remote
        } else {
            return
        }
        let item = AVPlayerItem(url: source)
        let p = AVPlayer(playerItem: item)
        player = p
        playingURL = url
        endObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main
        ) { [weak self] _ in
            Task { @MainActor in self?.playingURL = nil }
        }
        p.play()
    }

    func stop() {
        player?.pause()
        player = nil
        playingURL = nil
        if let o = endObserver { NotificationCenter.default.removeObserver(o) }
        endObserver = nil
    }

    func isFavorite(_ url: String) -> Bool { favorites.contains { $0.url == url } }

    func toggleFavorite(hero: String, line: Voiceline) {
        if isFavorite(line.url) {
            favorites.removeAll { $0.url == line.url }
            try? FileManager.default.removeItem(at: localFile(line.url))
            persist()
            return
        }
        favorites.append(FavoriteLine(hero: hero, text: line.text, url: line.url))
        persist()
        let dest = localFile(line.url)
        guard let remote = URL(string: line.url) else { return }
        Task {
            if let (data, _) = try? await URLSession.shared.data(from: remote) {
                try? data.write(to: dest, options: .atomic)
            }
        }
    }

    var storageSize: Int64 { DiskCache.folderSize(Self.dir) }

    private func persist() {
        if let d = try? JSONEncoder().encode(favorites) { try? d.write(to: Self.indexURL, options: .atomic) }
    }
}
