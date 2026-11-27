import Foundation

/// The replay timeline produced by the backend (server/internal/replay/timeline.go).
/// Times are the game clock in seconds (0 = horn, negative = pre-game). Positions are world units.
public struct ReplayTimeline: Codable, Sendable {
    public var version: Int
    public var matchId: Int64
    public var gameBuild: Int
    public var start: Double
    public var interval: Double
    public var frames: Int
    public var end: Double
    public var players: [TimelinePlayer]
    public var unitInterval: Double
    public var unitStride: Int
    public var unitFrames: [[Int32]]
    public var buildings: [TimelineBuilding]
    public var wards: [TimelineWard]
    public var events: [ReplayEvent]

    enum CodingKeys: String, CodingKey {
        case version, matchId, gameBuild, start, interval, frames, end, players
        case unitInterval, unitStride, unitFrames, buildings, wards, events
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        version = try c.decode(Int.self, forKey: .version)
        matchId = try c.decode(Int64.self, forKey: .matchId)
        gameBuild = try c.decodeIfPresent(Int.self, forKey: .gameBuild) ?? 0
        start = try c.decode(Double.self, forKey: .start)
        interval = try c.decode(Double.self, forKey: .interval)
        frames = try c.decode(Int.self, forKey: .frames)
        end = try c.decode(Double.self, forKey: .end)
        players = try c.decodeIfPresent([TimelinePlayer].self, forKey: .players) ?? []
        unitInterval = try c.decodeIfPresent(Double.self, forKey: .unitInterval) ?? 1
        unitStride = try c.decodeIfPresent(Int.self, forKey: .unitStride) ?? 5
        // A frame with no units can arrive as null.
        let rawUnits = try c.decodeIfPresent([[Int32]?].self, forKey: .unitFrames) ?? []
        unitFrames = rawUnits.map { $0 ?? [] }
        buildings = try c.decodeIfPresent([TimelineBuilding].self, forKey: .buildings) ?? []
        wards = try c.decodeIfPresent([TimelineWard].self, forKey: .wards) ?? []
        events = try c.decodeIfPresent([ReplayEvent].self, forKey: .events) ?? []
    }
}

public struct TimelinePlayer: Codable, Sendable {
    public var slot: Int
    public var team: Int
    public var accountId: Int64
    public var name: String
    public var heroId: Int
    public var heroName: String
    public var x: [Int32]
    public var y: [Int32]
    public var hp: [Int32]
    public var maxHp: [Int32]
    public var mana: [Int32]
    public var maxMana: [Int32]
    public var level: [Int32]
    public var alive: [Int32]
    public var netWorth: [Int32]
    public var gold: [Int32]
    public var xp: [Int32]
    public var lastHits: [Int32]
    public var denies: [Int32]
    public var kills: [Int32]
    public var deaths: [Int32]
    public var assists: [Int32]
    public var items: [ItemState]

    public var isRadiant: Bool { team == 2 }

    enum CodingKeys: String, CodingKey {
        case slot, team, accountId, name, heroId, heroName, x, y, hp, maxHp, mana, maxMana, level, alive
        case netWorth, gold, xp, lastHits, denies, kills, deaths, assists, items
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        func arr(_ k: CodingKeys) throws -> [Int32] { try c.decodeIfPresent([Int32].self, forKey: k) ?? [] }
        slot = try c.decode(Int.self, forKey: .slot)
        team = try c.decode(Int.self, forKey: .team)
        accountId = try c.decodeIfPresent(Int64.self, forKey: .accountId) ?? 0
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        heroId = try c.decodeIfPresent(Int.self, forKey: .heroId) ?? 0
        heroName = try c.decodeIfPresent(String.self, forKey: .heroName) ?? ""
        x = try arr(.x); y = try arr(.y)
        hp = try arr(.hp); maxHp = try arr(.maxHp)
        mana = try arr(.mana); maxMana = try arr(.maxMana)
        level = try arr(.level); alive = try arr(.alive)
        netWorth = try arr(.netWorth); gold = try arr(.gold); xp = try arr(.xp)
        lastHits = try arr(.lastHits); denies = try arr(.denies)
        kills = try arr(.kills); deaths = try arr(.deaths); assists = try arr(.assists)
        items = try c.decodeIfPresent([ItemState].self, forKey: .items) ?? []
    }
}

/// A hero's inventory from `t` on. Slots: 6 inventory, 3 backpack, teleport, neutral, enchantment.
public struct ItemState: Codable, Sendable {
    public var t: Double
    public var slots: [String]
}

public struct TimelineBuilding: Codable, Sendable {
    public var name: String
    public var type: String
    public var team: Int
    public var x: Int32
    public var y: Int32
    public var maxHp: Int32
    /// [clock * 10, hp] pairs, in time order.
    public var hp: [[Int]]
    public var death: Double

    enum CodingKeys: String, CodingKey { case name, type, team, x, y, maxHp, hp, death }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        type = try c.decodeIfPresent(String.self, forKey: .type) ?? "tower"
        team = try c.decode(Int.self, forKey: .team)
        x = try c.decode(Int32.self, forKey: .x)
        y = try c.decode(Int32.self, forKey: .y)
        maxHp = try c.decodeIfPresent(Int32.self, forKey: .maxHp) ?? 0
        hp = try c.decodeIfPresent([[Int]].self, forKey: .hp) ?? []
        death = try c.decodeIfPresent(Double.self, forKey: .death) ?? 0
    }
}

public struct TimelineWard: Codable, Sendable {
    public var type: String // observer, sentry
    public var team: Int
    public var owner: Int
    public var x: Int32
    public var y: Int32
    public var start: Double
    public var end: Double
}

public struct ReplayEvent: Codable, Sendable {
    public var t: Double
    public var type: String // kill, building, roshan, tormentor, firstblood, buyback
    public var victim: Int
    public var killer: Int
    public var assists: [Int]?
    public var name: String?
    public var team: Int?
    public var x: Int32?
    public var y: Int32?
}

/// Unit kinds in unit frames (see server KindLane...).
public enum UnitKind: Int32, Sendable {
    case lane = 0, siege, neutral, courier, roshan, tormentor, illusion, summon, rune
}

/// One unit in a unit frame.
public struct UnitSample: Sendable, Equatable {
    public var x: Double
    public var y: Double
    public var team: Int
    public var kind: UnitKind
    /// Health percent, or the rune type for runes.
    public var extra: Int
}

extension ReplayTimeline {
    public static func decode(_ data: Data) throws -> ReplayTimeline {
        try JSONDecoder().decode(ReplayTimeline.self, from: data)
    }
}
