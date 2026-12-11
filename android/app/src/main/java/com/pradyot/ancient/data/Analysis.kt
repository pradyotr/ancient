package com.pradyot.ancient.data

import kotlinx.serialization.Serializable

// Match analysis and progression, from /api/analysis/{id} and /api/players/{id}/progress.
// Their keys are camelCase, so they are decoded with Api.plainJson (no snake_case naming strategy).

/** Describes one metric. The server sends the list, so new metrics need no app update. */
@Serializable
data class MetricDef(
    val key: String = "",
    val name: String = "",
    val group: String = "",
    /** pct (0..1), gold, xp, count, sec or perMin. */
    val unit: String = "",
    /** "high" or "low". */
    val better: String = "high",
    val description: String = "",
    val needsFacts: Boolean = false,
) {
    val higherIsBetter: Boolean get() = better != "low"
}

@Serializable
data class AnalysisFinding(
    val code: String = "",
    /** great, good, inaccuracy, mistake, blunder. */
    val severity: String = "",
    /** Game clock; null for findings about the whole game. */
    val t: Double? = null,
    val title: String = "",
    val detail: String = "",
)

@Serializable
data class PlayerAnalysis(
    val slot: Int = 0,
    val team: Int = 0,
    val accountId: Long = 0,
    val name: String = "",
    val heroId: Int = 0,
    val heroName: String = "",
    val lane: String = "",
    val laneRole: String = "",
    val position: Int = 0,
    val rankTier: Int? = null,
    val won: Boolean? = null,
    val metrics: Map<String, Double>? = null,
    val findings: List<AnalysisFinding>? = null,
) {
    val values: Map<String, Double> get() = metrics.orEmpty()
    val allFindings: List<AnalysisFinding> get() = findings.orEmpty()
    val isCore: Boolean get() = position in 1..3
    val isRadiant: Boolean get() = team == 2
}

@Serializable
data class AnalysisReport(
    val version: Int = 0,
    val matchId: Long = 0,
    val startTime: Long? = null,
    val duration: Double = 0.0,
    val radiantWin: Boolean? = null,
    /** The replay's facts were missing, so some metrics are left out. */
    val partial: Boolean = false,
    val players: List<PlayerAnalysis> = emptyList(),
    val defs: List<MetricDef>? = null,
)

@Serializable
data class StatsProgress(
    val accountId: Long = 0,
    val defs: List<MetricDef> = emptyList(),
    /** Oldest first. */
    val matches: List<ProgressEntry> = emptyList(),
    /** Average of the same-role players in the same matches (same rank). */
    val benchmarks: Map<String, Double> = emptyMap(),
    val recurring: List<RecurringIssue> = emptyList(),
)

@Serializable
data class ProgressEntry(
    val matchId: Long = 0,
    val startTime: Long? = null,
    val slot: Int = 0,
    val heroId: Int = 0,
    val won: Boolean? = null,
    val lane: String = "",
    val laneRole: String = "",
    val position: Int = 0,
    val rankTier: Int? = null,
    val partial: Boolean = false,
    val metrics: Map<String, Double>? = null,
    val severities: Map<String, Int>? = null,
) {
    val values: Map<String, Double> get() = metrics.orEmpty()
}

@Serializable
data class RecurringIssue(
    val code: String = "",
    val title: String = "",
    val tip: String = "",
    val severity: String = "",
    val matches: Int = 0,
    val count: Int = 0,
    val recentShare: Double = 0.0,
    val earlierShare: Double = 0.0,
    val earlierN: Int = 0,
)
