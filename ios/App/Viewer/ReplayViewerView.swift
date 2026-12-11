import AncientCore
import SpriteKit
import SwiftUI

/// Loads a saved timeline and shows the viewer.
struct ReplayViewerContainer: View {
    var matchID: Int64
    /// Game clock to open at (a few seconds before it), e.g. from an analysis finding.
    var startAt: Double? = nil

    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject var replays: ReplayStore
    @State private var controller: ReplayController?
    @State private var error: String?

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if let controller {
                ReplayViewerView(controller: controller, close: { dismiss() }, reload: { Task { await load() } })
                    // A new controller (after an update) needs a new scene.
                    .id(ObjectIdentifier(controller))
            } else if let error {
                VStack(spacing: 12) {
                    ErrorBanner(message: error)
                    Button("Close") { dismiss() }
                }
            } else {
                ProgressView("Loading replay…")
            }
        }
        .task { await load() }
    }

    private func load() async {
        let url = replays.fileURL(matchID)
        do {
            let timeline = try await Task.detached(priority: .userInitiated) { () -> ReplayTimeline in
                let gz = try Data(contentsOf: url)
                return try ReplayTimeline.decode(try Gzip.decompress(gz))
            }.value
            let c = ReplayController(timeline: timeline)
            if let startAt {
                c.seek(max(timeline.start, min(startAt - 5, timeline.end)))
            }
            controller = c
        } catch {
            self.error = "Couldn't open this replay: \(error.localizedDescription)"
        }
    }
}

struct ReplayViewerView: View {
    @ObservedObject var controller: ReplayController
    var close: () -> Void
    /// Reloads the saved timeline (after it was downloaded again).
    var reload: () -> Void = {}

    @EnvironmentObject var gameData: GameData
    @EnvironmentObject var replays: ReplayStore
    @State private var scene: ReplayScene?
    @State private var showScoreboard = false
    @StateObject private var clips = ClipRecorder()
    @AppStorage("replayHeroBarsHidden") private var heroBarsHidden = false
    @AppStorage("replayChatHidden") private var chatHidden = false

    var body: some View {
        GeometryReader { geo in
            ZStack {
                if let scene {
                    SpriteView(scene: scene, preferredFramesPerSecond: 60, options: [.ignoresSiblingOrder])
                        .ignoresSafeArea()
                }
                VStack(spacing: 6) {
                    topBar
                    if controller.timeline.version < ReplayTimeline.currentVersion {
                        updateBanner
                    }
                    HStack(alignment: .top) {
                        heroColumn(team: 2)
                        Spacer()
                        killFeed
                        heroColumn(team: 3)
                    }
                    Spacer()
                    if !chatHidden {
                        HStack {
                            ChatPanel(controller: controller)
                            Spacer(minLength: 0)
                        }
                    }
                    if let sel = controller.selected {
                        HeroCard(controller: controller, index: sel)
                            .frame(maxWidth: 460)
                    }
                    controls
                }
                .padding(.horizontal, 8)
                .padding(.bottom, 4)
                StreakBanners(controller: controller)
                    .padding(.top, 52)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                    .allowsHitTesting(false)
            }
            .onAppear {
                if scene == nil {
                    scene = ReplayScene(controller: controller, size: geo.size)
                }
            }
        }
        .sheet(isPresented: $showScoreboard) {
            LiveScoreboard(controller: controller)
                .presentationDetents([.medium, .large])
        }
        .sheet(item: $clips.clip) { clip in
            ClipSheet(clip: clip)
                .onDisappear { clips.clipClosed(clip) }
        }
        .alert("Clip", isPresented: Binding(get: { clips.error != nil }, set: { if !$0 { clips.error = nil } })) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(clips.error ?? "")
        }
        .onDisappear { clips.cancel() }
        .statusBarHidden()
    }

    // MARK: Top bar

    private var topBar: some View {
        let t = controller.clock
        let r = controller.playback.totals(team: 2, at: t)
        let d = controller.playback.totals(team: 3, at: t)
        let lead = r.netWorth - d.netWorth
        return HStack(spacing: 10) {
            Button(action: close) {
                Image(systemName: "xmark").font(.headline).frame(width: 34, height: 34)
            }
            .background(.ultraThinMaterial, in: Circle())
            chatToggle
            Spacer()
            HStack(spacing: 12) {
                Text("\(r.kills)").font(.title3.bold()).foregroundStyle(Theme.radiant)
                VStack(spacing: 0) {
                    Text(Format.clock(t)).font(.headline).monospacedDigit()
                    Text(lead == 0 ? "even" : "\(lead > 0 ? "Radiant" : "Dire") +\(Format.compact(abs(lead)))")
                        .font(.caption2)
                        .foregroundStyle(lead > 0 ? Theme.radiant : (lead < 0 ? Theme.dire : .secondary))
                }
                Text("\(d.kills)").font(.title3.bold()).foregroundStyle(Theme.dire)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 6)
            .background(.ultraThinMaterial, in: Capsule())
            Spacer()
            ClipButton(recorder: clips) { clips.start(fileName: clipFileName) }
            Menu {
                Toggle("Creeps & neutrals", isOn: $controller.showCreeps)
                Toggle("Wards", isOn: $controller.showWards)
                Toggle("Spells & buffs", isOn: $controller.showSpells)
                Toggle("Hero bars", isOn: Binding(get: { !heroBarsHidden }, set: { heroBarsHidden = !$0 }))
                Toggle("Chat", isOn: Binding(get: { !chatHidden }, set: { chatHidden = !$0 }))
                Button("Scoreboard") { showScoreboard = true }
            } label: {
                Image(systemName: "slider.horizontal.3").font(.headline).frame(width: 34, height: 34)
            }
            .background(.ultraThinMaterial, in: Circle())
        }
        .foregroundStyle(.white)
    }

    /// e.g. "Ancient 7891234567 at 23m05s".
    private var clipFileName: String {
        let t = max(0, Int(controller.clock))
        return String(format: "Ancient %lld at %dm%02ds", controller.timeline.matchId, t / 60, t % 60)
    }

    /// Shows or hides the chat panel. A dot means new chat in the last 10 game seconds while it is hidden.
    private var chatToggle: some View {
        let last = controller.playback.chat(at: controller.clock, limit: 1).last
        let unread = chatHidden && (last.map { controller.clock - $0.t < 10 } ?? false)
        return Button { chatHidden.toggle() } label: {
            Image(systemName: chatHidden ? "bubble.left" : "bubble.left.fill")
                .font(.subheadline)
                .frame(width: 34, height: 34)
        }
        .background(.ultraThinMaterial, in: Circle())
        .overlay(alignment: .topTrailing) {
            if unread {
                Circle().fill(Theme.accent).frame(width: 9, height: 9)
            }
        }
    }

    // MARK: Hero columns

    @ViewBuilder
    private func heroColumn(team: Int) -> some View {
        let color = team == 2 ? Theme.radiant : Theme.dire
        if heroBarsHidden {
            // Collapsed: a small tab that brings the bars back.
            Button { withAnimation(.easeInOut(duration: 0.2)) { heroBarsHidden = false } } label: {
                HStack(spacing: 3) {
                    Circle().fill(color).frame(width: 6, height: 6)
                    Image(systemName: "chevron.down").font(.system(size: 10, weight: .bold))
                }
                .padding(.horizontal, 8).padding(.vertical, 5)
                .background(.ultraThinMaterial, in: Capsule())
            }
            .buttonStyle(.plain)
            .foregroundStyle(.white)
        } else {
            expandedHeroColumn(team: team, color: color)
        }
    }

    private func expandedHeroColumn(team: Int, color: Color) -> some View {
        let t = controller.clock
        return VStack(spacing: 4) {
            ForEach(Array(controller.timeline.players.enumerated()).filter { $0.element.team == team }, id: \.offset) { i, p in
                let h = controller.playback.hero(i, at: t)
                Button { controller.select(i) } label: {
                    ZStack(alignment: .bottom) {
                        HeroPortrait(heroID: p.heroId, height: 22)
                            .grayscale(h.alive ? 0 : 1)
                            .opacity(h.alive ? 1 : 0.5)
                        GeometryReader { g in
                            ZStack(alignment: .leading) {
                                Rectangle().fill(Color.black.opacity(0.6))
                                Rectangle().fill(color).frame(width: g.size.width * h.hpFraction)
                            }
                        }
                        .frame(height: 3)
                    }
                    .overlay(RoundedRectangle(cornerRadius: 4)
                        .stroke(controller.selected == i ? Color.white : Color.clear, lineWidth: 1.5))
                }
                .buttonStyle(.plain)
            }
            Button { withAnimation(.easeInOut(duration: 0.2)) { heroBarsHidden = true } } label: {
                Image(systemName: "chevron.up")
                    .font(.system(size: 10, weight: .bold))
                    .frame(maxWidth: .infinity, minHeight: 14)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .foregroundStyle(.white.opacity(0.8))
        }
        .padding(4)
        .frame(width: 22 * 16 / 9 + 8)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 8))
        .overlay(RoundedRectangle(cornerRadius: 8).stroke(color.opacity(0.6), lineWidth: 1))
    }

    // MARK: Update banner

    /// Shown for timelines saved before spells were added.
    private var updateBanner: some View {
        let id = controller.timeline.matchId
        let status = replays.progress[id]
        return HStack(spacing: 8) {
            Image(systemName: "sparkles").foregroundStyle(Theme.gold)
            if let status, status.state == "failed" || status.state == "expired" {
                Text(status.message ?? "Couldn't update this replay").font(.caption).lineLimit(2)
            } else if replays.isDownloading(id) {
                ProgressView().controlSize(.small)
                Text(status?.state == "downloading" ? "Parsing replay \(Int((status?.progress ?? 0) * 100))%" : "Updating…")
                    .font(.caption)
            } else {
                Text(controller.timeline.version < 2 ? "Saved before spells were added"
                     : "Update to get chat, kill streaks and spell levels").font(.caption)
                Button("Update") { replays.redownload(id) { reload() } }
                    .font(.caption.bold())
                    .buttonStyle(.borderedProminent)
                    .controlSize(.mini)
            }
        }
        .padding(.horizontal, 10).padding(.vertical, 5)
        .background(.ultraThinMaterial, in: Capsule())
        .foregroundStyle(.white)
    }

    // MARK: Kill feed

    private var killFeed: some View {
        // Multi-kills and streaks get banners instead.
        let events = Array(controller.playback.recentEvents(at: controller.clock, window: 12, limit: 10)
            .filter { !$0.isStreak }.prefix(4))
        return VStack(alignment: .trailing, spacing: 3) {
            ForEach(Array(events.enumerated()), id: \.offset) { _, e in
                EventLine(controller: controller, event: e)
                    .transition(.opacity)
            }
        }
        .frame(maxWidth: 220, alignment: .trailing)
    }

    // MARK: Controls

    private var controls: some View {
        VStack(spacing: 4) {
            TimelineScrubber(controller: controller)
            HStack(spacing: 18) {
                Button { controller.skip(-30) } label: { Image(systemName: "gobackward.30") }
                Button { controller.togglePlay() } label: {
                    Image(systemName: controller.isPlaying ? "pause.fill" : "play.fill").font(.title2)
                }
                Button { controller.skip(30) } label: { Image(systemName: "goforward.30") }
                Spacer()
                Text(Format.clock(controller.clock)).monospacedDigit().font(.callout)
                Menu {
                    ForEach(ReplayController.speeds, id: \.self) { s in
                        Button(Self.speedLabel(s)) { controller.speed = s }
                    }
                } label: {
                    Text(Self.speedLabel(controller.speed))
                        .font(.callout.bold())
                        .padding(.horizontal, 10).padding(.vertical, 4)
                        .background(Color.white.opacity(0.15), in: Capsule())
                }
            }
            .font(.title3)
            .foregroundStyle(.white)
        }
        .padding(10)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14))
    }
}

extension ReplayViewerView {
    static func speedLabel(_ s: Double) -> String {
        s < 1 ? String(format: "%.1f×", s) : "\(Int(s))×"
    }
}

/// Slider with kill and objective markers. Tapping a marker jumps there.
struct TimelineScrubber: View {
    @ObservedObject var controller: ReplayController
    @State private var dragging = false

    var body: some View {
        let pb = controller.playback
        let span = max(pb.end - pb.start, 1)
        GeometryReader { g in
            let w = g.size.width
            ZStack(alignment: .leading) {
                Capsule().fill(Color.white.opacity(0.2)).frame(height: 4)
                Capsule().fill(Theme.accent)
                    .frame(width: max(0, w * (controller.clock - pb.start) / span), height: 4)
                ForEach(Array(markers.enumerated()), id: \.offset) { _, e in
                    Rectangle()
                        .fill(color(for: e))
                        .frame(width: 2, height: e.type == "kill" ? 8 : 12)
                        .offset(x: w * (e.t - pb.start) / span - 1)
                }
                Circle().fill(Color.white).frame(width: 14, height: 14)
                    .offset(x: w * (controller.clock - pb.start) / span - 7)
            }
            .frame(height: 22)
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0)
                .onChanged { v in
                    dragging = true
                    controller.seek(pb.start + Double(max(0, min(v.location.x, w)) / w) * span)
                }
                .onEnded { _ in dragging = false })
        }
        .frame(height: 22)
    }

    private var markers: [ReplayEvent] {
        controller.timeline.events.filter { ["kill", "building", "roshan", "tormentor"].contains($0.type) }
    }

    private func color(for e: ReplayEvent) -> Color {
        switch e.type {
        case "roshan": return .purple
        case "tormentor": return .cyan
        case "building": return Theme.gold
        default:
            // Kills: colored by the team that got the kill.
            if let i = controller.playerIndex(slot: e.victim) {
                return controller.timeline.players[i].isRadiant ? Theme.dire : Theme.radiant
            }
            return .white
        }
    }
}

/// One line in the kill feed.
struct EventLine: View {
    @ObservedObject var controller: ReplayController
    var event: ReplayEvent

    var body: some View {
        Button { controller.jump(to: event) } label: {
            HStack(spacing: 4) {
                switch event.type {
                case "kill":
                    heroIcon(event.killer, fallback: event.name)
                    Image(systemName: "xmark").font(.system(size: 9, weight: .bold)).foregroundStyle(Theme.loss)
                    heroIcon(event.victim, fallback: nil)
                case "building":
                    heroIcon(event.killer, fallback: "creeps")
                    Image(systemName: "building.columns.fill").font(.caption2).foregroundStyle(Theme.gold)
                    Text(Self.buildingName(event.name ?? "")).font(.caption2)
                case "roshan":
                    heroIcon(event.killer, fallback: nil)
                    Text("killed Roshan").font(.caption2).foregroundStyle(.purple)
                case "tormentor":
                    heroIcon(event.killer, fallback: nil)
                    Text("killed a Tormentor").font(.caption2).foregroundStyle(.cyan)
                case "buyback":
                    heroIcon(event.killer, fallback: nil)
                    Text("bought back").font(.caption2).foregroundStyle(Theme.gold)
                default:
                    Text(event.type).font(.caption2)
                }
            }
            .padding(.horizontal, 6).padding(.vertical, 3)
            .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 6))
        }
        .buttonStyle(.plain)
        .foregroundStyle(.white)
    }

    @ViewBuilder
    private func heroIcon(_ slot: Int, fallback: String?) -> some View {
        if let i = controller.playerIndex(slot: slot) {
            HeroPortrait(heroID: controller.timeline.players[i].heroId, height: 16)
        } else {
            Text(Self.unitName(fallback ?? "")).font(.caption2).foregroundStyle(.secondary)
        }
    }

    static func unitName(_ raw: String) -> String {
        if raw.contains("tower") { return "Tower" }
        if raw.contains("creep") { return "Creeps" }
        if raw.contains("neutral") { return "Neutral" }
        if raw.contains("roshan") { return "Roshan" }
        if raw.contains("fountain") { return "Fountain" }
        return raw.isEmpty ? "?" : "Creeps"
    }

    /// "npc_dota_goodguys_tower2_mid" -> "Radiant T2 mid".
    static func buildingName(_ raw: String) -> String {
        let side = raw.contains("goodguys") ? "Radiant" : (raw.contains("badguys") ? "Dire" : "")
        let lane = raw.hasSuffix("_top") ? "top" : (raw.hasSuffix("_mid") ? "mid" : (raw.hasSuffix("_bot") ? "bot" : ""))
        var what = "building"
        if let r = raw.range(of: "tower") {
            let tier = raw[r.upperBound...].prefix(1)
            what = "T\(tier)"
        } else if raw.contains("melee_rax") {
            what = "melee rax"
        } else if raw.contains("range_rax") {
            what = "ranged rax"
        } else if raw.contains("fort") {
            what = "Ancient"
        }
        return [side, what, lane].filter { !$0.isEmpty }.joined(separator: " ")
    }
}

/// Details for the selected hero at the current time.
struct HeroCard: View {
    @ObservedObject var controller: ReplayController
    var index: Int
    @EnvironmentObject var gameData: GameData

    var body: some View {
        let p = controller.timeline.players[index]
        let h = controller.playback.hero(index, at: controller.clock)
        let items = controller.playback.items(index, at: controller.clock)
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                HeroPortrait(heroID: p.heroId, height: 26)
                VStack(alignment: .leading, spacing: 1) {
                    Text(gameData.hero(p.heroId)?.localizedName ?? p.heroName).font(.subheadline.bold())
                    Text(p.name).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                }
                Spacer()
                Button {
                    controller.following.toggle()
                } label: {
                    Label(controller.following ? "Following" : "Follow", systemImage: controller.following ? "scope" : "location")
                        .font(.caption.bold())
                }
                .buttonStyle(.bordered)
                Button { controller.selected = nil; controller.following = false } label: {
                    Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
                }
            }
            HStack(spacing: 12) {
                stat("Lvl", "\(h.level)")
                stat("K/D/A", "\(h.kills)/\(h.deaths)/\(h.assists)")
                stat("LH/DN", "\(h.lastHits)/\(h.denies)")
                stat("Net worth", Format.compact(h.netWorth))
                stat("Gold", Format.compact(h.gold))
            }
            HStack(spacing: 2) {
                ForEach(0..<6, id: \.self) { k in ItemIcon(name: k < items.count ? items[k] : "", size: 20) }
                Spacer().frame(width: 6)
                ForEach(6..<9, id: \.self) { k in ItemIcon(name: k < items.count ? items[k] : "", size: 15).opacity(0.7) }
                Spacer().frame(width: 6)
                ItemIcon(name: items.count > 10 ? items[10] : "", size: 20).clipShape(Circle())
            }
            AbilityRow(abilities: controller.playback.abilities(index, at: controller.clock),
                       version: controller.timeline.version, heroName: p.heroName)
            if !h.alive {
                Text("Dead").font(.caption.bold()).foregroundStyle(Theme.loss)
            }
        }
        .padding(10)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 12))
        .foregroundStyle(.white)
    }

    private func stat(_ title: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(title).font(.system(size: 9)).foregroundStyle(.secondary)
            Text(value).font(.caption.bold()).monospacedDigit()
        }
    }
}

/// Full scoreboard at the current replay time.
struct LiveScoreboard: View {
    @ObservedObject var controller: ReplayController
    @EnvironmentObject var gameData: GameData

    var body: some View {
        NavigationStack {
            List {
                ForEach([2, 3], id: \.self) { team in
                    Section(team == 2 ? "Radiant" : "Dire") {
                        ForEach(Array(controller.timeline.players.enumerated()).filter { $0.element.team == team }, id: \.offset) { i, p in
                            let h = controller.playback.hero(i, at: controller.clock)
                            HStack(spacing: 8) {
                                HeroPortrait(heroID: p.heroId, height: 24)
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(p.name).font(.caption.bold()).lineLimit(1)
                                    Text("Lvl \(h.level)").font(.caption2).foregroundStyle(.secondary)
                                }
                                Spacer()
                                KDAText(kills: h.kills, deaths: h.deaths, assists: h.assists).font(.caption)
                                Text("\(h.lastHits)/\(h.denies)").font(.caption).monospacedDigit().frame(width: 54, alignment: .trailing)
                                Text(Format.compact(h.netWorth)).font(.caption.bold()).foregroundStyle(Theme.gold)
                                    .frame(width: 44, alignment: .trailing)
                            }
                            .contentShape(Rectangle())
                            .onTapGesture { controller.select(i) }
                        }
                    }
                }
            }
            .navigationTitle("At \(Format.clock(controller.clock))")
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}
