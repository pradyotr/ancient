import AncientCore
import SwiftUI

struct MatchListView: View {
    var accountID: Int64
    var heroID: Int? = nil

    @EnvironmentObject var gameData: GameData
    @State private var matches: [MatchSummary] = []
    @State private var error: String?
    @State private var loading = false
    @State private var reachedEnd = false

    var body: some View {
        List {
            ForEach(matches) { m in
                NavigationLink(value: m) { MatchRow(match: m) }
                    .listRowInsets(EdgeInsets(top: 0, leading: 8, bottom: 0, trailing: 12))
                    .onAppear {
                        if m.matchId == matches.last?.matchId { Task { await loadMore() } }
                    }
            }
            if loading {
                HStack { Spacer(); ProgressView(); Spacer() }
            }
            if let error {
                ErrorBanner(message: error) { Task { await reload() } }
            }
        }
        .listStyle(.plain)
        .navigationTitle(heroID.map { gameData.heroName($0) } ?? "Matches")
        .navigationDestination(for: MatchSummary.self) { m in MatchDetailView(matchID: m.matchId, summary: m) }
        .refreshable { await reload() }
        .task { if matches.isEmpty { await reload() } }
    }

    private func reload() async {
        reachedEnd = false
        matches = []
        await loadMore()
    }

    private func loadMore() async {
        guard !loading, !reachedEnd else { return }
        loading = true
        defer { loading = false }
        error = nil
        do {
            let page = try await APIClient().matches(accountID, limit: 30, offset: matches.count, heroID: heroID)
            if page.isEmpty { reachedEnd = true }
            let known = Set(matches.map(\.matchId))
            matches.append(contentsOf: page.filter { !known.contains($0.matchId) })
        } catch {
            self.error = error.localizedDescription
        }
    }
}

struct MatchRow: View {
    @EnvironmentObject var gameData: GameData
    var match: MatchSummary

    var body: some View {
        HStack(spacing: 10) {
            Rectangle()
                .fill(match.won == true ? Theme.win : (match.won == false ? Theme.loss : .gray))
                .frame(width: 3)
            HeroPortrait(heroID: match.heroId, height: 36)
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(gameData.heroName(match.heroId)).font(.subheadline.bold()).lineLimit(1)
                    if match.version != nil {
                        Image(systemName: "chart.xyaxis.line").font(.caption2).foregroundStyle(.secondary)
                    }
                }
                Text([GameNames.lobby(match.lobbyType), GameNames.mode(match.gameMode)].compactMap { $0 }.joined(separator: " · "))
                    .font(.caption).foregroundStyle(.secondary).lineLimit(1)
            }
            Spacer(minLength: 4)
            VStack(alignment: .trailing, spacing: 3) {
                KDAText(kills: match.kills, deaths: match.deaths, assists: match.assists)
                    .font(.subheadline)
                Text("\(match.duration.duration) · \(DateText.relative(match.date))")
                    .font(.caption).foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 8)
        .contentShape(Rectangle())
    }
}
