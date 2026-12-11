import AncientCore
import SwiftUI

struct ProfileView: View {
    var accountID: Int64

    @EnvironmentObject var gameData: GameData
    @State private var player: PlayerResponse?
    @State private var recent: [MatchSummary] = []
    @State private var heroes: [PlayerHeroStat] = []
    @State private var error: String?
    @State private var loading = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if let player {
                    header(player)
                    stats(player)
                    advancedStatsLink
                } else if loading {
                    ProgressView().frame(maxWidth: .infinity).padding(.top, 60)
                }
                if let error { ErrorBanner(message: error) { Task { await load() } } }

                if !recent.isEmpty {
                    recentForm
                    sectionTitle("Recent matches")
                    VStack(spacing: 0) {
                        ForEach(recent.prefix(10)) { m in
                            NavigationLink(value: m) { MatchRow(match: m) }
                                .buttonStyle(.plain)
                            Divider().opacity(0.3)
                        }
                    }
                    .background(Theme.card)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                }

                if !heroes.isEmpty {
                    sectionTitle("Most played heroes")
                    VStack(spacing: 0) {
                        ForEach(heroes.prefix(8)) { h in
                            NavigationLink(value: HeroRoute(heroID: h.heroId)) {
                                HeroStatRow(stat: h)
                            }
                            .buttonStyle(.plain)
                            Divider().opacity(0.3)
                        }
                    }
                    .background(Theme.card)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                }
            }
            .padding()
        }
        .navigationTitle(player?.player.profile?.personaname ?? "Profile")
        .navigationDestination(for: MatchSummary.self) { m in MatchDetailView(matchID: m.matchId, summary: m) }
        .navigationDestination(for: HeroRoute.self) { r in HeroDetailView(heroID: r.heroID, accountID: accountID) }
        .refreshable { await load() }
        .task { if player == nil { await load() } }
    }

    private var advancedStatsLink: some View {
        NavigationLink {
            AdvancedStatsView(accountID: accountID)
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "chart.line.uptrend.xyaxis").font(.title2).foregroundStyle(Theme.accent)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Advanced stats").font(.subheadline.bold())
                    Text("Progress and recurring mistakes from analysed matches")
                        .font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                Image(systemName: "chevron.right").font(.caption).foregroundStyle(.secondary)
            }
            .padding()
            .background(Theme.card)
            .clipShape(RoundedRectangle(cornerRadius: 12))
        }
        .buttonStyle(.plain)
    }

    private func sectionTitle(_ s: String) -> some View {
        Text(s).font(.headline).padding(.top, 4)
    }

    private func header(_ p: PlayerResponse) -> some View {
        HStack(spacing: 14) {
            RemoteImage(url: URL(string: p.player.profile?.avatarfull ?? ""))
                .frame(width: 72, height: 72)
                .clipShape(RoundedRectangle(cornerRadius: 12))
            VStack(alignment: .leading, spacing: 4) {
                Text(p.player.profile?.personaname ?? "Unknown").font(.title2.bold())
                HStack(spacing: 6) {
                    MedalView(rankTier: p.player.rankTier)
                    Text(RankTier.name(p.player.rankTier)).font(.subheadline)
                    if let lb = p.player.leaderboardRank { Text("#\(lb)").font(.subheadline.bold()) }
                }
                Text("Friend ID \(accountID)").font(.caption).foregroundStyle(.secondary)
            }
        }
    }

    private func stats(_ p: PlayerResponse) -> some View {
        let wl = p.wl ?? WinLoss(win: 0, lose: 0)
        return LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible()), GridItem(.flexible())], spacing: 10) {
            StatTile(title: "Wins", value: "\(wl.win)", tint: Theme.win)
            StatTile(title: "Losses", value: "\(wl.lose)", tint: Theme.loss)
            StatTile(title: "Win rate", value: Format.percent(wl.win, of: wl.total))
        }
    }

    private var recentForm: some View {
        let last = recent.prefix(20)
        let wins = last.filter { $0.won == true }.count
        let k = last.reduce(0) { $0 + $1.kills }, d = last.reduce(0) { $0 + $1.deaths }, a = last.reduce(0) { $0 + $1.assists }
        let n = max(last.count, 1)
        return VStack(alignment: .leading, spacing: 8) {
            sectionTitle("Last \(last.count) games")
            HStack(spacing: 3) {
                ForEach(Array(last.reversed()), id: \.matchId) { m in
                    RoundedRectangle(cornerRadius: 2)
                        .fill(m.won == true ? Theme.win : Theme.loss)
                        .frame(height: 18)
                }
            }
            HStack {
                Text("\(wins)W \(last.count - wins)L").bold()
                Spacer()
                Text(String(format: "Avg KDA %.1f / %.1f / %.1f", Double(k) / Double(n), Double(d) / Double(n), Double(a) / Double(n)))
                    .foregroundStyle(.secondary)
            }
            .font(.subheadline)
        }
    }

    private func load() async {
        loading = true
        defer { loading = false }
        error = nil
        let api = APIClient()
        do {
            async let p = api.player(accountID)
            async let m = api.matches(accountID, limit: 20)
            async let h = api.heroStats(accountID)
            player = try await p
            recent = try await m
            heroes = (try? await h) ?? []
        } catch {
            self.error = error.localizedDescription
        }
    }
}

struct HeroRoute: Hashable {
    var heroID: Int
}

/// Rank medal: the medal number in a circle, with stars underneath.
struct MedalView: View {
    var rankTier: Int?

    var body: some View {
        let medal = RankTier.medal(rankTier)
        let colors: [Color] = [.gray, .brown, .gray, .green, .yellow, .cyan, .blue, .purple, Theme.gold]
        let c = colors[min(max(medal, 0), colors.count - 1)]
        ZStack {
            Circle().fill(c.opacity(0.25))
            Circle().stroke(c, lineWidth: 2)
            Text(medal > 0 ? "\(medal)" : "?").font(.caption2.bold())
        }
        .frame(width: 22, height: 22)
        .overlay(alignment: .bottom) {
            if RankTier.stars(rankTier) > 0 && medal < 8 {
                Text(String(repeating: "★", count: RankTier.stars(rankTier)))
                    .font(.system(size: 6)).foregroundStyle(Theme.gold)
                    .offset(y: 8)
            }
        }
    }
}
