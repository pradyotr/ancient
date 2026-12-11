package com.pradyot.ancient.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Diamond
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.pradyot.ancient.Routes
import com.pradyot.ancient.core.Format
import com.pradyot.ancient.core.RankTier
import com.pradyot.ancient.data.Api
import com.pradyot.ancient.data.AppSettings
import com.pradyot.ancient.data.GameData
import com.pradyot.ancient.data.GameNames
import com.pradyot.ancient.data.MatchDetail
import com.pradyot.ancient.data.MatchPlayer
import com.pradyot.ancient.data.PickBan
import com.pradyot.ancient.data.ReplayStore
import com.pradyot.ancient.data.userMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/** Matches opened this session, so going back and forth doesn't refetch. */
private val matchCache = HashMap<Long, MatchDetail>()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MatchDetailScreen(nav: NavController, matchID: Long) {
    var match by remember { mutableStateOf(matchCache[matchID]) }
    var error by remember { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableStateOf(0) }
    var parseRequested by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun load(fresh: Boolean = false) {
        error = null
        try {
            val m = Api.match(matchID, fresh)
            matchCache[matchID] = m
            match = m
        } catch (e: Exception) {
            error = e.userMessage()
        }
    }
    LaunchedEffect(matchID) { if (match == null) load() }

    fun requestParse() {
        parseRequested = true
        scope.launch {
            try {
                Api.requestParse(matchID)
                // Poll for up to ~5 minutes.
                repeat(30) {
                    delay(10_000)
                    val m = Api.match(matchID, fresh = true)
                    if (m.isParsed) {
                        matchCache[matchID] = m
                        match = m
                        parseRequested = false
                        return@launch
                    }
                }
            } catch (e: Exception) {
                error = e.userMessage()
            }
            parseRequested = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenTop("Match $matchID", nav)
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refreshing = true; load(fresh = true); refreshing = false } },
        ) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val m = match
                if (m != null) {
                    MatchHeader(m)
                    ReplayPanel(m) { nav.navigate(Routes.viewer(m.matchId)) }
                    Segmented(listOf("Scoreboard", "Graphs", "Builds", "Analysis"), tab) { tab = it }
                    when (tab) {
                        0 -> Scoreboard(m, AppSettings.accountID)
                        1 -> if (m.isParsed) MatchGraphs(m) else NotParsed(parseRequested) { requestParse() }
                        2 -> Builds(m)
                        else -> MatchAnalysis(nav, m, AppSettings.accountID)
                    }
                } else if (error != null) {
                    ErrorBanner(error!!) { scope.launch { load() } }
                } else {
                    Box(Modifier.fillMaxWidth().padding(top = 80.dp), Alignment.Center) { CircularProgressIndicator() }
                }
            }
        }
    }
}

@Composable
private fun NotParsed(waiting: Boolean, request: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Filled.ShowChart, null, Modifier.size(40.dp), tint = Palette.secondary)
        Text("Graphs need a parsed match. OpenDota parses it from the replay; it usually takes a minute or two.",
            textAlign = TextAlign.Center, fontSize = 15.sp, color = Palette.secondary)
        if (waiting) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Waiting for OpenDota…", fontSize = 15.sp)
            }
        } else {
            Button(onClick = request) { Text("Request parse") }
        }
    }
}

@Composable
private fun MatchHeader(match: MatchDetail) {
    Card(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TeamScore("Radiant", match.radiantScore, Palette.radiant, match.radiantWin == true)
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text((match.duration ?: 0).duration(), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(GameNames.mode(match.gameMode), fontSize = 12.sp, color = Palette.secondary)
            }
            Spacer(Modifier.weight(1f))
            TeamScore("Dire", match.direScore, Palette.dire, match.radiantWin == false)
        }
        match.startTime?.let {
            Spacer(Modifier.height(8.dp))
            Text(DateText.medium(it), fontSize = 12.sp, color = Palette.secondary,
                modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun TeamScore(name: String, score: Int?, color: Color, won: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("${score ?: 0}", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = color)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            if (won) {
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Filled.EmojiEvents, null, Modifier.size(12.dp), tint = Palette.gold)
            }
        }
    }
}

/** Download state of the 2D replay for this match. */
@Composable
private fun ReplayPanel(match: MatchDetail, watch: () -> Unit) {
    val me = match.players.firstOrNull { it.accountId == AppSettings.accountID }
    val status = ReplayStore.progress[match.matchId]
    val saved = ReplayStore.isSaved(match.matchId)
    Card(padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.OndemandVideo, null, Modifier.size(28.dp), tint = Palette.accent)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("2D replay", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                when {
                    saved -> Text("Saved on this phone", fontSize = 12.sp, color = Palette.secondary)
                    status != null -> when (status.state) {
                        "failed", "expired" -> Text(status.message ?: "Failed", fontSize = 12.sp, color = Palette.loss)
                        "downloading" -> {
                            LinearProgressIndicator(progress = { status.progress.toFloat() }, Modifier.fillMaxWidth())
                            Text("Server is downloading and parsing… ${(status.progress * 100).toInt()}%",
                                fontSize = 12.sp, color = Palette.secondary)
                        }
                        else -> Text(if (status.state == "locating") "Finding the replay…" else "Queued…",
                            fontSize = 12.sp, color = Palette.secondary)
                    }
                    else -> Text(expiryText(match), fontSize = 12.sp, color = Palette.secondary)
                }
            }
            Spacer(Modifier.width(8.dp))
            if (saved) {
                Button(onClick = watch) { Text("Watch") }
            } else if (status == null || status.state == "failed" || status.state == "expired") {
                OutlinedButton(onClick = {
                    val won = me?.let { (it.playerSlot < 128) == (match.radiantWin ?: false) }
                    ReplayStore.download(match.matchId, me?.heroId ?: 0, won, match.startTime ?: 0, match.duration ?: 0)
                }) { Text("Download") }
            }
        }
    }
}

private fun expiryText(match: MatchDetail): String {
    val start = match.startTime ?: return "Valve keeps replays for about two weeks"
    val days = ((System.currentTimeMillis() / 1000 - start) / 86400).toInt()
    return if (days >= 14) "This match is $days days old; the replay may be gone" else "Valve keeps replays for about two weeks"
}

// Scoreboard

private val columns = listOf("Lvl" to 30, "K/D/A" to 70, "LH/DN" to 62, "NW" to 50, "GPM" to 42, "XPM" to 42,
    "HD" to 50, "TD" to 46, "HH" to 46)

@Composable
private fun Scoreboard(match: MatchDetail, highlight: Long) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        TeamTable("Radiant", Palette.radiant, match.radiantWin == true, match.radiant, highlight)
        TeamTable("Dire", Palette.dire, match.radiantWin == false, match.dire, highlight)
        match.picksBans?.takeIf { it.isNotEmpty() }?.let { Draft(it) }
    }
}

@Composable
private fun TeamTable(title: String, color: Color, won: Boolean, players: List<MatchPlayer>, highlight: Long) {
    var expanded by remember { mutableStateOf<Int?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = color)
            if (won) {
                Spacer(Modifier.width(6.dp))
                Text("Victory", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Palette.gold)
            }
            Spacer(Modifier.weight(1f))
            Text("${players.sumOf { it.kills ?: 0 }} kills · ${Format.compact(players.sumOf { it.netWorth ?: 0 })} net worth",
                fontSize = 12.sp, color = Palette.secondary)
        }
        Card {
            Column(Modifier.horizontalScroll(rememberScrollState())) {
                Row(Modifier.padding(vertical = 6.dp)) {
                    Text("Player", Modifier.padding(start = 8.dp).width(150.dp), fontSize = 11.sp,
                        fontWeight = FontWeight.Bold, color = Palette.secondary)
                    for ((name, w) in columns) {
                        Text(name, Modifier.width(w.dp), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                            color = Palette.secondary, textAlign = TextAlign.End)
                    }
                    Text("Items", Modifier.padding(start = 8.dp).width(250.dp), fontSize = 11.sp,
                        fontWeight = FontWeight.Bold, color = Palette.secondary)
                }
                for (p in players) {
                    PlayerRow(p, p.accountId == highlight) { expanded = if (expanded == p.playerSlot) null else p.playerSlot }
                    if (expanded == p.playerSlot) PlayerExtra(p)
                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                }
            }
        }
    }
}

@Composable
private fun Cell(text: String, width: Int, color: Color = Color.Unspecified) {
    Text(text, Modifier.width(width.dp), fontSize = 12.sp, color = color, textAlign = TextAlign.End, maxLines = 1)
}

@Composable
private fun PlayerRow(p: MatchPlayer, isMe: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.background(if (isMe) Palette.accent.copy(alpha = 0.15f) else Color.Transparent)
            .clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.padding(start = 8.dp).width(150.dp), verticalAlignment = Alignment.CenterVertically) {
            HeroPortrait(p.heroId, 26.dp)
            Spacer(Modifier.width(6.dp))
            Column {
                Text(p.displayName, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(RankTier.name(p.rankTier), fontSize = 9.sp, color = Palette.secondary, maxLines = 1)
            }
        }
        Cell(p.level?.toString() ?: "–", 30)
        Box(Modifier.width(70.dp), contentAlignment = Alignment.CenterEnd) {
            KDAText(p.kills ?: 0, p.deaths ?: 0, p.assists ?: 0, 12.sp)
        }
        Cell("${p.lastHits ?: 0}/${p.denies ?: 0}", 62)
        Cell(Format.compact(p.netWorth ?: 0), 50, Palette.gold)
        Cell(p.goldPerMin?.toString() ?: "–", 42)
        Cell(p.xpPerMin?.toString() ?: "–", 42)
        Cell(Format.compact(p.heroDamage ?: 0), 50)
        Cell(Format.compact(p.towerDamage ?: 0), 46)
        Cell(Format.compact(p.heroHealing ?: 0), 46)
        Row(Modifier.padding(start = 8.dp).width(250.dp), horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            for (id in p.items) ItemIcon(itemID = id, size = 20.dp)
            ItemIcon(itemID = p.itemNeutral ?: 0, size = 20.dp, shape = CircleShape)
            if ((p.aghanimsScepter ?: 0) > 0) Icon(Icons.Filled.Star, "Scepter", Modifier.size(12.dp), tint = Color(0xFF64D2FF))
            if ((p.aghanimsShard ?: 0) > 0) Icon(Icons.Filled.Diamond, "Shard", Modifier.size(12.dp), tint = Color(0xFF64D2FF))
        }
    }
}

/** Shown when a scoreboard row is tapped. */
@Composable
private fun PlayerExtra(p: MatchPlayer) {
    Row(Modifier.padding(start = 16.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        Column {
            Text("Backpack", fontSize = 11.sp, color = Palette.secondary)
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) { for (id in p.backpack) ItemIcon(itemID = id, size = 18.dp) }
        }
        Extra("Wards", "${p.obsPlaced ?: 0} obs · ${p.senPlaced ?: 0} sen")
        Extra("Stuns", p.stuns?.let { String.format(Locale.US, "%.1fs", it) } ?: "–")
        Extra("Stacks", "${p.campsStacked ?: 0}")
        Extra("Teamfight", p.teamfightParticipation?.let { String.format(Locale.US, "%.0f%%", it * 100) } ?: "–")
        Extra("APM", p.actionsPerMin?.toString() ?: "–")
    }
}

@Composable
private fun Extra(title: String, value: String) {
    Column {
        Text(title, fontSize = 11.sp, color = Palette.secondary)
        Text(value, fontSize = 12.sp)
    }
}

@Composable
private fun Draft(picks: List<PickBan>) {
    Card(padding = 16.dp) {
        Text("Draft", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Spacer(Modifier.height(8.dp))
        for (team in 0..1) {
            Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (team == 0) "R" else "D", Modifier.width(14.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    color = if (team == 0) Palette.radiant else Palette.dire)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (p in picks.filter { it.team == team }.sortedBy { it.order }) {
                        Box(contentAlignment = Alignment.Center) {
                            HeroPortrait(p.heroId, 22.dp, Modifier.alpha(if (p.isPick) 1f else 0.35f))
                            if (!p.isPick) Box(Modifier.width(36.dp).height(2.dp).background(Palette.loss))
                        }
                    }
                }
            }
        }
    }
}

// Builds

private val ignoredItems = setOf("tpscroll", "ward_observer", "ward_sentry", "tango", "flask", "clarity",
    "enchanted_mango", "faerie_fire", "smoke_of_deceit", "dust", "ward_dispenser", "blood_grenade")

/** Item purchase timeline per player (parsed matches only); final items otherwise. */
@Composable
private fun Builds(match: MatchDetail) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!match.isParsed) {
            Text("Purchase times need a parsed match (see Graphs). Showing final items.", fontSize = 12.sp, color = Palette.secondary)
        }
        for (p in match.players) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(Palette.team(p.isRadiantSide).copy(alpha = 0.08f)).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HeroPortrait(p.heroId, 22.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(GameData.heroName(p.heroId), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(p.displayName, fontSize = 12.sp, color = Palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val log = p.purchaseLog
                    if (!log.isNullOrEmpty()) {
                        for (e in log.filter { it.key !in ignoredItems }) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                ItemIcon(name = e.key, size = 22.dp)
                                Text(Format.clock(e.time.toDouble()), fontSize = 9.sp, color = Palette.secondary)
                            }
                        }
                    } else {
                        for (id in p.items) ItemIcon(itemID = id, size = 22.dp)
                    }
                }
            }
        }
    }
}

// Graphs

@Composable
private fun MatchGraphs(match: MatchDetail) {
    var series by rememberSaveable { mutableStateOf(0) }
    val colors = heroColors(match)
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Card(padding = 16.dp) {
            Text("Radiant advantage", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Text("Above the line: Radiant ahead. Below: Dire ahead.", fontSize = 12.sp, color = Palette.secondary)
            Spacer(Modifier.height(6.dp))
            LineChart(
                listOf(match.radiantGoldAdv.orEmpty() to Palette.gold, match.radiantXpAdv.orEmpty() to Color(0xFF64D2FF)),
                200.dp, zeroLine = true,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Dot(Palette.gold); Text("Gold", fontSize = 12.sp, color = Palette.gold)
                Dot(Color(0xFF64D2FF)); Text("XP", fontSize = 12.sp, color = Color(0xFF64D2FF))
            }
        }
        Segmented(listOf("Net worth", "XP", "Last hits"), series) { series = it }
        Card(padding = 16.dp) {
            LineChart(
                match.players.mapIndexed { i, p ->
                    when (series) { 0 -> p.goldT; 1 -> p.xpT; else -> p.lhT }.orEmpty() to colors[i]
                },
                240.dp, strokeWidth = 1.6f,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (pair in match.players.withIndex().chunked(2)) {
                Row {
                    for ((i, p) in pair) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Dot(colors[i])
                            Spacer(Modifier.width(6.dp))
                            HeroPortrait(p.heroId, 16.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(GameData.heroName(p.heroId), fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/** Radiant players in greens/blues, Dire in reds/oranges. */
private fun heroColors(match: MatchDetail): List<Color> {
    val radiant = listOf(Color(0xFF34C759), Color(0xFF00C7BE), Color(0xFF30B0C7), Color(0xFF32ADE6), Color(0xFF007AFF))
    val dire = listOf(Color(0xFFFF3B30), Color(0xFFFF9500), Color(0xFFFF2D55), Color(0xFFFFCC00), Color(0xFFAF52DE))
    var r = 0
    var d = 0
    return match.players.map { if (it.isRadiantSide) radiant[r++ % 5] else dire[d++ % 5] }
}

/** Per-minute series as lines, with a light grid and min/max labels. */
@Composable
private fun LineChart(series: List<Pair<List<Double>, Color>>, height: Dp, zeroLine: Boolean = false, strokeWidth: Float = 2f) {
    val all = series.flatMap { it.first }
    if (all.isEmpty()) {
        Text("No data", color = Palette.secondary, fontSize = 13.sp)
        return
    }
    var lo = all.min()
    var hi = all.max()
    if (zeroLine) { lo = minOf(lo, 0.0); hi = maxOf(hi, 0.0) }
    if (hi - lo < 1) hi = lo + 1
    val minutes = max(1, series.maxOf { it.first.size } - 1)
    Column {
        Row {
            Canvas(Modifier.weight(1f).height(height)) {
                val w = size.width
                val h = size.height
                fun px(i: Int) = w * i / minutes
                fun py(v: Double) = (h * (1 - (v - lo) / (hi - lo))).toFloat()
                val grid = Color.White.copy(alpha = 0.08f)
                for (k in 0..4) drawLine(grid, Offset(0f, h * k / 4), Offset(w, h * k / 4))
                var m = 0
                while (m <= minutes) { drawLine(grid, Offset(px(m), 0f), Offset(px(m), h)); m += 10 }
                if (zeroLine) drawLine(Color.Gray.copy(alpha = 0.6f), Offset(0f, py(0.0)), Offset(w, py(0.0)),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
                for ((values, color) in series) {
                    if (values.size < 2) continue
                    val path = Path()
                    values.forEachIndexed { i, v -> if (i == 0) path.moveTo(px(i), py(v)) else path.lineTo(px(i), py(v)) }
                    drawPath(path, color, style = Stroke(width = strokeWidth.dp.toPx()))
                }
            }
            Column(Modifier.height(height).padding(start = 4.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Text(Format.compact(hi.toInt()), fontSize = 9.sp, color = Palette.secondary)
                if (zeroLine && abs(lo) > 0 && hi > 0) Text("0", fontSize = 9.sp, color = Palette.secondary)
                Text(Format.compact(lo.toInt()), fontSize = 9.sp, color = Palette.secondary)
            }
        }
        Row(Modifier.fillMaxWidth().padding(end = 24.dp)) {
            Text("0", fontSize = 9.sp, color = Palette.secondary)
            Spacer(Modifier.weight(1f))
            Text("Minutes", fontSize = 9.sp, color = Palette.secondary)
            Spacer(Modifier.weight(1f))
            Text("$minutes", fontSize = 9.sp, color = Palette.secondary)
        }
    }
}
