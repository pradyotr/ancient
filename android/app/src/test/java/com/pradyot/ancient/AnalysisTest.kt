package com.pradyot.ancient

import com.pradyot.ancient.data.AnalysisReport
import com.pradyot.ancient.data.Api
import com.pradyot.ancient.data.StatsProgress
import com.pradyot.ancient.ui.AnalysisText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Analysis responses as the server writes them (camelCase fields, snake_case metric keys). */
class AnalysisTest {
    @Test
    fun decodesReportKeepingMetricKeys() {
        val json = """
        {"version":1,"matchId":9,"startTime":1700000000,"duration":2145.5,"radiantWin":true,"partial":false,
         "players":[{"slot":0,"team":2,"accountId":7,"name":"a","heroId":1,"heroName":"npc_dota_hero_antimage",
           "lane":"bot","laneRole":"safe","position":1,"rankTier":54,"won":true,
           "metrics":{"lane_win":1,"lane_nw_delta":1200,"obs_life":349.5},
           "findings":[{"code":"lane.won","severity":"good","t":600,"title":"Won your lane","detail":"x"},
                       {"code":"fight.high_kp","severity":"good","title":"Involved","detail":"y"}]},
           {"slot":5,"team":3,"accountId":8,"name":"b","heroId":2,"heroName":"npc_dota_hero_axe",
           "lane":"top","laneRole":"safe","position":1,"metrics":{},"findings":[]}],
         "defs":[{"key":"lane_win","name":"Lane win rate","group":"laning","unit":"pct","better":"high","description":"d"},
                 {"key":"apm","name":"APM","group":"mechanics","unit":"perMin","better":"high","description":"d","needsFacts":true}]}
        """
        val r = Api.plainJson.decodeFromString(AnalysisReport.serializer(), json)
        val p = r.players[0]
        assertEquals(1.0, p.values["lane_win"]!!, 0.0)
        assertEquals(1200.0, p.values["lane_nw_delta"]!!, 0.0)
        assertEquals(600.0, p.allFindings[0].t!!, 0.0)
        assertNull(p.allFindings[1].t)
        assertTrue(p.isCore)
        assertNull(r.players[1].rankTier)
        assertTrue(r.defs!![1].needsFacts)
    }

    @Test
    fun decodesProgress() {
        val json = """
        {"accountId":7,"defs":[],"matches":[{"matchId":9,"slot":0,"heroId":1,"won":false,"lane":"mid","laneRole":"mid",
          "position":2,"partial":true,"metrics":{"lh_10":54},"severities":{"mistake":2}}],
         "benchmarks":{"lh_10":62.6},
         "recurring":[{"code":"death.isolated","title":"Died alone","tip":"t","severity":"mistake","matches":1,"count":2,
           "recentShare":1,"earlierShare":0,"earlierN":0}]}
        """
        val p = Api.plainJson.decodeFromString(StatsProgress.serializer(), json)
        assertEquals(54.0, p.matches[0].values["lh_10"]!!, 0.0)
        assertEquals(62.6, p.benchmarks["lh_10"]!!, 1e-9)
        assertEquals(2, p.matches[0].severities!!["mistake"])
        assertEquals("death.isolated", p.recurring[0].code)
    }

    @Test
    fun formatsValues() {
        assertEquals("55%", AnalysisText.value(0.55, "pct"))
        assertEquals("-1.2k", AnalysisText.value(-1200.0, "gold"))
        assertEquals("5:49", AnalysisText.value(349.5, "sec"))
        assertEquals("852", AnalysisText.value(852.4, "perMin"))
        assertEquals("17.5", AnalysisText.value(17.46, "perMin"))
        assertEquals("3", AnalysisText.value(3.0, "count"))
    }
}
