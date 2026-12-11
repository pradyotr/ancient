package com.pradyot.ancient.viewer

import android.app.Activity
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.SpeakerNotesOff
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocationSearching
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import com.pradyot.ancient.core.Format
import com.pradyot.ancient.core.ReplayEvent
import com.pradyot.ancient.core.ReplayTimeline
import com.pradyot.ancient.data.AppSettings
import com.pradyot.ancient.data.GameData
import com.pradyot.ancient.data.ReplayStore
import com.pradyot.ancient.ui.ErrorBanner
import com.pradyot.ancient.ui.HeroPortrait
import com.pradyot.ancient.ui.ItemIcon
import com.pradyot.ancient.ui.KDAText
import com.pradyot.ancient.ui.Palette

private val glass = Color(0xB81C1C22)

/** Loads a saved timeline and shows the viewer. */
@Composable
fun ReplayViewerScreen(matchID: Long, startAt: Double? = null, close: () -> Unit) {
    var controller by remember { mutableStateOf<ReplayController?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloads by remember { mutableIntStateOf(0) }

    // Full screen while the viewer is open.
    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.context as? Activity)?.window
        val ctl = window?.let { WindowCompat.getInsetsController(it, view) }
        ctl?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { ctl?.show(WindowInsetsCompat.Type.systemBars()) }
    }

    LaunchedEffect(matchID, reloads) {
        try {
            val c = ReplayController(ReplayStore.load(matchID))
            // Open a few seconds before a moment picked in the analysis.
            if (startAt != null && reloads == 0) c.seek(startAt - 5)
            controller = c
        } catch (e: Throwable) {
            error = "Couldn't open this replay: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        val c = controller
        when {
            // A new controller (after an update) needs a new canvas.
            c != null -> key(c) { ReplayViewer(c, close) { reloads++ } }
            error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                ErrorBanner(error!!)
                TextButton(onClick = close) { Text("Close") }
            }
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(10.dp))
                Text("Loading replay…", color = Color.White)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReplayViewer(controller: ReplayController, close: () -> Unit, reload: () -> Unit) {
    var showScoreboard by remember { mutableStateOf(false) }
    val clips = remember { ClipRecorder() }
    DisposableEffect(clips) { onDispose { clips.cancel() } }
    LaunchedEffect(Unit) { GameData.loadAbilityNames() }
    Box(Modifier.fillMaxSize()) {
        MapCanvas(controller, Modifier.fillMaxSize())
        StreakBanners(controller, Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 64.dp))
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TopBar(controller, clips, close) { showScoreboard = true }
            if (controller.timeline.version < ReplayTimeline.CURRENT_VERSION) {
                UpdateBanner(controller, reload, Modifier.align(Alignment.CenterHorizontally))
            }
            Row(verticalAlignment = Alignment.Top) {
                HeroColumn(controller, 2)
                Spacer(Modifier.weight(1f))
                KillFeed(controller)
                Spacer(Modifier.width(6.dp))
                HeroColumn(controller, 3)
            }
            Spacer(Modifier.weight(1f))
            ChatPanel(controller)
            controller.selected?.let { sel ->
                HeroCard(controller, sel, Modifier.widthIn(max = 460.dp).align(Alignment.CenterHorizontally))
            }
            Controls(controller)
        }
    }
    if (showScoreboard) {
        ModalBottomSheet(onDismissRequest = { showScoreboard = false }) { LiveScoreboard(controller) }
    }
    clips.clip?.let { file -> ClipDialog(file) { clips.clipClosed() } }
    clips.error?.let { msg -> ClipErrorDialog(msg) { clips.error = null } }
}

/** e.g. "Ancient 7891234567 at 23m05s". */
private fun clipFileName(controller: ReplayController): String {
    val t = controller.clock.toInt().coerceAtLeast(0)
    return "Ancient %d at %dm%02ds".format(controller.timeline.matchId, t / 60, t % 60)
}

@Composable
private fun RoundButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(38.dp).clip(CircleShape).background(glass).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun TopBar(controller: ReplayController, clips: ClipRecorder, close: () -> Unit, scoreboard: () -> Unit) {
    val t = controller.clock
    val r = controller.playback.totals(2, t)
    val d = controller.playback.totals(3, t)
    val lead = r.netWorth - d.netWorth
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RoundButton(close) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(glass).padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("${r.kills}", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Palette.radiant)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(Format.clock(t), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                Text(
                    if (lead == 0) "even" else "${if (lead > 0) "Radiant" else "Dire"} +${Format.compact(kotlin.math.abs(lead))}",
                    fontSize = 11.sp,
                    color = if (lead > 0) Palette.radiant else if (lead < 0) Palette.dire else Palette.secondary,
                )
            }
            Text("${d.kills}", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Palette.dire)
        }
        Spacer(Modifier.weight(1f))
        ClipButton(clips) { clipFileName(controller) }
        Spacer(Modifier.width(8.dp))
        ChatToggle(controller)
        Spacer(Modifier.width(8.dp))
        Box {
            RoundButton({ menu = true }) { Icon(Icons.Filled.Tune, "Options", tint = Color.White) }
            DropdownMenu(menu, { menu = false }) {
                Toggle("Creeps & neutrals", controller.showCreeps) { controller.showCreeps = it }
                Toggle("Wards", controller.showWards) { controller.showWards = it }
                Toggle("Spells & buffs", controller.showSpells) { controller.showSpells = it }
                Toggle("Hero bars", !AppSettings.heroBarsHidden) { AppSettings.updateHeroBarsHidden(!it) }
                Toggle("Chat", !AppSettings.chatHidden) { AppSettings.updateChatHidden(!it) }
                DropdownMenuItem(text = { Text("Scoreboard") }, onClick = { menu = false; scoreboard() })
            }
        }
    }
}

@Composable
private fun Toggle(label: String, on: Boolean, set: (Boolean) -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { Checkbox(on, null) },
        onClick = { set(!on) },
    )
}

@Composable
private fun HeroColumn(controller: ReplayController, team: Int) {
    val color = if (team == 2) Palette.radiant else Palette.dire
    if (AppSettings.heroBarsHidden) {
        // Collapsed: a small tab that brings the bars back.
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(glass).clickable { AppSettings.updateHeroBarsHidden(false) }
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(color))
            Icon(Icons.Filled.KeyboardArrowDown, "Show heroes", Modifier.size(14.dp), tint = Color.White)
        }
        return
    }
    val t = controller.clock
    val grey = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) }
    Column(
        Modifier.width(47.dp).clip(RoundedCornerShape(8.dp)).background(glass)
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(8.dp)).padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        controller.timeline.players.forEachIndexed { i, p ->
            if (p.team != team) return@forEachIndexed
            val h = controller.playback.hero(i, t)
            Box(
                Modifier.clip(RoundedCornerShape(4.dp))
                    .border(1.5.dp, if (controller.selected == i) Color.White else Color.Transparent, RoundedCornerShape(4.dp))
                    .clickable { controller.select(i) },
                contentAlignment = Alignment.BottomStart,
            ) {
                AsyncImage(
                    GameData.heroImageURL(p.heroId), null,
                    Modifier.width(39.dp).height(22.dp).alpha(if (h.alive) 1f else 0.5f),
                    colorFilter = if (h.alive) null else grey,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                )
                Box(Modifier.width(39.dp).height(3.dp).background(Color.Black.copy(alpha = 0.6f)))
                Box(Modifier.width(39.dp * h.hpFraction.toFloat()).height(3.dp).background(color))
            }
        }
        Icon(
            Icons.Filled.KeyboardArrowUp, "Hide heroes",
            Modifier.fillMaxWidth().height(14.dp).clickable { AppSettings.updateHeroBarsHidden(true) },
            tint = Color.White.copy(alpha = 0.8f),
        )
    }
}

/** Shown for timelines saved before spells were added. */
@Composable
private fun UpdateBanner(controller: ReplayController, reload: () -> Unit, modifier: Modifier) {
    val id = controller.timeline.matchId
    val status = ReplayStore.progress[id]
    Row(
        modifier.clip(RoundedCornerShape(50)).background(glass).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.AutoAwesome, null, Modifier.size(16.dp), tint = Palette.gold)
        when {
            status != null && (status.state == "failed" || status.state == "expired") ->
                Text(status.message ?: "Couldn't update this replay", fontSize = 12.sp, color = Color.White, maxLines = 2)
            ReplayStore.isDownloading(id) -> {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Text(if (status?.state == "downloading") "Parsing replay ${(status.progress * 100).toInt()}%" else "Updating…",
                    fontSize = 12.sp, color = Color.White)
            }
            else -> {
                Text(
                    if (controller.timeline.version < 2) "Saved before spells were added"
                    else "Update to get spells, chat and kill streaks", fontSize = 12.sp, color = Color.White,
                )
                Button(onClick = { ReplayStore.redownload(id) { reload() } },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(28.dp)) { Text("Update", fontSize = 12.sp) }
            }
        }
    }
}

@Composable
private fun KillFeed(controller: ReplayController) {
    // Kills and streaks are shown on the map at the heroes; the feed keeps objectives.
    val events = controller.playback.recentEvents(controller.clock, 12.0, 40)
        .filter { it.type in setOf("building", "roshan", "tormentor", "buyback") }.take(4)
    Column(Modifier.widthIn(max = 220.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        for (e in events) EventLine(controller, e)
    }
}

@Composable
private fun EventLine(controller: ReplayController, e: ReplayEvent) {
    Row(
        Modifier.clip(RoundedCornerShape(6.dp)).background(glass).clickable { controller.jump(e) }
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        @Composable
        fun hero(slot: Int, fallback: String?) {
            val i = controller.playerIndex(slot)
            if (i != null) HeroPortrait(controller.timeline.players[i].heroId, 16.dp)
            else Text(unitName(fallback ?: ""), fontSize = 11.sp, color = Palette.secondary)
        }
        when (e.type) {
            "kill" -> {
                hero(e.killer, e.name)
                Icon(Icons.Filled.Close, null, Modifier.size(11.dp), tint = Palette.loss)
                hero(e.victim, null)
            }
            "building" -> {
                hero(e.killer, "creeps")
                Icon(Icons.Filled.AccountBalance, null, Modifier.size(11.dp), tint = Palette.gold)
                Text(buildingName(e.name ?: ""), fontSize = 11.sp, color = Color.White)
            }
            "roshan" -> { hero(e.killer, null); Text("killed Roshan", fontSize = 11.sp, color = Color(0xFFBF5AF2)) }
            "tormentor" -> { hero(e.killer, null); Text("killed a Tormentor", fontSize = 11.sp, color = Color(0xFF64D2FF)) }
            "buyback" -> { hero(e.killer, null); Text("bought back", fontSize = 11.sp, color = Palette.gold) }
            else -> Text(e.type, fontSize = 11.sp, color = Color.White)
        }
    }
}

private fun unitName(raw: String): String = when {
    "tower" in raw -> "Tower"
    "creep" in raw -> "Creeps"
    "neutral" in raw -> "Neutral"
    "roshan" in raw -> "Roshan"
    "fountain" in raw -> "Fountain"
    raw.isEmpty() -> "?"
    else -> "Creeps"
}

/** "npc_dota_goodguys_tower2_mid" -> "Radiant T2 mid". */
fun buildingName(raw: String): String {
    val side = if ("goodguys" in raw) "Radiant" else if ("badguys" in raw) "Dire" else ""
    val lane = when { raw.endsWith("_top") -> "top"; raw.endsWith("_mid") -> "mid"; raw.endsWith("_bot") -> "bot"; else -> "" }
    val idx = raw.indexOf("tower")
    val what = when {
        idx >= 0 -> "T" + raw.substring(idx + 5).take(1)
        "melee_rax" in raw -> "melee rax"
        "range_rax" in raw -> "ranged rax"
        "fort" in raw -> "Ancient"
        else -> "building"
    }
    return listOf(side, what, lane).filter { it.isNotEmpty() }.joinToString(" ")
}

@Composable
private fun Controls(controller: ReplayController) {
    var speedMenu by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(glass).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Scrubber(controller)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { controller.skip(-30.0) }) { Icon(Icons.Filled.Replay30, "Back 30 s", tint = Color.White) }
            IconButton(onClick = { controller.togglePlay() }) {
                Icon(if (controller.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    if (controller.isPlaying) "Pause" else "Play", Modifier.size(32.dp), tint = Color.White)
            }
            IconButton(onClick = { controller.skip(30.0) }) { Icon(Icons.Filled.Forward30, "Forward 30 s", tint = Color.White) }
            Spacer(Modifier.weight(1f))
            Text(Format.clock(controller.clock), color = Color.White, fontSize = 15.sp)
            Spacer(Modifier.width(12.dp))
            Box {
                Text(
                    ReplayController.speedLabel(controller.speed),
                    Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.15f))
                        .clickable { speedMenu = true }.padding(horizontal = 12.dp, vertical = 5.dp),
                    color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                )
                DropdownMenu(speedMenu, { speedMenu = false }) {
                    for (s in ReplayController.speeds) {
                        DropdownMenuItem(text = { Text(ReplayController.speedLabel(s)) },
                            onClick = { controller.speed = s; speedMenu = false })
                    }
                }
            }
        }
    }
}

/** Slider with kill and objective markers. */
@Composable
private fun Scrubber(controller: ReplayController) {
    val pb = controller.playback
    val span = maxOf(pb.end - pb.start, 1.0)
    val markers = remember(controller) {
        controller.timeline.events.filter { it.type in setOf("kill", "building", "roshan", "tormentor") }.map { e ->
            val color = when (e.type) {
                "roshan" -> Color(0xFFBF5AF2)
                "tormentor" -> Color(0xFF64D2FF)
                "building" -> Palette.gold
                // Kills: coloured by the team that got the kill.
                else -> controller.playerIndex(e.victim)?.let { if (controller.timeline.players[it].isRadiant) Palette.dire else Palette.radiant } ?: Color.White
            }
            Triple(e.t, color, e.type == "kill")
        }
    }
    val clock = controller.clock
    Canvas(
        Modifier.fillMaxWidth().height(26.dp).pointerInput(controller) {
            awaitEachGesture {
                val down = awaitFirstDown()
                fun seekTo(x: Float) = controller.seek(pb.start + (x.coerceIn(0f, size.width.toFloat()) / size.width) * span)
                seekTo(down.position.x)
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull() ?: break
                    if (!ch.pressed) break
                    seekTo(ch.position.x)
                    ch.consume()
                }
            }
        },
    ) {
        val w = size.width
        val mid = size.height / 2
        val dp = density
        drawLine(Color.White.copy(alpha = 0.2f), Offset(0f, mid), Offset(w, mid), strokeWidth = 4 * dp)
        val x = (w * (clock - pb.start) / span).toFloat()
        drawLine(Palette.accent, Offset(0f, mid), Offset(x, mid), strokeWidth = 4 * dp)
        for ((t, color, kill) in markers) {
            val mx = (w * (t - pb.start) / span).toFloat()
            val h = (if (kill) 8 else 12) * dp
            drawLine(color, Offset(mx, mid - h / 2), Offset(mx, mid + h / 2), strokeWidth = 2 * dp)
        }
        drawCircle(Color.White, 7 * dp, Offset(x, mid))
    }
}

/** Details for the selected hero at the current time. */
@Composable
private fun HeroCard(controller: ReplayController, index: Int, modifier: Modifier) {
    val p = controller.timeline.players[index]
    val t = controller.clock
    val h = controller.playback.hero(index, t)
    val items = controller.playback.items(index, t)
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(glass).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HeroPortrait(p.heroId, 26.dp)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(GameData.hero(p.heroId)?.localizedName ?: p.heroName, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = Color.White)
                Text(p.name, fontSize = 11.sp, color = Palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(onClick = { controller.following = !controller.following },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.height(32.dp)) {
                Icon(if (controller.following) Icons.Filled.GpsFixed else Icons.Filled.LocationSearching, null, Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (controller.following) "Following" else "Follow", fontSize = 12.sp)
            }
            IconButton(onClick = { controller.selected = null; controller.following = false }) {
                Icon(Icons.Filled.Cancel, "Deselect", tint = Palette.secondary)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Stat("Lvl", "${h.level}")
            Stat("K/D/A", "${h.kills}/${h.deaths}/${h.assists}")
            Stat("LH/DN", "${h.lastHits}/${h.denies}")
            Stat("Net worth", Format.compact(h.netWorth))
            Stat("Gold", Format.compact(h.gold))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            for (k in 0 until 6) ItemIcon(name = items.getOrElse(k) { "" }, size = 20.dp)
            Spacer(Modifier.width(6.dp))
            for (k in 6 until 9) Box(Modifier.alpha(0.7f)) { ItemIcon(name = items.getOrElse(k) { "" }, size = 15.dp) }
            Spacer(Modifier.width(6.dp))
            ItemIcon(name = items.getOrElse(10) { "" }, size = 20.dp, shape = CircleShape)
        }
        AbilityRow(controller.playback.abilities(index, t), controller.timeline.version)
        if (!h.alive) Text("Dead", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Palette.loss)
    }
}

private val stolenColor = Color(0xFFBF5AF2)

/** The hero's spells with their levels. Tap one for its name. Stolen spells (Rubick) have a purple frame. */
@Composable
private fun AbilityRow(abilities: List<com.pradyot.ancient.core.AbilitySlot>, version: Int) {
    var picked by remember { mutableStateOf<String?>(null) }
    if (abilities.isEmpty()) {
        if (version < 3) Text("Update this replay to see spells and levels", fontSize = 11.sp, color = Palette.secondary)
        return
    }
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        for (a in abilities) {
            val learned = a.level > 0
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(32.dp).clip(RoundedCornerShape(5.dp))
                        .border(
                            if (a.stolen) 2.dp else 1.dp,
                            if (a.stolen) stolenColor else Color.White.copy(alpha = 0.25f),
                            RoundedCornerShape(5.dp),
                        )
                        .clickable { picked = if (picked == a.name) null else a.name },
                ) {
                    AsyncImage(
                        ImageCache.spellURL(a.name), GameData.abilityName(a.name),
                        Modifier.fillMaxSize().alpha(if (learned) 1f else 0.35f),
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    )
                    if (learned) {
                        Text(
                            "${a.level}",
                            Modifier.align(Alignment.BottomEnd).clip(RoundedCornerShape(topStart = 4.dp))
                                .background(Color.Black.copy(alpha = 0.75f)).padding(horizontal = 3.dp),
                            fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Palette.gold,
                        )
                    }
                }
                // Level pips under the icon.
                Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    repeat(minOf(maxOf(a.level, 1), 6)) { k ->
                        Box(
                            Modifier.size(width = 4.dp, height = 2.dp)
                                .background(if (k < a.level) Palette.gold else Color.White.copy(alpha = 0.2f))
                        )
                    }
                }
            }
        }
    }
    val a = picked?.let { name -> abilities.firstOrNull { it.name == name } }
    if (a != null) {
        Text(
            buildString {
                append(GameData.abilityName(a.name))
                append(if (a.level > 0) " · level ${a.level}" else " · not learned")
                if (a.stolen) append(" · stolen")
            },
            fontSize = 11.sp, color = if (a.stolen) stolenColor else Color.White,
        )
    }
}

@Composable
private fun ChatToggle(controller: ReplayController) {
    val hidden = AppSettings.chatHidden
    // A dot when new chat arrived in the last 10 game seconds while the panel is hidden.
    val last = controller.playback.chat(controller.clock, 1).lastOrNull()
    val unread = hidden && last != null && controller.clock - last.t < 10
    Box {
        RoundButton({ AppSettings.updateChatHidden(!hidden) }) {
            Icon(
                if (hidden) Icons.Filled.SpeakerNotesOff else Icons.Filled.Chat,
                if (hidden) "Show chat" else "Hide chat", tint = Color.White,
            )
        }
        if (unread) Box(Modifier.align(Alignment.TopEnd).size(9.dp).clip(CircleShape).background(Palette.accent))
    }
}

/** The last chat lines at the current time, like the in-game chat box. Hidden with the chat button. */
@Composable
private fun ChatPanel(controller: ReplayController) {
    if (AppSettings.chatHidden) return
    val t = controller.clock
    val lines = controller.playback.chat(t, 6)
    Column(
        Modifier.widthIn(max = 380.dp).clip(RoundedCornerShape(10.dp)).background(glass)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (lines.isEmpty()) {
            Text(
                when {
                    controller.timeline.version < 3 -> "Update this replay to see chat"
                    controller.timeline.chat.isEmpty() -> "No chat in this game"
                    else -> "No chat yet"
                },
                fontSize = 11.sp, color = Palette.secondary,
            )
        }
        for (line in lines) {
            val i = controller.playerIndex(line.slot)
            val p = i?.let { controller.timeline.players[it] }
            val teamColor = if (p?.isRadiant == true) Palette.radiant else Palette.dire
            // Lines older than 30 seconds fade like in the game.
            val old = t - line.t > 30
            Row(Modifier.alpha(if (old) 0.55f else 1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (line.channel == "team") "[Team]" else "[All]",
                    fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    color = if (line.channel == "team") teamColor else Color.White.copy(alpha = 0.8f),
                )
                Spacer(Modifier.width(4.dp))
                if (p != null) {
                    HeroPortrait(p.heroId, 14.dp)
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = teamColor, fontWeight = FontWeight.SemiBold)) { append(p?.name ?: "?") }
                        withStyle(SpanStyle(color = Color.White)) { append(": " + line.text) }
                    },
                    fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Big announcer-style banners for multi-kills and kill streaks. Each one pops in, holds and fades. */
@Composable
private fun StreakBanners(controller: ReplayController, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (b in controller.banners) key(b.id) { StreakBanner(controller, b) }
    }
}

@Composable
private fun StreakBanner(controller: ReplayController, b: ReplayController.Banner) {
    val e = b.event
    val name = com.pradyot.ancient.core.Streaks.name(e) ?: return
    val tier = com.pradyot.ancient.core.Streaks.tier(e)
    val color = streakColor(tier)
    val scale = remember { Animatable(2.2f) }
    val alpha = remember { Animatable(0f) }
    val glow = rememberInfiniteTransition(label = "glow")
    val pulse by glow.animateFloat(0.6f, 1f, infiniteRepeatable(tween(350), RepeatMode.Reverse), label = "pulse")
    LaunchedEffect(b.id) {
        launch { alpha.animateTo(1f, tween(150)) }
        scale.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 500f))
        delay(1600L + tier * 250L)
        alpha.animateTo(0f, tween(450))
        controller.banners.remove(b)
    }
    val p = controller.playerIndex(e.killer)?.let { controller.timeline.players[it] }
    Row(
        Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value; this.alpha = alpha.value }
            .clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.55f))
            .border(2.dp, color.copy(alpha = pulse), RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (p != null) {
            HeroPortrait(p.heroId, 26.dp)
            Spacer(Modifier.width(10.dp))
        }
        Text(
            name.uppercase(),
            fontSize = (20 + tier * 3).sp, fontWeight = FontWeight.Black, color = color,
            style = androidx.compose.ui.text.TextStyle(shadow = Shadow(color.copy(alpha = pulse), Offset.Zero, 18f + tier * 4)),
        )
    }
}


@Composable
private fun Stat(title: String, value: String) {
    Column {
        Text(title, fontSize = 9.sp, color = Palette.secondary)
        Text(value, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

/** Full scoreboard at the current replay time. */
@Composable
private fun LiveScoreboard(controller: ReplayController) {
    val t = controller.clock
    LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        item { Text("At ${Format.clock(t)}", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.padding(bottom = 8.dp)) }
        for (team in listOf(2, 3)) {
            item {
                Text(if (team == 2) "Radiant" else "Dire", color = if (team == 2) Palette.radiant else Palette.dire,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
            }
            items(controller.timeline.players.withIndex().filter { it.value.team == team }) { (i, p) ->
                val h = controller.playback.hero(i, t)
                Row(
                    Modifier.fillMaxWidth().clickable { controller.select(i) }.padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HeroPortrait(p.heroId, 24.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Lvl ${h.level}", fontSize = 11.sp, color = Palette.secondary)
                    }
                    KDAText(h.kills, h.deaths, h.assists, 12.sp)
                    Text("${h.lastHits}/${h.denies}", Modifier.width(54.dp), fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    Text(Format.compact(h.netWorth), Modifier.width(44.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        color = Palette.gold, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
