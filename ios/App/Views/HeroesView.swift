import AncientCore
import SwiftUI

/// Your stats on every hero you've played.
struct HeroesView: View {
    var accountID: Int64

    @EnvironmentObject var gameData: GameData
    @State private var stats: [PlayerHeroStat] = []
    @State private var error: String?
    @State private var sort = Sort.games
    @State private var search = ""
    @State private var showAll = false

    enum Sort: String, CaseIterable {
        case games = "Games", winRate = "Win rate", recent = "Recent", name = "Name"
    }

    var body: some View {
        List {
            Section {
                Picker("Sort", selection: $sort) {
                    ForEach(Sort.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented)
                Toggle("Include heroes I haven't played", isOn: $showAll)
            }
            if let error { ErrorBanner(message: error) { Task { await load() } } }
            ForEach(rows) { s in
                NavigationLink(value: HeroRoute(heroID: s.heroId)) { HeroStatRow(stat: s) }
            }
        }
        .listStyle(.plain)
        .searchable(text: $search, prompt: "Hero")
        .navigationTitle("Heroes")
        .navigationDestination(for: HeroRoute.self) { r in HeroDetailView(heroID: r.heroID, accountID: accountID) }
        .refreshable { await load() }
        .task { if stats.isEmpty { await load() } }
    }

    private var rows: [PlayerHeroStat] {
        var list = stats.filter { showAll || $0.games > 0 }
        if showAll {
            let have = Set(list.map(\.heroId))
            for h in gameData.heroes.values where !have.contains(h.id) {
                list.append(PlayerHeroStat(heroId: h.id, lastPlayed: nil, games: 0, win: 0))
            }
        }
        if !search.isEmpty {
            list = list.filter { gameData.heroName($0.heroId).localizedCaseInsensitiveContains(search) }
        }
        switch sort {
        case .games: list.sort { $0.games > $1.games }
        case .winRate: list.sort { ($0.games >= 5 ? $0.winRate : -1) > ($1.games >= 5 ? $1.winRate : -1) }
        case .recent: list.sort { ($0.lastPlayed ?? 0) > ($1.lastPlayed ?? 0) }
        case .name: list.sort { gameData.heroName($0.heroId) < gameData.heroName($1.heroId) }
        }
        return list
    }

    private func load() async {
        error = nil
        do {
            stats = try await APIClient().heroStats(accountID)
        } catch {
            self.error = error.localizedDescription
        }
    }
}

struct HeroStatRow: View {
    @EnvironmentObject var gameData: GameData
    var stat: PlayerHeroStat

    var body: some View {
        HStack(spacing: 10) {
            HeroPortrait(heroID: stat.heroId, height: 34)
            VStack(alignment: .leading, spacing: 3) {
                Text(gameData.heroName(stat.heroId)).font(.subheadline.bold())
                if let last = stat.lastPlayed, last > 0 {
                    Text("Last played \(DateText.relative(Date(timeIntervalSince1970: TimeInterval(last))))")
                        .font(.caption).foregroundStyle(.secondary)
                } else {
                    Text("Not played").font(.caption).foregroundStyle(.secondary)
                }
            }
            Spacer()
            VStack(alignment: .trailing, spacing: 3) {
                Text("\(stat.games) games").font(.subheadline).monospacedDigit()
                if stat.games > 0 {
                    Text(Format.percent(stat.win, of: stat.games))
                        .font(.caption.bold())
                        .foregroundStyle(stat.winRate >= 0.5 ? Theme.win : Theme.loss)
                }
            }
        }
        .padding(.vertical, 6)
        .padding(.horizontal, 10)
        .contentShape(Rectangle())
    }
}

struct HeroDetailView: View {
    var heroID: Int
    var accountID: Int64

    @EnvironmentObject var gameData: GameData
    @State private var stat: PlayerHeroStat?
    @State private var recent: [MatchSummary] = []

    var body: some View {
        let hero = gameData.hero(heroID)
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                RemoteImage(url: gameData.heroImageURL(heroID))
                    .frame(maxWidth: .infinity)
                    .frame(height: 190)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .overlay(alignment: .bottomLeading) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(hero?.localizedName ?? "Hero").font(.title.bold())
                            Text((hero?.roles ?? []).joined(separator: " · ")).font(.caption)
                        }
                        .padding(10)
                        .background(.ultraThinMaterial)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                        .padding(8)
                    }

                if let stat {
                    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible()), GridItem(.flexible())], spacing: 10) {
                        StatTile(title: "Games", value: "\(stat.games)")
                        StatTile(title: "Win rate", value: Format.percent(stat.win, of: stat.games),
                                 tint: stat.winRate >= 0.5 ? Theme.win : Theme.loss)
                        StatTile(title: "Wins", value: "\(stat.win)")
                        StatTile(title: "With you", value: Format.percent(stat.withWin ?? 0, of: stat.withGames ?? 0))
                        StatTile(title: "Against you", value: Format.percent(stat.againstWin ?? 0, of: stat.againstGames ?? 0))
                        StatTile(title: "Games with", value: "\(stat.withGames ?? 0)")
                    }
                }

                NavigationLink {
                    VoicelinesView(heroName: hero?.localizedName ?? "")
                } label: {
                    HStack {
                        Image(systemName: "waveform").foregroundStyle(Theme.accent)
                        Text("Voice lines").bold()
                        Spacer()
                        Image(systemName: "chevron.right").foregroundStyle(.secondary)
                    }
                    .padding()
                    .background(Theme.card)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                }
                .buttonStyle(.plain)
                .disabled(hero == nil)

                if let hero { attributes(hero) }

                if !recent.isEmpty {
                    HStack {
                        Text("Your recent games").font(.headline)
                        Spacer()
                        NavigationLink("All") { MatchListView(accountID: accountID, heroID: heroID) }
                    }
                    VStack(spacing: 0) {
                        ForEach(recent) { m in
                            NavigationLink(value: m) { MatchRow(match: m) }.buttonStyle(.plain)
                            Divider().opacity(0.3)
                        }
                    }
                    .background(Theme.card)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                }
            }
            .padding()
        }
        .navigationTitle(hero?.localizedName ?? "Hero")
        .navigationBarTitleDisplayMode(.inline)
        .navigationDestination(for: MatchSummary.self) { m in MatchDetailView(matchID: m.matchId, summary: m) }
        .task { await load() }
    }

    private func attributes(_ h: HeroInfo) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Base stats").font(.headline)
            HStack {
                attr("STR", h.baseStr, h.strGain, .red, h.primaryAttr == "str")
                attr("AGI", h.baseAgi, h.agiGain, .green, h.primaryAttr == "agi")
                attr("INT", h.baseInt, h.intGain, .cyan, h.primaryAttr == "int")
            }
            HStack {
                small("Attack", "\(Int(h.baseAttackMin ?? 0))–\(Int(h.baseAttackMax ?? 0))")
                small("Range", "\(Int(h.attackRange ?? 0))")
                small("Speed", "\(Int(h.moveSpeed ?? 0))")
                small("Armor", String(format: "%.1f", h.baseArmor ?? 0))
            }
            Text(h.attackType ?? "").font(.caption).foregroundStyle(.secondary)
        }
        .padding()
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 10))
    }

    private func attr(_ name: String, _ base: Double?, _ gain: Double?, _ color: Color, _ primary: Bool) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(name).font(.caption.bold()).foregroundStyle(color)
            Text("\(Int(base ?? 0)) + \(String(format: "%.1f", gain ?? 0))").font(.subheadline).monospacedDigit()
        }
        .padding(8)
        .frame(maxWidth: .infinity, alignment: .leading)
        .overlay(RoundedRectangle(cornerRadius: 8).stroke(primary ? color : Color.clear, lineWidth: 1.5))
    }

    private func small(_ title: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.caption2).foregroundStyle(.secondary)
            Text(value).font(.subheadline).monospacedDigit()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func load() async {
        let api = APIClient()
        if let all = try? await api.heroStats(accountID) {
            stat = all.first { $0.heroId == heroID }
        }
        recent = (try? await api.matches(accountID, limit: 10, heroID: heroID)) ?? []
    }
}
