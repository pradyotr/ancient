package com.pradyot.ancient.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The replay timeline produced by the backend (server/internal/replay/timeline.go).
 * Must match the server and ios/Packages/AncientCore/Sources/AncientCore/Timeline.swift.
 * Times are the game clock in seconds (0 = horn, negative = pre-game). Positions are world units.
 */
@Serializable
class ReplayTimeline(
    val version: Int,
    val matchId: Long,
    val gameBuild: Long = 0,
    val start: Double,
    val interval: Double,
    val frames: Int,
    val end: Double,
    val players: List<TimelinePlayer> = emptyList(),
    val unitInterval: Double = 1.0,
    val unitStride: Int = 5,
    // A frame with no units can arrive as null.
    val unitFrames: List<IntArray?> = emptyList(),
    val buildings: List<TimelineBuilding> = emptyList(),
    val wards: List<TimelineWard> = emptyList(),
    val events: List<ReplayEvent> = emptyList(),
    /** Ability and item uses, in time order (version 2+). */
    val casts: List<SpellCast> = emptyList(),
    /** Protective modifiers on heroes, in start order (version 2+). */
    val buffs: List<HeroBuff> = emptyList(),
    /** All and team chat, in time order (version 3+). */
    val chat: List<ChatLine> = emptyList(),
) {
    companion object {
        /**
         * The format the backend writes now. Older timelines lack spells (v1) or abilities, chat and streaks (v2),
         * or have event times shifted by pauses (v3).
         */
        const val CURRENT_VERSION = 4

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            explicitNulls = false
        }

        fun decode(text: String): ReplayTimeline = json.decodeFromString(serializer(), text)
    }
}

@Serializable
class TimelinePlayer(
    val slot: Int,
    val team: Int,
    val accountId: Long = 0,
    val name: String = "",
    val heroId: Int = 0,
    val heroName: String = "",
    val x: IntArray = IntArray(0),
    val y: IntArray = IntArray(0),
    val hp: IntArray = IntArray(0),
    val maxHp: IntArray = IntArray(0),
    val mana: IntArray = IntArray(0),
    val maxMana: IntArray = IntArray(0),
    val level: IntArray = IntArray(0),
    val alive: IntArray = IntArray(0),
    val netWorth: IntArray = IntArray(0),
    val gold: IntArray = IntArray(0),
    val xp: IntArray = IntArray(0),
    val lastHits: IntArray = IntArray(0),
    val denies: IntArray = IntArray(0),
    val kills: IntArray = IntArray(0),
    val deaths: IntArray = IntArray(0),
    val assists: IntArray = IntArray(0),
    val items: List<ItemState> = emptyList(),
    /** Visible abilities over time (version 3+). */
    val abilities: List<AbilityState> = emptyList(),
) {
    val isRadiant: Boolean get() = team == 2
}

/** A hero's inventory from `t` on. Slots: 6 inventory, 3 backpack, teleport, neutral, enchantment. */
@Serializable
class ItemState(val t: Double, val slots: List<String> = emptyList())

/** A hero's visible abilities from `t` on, in slot order. Talents and hidden abilities are left out. */
@Serializable
class AbilityState(val t: Double, val slots: List<AbilitySlot> = emptyList())

@Serializable
data class AbilitySlot(
    val name: String = "",
    val level: Int = 0,
    /** A spell Rubick has stolen. */
    val stolen: Boolean = false,
)

/** One chat line. [channel] is "all" or "team". */
@Serializable
class ChatLine(val t: Double, val slot: Int = -1, val channel: String = "all", val text: String = "")

@Serializable
class TimelineBuilding(
    val name: String = "",
    val type: String = "tower",
    val team: Int,
    val x: Int,
    val y: Int,
    val maxHp: Int = 0,
    /** [clock * 10, hp] pairs, in time order. */
    val hp: List<IntArray> = emptyList(),
    val death: Double = 0.0,
)

@Serializable
class TimelineWard(
    val type: String = "observer",
    val team: Int = 0,
    val owner: Int = -1,
    val x: Int = 0,
    val y: Int = 0,
    val start: Double = 0.0,
    val end: Double = 0.0,
)

@Serializable
class ReplayEvent(
    val t: Double,
    /** kill, building, roshan, tormentor, firstblood, buyback, multikill, streak */
    val type: String,
    val victim: Int = -1,
    val killer: Int = -1,
    val assists: List<Int>? = null,
    val name: String? = null,
    val team: Int? = null,
    val x: Int? = null,
    val y: Int? = null,
    /** multikill: 2 double kill ... 5 rampage. streak: 3 killing spree ... 10 beyond godlike. */
    val count: Int = 0,
)

enum class CastKind { UNIT, POINT, VECTOR, NO_TARGET }

/** One use of an ability or item by a player's hero (server: Cast). */
@Serializable
class SpellCast(
    val t: Double,
    val caster: Int,
    /** Ability or item name, e.g. "lion_impale" or "item_blink". */
    val name: String = "",
    @kotlinx.serialization.SerialName("kind") val kindRaw: String = "none",
    val target: Int = -1,
    val x: Int = 0,
    val y: Int = 0,
    val x2: Int = 0,
    val y2: Int = 0,
    /** Area of effect in world units; 0 if none or unknown. */
    val radius: Int = 0,
) {
    val kind: CastKind
        get() = when (kindRaw) {
            "unit" -> CastKind.UNIT
            "point" -> CastKind.POINT
            "vector" -> CastKind.VECTOR
            else -> CastKind.NO_TARGET
        }
    val isItem: Boolean get() = name.startsWith("item_")
}

/** A protective modifier on a hero, such as Aphotic Shield, a Pipe barrier or BKB (server: Buff). */
@Serializable
data class HeroBuff(
    val slot: Int,
    /** Ability or item that gives it, e.g. "item_pipe". */
    val icon: String = "",
    /** "barrier" (absorbs damage), "immune" (spell immunity) or "save". */
    val kind: String = "",
    val start: Double,
    val end: Double,
)

/** Unit kinds in unit frames (see server KindLane...). */
enum class UnitKind { LANE, SIEGE, NEUTRAL, COURIER, ROSHAN, TORMENTOR, ILLUSION, SUMMON, RUNE;
    companion object {
        private val all = entries.toTypedArray()
        fun of(raw: Int): UnitKind = all.getOrElse(raw) { SUMMON }
    }
}

/** One unit in a unit frame. */
data class UnitSample(val x: Double, val y: Double, val team: Int, val kind: UnitKind, val extra: Int)
