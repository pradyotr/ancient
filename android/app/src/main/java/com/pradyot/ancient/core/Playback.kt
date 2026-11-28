package com.pradyot.ancient.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A hero's state at a moment in the replay. */
data class HeroState(
    val x: Double,
    val y: Double,
    val hp: Int,
    val maxHp: Int,
    val mana: Int,
    val maxMana: Int,
    val level: Int,
    val alive: Boolean,
    val netWorth: Int,
    val gold: Int,
    val lastHits: Int,
    val denies: Int,
    val kills: Int,
    val deaths: Int,
    val assists: Int,
) {
    val hpFraction: Double get() = if (maxHp > 0) (hp.toDouble() / maxHp).coerceIn(0.0, 1.0) else 0.0
    val manaFraction: Double get() = if (maxMana > 0) (mana.toDouble() / maxMana).coerceIn(0.0, 1.0) else 0.0
}

data class TeamTotals(val kills: Int, val netWorth: Int, val xp: Int)

/** Read-only lookups into a timeline for a given clock time. Mirrors AncientCore's Playback. */
class Playback(val timeline: ReplayTimeline) {
    companion object {
        /** Moves longer than this between two frames are teleports (TP, respawn, blink); don't animate them. */
        const val TELEPORT_DISTANCE = 1200.0
    }

    val start: Double get() = timeline.start
    val end: Double get() = timeline.end

    fun clamp(t: Double): Double = min(max(t, start), end)

    /** The frame at or before t and the fraction towards the next frame. */
    fun frame(t: Double): Pair<Int, Double> {
        if (timeline.frames <= 0 || timeline.interval <= 0) return 0 to 0.0
        val pos = (clamp(t) - timeline.start) / timeline.interval
        val i = floor(pos).toInt().coerceIn(0, timeline.frames - 1)
        val frac = if (i >= timeline.frames - 1) 0.0 else pos - i
        return i to frac.coerceIn(0.0, 1.0)
    }

    fun hero(playerIndex: Int, t: Double): HeroState {
        val p = timeline.players[playerIndex]
        val (i, f) = frame(t)
        fun v(a: IntArray): Int = if (i < a.size) a[i] else 0
        var x = v(p.x).toDouble()
        var y = v(p.y).toDouble()
        if (f > 0 && i + 1 < p.x.size && i + 1 < p.y.size) {
            val nx = p.x[i + 1].toDouble()
            val ny = p.y[i + 1].toDouble()
            val dist = sqrt((nx - x) * (nx - x) + (ny - y) * (ny - y))
            if (dist < TELEPORT_DISTANCE) {
                x += (nx - x) * f
                y += (ny - y) * f
            }
        }
        return HeroState(
            x = x, y = y, hp = v(p.hp), maxHp = v(p.maxHp), mana = v(p.mana), maxMana = v(p.maxMana),
            level = v(p.level), alive = v(p.alive) == 1, netWorth = v(p.netWorth), gold = v(p.gold),
            lastHits = v(p.lastHits), denies = v(p.denies), kills = v(p.kills), deaths = v(p.deaths),
            assists = v(p.assists),
        )
    }

    /** The hero's item slots at t (see ItemState for the order). */
    fun items(playerIndex: Int, t: Double): List<String> {
        val states = timeline.players[playerIndex].items
        if (states.isEmpty()) return emptyList()
        var lo = 0
        var hi = states.size - 1
        var best = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (states[mid].t <= t) { best = mid; lo = mid + 1 } else hi = mid - 1
        }
        return if (best >= 0) states[best].slots else emptyList()
    }

    /** The hero's visible abilities at t. */
    fun abilities(playerIndex: Int, t: Double): List<AbilitySlot> {
        val states = timeline.players[playerIndex].abilities
        var lo = 0
        var hi = states.size - 1
        var best = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (states[mid].t <= t) { best = mid; lo = mid + 1 } else hi = mid - 1
        }
        return if (best >= 0) states[best].slots else emptyList()
    }

    /** The last [limit] chat lines at or before t, oldest first. */
    fun chat(t: Double, limit: Int): List<ChatLine> {
        val all = timeline.chat
        var end = all.size
        while (end > 0 && all[end - 1].t > t) end--
        return all.subList(maxOf(0, end - limit), end)
    }

    /**
     * Units at t, interpolated between unit frames when a unit keeps its order and kind.
     * Unit frames have no ids, so units are only matched when the two frames have the same count.
     */
    fun units(t: Double): List<UnitSample> {
        val frames = timeline.unitFrames
        if (frames.isEmpty() || timeline.unitInterval <= 0) return emptyList()
        val pos = (clamp(t) - timeline.start) / timeline.unitInterval
        val i = floor(pos).toInt().coerceIn(0, frames.size - 1)
        val f = pos - i
        val a = frames[i] ?: IntArray(0)
        val b = (if (i + 1 < frames.size) frames[i + 1] else a) ?: IntArray(0)
        val stride = max(timeline.unitStride, 5)
        val lerp = a.size == b.size && f > 0
        val out = ArrayList<UnitSample>(a.size / stride)
        var k = 0
        while (k + 4 < a.size) {
            var x = a[k] * 8.0
            var y = a[k + 1] * 8.0
            if (lerp && a[k + 3] == b[k + 3] && a[k + 2] == b[k + 2]) {
                val nx = b[k] * 8.0
                val ny = b[k + 1] * 8.0
                if (abs(nx - x) + abs(ny - y) < 800) {
                    x += (nx - x) * f
                    y += (ny - y) * f
                }
            }
            out.add(UnitSample(x, y, a[k + 2], UnitKind.of(a[k + 3]), a[k + 4]))
            k += stride
        }
        return out
    }

    /** Building health at t; 0 once destroyed. */
    fun buildingHP(index: Int, t: Double): Int {
        val b = timeline.buildings[index]
        if (b.death > 0 && t >= b.death) return 0
        val key = floor(t * 10).toInt()
        var lo = 0
        var hi = b.hp.size - 1
        var best = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if ((b.hp[mid].firstOrNull() ?: 0) <= key) { best = mid; lo = mid + 1 } else hi = mid - 1
        }
        if (best >= 0 && b.hp[best].size > 1) return b.hp[best][1]
        return b.maxHp
    }

    fun isBuildingAlive(index: Int, t: Double): Boolean {
        val b = timeline.buildings[index]
        return b.death == 0.0 || t < b.death
    }

    /** Wards standing at t. */
    fun wards(t: Double): List<TimelineWard> = timeline.wards.filter { it.start <= t && t < it.end }

    /** Casts with t in (t - window, t], oldest first. */
    fun casts(t: Double, window: Double): List<SpellCast> {
        val all = timeline.casts
        var lo = 0
        var hi = all.size
        val from = t - window
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (all[mid].t <= from) lo = mid + 1 else hi = mid
        }
        val out = ArrayList<SpellCast>()
        var i = lo
        while (i < all.size && all[i].t <= t) {
            out.add(all[i])
            i++
        }
        return out
    }

    /** Buffs active at t on the hero in `slot`. */
    fun buffs(slot: Int, t: Double): List<HeroBuff> =
        timeline.buffs.filter { it.slot == slot && it.start <= t && t < it.end }

    /** Events in (from, to]. */
    fun events(from: Double, to: Double): List<ReplayEvent> = timeline.events.filter { it.t > from && it.t <= to }

    /** The most recent `limit` events at or before t, newest first, within `window` seconds. */
    fun recentEvents(t: Double, window: Double, limit: Int): List<ReplayEvent> {
        val out = ArrayList<ReplayEvent>()
        for (e in timeline.events.asReversed()) {
            if (e.t > t) continue
            if (t - e.t > window || out.size >= limit) break
            out.add(e)
        }
        return out
    }

    fun totals(team: Int, t: Double): TeamTotals {
        val (i, _) = frame(t)
        var k = 0
        var nw = 0
        var xp = 0
        for (p in timeline.players) {
            if (p.team != team) continue
            if (i < p.kills.size) k += p.kills[i]
            if (i < p.netWorth.size) nw += p.netWorth[i]
            if (i < p.xp.size) xp += p.xp[i]
        }
        return TeamTotals(k, nw, xp)
    }
}
