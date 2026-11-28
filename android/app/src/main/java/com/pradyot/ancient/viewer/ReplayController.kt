package com.pradyot.ancient.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pradyot.ancient.core.Playback
import com.pradyot.ancient.core.ReplayEvent
import com.pradyot.ancient.core.ReplayTimeline
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Playback state shared by the map canvas and the Compose overlay.
 * The frame loop advances [time] every frame; [clock] is the observable copy for the UI,
 * updated ~10x a second so the overlay doesn't recompose at 60 fps.
 */
class ReplayController(timeline: ReplayTimeline) {
    val playback = Playback(timeline)
    val timeline: ReplayTimeline get() = playback.timeline

    /** Current replay time (game clock). Written every frame. */
    var time: Double
        private set
    var clock by mutableDoubleStateOf(0.0)
        private set
    var isPlaying by mutableStateOf(false)
    var speed by mutableDoubleStateOf(4.0)
    /** Index into timeline.players of the selected hero. */
    var selected by mutableStateOf<Int?>(null)
    /** When true the camera follows the selected hero. */
    var following by mutableStateOf(false)
    var showCreeps by mutableStateOf(true)
    var showWards by mutableStateOf(true)
    var showSpells by mutableStateOf(true)

    /** Multi-kill and kill-streak announcements to show now. The overlay removes each one when it is done. */
    val banners = mutableStateListOf<Banner>()
    private var nextBannerID = 0L

    class Banner(val id: Long, val event: ReplayEvent)

    /** Set when the UI wants the camera to jump somewhere (world coordinates). */
    var pendingCameraTarget: Pair<Double, Double>? = null
    private var lastPublish = Double.NEGATIVE_INFINITY
    private val indexBySlot: Map<Int, Int> = timeline.players.withIndex().associate { (i, p) -> p.slot to i }

    companion object {
        val speeds = listOf(0.5, 1.0, 2.0, 4.0, 8.0, 16.0, 32.0)
        fun speedLabel(s: Double) = if (s < 1) "${s}×" else "${s.toInt()}×"
    }

    init {
        // Start at the horn if the replay includes pre-game.
        time = max(timeline.start, min(0.0, timeline.end))
        clock = time
    }

    /** Called by the frame loop. */
    fun advance(dt: Double) {
        if (!isPlaying) return
        val prev = time
        time = min(time + dt * speed, playback.end)
        // Announce streaks that playback just passed (not ones skipped over by a seek).
        if (time - prev in 0.0..30.0) {
            for (e in playback.events(prev, time)) {
                if (e.type != "multikill" && e.type != "streak") continue
                banners.add(Banner(nextBannerID++, e))
                while (banners.size > 3) banners.removeAt(0)
            }
        }
        if (time >= playback.end) isPlaying = false
        publishIfNeeded()
    }

    private fun publishIfNeeded(force: Boolean = false) {
        if (force || abs(time - lastPublish) >= 0.1 * max(speed, 1.0) || !isPlaying) {
            lastPublish = time
            if (clock != time) clock = time
        }
    }

    fun seek(t: Double) {
        banners.clear()
        time = playback.clamp(t)
        publishIfNeeded(force = true)
    }

    fun togglePlay() {
        if (time >= playback.end) seek(playback.start)
        isPlaying = !isPlaying
    }

    fun skip(seconds: Double) = seek(time + seconds)

    fun select(index: Int?) {
        if (selected == index) {
            following = !following
        } else {
            selected = index
            following = index != null
        }
        if (index != null) {
            val h = playback.hero(index, time)
            pendingCameraTarget = h.x to h.y
        }
    }

    fun jump(event: ReplayEvent) {
        seek(event.t - 3)
        val x = event.x ?: 0
        val y = event.y ?: 0
        if (x != 0 || y != 0) {
            following = false
            pendingCameraTarget = x.toDouble() to y.toDouble()
        }
    }

    fun playerIndex(slot: Int): Int? = indexBySlot[slot]
}
