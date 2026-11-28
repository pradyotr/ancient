import AncientCore
import Foundation
import SwiftUI

/// Playback state shared by the SpriteKit scene and the SwiftUI overlay.
/// The scene advances `time` every frame; `clock` is the published copy for the UI, updated ~10x a second
/// so SwiftUI doesn't re-render at 60 fps. Everything runs on the main thread (SpriteKit calls
/// update(_:) there); it isn't marked @MainActor because SKScene's overrides are not isolated.
final class ReplayController: ObservableObject {
    let playback: Playback

    /// Current replay time (game clock). Written by the scene every frame.
    var time: Double
    @Published private(set) var clock: Double
    @Published var isPlaying = false
    @Published var speed: Double = 4
    /// Index into timeline.players of the selected hero.
    @Published var selected: Int?
    /// When true the camera follows the selected hero.
    @Published var following = false
    @Published var showCreeps = true
    @Published var showWards = true
    @Published var showSpells = true

    /// Multi-kill and kill-streak announcements to show now. The overlay removes each one when it is done.
    @Published var banners: [StreakBanner] = []
    private var nextBannerID = 0

    struct StreakBanner: Identifiable {
        let id: Int
        let event: ReplayEvent
    }

    /// Set when the UI wants the camera to jump somewhere (world coordinates).
    var pendingCameraTarget: CGPoint?
    private var lastPublish: Double = -.infinity

    static let speeds: [Double] = [0.5, 1, 2, 4, 8, 16, 32]

    init(timeline: ReplayTimeline) {
        playback = Playback(timeline)
        // Start at the horn if the replay includes pre-game.
        let start = max(timeline.start, min(0, timeline.end))
        time = start
        clock = start
    }

    var timeline: ReplayTimeline { playback.timeline }

    /// Called by the scene each frame.
    func advance(by dt: Double) {
        guard isPlaying else { return }
        let prev = time
        time = min(time + dt * speed, playback.end)
        // Announce streaks that playback just passed (not ones skipped over by a seek).
        if time - prev >= 0, time - prev <= 30 {
            for e in playback.events(from: prev, to: time) where e.isStreak && Streaks.name(e) != nil {
                banners.append(StreakBanner(id: nextBannerID, event: e))
                nextBannerID += 1
                if banners.count > 3 { banners.removeFirst(banners.count - 3) }
            }
        }
        if time >= playback.end { isPlaying = false }
        publishIfNeeded()
    }

    func publishIfNeeded(force: Bool = false) {
        if force || abs(time - lastPublish) >= 0.1 * max(speed, 1) || !isPlaying {
            lastPublish = time
            if clock != time { clock = time }
        }
    }

    func seek(_ t: Double) {
        if !banners.isEmpty { banners.removeAll() }
        time = playback.clamp(t)
        publishIfNeeded(force: true)
    }

    func togglePlay() {
        if time >= playback.end { seek(playback.start) }
        isPlaying.toggle()
    }

    func skip(_ seconds: Double) { seek(time + seconds) }

    func select(_ index: Int?) {
        if selected == index {
            following.toggle()
        } else {
            selected = index
            following = index != nil
        }
        if let index {
            let h = playback.hero(index, at: time)
            pendingCameraTarget = CGPoint(x: h.x, y: h.y)
        }
    }

    func jump(to event: ReplayEvent) {
        seek(event.t - 3)
        if let x = event.x, let y = event.y, x != 0 || y != 0 {
            following = false
            pendingCameraTarget = CGPoint(x: Double(x), y: Double(y))
        }
    }

    func removeBanner(_ id: Int) {
        banners.removeAll { $0.id == id }
    }

    func playerIndex(slot: Int) -> Int? {
        timeline.players.firstIndex { $0.slot == slot }
    }
}
