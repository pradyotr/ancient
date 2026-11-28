package com.pradyot.ancient.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

object Format {
    /** Game clock: "-1:30", "0:05", "42:17", "1:02:03". */
    fun clock(seconds: Double): String {
        val neg = seconds < 0
        val s = floor(abs(seconds)).toInt()
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        val body = if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
        else String.format(Locale.US, "%d:%02d", m, sec)
        return if (neg) "-$body" else body
    }

    /** 12345 -> "12k", 1234 -> "1.2k", 950 -> "950". */
    fun compact(value: Int): String {
        val a = abs(value)
        return when {
            a >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
            a >= 10_000 -> String.format(Locale.US, "%.0fk", value / 1000.0)
            a >= 1000 -> String.format(Locale.US, "%.1fk", value / 1000.0)
            else -> "$value"
        }
    }

    fun percent(part: Int, total: Int): String =
        if (total <= 0) "–" else String.format(Locale.US, "%.1f%%", 100.0 * part / total)

    fun bytes(n: Long): String = when {
        n >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", n / (1024.0 * 1024 * 1024))
        n >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", n / (1024.0 * 1024))
        n >= 1L shl 10 -> String.format(Locale.US, "%.0f KB", n / 1024.0)
        else -> "$n bytes"
    }
}

/** Medal from OpenDota's rank_tier (tens digit = medal, units digit = stars). */
object RankTier {
    val medals = listOf("Uncalibrated", "Herald", "Guardian", "Crusader", "Archon", "Legend",
        "Ancient", "Divine", "Immortal")

    fun name(tier: Int?): String {
        if (tier == null || tier <= 0) return "Uncalibrated"
        val medal = tier / 10
        val stars = tier % 10
        if (medal < 1 || medal >= medals.size) return "Unknown"
        if (medal == 8) return "Immortal"
        return if (stars > 0) "${medals[medal]} $stars" else medals[medal]
    }

    fun medal(tier: Int?): Int = (tier ?: 0) / 10
    fun stars(tier: Int?): Int = (tier ?: 0) % 10
}

object SteamID {
    const val BASE: Long = 76_561_197_960_265_728

    /** Accepts a Friend ID (32-bit account id) or a SteamID64 and returns the account id. */
    fun accountID(input: String): Long? {
        val n = input.trim().toLongOrNull() ?: return null
        if (n <= 0) return null
        if (n > BASE) return n - BASE
        return if (n < (1L shl 32)) n else null
    }
}

/**
 * Converts Dota world coordinates to positions on the bundled overview image.
 * Same calibration as MapGeometry.current in AncientCore.
 */
data class MapGeometry(val minX: Double, val maxX: Double, val minY: Double, val maxY: Double) {
    val width: Double get() = maxX - minX
    val height: Double get() = maxY - minY
    val centerX: Double get() = (minX + maxX) / 2
    val centerY: Double get() = (minY + maxY) / 2

    companion object {
        val current = MapGeometry(minX = -9317.0, maxX = 9738.0, minY = -9463.0, maxY = 9135.0)
    }
}

/** Announcer names for multi-kill and kill-streak events. */
object Streaks {
    fun name(e: ReplayEvent): String? = when (e.type) {
        "multikill" -> when (e.count) { 2 -> "Double Kill"; 3 -> "Triple Kill"; 4 -> "Ultra Kill"; else -> if (e.count >= 5) "Rampage!" else null }
        "streak" -> when (e.count) {
            3 -> "Killing Spree"; 4 -> "Dominating"; 5 -> "Mega Kill"; 6 -> "Unstoppable"; 7 -> "Wicked Sick"
            8 -> "Monster Kill"; 9 -> "Godlike"; else -> if (e.count >= 10) "Beyond Godlike" else null
        }
        else -> null
    }

    /** 0 (smallest) to 5 (rampage / beyond godlike), for size and colour. */
    fun tier(e: ReplayEvent): Int = when (e.type) {
        "multikill" -> when (e.count) { 2 -> 1; 3 -> 2; 4 -> 4; else -> 5 }
        else -> when { e.count <= 4 -> 0; e.count <= 6 -> 1; e.count <= 7 -> 2; e.count <= 8 -> 3; e.count == 9 -> 4; else -> 5 }
    }
}
