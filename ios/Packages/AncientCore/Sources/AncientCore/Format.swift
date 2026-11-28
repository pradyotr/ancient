import Foundation

public enum Format {
    /// Game clock: "-1:30", "0:05", "42:17", "1:02:03".
    public static func clock(_ seconds: Double) -> String {
        let neg = seconds < 0
        let s = Int(abs(seconds).rounded(.down))
        let h = s / 3600, m = (s % 3600) / 60, sec = s % 60
        let body = h > 0 ? String(format: "%d:%02d:%02d", h, m, sec) : String(format: "%d:%02d", m, sec)
        return neg ? "-" + body : body
    }

    /// 12345 -> "12.3k", 950 -> "950".
    public static func compact(_ value: Int) -> String {
        let a = abs(value)
        if a >= 1_000_000 { return String(format: "%.1fM", Double(value) / 1_000_000) }
        if a >= 10_000 { return String(format: "%.0fk", Double(value) / 1000) }
        if a >= 1000 { return String(format: "%.1fk", Double(value) / 1000) }
        return "\(value)"
    }

    public static func percent(_ part: Int, of total: Int) -> String {
        guard total > 0 else { return "–" }
        return String(format: "%.1f%%", 100 * Double(part) / Double(total))
    }
}

/// Medal from OpenDota's rank_tier (tens digit = medal, units digit = stars).
public enum RankTier {
    public static let medals = ["Uncalibrated", "Herald", "Guardian", "Crusader", "Archon", "Legend",
                                "Ancient", "Divine", "Immortal"]

    public static func name(_ tier: Int?) -> String {
        guard let tier, tier > 0 else { return "Uncalibrated" }
        let medal = tier / 10, stars = tier % 10
        guard medal >= 1, medal < medals.count else { return "Unknown" }
        if medal == 8 { return "Immortal" }
        return stars > 0 ? "\(medals[medal]) \(stars)" : medals[medal]
    }

    public static func medal(_ tier: Int?) -> Int { (tier ?? 0) / 10 }
    public static func stars(_ tier: Int?) -> Int { (tier ?? 0) % 10 }
}

public enum SteamID {
    public static let base: Int64 = 76_561_197_960_265_728

    /// Accepts a Friend ID (32-bit account id) or a SteamID64 and returns the account id.
    public static func accountID(from input: String) -> Int64? {
        let digits = input.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let n = Int64(digits), n > 0 else { return nil }
        if n > base { return n - base }
        return n < 1 << 32 ? n : nil
    }
}

/// Converts Dota world coordinates to positions on the bundled overview image.
/// The overview (1024x1024) covers these world bounds; calibrated against towers and fountains.
public struct MapGeometry: Sendable {
    public var minX: Double
    public var maxX: Double
    public var minY: Double
    public var maxY: Double

    public static let current = MapGeometry(minX: -9317, maxX: 9738, minY: -9463, maxY: 9135)

    public var width: Double { maxX - minX }
    public var height: Double { maxY - minY }
    public var centerX: Double { (minX + maxX) / 2 }
    public var centerY: Double { (minY + maxY) / 2 }

    /// 0..1 across the image from the left edge / from the top edge.
    public func normalized(x: Double, y: Double) -> (u: Double, v: Double) {
        ((x - minX) / width, (maxY - y) / height)
    }
}

/// Announcer names for multi-kill and kill-streak events.
public enum Streaks {
    public static func name(_ e: ReplayEvent) -> String? {
        let n = e.count ?? 0
        switch e.type {
        case "multikill":
            switch n {
            case 2: return "Double Kill"
            case 3: return "Triple Kill"
            case 4: return "Ultra Kill"
            default: return n >= 5 ? "Rampage!" : nil
            }
        case "streak":
            switch n {
            case 3: return "Killing Spree"
            case 4: return "Dominating"
            case 5: return "Mega Kill"
            case 6: return "Unstoppable"
            case 7: return "Wicked Sick"
            case 8: return "Monster Kill"
            case 9: return "Godlike"
            default: return n >= 10 ? "Beyond Godlike" : nil
            }
        default:
            return nil
        }
    }

    /// 0 (smallest) to 5 (rampage / beyond godlike), for size and colour.
    public static func tier(_ e: ReplayEvent) -> Int {
        let n = e.count ?? 0
        if e.type == "multikill" {
            switch n {
            case ...2: return 1
            case 3: return 2
            case 4: return 4
            default: return 5
            }
        }
        switch n {
        case ...4: return 0
        case 5...6: return 1
        case 7: return 2
        case 8: return 3
        case 9: return 4
        default: return 5
        }
    }
}
