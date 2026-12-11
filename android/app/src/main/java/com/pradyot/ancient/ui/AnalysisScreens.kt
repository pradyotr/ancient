package com.pradyot.ancient.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.pradyot.ancient.Routes
import com.pradyot.ancient.core.Format
import com.pradyot.ancient.core.RankTier
import com.pradyot.ancient.data.AnalysisFinding
import com.pradyot.ancient.data.AnalysisReport
import com.pradyot.ancient.data.Api
import com.pradyot.ancient.data.ApiException
import com.pradyot.ancient.data.GameData
import com.pradyot.ancient.data.MatchDetail
import com.pradyot.ancient.data.MetricDef
import com.pradyot.ancient.data.PlayerAnalysis
import com.pradyot.ancient.data.ProgressEntry
import com.pradyot.ancient.data.RecurringIssue
import com.pradyot.ancient.data.ReplayStatus
import com.pradyot.ancient.data.ReplayStore
import com.pradyot.ancient.data.StatsProgress
import com.pradyot.ancient.data.userMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

// ---------- shared helpers ----------

/** Finding severities, chess.com style. */
object Severity {
    val order = listOf("great", "good", "inaccuracy", "mistake", "blunder")

    fun label(s: String) = when (s) {
        "great" -> "Great"; "good" -> "Good"; "inaccuracy" -> "Inaccuracy"
        "mistake" -> "Mistake"; "blunder" -> "Blunder"; else -> s
    }

    fun glyph(s: String) = when (s) {
        "great" -> "!!"; "good" -> "!"; "inaccuracy" -> "?!"; "mistake" -> "?"; "blunder" -> "??"; else -> "•"
    }

    fun color(s: String) = when (s) {
        "great" -> Color(0xFF4DBFF2)
        "good" -> Palette.win
        "inaccuracy" -> Color(0xFFF2CC4D)
        "mistake" -> Color(0xFFF28C33)
        "blunder" -> Palette.loss
        else -> Color.Gray
    }

    fun rank(s: String) = order.indexOf(s).coerceAtLeast(0)
}

object AnalysisText {
    val groups = listOf("laning", "farming", "fighting", "vision", "mechanics")

    fun group(g: String) = g.replaceFirstChar { it.uppercase() }

    fun laneRole(r: String) = when (r) {
        "safe" -> "Safe lane"; "mid" -> "Mid lane"; "off" -> "Off lane"
        "jungle" -> "Jungle"; "roam" -> "Roaming"; else -> r
    }

    /** Formats a metric value for its unit. */
    fun value(v: Double, unit: String): String = when (unit) {
        "pct" -> String.format(Locale.US, "%.0f%%", v * 100)
        "gold", "xp" -> Format.compact(Math.round(v).toInt())
        "sec" -> Format.clock(v)
        "perMin" -> if (abs(v) >= 100) String.format(Locale.US, "%.0f", v) else String.format(Locale.US, "%.1f", v)
        else -> if (v == Math.rint(v)) String.format(Locale.US, "%.0f", v) else String.format(Locale.US, "%.1f", v)
    }

    fun chartValue(v: Double, unit: String) = if (unit == "pct") v * 100 else v
}

@Composable
private fun SeverityBadge(severity: String) {
    Box(
        Modifier.width(26.dp).height(22.dp).clip(RoundedCornerShape(5.dp))
            .background(Severity.color(severity).copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(Severity.glyph(severity), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.Black)
    }
}

// ---------- match analysis (a tab of the match screen) ----------

/** Reports opened this session. */
private val reportCache = HashMap<Long, AnalysisReport>()

@Composable
fun MatchAnalysis(nav: NavController, match: MatchDetail, accountID: Long) {
    val matchID = match.matchId
    var report by remember(matchID) { mutableStateOf(reportCache[matchID]) }
    var status by remember { mutableStateOf<ReplayStatus?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(report == null) }
    var working by remember { mutableStateOf(false) }
    var selectedSlot by rememberSaveable { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(matchID) {
        if (report != null) return@LaunchedEffect
        try {
            val r = Api.analysis(matchID)
            reportCache[matchID] = r
            report = r
        } catch (e: ApiException) {
            if (e.code != 404) error = e.userMessage()
        } catch (e: Exception) {
            error = e.userMessage()
        }
        loading = false
    }

    fun analyze() {
        working = true
        error = null
        scope.launch {
            try {
                var st = Api.startAnalysis(matchID)
                status = st
                while (st.state in listOf("queued", "locating", "downloading")) {
                    delay(2000)
                    st = Api.replayStatus(matchID)
                    status = st
                }
                try {
                    val r = Api.analysis(matchID)
                    reportCache[matchID] = r
                    report = r
                    // An older timeline was analysed; say why the full analysis isn't there.
                    if (st.state == "failed" || st.state == "expired") error = st.message
                } catch (e: ApiException) {
                    error = if (e.code == 404) st.message ?: "The replay couldn't be downloaded." else e.userMessage()
                }
            } catch (e: Exception) {
                error = e.userMessage()
            }
            working = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        val r = report
        when {
            r != null -> {
                val slot = selectedSlot ?: r.players.firstOrNull { it.accountId == accountID }?.slot ?: 0
                val p = r.players.firstOrNull { it.slot == slot }
                if (p != null) {
                    PlayerPicker(r, slot) { selectedSlot = it }
                    AnalysisHeader(p)
                    if (r.partial) PartialNote(error, working) { analyze() }
                    SeveritySummary(p)
                    Findings(p, ReplayStore.isSaved(matchID)) { t -> nav.navigate(Routes.viewer(matchID, t)) }
                    val defs = r.defs.orEmpty()
                    for (group in AnalysisText.groups) {
                        val rows = defs.filter { it.group == group && p.values[it.key] != null }
                        if (rows.isNotEmpty()) MetricGroup(group, rows, p, r)
                    }
                }
            }
            working -> Card(padding = 16.dp) {
                val st = status
                if (st != null && st.state == "downloading") {
                    LinearProgressIndicator(progress = { st.progress.toFloat() }, Modifier.fillMaxWidth())
                    Text("Server is downloading and parsing the replay… ${(st.progress * 100).toInt()}%",
                        fontSize = 13.sp, color = Palette.secondary)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(if (st?.state == "locating") "Finding the replay…" else "Analysing…",
                            fontSize = 13.sp, color = Palette.secondary)
                    }
                }
            }
            loading -> Box(Modifier.fillMaxWidth().padding(top = 40.dp), Alignment.Center) { CircularProgressIndicator() }
            else -> Card(padding = 16.dp) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.Insights, null, Modifier.size(36.dp), tint = Palette.accent)
                    Text("Match analysis", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    Text(
                        "The server downloads the replay and looks at laning, farm, deaths, vision and more for every " +
                            "player, tuned to your rank. Each analysed match is added to Advanced stats on your profile.",
                        fontSize = 13.sp, color = Palette.secondary, textAlign = TextAlign.Center,
                    )
                    error?.let { Text(it, fontSize = 12.sp, color = Palette.loss, textAlign = TextAlign.Center) }
                    Button(onClick = { analyze() }) { Text("Analyze") }
                }
            }
        }
    }
}

@Composable
private fun PlayerPicker(report: AnalysisReport, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        for (p in report.players) {
            val isSel = p.slot == selected
            Box(
                Modifier.alpha(if (isSel) 1f else 0.6f)
                    .border(if (isSel) 2.dp else 1.dp,
                        if (isSel) Color.White else Palette.team(p.isRadiant).copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                    .clickable { onSelect(p.slot) }
            ) { HeroPortrait(p.heroId, 28.dp) }
            if (p.slot == 4) Spacer(Modifier.width(8.dp))
        }
    }
}

@Composable
private fun AnalysisHeader(p: PlayerAnalysis) {
    Card(padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HeroPortrait(p.heroId, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(GameData.heroName(p.heroId), fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text("${AnalysisText.laneRole(p.laneRole)} · Position ${p.position}", fontSize = 12.sp, color = Palette.secondary)
                val rank = p.rankTier
                if (rank != null && rank > 0) Text(RankTier.name(rank), fontSize = 12.sp, color = Palette.secondary)
            }
            WinLossBadge(p.won)
        }
    }
}

@Composable
private fun PartialNote(error: String?, working: Boolean, analyze: () -> Unit) {
    Card(padding = 12.dp) {
        Text("Some stats are missing because this replay was processed by an older version of the server.",
            fontSize = 12.sp, color = Palette.secondary)
        error?.let { Text(it, fontSize = 12.sp, color = Palette.loss) }
        TextButton(onClick = analyze, enabled = !working) {
            Text("Download the replay again for full analysis", fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SeveritySummary(p: PlayerAnalysis) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (s in Severity.order) {
            val n = p.allFindings.count { it.severity == s }
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                    .background(Severity.color(s).copy(alpha = if (n > 0) 0.15f else 0.05f)).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(Severity.glyph(s), fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Severity.color(s))
                Text("$n", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text(Severity.label(s), fontSize = 9.sp, color = Palette.secondary, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Findings(p: PlayerAnalysis, canWatch: Boolean, watch: (Double) -> Unit) {
    // Whole-game findings first, then in game order.
    val list = p.allFindings.sortedWith(compareBy<AnalysisFinding>({ it.t != null }, { it.t ?: 0.0 })
        .thenByDescending { Severity.rank(it.severity) })
    Card(padding = 16.dp) {
        Text("Key moments", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Spacer(Modifier.height(8.dp))
        if (list.isEmpty()) Text("Nothing stood out in this game.", fontSize = 14.sp, color = Palette.secondary)
        for (f in list) {
            Row(Modifier.padding(vertical = 8.dp)) {
                SeverityBadge(f.severity)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row {
                        Text(f.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        f.t?.let { Text(Format.clock(it), fontSize = 12.sp, color = Palette.secondary) }
                    }
                    Text(f.detail, fontSize = 12.sp, color = Palette.secondary)
                    val t = f.t
                    if (canWatch && t != null) {
                        Row(Modifier.clickable { watch(t) }.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.PlayArrow, null, Modifier.size(14.dp), tint = Palette.accent)
                            Text("Watch", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Palette.accent)
                        }
                    }
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
        }
        if (!canWatch && list.any { it.t != null }) {
            Text("Download the 2D replay above to watch these moments.", fontSize = 11.sp, color = Palette.secondary,
                modifier = Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
private fun MetricGroup(group: String, rows: List<MetricDef>, player: PlayerAnalysis, report: AnalysisReport) {
    // Compare with the other players of the same role (core or support) in this match.
    val peers = report.players.filter { it.slot != player.slot && it.isCore == player.isCore }
    Card(padding = 16.dp) {
        Row {
            Text(AnalysisText.group(group), fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.weight(1f))
            Text(if (player.isCore) "Cores avg" else "Supports avg", fontSize = 11.sp, color = Palette.secondary)
        }
        for (def in rows) {
            val v = player.values[def.key] ?: 0.0
            val others = peers.mapNotNull { it.values[def.key] }
            val avg = if (others.isEmpty()) null else others.average()
            Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(def.name, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text(AnalysisText.value(v, def.unit), fontWeight = FontWeight.Bold, fontSize = 14.sp, color = tint(v, avg, def))
                Text(avg?.let { AnalysisText.value(it, def.unit) } ?: "–", fontSize = 12.sp, color = Palette.secondary,
                    textAlign = TextAlign.End, modifier = Modifier.width(64.dp))
            }
        }
    }
}

private fun tint(v: Double, avg: Double?, def: MetricDef): Color {
    if (avg == null || abs(avg) < 0.0001) return Color.Unspecified
    val diff = (v - avg) / abs(avg)
    if (abs(diff) < 0.1) return Color.Unspecified
    return if ((diff > 0) == def.higherIsBetter) Palette.win else Palette.loss
}

// ---------- advanced stats (progression) ----------

@Composable
fun AdvancedStatsScreen(nav: NavController, accountID: Long) {
    var progress by remember { mutableStateOf<StatsProgress?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var group by rememberSaveable { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        error = null
        try {
            progress = Api.progress(accountID)
        } catch (e: Exception) {
            error = e.userMessage()
        }
    }
    LaunchedEffect(accountID) { load() }

    Column(Modifier.fillMaxSize()) {
        ScreenTop("Advanced stats", nav)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val p = progress
            when {
                p != null && p.matches.isEmpty() -> Column(
                    Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Filled.ShowChart, null, Modifier.size(40.dp), tint = Palette.secondary)
                    Text("No analysed matches yet", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    Text("Open a match, go to the Analysis tab and tap Analyze. Every analysed match adds a point to these charts.",
                        fontSize = 14.sp, color = Palette.secondary, textAlign = TextAlign.Center)
                }
                p != null -> {
                    Overview(p)
                    Recurring(p)
                    Segmented(AnalysisText.groups.map { AnalysisText.group(it) }, group) { group = it }
                    for (def in p.defs.filter { it.group == AnalysisText.groups[group] }) {
                        MetricProgressCard(def, p.matches, p.benchmarks[def.key])
                    }
                    AnalysedMatches(p.matches) { nav.navigate(Routes.match(it)) }
                }
                error != null -> ErrorBanner(error!!) { scope.launch { load() } }
                else -> Box(Modifier.fillMaxWidth().padding(top = 60.dp), Alignment.Center) { CircularProgressIndicator() }
            }
        }
    }
}

@Composable
private fun Overview(p: StatsProgress) {
    val laneWins = p.matches.mapNotNull { it.values["lane_win"] }
    val wins = p.matches.count { it.won == true }
    TileGrid(listOf(
        Triple("Analysed", "${p.matches.size}", Color.Unspecified),
        Triple("Win rate", Format.percent(wins, p.matches.size), Color.Unspecified),
        Triple("Lane win rate",
            if (laneWins.isEmpty()) "–" else String.format(Locale.US, "%.0f%%", 100 * laneWins.average()), Color.Unspecified),
    ))
}

private fun pct(v: Double) = String.format(Locale.US, "%.0f%%", v * 100)

@Composable
private fun Recurring(p: StatsProgress) {
    val issues = p.recurring.take(6)
    if (issues.isEmpty()) return
    Card(padding = 16.dp) {
        Text("Recurring mistakes", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Text("How often each mistake happened in your last ${minOf(5, p.matches.size)} analysed games, and before.",
            fontSize = 12.sp, color = Palette.secondary)
        Spacer(Modifier.height(8.dp))
        for (issue in issues) {
            Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SeverityBadge(issue.severity)
                    Spacer(Modifier.width(8.dp))
                    Text(issue.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Trend(issue)
                }
                var text = "In ${issue.matches} of ${p.matches.size} games (${issue.count} times). Recent: ${pct(issue.recentShare)}"
                if (issue.earlierN > 0) text += ", before: ${pct(issue.earlierShare)}"
                Text(text, fontSize = 12.sp, color = Palette.secondary)
                if (issue.tip.isNotEmpty()) Text(issue.tip, fontSize = 12.sp)
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
        }
    }
}

@Composable
private fun Trend(issue: RecurringIssue) {
    if (issue.earlierN < 3) return
    val d = issue.recentShare - issue.earlierShare
    when {
        d <= -0.15 -> Text("Improving ↘", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Palette.win)
        d >= 0.15 -> Text("More often ↗", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Palette.loss)
    }
}

/**
 * One metric over the analysed matches: each game as a point (green won, red lost), a rolling average of
 * 5 games, and a dashed line for same-rank players in the same role.
 */
@Composable
private fun MetricProgressCard(def: MetricDef, matches: List<ProgressEntry>, benchmark: Double?) {
    val points = matches.mapIndexedNotNull { i, m ->
        m.values[def.key]?.let { Triple(i, AnalysisText.chartValue(it, def.unit), m.won) }
    }
    val raw = matches.mapNotNull { it.values[def.key] }
    Card(padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(def.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
            raw.lastOrNull()?.let { Text(AnalysisText.value(it, def.unit), fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        }
        Text(def.description, fontSize = 11.sp, color = Palette.secondary)
        Spacer(Modifier.height(8.dp))
        if (points.isEmpty()) {
            Text(if (def.needsFacts) "Needs a fully analysed match." else "No data yet.", fontSize = 12.sp, color = Palette.secondary)
            return@Card
        }
        val bench = benchmark?.let { AnalysisText.chartValue(it, def.unit) }
        val values = points.map { it.second } + listOfNotNull(bench)
        var lo = values.min()
        var hi = values.max()
        if (hi - lo < 1e-6) { lo -= 1; hi += 1 }
        val pad = (hi - lo) * 0.1
        lo -= pad; hi += pad
        val n = max(1, matches.size - 1)
        // Rolling average of the last 5 points.
        val avg = if (points.size < 3) emptyList() else points.indices.map { k ->
            val w = points.subList(max(0, k - 4), k + 1)
            points[k].first to w.map { it.second }.average()
        }
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val w = size.width
            val h = size.height
            fun px(i: Int) = if (matches.size == 1) w / 2 else w * i / n
            fun py(v: Double) = (h * (1 - (v - lo) / (hi - lo))).toFloat()
            val grid = Color.White.copy(alpha = 0.08f)
            for (k in 0..3) drawLine(grid, Offset(0f, h * k / 3), Offset(w, h * k / 3))
            if (bench != null) drawLine(Color.Gray.copy(alpha = 0.8f), Offset(0f, py(bench)), Offset(w, py(bench)),
                strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
            if (avg.size >= 2) {
                val path = Path()
                avg.forEachIndexed { k, (i, v) -> if (k == 0) path.moveTo(px(i), py(v)) else path.lineTo(px(i), py(v)) }
                drawPath(path, Palette.trend, style = Stroke(width = 2.dp.toPx()))
            }
            for ((i, v, won) in points) {
                drawCircle(if (won == false) Palette.loss else Palette.win, radius = 3.dp.toPx(), center = Offset(px(i), py(v)))
            }
        }
        ChartLegend(hasAverage = avg.size >= 2, hasBenchmark = bench != null)
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Your avg ${AnalysisText.value(raw.average(), def.unit)}", fontSize = 11.sp, color = Palette.secondary)
            benchmark?.let { Text("Same rank ${AnalysisText.value(it, def.unit)}", fontSize = 11.sp, color = Palette.secondary) }
            Spacer(Modifier.weight(1f))
            Text(if (def.higherIsBetter) "Higher is better" else "Lower is better", fontSize = 11.sp, color = Palette.secondary)
        }
    }
}

/** Explains the marks of a MetricProgressCard chart. */
@Composable
private fun ChartLegend(hasAverage: Boolean, hasBenchmark: Boolean) {
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).background(Palette.win, CircleShape))
        Spacer(Modifier.width(2.dp))
        Box(Modifier.size(6.dp).background(Palette.loss, CircleShape))
        Text(" one game (won / lost)", fontSize = 10.sp, color = Palette.secondary)
        if (hasAverage) {
            Spacer(Modifier.width(10.dp))
            Box(Modifier.width(12.dp).height(2.dp).background(Palette.trend))
            Text(" average of last 5", fontSize = 10.sp, color = Palette.secondary)
        }
        if (hasBenchmark) {
            Spacer(Modifier.width(10.dp))
            Box(Modifier.width(12.dp).height(1.dp).background(Color.Gray))
            Text(" same rank", fontSize = 10.sp, color = Palette.secondary)
        }
    }
}

@Composable
private fun AnalysedMatches(matches: List<ProgressEntry>, open: (Long) -> Unit) {
    Card(padding = 16.dp) {
        Text("Analysed matches", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Spacer(Modifier.height(6.dp))
        for (m in matches.reversed()) {
            Row(Modifier.fillMaxWidth().clickable { open(m.matchId) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                HeroPortrait(m.heroId, 26.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(GameData.heroName(m.heroId), fontSize = 14.sp)
                    var sub = "${AnalysisText.laneRole(m.laneRole)} · Pos ${m.position}"
                    m.startTime?.let { sub += " · " + DateText.relative(it) }
                    Text(sub, fontSize = 12.sp, color = Palette.secondary)
                }
                val sev = m.severities.orEmpty()
                for (s in listOf("blunder", "mistake", "good")) {
                    val c = sev[s] ?: 0
                    if (c > 0) Text("$c${Severity.glyph(s)} ", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Severity.color(s))
                }
                Spacer(Modifier.width(4.dp))
                WinLossBadge(m.won)
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
        }
    }
}

/** Link card on the profile. */
@Composable
fun AdvancedStatsLink(onClick: () -> Unit) {
    Card(Modifier.clickable(onClick = onClick), padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.ShowChart, null, Modifier.size(28.dp), tint = Palette.accent)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Advanced stats", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text("Progress and recurring mistakes from analysed matches", fontSize = 12.sp, color = Palette.secondary)
            }
            Text("›", fontSize = 22.sp, color = Palette.secondary)
        }
    }
}
