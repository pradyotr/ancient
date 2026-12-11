import AncientCore
import SwiftUI

/// Analysis tab of a match: findings (what went well or badly, and when) and metrics for one player,
/// compared with the other players of the same role in the match.
struct MatchAnalysisView: View {
    var match: MatchDetail
    var accountID: Int64

    @EnvironmentObject var gameData: GameData
    @EnvironmentObject var replays: ReplayStore
    @State private var report: AnalysisReport?
    @State private var status: ReplayStatus?
    @State private var error: String?
    @State private var loading = true
    @State private var working = false
    @State private var selectedSlot: Int?
    @State private var viewerStart: ViewerStart?

    struct ViewerStart: Identifiable {
        var t: Double
        var id: Double { t }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            if let report {
                content(report)
            } else if working {
                workingCard
            } else if loading {
                ProgressView().frame(maxWidth: .infinity).padding(.top, 40)
            } else {
                introCard
            }
        }
        .task { if report == nil { await loadExisting() } }
        .fullScreenCover(item: $viewerStart) { s in
            ReplayViewerContainer(matchID: match.matchId, startAt: s.t)
        }
    }

    // MARK: States

    private var introCard: some View {
        VStack(spacing: 12) {
            Image(systemName: "brain.head.profile").font(.largeTitle).foregroundStyle(Theme.accent)
            Text("Match analysis").font(.headline)
            Text("The server downloads the replay and looks at laning, farm, deaths, vision and more for every player, tuned to your rank. Each analysed match is added to Advanced stats on your profile.")
                .font(.callout).foregroundStyle(.secondary).multilineTextAlignment(.center)
            if let error {
                Text(error).font(.caption).foregroundStyle(Theme.loss).multilineTextAlignment(.center)
            }
            Button("Analyze") { Task { await analyze() } }.buttonStyle(.borderedProminent)
        }
        .frame(maxWidth: .infinity)
        .padding()
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private var workingCard: some View {
        VStack(spacing: 10) {
            if let status, status.state == "downloading" {
                ProgressView(value: status.progress).tint(Theme.accent)
                Text("Server is downloading and parsing the replay… \(Int(status.progress * 100))%")
            } else if status?.state == "locating" {
                ProgressView()
                Text("Finding the replay…")
            } else {
                ProgressView()
                Text("Analysing…")
            }
        }
        .font(.callout)
        .foregroundStyle(.secondary)
        .frame(maxWidth: .infinity)
        .padding()
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    // MARK: Report

    @ViewBuilder
    private func content(_ report: AnalysisReport) -> some View {
        let defs = report.defs ?? []
        let slot = selectedSlot ?? report.players.first { $0.accountId == accountID }?.slot ?? 0
        if let p = report.players.first(where: { $0.slot == slot }) {
            playerPicker(report, selected: slot)
            header(p)
            if report.partial { partialNote }
            severitySummary(p)
            findings(p)
            ForEach(AnalysisText.groups, id: \.self) { group in
                let rows = defs.filter { $0.group == group && p.values[$0.key] != nil }
                if !rows.isEmpty {
                    metricGroup(group, rows: rows, player: p, report: report)
                }
            }
        }
    }

    private func playerPicker(_ report: AnalysisReport, selected: Int) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                ForEach(report.players, id: \.slot) { p in
                    Button {
                        selectedSlot = p.slot
                    } label: {
                        HeroPortrait(heroID: p.heroId, height: 28)
                            .overlay(
                                RoundedRectangle(cornerRadius: 4)
                                    .stroke(p.slot == selected ? Color.white : Theme.team(p.isRadiant).opacity(0.6),
                                            lineWidth: p.slot == selected ? 2 : 1)
                            )
                            .opacity(p.slot == selected ? 1 : 0.6)
                    }
                    .buttonStyle(.plain)
                    if p.slot == 4 { Divider().frame(height: 24) }
                }
            }
            .padding(.vertical, 2)
        }
    }

    private func header(_ p: PlayerAnalysis) -> some View {
        HStack(spacing: 12) {
            HeroPortrait(heroID: p.heroId, height: 40)
            VStack(alignment: .leading, spacing: 3) {
                Text(gameData.heroName(p.heroId)).font(.headline)
                Text("\(AnalysisText.laneRole(p.laneRole)) · Position \(p.position)")
                    .font(.caption).foregroundStyle(.secondary)
                if let rank = p.rankTier, rank > 0 {
                    Text(RankTier.name(rank)).font(.caption).foregroundStyle(.secondary)
                }
            }
            Spacer()
            WinLossBadge(won: p.won)
        }
        .padding()
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private var partialNote: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Some stats are missing because this replay was processed by an older version of the server.")
                .font(.caption).foregroundStyle(.secondary)
            if let error {
                Text(error).font(.caption).foregroundStyle(Theme.loss)
            }
            Button("Download the replay again for full analysis") { Task { await analyze() } }
                .font(.caption.bold())
                .disabled(working)
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 10))
    }

    private func severitySummary(_ p: PlayerAnalysis) -> some View {
        HStack(spacing: 6) {
            ForEach(Severity.order, id: \.self) { s in
                let n = p.allFindings.filter { $0.severity == s }.count
                VStack(spacing: 2) {
                    Text(Severity.glyph(s)).font(.subheadline.bold()).foregroundStyle(Severity.color(s))
                    Text("\(n)").font(.headline).monospacedDigit()
                    Text(Severity.label(s)).font(.system(size: 9)).foregroundStyle(.secondary).lineLimit(1)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
                .background(Severity.color(s).opacity(n > 0 ? 0.15 : 0.05))
                .clipShape(RoundedRectangle(cornerRadius: 8))
            }
        }
    }

    private func findings(_ p: PlayerAnalysis) -> some View {
        // Whole-game findings first, then in game order.
        let list = p.allFindings.sorted { a, b in
            switch (a.t, b.t) {
            case (nil, nil): return Severity.rank(a.severity) > Severity.rank(b.severity)
            case (nil, _): return true
            case (_, nil): return false
            case let (x?, y?): return x < y
            }
        }
        let canWatch = replays.isSaved(match.matchId)
        return VStack(alignment: .leading, spacing: 0) {
            Text("Key moments").font(.headline).padding(.bottom, 8)
            if list.isEmpty {
                Text("Nothing stood out in this game.").font(.callout).foregroundStyle(.secondary)
            }
            ForEach(Array(list.enumerated()), id: \.offset) { _, f in
                HStack(alignment: .top, spacing: 10) {
                    Text(Severity.glyph(f.severity))
                        .font(.caption.bold())
                        .frame(width: 26, height: 22)
                        .background(Severity.color(f.severity).opacity(0.85))
                        .foregroundStyle(Color.black)
                        .clipShape(RoundedRectangle(cornerRadius: 5))
                    VStack(alignment: .leading, spacing: 2) {
                        HStack {
                            Text(f.title).font(.subheadline.bold())
                            Spacer()
                            if let t = f.t {
                                Text(Format.clock(t)).font(.caption).monospacedDigit().foregroundStyle(.secondary)
                            }
                        }
                        Text(f.detail).font(.caption).foregroundStyle(.secondary)
                        if canWatch, let t = f.t {
                            Button {
                                viewerStart = ViewerStart(t: t)
                            } label: {
                                Label("Watch", systemImage: "play.fill").font(.caption.bold())
                            }
                            .padding(.top, 2)
                        }
                    }
                }
                .padding(.vertical, 8)
                Divider().opacity(0.3)
            }
            if !canWatch && list.contains(where: { $0.t != nil }) {
                Text("Download the 2D replay above to watch these moments.")
                    .font(.caption2).foregroundStyle(.secondary).padding(.top, 8)
            }
        }
        .padding()
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private func metricGroup(_ group: String, rows: [MetricDef], player: PlayerAnalysis, report: AnalysisReport) -> some View {
        // Compare with the other players of the same role (core or support) in this match.
        let peers = report.players.filter { $0.slot != player.slot && $0.isCore == player.isCore }
        return VStack(alignment: .leading, spacing: 0) {
            Text(AnalysisText.group(group)).font(.headline).padding(.bottom, 6)
            HStack {
                Spacer()
                Text(player.isCore ? "Cores avg" : "Supports avg").font(.caption2).foregroundStyle(.secondary)
            }
            ForEach(rows) { def in
                let v = player.values[def.key] ?? 0
                let others = peers.compactMap { $0.values[def.key] }
                let avg: Double? = others.isEmpty ? nil : others.reduce(0, +) / Double(others.count)
                HStack {
                    Text(def.name).font(.subheadline)
                    Spacer()
                    Text(AnalysisText.value(v, unit: def.unit))
                        .font(.subheadline.bold()).monospacedDigit()
                        .foregroundStyle(tint(v, avg: avg, def: def))
                    Text(avg.map { AnalysisText.value($0, unit: def.unit) } ?? "–")
                        .font(.caption).monospacedDigit().foregroundStyle(.secondary)
                        .frame(width: 64, alignment: .trailing)
                }
                .padding(.vertical, 5)
            }
        }
        .padding()
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private func tint(_ v: Double, avg: Double?, def: MetricDef) -> Color {
        guard let avg, abs(avg) > 0.0001 else { return .primary }
        let diff = (v - avg) / abs(avg)
        if abs(diff) < 0.1 { return .primary }
        return (diff > 0) == def.higherIsBetter ? Theme.win : Theme.loss
    }

    // MARK: Loading

    private func loadExisting() async {
        loading = true
        defer { loading = false }
        do {
            report = try await APIClient().analysis(match.matchId)
        } catch APIError.http(404, _) {
            report = nil // not analysed yet
        } catch {
            self.error = error.localizedDescription
        }
    }

    private func analyze() async {
        working = true
        error = nil
        defer { working = false }
        let api = APIClient()
        do {
            var st = try await api.startAnalysis(match.matchId)
            status = st
            while ["queued", "locating", "downloading"].contains(st.state) {
                try await Task.sleep(nanoseconds: 2_000_000_000)
                st = try await api.replayStatus(match.matchId)
                status = st
            }
            do {
                report = try await api.analysis(match.matchId)
                if st.state == "failed" || st.state == "expired" {
                    // An older timeline was analysed; say why the full analysis isn't there.
                    error = st.message
                }
            } catch APIError.http(404, _) {
                error = st.message ?? "The replay couldn't be downloaded."
            }
        } catch {
            self.error = error.localizedDescription
        }
    }
}
