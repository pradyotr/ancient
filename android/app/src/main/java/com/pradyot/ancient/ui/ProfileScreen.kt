package com.pradyot.ancient.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.pradyot.ancient.Routes
import com.pradyot.ancient.core.Format
import com.pradyot.ancient.core.RankTier
import com.pradyot.ancient.data.Api
import com.pradyot.ancient.data.GameData
import com.pradyot.ancient.data.GameNames
import com.pradyot.ancient.data.MatchSummary
import com.pradyot.ancient.data.PlayerHeroStat
import com.pradyot.ancient.data.PlayerResponse
import com.pradyot.ancient.data.WinLoss
import com.pradyot.ancient.data.userMessage
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Locale

/** Screen data that survives navigating away and back (Compose state alone would reload). */
private object ProfileCache {
    var player: PlayerResponse? = null
    var recent: List<MatchSummary> = emptyList()
    var heroes: List<PlayerHeroStat> = emptyList()
    var account = 0L
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(nav: NavController, accountID: Long) {
    val cached = ProfileCache.account == accountID
    var player by remember { mutableStateOf(if (cached) ProfileCache.player else null) }
    var recent by remember { mutableStateOf(if (cached) ProfileCache.recent else emptyList()) }
    var heroes by remember { mutableStateOf(if (cached) ProfileCache.heroes else emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        loading = true
        error = null
        try {
            coroutineScope {
                val p = async { Api.player(accountID) }
                val m = async { Api.matches(accountID, limit = 20) }
                val h = async { runCatching { Api.heroStats(accountID) }.getOrDefault(emptyList()) }
                player = p.await(); recent = m.await(); heroes = h.await()
            }
            ProfileCache.apply { this.player = player; this.recent = recent; this.heroes = heroes; account = accountID }
        } catch (e: Exception) {
            error = e.userMessage()
        }
        loading = false
    }
    LaunchedEffect(accountID) { if (player == null) load() }

    Column(Modifier.fillMaxSize()) {
        ScreenTop(player?.player?.profile?.personaname ?: "Profile", null)
        PullToRefreshBox(isRefreshing = loading && player != null, onRefresh = { scope.launch { load() } }) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = ListPadding,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val p = player
                if (p != null) {
                    item { ProfileHeader(p, accountID) }
                    item {
                        val wl = p.wl ?: WinLoss()
                        TileGrid(listOf(
                            Triple("Wins", "${wl.win}", Palette.win),
                            Triple("Losses", "${wl.lose}", Palette.loss),
                            Triple("Win rate", Format.percent(wl.win, wl.total), Color.Unspecified),
                        ))
                    }
                    item { AdvancedStatsLink { nav.navigate(Routes.advancedStats(accountID)) } }
                } else if (loading) {
                    item { Box(Modifier.fillMaxWidth().padding(top = 60.dp), Alignment.Center) { CircularProgressIndicator() } }
                }
                error?.let { e -> item { ErrorBanner(e) { scope.launch { load() } } } }

                if (recent.isNotEmpty()) {
                    item { RecentForm(recent.take(20)) }
                    item { SectionTitle("Recent matches") }
                    item {
                        Card {
                            for (m in recent.take(10)) {
                                MatchRow(m) { nav.navigate(Routes.match(m.matchId)) }
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                            }
                        }
                    }
                }
                if (heroes.isNotEmpty()) {
                    item { SectionTitle("Most played heroes") }
                    item {
                        Card {
                            for (h in heroes.take(8)) {
                                HeroStatRow(h) { nav.navigate(Routes.hero(h.heroId)) }
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileHeader(p: PlayerResponse, accountID: Long) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RemoteImage(p.player.profile?.avatarfull, Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)))
        Spacer(Modifier.width(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(p.player.profile?.personaname ?: "Unknown", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MedalView(p.player.rankTier)
                Text(RankTier.name(p.player.rankTier), fontSize = 15.sp)
                p.player.leaderboardRank?.let { Text("#$it", fontSize = 15.sp, fontWeight = FontWeight.Bold) }
            }
            Text("Friend ID $accountID", fontSize = 12.sp, color = Palette.secondary)
        }
    }
}

@Composable
private fun RecentForm(last: List<MatchSummary>) {
    val wins = last.count { it.won == true }
    val n = maxOf(last.size, 1).toDouble()
    val k = last.sumOf { it.kills } / n
    val d = last.sumOf { it.deaths } / n
    val a = last.sumOf { it.assists } / n
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Last ${last.size} games")
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            for (m in last.reversed()) {
                Box(
                    Modifier.weight(1f).height(18.dp).clip(RoundedCornerShape(2.dp))
                        .background(if (m.won == true) Palette.win else Palette.loss)
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text("${wins}W ${last.size - wins}L", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Spacer(Modifier.weight(1f))
            Text(String.format(Locale.US, "Avg KDA %.1f / %.1f / %.1f", k, d, a), color = Palette.secondary, fontSize = 15.sp)
        }
    }
}

/** Rank medal: the medal number in a circle, with stars underneath. */
@Composable
fun MedalView(rankTier: Int?) {
    val medal = RankTier.medal(rankTier)
    val colors = listOf(Color.Gray, Color(0xFFA2845E), Color.Gray, Color(0xFF34C759), Color(0xFFFFCC00),
        Color(0xFF32ADE6), Color(0xFF007AFF), Color(0xFFAF52DE), Palette.gold)
    val c = colors[medal.coerceIn(0, colors.size - 1)]
    Box(contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(22.dp).clip(CircleShape).background(c.copy(alpha = 0.25f)).border(2.dp, c, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text(if (medal > 0) "$medal" else "?", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
        val stars = RankTier.stars(rankTier)
        if (stars > 0 && medal < 8) {
            Text("★".repeat(stars), fontSize = 6.sp, color = Palette.gold, modifier = Modifier.offset(y = 13.dp))
        }
    }
}

@Composable
fun MatchRow(match: MatchSummary, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.width(3.dp).height(52.dp)
                .background(when (match.won) { true -> Palette.win; false -> Palette.loss; null -> Color.Gray })
        )
        Spacer(Modifier.width(8.dp))
        HeroPortrait(match.heroId, 36.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(GameData.heroName(match.heroId), fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (match.version != null) {
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Filled.ShowChart, null, Modifier.size(12.dp), tint = Palette.secondary)
                }
            }
            Text(listOfNotNull(GameNames.lobby(match.lobbyType), GameNames.mode(match.gameMode)).joinToString(" · "),
                fontSize = 12.sp, color = Palette.secondary, maxLines = 1)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            KDAText(match.kills, match.deaths, match.assists, 15.sp)
            Text("${match.duration.duration()} · ${DateText.relative(match.startTime)}", fontSize = 12.sp, color = Palette.secondary)
        }
    }
}

@Composable
fun HeroStatRow(stat: PlayerHeroStat, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeroPortrait(stat.heroId, 34.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(GameData.heroName(stat.heroId), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            val last = stat.lastPlayed
            Text(if (last != null && last > 0) "Last played ${DateText.relative(last)}" else "Not played",
                fontSize = 12.sp, color = Palette.secondary)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("${stat.games} games", fontSize = 15.sp)
            if (stat.games > 0) {
                Text(Format.percent(stat.win, stat.games), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    color = if (stat.winRate >= 0.5) Palette.win else Palette.loss)
            }
        }
    }
}

/** Match list with paging; all matches, or only those on one hero. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MatchListScreen(nav: NavController, accountID: Long, heroID: Int?) {
    val matches = remember { mutableStateListOf<MatchSummary>() }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var reachedEnd by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    suspend fun loadMore() {
        if (loading || reachedEnd) return
        loading = true
        error = null
        try {
            val page = Api.matches(accountID, limit = 30, offset = matches.size, heroID = heroID)
            if (page.isEmpty()) reachedEnd = true
            val known = matches.map { it.matchId }.toSet()
            matches.addAll(page.filter { it.matchId !in known })
        } catch (e: Exception) {
            error = e.userMessage()
        }
        loading = false
    }
    suspend fun reload() {
        reachedEnd = false
        matches.clear()
        loadMore()
    }

    LaunchedEffect(Unit) { if (matches.isEmpty()) loadMore() }
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            matches.isNotEmpty() && last >= matches.size - 3
        }
    }
    LaunchedEffect(nearEnd) { if (nearEnd) loadMore() }

    Column(Modifier.fillMaxSize()) {
        ScreenTop(heroID?.let { GameData.heroName(it) } ?: "Matches", if (heroID != null) nav else null)
        PullToRefreshBox(isRefreshing = loading && matches.isEmpty(), onRefresh = { scope.launch { reload() } }) {
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                items(matches, key = { it.matchId }) { m ->
                    MatchRow(m) { nav.navigate(Routes.match(m.matchId)) }
                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                }
                if (loading) item {
                    Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { CircularProgressIndicator() }
                }
                error?.let { e -> item { ErrorBanner(e) { scope.launch { reload() } } } }
            }
        }
    }
}
