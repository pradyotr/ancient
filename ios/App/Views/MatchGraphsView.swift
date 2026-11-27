import AncientCore
import Charts
import SwiftUI

/// Graphs for a parsed match: team advantage, and per-player net worth, XP and last hits.
struct MatchGraphsView: View {
    @EnvironmentObject var gameData: GameData
    var match: MatchDetail

    @State private var series = 0

    private struct Point: Identifiable {
        var id: String { "\(name)-\(minute)" }
        var name: String
        var minute: Int
        var value: Double
        var radiant: Bool
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            advantageChart
            Picker("", selection: $series) {
                Text("Net worth").tag(0)
                Text("XP").tag(1)
                Text("Last hits").tag(2)
            }
            .pickerStyle(.segmented)
            playerChart
            legend
        }
    }

    private var advantageChart: some View {
        let gold = match.radiantGoldAdv ?? []
        let xp = match.radiantXpAdv ?? []
        return VStack(alignment: .leading, spacing: 6) {
            Text("Radiant advantage").font(.headline)
            Text("Above the line: Radiant ahead. Below: Dire ahead.").font(.caption).foregroundStyle(.secondary)
            Chart {
                ForEach(Array(gold.enumerated()), id: \.offset) { i, v in
                    LineMark(x: .value("Minute", i), y: .value("Gold", v), series: .value("Series", "Gold"))
                        .foregroundStyle(Theme.gold)
                }
                ForEach(Array(xp.enumerated()), id: \.offset) { i, v in
                    LineMark(x: .value("Minute", i), y: .value("XP", v), series: .value("Series", "XP"))
                        .foregroundStyle(Color.cyan)
                }
                RuleMark(y: .value("Even", 0)).foregroundStyle(Color.gray.opacity(0.5))
            }
            .chartXAxisLabel("Minutes")
            .frame(height: 200)
            HStack(spacing: 14) {
                Label("Gold", systemImage: "circle.fill").foregroundStyle(Theme.gold)
                Label("XP", systemImage: "circle.fill").foregroundStyle(Color.cyan)
            }
            .font(.caption)
        }
        .padding()
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private var points: [Point] {
        var out: [Point] = []
        for p in match.players {
            let values: [Double]
            switch series {
            case 0: values = p.goldT ?? []
            case 1: values = p.xpT ?? []
            default: values = p.lhT ?? []
            }
            let name = gameData.heroName(p.heroId)
            for (i, v) in values.enumerated() {
                out.append(Point(name: name, minute: i, value: v, radiant: p.isRadiantSide))
            }
        }
        return out
    }

    private var playerChart: some View {
        Chart(points) { pt in
            LineMark(x: .value("Minute", pt.minute), y: .value("Value", pt.value), series: .value("Hero", pt.name))
                .foregroundStyle(by: .value("Hero", pt.name))
                .lineStyle(StrokeStyle(lineWidth: 1.6))
        }
        .chartForegroundStyleScale(domain: heroNames, range: heroColors)
        .chartLegend(.hidden)
        .chartXAxisLabel("Minutes")
        .frame(height: 240)
        .padding()
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private var heroNames: [String] { match.players.map { gameData.heroName($0.heroId) } }

    /// Radiant players in greens/blues, Dire in reds/oranges.
    private var heroColors: [Color] {
        let radiant: [Color] = [.green, .mint, .teal, .cyan, .blue]
        let dire: [Color] = [.red, .orange, .pink, .yellow, .purple]
        var r = 0, d = 0
        return match.players.map { p in
            if p.isRadiantSide { defer { r += 1 }; return radiant[r % radiant.count] }
            defer { d += 1 }
            return dire[d % dire.count]
        }
    }

    private var legend: some View {
        let colors = heroColors
        return LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], alignment: .leading, spacing: 6) {
            ForEach(Array(match.players.enumerated()), id: \.offset) { i, p in
                HStack(spacing: 6) {
                    Circle().fill(colors[i]).frame(width: 8, height: 8)
                    HeroPortrait(heroID: p.heroId, height: 16)
                    Text(gameData.heroName(p.heroId)).font(.caption).lineLimit(1)
                }
            }
        }
    }
}
