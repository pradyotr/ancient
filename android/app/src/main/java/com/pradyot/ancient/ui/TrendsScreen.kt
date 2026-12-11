package com.pradyot.ancient.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import com.pradyot.ancient.data.Api
import com.pradyot.ancient.data.GameData
import com.pradyot.ancient.data.HeroTrendDetail
import com.pradyot.ancient.data.HeroTrendSeries
import com.pradyot.ancient.data.HeroTrends
import com.pradyot.ancient.data.TalentTrendSeries
import com.pradyot.ancient.data.TrendBracket
import com.pradyot.ancient.data.TrendMath
import com.pradyot.ancient.data.userMessage
import kotlinx.coroutines.launch

/** The chosen bracket, shared by the list and the hero screens. Starts at the user's rank. */
object TrendState {
    var bracket by mutableStateOf<TrendBracket?>(null)
    var trends: HeroTrends? = null
}

private val sorts = listOf("Win", "Pick", "Ban", "Rising", "Name")

/** Every hero's win, pick and ban numbers in a rank bracket. Shown in the Heroes tab under "Trends". */
@Composable
fun TrendsList(nav: NavController, accountID: Long) {
    var trends by remember { mutableStateOf(TrendState.trends) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf(0) }
    var search by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val bracket = TrendState.bracket

    suspend fun load(force: Boolean) {
        val b = TrendState.bracket ?: return
        if (!force && trends?.bracket == b.key) return
        loading = true
        error = null
        try {
            val t = Api.heroTrends(b)
            if (TrendState.bracket == b) {
                trends = t
                TrendState.trends = t
            }
        } catch (e: Exception) {
            error = e.userMessage()
        }
        loading = false
    }
    LaunchedEffect(Unit) {
        if (TrendState.bracket == null) {
            val tier = runCatching { Api.player(accountID).player.rankTier }.getOrNull()
            TrendState.bracket = TrendBracket.ofRankTier(tier)
        }
    }
    LaunchedEffect(bracket) { load(false) }

    val t = trends
    val rows = if (t == null) emptyList() else {
        val i = t.weeks.size - 1
        var list = t.heroes.filter { GameData.heroes.containsKey(it.heroId) && (i < 0 || (it.matches.getOrNull(i) ?: 0) > 0) }
        if (search.isNotBlank()) list = list.filter { GameData.heroName(it.heroId).contains(search.trim(), ignoreCase = true) }
        when (sort) {
            0 -> list.sortedByDescending { TrendMath.winRate(it, i) ?: -1.0 }
            1 -> list.sortedByDescending { TrendMath.pickRate(it, t, i) ?: -1.0 }
            2 -> list.sortedByDescending { TrendMath.banShare(it, t, i) ?: -1.0 }
            3 -> list.sortedByDescending { s -> TrendMath.delta(i) { TrendMath.winRate(s, it) } ?: -1.0 }
            else -> list.sortedBy { GameData.heroName(it.heroId) }
        }
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BracketPicker(bracket) { TrendState.bracket = it }
                Segmented(sorts, sort) { sort = it }
                OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("Hero") })
                if (t != null && t.weeks.isNotEmpty() && t.bracket == bracket?.key) {
                    Text(
                        "${bracket?.title}, week of ${TrendMath.weekLabel(t.weeks.last())}: " +
                            "${TrendMath.compact(t.games.lastOrNull() ?: 0)} ranked games. Small numbers show the change " +
                            "from the week before, in points. Ban is the hero's share of all bans. Rising sorts by win rate gained.",
                        fontSize = 12.sp, color = Palette.secondary,
                    )
                }
            }
        }
        error?.let { e -> item { ErrorBanner(e) { scope.launch { load(true) } } } }
        if (loading) item {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
        if (t != null) {
            item { ColumnsHeader(listOf("Win" to 52.dp, "Pick" to 52.dp, "Ban" to 48.dp)) }
            items(rows, key = { it.heroId }) { s ->
                HeroTrendRow(s, t) { nav.navigate("trendhero/${s.heroId}") }
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            }
        }
    }
}

@Composable
private fun BracketPicker(selected: TrendBracket?, onSelect: (TrendBracket) -> Unit) {
    val all = TrendBracket.entries
    Segmented(all.map { it.short }, all.indexOf(selected).coerceAtLeast(0)) { onSelect(all[it]) }
}

@Composable
private fun ColumnsHeader(cols: List<Pair<String, Dp>>, first: String = "") {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(first, Modifier.weight(1f), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Palette.secondary)
        for ((name, w) in cols) {
            Text(name, Modifier.width(w), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Palette.secondary, textAlign = TextAlign.End)
        }
    }
}

@Composable
private fun HeroTrendRow(s: HeroTrendSeries, t: HeroTrends, onClick: () -> Unit) {
    val i = t.weeks.size - 1
    val win = TrendMath.winRate(s, i)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeroPortrait(s.heroId, 28.dp)
        Spacer(Modifier.width(8.dp))
        Text(GameData.heroName(s.heroId), Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Sparkline(t.weeks.indices.map { TrendMath.winRate(s, it) }, Modifier.width(44.dp).height(22.dp))
        TrendValue(win, TrendMath.delta(i) { TrendMath.winRate(s, it) }, 52.dp, winColor(win))
        TrendValue(TrendMath.pickRate(s, t, i), TrendMath.delta(i) { TrendMath.pickRate(s, t, it) }, 52.dp)
        TrendValue(TrendMath.banShare(s, t, i), TrendMath.delta(i) { TrendMath.banShare(s, t, it) }, 48.dp)
    }
}

private fun winColor(v: Double?) = if ((v ?: 0.5) >= 0.5) Palette.win else Palette.loss

/** A percentage with its change from the week before underneath. */
@Composable
private fun TrendValue(value: Double?, delta: Double?, width: Dp, tint: Color = Color.Unspecified) {
    Column(Modifier.width(width), horizontalAlignment = Alignment.End) {
        Text(TrendMath.pct(value), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = tint)
        Text(TrendMath.deltaText(delta), fontSize = 10.sp,
            color = if (delta == null) Palette.secondary else if (delta > 0) Palette.win else Palette.loss)
    }
}

/** A small line of a weekly series, without axes. */
@Composable
private fun Sparkline(values: List<Double?>, modifier: Modifier, color: Color = Palette.trend) {
    val pts = values.mapIndexedNotNull { i, v -> v?.let { i to it } }
    Canvas(modifier) {
        if (pts.size < 2) return@Canvas
        var lo = pts.minOf { it.second }
        var hi = pts.maxOf { it.second }
        if (hi - lo < 1e-6) { lo -= 0.01; hi += 0.01 }
        val n = (values.size - 1).coerceAtLeast(1)
        val path = Path()
        pts.forEachIndexed { k, (i, v) ->
            val x = size.width * i / n
            val y = (size.height * (1 - (v - lo) / (hi - lo))).toFloat()
            if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(width = 1.5.dp.toPx()))
    }
}

// ---------- one hero ----------

@Composable
fun TrendHeroScreen(nav: NavController, heroID: Int) {
    var detail by remember { mutableStateOf<HeroTrendDetail?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var itemsByWin by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val bracket = TrendState.bracket ?: TrendBracket.LegendAncient

    suspend fun load() {
        loading = true
        error = null
        try {
            val d = Api.heroTrend(heroID, bracket)
            if ((TrendState.bracket ?: TrendBracket.LegendAncient) == bracket) detail = d
        } catch (e: Exception) {
            error = e.userMessage()
        }
        loading = false
    }
    LaunchedEffect(bracket) { load() }

    Column(Modifier.fillMaxSize()) {
        ScreenTop(GameData.heroName(heroID), nav)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HeroPortrait(heroID, 44.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(GameData.heroName(heroID), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("Ranked trends from STRATZ", fontSize = 12.sp, color = Palette.secondary)
                }
            }
            BracketPicker(bracket) { TrendState.bracket = it }
            error?.let { ErrorBanner(it) { scope.launch { load() } } }
            if (loading && detail?.bracket != bracket.key) {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            detail?.let { d ->
                RanksCard(d, bracket)
                ItemsCard(d, itemsByWin) { itemsByWin = it }
                TalentsCard(d)
            }
        }
    }
}

private val rankColors = listOf(Color(0xFFB0B0B8), Color(0xFF66CC73), Color(0xFF59A6FF), Color(0xFFF2C74D))

@Composable
private fun RanksCard(d: HeroTrendDetail, selected: TrendBracket) {
    Card(padding = 14.dp) {
        Text("Across ranks", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Text("Latest week, with the change from the week before. The chart shows win rate by week.",
            fontSize = 11.sp, color = Palette.secondary)
        Spacer(Modifier.height(8.dp))
        ColumnsHeaderInCard(listOf("Win" to 56.dp, "Pick" to 56.dp, "Ban" to 50.dp), "Rank")
        for (r in d.ranks) {
            val i = r.weeks.size - 1
            val win = TrendMath.winRate(r, i)
            val b = TrendBracket.of(r.bracket)
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(b?.title ?: r.bracket, Modifier.weight(1f), fontSize = 12.sp,
                    fontWeight = if (b == selected) FontWeight.Bold else FontWeight.Normal)
                TrendValue(win, TrendMath.delta(i) { TrendMath.winRate(r, it) }, 56.dp, winColor(win))
                TrendValue(TrendMath.pickRate(r, i), TrendMath.delta(i) { TrendMath.pickRate(r, it) }, 56.dp)
                TrendValue(TrendMath.banShare(r, i), TrendMath.delta(i) { TrendMath.banShare(r, it) }, 50.dp)
            }
        }
        Spacer(Modifier.height(8.dp))
        val lines = d.ranks.filter { it.bracket != TrendBracket.All.key }
        val series = lines.map { r -> r.weeks.indices.map { TrendMath.winRate(r, it) } }
        val all = series.flatten().filterNotNull()
        if (all.isNotEmpty()) {
            var lo = minOf(all.min(), 0.5)
            var hi = maxOf(all.max(), 0.5)
            val pad = (hi - lo) * 0.1 + 0.002
            lo -= pad; hi += pad
            Canvas(Modifier.fillMaxWidth().height(150.dp)) {
                val w = size.width
                val h = size.height
                fun py(v: Double) = (h * (1 - (v - lo) / (hi - lo))).toFloat()
                drawLine(Color.Gray.copy(alpha = 0.6f), Offset(0f, py(0.5)), Offset(w, py(0.5)),
                    strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
                series.forEachIndexed { k, vals ->
                    val n = (vals.size - 1).coerceAtLeast(1)
                    val path = Path()
                    var started = false
                    vals.forEachIndexed { i, v ->
                        if (v == null) return@forEachIndexed
                        val x = w * i / n
                        if (!started) path.moveTo(x, py(v)) else path.lineTo(x, py(v))
                        started = true
                        drawCircle(rankColors[k % rankColors.size], 2.5.dp.toPx(), Offset(x, py(v)))
                    }
                    drawPath(path, rankColors[k % rankColors.size], style = Stroke(width = 2.dp.toPx()))
                }
            }
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                lines.forEachIndexed { k, r ->
                    Box(Modifier.size(8.dp).background(rankColors[k % rankColors.size], CircleShape))
                    Text(" ${TrendBracket.of(r.bracket)?.short ?: r.bracket}   ", fontSize = 11.sp, color = Palette.secondary)
                }
                Text("- - 50%", fontSize = 11.sp, color = Palette.secondary)
            }
            lines.firstOrNull()?.weeks?.let { wk ->
                if (wk.isNotEmpty()) Row(Modifier.fillMaxWidth()) {
                    Text(TrendMath.weekLabel(wk.first()), fontSize = 10.sp, color = Palette.secondary)
                    Spacer(Modifier.weight(1f))
                    Text(TrendMath.weekLabel(wk.last()), fontSize = 10.sp, color = Palette.secondary)
                }
            }
        }
    }
}

@Composable
private fun ColumnsHeaderInCard(cols: List<Pair<String, Dp>>, first: String = "") {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(first, Modifier.weight(1f), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Palette.secondary)
        for ((name, w) in cols) {
            Text(name, Modifier.width(w), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Palette.secondary, textAlign = TextAlign.End)
        }
    }
}

@Composable
private fun ItemsCard(d: HeroTrendDetail, byWin: Boolean, setByWin: (Boolean) -> Unit) {
    val i = d.weeks.size - 1
    Card(padding = 14.dp) {
        Text("Items", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Text("First purchase of finished items in the latest week. Buy rate is the share of the hero's games in " +
            "STRATZ's sample of parsed games. Late items have high win rates partly because the game lasted long enough to buy them.",
            fontSize = 11.sp, color = Palette.secondary)
        Spacer(Modifier.height(8.dp))
        Segmented(listOf("Buy rate", "Win rate"), if (byWin) 1 else 0) { setByWin(it == 1) }
        Spacer(Modifier.height(6.dp))
        if (d.items.isEmpty()) Text("No item data for this rank.", fontSize = 12.sp, color = Palette.secondary)
        else ColumnsHeaderInCard(listOf("Bought" to 56.dp, "Win" to 56.dp))
        val items = if (byWin) d.items.sortedByDescending { TrendMath.winRate(it, i) ?: -1.0 }
        else d.items.sortedByDescending { TrendMath.buyRate(it, d, i) ?: -1.0 }
        for (it in items) {
            val win = TrendMath.winRate(it, i)
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                ItemIcon(it.itemId, size = 24.dp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(GameData.item(it.itemId)?.dname ?: it.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("~${it.minute.toInt()} min", fontSize = 10.sp, color = Palette.secondary)
                }
                Sparkline(d.weeks.indices.map { w -> TrendMath.winRate(it, w) }, Modifier.width(40.dp).height(20.dp))
                TrendValue(TrendMath.buyRate(it, d, i), TrendMath.delta(i) { w -> TrendMath.buyRate(it, d, w) }, 56.dp)
                TrendValue(win, TrendMath.delta(i) { w -> TrendMath.winRate(it, w) }, 56.dp, winColor(win))
            }
        }
    }
}

@Composable
private fun TalentsCard(d: HeroTrendDetail) {
    val i = d.weeks.size - 1
    val tiers = d.talents.map { it.tier }.distinct().sortedWith(compareBy<Int> { it == 0 }.thenByDescending { it })
    Card(padding = 14.dp) {
        Text("Talents", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Text("Latest week. Pick is the share of players who took this talent at that level.", fontSize = 11.sp, color = Palette.secondary)
        if (d.talents.isEmpty()) Text("No talent data for this rank.", fontSize = 12.sp, color = Palette.secondary)
        for (tier in tiers) {
            val group: List<TalentTrendSeries> = d.talents.filter { it.tier == tier }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (tier > 0) "Level $tier" else "Other", Modifier.weight(1f), fontSize = 12.sp,
                    fontWeight = FontWeight.Bold, color = Palette.gold)
                Text("Pick", Modifier.width(56.dp), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Palette.secondary, textAlign = TextAlign.End)
                Text("Win", Modifier.width(56.dp), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Palette.secondary, textAlign = TextAlign.End)
            }
            for (t in group) {
                val win = TrendMath.winRate(t, i)
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t.label, Modifier.weight(1f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TrendValue(TrendMath.pickRate(t, group, i), TrendMath.delta(i) { TrendMath.pickRate(t, group, it) }, 56.dp)
                    TrendValue(win, TrendMath.delta(i) { TrendMath.winRate(t, it) }, 56.dp, winColor(win))
                }
            }
        }
    }
}
