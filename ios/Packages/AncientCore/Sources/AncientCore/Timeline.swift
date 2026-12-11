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
    /// Ability and item uses, in time order (version 2+).
    public var casts: [SpellCast]
    /// Protective modifiers on heroes, in start order (version 2+).
    public var buffs: [HeroBuff]
    /// All and team chat, in time order (version 3+).
    public var chat: [ChatLine]

    /// The format the backend writes now. Older timelines lack spells (v1) or abilities, chat and
    /// streaks (v2), or have event times shifted by pauses (v3); download them again to fix them.
    public static let currentVersion = 4

    enum CodingKeys: String, CodingKey {
        case version, matchId, gameBuild, start, interval, frames, end, players
        case unitInterval, unitStride, unitFrames, buildings, wards, events, casts, buffs, chat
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
        casts = try c.decodeIfPresent([SpellCast].self, forKey: .casts) ?? []
        buffs = try c.decodeIfPresent([HeroBuff].self, forKey: .buffs) ?? []
        chat = try c.decodeIfPresent([ChatLine].self, forKey: .chat) ?? []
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
    /// Visible abilities over time (version 3+).
    public var abilities: [AbilityState]

    public var isRadiant: Bool { team == 2 }

    enum CodingKeys: String, CodingKey {
        case slot, team, accountId, name, heroId, heroName, x, y, hp, maxHp, mana, maxMana, level, alive
        case netWorth, gold, xp, lastHits, denies, kills, deaths, assists, items, abilities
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
        abilities = try c.decodeIfPresent([AbilityState].self, forKey: .abilities) ?? []
    }
}

/// A hero's visible abilities from `t` on, in slot order. Talents and hidden abilities are left out.
public struct AbilityState: Codable, Sendable {
    public var t: Double
    public var slots: [AbilitySlot]

    enum CodingKeys: String, CodingKey { case t, slots }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        t = try c.decode(Double.self, forKey: .t)
        slots = try c.decodeIfPresent([AbilitySlot].self, forKey: .slots) ?? []
    }
}

public struct AbilitySlot: Codable, Sendable, Equatable {
    /// e.g. "lion_impale".
    public var name: String
    public var level: Int
    /// A spell Rubick has stolen.
    public var stolen: Bool

    enum CodingKeys: String, CodingKey { case name, level, stolen }

    public init(name: String, level: Int, stolen: Bool = false) {
        self.name = name
        self.level = level
        self.stolen = stolen
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        level = try c.decodeIfPresent(Int.self, forKey: .level) ?? 0
        stolen = try c.decodeIfPresent(Bool.self, forKey: .stolen) ?? false
    }
}

/// One chat line. `channel` is "all" or "team".
public struct ChatLine: Codable, Sendable, Equatable {
    public var t: Double
    public var slot: Int
    public var channel: String
    public var text: String

    enum CodingKeys: String, CodingKey { case t, slot, channel, text }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        t = try c.decode(Double.self, forKey: .t)
        slot = try c.decodeIfPresent(Int.self, forKey: .slot) ?? -1
        channel = try c.decodeIfPresent(String.self, forKey: .channel) ?? "all"
        text = try c.decodeIfPresent(String.self, forKey: .text) ?? ""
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
    public var type: String // kill, building, roshan, tormentor, firstblood, buyback, multikill, streak
    public var victim: Int
    public var killer: Int
    public var assists: [Int]?
    public var name: String?
    public var team: Int?
    public var x: Int32?
    public var y: Int32?
    /// multikill: 2 double kill ... 5 rampage. streak: 3 killing spree ... 10 beyond godlike.
    public var count: Int?

    public var isStreak: Bool { type == "multikill" || type == "streak" }
}

/// One use of an ability or item by a player's hero (server: Cast).
public struct SpellCast: Codable, Sendable {
    public enum Kind: String, Codable, Sendable {
        /// Aimed at a unit. `target` is the hero's slot, or -1; x/y is the target's position at cast time.
        case unit
        /// Aimed at the point x/y.
        case point
        /// Vector-targeted from x/y towards x2/y2.
        case vector
        /// No target; x/y is the caster's position at cast time.
        case noTarget = "none"
    }

    public var t: Double
    public var caster: Int
    /// Ability or item name, e.g. "lion_impale" or "item_blink".
    public var name: String
    public var kind: Kind
    public var target: Int
    public var x: Int32
    public var y: Int32
    public var x2: Int32
    public var y2: Int32
    /// Area of effect in world units; 0 if none or unknown.
    public var radius: Int

    public var isItem: Bool { name.hasPrefix("item_") }

    enum CodingKeys: String, CodingKey { case t, caster, name, kind, target, x, y, x2, y2, radius }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        t = try c.decode(Double.self, forKey: .t)
        caster = try c.decode(Int.self, forKey: .caster)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        let raw = try c.decodeIfPresent(String.self, forKey: .kind) ?? "none"
        kind = Kind(rawValue: raw) ?? .noTarget
        target = try c.decodeIfPresent(Int.self, forKey: .target) ?? -1
        x = try c.decodeIfPresent(Int32.self, forKey: .x) ?? 0
        y = try c.decodeIfPresent(Int32.self, forKey: .y) ?? 0
        x2 = try c.decodeIfPresent(Int32.self, forKey: .x2) ?? 0
        y2 = try c.decodeIfPresent(Int32.self, forKey: .y2) ?? 0
        radius = try c.decodeIfPresent(Int.self, forKey: .radius) ?? 0
    }
}

/// A protective modifier on a hero, such as Aphotic Shield, a Pipe barrier or BKB (server: Buff).
public struct HeroBuff: Codable, Sendable, Equatable {
    public var slot: Int
    /// Ability or item that gives it, e.g. "item_pipe".
    public var icon: String
    /// "barrier" (absorbs damage), "immune" (spell immunity) or "save".
    public var kind: String
    public var start: Double
    public var end: Double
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
