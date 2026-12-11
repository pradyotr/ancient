import Foundation

// Rank-wide trends from the backend (STRATZ data): GET api/trends/heroes and api/trends/heroes/{id}.
// Every series is per week, oldest first; the last value is the latest full week.

/// A STRATZ rank bracket.
enum TrendBracket: String, CaseIterable, Identifiable {
    case heraldGuardian = "HERALD_GUARDIAN"
    case crusaderArchon = "CRUSADER_ARCHON"
    case legendAncient = "LEGEND_ANCIENT"
    case divineImmortal = "DIVINE_IMMORTAL"
    case all = "ALL"

    var id: String { rawValue }

    var title: String {
        switch self {
        case .heraldGuardian: return "Herald–Guardian"
        case .crusaderArchon: return "Crusader–Archon"
        case .legendAncient: return "Legend–Ancient"
        case .divineImmortal: return "Divine–Immortal"
        case .all: return "All ranks"
        }
    }

    var short: String {
        switch self {
        case .heraldGuardian: return "H–G"
        case .crusaderArchon: return "C–A"
        case .legendAncient: return "L–A"
        case .divineImmortal: return "D–I"
        case .all: return "All"
        }
    }

    /// The bracket of an OpenDota rank tier (54 = Legend 4).
    static func of(rankTier: Int?) -> TrendBracket {
        switch (rankTier ?? 0) / 10 {
        case 1, 2: return .heraldGuardian
        case 3, 4: return .crusaderArchon
        case 5, 6: return .legendAncient
        case 7, 8: return .divineImmortal
        default: return .legendAncient
        }
    }
}

struct HeroTrends: Decodable {
    var bracket: String
    var weeks: [Int64]
    var games: [Int64]
    var bans: [Int64]
    var heroes: [HeroTrendSeries]
}

struct HeroTrendSeries: Decodable, Identifiable {
    var heroId: Int
    var matches: [Int64]
    var wins: [Int64]
    var bans: [Int64]
    var id: Int { heroId }
}

struct HeroTrendDetail: Decodable {
    var heroId: Int
    var bracket: String
    var ranks: [RankTrendSeries]
    var weeks: [Int64]
    var sample: [Int64]
    var items: [ItemTrendSeries]
    var talents: [TalentTrendSeries]
}

struct RankTrendSeries: Decodable, Identifiable {
    var bracket: String
    var weeks: [Int64]
    var games: [Int64]
    var matches: [Int64]
    var wins: [Int64]
    var bans: [Int64]
    var totalBans: [Int64]
    var id: String { bracket }
}

struct ItemTrendSeries: Decodable, Identifiable {
    var itemId: Int
    var name: String
    var matches: [Int64]
    var wins: [Int64]
    var minute: Double
    var id: Int { itemId }
}

struct TalentTrendSeries: Decodable, Identifiable {
    var abilityId: Int
    var name: String
    var label: String
    var tier: Int
    var matches: [Int64]
    var wins: [Int64]
    var id: Int { abilityId }
}

/// Rates from the series. A rate is nil when the sample is too small to mean anything.
enum TrendMath {
    static let minGames: Int64 = 100

    static func rate(_ part: Int64, _ whole: Int64, min: Int64 = minGames) -> Double? {
        whole >= min && whole > 0 ? Double(part) / Double(whole) : nil
    }

    static func winRate(_ s: HeroTrendSeries, _ i: Int) -> Double? {
        guard i >= 0, i < s.matches.count else { return nil }
        return rate(s.wins[i], s.matches[i])
    }

    static func pickRate(_ s: HeroTrendSeries, _ t: HeroTrends, _ i: Int) -> Double? {
        guard i >= 0, i < s.matches.count, i < t.games.count else { return nil }
        return rate(s.matches[i], t.games[i], min: 1)
    }

    static func banShare(_ s: HeroTrendSeries, _ t: HeroTrends, _ i: Int) -> Double? {
        guard i >= 0, i < s.bans.count, i < t.bans.count else { return nil }
        return rate(s.bans[i], t.bans[i], min: 1)
    }

    /// Change of a rate from week i-1 to week i, nil if either is missing.
    static func delta(_ f: (Int) -> Double?, _ i: Int) -> Double? {
        guard let a = f(i), let b = f(i - 1) else { return nil }
        return a - b
    }

    static func weekLabel(_ start: Int64) -> String {
        let f = DateFormatter()
        f.dateFormat = "d MMM"
        return f.string(from: Date(timeIntervalSince1970: TimeInterval(start)))
    }

    static func pct(_ v: Double?, digits: Int = 1) -> String {
        guard let v else { return "–" }
        return String(format: "%.\(digits)f%%", v * 100)
    }

    /// A change in percentage points, with a sign: "+1.2", "-0.4".
    static func points(_ v: Double?) -> String {
        guard let v else { return "" }
        return String(format: "%+.1f", v * 100)
    }

    static func compact(_ n: Int64) -> String {
        switch n {
        case 1_000_000...: return String(format: "%.1fM", Double(n) / 1_000_000)
        case 10_000...: return String(format: "%.0fk", Double(n) / 1000)
        case 1000...: return String(format: "%.1fk", Double(n) / 1000)
        default: return "\(n)"
        }
    }
}
