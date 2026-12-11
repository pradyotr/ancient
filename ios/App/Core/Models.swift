import Foundation

// OpenDota responses, decoded with .convertFromSnakeCase. Nearly everything is optional because
// OpenDota leaves fields out or sends null depending on the match and whether it has been parsed.

struct PlayerResponse: Decodable {
    var player: PlayerInfo
    var wl: WinLoss?
}

struct PlayerInfo: Decodable {
    var profile: Profile?
    var rankTier: Int?
    var leaderboardRank: Int?
    var computedMmr: Double?

    struct Profile: Decodable {
        var accountId: Int64?
        var personaname: String?
        var avatarfull: String?
        var avatarmedium: String?
        var profileurl: String?
        var plus: Bool?
        var loccountrycode: String?
    }
}

struct WinLoss: Decodable {
    var win: Int
    var lose: Int

    var total: Int { win + lose }
    var winRate: Double { total > 0 ? Double(win) / Double(total) : 0 }
}

struct MatchSummary: Decodable, Identifiable, Hashable {
    var matchId: Int64
    var playerSlot: Int
    var radiantWin: Bool?
    var duration: Int
    var gameMode: Int?
    var lobbyType: Int?
    var heroId: Int
    var startTime: Int
    var version: Int?
    var kills: Int
    var deaths: Int
    var assists: Int
    var averageRank: Int?
    var leaverStatus: Int?
    var partySize: Int?
    var item0: Int?
    var item1: Int?
    var item2: Int?
    var item3: Int?
    var item4: Int?
    var item5: Int?
    var goldPerMin: Int?
    var xpPerMin: Int?
    var lastHits: Int?
    var heroDamage: Int?
    var level: Int?

    var id: Int64 { matchId }
    var isRadiant: Bool { playerSlot < 128 }
    var won: Bool? { radiantWin.map { $0 == isRadiant } }
    var items: [Int] { [item0, item1, item2, item3, item4, item5].map { $0 ?? 0 } }
    var date: Date { Date(timeIntervalSince1970: TimeInterval(startTime)) }
}

struct PlayerHeroStat: Decodable, Identifiable {
    var heroId: Int
    var lastPlayed: Int?
    var games: Int
    var win: Int
    var withGames: Int?
    var withWin: Int?
    var againstGames: Int?
    var againstWin: Int?

    var id: Int { heroId }
    var winRate: Double { games > 0 ? Double(win) / Double(games) : 0 }
}

struct MatchDetail: Decodable {
    var matchId: Int64
    var radiantWin: Bool?
    var duration: Int?
    var startTime: Int?
    var gameMode: Int?
    var lobbyType: Int?
    var radiantScore: Int?
    var direScore: Int?
    var version: Int?
    var patch: Int?
    var region: Int?
    var firstBloodTime: Int?
    var radiantGoldAdv: [Double]?
    var radiantXpAdv: [Double]?
    var players: [MatchPlayer]
    var picksBans: [PickBan]?
    var replayUrl: String?

    var isParsed: Bool { version != nil }
    var radiant: [MatchPlayer] { players.filter { $0.isRadiantSide } }
    var dire: [MatchPlayer] { players.filter { !$0.isRadiantSide } }
}

struct PickBan: Decodable, Hashable {
    var isPick: Bool
    var heroId: Int
    var team: Int
    var order: Int
}

struct PurchaseEntry: Decodable, Hashable {
    var time: Int
    var key: String
    var charges: Int?
}

struct MatchPlayer: Decodable, Identifiable {
    var accountId: Int64?
    var playerSlot: Int
    var heroId: Int
    var personaname: String?
    var name: String?
    var rankTier: Int?
    var level: Int?
    var kills: Int?
    var deaths: Int?
    var assists: Int?
    var lastHits: Int?
    var denies: Int?
    var goldPerMin: Int?
    var xpPerMin: Int?
    var netWorth: Int?
    var heroDamage: Int?
    var towerDamage: Int?
    var heroHealing: Int?
    var gold: Int?
    var goldSpent: Int?
    var item0: Int?
    var item1: Int?
    var item2: Int?
    var item3: Int?
    var item4: Int?
    var item5: Int?
    var backpack0: Int?
    var backpack1: Int?
    var backpack2: Int?
    var itemNeutral: Int?
    var itemNeutral2: Int?
    var aghanimsScepter: Int?
    var aghanimsShard: Int?
    var moonshard: Int?
    var goldT: [Double]?
    var xpT: [Double]?
    var lhT: [Double]?
    var dnT: [Double]?
    var purchaseLog: [PurchaseEntry]?
    var abilityUpgradesArr: [Int]?
    var obsPlaced: Int?
    var senPlaced: Int?
    var stuns: Double?
    var campsStacked: Int?
    var teamfightParticipation: Double?
    var laneRole: Int?
    var partyId: Int?
    var leaverStatus: Int?
    var actionsPerMin: Int?

    var id: Int { playerSlot }
    var isRadiantSide: Bool { playerSlot < 128 }
    var displayName: String { personaname ?? name ?? "Anonymous" }
    var items: [Int] { [item0, item1, item2, item3, item4, item5].map { $0 ?? 0 } }
    var backpack: [Int] { [backpack0, backpack1, backpack2].map { $0 ?? 0 } }
}

// MARK: Constants

struct HeroInfo: Decodable, Identifiable {
    var id: Int
    var name: String // npc_dota_hero_axe
    var localizedName: String
    var primaryAttr: String?
    var attackType: String?
    var roles: [String]?
    var img: String?
    var icon: String?
    var baseHealth: Double?
    var baseMana: Double?
    var baseArmor: Double?
    var baseAttackMin: Double?
    var baseAttackMax: Double?
    var baseStr: Double?
    var baseAgi: Double?
    var baseInt: Double?
    var strGain: Double?
    var agiGain: Double?
    var intGain: Double?
    var attackRange: Double?
    var attackRate: Double?
    var moveSpeed: Double?

    /// "axe" from "npc_dota_hero_axe".
    var shortName: String { name.replacingOccurrences(of: "npc_dota_hero_", with: "") }
}

struct ItemInfo: Decodable {
    var id: Int?
    var img: String?
    var dname: String?
    var cost: Int?
    var qual: String?
    var lore: String?
}

// MARK: Backend-specific

struct VoicelineHero: Decodable {
    var hero: String
    var sections: [VoicelineSection]
}

struct VoicelineSection: Decodable, Hashable {
    var title: String
    var lines: [Voiceline]
}

struct Voiceline: Decodable, Hashable, Identifiable {
    var text: String
    var url: String
    var id: String { url }
}

struct ReplayStatus: Decodable {
    var matchId: Int64
    var state: String
    var progress: Double
    var message: String?
    var size: Int?
    /// True when the server has the analysis facts for this match.
    var facts: Bool?
}

// MARK: Names

enum GameNames {
    static func mode(_ id: Int?) -> String {
        switch id ?? -1 {
        case 1: return "All Pick"
        case 2: return "Captains Mode"
        case 3: return "Random Draft"
        case 4: return "Single Draft"
        case 5: return "All Random"
        case 12: return "Least Played"
        case 16: return "Captains Draft"
        case 18: return "Ability Draft"
        case 20: return "All Random Deathmatch"
        case 21: return "1v1 Mid"
        case 22: return "All Pick"
        case 23: return "Turbo"
        case 24: return "Mutation"
        default: return "Custom"
        }
    }

    static func lobby(_ id: Int?) -> String? {
        switch id ?? -1 {
        case 7: return "Ranked"
        case 0: return "Unranked"
        case 1: return "Practice"
        case 2: return "Tournament"
        case 9: return "Battle Cup"
        default: return nil
        }
    }
}
