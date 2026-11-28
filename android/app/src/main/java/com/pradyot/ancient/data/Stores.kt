package com.pradyot.ancient.data

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pradyot.ancient.core.ReplayTimeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.io.File
import java.util.zip.GZIPInputStream

/** App-wide coroutine scope (main thread) for work that outlives a screen, like replay downloads. */
val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

private val plainJson = Json { ignoreUnknownKeys = true; coerceInputValues = true }

/** Connection settings and the account being viewed. Stored in SharedPreferences. */
object AppSettings {
    private lateinit var prefs: SharedPreferences

    var serverURL by mutableStateOf("")
        private set
    var token by mutableStateOf("")
        private set
    /** Your own account (Friend ID). */
    var accountID by mutableStateOf(0L)
        private set
    var heroBarsHidden by mutableStateOf(false)
        private set
    var chatHidden by mutableStateOf(false)
        private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        serverURL = prefs.getString("serverURL", "") ?: ""
        token = prefs.getString("token", "") ?: ""
        accountID = prefs.getLong("accountID", 0)
        heroBarsHidden = prefs.getBoolean("replayHeroBarsHidden", false)
        chatHidden = prefs.getBoolean("replayChatHidden", false)
    }

    fun setConnection(server: String, token: String) {
        serverURL = server
        this.token = token
        prefs.edit().putString("serverURL", server).putString("token", token).apply()
    }

    fun setAccount(id: Long) {
        accountID = id
        prefs.edit().putLong("accountID", id).apply()
    }

    fun updateHeroBarsHidden(hidden: Boolean) {
        heroBarsHidden = hidden
        prefs.edit().putBoolean("replayHeroBarsHidden", hidden).apply()
    }

    fun updateChatHidden(hidden: Boolean) {
        chatHidden = hidden
        prefs.edit().putBoolean("replayChatHidden", hidden).apply()
    }

    val isConfigured: Boolean get() = baseURL != null && token.isNotEmpty() && accountID > 0

    val baseURL: String?
        get() {
            var s = serverURL.trim()
            if (s.isEmpty()) return null
            if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://$s"
            return s.trimEnd('/')
        }
}

/** Small JSON blobs in the app's files directory. */
object DiskCache {
    lateinit var dir: File
        private set

    fun init(context: Context) {
        dir = File(context.filesDir, "cache").apply { mkdirs() }
    }

    fun read(name: String): ByteArray? = File(dir, name).takeIf { it.exists() }?.readBytes()

    fun write(data: ByteArray, name: String) {
        dir.mkdirs()
        val tmp = File(dir, "$name.tmp")
        tmp.writeBytes(data)
        tmp.renameTo(File(dir, name))
    }

    /** Seconds since the file was written, or null. */
    fun age(name: String): Long? {
        val f = File(dir, name)
        if (!f.exists()) return null
        return (System.currentTimeMillis() - f.lastModified()) / 1000
    }

    fun size(): Long = folderSize(dir)

    fun clear() {
        dir.deleteRecursively()
        dir.mkdirs()
    }

    fun folderSize(f: File): Long = f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}

/** Hero and item constants from OpenDota, cached on disk so the app works offline. */
object GameData {
    const val CDN = "https://cdn.cloudflare.steamstatic.com"

    var heroes by mutableStateOf<Map<Int, HeroInfo>>(emptyMap())
        private set
    private var itemsByName by mutableStateOf<Map<String, ItemInfo>>(emptyMap())
    private var itemNameByID by mutableStateOf<Map<Int, String>>(emptyMap())
    private var heroIDByName: Map<String, Int> = emptyMap()
    private var loading = false
    /** Ability display names ("lion_impale" -> "Earth Spike"), loaded the first time the viewer needs them. */
    var abilityNames by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    private var abilitiesLoading = false

    fun init() {
        // Use whatever was cached last time right away.
        DiskCache.read("constants-heroes.json")?.let { applyHeroes(it) }
        DiskCache.read("constants-items.json")?.let { applyItems(it) }
        DiskCache.read("constants-item_ids.json")?.let { applyItemIDs(it) }
    }

    suspend fun load(force: Boolean = false) {
        if (loading) return
        val fresh = !force && heroes.isNotEmpty() && (DiskCache.age("constants-heroes.json") ?: Long.MAX_VALUE) < 24 * 3600
        if (fresh) return
        loading = true
        try {
            runCatching { Api.constants("heroes") }.getOrNull()?.let {
                DiskCache.write(it, "constants-heroes.json"); applyHeroes(it)
            }
            runCatching { Api.constants("items") }.getOrNull()?.let {
                DiskCache.write(it, "constants-items.json"); applyItems(it)
            }
            runCatching { Api.constants("item_ids") }.getOrNull()?.let {
                DiskCache.write(it, "constants-item_ids.json"); applyItemIDs(it)
            }
        } finally {
            loading = false
        }
    }

    suspend fun loadAbilityNames() {
        if (abilityNames.isNotEmpty() || abilitiesLoading) return
        abilitiesLoading = true
        try {
            val cached = DiskCache.read("constants-abilities.json")
            val fresh = cached != null && (DiskCache.age("constants-abilities.json") ?: Long.MAX_VALUE) < 7 * 24 * 3600
            val data = if (fresh) cached else runCatching { Api.constants("abilities") }.getOrNull()?.also {
                DiskCache.write(it, "constants-abilities.json")
            } ?: cached
            data?.let { d -> abilityNames = withContext(Dispatchers.Default) { parseAbilityNames(d) } }
        } finally {
            abilitiesLoading = false
        }
    }

    private fun parseAbilityNames(data: ByteArray): Map<String, String> {
        val obj = runCatching { Api.json.parseToJsonElement(data.decodeToString()).jsonObject }.getOrNull() ?: return emptyMap()
        val out = HashMap<String, String>(obj.size)
        for ((key, value) in obj) {
            val dname = runCatching { value.jsonObject["dname"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            if (!dname.isNullOrBlank()) out[key] = dname
        }
        return out
    }

    /** "Earth Spike" for "lion_impale"; a readable guess from the key when the name isn't known. */
    fun abilityName(key: String): String = abilityNames[key]
        ?: key.split('_').drop(1).ifEmpty { listOf(key) }.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    private fun applyHeroes(data: ByteArray) {
        val dict = runCatching {
            Api.json.decodeFromString(MapSerializer(String.serializer(), HeroInfo.serializer()), data.decodeToString())
        }.getOrNull() ?: return
        heroes = dict.values.associateBy { it.id }
        heroIDByName = dict.values.associate { it.name to it.id }
    }

    private fun applyItems(data: ByteArray) {
        // Entry by entry so one odd item doesn't drop the whole list.
        val obj = runCatching { Api.json.parseToJsonElement(data.decodeToString()).jsonObject }.getOrNull() ?: return
        val out = HashMap<String, ItemInfo>()
        for ((key, value) in obj) {
            val v = runCatching { value.jsonObject }.getOrNull() ?: continue
            fun s(k: String) = runCatching { v[k]?.jsonPrimitive?.contentOrNull }.getOrNull()
            fun i(k: String) = runCatching { v[k]?.jsonPrimitive?.intOrNull }.getOrNull()
            out[key] = ItemInfo(id = i("id"), img = s("img"), dname = s("dname"), cost = i("cost"))
        }
        itemsByName = out
    }

    private fun applyItemIDs(data: ByteArray) {
        val dict = runCatching {
            plainJson.decodeFromString(MapSerializer(String.serializer(), String.serializer()), data.decodeToString())
        }.getOrNull() ?: return
        itemNameByID = dict.mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v } }.toMap()
    }

    val sortedHeroes: List<HeroInfo> get() = heroes.values.sortedBy { it.localizedName }

    fun hero(id: Int): HeroInfo? = heroes[id]
    fun heroName(id: Int): String = heroes[id]?.localizedName ?: "Hero $id"

    /** Landscape portrait (256x144). */
    fun heroImageURL(id: Int): String? = heroes[id]?.img?.let { CDN + it }

    fun item(id: Int): ItemInfo? {
        if (id <= 0) return null
        val name = itemNameByID[id] ?: return null
        return itemsByName[name]
    }

    /** By name like "item_blink" or "blink". */
    fun item(named: String): ItemInfo? = itemsByName[named.removePrefix("item_")]

    fun itemImageURL(info: ItemInfo?): String? = info?.img?.let { CDN + it }
}

/** A replay timeline saved on the phone. */
@Serializable
data class SavedReplay(
    val matchId: Long,
    val heroId: Int,
    val won: Boolean? = null,
    val startTime: Long,
    val duration: Int,
    val savedAt: Long,
    val size: Long,
)

/**
 * Downloads timelines from the backend and keeps them (still gzipped) in the files directory.
 * Replays are only fetched when the user taps Download.
 */
object ReplayStore {
    private lateinit var dir: File
    private val indexFile get() = File(dir, "index.json")

    val saved = mutableStateListOf<SavedReplay>()
    /** Status of replays being prepared on the server, by match id. */
    val progress = mutableStateMapOf<Long, ReplayStatus>()
    private val polling = mutableStateMapOf<Long, Boolean>()

    fun init(context: Context) {
        dir = File(context.filesDir, "replays").apply { mkdirs() }
        runCatching {
            val list = plainJson.decodeFromString(ListSerializer(SavedReplay.serializer()), indexFile.readText())
            saved.addAll(list.sortedByDescending { it.startTime })
        }
    }

    fun file(matchID: Long) = File(dir, "$matchID.json.gz")
    fun isSaved(matchID: Long) = saved.any { it.matchId == matchID }
    fun isDownloading(matchID: Long) = polling[matchID] == true
    val totalSize: Long get() = saved.sumOf { it.size }

    /**
     * Asks the server to prepare the replay, polls until it is ready, then downloads the timeline.
     * With [force], a saved replay is downloaded again (the saved copy is kept until the new one arrives).
     */
    fun download(
        matchID: Long, heroID: Int, won: Boolean?, startTime: Long, duration: Int,
        force: Boolean = false, completion: (() -> Unit)? = null,
    ) {
        if (polling[matchID] == true || (!force && isSaved(matchID))) return
        polling[matchID] = true
        appScope.launch {
            try {
                var status = Api.startReplay(matchID)
                progress[matchID] = status
                while (status.state in setOf("queued", "locating", "downloading")) {
                    delay(1500)
                    status = Api.replayStatus(matchID)
                    progress[matchID] = status
                }
                if (status.state != "ready") return@launch
                val data = Api.replayTimeline(matchID)
                withContext(Dispatchers.IO) {
                    val tmp = File(dir, "$matchID.tmp")
                    tmp.writeBytes(data)
                    tmp.renameTo(file(matchID))
                }
                val entry = SavedReplay(matchID, heroID, won, startTime, duration, System.currentTimeMillis(), data.size.toLong())
                saved.removeAll { it.matchId == matchID }
                saved.add(entry)
                saved.sortByDescending { it.startTime }
                persist()
                progress.remove(matchID)
                completion?.invoke()
            } catch (e: Exception) {
                progress[matchID] = ReplayStatus(matchID, "failed", 0.0, e.userMessage())
            } finally {
                polling.remove(matchID)
            }
        }
    }

    /** Downloads a saved replay again, e.g. to get data added in a newer timeline format. */
    fun redownload(matchID: Long, completion: () -> Unit) {
        val r = saved.firstOrNull { it.matchId == matchID } ?: return
        download(matchID, r.heroId, r.won, r.startTime, r.duration, force = true, completion = completion)
    }

    suspend fun load(matchID: Long): ReplayTimeline = withContext(Dispatchers.Default) {
        val text = GZIPInputStream(file(matchID).inputStream().buffered()).use { it.readBytes().decodeToString() }
        ReplayTimeline.decode(text)
    }

    fun delete(matchID: Long) {
        file(matchID).delete()
        saved.removeAll { it.matchId == matchID }
        persist()
    }

    fun deleteAll() {
        for (r in saved) file(r.matchId).delete()
        saved.clear()
        persist()
    }

    private fun persist() {
        runCatching { indexFile.writeText(plainJson.encodeToString(ListSerializer(SavedReplay.serializer()), saved.toList())) }
    }
}

/** Plays voice lines. Lines are streamed; favourites are saved to disk so they play offline. */
object VoicePlayer {
    @Serializable
    data class FavoriteLine(val hero: String, val text: String, val url: String)

    private lateinit var dir: File
    private val indexFile get() = File(dir, "favorites.json")
    private var player: MediaPlayer? = null

    var playingURL by mutableStateOf<String?>(null)
        private set
    val favorites = mutableStateListOf<FavoriteLine>()

    fun init(context: Context) {
        dir = File(context.filesDir, "voicelines").apply { mkdirs() }
        runCatching {
            favorites.addAll(plainJson.decodeFromString(ListSerializer(FavoriteLine.serializer()), indexFile.readText()))
        }
    }

    private fun localFile(url: String): File {
        // e.g. ".../Vo_axe_axe_spawn_01.mp3/revision/latest?cb=..."
        val name = url.substringBefore('?').split('/').firstOrNull { it.endsWith(".mp3") }
            ?: Integer.toHexString(url.hashCode())
        return File(dir, name)
    }

    fun toggle(url: String) = if (playingURL == url) stop() else play(url)

    fun play(url: String) {
        stop()
        val local = localFile(url)
        val p = MediaPlayer()
        p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        try {
            if (local.exists()) p.setDataSource(local.path) else p.setDataSource(url)
        } catch (e: Exception) {
            p.release(); return
        }
        p.setOnPreparedListener { it.start() }
        p.setOnCompletionListener { if (player === it) stop() }
        p.setOnErrorListener { mp, _, _ -> if (player === mp) stop(); true }
        player = p
        playingURL = url
        p.prepareAsync()
    }

    fun stop() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        playingURL = null
    }

    fun isFavorite(url: String) = favorites.any { it.url == url }

    fun toggleFavorite(hero: String, line: Voiceline) {
        if (isFavorite(line.url)) {
            favorites.removeAll { it.url == line.url }
            localFile(line.url).delete()
            persist()
            return
        }
        favorites.add(FavoriteLine(hero, line.text, line.url))
        persist()
        val dest = localFile(line.url)
        appScope.launch(Dispatchers.IO) {
            runCatching {
                Api.client.newCall(Request.Builder().url(line.url).build()).execute().use { r ->
                    if (r.isSuccessful) r.body?.bytes()?.let { dest.writeBytes(it) }
                }
            }
        }
    }

    val storageSize: Long get() = DiskCache.folderSize(dir)

    private fun persist() {
        runCatching { indexFile.writeText(plainJson.encodeToString(ListSerializer(FavoriteLine.serializer()), favorites.toList())) }
    }
}
