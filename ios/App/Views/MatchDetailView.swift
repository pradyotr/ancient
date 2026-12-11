import AncientCore
import SwiftUI

struct MatchDetailView: View {
    var matchID: Int64
    var summary: MatchSummary?

    @EnvironmentObject var gameData: GameData
    @EnvironmentObject var settings: AppSettings
    @State private var match: MatchDetail?
    @State private var error: String?
    @State private var tab = 0
    @State private var parseRequested = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                if let match {
                    MatchHeader(match: match)
                    ReplayPanel(match: match, accountID: settings.accountID)
                    Picker("", selection: $tab) {
                        Text("Scoreboard").tag(0)
                        Text("Graphs").tag(1)
                        Text("Builds").tag(2)
                        Text("Analysis").tag(3)
                    }
                    .pickerStyle(.segmented)
                    switch tab {
                    case 0: ScoreboardView(match: match, highlight: settings.accountID)
                    case 1: graphs(match)
                    case 2: BuildsView(match: match)
                    default: MatchAnalysisView(match: match, accountID: settings.accountID)
                    }
                } else if let error {
                    ErrorBanner(message: error) { Task { await load() } }
                } else {
                    ProgressView().frame(maxWidth: .infinity).padding(.top, 80)
                }
            }
            .padding()
        }
        .navigationTitle("Match \(String(matchID))")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await load(fresh: true) }
        .task { if match == nil { await load() } }
    }

    @ViewBuilder
    private func graphs(_ match: MatchDetail) -> some View {
        if match.isParsed {
            MatchGraphsView(match: match)
        } else {
            VStack(spacing: 12) {
                Image(systemName: "chart.xyaxis.line").font(.largeTitle).foregroundStyle(.secondary)
                Text("Graphs need a parsed match. OpenDota parses it from the replay; it usually takes a minute or two.")
                    .multilineTextAlignment(.center).font(.callout).foregroundStyle(.secondary)
                if parseRequested {
                    HStack { ProgressView(); Text("Waiting for OpenDota…").font(.callout) }
                } else {
                    Button("Request parse") { Task { await requestParse() } }.buttonStyle(.borderedProminent)
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 30)
        }
    }

    private func load(fresh: Bool = false) async {
        error = nil
        do {
            match = try await APIClient().match(matchID, fresh: fresh)
        } catch {
            self.error = error.localizedDescription
        }
    }

    private func requestParse() async {
        parseRequested = true
        do {
            try await APIClient().requestParse(matchID)
            // Poll for up to ~5 minutes.
            for _ in 0..<30 {
                try await Task.sleep(nanoseconds: 10_000_000_000)
                let m = try await APIClient().match(matchID, fresh: true)
                if m.isParsed {
                    match = m
                    break
                }
            }
        } catch {
            self.error = error.localizedDescription
        }
        parseRequested = false
    }
}

struct MatchHeader: View {
    var match: MatchDetail

    var body: some View {
        VStack(spacing: 10) {
            HStack {
                teamScore("Radiant", score: match.radiantScore, color: Theme.radiant, won: match.radiantWin == true)
                Spacer()
                VStack(spacing: 2) {
                    Text((match.duration ?? 0).duration).font(.title3.bold()).monospacedDigit()
                    Text(GameNames.mode(match.gameMode)).font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                teamScore("Dire", score: match.direScore, color: Theme.dire, won: match.radiantWin == false)
            }
            if let start = match.startTime {
                Text(DateText.medium(Date(timeIntervalSince1970: TimeInterval(start))))
                    .font(.caption).foregroundStyle(.secondary)
            }
        }
        .padding()
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private func teamScore(_ name: String, score: Int?, color: Color, won: Bool) -> some View {
        VStack(spacing: 2) {
            Text("\(score ?? 0)").font(.system(size: 34, weight: .bold)).foregroundStyle(color).monospacedDigit()
            HStack(spacing: 4) {
                Text(name).font(.caption.bold())
                if won { Image(systemName: "crown.fill").font(.caption2).foregroundStyle(Theme.gold) }
            }
        }
    }
}

/// Download state of the 2D replay for this match.
struct ReplayPanel: View {
    var match: MatchDetail
    var accountID: Int64

    @EnvironmentObject var replays: ReplayStore
    @State private var showViewer = false

    var body: some View {
        let me = match.players.first { $0.accountId == accountID }
        let status = replays.progress[match.matchId]
        HStack(spacing: 12) {
            Image(systemName: "play.rectangle.on.rectangle").font(.title2).foregroundStyle(Theme.accent)
            VStack(alignment: .leading, spacing: 4) {
                Text("2D replay").font(.subheadline.bold())
                if replays.isSaved(match.matchId) {
                    Text("Saved on this phone").font(.caption).foregroundStyle(.secondary)
                } else if let status {
                    switch status.state {
                    case "failed", "expired":
                        Text(status.message ?? "Failed").font(.caption).foregroundStyle(Theme.loss)
                    case "downloading":
                        ProgressView(value: status.progress).tint(Theme.accent)
                        Text("Server is downloading and parsing… \(Int(status.progress * 100))%")
                            .font(.caption).foregroundStyle(.secondary)
                    default:
                        Text(status.state == "locating" ? "Finding the replay…" : "Queued…")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                } else {
                    Text(expiryText).font(.caption).foregroundStyle(.secondary)
                }
            }
            Spacer()
            if replays.isSaved(match.matchId) {
                Button("Watch") { showViewer = true }.buttonStyle(.borderedProminent)
            } else if status == nil || status?.state == "failed" || status?.state == "expired" {
                Button("Download") {
                    let won = me.map { ($0.playerSlot < 128) == (match.radiantWin ?? false) }
                    replays.download(matchID: match.matchId, heroID: me?.heroId ?? 0, won: won,
                                     startTime: match.startTime ?? 0, duration: match.duration ?? 0)
                }
                .buttonStyle(.bordered)
            }
        }
        .padding()
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .fullScreenCover(isPresented: $showViewer) {
            ReplayViewerContainer(matchID: match.matchId)
        }
    }

    private var expiryText: String {
        guard let start = match.startTime else { return "Valve keeps replays for about two weeks" }
        let days = Int(Date().timeIntervalSince1970 - Double(start)) / 86400
        if days >= 14 { return "This match is \(days) days old; the replay may be gone" }
        return "Valve keeps replays for about two weeks"
    }
}
