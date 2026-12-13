package com.fitbittrack.pulse.ui.run

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.view.Surface
import com.fitbittrack.pulse.run.GeoPoint
import com.fitbittrack.pulse.run.RunEntity
import com.fitbittrack.pulse.run.RunFormat
import com.fitbittrack.pulse.run.RunKind
import com.fitbittrack.pulse.run.RunSummary
import com.fitbittrack.pulse.ui.model.Units
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val REPLAY_W = 1080
internal const val REPLAY_H = 1920
internal const val REPLAY_DURATION_MS = 8_000L
private const val REPLAY_FPS = 30
private const val REPLAY_TOTAL_FRAMES = 240 // 8 seconds @ 30 fps

/**
 * Draws one frame of the 1080 x 1920 Route Replay Reel at [progress] in `0f..1f`.
 * Used identically for both the live Compose preview and MP4 video encoding.
 */
internal fun drawRouteReplayFrame(
    canvas: Canvas,
    data: ShareCardData,
    progress: Float,
    look: ShareLook,
) {
    val p = if (look == ShareLook.Night) NightPalette else DayPalette
    val s = ShareCanvas(canvas, REPLAY_W, REPLAY_H, p)
    val t = progress.coerceIn(0f, 1f)
    val frame = ReplayFrameState.at(data, t)
    val moveP = frame.moveProgress
    val pad = 56f
    val cw = REPLAY_W - pad * 2f

    canvas.drawRect(0f, 0f, REPLAY_W.toFloat(), REPLAY_H.toFloat(), s.fillPaint(p.ground))

    // Header
    drawReplayHeader(s, p, data, pad, cw, 64f, frame.showCelebration)

    // Hero visual card (9:16 animated GPS route or indoor telemetry)
    val visY = 248f
    val visH = 768f
    s.card(pad, visY, cw, visH, r = 36f)
    if (data.hasRoute) {
        drawAnimatedRouteCard(s, p, data, frame, pad, visY, cw, visH, t, moveP)
    } else {
        drawAnimatedIndoorCard(s, p, data, frame, pad, visY, cw, visH, moveP)
    }

    // Live Ticking Hero Odometer Card
    val odoY = 1036f
    val odoH = 210f
    s.card(pad, odoY, cw, odoH, r = 32f)
    val unitPaint = s.makePaint(p.activeLabel, 38f, 700)
    val unitW = unitPaint.measureText(frame.heroUnit)
    val valW = s.text(frame.heroValue, pad + 36f, odoY + 122f, 104f, p.ink, weight = 800, maxWidth = cw - 92f - unitW)
    canvas.drawText(frame.heroUnit, pad + 36f + valW + 14f, odoY + 122f, unitPaint)
    val subText = if (data.totalMeters != null) {
        "Moving ${frame.movingTime}  ·  Pace ${frame.currentPace}/${data.unitLabel}"
    } else {
        "Moving ${frame.movingTime}  ·  ${frame.currentSteps} steps"
    }
    s.text(subText, pad + 36f, odoY + 168f, 25f, p.muted, weight = 500, maxWidth = cw - 72f)

    // Progress scrub bar inside odometer card
    val barY = odoY + 186f
    val barW = cw - 72f
    canvas.drawRoundRect(RectF(pad + 36f, barY, pad + 36f + barW, barY + 6f), 3f, 3f, s.fillPaint(p.track))
    val fillBarW = (barW * moveP).coerceAtLeast(10f)
    canvas.drawRoundRect(RectF(pad + 36f, barY, pad + 36f + fillBarW, barY + 6f), 3f, 3f, s.fillPaint(p.active))

    // 2 x 2 Live Telemetry Tiles
    val tiles = listOf(
        ShareStat("CURRENT PACE", frame.currentPace, if (frame.currentPace == RunFormat.NONE) "" else "/${data.unitLabel}", "Avg ${data.avgPace}", ShareAccent.Active),
        ShareStat("HEART RATE", frame.currentBpm, if (frame.currentBpm == RunFormat.NONE) "" else "bpm", data.stats.getOrNull(4)?.sub, ShareAccent.Heart),
        ShareStat("CALORIES", frame.currentCalories, if (frame.currentCalories == RunFormat.NONE) "" else "kcal", "${frame.currentSteps} steps", ShareAccent.Energy),
        ShareStat("CADENCE", frame.currentCadence, if (frame.currentCadence == RunFormat.NONE) "" else "spm", data.fast1kText?.let { "Best 1k $it" } ?: "+${frame.currentClimb} m climb", ShareAccent.Move),
    )
    val gap = 18f
    val tileW = (cw - gap) / 2f
    val tileH = 148f
    tiles.forEachIndexed { i, stat ->
        val tx = pad + (i % 2) * (tileW + gap)
        val ty = 1266f + (i / 2) * (tileH + gap)
        s.card(tx, ty, tileW, tileH, r = 26f)
        canvas.drawRoundRect(RectF(tx + 16f, ty + 24f, tx + 23f, ty + tileH - 24f), 3.5f, 3.5f, s.fillPaint(p.accentFill(stat.accent)))
        val cx = tx + 38f
        val contentW = tileW - 54f
        s.text(stat.label, cx, ty + 42f, 20f, p.muted, weight = 600, maxWidth = contentW)
        val uW = if (stat.unit.isNotEmpty()) s.makePaint(p.muted, 22f, 600).measureText(stat.unit) + 8f else 0f
        val vw = s.text(stat.value, cx, ty + 96f, 48f, p.ink, weight = 700, maxWidth = contentW - uW)
        if (stat.unit.isNotEmpty()) {
            s.text(stat.unit, cx + vw + 8f, ty + 96f, 22f, p.muted, weight = 600, maxWidth = uW)
        }
        stat.sub?.let { s.text(it, cx, ty + 130f, 20f, p.accentText(stat.accent), weight = 500, maxWidth = contentW) }
    }

    // Bottom Strip: Live Accumulating Heart Zones (or Splits / Highlights)
    val stripY = 1602f
    val stripH = 200f
    s.card(pad, stripY, cw, stripH, r = 28f)
    when {
        data.zones.isNotEmpty() -> drawAccumulatingZones(s, p, data, pad, stripY, cw, moveP)
        data.splits.isNotEmpty() -> drawAnimatedSplitsStrip(s, p, data, pad, stripY, cw, stripH, moveP)
        else -> {
            s.text("SESSION TELEMETRY", pad + 28f, stripY + 46f, 21f, p.muted, weight = 600, maxWidth = cw - 56f)
            s.text(data.note ?: data.heroSub, pad + 28f, stripY + 108f, 28f, p.ink, weight = 600, maxWidth = cw - 56f)
            s.text("Climb +${frame.currentClimb} m  ·  ${frame.currentSteps} steps", pad + 28f, stripY + 154f, 23f, p.bodyLabel, weight = 500, maxWidth = cw - 56f)
        }
    }

    s.drawFooter(data, 1864f)
}

private fun drawReplayHeader(
    s: ShareCanvas,
    p: SharePalette,
    data: ShareCardData,
    pad: Float,
    cw: Float,
    topY: Float,
    showCelebration: Boolean,
) {
    var px = pad
    val kindTint = p.kindColor(data.kind)
    px += s.pill(data.kindLabel, px, topY, 42f, kindTint.withAlpha(0.16f), kindTint, textSize = 22f) + 12f
    px += s.pill("REPLAY", px, topY, 42f, p.cardHigh, p.muted, textSize = 22f) + 12f
    if (showCelebration) {
        data.badges.firstOrNull()?.let { badge ->
            val avail = pad + cw - px
            if (avail > 150f) {
                s.pill(badge, px, topY, 42f, p.goodContainer, p.good, textSize = 21f, maxWidth = avail)
            }
        }
    } else {
        data.feeling?.let { feel ->
            val avail = pad + cw - px
            if (avail > 120f) {
                s.pill(feel.uppercase(), px, topY, 42f, p.cardHigh, p.ink, textSize = 22f, maxWidth = avail)
            }
        }
    }
    s.text(data.title, pad, topY + 106f, 52f, p.ink, weight = 700, maxWidth = cw)
    s.text(data.dateLine, pad, topY + 148f, 28f, p.muted, weight = 500, maxWidth = cw)
}

private fun drawAnimatedRouteCard(
    s: ShareCanvas,
    p: SharePalette,
    data: ShareCardData,
    frame: ReplayFrameState,
    x: Float,
    y: Float,
    rw: Float,
    rh: Float,
    t: Float,
    moveP: Float,
) {
    val canvas = s.canvas
    val gridPaint = s.strokePaint(p.border.withAlpha(0.6f), 1.5f, dash = floatArrayOf(6f, 10f), round = false)
    for (i in 1..4) {
        val gy = y + rh * i / 5f
        canvas.drawLine(x + 28f, gy, x + rw - 28f, gy, gridPaint)
    }
    for (i in 1..4) {
        val gx = x + rw * i / 5f
        canvas.drawLine(gx, y + 28f, gx, y + rh - 28f, gridPaint)
    }

    val hasElev = data.elevationProfile.size >= 6
    val bottomReserve = if (hasElev) 142f else 56f
    val rx = x + 56f
    val ry = y + 84f
    val routeW = rw - 112f
    val routeH = rh - 84f - bottomReserve

    val projected = projectRoute(data.route, rx, ry, routeW, routeH)
    if (projected.isNotEmpty()) {
        val ghostPaint = s.strokePaint(p.border.withAlpha(0.9f), 10f)
        for (part in projected) {
            val gp = Path()
            part.forEachIndexed { i, pt -> if (i == 0) gp.moveTo(pt.first, pt.second) else gp.lineTo(pt.first, pt.second) }
            canvas.drawPath(gp, ghostPaint)
        }

        // Trace active route by cumulative path length
        val traced = sliceRouteByProgress(projected, moveP)
        if (traced.segments.isNotEmpty()) {
            val glowPaint = s.strokePaint(p.body.withAlpha(0.24f), 28f)
            val shader = LinearGradient(rx, ry, rx + routeW, ry + routeH, intArrayOf(p.body, p.active), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
            val activePaint = s.strokePaint(p.body, 14f).apply { this.shader = shader }
            for (seg in traced.segments) {
                if (seg.size < 2) continue
                val ap = Path()
                seg.forEachIndexed { i, pt -> if (i == 0) ap.moveTo(pt.first, pt.second) else gpLine(ap, pt) }
                canvas.drawPath(ap, glowPaint)
                canvas.drawPath(ap, activePaint)
            }
        }

        // Milestone pins along the route
        frame.unlockedMilestones.forEach { m ->
            val pos = pointAtRouteProgress(projected, m.progressAt)
            if (pos != null) {
                val mx = pos.first
                val my = pos.second
                canvas.drawCircle(mx, my, 12f, s.fillPaint(if (m.isFastest) p.active else p.card))
                canvas.drawCircle(mx, my, 12f, s.strokePaint(if (m.isFastest) p.ink else p.body, 3f))
                if (m.isFastest) {
                    val tag = "${m.label} · ${m.pace}"
                    val tagW = s.makePaint(p.ink, 18f, 700).measureText(tag) + 36f
                    val px = (mx - tagW / 2f).coerceIn(x + 24f, x + rw - 24f - tagW)
                    val py = (my - 54f).coerceAtLeast(y + 72f)
                    s.pill(tag, px, py, 34f, p.active, 0xFF0B1018.toInt(), textSize = 18f, maxWidth = rw - 48f)
                }
            }
        }

        // Start marker + Pulsing runner beacon
        val startPt = projected.first().first()
        canvas.drawCircle(startPt.first, startPt.second, 11f, s.fillPaint(p.card))
        canvas.drawCircle(startPt.first, startPt.second, 11f, s.strokePaint(p.body, 4f))

        traced.head?.let { (bx, by) ->
            val pulseR = 24f + sin(t * PI * 12.0).toFloat() * 5f
            canvas.drawCircle(bx, by, pulseR, s.fillPaint(p.active.withAlpha(0.28f)))
            canvas.drawCircle(bx, by, 14f, s.fillPaint(p.ink))
            canvas.drawCircle(bx, by, 8f, s.fillPaint(p.active))
        }
    }

    if (hasElev) {
        drawAnimatedElevation(s, p, data.elevationProfile, x + 32f, y + rh - 110f, rw - 64f, 82f, moveP)
        s.text("Elevation  +${frame.currentClimb} m", x + 34f, y + rh - 118f, 22f, p.bodyLabel, weight = 600, maxWidth = 340f)
    }

    s.pill("LIVE TRACE", x + 28f, y + 26f, 36f, p.cardHigh, p.muted, textSize = 19f)
    val rightTag = if (frame.currentBpm != RunFormat.NONE) "${frame.currentBpm} BPM" else "${frame.currentPace}/${data.unitLabel}"
    val rightFg = if (frame.currentBpm != RunFormat.NONE) p.heartLabel else p.activeLabel
    val rightBg = if (frame.currentBpm != RunFormat.NONE) p.heart.withAlpha(0.16f) else p.active.withAlpha(0.16f)
    val estW = s.makePaint(rightFg, 19f, 700).measureText(rightTag) + 38f
    s.pill(rightTag, x + rw - 28f - estW.coerceAtMost(rw * 0.45f), y + 26f, 36f, rightBg, rightFg, textSize = 19f, maxWidth = rw * 0.45f)
}

private fun gpLine(path: Path, pt: Pair<Float, Float>) {
    path.lineTo(pt.first, pt.second)
}

private fun drawAnimatedIndoorCard(
    s: ShareCanvas,
    p: SharePalette,
    data: ShareCardData,
    frame: ReplayFrameState,
    x: Float,
    y: Float,
    rw: Float,
    rh: Float,
    moveP: Float,
) {
    val canvas = s.canvas
    val tag = if (data.kind == RunKind.Treadmill) "TREADMILL REPLAY" else "SESSION REPLAY"
    s.pill(tag, x + 28f, y + 26f, 36f, p.cardHigh, p.muted, textSize = 19f)

    val rightTag = if (frame.currentBpm != RunFormat.NONE) "${frame.currentBpm} BPM" else frame.movingTime
    val rightFg = if (frame.currentBpm != RunFormat.NONE) p.heartLabel else p.activeLabel
    val rightBg = if (frame.currentBpm != RunFormat.NONE) p.heart.withAlpha(0.16f) else p.cardHigh
    val estW = s.makePaint(rightFg, 19f, 700).measureText(rightTag) + 38f
    s.pill(rightTag, x + rw - 28f - estW.coerceAtMost(rw * 0.45f), y + 26f, 36f, rightBg, rightFg, textSize = 19f, maxWidth = rw * 0.45f)

    val left = x + 40f
    val top = y + 120f
    val width = rw - 80f
    val height = rh - 240f

    if (data.heartSeries.size >= 2 || data.speedSeries.size >= 2) {
        val grid = s.strokePaint(p.border.withAlpha(0.75f), 1.5f, round = false)
        for (i in 0..2) {
            val gy = top + height * i / 2f
            canvas.drawLine(left, gy, left + width, gy, grid)
        }
        if (data.speedSeries.size >= 2) {
            drawAnimatedSeries(s, data.speedSeries, left, top, width, height, p.active, fill = data.heartSeries.size < 2, strokeW = 7f, moveP = moveP)
        }
        if (data.heartSeries.size >= 2) {
            drawAnimatedSeries(s, data.heartSeries, left, top, width, height, p.heart, fill = true, strokeW = 8f, moveP = moveP)
        }
        val label = if (data.speedSeries.size >= 2) "Instant Speed ${frame.currentSpeed} ${data.speedUnit}" else "Heart Rate ${frame.currentBpm} bpm"
        s.text(label, x + rw / 2f, y + rh - 44f, 26f, p.activeLabel, weight = 600, align = Paint.Align.CENTER, maxWidth = rw - 80f)
    } else {
        // Step-only rhythmic bars progressively lighting up
        val bars = 24
        val gap = 12f
        val barW = (width - gap * (bars - 1)) / bars
        val baseY = top + height
        val activeCount = (bars * moveP).roundToInt().coerceIn(0, bars)
        for (i in 0 until bars) {
            val phase = sin(i * 0.55) * 0.35 + 0.55
            val bh = (height * 0.72f * phase).toFloat().coerceAtLeast(28f)
            val bx = left + i * (barW + gap)
            val col = when {
                i < activeCount && i % 4 == 2 -> p.active
                i < activeCount -> p.body
                else -> p.track
            }
            canvas.drawRoundRect(RectF(bx, baseY - bh, bx + barW, baseY), barW / 2f, barW / 2f, s.fillPaint(col))
        }
        s.text("${frame.currentSteps} steps  ·  ${frame.movingTime}", x + rw / 2f, y + rh - 44f, 26f, p.muted, weight = 600, align = Paint.Align.CENTER, maxWidth = rw - 80f)
    }
}

private fun drawAnimatedSeries(
    s: ShareCanvas,
    series: List<Pair<Float, Float>>,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    color: Int,
    fill: Boolean,
    strokeW: Float,
    moveP: Float,
) {
    if (series.size < 2) return
    val minY = series.minOf { it.second }
    val maxY = series.maxOf { it.second }
    val span = (maxY - minY).let { if (it <= 0.5f) 10f else it * 1.15f }
    val lo = minY - span * 0.08f
    val hi = lo + span

    fun px(x: Float) = left + x.coerceIn(0f, 1f) * width
    fun py(y: Float) = top + height - ((y - lo) / (hi - lo)).coerceIn(0f, 1f) * (height - 12f) - 6f

    val targetX = moveP.coerceIn(0f, 1f)
    val pts = mutableListOf<Pair<Float, Float>>()
    for (i in series.indices) {
        val (sx, sy) = series[i]
        if (sx <= targetX) {
            pts += px(sx) to py(sy)
        } else {
            if (i > 0) {
                val (px0, py0) = series[i - 1]
                val dx = (sx - px0).coerceAtLeast(1e-5f)
                val f = ((targetX - px0) / dx).coerceIn(0f, 1f)
                pts += px(targetX) to py(py0 + (sy - py0) * f)
            }
            break
        }
    }
    if (pts.isEmpty()) pts += px(series.first().first) to py(series.first().second)
    if (pts.size == 1 && targetX > 0f) pts += pts.first()

    val line = Path()
    val area = Path()
    pts.forEachIndexed { i, (x, y) ->
        if (i == 0) {
            line.moveTo(x, y)
            area.moveTo(x, top + height)
            area.lineTo(x, y)
        } else {
            line.lineTo(x, y)
            area.lineTo(x, y)
        }
    }
    if (fill && pts.size >= 2) {
        area.lineTo(pts.last().first, top + height)
        area.close()
        val grad = LinearGradient(0f, top, 0f, top + height, intArrayOf(color.withAlpha(0.28f), color.withAlpha(0f)), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        s.canvas.drawPath(area, s.fillPaint(color, grad))
    }
    if (pts.size >= 2) {
        s.canvas.drawPath(line, s.strokePaint(color, strokeW))
    }
    val (hx, hy) = pts.last()
    s.canvas.drawCircle(hx, hy, 13f, s.fillPaint(color.withAlpha(0.25f)))
    s.canvas.drawCircle(hx, hy, 7f, s.fillPaint(color))
}

private fun drawAnimatedElevation(
    s: ShareCanvas,
    p: SharePalette,
    elev: List<Float>,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    moveP: Float,
) {
    val series = elev.mapIndexed { i, v -> (i.toFloat() / (elev.size - 1).coerceAtLeast(1)) to v }
    drawAnimatedSeries(s, series, left, top, width, height, p.body, fill = true, strokeW = 4f, moveP = moveP)
}

private fun drawAccumulatingZones(
    s: ShareCanvas,
    p: SharePalette,
    data: ShareCardData,
    pad: Float,
    stripY: Float,
    cw: Float,
    moveP: Float,
) {
    val canvas = s.canvas
    s.text("HEART ZONES ACCUMULATED", pad + 28f, stripY + 44f, 21f, p.muted, weight = 600, maxWidth = cw - 56f)
    val barX = pad + 28f
    val barY = stripY + 66f
    val barW = cw - 56f
    val barH = 20f
    canvas.drawRoundRect(RectF(barX, barY, barX + barW, barY + barH), 10f, 10f, s.fillPaint(p.track))

    val fillW = barW * moveP
    if (fillW > 8f) {
        val clip = Path().apply { addRoundRect(RectF(barX, barY, barX + fillW, barY + barH), 10f, 10f, Path.Direction.CW) }
        val save = canvas.save()
        canvas.clipPath(clip)
        var cur = barX
        data.zones.forEachIndexed { i, z ->
            val seg = if (i == data.zones.lastIndex) (barX + fillW - cur).coerceAtLeast(0f) else fillW * z.share
            canvas.drawRect(cur, barY, cur + seg + 1f, barY + barH, s.fillPaint(p.zoneColor(z.zone)))
            cur += seg
        }
        canvas.restoreToCount(save)
    }

    val legW = barW / data.zones.size.coerceAtLeast(1)
    data.zones.forEachIndexed { i, z ->
        val lx = barX + i * legW
        canvas.drawCircle(lx + 8f, stripY + 128f, 7f, s.fillPaint(p.zoneColor(z.zone)))
        s.text(z.label, lx + 24f, stripY + 136f, 22f, p.ink, weight = 600, maxWidth = legW - 28f)
        val liveSec = Math.round(z.seconds * 1_000.0 * moveP)
        s.text(RunFormat.time(liveSec), lx + 24f, stripY + 166f, 20f, p.muted, weight = 500, maxWidth = legW - 28f)
    }
}

private fun drawAnimatedSplitsStrip(
    s: ShareCanvas,
    p: SharePalette,
    data: ShareCardData,
    pad: Float,
    stripY: Float,
    cw: Float,
    stripH: Float,
    moveP: Float,
) {
    s.text("SPLITS (${data.unitLabel.uppercase()})", pad + 28f, stripY + 44f, 21f, p.muted, weight = 600, maxWidth = cw * 0.5f)
    data.fastestSplitLabel?.let {
        s.text("Best $it", pad + cw - 28f, stripY + 44f, 21f, p.activeLabel, weight = 600, align = Paint.Align.RIGHT, maxWidth = cw * 0.45f)
    }
    val shown = data.splits.take(8)
    if (shown.isEmpty()) return
    val areaW = cw - 56f
    val slotW = areaW / shown.size
    val barW = min(46f, slotW * 0.56f)
    val baseY = stripY + stripH - 42f
    val maxH = stripH - 102f
    shown.forEachIndexed { i, sp ->
        val localP = ((moveP * shown.size) - i).coerceIn(0.08f, 1f)
        val cx = pad + 28f + i * slotW + slotW / 2f
        val bh = (maxH * sp.fraction * localP).coerceAtLeast(10f)
        val col = if (sp.isFastest) p.active else p.body.withAlpha(0.75f)
        s.canvas.drawRoundRect(RectF(cx - barW / 2f, baseY - bh, cx + barW / 2f, baseY), 8f, 8f, s.fillPaint(col))
        s.text(sp.label, cx, stripY + stripH - 16f, 19f, p.muted, weight = 600, align = Paint.Align.CENTER, maxWidth = slotW)
    }
}

// ---- Route geometry projection & slicing helpers ----

private data class SlicedRoute(
    val segments: List<List<Pair<Float, Float>>>,
    val head: Pair<Float, Float>?,
)

private fun projectRoute(
    route: List<List<GeoPoint>>,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
): List<List<Pair<Float, Float>>> {
    val all = route.flatten()
    if (all.size < 2 || width <= 0f || height <= 0f) return emptyList()
    val minLat = all.minOf { it.lat }
    val maxLat = all.maxOf { it.lat }
    val minLon = all.minOf { it.lon }
    val maxLon = all.maxOf { it.lon }
    val k = cos(Math.toRadians((minLat + maxLat) / 2.0))
    val spanX = ((maxLon - minLon) * k).coerceAtLeast(1e-5)
    val spanY = (maxLat - minLat).coerceAtLeast(1e-5)
    val scale = min(width / spanX, height / spanY)
    val x0 = left + (width - spanX * scale) / 2.0
    val y0 = top + (height - spanY * scale) / 2.0
    return route.filter { it.size >= 2 }.map { part ->
        part.map { pt ->
            (x0 + (pt.lon - minLon) * k * scale).toFloat() to (y0 + (maxLat - pt.lat) * scale).toFloat()
        }
    }
}

private fun totalLength(projected: List<List<Pair<Float, Float>>>): Float {
    var sum = 0f
    for (part in projected) {
        for (i in 0 until part.lastIndex) {
            sum += hypot(part[i + 1].first - part[i].first, part[i + 1].second - part[i].second)
        }
    }
    return sum
}

private fun sliceRouteByProgress(projected: List<List<Pair<Float, Float>>>, progress: Float): SlicedRoute {
    if (projected.isEmpty()) return SlicedRoute(emptyList(), null)
    val total = totalLength(projected)
    if (total <= 1e-3f) return SlicedRoute(listOf(listOf(projected.first().first())), projected.first().first())
    val target = total * progress.coerceIn(0f, 1f)
    var walked = 0f
    val outSegments = mutableListOf<List<Pair<Float, Float>>>()
    var head = projected.first().first()

    for (part in projected) {
        val seg = mutableListOf(part.first())
        for (i in 0 until part.lastIndex) {
            val a = part[i]
            val b = part[i + 1]
            val d = hypot(b.first - a.first, b.second - a.second)
            if (walked + d <= target) {
                seg += b
                walked += d
                head = b
            } else {
                val remain = (target - walked).coerceAtLeast(0f)
                val f = if (d > 1e-4f) (remain / d).coerceIn(0f, 1f) else 0f
                val interp = (a.first + (b.first - a.first) * f) to (a.second + (b.second - a.second) * f)
                seg += interp
                head = interp
                outSegments += seg
                return SlicedRoute(outSegments, head)
            }
        }
        outSegments += seg
    }
    return SlicedRoute(outSegments, head)
}

private fun pointAtRouteProgress(projected: List<List<Pair<Float, Float>>>, progress: Float): Pair<Float, Float>? =
    sliceRouteByProgress(projected, progress).head

// ---- Hardware-backed MP4 Encoder (MediaCodec Surface + EGL14 + MediaMuxer) ----

/** Renders the Route Replay Reel MP4 to Pulse's cache and opens the Android share sheet. */
suspend fun shareRunReplayVideo(
    context: Context,
    run: RunEntity,
    summary: RunSummary?,
    bests: List<RunRecord> = emptyList(),
    units: Units,
    options: ShareOptions = ShareOptions(layout = ShareLayout.RouteReplay),
    onProgress: (Float) -> Unit = {},
) {
    val data = ShareCardData.from(run, summary, bests, units, options)
    // EGL contexts are thread-affine: keep the entire encode loop pinned to one dedicated thread.
    val encoderDispatcher = Executors.newSingleThreadExecutor { r -> Thread(r, "pulse-reel-encoder") }.asCoroutineDispatcher()
    val file = try {
        withContext(encoderDispatcher) {
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            val finalFile = File(dir, "pulse-${run.kind.name.lowercase()}-${run.date}-replay.mp4")
            val tempFile = File(dir, "pulse-${run.kind.name.lowercase()}-${run.date}-replay.tmp.mp4")
            if (tempFile.exists()) tempFile.delete()
            try {
                encodeRouteReplayMp4(tempFile, data, options.look, onProgress) {
                    if (!coroutineContext.isActive) throw CancellationException()
                }
                if (finalFile.exists()) finalFile.delete()
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                }
                finalFile
            } catch (t: Throwable) {
                tempFile.delete()
                throw t
            }
        }
    } finally {
        encoderDispatcher.close()
    }
    launchShareIntent(context, file, "video/mp4")
}

private fun encodeRouteReplayMp4(
    outputFile: File,
    data: ShareCardData,
    look: ShareLook,
    onProgress: (Float) -> Unit,
    checkActive: () -> Unit,
) {
    val resolutions = listOf(1080 to 1920, 720 to 1280)
    var lastError: Throwable? = null
    for ((w, h) in resolutions) {
        try {
            encodeAtResolution(outputFile, data, look, w, h, onProgress, checkActive)
            return
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            lastError = t
            if (outputFile.exists()) outputFile.delete()
        }
    }
    throw lastError ?: IllegalStateException("Could not initialize MP4 encoder")
}

private fun encodeAtResolution(
    outputFile: File,
    data: ShareCardData,
    look: ShareLook,
    width: Int,
    height: Int,
    onProgress: (Float) -> Unit,
    checkActive: () -> Unit,
) {
    val bitRate = if (width >= 1080) 4_500_000 else 2_800_000
    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
        setInteger(MediaFormat.KEY_FRAME_RATE, REPLAY_FPS)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
    }

    var codec: MediaCodec? = null
    var inputSurface: Surface? = null
    var muxer: MediaMuxer? = null
    var muxerStarted = false
    var eglHelper: EglSurfaceBlitter? = null
    var bitmap: Bitmap? = null

    try {
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = createInputSurface()
            start()
        }
        muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        eglHelper = EglSurfaceBlitter(inputSurface!!)

        bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val scaleX = width.toFloat() / REPLAY_W
        val scaleY = height.toFloat() / REPLAY_H

        val bufferInfo = MediaCodec.BufferInfo()
        var trackIndex = -1

        fun drain(endOfStream: Boolean) {
            if (endOfStream) codec!!.signalEndOfInputStream()
            var emptySpin = 0
            while (true) {
                val outIndex = codec!!.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!endOfStream) break
                        if (++emptySpin > 250) break
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(!muxerStarted) { "Output format changed twice" }
                        trackIndex = muxer!!.addTrack(codec!!.outputFormat)
                        muxer!!.start()
                        muxerStarted = true
                    }
                    outIndex >= 0 -> {
                        emptySpin = 0
                        val encoded = codec!!.getOutputBuffer(outIndex)
                        if (encoded != null) {
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                bufferInfo.size = 0
                            }
                            if (bufferInfo.size > 0 && muxerStarted) {
                                encoded.position(bufferInfo.offset)
                                encoded.limit(bufferInfo.offset + bufferInfo.size)
                                muxer!!.writeSampleData(trackIndex, encoded, bufferInfo)
                            }
                        }
                        codec!!.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    }
                }
            }
        }

        for (i in 0 until REPLAY_TOTAL_FRAMES) {
            checkActive()
            val progress = i.toFloat() / (REPLAY_TOTAL_FRAMES - 1)
            val saved = canvas.save()
            canvas.scale(scaleX, scaleY)
            drawRouteReplayFrame(canvas, data, progress, look)
            canvas.restoreToCount(saved)

            val ptsNs = i * 1_000_000_000L / REPLAY_FPS
            eglHelper.drawBitmapFrame(bitmap, width, height, ptsNs, firstFrame = i == 0)
            drain(endOfStream = false)
            if (i % 6 == 0 || i == REPLAY_TOTAL_FRAMES - 1) {
                onProgress((i + 1).toFloat() / REPLAY_TOTAL_FRAMES)
            }
        }
        drain(endOfStream = true)
    } finally {
        bitmap?.recycle()
        runCatching { eglHelper?.release() }
        runCatching { inputSurface?.release() }
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        if (muxerStarted) runCatching { muxer?.stop() }
        runCatching { muxer?.release() }
    }
}

/** Uploads each rendered Canvas [Bitmap] onto the MediaCodec input [Surface] with exact frame timestamps. */
private class EglSurfaceBlitter(surface: Surface) {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var textureId = 0
    private var posHandle = 0
    private var texHandle = 0
    private var samplerHandle = 0

    private val vertexBuf: FloatBuffer = ByteBuffer.allocateDirect(QUAD_COORDS.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(QUAD_COORDS); position(0) }
    private val uvBuf: FloatBuffer = ByteBuffer.allocateDirect(QUAD_UV.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(QUAD_UV); position(0) }

    init {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "Unable to initialize EGL14" }

        val config = chooseConfig(display)
        context = EGL14.eglCreateContext(
            display, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
        )
        check(context != EGL14.EGL_NO_CONTEXT) { "Failed to create EGL context" }

        eglSurface = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        check(eglSurface != EGL14.EGL_NO_SURFACE) { "Failed to create EGL window surface" }
        check(EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) { "eglMakeCurrent failed" }

        program = createProgram()
        posHandle = GLES20.glGetAttribLocation(program, "aPos")
        texHandle = GLES20.glGetAttribLocation(program, "aTex")
        samplerHandle = GLES20.glGetUniformLocation(program, "uTex")

        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        textureId = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    fun drawBitmapFrame(bitmap: Bitmap, width: Int, height: Int, ptsNs: Long, firstFrame: Boolean) {
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        if (firstFrame) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        } else {
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
        }
        GLES20.glUniform1i(samplerHandle, 0)

        vertexBuf.position(0)
        GLES20.glEnableVertexAttribArray(posHandle)
        GLES20.glVertexAttribPointer(posHandle, 2, GLES20.GL_FLOAT, false, 0, vertexBuf)

        uvBuf.position(0)
        GLES20.glEnableVertexAttribArray(texHandle)
        GLES20.glVertexAttribPointer(texHandle, 2, GLES20.GL_FLOAT, false, 0, uvBuf)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        EGLExt.eglPresentationTimeANDROID(display, eglSurface, ptsNs)
        EGL14.eglSwapBuffers(display, eglSurface)
    }

    fun release() {
        if (textureId != 0) GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
        if (program != 0) GLES20.glDeleteProgram(program)
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
        }
    }

    private fun chooseConfig(dpy: EGLDisplay): EGLConfig {
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        val withRecordable = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            0x3142, 1, // EGL_RECORDABLE_ANDROID
            EGL14.EGL_NONE,
        )
        if (EGL14.eglChooseConfig(dpy, withRecordable, 0, configs, 0, 1, num, 0) && num[0] > 0 && configs[0] != null) {
            return configs[0]!!
        }
        val basic = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_NONE,
        )
        check(EGL14.eglChooseConfig(dpy, basic, 0, configs, 0, 1, num, 0) && num[0] > 0 && configs[0] != null) {
            "No compatible EGLConfig found"
        }
        return configs[0]!!
    }

    private fun createProgram(): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
        check(linkStatus[0] == GLES20.GL_TRUE) { "GLES link failed: ${GLES20.glGetProgramInfoLog(prog)}" }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        check(status[0] == GLES20.GL_TRUE) { "Shader compile failed: ${GLES20.glGetShaderInfoLog(shader)}" }
        return shader
    }

    private companion object {
        val QUAD_COORDS = floatArrayOf(-1f, 1f, -1f, -1f, 1f, 1f, 1f, -1f)
        val QUAD_UV = floatArrayOf(0f, 0f, 0f, 1f, 1f, 0f, 1f, 1f)
        const val VERTEX_SHADER = """
            attribute vec4 aPos;
            attribute vec2 aTex;
            varying vec2 vTex;
            void main() {
                gl_Position = aPos;
                vTex = aTex;
            }
        """
        const val FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTex;
            uniform sampler2D uTex;
            void main() {
                gl_FragColor = texture2D(uTex, vTex);
            }
        """
    }
}
