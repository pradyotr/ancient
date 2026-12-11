package com.pradyot.ancient.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.SlowMotionVideo
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.pradyot.ancient.Routes
import com.pradyot.ancient.core.Format
import com.pradyot.ancient.data.Api
import com.pradyot.ancient.data.GameData
import com.pradyot.ancient.data.HeroInfo
import com.pradyot.ancient.data.MatchSummary
import com.pradyot.ancient.data.PlayerHeroStat
import com.pradyot.ancient.data.ReplayStore
import com.pradyot.ancient.data.SavedReplay
import com.pradyot.ancient.data.VoicePlayer
import com.pradyot.ancient.data.Voiceline
import com.pradyot.ancient.data.VoicelineHero
import com.pradyot.ancient.data.userMessage
import kotlinx.coroutines.launch
import java.util.Locale

private object HeroStatsCache {
    var account = 0L
    var stats: List<PlayerHeroStat> = emptyList()
    /** 0 = my heroes, 1 = rank trends. */
    var mode = 0
}

/** Your stats on every hero you've played. */
@Composable
fun HeroesScreen(nav: NavController, accountID: Long) {
    var stats by remember { mutableStateOf(if (HeroStatsCache.account == accountID) HeroStatsCache.stats else emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf(0) }
    var search by rememberSaveable { mutableStateOf("") }
    var showAll by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        error = null
        try {
            stats = Api.heroStats(accountID)
            HeroStatsCache.account = accountID
            HeroStatsCache.stats = stats
        } catch (e: Exception) {
            error = e.userMessage()
        }
    }
    LaunchedEffect(Unit) { if (stats.isEmpty()) load() }

    val rows = run {
        var list = stats.filter { showAll || it.games > 0 }
        if (showAll) {
            val have = list.map { it.heroId }.toSet()
            list = list + GameData.heroes.values.filter { it.id !in have }.map { PlayerHeroStat(heroId = it.id) }
        }
        if (search.isNotBlank()) list = list.filter { GameData.heroName(it.heroId).contains(search.trim(), ignoreCase = true) }
        when (sort) {
            0 -> list.sortedByDescending { it.games }
            1 -> list.sortedByDescending { if (it.games >= 5) it.winRate else -1.0 }
            2 -> list.sortedByDescending { it.lastPlayed ?: 0 }
            else -> list.sortedBy { GameData.heroName(it.heroId) }
        }
    }

    var mode by remember { mutableStateOf(HeroStatsCache.mode) }
    Column(Modifier.fillMaxSize()) {
        ScreenTop("Heroes", null)
        Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Segmented(listOf("My heroes", "Trends"), mode) { mode = it; HeroStatsCache.mode = it }
        }
        if (mode == 1) {
            TrendsList(nav, accountID)
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text("Hero") })
                    Segmented(listOf("Games", "Win rate", "Recent", "Name"), sort) { sort = it }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Include heroes I haven't played", Modifier.weight(1f))
                        Switch(showAll, { showAll = it })
                    }
                }
            }
            error?.let { e -> item { ErrorBanner(e) { scope.launch { load() } } } }
            items(rows, key = { it.heroId }) { s ->
                HeroStatRow(s) { nav.navigate(Routes.hero(s.heroId)) }
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            }
        }
    }
}

@Composable
fun HeroDetailScreen(nav: NavController, heroID: Int, accountID: Long) {
    val hero = GameData.hero(heroID)
    var stat by remember { mutableStateOf<PlayerHeroStat?>(null) }
    var recent by remember { mutableStateOf<List<MatchSummary>>(emptyList()) }
    LaunchedEffect(heroID) {
        val all = if (HeroStatsCache.account == accountID && HeroStatsCache.stats.isNotEmpty()) HeroStatsCache.stats
        else runCatching { Api.heroStats(accountID) }.getOrNull()
        stat = all?.firstOrNull { it.heroId == heroID }
        recent = runCatching { Api.matches(accountID, limit = 10, heroID = heroID) }.getOrDefault(emptyList())
    }

    Column(Modifier.fillMaxSize()) {
        ScreenTop(hero?.localizedName ?: "Hero", nav)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(12.dp))) {
                RemoteImage(GameData.heroImageURL(heroID), Modifier.fillMaxSize())
                Column(
                    Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.55f)).padding(10.dp),
                ) {
                    Text(hero?.localizedName ?: "Hero", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text((hero?.roles ?: emptyList()).joinToString(" · "), fontSize = 12.sp)
                }
            }
            stat?.let { s ->
                TileGrid(listOf(
                    Triple("Games", "${s.games}", Color.Unspecified),
                    Triple("Win rate", Format.percent(s.win, s.games), if (s.winRate >= 0.5) Palette.win else Palette.loss),
                    Triple("Wins", "${s.win}", Color.Unspecified),
                    Triple("With you", Format.percent(s.withWin ?: 0, s.withGames ?: 0), Color.Unspecified),
                    Triple("Against you", Format.percent(s.againstWin ?: 0, s.againstGames ?: 0), Color.Unspecified),
                    Triple("Games with", "${s.withGames ?: 0}", Color.Unspecified),
                ))
            }
            Card {
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = hero != null) { hero?.let { nav.navigate(Routes.voicelines(it.localizedName)) } }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.GraphicEq, null, tint = Palette.accent)
                    Spacer(Modifier.width(10.dp))
                    Text("Voice lines", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Palette.secondary)
                }
            }
            hero?.let { Attributes(it) }
            if (recent.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("Your recent games")
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { nav.navigate(Routes.heroMatches(heroID)) }) { Text("All") }
                }
                Card {
                    for (m in recent) {
                        MatchRow(m) { nav.navigate(Routes.match(m.matchId)) }
                        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                    }
                }
            }
        }
    }
}

@Composable
private fun Attributes(h: HeroInfo) {
    Card(padding = 16.dp) {
        Text("Base stats", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Attr("STR", h.baseStr, h.strGain, Color(0xFFFF453A), h.primaryAttr == "str", Modifier.weight(1f))
            Attr("AGI", h.baseAgi, h.agiGain, Color(0xFF30D158), h.primaryAttr == "agi", Modifier.weight(1f))
            Attr("INT", h.baseInt, h.intGain, Color(0xFF64D2FF), h.primaryAttr == "int", Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Row {
            Small("Attack", "${(h.baseAttackMin ?: 0.0).toInt()}–${(h.baseAttackMax ?: 0.0).toInt()}", Modifier.weight(1f))
            Small("Range", "${(h.attackRange ?: 0.0).toInt()}", Modifier.weight(1f))
            Small("Speed", "${(h.moveSpeed ?: 0.0).toInt()}", Modifier.weight(1f))
            Small("Armor", String.format(Locale.US, "%.1f", h.baseArmor ?: 0.0), Modifier.weight(1f))
        }
        Spacer(Modifier.height(6.dp))
        Text(h.attackType ?: "", fontSize = 12.sp, color = Palette.secondary)
    }
}

@Composable
private fun Attr(name: String, base: Double?, gain: Double?, color: Color, primary: Boolean, modifier: Modifier) {
    Column(
        modifier.border(1.5.dp, if (primary) color else Color.Transparent, RoundedCornerShape(8.dp)).padding(8.dp),
    ) {
        Text(name, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = color)
        Text("${(base ?: 0.0).toInt()} + ${String.format(Locale.US, "%.1f", gain ?: 0.0)}", fontSize = 15.sp)
    }
}

@Composable
private fun Small(title: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(title, fontSize = 11.sp, color = Palette.secondary)
        Text(value, fontSize = 15.sp)
    }
}

@Composable
fun VoicelinesScreen(nav: NavController, heroName: String) {
    var hero by remember { mutableStateOf<VoicelineHero?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        error = null
        try { hero = Api.voicelines(heroName) } catch (e: Exception) { error = e.userMessage() }
    }
    LaunchedEffect(heroName) { if (hero == null) load() }
    DisposableEffect(Unit) { onDispose { VoicePlayer.stop() } }

    Column(Modifier.fillMaxSize()) {
        ScreenTop(heroName, nav)
        LazyColumn(Modifier.fillMaxSize()) {
            if (hero == null && error == null) item {
                Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator() }
            }
            error?.let { e -> item { ErrorBanner(e) { scope.launch { load() } } } }
            hero?.let { h ->
                item {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
                            placeholder = { Text("Search lines") })
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Favourites only", Modifier.weight(1f))
                            Switch(favoritesOnly, { favoritesOnly = it })
                        }
                    }
                }
                for (section in h.sections) {
                    val lines = section.lines.filter { line ->
                        (search.isBlank() || line.text.contains(search.trim(), ignoreCase = true)) &&
                            (!favoritesOnly || VoicePlayer.isFavorite(line.url))
                    }
                    if (lines.isEmpty()) continue
                    item {
                        Text(section.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.secondary,
                            modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
                    }
                    items(lines) { line -> VoicelineRow(heroName, line) }
                }
            }
        }
    }
}

@Composable
private fun VoicelineRow(hero: String, line: Voiceline) {
    val playing = VoicePlayer.playingURL == line.url
    val fav = VoicePlayer.isFavorite(line.url)
    Row(
        Modifier.fillMaxWidth().clickable { VoicePlayer.toggle(line.url) }.padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (playing) Icons.Filled.StopCircle else Icons.Filled.PlayCircle, null, Modifier.size(30.dp), tint = Palette.accent)
        Spacer(Modifier.width(12.dp))
        Text(line.text, Modifier.weight(1f), fontSize = 15.sp)
        IconButton(onClick = { VoicePlayer.toggleFavorite(hero, line) }) {
            Icon(if (fav) Icons.Filled.Star else Icons.Filled.StarBorder, null, tint = if (fav) Palette.gold else Palette.secondary)
        }
    }
}

/** Replays saved on this phone. Long-press a row to delete it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReplaysScreen(nav: NavController) {
    var deleting by remember { mutableStateOf<SavedReplay?>(null) }
    Column(Modifier.fillMaxSize()) {
        ScreenTop("Replays", null)
        if (ReplayStore.saved.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Filled.SlowMotionVideo, null, Modifier.size(44.dp), tint = Palette.secondary)
                Text("No saved replays", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text("Open a match and tap Download to save its 2D replay here. Valve keeps replays for about two weeks.",
                    textAlign = TextAlign.Center, color = Palette.secondary, fontSize = 15.sp)
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(ReplayStore.saved, key = { it.matchId }) { r ->
                Row(
                    Modifier.fillMaxWidth()
                        .combinedClickable(onClick = { nav.navigate(Routes.viewer(r.matchId)) }, onLongClick = { deleting = r })
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WinLossBadge(r.won)
                    Spacer(Modifier.width(10.dp))
                    HeroPortrait(r.heroId, 34.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(GameData.heroName(r.heroId), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text("${r.duration.duration()} · ${DateText.relative(r.startTime)}", fontSize = 12.sp, color = Palette.secondary)
                    }
                    Text(Format.bytes(r.size), fontSize = 12.sp, color = Palette.secondary)
                    IconButton(onClick = { deleting = r }) { Icon(Icons.Filled.Delete, "Delete", tint = Palette.secondary) }
                    Icon(Icons.Filled.PlayArrow, null, tint = Palette.accent)
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            }
        }
    }
    deleting?.let { r ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete replay?") },
            text = { Text("${GameData.heroName(r.heroId)}, match ${r.matchId}. You can download it again while Valve still has it.") },
            confirmButton = { TextButton(onClick = { ReplayStore.delete(r.matchId); deleting = null }) { Text("Delete", color = Palette.loss) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}
