package com.pradyot.ancient.viewer

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.pradyot.ancient.core.CastKind
import com.pradyot.ancient.core.MapGeometry
import com.pradyot.ancient.core.UnitKind
import com.pradyot.ancient.core.UnitSample
import com.pradyot.ancient.data.GameData
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The camera. [cx]/[cy] are the world point at the screen centre; [scale] is world units per pixel.
 * Markers are drawn in dp, so they keep the same size on screen at any zoom.
 */
private class Camera {
    var cx = 0.0
    var cy = 0.0
    var scale = 40.0
    var fitScale = 40.0
    var minScale = 1.0
    var width = 0f
    var height = 0f
    var didFit = false
    /** Target of an animated move (double tap), or null. */
    var anim: Triple<Double, Double, Double>? = null

    fun sx(x: Double) = (width / 2 + (x - cx) / scale).toFloat()
    fun sy(y: Double) = (height / 2 - (y - cy) / scale).toFloat()
    fun worldX(px: Float) = cx + (px - width / 2) * scale
    fun worldY(py: Float) = cy - (py - height / 2) * scale

    fun clamp(g: MapGeometry) {
        val halfW = width * scale / 2
        val halfH = height * scale / 2
        val minX = g.minX + min(halfW, g.width / 2)
        val maxX = g.maxX - min(halfW, g.width / 2)
        val minY = g.minY + min(halfH, g.height / 2)
        val maxY = g.maxY - min(halfH, g.height / 2)
        cx = if (minX <= maxX) cx.coerceIn(minX, maxX) else g.centerX
        cy = if (minY <= maxY) cy.coerceIn(minY, maxY) else g.centerY
    }
}

private val radiantCreep = Color(0xFF73D973)
private val direCreep = Color(0xFFF26659)
private val radiantRing = Color(0xFF66E673)
private val direRing = Color(0xFFF2594D)
private val radiantHp = Color(0xFF4DD94D)
private val direHp = Color(0xFFEB3833)
private val manaColor = Color(0xFF4D80FF)
private val spellRadiant = Color(0xFF66E673)
private val spellDire = Color(0xFFF25247)
private val barrierColor = Color(0xFF73D9FF)
private val immuneColor = Color(0xFFFFCC40)
private val saveColor = Color(0xFFFFA6F2)

private fun unitStyle(u: UnitSample): Pair<Float, Color> = when (u.kind) {
    UnitKind.LANE -> 6f to if (u.team == 2) radiantCreep else direCreep
    UnitKind.SIEGE -> 8f to if (u.team == 2) radiantCreep else direCreep
    UnitKind.NEUTRAL -> 6f to Color(0xE6D9D9D9)
    UnitKind.COURIER -> 9f to if (u.team == 2) Color.Green else Color(0xFFFF9500)
    UnitKind.ROSHAN -> 16f to Color(0xFFBF73FF)
    UnitKind.TORMENTOR -> 14f to Color(0xFF4DCCFF)
    UnitKind.ILLUSION -> 11f to (if (u.team == 2) radiantCreep else direCreep).copy(alpha = 0.6f)
    UnitKind.SUMMON -> 7f to if (u.team == 2) Color.Cyan else Color.Magenta
    UnitKind.RUNE -> 9f to Color(0xFFFFD94D)
}

@Composable
fun MapCanvas(controller: ReplayController, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val geo = MapGeometry.current
    val cam = remember { Camera().apply { cx = geo.centerX; cy = geo.centerY; minScale = 1.2 / density } }
    val map: ImageBitmap? = remember {
        runCatching { context.assets.open("dota_map.jpg").use { BitmapFactory.decodeStream(it).asImageBitmap() } }.getOrNull()
    }
    val measurer = rememberTextMeasurer(cacheSize = 64)
    var frame by remember { mutableLongStateOf(0L) }
    val portraitURLs = remember { controller.timeline.players.map { GameData.heroImageURL(it.heroId) } }

    // The frame loop: advance time and redraw.
    LaunchedEffect(controller) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0.0 else min((now - last) / 1e9, 0.1)
                last = now
                controller.advance(dt)
                frame = now
            }
        }
    }

    Canvas(
        modifier
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    cam.anim = null
                    if (pan != Offset.Zero && controller.following) controller.following = false
                    val bx = cam.worldX(centroid.x)
                    val by = cam.worldY(centroid.y)
                    cam.scale = (cam.scale / zoom).coerceIn(cam.minScale, cam.fitScale * 1.3)
                    // Keep the point under the fingers where it was.
                    cam.cx += bx - cam.worldX(centroid.x)
                    cam.cy += by - cam.worldY(centroid.y)
                    cam.cx -= pan.x * cam.scale
                    cam.cy += pan.y * cam.scale
                    cam.clamp(geo)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { p ->
                        val target = if (cam.scale > cam.fitScale * 0.6) max(cam.fitScale / 4, cam.minScale) else cam.fitScale
                        cam.anim = if (target == cam.fitScale) Triple(geo.centerX, geo.centerY, target)
                        else Triple(cam.worldX(p.x), cam.worldY(p.y), target)
                    },
                    onTap = { p ->
                        val t = controller.time
                        val radius = 28 * density
                        var best: Int? = null
                        var bestD = Float.MAX_VALUE
                        for (i in controller.timeline.players.indices) {
                            val h = controller.playback.hero(i, t)
                            if (!h.alive) continue
                            val d = hypot(cam.sx(h.x) - p.x, cam.sy(h.y) - p.y)
                            if (d < radius && d < bestD) { best = i; bestD = d }
                        }
                        best?.let { controller.select(it) }
                    },
                )
            },
    ) {
        @Suppress("UNUSED_EXPRESSION") frame // read so the canvas redraws every frame
        drawReplay(controller, cam, geo, map, measurer, portraitURLs, density, context)
    }
}

private fun DrawScope.drawReplay(
    controller: ReplayController, cam: Camera, geo: MapGeometry, map: ImageBitmap?,
    measurer: TextMeasurer, portraitURLs: List<String?>, d: Float, context: android.content.Context,
) {
    // Fit and resize.
    if (size.width > 10 && size.height > 10) {
        cam.width = size.width
        cam.height = size.height
        cam.fitScale = max(geo.width / size.width, geo.height / size.height)
        if (!cam.didFit) {
            cam.didFit = true
            cam.scale = cam.fitScale
        } else {
            cam.scale = min(cam.scale, cam.fitScale * 1.3)
        }
    }
    val pb = controller.playback
    val t = controller.time
    val players = controller.timeline.players

    // Camera: jump requests, follow mode, double-tap animation.
    val target = controller.pendingCameraTarget
    if (target != null) {
        controller.pendingCameraTarget = null
        cam.anim = null
        if (cam.scale > cam.fitScale * 0.5) cam.scale = max(cam.fitScale / 3, cam.minScale)
        cam.cx = target.first
        cam.cy = target.second
    } else if (controller.following) {
        val sel = controller.selected
        if (sel != null && sel < players.size) {
            val h = pb.hero(sel, t)
            if (h.alive) {
                cam.cx += (h.x - cam.cx) * 0.2
                cam.cy += (h.y - cam.cy) * 0.2
            }
        }
    }
    cam.anim?.let { (ax, ay, s) ->
        cam.cx += (ax - cam.cx) * 0.25
        cam.cy += (ay - cam.cy) * 0.25
        cam.scale += (s - cam.scale) * 0.25
        if (kotlin.math.abs(s - cam.scale) < s * 0.01) { cam.scale = s; cam.anim = null }
    }
    cam.clamp(geo)

    drawRect(Color(0xFF0D0D12))
    // Map image over its world bounds.
    if (map != null) {
        val left = cam.sx(geo.minX)
        val top = cam.sy(geo.maxY)
        val right = cam.sx(geo.maxX)
        val bottom = cam.sy(geo.minY)
        drawImage(
            map, srcOffset = IntOffset.Zero, srcSize = IntSize(map.width, map.height),
            dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
            dstSize = IntSize((right - left).roundToInt(), (bottom - top).roundToInt()),
        )
    }

    // Wards with their vision radius (real world size).
    if (controller.showWards) {
        for (w in pb.wards(t)) {
            val c = Offset(cam.sx(w.x.toDouble()), cam.sy(w.y.toDouble()))
            val observer = w.type == "observer"
            val r = ((if (observer) 1600.0 else 1000.0) / cam.scale).toFloat()
            drawCircle(if (w.team == 2) Color.Green else Color.Red, r, c, alpha = 0.18f)
            drawCircle(if (observer) Color(0xFFFFD933) else Color(0xFF4D99FF), 4.5f * d, c)
        }
    }

    // Buildings.
    controller.timeline.buildings.forEachIndexed { i, b ->
        val alive = pb.isBuildingAlive(i, t)
        val sz = when (b.type) { "fort" -> 20f; "fountain" -> 14f; "barracks" -> 9f; "outpost" -> 10f; else -> 12f } * d
        val c = Offset(cam.sx(b.x.toDouble()), cam.sy(b.y.toDouble()))
        val teamColor = if (b.team == 2) Color(0xFF59D966) else Color(0xFFF2594D)
        val color = when {
            !alive -> Color(0xFF666666)
            b.type == "outpost" -> Color(0xFFCCCCCC)
            else -> teamColor
        }
        drawRoundRect(color, Offset(c.x - sz / 2, c.y - sz / 2), Size(sz, sz), CornerRadius(sz * 0.2f), alpha = if (alive) 1f else 0.25f)
        if (alive && b.type != "fountain" && b.type != "outpost" && b.maxHp > 0) {
            val f = (pb.buildingHP(i, t).toFloat() / b.maxHp).coerceIn(0f, 1f)
            drawRect(Color.Green, Offset(c.x - 7 * d, c.y + sz / 2 + 2 * d), Size(14 * d * f, 2.5f * d))
        }
    }

    // Creeps, neutrals, couriers, Roshan, illusions, runes.
    val units = pb.units(t)
    for (u in units) {
        if (!controller.showCreeps && u.kind != UnitKind.ROSHAN && u.kind != UnitKind.TORMENTOR &&
            u.kind != UnitKind.COURIER && u.kind != UnitKind.RUNE) continue
        val (s, color) = unitStyle(u)
        drawCircle(color, s * d / 2, Offset(cam.sx(u.x), cam.sy(u.y)))
    }

    // Hero positions this frame.
    val heroes = players.indices.map { pb.hero(it, t) }
    fun heroPos(slot: Int): Offset? {
        val i = controller.playerIndex(slot) ?: return null
        val h = heroes[i]
        return if (h.alive) Offset(cam.sx(h.x), cam.sy(h.y)) else null
    }
    fun teamOf(slot: Int) = controller.playerIndex(slot)?.let { players[it].team } ?: 0

    // Spell casts stay up for a few game seconds, longer at high speed so they can be seen.
    val life = min(max(2.0, controller.speed * 0.75), 8.0)
    val casts = if (controller.showSpells) pb.casts(t, life) else emptyList()
    data class Icon(val at: Offset, val name: String, val color: Color, val alpha: Float, val sizeDp: Float)
    val icons = ArrayList<Icon>()
    val lines = ArrayList<Triple<Offset, Offset, Pair<Color, Float>>>()
    val popups = HashMap<Int, Int>()
    for (c in casts) {
        val age = max(0.0, t - c.t)
        val p = min(1.0, age / max(life, 0.1))
        val fade = (1 - p * p * p).toFloat()
        val color = if (teamOf(c.caster) == 2) spellRadiant else spellDire
        val point = Offset(cam.sx(c.x.toDouble()), cam.sy(c.y.toDouble()))
        val casterPos = heroPos(c.caster) ?: point
        fun popup() {
            val k = popups.getOrDefault(c.caster, 0)
            popups[c.caster] = k + 1
            val rise = (min(age, 0.6) / 0.6 * 6).toFloat()
            icons.add(Icon(Offset(casterPos.x + k * 24 * d, casterPos.y - (38 + rise) * d), c.name, color, fade, 20f))
        }
        fun area(center: Offset) {
            val r = (c.radius / cam.scale).toFloat()
            drawCircle(color, r, center, alpha = 0.22f * 0.85f * fade)
            drawCircle(color, r, center, alpha = 0.85f * fade, style = Stroke(max(1.5f * d, r * 0.04f)))
        }
        when (c.kind) {
            CastKind.UNIT -> {
                val tgt = if (c.target >= 0) heroPos(c.target) ?: point else point
                if (c.target == c.caster) popup() else {
                    lines.add(Triple(casterPos, tgt, color to 0.8f * fade))
                    icons.add(Icon(Offset(tgt.x + 12 * d, tgt.y - 12 * d), c.name, color, fade, 22f))
                }
            }
            CastKind.POINT -> {
                lines.add(Triple(casterPos, point, color to 0.45f * fade))
                if (c.radius > 0) area(point)
                icons.add(Icon(point, c.name, color, fade, 22f))
            }
            CastKind.VECTOR -> {
                val end = Offset(cam.sx(c.x2.toDouble()), cam.sy(c.y2.toDouble()))
                lines.add(Triple(point, end, color to 0.5f * fade))
                val f = min(1.0, age / max(life * 0.7, 0.1)).toFloat()
                icons.add(Icon(point + (end - point) * f, c.name, color, fade, 22f))
            }
            CastKind.NO_TARGET -> if (c.radius > 0) { area(point); icons.add(Icon(point, c.name, color, fade, 22f)) } else popup()
        }
    }

    // Heroes (selected one on top).
    val order = players.indices.sortedBy { if (it == controller.selected) 1 else 0 }
    for (i in order) {
        val h = heroes[i]
        if (!h.alive) continue
        val p = players[i]
        val c = Offset(cam.sx(h.x), cam.sy(h.y))
        val radiant = p.isRadiant
        drawCircle(Color(0xFF1A1A1A), 14 * d, c)
        val portrait = ImageCache.get(context, portraitURLs[i])
        if (portrait != null) {
            val r = 13 * d
            val path = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }
            clipPath(path) {
                // Portraits are 16:9; fill the circle with the centre of the face.
                val hgt = 2 * r * 1.15f
                val w = hgt * portrait.width / max(portrait.height, 1)
                drawImage(
                    portrait, srcOffset = IntOffset.Zero, srcSize = IntSize(portrait.width, portrait.height),
                    dstOffset = IntOffset((c.x - w / 2).roundToInt(), (c.y - hgt / 2 - r / 16).roundToInt()),
                    dstSize = IntSize(w.roundToInt(), hgt.roundToInt()),
                )
            }
        }
        drawCircle(if (radiant) radiantRing else direRing, 14 * d, c, style = Stroke(2.5f * d))
        if (controller.selected == i) drawCircle(Color.White, 19 * d, c, style = Stroke(2 * d))

        // Buffs: a coloured ring and up to three icons down the left side.
        if (controller.showSpells) {
            val buffs = pb.buffs(p.slot, t)
            if (buffs.isNotEmpty()) {
                val ring = when {
                    buffs.any { it.kind == "immune" } -> immuneColor
                    buffs.any { it.kind == "barrier" } -> barrierColor
                    else -> saveColor
                }
                drawCircle(ring.copy(alpha = 0.35f), 17 * d, c, style = Stroke(6 * d))
                drawCircle(ring, 17 * d, c, style = Stroke(3 * d))
                buffs.map { it.icon }.distinct().take(3).forEachIndexed { k, name ->
                    val ic = Offset(c.x - 23 * d, c.y - (8 - 13 * k) * d)
                    drawIcon(context, name, ic, 12 * d, null, ring)
                }
            }
        }

        // HP and mana bars above, level below right.
        val barLeft = c.x - 15 * d
        drawRect(Color.Black.copy(alpha = 0.7f), Offset(barLeft, c.y - 22.75f * d), Size(30 * d, 7.5f * d))
        drawRect(if (radiant) radiantHp else direHp, Offset(barLeft, c.y - 22 * d), Size(30 * d * h.hpFraction.toFloat(), 4 * d))
        drawRect(manaColor, Offset(barLeft, c.y - 17.5f * d), Size(30 * d * h.manaFraction.toFloat(), 2 * d))
        val lvl: TextLayoutResult = measurer.measure("${h.level}", TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White))
        drawText(lvl, topLeft = Offset(c.x + 13 * d - lvl.size.width / 2, c.y + 12 * d - lvl.size.height / 2))
    }

    // Lines and icons above the heroes.
    for ((a, b, ca) in lines) {
        if ((b - a).getDistance() > 1) drawLine(ca.first, a, b, strokeWidth = 2 * d, alpha = ca.second)
    }
    for (ic in icons) drawIcon(context, ic.name, ic.at, ic.sizeDp * d, ic.color, null, ic.alpha)

    // Kills and streaks, drawn at the heroes. They last a few game seconds, longer at high speed.
    val effectLife = min(max(3.0, controller.speed * 0.75), 8.0)
    for (e in pb.recentEvents(t, effectLife, 30)) {
        val age = t - e.t
        val p = (age / effectLife).toFloat().coerceIn(0f, 1f)
        val fade = 1 - p * p
        when (e.type) {
            "kill" -> {
                val vi = controller.playerIndex(e.victim) ?: continue
                val at = if ((e.x ?: 0) != 0 || (e.y ?: 0) != 0) Offset(cam.sx((e.x ?: 0).toDouble()), cam.sy((e.y ?: 0).toDouble()))
                else Offset(cam.sx(heroes[vi].x), cam.sy(heroes[vi].y))
                val ki = controller.playerIndex(e.killer)
                val color = when {
                    ki != null -> if (players[ki].isRadiant) radiantRing else direRing
                    else -> if (players[vi].isRadiant) direRing else radiantRing
                }
                // Two shock rings that spread out from the victim.
                for (k in 0..1) {
                    val q = ((age / 1.2) - k * 0.25).toFloat()
                    if (q in 0f..1f) drawCircle(color, (14 + 46 * q) * d, at, alpha = (1 - q) * 0.9f, style = Stroke((4 - 2 * q) * d))
                }
                drawCircle(Color.Black, 15 * d, at, alpha = 0.45f * fade)
                drawCircle(color, 15 * d, at, alpha = 0.35f * fade)
                // Slash from the killer, early on.
                val kpos = ki?.let { heroes[it] }?.takeIf { it.alive }?.let { Offset(cam.sx(it.x), cam.sy(it.y)) }
                if (kpos != null && age < effectLife * 0.5) {
                    drawLine(color, kpos, at, strokeWidth = 3 * d, alpha = (1 - (age / (effectLife * 0.5)).toFloat()) * 0.9f)
                }
                val skull = measurer.measure("💀", TextStyle(fontSize = 18.sp))
                drawText(skull, topLeft = Offset(at.x - skull.size.width / 2, at.y - skull.size.height / 2), alpha = fade)
                // Killer and victim portraits above the spot.
                val rise = min(age, 0.5).toFloat() / 0.5f * 6 * d
                val y = at.y - 34 * d - rise
                if (ki != null) {
                    drawPortrait(context, portraitURLs[ki], Offset(at.x - 17 * d, y), 11 * d, false, color, fade)
                    val sw = measurer.measure("⚔", TextStyle(fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Bold))
                    drawText(sw, topLeft = Offset(at.x - sw.size.width / 2, y - sw.size.height / 2), alpha = fade)
                    drawPortrait(context, portraitURLs[vi], Offset(at.x + 17 * d, y), 11 * d, true, Color.Gray, fade)
                } else {
                    drawPortrait(context, portraitURLs[vi], Offset(at.x, y), 11 * d, true, Color.Gray, fade)
                }
            }
            "multikill", "streak" -> {
                val ki = controller.playerIndex(e.killer) ?: continue
                val h = heroes[ki]
                val c = if (h.alive) Offset(cam.sx(h.x), cam.sy(h.y)) else Offset(cam.sx((e.x ?: 0).toDouble()), cam.sy((e.y ?: 0).toDouble()))
                val color = streakColor(com.pradyot.ancient.core.Streaks.tier(e))
                // A pulsing aura around the hero.
                val pulse = (kotlin.math.sin(age * 8) * 0.5 + 0.5).toFloat()
                drawCircle(color, (22 + 6 * pulse) * d, c, alpha = 0.25f * fade)
                drawCircle(color, (22 + 6 * pulse) * d, c, alpha = 0.9f * fade, style = Stroke(2.5f * d))
                drawCircle(color, (30 + 10 * p) * d, c, alpha = 0.5f * fade * (1 - p), style = Stroke(1.5f * d))
                val name = com.pradyot.ancient.core.Streaks.name(e) ?: continue
                // Multi-kills above streaks when both happen together.
                val lift = if (e.type == "multikill") 58f else 44f
                val label = measurer.measure(name.uppercase(), TextStyle(fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = color,
                    shadow = androidx.compose.ui.graphics.Shadow(Color.Black, Offset(0f, 1f), 4f)))
                drawText(label, topLeft = Offset(c.x - label.size.width / 2, c.y - lift * d - label.size.height / 2), alpha = fade)
            }
        }
    }
}

/** Colour for a streak tier (0 smallest .. 5 rampage / beyond godlike). */
fun streakColor(tier: Int): Color = when (tier) {
    0 -> Color(0xFF7CE07C)
    1 -> Color(0xFF5AC8FA)
    2 -> Color(0xFFBF5AF2)
    3 -> Color(0xFFFF9F0A)
    4 -> Color(0xFFFF453A)
    else -> Color(0xFFFFD60A)
}

private val greyFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(
    androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0f) })

/** A hero portrait cropped to a circle with a coloured ring. */
private fun DrawScope.drawPortrait(
    context: android.content.Context, url: String?, c: Offset, r: Float, grey: Boolean, ring: Color, alpha: Float,
) {
    drawCircle(Color(0xFF1A1A1A), r, c, alpha = alpha)
    val img = ImageCache.get(context, url)
    if (img != null) {
        clipPath(Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }) {
            val hgt = 2 * r * 1.15f
            val w = hgt * img.width / max(img.height, 1)
            drawImage(
                img, srcOffset = IntOffset.Zero, srcSize = IntSize(img.width, img.height),
                dstOffset = IntOffset((c.x - w / 2).roundToInt(), (c.y - hgt / 2).roundToInt()),
                dstSize = IntSize(w.roundToInt(), hgt.roundToInt()),
                alpha = alpha, colorFilter = if (grey) greyFilter else null,
            )
        }
    }
    drawCircle(ring, r, c, alpha = alpha, style = Stroke(r * 0.18f))
}

/** An ability or item icon. With [frame], it gets a team-coloured border; [fallback] colours it until loaded. */
private fun DrawScope.drawIcon(
    context: android.content.Context, name: String, center: Offset, side: Float,
    frame: Color?, fallback: Color?, alpha: Float = 1f,
) {
    val tl = Offset(center.x - side / 2, center.y - side / 2)
    if (frame != null) drawRoundRect(frame, tl, Size(side, side), CornerRadius(side * 0.2f), alpha = alpha)
    val inner = if (frame != null) side * 19 / 22 else side
    val itl = Offset(center.x - inner / 2, center.y - inner / 2)
    val img = ImageCache.get(context, ImageCache.spellURL(name))
    if (img == null) {
        drawRoundRect(fallback ?: Color(0xFF262626), itl, Size(inner, inner), CornerRadius(inner * 0.15f), alpha = alpha)
        return
    }
    // Crop to a square (item icons are wider than tall).
    val s = min(img.width, img.height)
    drawImage(
        img, srcOffset = IntOffset((img.width - s) / 2, (img.height - s) / 2), srcSize = IntSize(s, s),
        dstOffset = IntOffset(itl.x.roundToInt(), itl.y.roundToInt()), dstSize = IntSize(inner.roundToInt(), inner.roundToInt()),
        alpha = alpha,
    )
}
