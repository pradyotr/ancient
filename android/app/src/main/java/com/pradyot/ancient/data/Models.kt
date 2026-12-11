package com.pradyot.ancient.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

// OpenDota responses (snake_case keys). Nearly everything is optional because OpenDota leaves
// fields out or sends null depending on the match and whether it has been parsed.

/** An Int that also accepts 3.0 or "3", since OpenDota is not always consistent. */
object LenientIntSerializer : KSerializer<Int> {
    override val descriptor = PrimitiveSerialDescriptor("LenientInt", PrimitiveKind.INT)
    override fun deserialize(decoder: Decoder): Int {
        if (decoder is JsonDecoder) {
            val p = decoder.decodeJsonElement().jsonPrimitive
            return p.content.toIntOrNull() ?: p.doubleOrNull?.toInt() ?: 0
        }
        return decoder.decodeInt()
    }
    override fun serialize(encoder: Encoder, value: Int) = encoder.encodeInt(value)
}

typealias LInt = @Serializable(with = LenientIntSerializer::class) Int

@Serializable
class PlayerResponse(val player: PlayerInfo = PlayerInfo(), val wl: WinLoss? = null)

@Serializable
class PlayerInfo(
    val profile: Profile? = null,
    val rankTier: LInt? = null,
    val leaderboardRank: LInt? = null,
    val computedMmr: Double? = null,
) {
    @Serializable
    class Profile(
        val accountId: Long? = null,
        val personaname: String? = null,
        val avatarfull: String? = null,
        val avatarmedium: String? = null,
        val profileurl: String? = null,
        val plus: Boolean? = null,
        val loccountrycode: String? = null,
    )
}

@Serializable
class WinLoss(val win: LInt = 0, val lose: LInt = 0) {
    val total: Int get() = win + lose
}

@Serializable
class MatchSummary(
    val matchId: Long,
    val playerSlot: LInt = 0,
    val radiantWin: Boolean? = null,
    val duration: LInt = 0,
    val gameMode: LInt? = null,
    val lobbyType: LInt? = null,
    val heroId: LInt = 0,
    val startTime: Long = 0,
    val version: LInt? = null,
    val kills: LInt = 0,
    val deaths: LInt = 0,
    val assists: LInt = 0,
    val averageRank: LInt? = null,
    val leaverStatus: LInt? = null,
    val partySize: LInt? = null,
    val item0: LInt? = null,
    val item1: LInt? = null,
    val item2: LInt? = null,
    val item3: LInt? = null,
    val item4: LInt? = null,
    val item5: LInt? = null,
    val goldPerMin: LInt? = null,
    val xpPerMin: LInt? = null,
    val lastHits: LInt? = null,
    val heroDamage: LInt? = null,
    val level: LInt? = null,
) {
    val isRadiant: Boolean get() = playerSlot < 128
    val won: Boolean? get() = radiantWin?.let { it == isRadiant }
}

@Serializable
class PlayerHeroStat(
    val heroId: LInt,
    val lastPlayed: Long? = null,
    val games: LInt = 0,
    val win: LInt = 0,
    val withGames: LInt? = null,
    val withWin: LInt? = null,
    val againstGames: LInt? = null,
    val againstWin: LInt? = null,
) {
    val winRate: Double get() = if (games > 0) win.toDouble() / games else 0.0
}

@Serializable
class MatchDetail(
    val matchId: Long,
    val radiantWin: Boolean? = null,
    val duration: LInt? = null,
    val startTime: Long? = null,
    val gameMode: LInt? = null,
    val lobbyType: LInt? = null,
    val radiantScore: LInt? = null,
    val direScore: LInt? = null,
    val version: LInt? = null,
    val patch: LInt? = null,
    val region: LInt? = null,
    val firstBloodTime: LInt? = null,
    val radiantGoldAdv: List<Double>? = null,
    val radiantXpAdv: List<Double>? = null,
    val players: List<MatchPlayer> = emptyList(),
    val picksBans: List<PickBan>? = null,
    val replayUrl: String? = null,
) {
    val isParsed: Boolean get() = version != null
    val radiant: List<MatchPlayer> get() = players.filter { it.isRadiantSide }
    val dire: List<MatchPlayer> get() = players.filter { !it.isRadiantSide }
}

@Serializable
class PickBan(val isPick: Boolean = false, val heroId: LInt = 0, val team: LInt = 0, val order: LInt = 0)

@Serializable
class PurchaseEntry(val time: LInt = 0, val key: String = "", val charges: LInt? = null)

@Serializable
class MatchPlayer(
    val accountId: Long? = null,
    val playerSlot: LInt = 0,
    val heroId: LInt = 0,
    val personaname: String? = null,
    val name: String? = null,
    val rankTier: LInt? = null,
    val level: LInt? = null,
    val kills: LInt? = null,
    val deaths: LInt? = null,
    val assists: LInt? = null,
    val lastHits: LInt? = null,
    val denies: LInt? = null,
    val goldPerMin: LInt? = null,
    val xpPerMin: LInt? = null,
    val netWorth: LInt? = null,
    val heroDamage: LInt? = null,
    val towerDamage: LInt? = null,
    val heroHealing: LInt? = null,
    val gold: LInt? = null,
    val goldSpent: LInt? = null,
    val item0: LInt? = null,
    val item1: LInt? = null,
    val item2: LInt? = null,
    val item3: LInt? = null,
    val item4: LInt? = null,
    val item5: LInt? = null,
    val backpack0: LInt? = null,
    val backpack1: LInt? = null,
    val backpack2: LInt? = null,
    val itemNeutral: LInt? = null,
    val itemNeutral2: LInt? = null,
    val aghanimsScepter: LInt? = null,
    val aghanimsShard: LInt? = null,
    val moonshard: LInt? = null,
    val goldT: List<Double>? = null,
    val xpT: List<Double>? = null,
    val lhT: List<Double>? = null,
    val dnT: List<Double>? = null,
    val purchaseLog: List<PurchaseEntry>? = null,
    val obsPlaced: LInt? = null,
    val senPlaced: LInt? = null,
    val stuns: Double? = null,
    val campsStacked: LInt? = null,
    val teamfightParticipation: Double? = null,
    val laneRole: LInt? = null,
    val leaverStatus: LInt? = null,
    val actionsPerMin: LInt? = null,
) {
    val isRadiantSide: Boolean get() = playerSlot < 128
    val displayName: String get() = personaname ?: name ?: "Anonymous"
    val items: List<Int> get() = listOf(item0, item1, item2, item3, item4, item5).map { it ?: 0 }
    val backpack: List<Int> get() = listOf(backpack0, backpack1, backpack2).map { it ?: 0 }
}

// Constants

@Serializable
class HeroInfo(
    val id: Int,
    /** npc_dota_hero_axe */
    val name: String = "",
    val localizedName: String = "",
    val primaryAttr: String? = null,
    val attackType: String? = null,
    val roles: List<String>? = null,
    val img: String? = null,
    val icon: String? = null,
    val baseHealth: Double? = null,
    val baseMana: Double? = null,
    val baseArmor: Double? = null,
    val baseAttackMin: Double? = null,
    val baseAttackMax: Double? = null,
    val baseStr: Double? = null,
    val baseAgi: Double? = null,
    val baseInt: Double? = null,
    val strGain: Double? = null,
    val agiGain: Double? = null,
    val intGain: Double? = null,
    val attackRange: Double? = null,
    val attackRate: Double? = null,
    val moveSpeed: Double? = null,
)

class ItemInfo(val id: Int?, val img: String?, val dname: String?, val cost: Int?)

// Backend-specific

@Serializable
class VoicelineHero(val hero: String = "", val sections: List<VoicelineSection> = emptyList())

@Serializable
class VoicelineSection(val title: String = "", val lines: List<Voiceline> = emptyList())

@Serializable
data class Voiceline(val text: String = "", val url: String = "")

@Serializable
class ReplayStatus(
    val matchId: Long = 0,
    val state: String = "",
    val progress: Double = 0.0,
    val message: String? = null,
    val size: Long? = null,
    /** True when the server has the analysis facts for this match. */
    val facts: Boolean? = null,
)

object GameNames {
    fun mode(id: Int?): String = when (id ?: -1) {
        1 -> "All Pick"
        2 -> "Captains Mode"
        3 -> "Random Draft"
        4 -> "Single Draft"
        5 -> "All Random"
        12 -> "Least Played"
        16 -> "Captains Draft"
        18 -> "Ability Draft"
        20 -> "All Random Deathmatch"
        21 -> "1v1 Mid"
        22 -> "All Pick"
        23 -> "Turbo"
        24 -> "Mutation"
        else -> "Custom"
    }

    fun lobby(id: Int?): String? = when (id ?: -1) {
        7 -> "Ranked"
        0 -> "Unranked"
        1 -> "Practice"
        2 -> "Tournament"
        9 -> "Battle Cup"
        else -> null
    }
}
