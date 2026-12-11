package com.pradyot.ancient.data

import kotlinx.serialization.Serializable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

// Rank-wide trends from the backend (STRATZ data): /api/trends/heroes and /api/trends/heroes/{id}.
// Keys are camelCase, so they are decoded with Api.plainJson. Every series is per week, oldest first.

enum class TrendBracket(val key: String, val title: String, val short: String) {
    HeraldGuardian("HERALD_GUARDIAN", "Herald–Guardian", "H–G"),
    CrusaderArchon("CRUSADER_ARCHON", "Crusader–Archon", "C–A"),
    LegendAncient("LEGEND_ANCIENT", "Legend–Ancient", "L–A"),
    DivineImmortal("DIVINE_IMMORTAL", "Divine–Immortal", "D–I"),
    All("ALL", "All ranks", "All");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key }

        /** The bracket of an OpenDota rank tier (54 = Legend 4). */
        fun ofRankTier(tier: Int?) = when ((tier ?: 0) / 10) {
            1, 2 -> HeraldGuardian
            3, 4 -> CrusaderArchon
            5, 6 -> LegendAncient
            7, 8 -> DivineImmortal
            else -> LegendAncient
        }
    }
}

@Serializable
class HeroTrends(
    val bracket: String = "",
    val weeks: List<Long> = emptyList(),
    val games: List<Long> = emptyList(),
    val bans: List<Long> = emptyList(),
    val heroes: List<HeroTrendSeries> = emptyList(),
)

@Serializable
class HeroTrendSeries(
    val heroId: Int = 0,
    val matches: List<Long> = emptyList(),
    val wins: List<Long> = emptyList(),
    val bans: List<Long> = emptyList(),
)

@Serializable
class HeroTrendDetail(
    val heroId: Int = 0,
    val bracket: String = "",
    val ranks: List<RankTrendSeries> = emptyList(),
    val weeks: List<Long> = emptyList(),
    val sample: List<Long> = emptyList(),
    val items: List<ItemTrendSeries> = emptyList(),
    val talents: List<TalentTrendSeries> = emptyList(),
)

@Serializable
class RankTrendSeries(
    val bracket: String = "",
    val weeks: List<Long> = emptyList(),
    val games: List<Long> = emptyList(),
    val matches: List<Long> = emptyList(),
    val wins: List<Long> = emptyList(),
    val bans: List<Long> = emptyList(),
    val totalBans: List<Long> = emptyList(),
)

@Serializable
class ItemTrendSeries(
    val itemId: Int = 0,
    val name: String = "",
    val matches: List<Long> = emptyList(),
    val wins: List<Long> = emptyList(),
    val minute: Double = 0.0,
)

@Serializable
class TalentTrendSeries(
    val abilityId: Int = 0,
    val name: String = "",
    val label: String = "",
    val tier: Int = 0,
    val matches: List<Long> = emptyList(),
    val wins: List<Long> = emptyList(),
)

/** Rates from the series. A rate is null when the sample is too small to mean anything. */
object TrendMath {
    const val MIN_GAMES = 100L

    fun rate(part: Long?, whole: Long?, min: Long = MIN_GAMES): Double? =
        if (part != null && whole != null && whole >= min && whole > 0) part.toDouble() / whole else null

    fun winRate(s: HeroTrendSeries, i: Int) = rate(s.wins.getOrNull(i), s.matches.getOrNull(i))
    fun pickRate(s: HeroTrendSeries, t: HeroTrends, i: Int) = rate(s.matches.getOrNull(i), t.games.getOrNull(i), 1)
    fun banShare(s: HeroTrendSeries, t: HeroTrends, i: Int) = rate(s.bans.getOrNull(i), t.bans.getOrNull(i), 1)

    fun winRate(r: RankTrendSeries, i: Int) = rate(r.wins.getOrNull(i), r.matches.getOrNull(i))
    fun pickRate(r: RankTrendSeries, i: Int) = rate(r.matches.getOrNull(i), r.games.getOrNull(i), 1)
    fun banShare(r: RankTrendSeries, i: Int) = rate(r.bans.getOrNull(i), r.totalBans.getOrNull(i), 1)

    fun winRate(it: ItemTrendSeries, i: Int) = rate(it.wins.getOrNull(i), it.matches.getOrNull(i), 30)
    fun buyRate(it: ItemTrendSeries, d: HeroTrendDetail, i: Int) =
        rate(it.matches.getOrNull(i), d.sample.getOrNull(i), 1)?.let { min(it, 1.0) }

    fun winRate(t: TalentTrendSeries, i: Int) = rate(t.wins.getOrNull(i), t.matches.getOrNull(i), 30)
    fun pickRate(t: TalentTrendSeries, group: List<TalentTrendSeries>, i: Int) =
        rate(t.matches.getOrNull(i), group.sumOf { it.matches.getOrNull(i) ?: 0L })

    /** Change of a rate from week i-1 to week i. */
    fun delta(i: Int, f: (Int) -> Double?): Double? {
        val a = f(i) ?: return null
        val b = f(i - 1) ?: return null
        return a - b
    }

    fun weekLabel(start: Long): String = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(start * 1000))

    fun pct(v: Double?): String = if (v == null) "–" else String.format(Locale.US, "%.1f%%", v * 100)

    fun deltaText(d: Double?): String =
        if (d == null || abs(d) < 0.0005) "" else (if (d > 0) "▲" else "▼") + String.format(Locale.US, "%.1f", abs(d) * 100)

    fun compact(n: Long): String = when {
        n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1_000_000.0)
        n >= 10_000 -> String.format(Locale.US, "%.0fk", n / 1000.0)
        n >= 1000 -> String.format(Locale.US, "%.1fk", n / 1000.0)
        else -> n.toString()
    }
}
