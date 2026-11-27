import AncientCore
import SwiftUI

/// Both teams' scoreboards, like the end-of-game screen. Scrolls sideways for the wide columns.
struct ScoreboardView: View {
    var match: MatchDetail
    var highlight: Int64

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            TeamTable(title: "Radiant", color: Theme.radiant, won: match.radiantWin == true,
                      players: match.radiant, highlight: highlight)
            TeamTable(title: "Dire", color: Theme.dire, won: match.radiantWin == false,
                      players: match.dire, highlight: highlight)
            if let picks = match.picksBans, !picks.isEmpty {
                DraftView(picks: picks)
            }
        }
    }
}

private struct TeamTable: View {
    var title: String
    var color: Color
    var won: Bool
    var players: [MatchPlayer]
    var highlight: Int64

    @State private var expanded: Int?

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(title).font(.headline).foregroundStyle(color)
                if won { Text("Victory").font(.caption.bold()).foregroundStyle(Theme.gold) }
                Spacer()
                Text("\(players.reduce(0) { $0 + ($1.kills ?? 0) }) kills · \(Format.compact(players.reduce(0) { $0 + ($1.netWorth ?? 0) })) net worth")
                    .font(.caption).foregroundStyle(.secondary)
            }
            ScrollView(.horizontal, showsIndicators: false) {
                VStack(alignment: .leading, spacing: 0) {
                    headerRow
                    ForEach(players) { p in
                        PlayerRow(player: p, isMe: p.accountId == highlight)
                            .onTapGesture { expanded = expanded == p.playerSlot ? nil : p.playerSlot }
                        if expanded == p.playerSlot {
                            PlayerExtra(player: p).padding(.leading, 8).padding(.bottom, 8)
                        }
                        Divider().opacity(0.25)
                    }
                }
            }
            .background(Theme.card)
            .clipShape(RoundedRectangle(cornerRadius: 10))
        }
    }

    private var headerRow: some View {
        HStack(spacing: 0) {
            Text("Player").frame(width: 150, alignment: .leading).padding(.leading, 8)
            col("Lvl", 30)
            col("K/D/A", 70)
            col("LH/DN", 62)
            col("NW", 50)
            col("GPM", 42)
            col("XPM", 42)
            col("HD", 50)
            col("TD", 46)
            col("HH", 46)
            Text("Items").frame(width: 250, alignment: .leading).padding(.leading, 8)
        }
        .font(.caption2.bold())
        .foregroundStyle(.secondary)
        .padding(.vertical, 6)
    }

    private func col(_ s: String, _ w: CGFloat) -> some View {
        Text(s).frame(width: w, alignment: .trailing)
    }
}

private struct PlayerRow: View {
    @EnvironmentObject var gameData: GameData
    var player: MatchPlayer
    var isMe: Bool

    var body: some View {
        HStack(spacing: 0) {
            HStack(spacing: 6) {
                HeroPortrait(heroID: player.heroId, height: 26)
                VStack(alignment: .leading, spacing: 1) {
                    Text(player.displayName).font(.caption.bold()).lineLimit(1)
                    Text(RankTier.name(player.rankTier)).font(.system(size: 9)).foregroundStyle(.secondary).lineLimit(1)
                }
            }
            .frame(width: 150, alignment: .leading)
            .padding(.leading, 8)
            num(player.level, 30)
            KDAText(kills: player.kills ?? 0, deaths: player.deaths ?? 0, assists: player.assists ?? 0)
                .frame(width: 70, alignment: .trailing)
            Text("\(player.lastHits ?? 0)/\(player.denies ?? 0)").frame(width: 62, alignment: .trailing)
            Text(Format.compact(player.netWorth ?? 0)).foregroundStyle(Theme.gold).frame(width: 50, alignment: .trailing)
            num(player.goldPerMin, 42)
            num(player.xpPerMin, 42)
            Text(Format.compact(player.heroDamage ?? 0)).frame(width: 50, alignment: .trailing)
            Text(Format.compact(player.towerDamage ?? 0)).frame(width: 46, alignment: .trailing)
            Text(Format.compact(player.heroHealing ?? 0)).frame(width: 46, alignment: .trailing)
            HStack(spacing: 2) {
                ForEach(Array(player.items.enumerated()), id: \.offset) { _, id in ItemIcon(itemID: id, size: 20) }
                ItemIcon(itemID: player.itemNeutral ?? 0, size: 20)
                    .clipShape(Circle())
                if (player.aghanimsScepter ?? 0) > 0 {
                    Image(systemName: "staroflife.fill").font(.caption2).foregroundStyle(.cyan)
                }
                if (player.aghanimsShard ?? 0) > 0 {
                    Image(systemName: "diamond.fill").font(.caption2).foregroundStyle(.cyan)
                }
            }
            .frame(width: 250, alignment: .leading)
            .padding(.leading, 8)
        }
        .font(.caption)
        .monospacedDigit()
        .padding(.vertical, 6)
        .background(isMe ? Theme.accent.opacity(0.15) : Color.clear)
        .contentShape(Rectangle())
    }

    private func num(_ v: Int?, _ w: CGFloat) -> some View {
        Text(v.map { "\($0)" } ?? "–").frame(width: w, alignment: .trailing)
    }
}

/// Shown when a scoreboard row is tapped.
private struct PlayerExtra: View {
    var player: MatchPlayer

    var body: some View {
        HStack(alignment: .top, spacing: 18) {
            VStack(alignment: .leading, spacing: 4) {
                Text("Backpack").font(.caption2).foregroundStyle(.secondary)
                HStack(spacing: 2) {
                    ForEach(Array(player.backpack.enumerated()), id: \.offset) { _, id in ItemIcon(itemID: id, size: 18) }
                }
            }
            extra("Wards", "\(player.obsPlaced ?? 0) obs · \(player.senPlaced ?? 0) sen")
            extra("Stuns", player.stuns.map { String(format: "%.1fs", $0) } ?? "–")
            extra("Stacks", "\(player.campsStacked ?? 0)")
            extra("Teamfight", player.teamfightParticipation.map { String(format: "%.0f%%", $0 * 100) } ?? "–")
            extra("APM", player.actionsPerMin.map { "\($0)" } ?? "–")
        }
        .font(.caption)
    }

    private func extra(_ title: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.caption2).foregroundStyle(.secondary)
            Text(value)
        }
    }
}

private struct DraftView: View {
    var picks: [PickBan]

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Draft").font(.headline)
            ForEach([0, 1], id: \.self) { team in
                HStack(spacing: 4) {
                    Text(team == 0 ? "R" : "D").font(.caption.bold())
                        .foregroundStyle(team == 0 ? Theme.radiant : Theme.dire).frame(width: 14)
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 4) {
                            ForEach(picks.filter { $0.team == team }.sorted { $0.order < $1.order }, id: \.order) { p in
                                HeroPortrait(heroID: p.heroId, height: 22)
                                    .opacity(p.isPick ? 1 : 0.35)
                                    .overlay {
                                        if !p.isPick {
                                            Rectangle().fill(Theme.loss).frame(height: 2).rotationEffect(.degrees(-20))
                                        }
                                    }
                            }
                        }
                    }
                }
            }
        }
        .padding()
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 10))
    }
}

/// Item purchase timeline per player (parsed matches only); final items otherwise.
struct BuildsView: View {
    @EnvironmentObject var gameData: GameData
    var match: MatchDetail

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if !match.isParsed {
                Text("Purchase times need a parsed match (see Graphs). Showing final items.")
                    .font(.caption).foregroundStyle(.secondary)
            }
            ForEach(match.players) { p in
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 8) {
                        HeroPortrait(heroID: p.heroId, height: 22)
                        Text(gameData.heroName(p.heroId)).font(.subheadline.bold())
                        Text(p.displayName).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                    }
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(alignment: .top, spacing: 6) {
                            if let log = p.purchaseLog, !log.isEmpty {
                                ForEach(Array(log.filter { !Self.ignored.contains($0.key) }.enumerated()), id: \.offset) { _, e in
                                    VStack(spacing: 2) {
                                        ItemIcon(name: e.key, size: 22)
                                        Text(Format.clock(Double(e.time))).font(.system(size: 9)).foregroundStyle(.secondary)
                                    }
                                }
                            } else {
                                ForEach(Array(p.items.enumerated()), id: \.offset) { _, id in ItemIcon(itemID: id, size: 22) }
                            }
                        }
                    }
                }
                .padding(10)
                .background(Theme.team(p.isRadiantSide).opacity(0.08))
                .clipShape(RoundedRectangle(cornerRadius: 10))
            }
        }
    }

    static let ignored: Set<String> = ["tpscroll", "ward_observer", "ward_sentry", "tango", "flask", "clarity",
                                       "enchanted_mango", "faerie_fire", "smoke_of_deceit", "dust", "ward_dispenser",
                                       "blood_grenade"]
}
