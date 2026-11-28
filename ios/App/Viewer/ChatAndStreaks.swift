import AncientCore
import SwiftUI

/// The hero's spells with their levels. Tap one for its name. Stolen spells (Rubick) have a purple frame.
struct AbilityRow: View {
    var abilities: [AbilitySlot]
    var version: Int
    var heroName: String
    @State private var picked: String?

    static let stolenColor = Color(red: 0.75, green: 0.35, blue: 0.95)

    var body: some View {
        if abilities.isEmpty {
            if version < 3 {
                Text("Update this replay to see spells and levels").font(.caption2).foregroundStyle(.secondary)
            }
        } else {
            VStack(alignment: .leading, spacing: 3) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 5) {
                        ForEach(Array(abilities.enumerated()), id: \.offset) { _, a in
                            cell(a)
                        }
                    }
                }
                if let name = picked, let a = abilities.first(where: { $0.name == name }) {
                    Text(Self.displayName(a.name, heroName: heroName)
                         + (a.level > 0 ? " · level \(a.level)" : " · not learned")
                         + (a.stolen ? " · stolen" : ""))
                        .font(.caption2)
                        .foregroundStyle(a.stolen ? Self.stolenColor : Color.white)
                }
            }
        }
    }

    private func cell(_ a: AbilitySlot) -> some View {
        let learned = a.level > 0
        return VStack(spacing: 2) {
            ZStack(alignment: .bottomTrailing) {
                RemoteImage(url: SpellIcons.url(a.name))
                    .frame(width: 30, height: 30)
                    .opacity(learned ? 1 : 0.35)
                if learned {
                    Text("\(a.level)")
                        .font(.system(size: 9, weight: .bold))
                        .foregroundStyle(Theme.gold)
                        .padding(.horizontal, 3)
                        .background(Color.black.opacity(0.75))
                }
            }
            .frame(width: 30, height: 30)
            .clipShape(RoundedRectangle(cornerRadius: 5))
            .overlay(RoundedRectangle(cornerRadius: 5)
                .stroke(a.stolen ? Self.stolenColor : Color.white.opacity(0.25), lineWidth: a.stolen ? 2 : 1))
            HStack(spacing: 1) {
                ForEach(0..<min(max(a.level, 1), 6), id: \.self) { k in
                    Rectangle()
                        .fill(k < a.level ? Theme.gold : Color.white.opacity(0.2))
                        .frame(width: 4, height: 2)
                }
            }
        }
        .contentShape(Rectangle())
        .onTapGesture { picked = picked == a.name ? nil : a.name }
    }

    /// "antimage_mana_break" -> "Mana Break" (drops the hero prefix when it matches).
    static func displayName(_ raw: String, heroName: String) -> String {
        var name = raw
        let hero = heroName.replacingOccurrences(of: "npc_dota_hero_", with: "")
        if !hero.isEmpty, name.hasPrefix(hero + "_") {
            name = String(name.dropFirst(hero.count + 1))
        }
        return name.split(separator: "_").map { $0.prefix(1).uppercased() + $0.dropFirst() }.joined(separator: " ")
    }
}

/// The last chat lines at the current time, like the in-game chat box.
struct ChatPanel: View {
    @ObservedObject var controller: ReplayController

    var body: some View {
        let t = controller.clock
        let lines = controller.playback.chat(at: t, limit: 6)
        VStack(alignment: .leading, spacing: 3) {
            if lines.isEmpty {
                Text(emptyText)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
            ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
                row(line, old: t - line.t > 30)
            }
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .frame(maxWidth: 380, alignment: .leading)
        .background(Color.black.opacity(0.45), in: RoundedRectangle(cornerRadius: 10))
        .foregroundStyle(.white)
    }

    private var emptyText: String {
        if controller.timeline.version < 3 { return "Update this replay to see chat" }
        return controller.timeline.chat.isEmpty ? "No chat in this game" : "No chat yet"
    }

    private func row(_ line: ChatLine, old: Bool) -> some View {
        let p: TimelinePlayer? = controller.playerIndex(slot: line.slot).map { controller.timeline.players[$0] }
        let teamColor = (p?.isRadiant ?? false) ? Theme.radiant : Theme.dire
        let team = line.channel == "team"
        return HStack(alignment: .center, spacing: 4) {
            Text(team ? "[Team]" : "[All]")
                .font(.system(size: 11, weight: .bold))
                .foregroundStyle(team ? teamColor : Color.white.opacity(0.8))
            if let p {
                HeroPortrait(heroID: p.heroId, height: 12)
            }
            (Text(p?.name ?? "?").foregroundColor(teamColor).fontWeight(.semibold)
             + Text(": " + line.text).foregroundColor(.white))
                .font(.system(size: 12))
                .lineLimit(2)
        }
        // Lines older than 30 seconds fade like in the game.
        .opacity(old ? 0.55 : 1)
    }
}

/// Big announcer-style banners for multi-kills and kill streaks.
struct StreakBanners: View {
    @ObservedObject var controller: ReplayController

    var body: some View {
        VStack(spacing: 4) {
            ForEach(controller.banners) { b in
                StreakBannerView(controller: controller, banner: b)
            }
        }
    }

    static func color(tier: Int) -> Color {
        switch tier {
        case 0: return Color(red: 0.49, green: 0.88, blue: 0.49)
        case 1: return Color(red: 0.35, green: 0.78, blue: 0.98)
        case 2: return Color(red: 0.75, green: 0.35, blue: 0.95)
        case 3: return Color(red: 1.0, green: 0.62, blue: 0.04)
        case 4: return Color(red: 1.0, green: 0.27, blue: 0.23)
        default: return Color(red: 1.0, green: 0.84, blue: 0.04)
        }
    }
}

/// One banner: pops in, holds and fades, then removes itself.
struct StreakBannerView: View {
    @ObservedObject var controller: ReplayController
    var banner: ReplayController.StreakBanner
    @State private var scale: CGFloat = 2.2
    @State private var opacity: Double = 0

    var body: some View {
        let e = banner.event
        let tier = Streaks.tier(e)
        let color = StreakBanners.color(tier: tier)
        let p: TimelinePlayer? = controller.playerIndex(slot: e.killer).map { controller.timeline.players[$0] }
        return HStack(spacing: 10) {
            if let p {
                HeroPortrait(heroID: p.heroId, height: 26)
            }
            Text((Streaks.name(e) ?? "").uppercased())
                .font(.system(size: CGFloat(20 + tier * 3), weight: .black))
                .foregroundStyle(color)
                .shadow(color: color.opacity(0.8), radius: CGFloat(8 + tier * 2))
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 6)
        .background(Color.black.opacity(0.55), in: Capsule())
        .overlay(Capsule().stroke(color, lineWidth: 2))
        .scaleEffect(scale)
        .opacity(opacity)
        .onAppear {
            withAnimation(.easeOut(duration: 0.15)) { opacity = 1 }
            withAnimation(.spring(response: 0.35, dampingFraction: 0.45)) { scale = 1 }
            let hold = 1.6 + Double(tier) * 0.25
            DispatchQueue.main.asyncAfter(deadline: .now() + hold) {
                withAnimation(.easeIn(duration: 0.45)) { opacity = 0 }
            }
            let id = banner.id
            let c = controller
            DispatchQueue.main.asyncAfter(deadline: .now() + hold + 0.5) {
                c.removeBanner(id)
            }
        }
    }
}
