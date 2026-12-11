package com.pradyot.ancient.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.SubcomposeAsyncImage
import com.pradyot.ancient.core.Format
import com.pradyot.ancient.data.GameData
import com.pradyot.ancient.data.ItemInfo
import java.text.DateFormat
import java.util.Date

object Palette {
    val accent = Color(0xFFE65433)
    val radiant = Color(0xFF66CC73)
    val dire = Color(0xFFEB5240)
    val win = radiant
    val loss = dire
    val gold = Color(0xFFF2C74D)
    /** Trend lines on charts: must not look like the win/loss colours. */
    val trend = Color(0xFF59A6FF)
    val card = Color.White.copy(alpha = 0.06f)
    val background = Color(0xFF0D0D12)
    val secondary = Color(0xFF9A9AA3)

    fun team(radiant: Boolean) = if (radiant) this.radiant else dire
}

@Composable
fun AncientTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.accent,
            onPrimary = Color.White,
            secondary = Palette.accent,
            background = Palette.background,
            surface = Palette.background,
            surfaceContainer = Color(0xFF17171D),
            surfaceVariant = Color(0xFF22222A),
            onSurfaceVariant = Palette.secondary,
        ),
        content = content,
    )
}

/** A screen with a top bar. Tabs pass nav = null (no back arrow). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenTop(title: String, nav: NavController?, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            if (nav != null) IconButton(onClick = { nav.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
            }
        },
        actions = { actions() },
        // The Scaffold around the screens already pads for the status bar.
        windowInsets = WindowInsets(0, 0, 0, 0),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Palette.background),
    )
}

@Composable
fun Card(modifier: Modifier = Modifier, padding: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.card).padding(padding),
        content = content,
    )
}

/** An image from a URL, cached by Coil. Shows a placeholder while loading or on failure. */
@Composable
fun RemoteImage(url: String?, modifier: Modifier, contentScale: ContentScale = ContentScale.Crop) {
    SubcomposeAsyncImage(
        model = url,
        contentDescription = null,
        contentScale = contentScale,
        modifier = modifier,
        loading = { Box(Modifier.background(Color.White.copy(alpha = 0.08f))) },
        error = { Box(Modifier.background(Color.White.copy(alpha = 0.08f))) },
    )
}

@Composable
fun HeroPortrait(heroID: Int, height: Dp = 32.dp, modifier: Modifier = Modifier) {
    RemoteImage(
        GameData.heroImageURL(heroID),
        modifier.width(height * 16 / 9).height(height).clip(RoundedCornerShape(4.dp)),
    )
}

@Composable
fun ItemIcon(itemID: Int? = null, name: String? = null, size: Dp = 26.dp, shape: Shape = RoundedCornerShape(3.dp)) {
    val info: ItemInfo? = when {
        !name.isNullOrEmpty() -> GameData.item(name)
        itemID != null -> GameData.item(itemID)
        else -> null
    }
    val m = Modifier.width(size * 1.36f).height(size).clip(shape)
    if (info != null) RemoteImage(GameData.itemImageURL(info), m)
    else Box(m.background(Color.White.copy(alpha = 0.05f)))
}

@Composable
fun KDAText(kills: Int, deaths: Int, assists: Int, fontSize: androidx.compose.ui.unit.TextUnit = 14.sp) {
    Row {
        Text("$kills", color = Palette.win, fontSize = fontSize)
        Text("/", color = Palette.secondary, fontSize = fontSize)
        Text("$deaths", color = Palette.loss, fontSize = fontSize)
        Text("/", color = Palette.secondary, fontSize = fontSize)
        Text("$assists", fontSize = fontSize)
    }
}

@Composable
fun WinLossBadge(won: Boolean?) {
    val c = when (won) { null -> Color.Gray; true -> Palette.win; false -> Palette.loss }
    Box(
        Modifier.size(22.dp).clip(RoundedCornerShape(5.dp)).background(c.copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(when (won) { null -> "–"; true -> "W"; false -> "L" }, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun StatTile(title: String, value: String, modifier: Modifier = Modifier, tint: Color = Color.Unspecified) {
    Column(modifier.clip(RoundedCornerShape(10.dp)).background(Palette.card).padding(12.dp)) {
        Text(title, fontSize = 12.sp, color = Palette.secondary)
        Spacer(Modifier.height(4.dp))
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = tint)
    }
}

/** Equal-width tiles, three per row. */
@Composable
fun TileGrid(tiles: List<Triple<String, String, Color>>) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (row in tiles.chunked(3)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((t, v, c) in row) StatTile(t, v, Modifier.weight(1f), c)
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun ErrorBanner(message: String, retry: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Filled.Warning, null, tint = Color(0xFFFF9F0A))
        Text(message, textAlign = TextAlign.Center, fontSize = 15.sp)
        if (retry != null) OutlinedButton(onClick = retry) { Text("Try again") }
    }
}

@Composable
fun SectionTitle(s: String) {
    Text(s, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.padding(top = 4.dp))
}

@Composable
fun Dot(color: Color, size: Dp = 8.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color))
}

/** Segmented control. */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.08f)).padding(2.dp),
    ) {
        options.forEachIndexed { i, s ->
            val on = i == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                    .background(if (on) Color.White.copy(alpha = 0.18f) else Color.Transparent)
                    .clickableNoRipple { onSelect(i) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(s, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
            }
        }
    }
}

fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.clickable(interactionSource = null, indication = null, onClick = onClick)

object DateText {
    fun relative(epochSeconds: Long): String =
        DateUtils.getRelativeTimeSpanString(epochSeconds * 1000, System.currentTimeMillis(),
            DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

    fun medium(epochSeconds: Long): String =
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(epochSeconds * 1000))
}

fun Int.duration(): String = Format.clock(this.toDouble())

val ListPadding = PaddingValues(16.dp)
