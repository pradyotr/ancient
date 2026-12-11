import AncientCore
import Charts
import SwiftUI

/// Progress across analysed matches: recurring mistakes and a chart per metric, with a reference
/// line for players of the same rank and role.
struct AdvancedStatsView: View {
    var accountID: Int64

    @EnvironmentObject var gameData: GameData
    @State private var progress: StatsProgress?
    @State private var error: String?
    @State private var group = "laning"

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if let progress {
                    if progress.matches.isEmpty {
                        emptyState
                    } else {
                        overview(progress)
                        recurring(progress)
                        Picker("", selection: $group) {
                            ForEach(AnalysisText.groups, id: \.self) { g in
                                Text(AnalysisText.group(g)).tag(g)
                            }
                        }
                        .pickerStyle(.segmented)
                        ForEach(progress.defs.filter { $0.group == group }) { def in
                            MetricProgressCard(def: def, matches: progress.matches,
                                               benchmark: progress.benchmarks[def.key])
                        }
                        matchList(progress)
                    }
                } else if let error {
                    ErrorBanner(message: error) { Task { await load() } }
                } else {
                    ProgressView().frame(maxWidth: .infinity).padding(.top, 60)
                }
            }
            .padding()
        }
        .navigationTitle("Advanced stats")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await load() }
        .task { if progress == nil { await load() } }
    }

    private var emptyState: some View {
        VStack(spacing: 12) {
            Image(systemName: "chart.line.uptrend.xyaxis").font(.largeTitle).foregroundStyle(.secondary)
            Text("No analysed matches yet").font(.headline)
            Text("Open a match, go to the Analysis tab and tap Analyze. Every analysed match adds a point to these charts.")
                .font(.callout).foregroundStyle(.secondary).multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 40)
    }

    private func overview(_ p: StatsProgress) -> some View {
        let ms = p.matches
        let laneWins = ms.compactMap { $0.values["lane_win"] }
        let wins = ms.filter { $0.won == true }.count
        return LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible()), GridItem(.flexible())], spacing: 10) {
            StatTile(title: "Analysed", value: "\(ms.count)")
            StatTile(title: "Win rate", value: Format.percent(wins, of: ms.count))
            StatTile(title: "Lane win rate",
                     value: laneWins.isEmpty ? "–" : String(format: "%.0f%%", 100 * laneWins.reduce(0, +) / Double(laneWins.count)))
        }
    }

    @ViewBuilder
    private func recurring(_ p: StatsProgress) -> some View {
        let issues = Array(p.recurring.prefix(6))
        if !issues.isEmpty {
            VStack(alignment: .leading, spacing: 0) {
                Text("Recurring mistakes").font(.headline)
                Text("How often each mistake happened in your last \(min(5, p.matches.count)) analysed games, and before.")
                    .font(.caption).foregroundStyle(.secondary).padding(.bottom, 8)
                ForEach(issues) { issue in
                    VStack(alignment: .leading, spacing: 4) {
                        HStack {
                            Text(Severity.glyph(issue.severity))
                                .font(.caption.bold())
                                .frame(width: 26, height: 20)
                                .background(Severity.color(issue.severity).opacity(0.85))
                                .foregroundStyle(Color.black)
                                .clipShape(RoundedRectangle(cornerRadius: 5))
                            Text(issue.title).font(.subheadline.bold())
                            Spacer()
                            trend(issue)
                        }
                        Text(frequencyText(issue, total: p.matches.count))
                            .font(.caption).foregroundStyle(.secondary)
                        if !issue.tip.isEmpty {
                            Text(issue.tip).font(.caption)
                        }
                    }
                    .padding(.vertical, 8)
                    Divider().opacity(0.3)
                }
            }
            .padding()
            .background(Theme.card)
            .clipShape(RoundedRectangle(cornerRadius: 12))
        }
    }

    @ViewBuilder
    private func trend(_ issue: RecurringIssue) -> some View {
        if issue.earlierN >= 3 {
            let d = issue.recentShare - issue.earlierShare
            if d <= -0.15 {
                Label("Improving", systemImage: "arrow.down.right").font(.caption.bold()).foregroundStyle(Theme.win)
            } else if d >= 0.15 {
                Label("More often", systemImage: "arrow.up.right").font(.caption.bold()).foregroundStyle(Theme.loss)
            }
        }
    }

    private func pct(_ v: Double) -> String { String(format: "%.0f%%", v * 100) }

    private func frequencyText(_ issue: RecurringIssue, total: Int) -> String {
        var s = "In \(issue.matches) of \(total) games (\(issue.count) times). Recent: " + pct(issue.recentShare)
        if issue.earlierN > 0 {
            s += ", before: " + pct(issue.earlierShare)
        }
        return s
    }

    private func matchSubtitle(_ m: ProgressEntry) -> String {
        var s = AnalysisText.laneRole(m.laneRole) + " · Pos \(m.position)"
        if let start = m.startTime {
            s += " · " + DateText.relative(Date(timeIntervalSince1970: TimeInterval(start)))
        }
        return s
    }

    private func matchList(_ p: StatsProgress) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("Analysed matches").font(.headline).padding(.bottom, 6)
            ForEach(Array(p.matches.reversed())) { m in
                NavigationLink {
                    MatchDetailView(matchID: m.matchId, summary: nil)
                } label: {
                    HStack(spacing: 10) {
                        HeroPortrait(heroID: m.heroId, height: 26)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(gameData.heroName(m.heroId)).font(.subheadline)
                            Text(matchSubtitle(m))
                                .font(.caption).foregroundStyle(.secondary)
                        }
                        Spacer()
                        severityDots(m.severities ?? [:])
                        WinLossBadge(won: m.won)
                    }
                    .padding(.vertical, 6)
                }
                .buttonStyle(.plain)
                Divider().opacity(0.3)
            }
        }
        .padding()
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private func severityDots(_ counts: [String: Int]) -> some View {
        HStack(spacing: 4) {
            ForEach(["blunder", "mistake", "good"], id: \.self) { s in
                if let n = counts[s], n > 0 {
                    Text("\(n)\(Severity.glyph(s))")
                        .font(.caption2.bold())
                        .foregroundStyle(Severity.color(s))
                }
            }
        }
    }

    private func load() async {
        error = nil
        do {
            progress = try await APIClient().progress(accountID)
        } catch {
            self.error = error.localizedDescription
        }
    }
}

/// Explains the marks of a MetricProgressCard chart.
private struct ChartLegend: View {
    var hasAverage: Bool
    var hasBenchmark: Bool

    var body: some View {
        HStack(spacing: 10) {
            HStack(spacing: 3) {
                Circle().fill(Theme.win).frame(width: 6, height: 6)
                Circle().fill(Theme.loss).frame(width: 6, height: 6)
                Text("one game (won / lost)")
            }
            if hasAverage {
                HStack(spacing: 3) {
                    Rectangle().fill(Theme.trend).frame(width: 12, height: 2)
                    Text("average of last 5")
                }
            }
            if hasBenchmark {
                HStack(spacing: 3) {
                    Rectangle().fill(Color.gray).frame(width: 12, height: 1)
                    Text("same rank")
                }
            }
        }
        .font(.caption2)
        .foregroundStyle(.secondary)
    }
}

/// One metric over the analysed matches: each game as a point (green won, red lost), a blue
/// rolling average of the last 5 games (so it doesn't pass through the points), and a dashed line
/// for same-rank players in the same role.
struct MetricProgressCard: View {
    var def: MetricDef
    var matches: [ProgressEntry]
    var benchmark: Double?

    private struct ChartPoint: Identifiable {
        var id: Int { index }
        var index: Int
        var value: Double
        var won: Bool?
    }

    var body: some View {
        let points = chartPoints()
        let raw = matches.compactMap { $0.values[def.key] }
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline) {
                Text(def.name).font(.subheadline.bold())
                Spacer()
                if let last = raw.last {
                    Text(AnalysisText.value(last, unit: def.unit)).font(.headline).monospacedDigit()
                }
            }
            Text(def.description).font(.caption2).foregroundStyle(.secondary)
            if points.isEmpty {
                Text(def.needsFacts == true ? "Needs a fully analysed match." : "No data yet.")
                    .font(.caption).foregroundStyle(.secondary)
            } else {
                Chart {
                    ForEach(points) { p in
                        PointMark(x: .value("Game", p.index), y: .value("Value", p.value))
                            .foregroundStyle(p.won == false ? Theme.loss : Theme.win)
                            .symbolSize(28)
                    }
                    ForEach(rolling(points)) { p in
                        LineMark(x: .value("Game", p.index), y: .value("Average", p.value))
                            .foregroundStyle(Theme.trend)
                            .interpolationMethod(.monotone)
                    }
                    if let benchmark {
                        RuleMark(y: .value("Same rank", AnalysisText.chartValue(benchmark, unit: def.unit)))
                            .foregroundStyle(Color.gray.opacity(0.8))
                            .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 3]))
                    }
                }
                .chartXAxis(.hidden)
                .frame(height: 140)
                ChartLegend(hasAverage: points.count >= 3, hasBenchmark: benchmark != nil)
                HStack(spacing: 12) {
                    let avg = raw.reduce(0, +) / Double(max(raw.count, 1))
                    Text("Your avg \(AnalysisText.value(avg, unit: def.unit))")
                    if let benchmark {
                        Text("Same rank \(AnalysisText.value(benchmark, unit: def.unit))")
                    }
                    Spacer()
                    Text(def.higherIsBetter ? "Higher is better" : "Lower is better")
                }
                .font(.caption2)
                .foregroundStyle(.secondary)
            }
        }
        .padding()
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private func chartPoints() -> [ChartPoint] {
        var out: [ChartPoint] = []
        for (i, m) in matches.enumerated() {
            if let v = m.values[def.key] {
                out.append(ChartPoint(index: i + 1, value: AnalysisText.chartValue(v, unit: def.unit), won: m.won))
            }
        }
        return out
    }

    /// Average of the last 5 points at each point.
    private func rolling(_ points: [ChartPoint]) -> [ChartPoint] {
        guard points.count >= 3 else { return [] }
        return points.indices.map { i in
            let window = points[max(0, i - 4)...i]
            let avg = window.reduce(0) { $0 + $1.value } / Double(window.count)
            return ChartPoint(index: points[i].index, value: avg, won: nil)
        }
    }
}
