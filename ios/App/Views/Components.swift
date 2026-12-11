import AncientCore
import SwiftUI

enum Theme {
    static let accent = Color(red: 0.90, green: 0.33, blue: 0.20)
    static let radiant = Color(red: 0.40, green: 0.80, blue: 0.45)
    static let dire = Color(red: 0.92, green: 0.32, blue: 0.25)
    static let win = Color(red: 0.40, green: 0.80, blue: 0.45)
    static let loss = Color(red: 0.92, green: 0.32, blue: 0.25)
    /// Trend lines on charts: must not look like the win/loss colours.
    static let trend = Color(red: 0.35, green: 0.65, blue: 1.0)
    static let gold = Color(red: 0.95, green: 0.78, blue: 0.30)
    static let card = Color.white.opacity(0.06)

    static func team(_ radiant: Bool) -> Color { radiant ? Theme.radiant : Theme.dire }
}

/// An image from a URL, cached by URLCache. Shows a placeholder while loading or on failure.
struct RemoteImage: View {
    var url: URL?
    var contentMode: ContentMode = .fill

    var body: some View {
        AsyncImage(url: url, transaction: SwiftUI.Transaction(animation: .easeOut(duration: 0.15))) { phase in
            switch phase {
            case .success(let image):
                image.resizable().aspectRatio(contentMode: contentMode)
            default:
                Rectangle().fill(Color.white.opacity(0.08))
            }
        }
    }
}

struct HeroPortrait: View {
    @EnvironmentObject var gameData: GameData
    var heroID: Int
    var height: CGFloat = 32

    var body: some View {
        RemoteImage(url: gameData.heroImageURL(heroID))
            .frame(width: height * 16 / 9, height: height)
            .clipShape(RoundedRectangle(cornerRadius: 4))
    }
}

struct ItemIcon: View {
    @EnvironmentObject var gameData: GameData
    var itemID: Int? = nil
    var name: String? = nil
    var size: CGFloat = 26

    var body: some View {
        let info: ItemInfo? = {
            if let name, !name.isEmpty { return gameData.item(named: name) }
            if let itemID { return gameData.item(id: itemID)?.info }
            return nil
        }()
        Group {
            if let info {
                RemoteImage(url: gameData.itemImageURL(info))
            } else {
                Rectangle().fill(Color.white.opacity(0.05))
            }
        }
        .frame(width: size * 1.36, height: size)
        .clipShape(RoundedRectangle(cornerRadius: 3))
    }
}

struct KDAText: View {
    var kills: Int
    var deaths: Int
    var assists: Int

    var body: some View {
        HStack(spacing: 2) {
            Text("\(kills)").foregroundStyle(Theme.win)
            Text("/").foregroundStyle(.secondary)
            Text("\(deaths)").foregroundStyle(Theme.loss)
            Text("/").foregroundStyle(.secondary)
            Text("\(assists)")
        }
        .monospacedDigit()
    }
}

struct WinLossBadge: View {
    var won: Bool?

    var body: some View {
        Text(won == nil ? "–" : (won! ? "W" : "L"))
            .font(.caption.bold())
            .frame(width: 22, height: 22)
            .background((won == nil ? Color.gray : (won! ? Theme.win : Theme.loss)).opacity(0.85))
            .clipShape(RoundedRectangle(cornerRadius: 5))
    }
}

struct StatTile: View {
    var title: String
    var value: String
    var tint: Color = .primary

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.caption).foregroundStyle(.secondary)
            Text(value).font(.title3.bold()).foregroundStyle(tint).monospacedDigit()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(Theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 10))
    }
}

struct ErrorBanner: View {
    var message: String
    var retry: (() -> Void)?

    var body: some View {
        VStack(spacing: 10) {
            Image(systemName: "exclamationmark.triangle").font(.title2).foregroundStyle(.orange)
            Text(message).multilineTextAlignment(.center).font(.callout)
            if let retry {
                Button("Try again", action: retry).buttonStyle(.bordered)
            }
        }
        .padding()
        .frame(maxWidth: .infinity)
    }
}

enum DateText {
    static func relative(_ date: Date) -> String {
        let f = RelativeDateTimeFormatter()
        f.unitsStyle = .short
        return f.localizedString(for: date, relativeTo: Date())
    }

    static func medium(_ date: Date) -> String {
        let f = DateFormatter()
        f.dateStyle = .medium
        f.timeStyle = .short
        return f.string(from: date)
    }
}

extension Int {
    var duration: String { Format.clock(Double(self)) }
}
