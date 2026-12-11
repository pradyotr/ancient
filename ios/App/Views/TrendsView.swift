import AncientCore
import Charts
import SwiftUI

/// The Heroes tab: your own hero stats, or rank-wide trends.
struct HeroesTab: View {
    var accountID: Int64
    @AppStorage("heroesTabMode") private var mode = 0

    var body: some View {
        Group {
            if mode == 1 {
                TrendsView(accountID: accountID)
            } else {
                HeroesView(accountID: accountID)
            }
        }
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                Picker("View", selection: $mode) {
                    Text("My heroes").tag(0)
                    Text("Trends").tag(1)
                }
                .pickerStyle(.segmented)
                .frame(width: 220)
            }
        }
    }
}

struct TrendHeroRoute: Hashable {
    var heroID: Int
}

/// Every hero's win, pick and ban numbers in a rank bracket, latest week against the one before.
struct TrendsView: View {
    var accountID: Int64

    @EnvironmentObject var gameData: GameData
    @AppStorage("trendBracket") private var bracketRaw = ""
    @State private var trends: HeroTrends?
    @State private var error: String?
    @State private var loading = false
    @State private var sort = TrendSort.winRate
    @State private var search = ""

    enum TrendSort: String, CaseIterable {
        case winRate = "Win", pickRate = "Pick", banShare = "Ban", rising = "Rising", name = "Name"
    }

    private var bracket: TrendBracket { TrendBracket(rawValue: bracketRaw) ?? .legendAncient }

    var body: some View {
        List {
            Section {
                Picker("Rank", selection: $bracketRaw) {
                    ForEach(TrendBracket.allCases) { b in
                        Text(b.short).tag(b.rawValue)
                    }
                }
                .pickerStyle(.segmented)
                Picker("Sort", selection: $sort) {
                    ForEach(TrendSort.allCases, id: \.self) { s in
                        Text(s.rawValue).tag(s)
                    }
                }
                .pickerStyle(.segmented)
                if let t = trends, let last = t.weeks.last {
                    Text("\(bracket.title), week of \(TrendMath.weekLabel(last)): \(TrendMath.compact(t.games.last ?? 0)) ranked games. Small numbers show the change from the week before, in points. Ban is the hero's share of all bans. Rising sorts by win rate gained.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            if let error {
                ErrorBanner(message: error) { Task { await load(force: true) } }
            }
            if loading && trends == nil {
                HStack {
                    Spacer()
                    ProgressView()
                    Spacer()
                }
            }
            if let t = trends {
                TrendColumnsHeader()
                ForEach(rows(t)) { s in
                    NavigationLink(value: TrendHeroRoute(heroID: s.heroId)) {
                        HeroTrendRow(series: s, trends: t)
                    }
                }
            }
        }
        .listStyle(.plain)
        .searchable(text: $search, prompt: "Hero")
        .navigationTitle("Trends")
        .navigationDestination(for: TrendHeroRoute.self) { r in
            TrendHeroView(heroID: r.heroID, bracketRaw: $bracketRaw)
        }
        .refreshable { await load(force: true) }
        .task {
            if bracketRaw.isEmpty {
                // Start at the user's own rank.
                let p = try? await APIClient().player(accountID)
                bracketRaw = TrendBracket.of(rankTier: p?.player.rankTier).rawValue
            }
            await load(force: false)
        }
        .onChange(of: bracketRaw) { _, _ in
            Task { await load(force: false) }
        }
    }

    private func rows(_ t: HeroTrends) -> [HeroTrendSeries] {
        let i = t.weeks.count - 1
        var list = t.heroes.filter { s in
            gameData.hero(s.heroId) != nil && (i < 0 || s.matches[i] > 0)
        }
        if !search.isEmpty {
            list = list.filter { gameData.heroName($0.heroId).localizedCaseInsensitiveContains(search) }
        }
        func key(_ s: HeroTrendSeries) -> Double {
            switch sort {
            case .winRate: return TrendMath.winRate(s, i) ?? -1
            case .pickRate: return TrendMath.pickRate(s, t, i) ?? -1
            case .banShare: return TrendMath.banShare(s, t, i) ?? -1
            case .rising: return TrendMath.delta({ TrendMath.winRate(s, $0) }, i) ?? -1
            case .name: return 0
            }
        }
        if sort == .name {
            list.sort { gameData.heroName($0.heroId) < gameData.heroName($1.heroId) }
        } else {
            list.sort { key($0) > key($1) }
        }
        return list
    }

    private func load(force: Bool) async {
        if loading { return }
        let b = bracket
        if !force, let t = trends, t.bracket == b.rawValue { return }
        loading = true
        error = nil
        do {
            let t = try await APIClient().heroTrends(b)
            if b == bracket { trends = t }
        } catch {
            self.error = error.localizedDescription
        }
        loading = false
        // The bracket may have changed while this one loaded.
        if bracket.rawValue != trends?.bracket && error == nil {
            await load(force: false)
        }
    }
}

struct TrendColumnsHeader: View {
    var body: some View {
        HStack(spacing: 6) {
            Spacer()
            Text("Win").frame(width: 50, alignment: .trailing)
            Text("Pick").frame(width: 50, alignment: .trailing)
            Text("Ban").frame(width: 46, alignment: .trailing)
        }
        .font(.caption2.bold())
        .foregroundStyle(.secondary)
        .padding(.trailing, 18)
    }
}

struct HeroTrendRow: View {
    @EnvironmentObject var gameData: GameData
    var series: HeroTrendSeries
    var trends: HeroTrends

    var body: some View {
        let s = series
        let t = trends
        let i = t.weeks.count - 1
        let win = TrendMath.winRate(s, i)
        HStack(spacing: 6) {
            HeroPortrait(heroID: s.heroId, height: 28)
            Text(gameData.heroName(s.heroId))
                .font(.subheadline.bold())
                .lineLimit(1)
                .minimumScaleFactor(0.7)
            Spacer(minLength: 2)
            TrendSparkline(values: (0..<t.weeks.count).map { TrendMath.winRate(s, $0) })
                .frame(width: 44, height: 22)
            TrendValue(value: win, delta: TrendMath.delta({ TrendMath.winRate(s, $0) }, i),
                       tint: (win ?? 0.5) >= 0.5 ? Theme.win : Theme.loss)
                .frame(width: 50, alignment: .trailing)
            TrendValue(value: TrendMath.pickRate(s, t, i), delta: TrendMath.delta({ TrendMath.pickRate(s, t, $0) }, i))
                .frame(width: 50, alignment: .trailing)
            TrendValue(value: TrendMath.banShare(s, t, i), delta: TrendMath.delta({ TrendMath.banShare(s, t, $0) }, i))
                .frame(width: 46, alignment: .trailing)
        }
        .padding(.vertical, 2)
    }
}

/// A percentage with its change from the week before underneath.
struct TrendValue: View {
    var value: Double?
    var delta: Double?
    var tint: Color = .primary

    var body: some View {
        VStack(alignment: .trailing, spacing: 1) {
            Text(TrendMath.pct(value))
                .font(.caption.bold())
                .foregroundStyle(tint)
                .monospacedDigit()
            Text(deltaText)
                .font(.caption2)
                .foregroundStyle(deltaColor)
                .monospacedDigit()
        }
    }

    private var deltaText: String {
        guard let d = delta, abs(d) >= 0.0005 else { return " " }
        return (d > 0 ? "▲" : "▼") + String(format: "%.1f", abs(d) * 100)
    }

    private var deltaColor: Color {
        guard let d = delta else { return .secondary }
        return d > 0 ? Theme.win : Theme.loss
    }
}

struct SparkPoint: Identifiable {
    var id: Int
    var value: Double
}

/// A small line of a weekly series, without axes.
struct TrendSparkline: View {
    var values: [Double?]
    var color: Color = Theme.trend

    var body: some View {
        let points: [SparkPoint] = values.enumerated().compactMap { i, v in
            v.map { SparkPoint(id: i, value: $0) }
        }
        Chart {
            ForEach(points) { p in
                LineMark(x: .value("Week", p.id), y: .value("Value", p.value))
                    .foregroundStyle(color)
            }
        }
        .chartXAxis(.hidden)
        .chartYAxis(.hidden)
        .chartYScale(domain: .automatic(includesZero: false))
        .chartLegend(.hidden)
    }
}

// MARK: - One hero

struct TrendHeroView: View {
    var heroID: Int
    @Binding var bracketRaw: String

    @EnvironmentObject var gameData: GameData
    @State private var detail: HeroTrendDetail?
    @State private var error: String?
    @State private var loading = false
    @State private var itemsByWin = false

    private var bracket: TrendBracket { TrendBracket(rawValue: bracketRaw) ?? .legendAncient }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                HStack(spacing: 12) {
                    HeroPortrait(heroID: heroID, height: 48)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(gameData.heroName(heroID)).font(.title2.bold())
                        Text("Ranked trends from STRATZ").font(.caption).foregroundStyle(.secondary)
                    }
                }
                Picker("Rank", selection: $bracketRaw) {
                    ForEach(TrendBracket.allCases) { b in
                        Text(b.short).tag(b.rawValue)
                    }
                }
                .pickerStyle(.segmented)
                if let error {
                    ErrorBanner(message: error) { Task { await load() } }
                }
                if loading && detail?.bracket != bracket.rawValue {
                    HStack {
                        Spacer()
                        ProgressView("Loading trends…")
                        Spacer()
                    }
                    .padding()
                }
                if let d = detail {
                    TrendRanksCard(detail: d, selected: bracket)
                    TrendItemsCard(detail: d, byWin: $itemsByWin)
                    TrendTalentsCard(detail: d)
                }
            }
            .padding()
        }
        .navigationTitle(gameData.heroName(heroID))
        .navigationBarTitleDisplayMode(.inline)
        .task(id: bracketRaw) { await load() }
    }

    private func load() async {
        loading = true
        error = nil
        let b = bracket
        do {
            let d = try await APIClient().heroTrend(heroID, bracket: b)
            if b == bracket { detail = d }
        } catch {
            if !(error is CancellationError) { self.error = error.localizedDescription }
        }
        loading = false
    }
}

struct TrendCard<Content: View>: View {
    var title: String
    var subtitle: String?
    @ViewBuilder var content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.headline)
            if let subtitle {
                Text(subtitle).font(.caption2).foregroundStyle(.secondary)
            }
            content
        }
        .padding()
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }
}

struct RankChartPoint: Identifiable {
    var id: String
    var week: Date
    var rank: String
    var value: Double
}

/// The hero in every bracket: latest week's numbers and win rate over the weeks.
struct TrendRanksCard: View {
    var detail: HeroTrendDetail
    var selected: TrendBracket

    var body: some View {
        TrendCard(title: "Across ranks", subtitle: "Latest week, with the change from the week before. The chart shows win rate by week.") {
            HStack {
                Text("Rank").frame(maxWidth: .infinity, alignment: .leading)
                Text("Win").frame(width: 56, alignment: .trailing)
                Text("Pick").frame(width: 56, alignment: .trailing)
                Text("Ban").frame(width: 50, alignment: .trailing)
            }
            .font(.caption2.bold())
            .foregroundStyle(.secondary)
            ForEach(detail.ranks) { r in
                let i = r.weeks.count - 1
                let win = winRate(r, i)
                HStack {
                    Text(TrendBracket(rawValue: r.bracket)?.title ?? r.bracket)
                        .font(.caption.weight(r.bracket == selected.rawValue ? .bold : .regular))
                        .frame(maxWidth: .infinity, alignment: .leading)
                    TrendValue(value: win, delta: TrendMath.delta({ winRate(r, $0) }, i),
                               tint: (win ?? 0.5) >= 0.5 ? Theme.win : Theme.loss)
                        .frame(width: 56, alignment: .trailing)
                    TrendValue(value: pickRate(r, i), delta: TrendMath.delta({ pickRate(r, $0) }, i))
                        .frame(width: 56, alignment: .trailing)
                    TrendValue(value: banShare(r, i), delta: TrendMath.delta({ banShare(r, $0) }, i))
                        .frame(width: 50, alignment: .trailing)
                }
            }
            Chart {
                ForEach(chartPoints) { p in
                    LineMark(x: .value("Week", p.week), y: .value("Win rate", p.value * 100))
                        .foregroundStyle(by: .value("Rank", p.rank))
                        .symbol(by: .value("Rank", p.rank))
                }
                RuleMark(y: .value("Even", 50))
                    .foregroundStyle(Color.gray.opacity(0.5))
                    .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 3]))
            }
            .chartYScale(domain: .automatic(includesZero: false))
            .frame(height: 170)
        }
    }

    private var chartPoints: [RankChartPoint] {
        var out: [RankChartPoint] = []
        for r in detail.ranks where r.bracket != TrendBracket.all.rawValue {
            let name = TrendBracket(rawValue: r.bracket)?.short ?? r.bracket
            for i in r.weeks.indices {
                if let v = winRate(r, i) {
                    out.append(RankChartPoint(id: "\(r.bracket)-\(i)", week: Date(timeIntervalSince1970: TimeInterval(r.weeks[i])),
                                              rank: name, value: v))
                }
            }
        }
        return out
    }

    private func winRate(_ r: RankTrendSeries, _ i: Int) -> Double? {
        guard i >= 0, i < r.matches.count else { return nil }
        return TrendMath.rate(r.wins[i], r.matches[i])
    }

    private func pickRate(_ r: RankTrendSeries, _ i: Int) -> Double? {
        guard i >= 0, i < r.matches.count, i < r.games.count else { return nil }
        return TrendMath.rate(r.matches[i], r.games[i], min: 1)
    }

    private func banShare(_ r: RankTrendSeries, _ i: Int) -> Double? {
        guard i >= 0, i < r.bans.count, i < r.totalBans.count else { return nil }
        return TrendMath.rate(r.bans[i], r.totalBans[i], min: 1)
    }
}

/// Finished items: how often they are bought and how often the buyers win, by week.
struct TrendItemsCard: View {
    @EnvironmentObject var gameData: GameData
    var detail: HeroTrendDetail
    @Binding var byWin: Bool

    var body: some View {
        let i = detail.weeks.count - 1
        TrendCard(title: "Items",
                  subtitle: "First purchase of finished items in the latest week. Buy rate is the share of the hero's games in STRATZ's sample of parsed games. Late items have high win rates partly because the game lasted long enough to buy them.") {
            Picker("Sort", selection: $byWin) {
                Text("Buy rate").tag(false)
                Text("Win rate").tag(true)
            }
            .pickerStyle(.segmented)
            if detail.items.isEmpty {
                Text("No item data for this rank.").font(.caption).foregroundStyle(.secondary)
            }
            HStack {
                Spacer()
                Text("Bought").frame(width: 56, alignment: .trailing)
                Text("Win").frame(width: 56, alignment: .trailing)
            }
            .font(.caption2.bold())
            .foregroundStyle(.secondary)
            ForEach(sorted(i)) { it in
                let win = winRate(it, i)
                HStack(spacing: 8) {
                    ItemIcon(itemID: it.itemId, size: 24)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(gameData.item(id: it.itemId)?.info.dname ?? it.name)
                            .font(.caption.bold())
                            .lineLimit(1)
                        Text(String(format: "~%.0f min", it.minute))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 2)
                    TrendSparkline(values: detail.weeks.indices.map { winRate(it, $0) })
                        .frame(width: 40, height: 20)
                    TrendValue(value: buyRate(it, i), delta: TrendMath.delta({ buyRate(it, $0) }, i))
                        .frame(width: 56, alignment: .trailing)
                    TrendValue(value: win, delta: TrendMath.delta({ winRate(it, $0) }, i),
                               tint: (win ?? 0.5) >= 0.5 ? Theme.win : Theme.loss)
                        .frame(width: 56, alignment: .trailing)
                }
            }
        }
    }

    private func sorted(_ i: Int) -> [ItemTrendSeries] {
        if byWin {
            return detail.items.sorted { (winRate($0, i) ?? -1) > (winRate($1, i) ?? -1) }
        }
        return detail.items.sorted { (buyRate($0, i) ?? -1) > (buyRate($1, i) ?? -1) }
    }

    private func buyRate(_ it: ItemTrendSeries, _ i: Int) -> Double? {
        guard i >= 0, i < it.matches.count, i < detail.sample.count else { return nil }
        return TrendMath.rate(it.matches[i], detail.sample[i], min: 1).map { min($0, 1) }
    }

    private func winRate(_ it: ItemTrendSeries, _ i: Int) -> Double? {
        guard i >= 0, i < it.matches.count else { return nil }
        return TrendMath.rate(it.wins[i], it.matches[i], min: 30)
    }
}

/// Talents by level: which side players take and how it does.
struct TrendTalentsCard: View {
    var detail: HeroTrendDetail

    var body: some View {
        let i = detail.weeks.count - 1
        TrendCard(title: "Talents", subtitle: "Latest week. Pick is the share of players who took this talent at that level.") {
            if detail.talents.isEmpty {
                Text("No talent data for this rank.").font(.caption).foregroundStyle(.secondary)
            }
            ForEach(tiers, id: \.self) { tier in
                let group = detail.talents.filter { $0.tier == tier }
                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text(tier > 0 ? "Level \(tier)" : "Other").font(.caption.bold()).foregroundStyle(Theme.gold)
                        Spacer()
                        Text("Pick").frame(width: 56, alignment: .trailing)
                        Text("Win").frame(width: 56, alignment: .trailing)
                    }
                    .font(.caption2.bold())
                    .foregroundStyle(.secondary)
                    ForEach(group) { t in
                        let win = winRate(t, i)
                        HStack(spacing: 8) {
                            Text(t.label)
                                .font(.caption)
                                .lineLimit(2)
                                .frame(maxWidth: .infinity, alignment: .leading)
                            TrendValue(value: pickRate(t, group, i), delta: TrendMath.delta({ pickRate(t, group, $0) }, i))
                                .frame(width: 56, alignment: .trailing)
                            TrendValue(value: win, delta: TrendMath.delta({ winRate(t, $0) }, i),
                                       tint: (win ?? 0.5) >= 0.5 ? Theme.win : Theme.loss)
                                .frame(width: 56, alignment: .trailing)
                        }
                    }
                }
                .padding(.vertical, 4)
            }
        }
    }

    private var tiers: [Int] {
        Array(Set(detail.talents.map(\.tier))).sorted { a, b in
            if a == 0 { return false }
            if b == 0 { return true }
            return a > b
        }
    }

    private func pickRate(_ t: TalentTrendSeries, _ group: [TalentTrendSeries], _ i: Int) -> Double? {
        guard i >= 0, i < t.matches.count else { return nil }
        let total = group.reduce(Int64(0)) { $0 + ($1.matches.count > i ? $1.matches[i] : 0) }
        return TrendMath.rate(t.matches[i], total)
    }

    private func winRate(_ t: TalentTrendSeries, _ i: Int) -> Double? {
        guard i >= 0, i < t.matches.count else { return nil }
        return TrendMath.rate(t.wins[i], t.matches[i], min: 30)
    }
}
