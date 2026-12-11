package com.pradyot.ancient.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class ApiException(message: String, val code: Int = 0) : Exception(message)

/** Talks to the Ancient backend. All OpenDota data goes through it. */
object Api {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    @OptIn(ExperimentalSerializationApi::class)
    val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
        isLenient = true
        namingStrategy = JsonNamingStrategy.SnakeCase
    }

    /** For analysis endpoints, whose keys are camelCase and whose metric keys must stay snake_case. */
    val plainJson = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    private fun url(path: String, query: Map<String, String> = emptyMap()): HttpUrl {
        val base = AppSettings.baseURL
        if (base == null || AppSettings.token.isBlank()) throw ApiException("Set the server address and token in Settings.")
        val b = (base + "/" + path).toHttpUrlOrNull()?.newBuilder()
            ?: throw ApiException("The server address is not valid.")
        for ((k, v) in query) b.addQueryParameter(k, v)
        return b.build()
    }

    suspend fun bytes(path: String, query: Map<String, String> = emptyMap(), method: String = "GET"): ByteArray =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url(url(path, query))
                .header("Authorization", "Bearer ${AppSettings.token}")
                .method(method, if (method == "POST") ByteArray(0).toRequestBody() else null)
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.bytes() ?: ByteArray(0)
                if (!resp.isSuccessful) {
                    val msg = runCatching {
                        json.parseToJsonElement(body.decodeToString()).jsonObject["error"]?.jsonPrimitive?.content
                    }.getOrNull().orEmpty()
                    throw ApiException(
                        when (resp.code) {
                            401 -> "The server rejected the token. Check it in Settings."
                            429 -> "OpenDota rate limit reached. Try again in a minute."
                            else -> msg.ifEmpty { "Server error ${resp.code}" }
                        },
                        resp.code,
                    )
                }
                body
            }
        }

    private suspend fun <T> get(s: KSerializer<T>, path: String, query: Map<String, String> = emptyMap()): T {
        val d = bytes(path, query)
        return try {
            json.decodeFromString(s, d.decodeToString())
        } catch (e: Exception) {
            throw ApiException("Unexpected data from the server: ${e.message}")
        }
    }

    // Endpoints

    suspend fun player(id: Long) = get(PlayerResponse.serializer(), "api/players/$id")

    suspend fun matches(id: Long, limit: Int = 30, offset: Int = 0, heroID: Int? = null): List<MatchSummary> {
        val q = mutableMapOf("limit" to "$limit", "offset" to "$offset")
        if (heroID != null) q["hero_id"] = "$heroID"
        return get(ListSerializer(MatchSummary.serializer()), "api/players/$id/matches", q)
    }

    suspend fun heroStats(id: Long) = get(ListSerializer(PlayerHeroStat.serializer()), "api/players/$id/heroes")

    suspend fun match(id: Long, fresh: Boolean = false) =
        get(MatchDetail.serializer(), "api/matches/$id", if (fresh) mapOf("fresh" to "1") else emptyMap())

    suspend fun requestParse(id: Long) {
        bytes("api/matches/$id/parse", method = "POST")
    }

    suspend fun constants(name: String) = bytes("api/constants/$name")

    suspend fun voicelines(heroName: String): VoicelineHero {
        val encoded = java.net.URLEncoder.encode(heroName, "UTF-8").replace("+", "%20")
        return get(VoicelineHero.serializer(), "api/voicelines/$encoded")
    }

    suspend fun replayStatus(id: Long) = get(ReplayStatus.serializer(), "api/replays/$id")

    suspend fun startReplay(id: Long): ReplayStatus {
        val d = bytes("api/replays/$id", method = "POST")
        return json.decodeFromString(ReplayStatus.serializer(), d.decodeToString())
    }

    suspend fun replayTimeline(id: Long) = bytes("api/replays/$id/timeline")

    /** The match analysis. Throws ApiException with code 404 when the replay isn't on the server yet. */
    suspend fun analysis(id: Long): AnalysisReport {
        val d = bytes("api/analysis/$id")
        return try {
            plainJson.decodeFromString(AnalysisReport.serializer(), d.decodeToString())
        } catch (e: Exception) {
            throw ApiException("Unexpected data from the server: ${e.message}")
        }
    }

    /** Prepares a match for analysis (downloads the replay if needed). Poll replayStatus until done. */
    suspend fun startAnalysis(id: Long): ReplayStatus {
        val d = bytes("api/analysis/$id", method = "POST")
        return json.decodeFromString(ReplayStatus.serializer(), d.decodeToString())
    }

    /** Every hero's weekly pick, win and ban numbers in a rank bracket (STRATZ, via the backend). */
    suspend fun heroTrends(bracket: TrendBracket): HeroTrends = plain(HeroTrends.serializer(), "api/trends/heroes", bracket)

    /** One hero's trends in every bracket, with item and talent trends for [bracket]. */
    suspend fun heroTrend(heroID: Int, bracket: TrendBracket): HeroTrendDetail =
        plain(HeroTrendDetail.serializer(), "api/trends/heroes/$heroID", bracket)

    private suspend fun <T> plain(s: KSerializer<T>, path: String, bracket: TrendBracket): T {
        val d = bytes(path, mapOf("bracket" to bracket.key))
        return try {
            plainJson.decodeFromString(s, d.decodeToString())
        } catch (e: Exception) {
            throw ApiException("Unexpected data from the server: ${e.message}")
        }
    }

    suspend fun progress(accountID: Long): StatsProgress {
        val d = bytes("api/players/$accountID/progress")
        return try {
            plainJson.decodeFromString(StatsProgress.serializer(), d.decodeToString())
        } catch (e: Exception) {
            throw ApiException("Unexpected data from the server: ${e.message}")
        }
    }

    suspend fun health() = withContext(Dispatchers.IO) {
        val base = AppSettings.baseURL ?: throw ApiException("Set the server address and token in Settings.")
        val u = "$base/healthz".toHttpUrlOrNull() ?: throw ApiException("The server address is not valid.")
        client.newCall(Request.Builder().url(u).build()).execute().use {
            if (it.code != 200) throw ApiException("Server not reachable (${it.code})")
        }
    }
}

fun Throwable.userMessage(): String = when (this) {
    is ApiException -> message ?: "Error"
    is java.net.UnknownHostException -> "Can't reach the server. Check the address and your connection."
    is java.net.SocketTimeoutException -> "The server took too long to answer."
    else -> message ?: javaClass.simpleName
}
