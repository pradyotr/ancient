import AncientCore
import Foundation
import SwiftUI

// Match analysis and progression, from /api/analysis/{id} and /api/players/{id}/progress.
// These are decoded with a plain JSONDecoder: their keys are already camelCase, and the metric
// dictionaries use snake_case keys ("lane_win") that .convertFromSnakeCase would rewrite.

/// Describes one metric. The server sends the list, so new metrics need no app update.
struct MetricDef: Decodable, Hashable, Identifiable {
    var key: String
    var name: String
    var group: String
    /// pct (0...1), gold, xp, count, sec or perMin.
    var unit: String
    /// "high" or "low".
    var better: String
    var description: String
    var needsFacts: Bool?

    var id: String { key }
    var higherIsBetter: Bool { better != "low" }
}

struct AnalysisFinding: Decodable, Hashable {
    var code: String
    /// great, good, inaccuracy, mistake, blunder.
    var severity: String
    /// Game clock; nil for findings about the whole game.
    var t: Double?
    var title: String
    var detail: String
}

struct PlayerAnalysis: Decodable {
    var slot: Int
    var team: Int
    var accountId: Int64
    var name: String
    var heroId: Int
    var heroName: String
    var lane: String
    var laneRole: String
    var position: Int
    var rankTier: Int?
    var won: Bool?
    var metrics: [String: Double]?
    var findings: [AnalysisFinding]?

    var values: [String: Double] { metrics ?? [:] }
    var allFindings: [AnalysisFinding] { findings ?? [] }
    var isCore: Bool { (1...3).contains(position) }
    var isRadiant: Bool { team == 2 }
}

struct AnalysisReport: Decodable {
    var version: Int
    var matchId: Int64
    var startTime: Int64?
    var duration: Double
    var radiantWin: Bool?
    /// The replay's facts were missing, so some metrics are left out.
    var partial: Bool
    var players: [PlayerAnalysis]
    var defs: [MetricDef]?
}

struct StatsProgress: Decodable {
    var accountId: Int64
    var defs: [MetricDef]
    /// Oldest first.
    var matches: [ProgressEntry]
    /// Average of the same-role players in the same matches (same rank).
    var benchmarks: [String: Double]
    var recurring: [RecurringIssue]
}

struct ProgressEntry: Decodable, Identifiable {
    var matchId: Int64
    var startTime: Int64?
    var slot: Int
    var heroId: Int
    var won: Bool?
    var lane: String
    var laneRole: String
    var position: Int
    var rankTier: Int?
    var partial: Bool
    var metrics: [String: Double]?
    var severities: [String: Int]?

    var id: Int64 { matchId }
    var values: [String: Double] { metrics ?? [:] }
}

struct RecurringIssue: Decodable, Identifiable {
    var code: String
    var title: String
    var tip: String
    var severity: String
    var matches: Int
    var count: Int
    var recentShare: Double
    var earlierShare: Double
    var earlierN: Int

    var id: String { code }
}

/// Finding severities, chess.com style.
enum Severity {
    static let order = ["great", "good", "inaccuracy", "mistake", "blunder"]

    static func label(_ s: String) -> String {
        switch s {
        case "great": return "Great"
        case "good": return "Good"
        case "inaccuracy": return "Inaccuracy"
        case "mistake": return "Mistake"
        case "blunder": return "Blunder"
        default: return s.capitalized
        }
    }

    static func glyph(_ s: String) -> String {
        switch s {
        case "great": return "!!"
        case "good": return "!"
        case "inaccuracy": return "?!"
        case "mistake": return "?"
        case "blunder": return "??"
        default: return "•"
        }
    }

    static func color(_ s: String) -> Color {
        switch s {
        case "great": return Color(red: 0.30, green: 0.75, blue: 0.95)
        case "good": return Theme.win
        case "inaccuracy": return Color(red: 0.95, green: 0.80, blue: 0.30)
        case "mistake": return Color(red: 0.95, green: 0.55, blue: 0.20)
        case "blunder": return Theme.loss
        default: return .gray
        }
    }

    static func rank(_ s: String) -> Int { order.firstIndex(of: s) ?? 0 }
}

enum AnalysisText {
    static let groups = ["laning", "farming", "fighting", "vision", "mechanics"]

    static func group(_ g: String) -> String { g.capitalized }

    static func laneRole(_ r: String) -> String {
        switch r {
        case "safe": return "Safe lane"
        case "mid": return "Mid lane"
        case "off": return "Off lane"
        case "jungle": return "Jungle"
        case "roam": return "Roaming"
        default: return r.capitalized
        }
    }

    /// Formats a metric value for its unit.
    static func value(_ v: Double, unit: String) -> String {
        switch unit {
        case "pct": return String(format: "%.0f%%", v * 100)
        case "gold", "xp": return Format.compact(Int(v.rounded()))
        case "sec": return Format.clock(v)
        case "perMin": return abs(v) >= 100 ? String(format: "%.0f", v) : String(format: "%.1f", v)
        default: return v == v.rounded() ? String(format: "%.0f", v) : String(format: "%.1f", v)
        }
    }

    /// The value as drawn on a chart: percentages as 0-100.
    static func chartValue(_ v: Double, unit: String) -> Double { unit == "pct" ? v * 100 : v }
}
