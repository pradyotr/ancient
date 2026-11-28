package com.pradyot.ancient

import com.pradyot.ancient.core.CastKind
import com.pradyot.ancient.core.Format
import com.pradyot.ancient.core.Playback
import com.pradyot.ancient.core.RankTier
import com.pradyot.ancient.core.ReplayTimeline
import com.pradyot.ancient.core.SteamID
import com.pradyot.ancient.core.UnitKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Same cases as ios/Packages/AncientCore/Tests, so both clients read timelines the same way. */
class TimelineTest {
    companion object {
        // A tiny timeline: 4 hero frames (t = -1, -0.5, 0, 0.5), 2 unit frames, one building, one ward.
        val json = """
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
    }

    private fun playback() = Playback(ReplayTimeline.decode(json))

    @Test fun decodeToleratesNulls() {
        val pb = playback()
        assertEquals(2, pb.timeline.players.size)
        assertEquals(0, pb.timeline.players[1].items.size)
        assertEquals(2, pb.timeline.unitFrames.size)
    }

    @Test fun frameLookupAndClamp() {
        val pb = playback()
        assertEquals(0, pb.frame(-5.0).first)
        assertEquals(0, pb.frame(-0.75).first)
        assertEquals(0.5, pb.frame(-0.75).second, 1e-9)
        assertEquals(3, pb.frame(99.0).first)
        assertEquals(0.0, pb.frame(99.0).second, 0.0)
    }

    @Test fun heroInterpolatesButNotTeleports() {
        val pb = playback()
        assertEquals(50.0, pb.hero(0, -0.75).x, 1e-9)
        assertEquals(100.0, pb.hero(0, -0.25).x, 1e-9)
        assertFalse(pb.hero(0, 0.5).alive)
        assertEquals(2, pb.hero(0, 0.0).level)
    }

    @Test fun items() {
        val pb = playback()
        assertEquals(listOf("item_tango"), pb.items(0, -0.5))
        assertEquals(listOf("item_blink"), pb.items(0, 0.2))
        assertEquals(emptyList<String>(), pb.items(0, -9.0))
    }

    @Test fun unitsInterpolate() {
        val u = playback().units(-0.5)
        assertEquals(1, u.size)
        assertEquals(120.0, u[0].x, 1e-9)
        assertEquals(UnitKind.LANE, u[0].kind)
    }

    @Test fun buildingsWardsEvents() {
        val pb = playback()
        assertEquals(1800, pb.buildingHP(0, -0.5))
        assertEquals(900, pb.buildingHP(0, 0.2))
        assertEquals(0, pb.buildingHP(0, 0.5))
        assertFalse(pb.isBuildingAlive(0, 0.5))
        assertEquals(1, pb.wards(0.0).size)
        assertEquals(0, pb.wards(0.3).size)
        assertEquals(2, pb.events(0.0, 0.5).size)
        assertEquals("building", pb.recentEvents(0.5, 10.0, 1).first().type)
    }

    @Test fun castsAndBuffs() {
        val pb = playback()
        assertEquals(4, pb.timeline.casts.size)
        assertEquals(CastKind.NO_TARGET, pb.timeline.casts[3].kind)
        assertEquals(700, pb.timeline.casts[3].radius)
        assertTrue(pb.timeline.casts[0].isItem)
        assertEquals(listOf("lion_impale", "grimstroke_dark_artistry"), pb.casts(0.3, 0.5).map { it.name })
        assertEquals(listOf("item_blink"), pb.casts(-0.8, 1.0).map { it.name })
        assertEquals(0, pb.casts(5.0, 1.0).size)
        assertEquals(listOf("item_pipe"), pb.buffs(5, 0.0).map { it.icon })
        assertEquals(0, pb.buffs(5, 0.2).size)
        assertEquals(0, pb.buffs(0, 0.0).size)
    }

    @Test fun oldTimelineHasNoCasts() {
        val tl = ReplayTimeline.decode(json.replace("\"casts\"", "\"oldCasts\"").replace("\"buffs\"", "\"oldBuffs\""))
        assertTrue(tl.casts.isEmpty())
        assertTrue(tl.buffs.isEmpty())
    }

    @Test fun totals() {
        val pb = playback()
        assertEquals(1, pb.totals(2, 0.0).kills)
        assertEquals(200, pb.totals(2, 0.0).netWorth - pb.totals(3, 0.0).netWorth)
    }

    /** Decodes a real timeline when TIMELINE_FILE points at an uncompressed JSON. */
    @Test fun realTimelineIfAvailable() {
        val path = System.getenv("TIMELINE_FILE") ?: return
        val started = System.nanoTime()
        val tl = ReplayTimeline.decode(java.io.File(path).readText())
        println("decoded real timeline in ${(System.nanoTime() - started) / 1_000_000} ms")
        assertEquals(10, tl.players.size)
        if (tl.version >= 3) {
            assertTrue(tl.players.all { it.abilities.isNotEmpty() })
            assertTrue(tl.events.any { it.type == "multikill" || it.type == "streak" })
            println("chat lines: ${tl.chat.size}, streak events: ${tl.events.count { it.count > 0 }}")
        }
        assertTrue(Playback(tl).units(600.0).size > 10)
    }

    @Test fun version3AbilitiesChatStreaks() {
        val v3 = """{"version": 3, "matchId": 1, "start": 0, "interval": 0.5, "frames": 2, "end": 0.5,
          "players": [{"slot": 0, "team": 2, "heroId": 86, "heroName": "npc_dota_hero_rubick",
            "abilities": [{"t": 0, "slots": [{"name": "rubick_telekinesis", "level": 1}]},
                          {"t": 0.5, "slots": [{"name": "rubick_telekinesis", "level": 2}, {"name": "lion_impale", "level": 3, "stolen": true}]}]}],
          "events": [{"t": 0.2, "type": "multikill", "victim": -1, "killer": 0, "count": 3},
                     {"t": 0.2, "type": "streak", "victim": -1, "killer": 0, "count": 10}],
          "chat": [{"t": -10, "slot": 0, "channel": "all", "text": "gl hf"}, {"t": 0.4, "slot": 0, "channel": "team", "text": "go"}]}"""
        val pb = Playback(ReplayTimeline.decode(v3))
        assertEquals(1, pb.abilities(0, 0.2).size)
        val late = pb.abilities(0, 1.0)
        assertEquals(listOf(2, 3), late.map { it.level })
        assertTrue(late[1].stolen)
        assertEquals(emptyList<String>(), pb.abilities(0, -1.0).map { it.name })
        assertEquals(listOf("gl hf"), pb.chat(0.0, 5).map { it.text })
        assertEquals(listOf("go"), pb.chat(1.0, 1).map { it.text })
        val (multi, streak) = pb.timeline.events
        assertEquals("Triple Kill", com.pradyot.ancient.core.Streaks.name(multi))
        assertEquals("Beyond Godlike", com.pradyot.ancient.core.Streaks.name(streak))
        // Old timelines decode with no abilities or chat.
        assertTrue(ReplayTimeline.decode(json).chat.isEmpty())
    }

    @Test fun format() {
        assertEquals("-1:30", Format.clock(-90.0))
        assertEquals("0:05", Format.clock(5.0))
        assertEquals("42:17", Format.clock(2537.0))
        assertEquals("1:02:03", Format.clock(3723.0))
        assertEquals("950", Format.compact(950))
        assertEquals("1.2k", Format.compact(1234))
        assertEquals("23k", Format.compact(23456))
        assertEquals("Archon 3", RankTier.name(43))
        assertEquals("Immortal", RankTier.name(80))
        assertEquals("Uncalibrated", RankTier.name(null))
        assertEquals(912_392_469L, SteamID.accountID(" 912392469 "))
        assertEquals(912_392_469L, SteamID.accountID("76561198872658197"))
        assertNull(SteamID.accountID("abc"))
    }
}
