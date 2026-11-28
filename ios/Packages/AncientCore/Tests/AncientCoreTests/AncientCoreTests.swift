import XCTest
@testable import AncientCore

final class TimelineTests: XCTestCase {
    // A tiny timeline: 4 hero frames (t = -1, -0.5, 0, 0.5), 2 unit frames, one building, one ward.
    static let json = """
    {
      "version": 1, "matchId": 42, "gameBuild": 1, "start": -1, "interval": 0.5, "frames": 4, "end": 0.5,
      "players": [
        {"slot": 0, "team": 2, "accountId": 7, "name": "a", "heroId": 1, "heroName": "npc_dota_hero_antimage",
         "x": [0, 100, 5000, 5100], "y": [0, 0, 0, 0], "hp": [100, 90, 80, 0], "maxHp": [100, 100, 100, 100],
         "mana": [1,1,1,1], "maxMana": [2,2,2,2], "level": [1,1,2,2], "alive": [1,1,1,0],
         "netWorth": [600, 700, 800, 900], "gold": [600,600,600,600], "xp": [0, 10, 20, 30],
         "lastHits": [0,0,1,1], "denies": [0,0,0,0], "kills": [0,0,1,1], "deaths": [0,0,0,1], "assists": [0,0,0,0],
         "items": [{"t": -1, "slots": ["item_tango"]}, {"t": 0, "slots": ["item_blink"]}]},
        {"slot": 5, "team": 3, "accountId": 8, "name": "b", "heroId": 2, "heroName": "npc_dota_hero_axe",
         "x": [0,0,0,0], "y": [0,0,0,0], "hp": [1,1,1,1], "maxHp": [1,1,1,1], "mana": [0,0,0,0], "maxMana": [0,0,0,0],
         "level": [1,1,1,1], "alive": [1,1,1,1], "netWorth": [600, 600, 600, 650], "gold": [0,0,0,0],
         "xp": [0,0,0,0], "lastHits": [0,0,0,0], "denies": [0,0,0,0], "kills": [0,0,0,0], "deaths": [0,0,0,0],
         "assists": [0,0,0,0], "items": null}
      ],
      "unitInterval": 1, "unitFields": ["x/8","y/8","team","kind","hp"], "unitStride": 5,
      "unitFrames": [[10, 20, 2, 0, 100], [20, 20, 2, 0, 50]],
      "buildings": [{"name": "t1", "type": "tower", "team": 2, "x": 1, "y": 2, "maxHp": 1800,
                     "hp": [[-10, 1800], [0, 900]], "death": 0.5}],
      "wards": [{"type": "observer", "team": 2, "owner": 0, "x": 0, "y": 0, "start": -0.5, "end": 0.2}],
      "events": [{"t": 0.1, "type": "kill", "victim": 5, "killer": 0, "x": 1, "y": 1},
                 {"t": 0.4, "type": "building", "victim": -1, "killer": -1, "name": "t1"}],
      "casts": [{"t": -0.8, "caster": 0, "name": "item_blink", "kind": "point", "target": -1, "x": 10, "y": 20},
                {"t": 0.1, "caster": 5, "name": "lion_impale", "kind": "unit", "target": 0, "x": 1, "y": 2},
                {"t": 0.3, "caster": 0, "name": "grimstroke_dark_artistry", "kind": "vector", "target": -1,
                 "x": 0, "y": 0, "x2": 900, "y2": 0},
                {"t": 0.4, "caster": 0, "name": "sven_warcry", "kind": "weird", "target": -1, "x": 0, "y": 0, "radius": 700}],
      "buffs": [{"slot": 5, "icon": "item_pipe", "kind": "barrier", "start": -0.5, "end": 0.2}]
    }
    """

    func playback() throws -> Playback {
        Playback(try ReplayTimeline.decode(Data(Self.json.utf8)))
    }

    func testDecodeToleratesNulls() throws {
        let pb = try playback()
        XCTAssertEqual(pb.timeline.players.count, 2)
        XCTAssertEqual(pb.timeline.players[1].items.count, 0)
        XCTAssertEqual(pb.timeline.unitFrames.count, 2)
    }

    func testFrameLookupAndClamp() throws {
        let pb = try playback()
        XCTAssertEqual(pb.frame(at: -5).index, 0)
        XCTAssertEqual(pb.frame(at: -0.75).index, 0)
        XCTAssertEqual(pb.frame(at: -0.75).fraction, 0.5, accuracy: 1e-9)
        XCTAssertEqual(pb.frame(at: 99).index, 3)
        XCTAssertEqual(pb.frame(at: 99).fraction, 0)
    }

    func testHeroInterpolatesButNotTeleports() throws {
        let pb = try playback()
        XCTAssertEqual(pb.hero(0, at: -0.75).x, 50, accuracy: 1e-9) // 0 -> 100
        XCTAssertEqual(pb.hero(0, at: -0.25).x, 100, accuracy: 1e-9) // 100 -> 5000 is a teleport
        XCTAssertFalse(pb.hero(0, at: 0.5).alive)
        XCTAssertEqual(pb.hero(0, at: 0).level, 2)
    }

    func testItems() throws {
        let pb = try playback()
        XCTAssertEqual(pb.items(0, at: -0.5), ["item_tango"])
        XCTAssertEqual(pb.items(0, at: 0.2), ["item_blink"])
        XCTAssertEqual(pb.items(0, at: -9), [])
    }

    func testUnitsInterpolate() throws {
        let pb = try playback()
        let u = pb.units(at: -0.5)
        XCTAssertEqual(u.count, 1)
        XCTAssertEqual(u[0].x, 120, accuracy: 1e-9) // 80 -> 160 halfway
        XCTAssertEqual(u[0].kind, .lane)
    }

    func testBuildingsWardsEvents() throws {
        let pb = try playback()
        XCTAssertEqual(pb.buildingHP(0, at: -0.5), 1800)
        XCTAssertEqual(pb.buildingHP(0, at: 0.2), 900)
        XCTAssertEqual(pb.buildingHP(0, at: 0.5), 0)
        XCTAssertFalse(pb.isBuildingAlive(0, at: 0.5))
        XCTAssertEqual(pb.wards(at: 0).count, 1)
        XCTAssertEqual(pb.wards(at: 0.3).count, 0)
        XCTAssertEqual(pb.events(from: 0, to: 0.5).count, 2)
        XCTAssertEqual(pb.recentEvents(at: 0.5, window: 10, limit: 1).first?.type, "building")
    }

    func testCastsAndBuffs() throws {
        let pb = try playback()
        XCTAssertEqual(pb.timeline.casts.count, 4)
        XCTAssertEqual(pb.timeline.casts[3].kind, .noTarget) // unknown kind falls back to none
        XCTAssertEqual(pb.timeline.casts[3].radius, 700)
        XCTAssertTrue(pb.timeline.casts[0].isItem)
        XCTAssertEqual(pb.casts(at: 0.3, window: 0.5).map(\.name), ["lion_impale", "grimstroke_dark_artistry"])
        XCTAssertEqual(pb.casts(at: -0.8, window: 1).map(\.name), ["item_blink"])
        XCTAssertEqual(pb.casts(at: 5, window: 1).count, 0)
        XCTAssertEqual(pb.buffs(slot: 5, at: 0).map(\.icon), ["item_pipe"])
        XCTAssertEqual(pb.buffs(slot: 5, at: 0.2).count, 0)
        XCTAssertEqual(pb.buffs(slot: 0, at: 0).count, 0)
    }

    func testOldTimelineHasNoCasts() throws {
        var json = Self.json
        json = json.replacingOccurrences(of: "\"casts\"", with: "\"oldCasts\"")
        json = json.replacingOccurrences(of: "\"buffs\"", with: "\"oldBuffs\"")
        let tl = try ReplayTimeline.decode(Data(json.utf8))
        XCTAssertTrue(tl.casts.isEmpty)
        XCTAssertTrue(tl.buffs.isEmpty)
    }

    func testVersion3AbilitiesChatAndStreaks() throws {
        var json = Self.json
        json = json.replacingOccurrences(of: "\"items\": [{\"t\": -1,", with: """
        "abilities": [{"t": -1, "slots": [{"name": "antimage_mana_break", "level": 0}]},
                      {"t": 0, "slots": [{"name": "antimage_mana_break", "level": 1},
                                         {"name": "lion_impale", "level": 2, "stolen": true}]}],
        "items": [{"t": -1,
        """)
        json = json.replacingOccurrences(of: "\"buffs\": [", with: """
        "chat": [{"t": -0.5, "slot": 0, "channel": "all", "text": "gl hf"},
                 {"t": 0.2, "slot": 5, "channel": "team", "text": "mid"}],
        "buffs": [
        """)
        json = json.replacingOccurrences(of: "{\"t\": 0.4, \"type\": \"building\"", with: """
        {"t": 0.2, "type": "multikill", "victim": -1, "killer": 0, "team": 2, "count": 3},
        {"t": 0.3, "type": "streak", "victim": -1, "killer": 0, "team": 2, "count": 10},
        {"t": 0.4, "type": "building"
        """)
        let pb = Playback(try ReplayTimeline.decode(Data(json.utf8)))
        XCTAssertEqual(pb.abilities(0, at: -2), [])
        XCTAssertEqual(pb.abilities(0, at: -0.5).map(\.level), [0])
        XCTAssertEqual(pb.abilities(0, at: 0.3),
                       [AbilitySlot(name: "antimage_mana_break", level: 1), AbilitySlot(name: "lion_impale", level: 2, stolen: true)])
        XCTAssertEqual(pb.abilities(1, at: 0), [])
        XCTAssertEqual(pb.chat(at: -1, limit: 5).count, 0)
        XCTAssertEqual(pb.chat(at: 0, limit: 5).map(\.text), ["gl hf"])
        XCTAssertEqual(pb.chat(at: 1, limit: 1).map(\.channel), ["team"])
        let streaks = pb.timeline.events.filter(\.isStreak)
        XCTAssertEqual(streaks.count, 2)
        XCTAssertEqual(streaks.compactMap(Streaks.name), ["Triple Kill", "Beyond Godlike"])
        XCTAssertEqual(streaks.map(Streaks.tier), [2, 5])
        XCTAssertNil(Streaks.name(pb.timeline.events[0]))
        // Version 2 timelines have none of it.
        let old = try playback()
        XCTAssertTrue(old.timeline.chat.isEmpty)
        XCTAssertTrue(old.timeline.players[0].abilities.isEmpty)
    }

    func testTotals() throws {
        let pb = try playback()
        XCTAssertEqual(pb.totals(team: 2, at: 0).kills, 1)
        XCTAssertEqual(pb.totals(team: 2, at: 0).netWorth - pb.totals(team: 3, at: 0).netWorth, 200)
    }

    /// Decodes a real timeline from the server when TIMELINE_FILE points at an uncompressed JSON.
    func testRealTimelineIfAvailable() throws {
        guard let path = ProcessInfo.processInfo.environment["TIMELINE_FILE"] else {
            throw XCTSkip("set TIMELINE_FILE to run")
        }
        let tl = try ReplayTimeline.decode(try Data(contentsOf: URL(fileURLWithPath: path)))
        XCTAssertEqual(tl.players.count, 10)
        let pb = Playback(tl)
        XCTAssertGreaterThan(pb.units(at: 600).count, 10)
        XCTAssertGreaterThan(pb.netWorthAdvantage().count, 10)
    }
}

final class FormatTests: XCTestCase {
    func testClock() {
        XCTAssertEqual(Format.clock(-90), "-1:30")
        XCTAssertEqual(Format.clock(5), "0:05")
        XCTAssertEqual(Format.clock(2537), "42:17")
        XCTAssertEqual(Format.clock(3723), "1:02:03")
    }

    func testCompact() {
        XCTAssertEqual(Format.compact(950), "950")
        XCTAssertEqual(Format.compact(1234), "1.2k")
        XCTAssertEqual(Format.compact(23456), "23k")
    }

    func testRank() {
        XCTAssertEqual(RankTier.name(43), "Archon 3")
        XCTAssertEqual(RankTier.name(80), "Immortal")
        XCTAssertEqual(RankTier.name(nil), "Uncalibrated")
    }

    func testSteamID() {
        XCTAssertEqual(SteamID.accountID(from: " 912392469 "), 912_392_469)
        XCTAssertEqual(SteamID.accountID(from: "76561198872658197"), 912_392_469)
        XCTAssertNil(SteamID.accountID(from: "abc"))
    }

    func testMapGeometry() {
        let m = MapGeometry.current
        let c = m.normalized(x: m.minX, y: m.maxY)
        XCTAssertEqual(c.u, 0, accuracy: 1e-9)
        XCTAssertEqual(c.v, 0, accuracy: 1e-9)
    }
}
