package com.fitbittrack.pulse.ui.run

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.content.FileProvider
import com.fitbittrack.pulse.run.GeoPoint
import com.fitbittrack.pulse.run.RunEntity
import com.fitbittrack.pulse.run.RunFormat
import com.fitbittrack.pulse.run.RunKind
import com.fitbittrack.pulse.run.RunSummary
import com.fitbittrack.pulse.run.Zone
import com.fitbittrack.pulse.ui.model.Units
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class SharePalette(
    val ground: Int,
    val card: Int,
    val cardHigh: Int,
    val track: Int,
    val border: Int,
    val ink: Int,
    val muted: Int,
    val active: Int,
    val activeLabel: Int,
    val heart: Int,
    val heartLabel: Int,
    val move: Int,
    val moveLabel: Int,
    val body: Int,
    val bodyLabel: Int,
    val sleep: Int,
    val sleepLabel: Int,
    val energy: Int,
    val energyLabel: Int,
    val good: Int,
    val goodContainer: Int,
) {
    fun accentFill(accent: ShareAccent): Int = when (accent) {
        ShareAccent.Neutral -> ink
        ShareAccent.Active -> active
        ShareAccent.Heart -> heart
        ShareAccent.Move -> move
        ShareAccent.Body -> body
        ShareAccent.Sleep -> sleep
        ShareAccent.Energy -> energy
    }

    fun accentText(accent: ShareAccent): Int = when (accent) {
        ShareAccent.Neutral -> ink
        ShareAccent.Active -> activeLabel
        ShareAccent.Heart -> heartLabel
        ShareAccent.Move -> moveLabel
        ShareAccent.Body -> bodyLabel
        ShareAccent.Sleep -> sleepLabel
        ShareAccent.Energy -> energyLabel
    }

    fun zoneColor(zone: Zone): Int = when (zone) {
        Zone.Light -> sleep
        Zone.Moderate -> active
        Zone.Vigorous -> move
        Zone.Peak -> heart
    }

    fun kindColor(kind: RunKind): Int = when (kind) {
        RunKind.Run -> activeLabel
        RunKind.Walk -> moveLabel
        RunKind.Treadmill -> bodyLabel
    }
}

internal val NightPalette = SharePalette(
    ground = 0xFF0B1018.toInt(),
    card = 0xFF141B26.toInt(),
    cardHigh = 0xFF1B2433.toInt(),
    track = 0xFF1E2735.toInt(),
    border = 0xFF263244.toInt(),
    ink = 0xFFEEF2F8.toInt(),
    muted = 0xFF9AA5B8.toInt(),
    active = 0xFF9FD356.toInt(),
    activeLabel = 0xFFB4E070.toInt(),
    heart = 0xFFFF5C74.toInt(),
    heartLabel = 0xFFFF8A9B.toInt(),
    move = 0xFFF5A524.toInt(),
    moveLabel = 0xFFF5B84A.toInt(),
    body = 0xFF2FD3C0.toInt(),
    bodyLabel = 0xFF5FE3D3.toInt(),
    sleep = 0xFF8E9BFF.toInt(),
    sleepLabel = 0xFFAEB7FF.toInt(),
    energy = 0xFFFF7A45.toInt(),
    energyLabel = 0xFFFF9A70.toInt(),
    good = 0xFF5FE0A0.toInt(),
    goodContainer = 0xFF10261F.toInt(),
)

internal val DayPalette = SharePalette(
    ground = 0xFFF4F6FA.toInt(),
    card = 0xFFFFFFFF.toInt(),
    cardHigh = 0xFFEDF0F5.toInt(),
    track = 0xFFE3E7EE.toInt(),
    border = 0xFFDDE2EA.toInt(),
    ink = 0xFF111827.toInt(),
    muted = 0xFF5B6576.toInt(),
    active = 0xFF6AA321.toInt(),
    activeLabel = 0xFF41700C.toInt(),
    heart = 0xFFE03A57.toInt(),
    heartLabel = 0xFFC42D49.toInt(),
    move = 0xFFE8950F.toInt(),
    moveLabel = 0xFFA86200.toInt(),
    body = 0xFF0E9E8E.toInt(),
    bodyLabel = 0xFF0B7F72.toInt(),
    sleep = 0xFF5462E0.toInt(),
    sleepLabel = 0xFF4350C9.toInt(),
    energy = 0xFFDD5420.toInt(),
    energyLabel = 0xFFB0400F.toInt(),
    good = 0xFF157A45.toInt(),
    goodContainer = 0xFFDDF5E8.toInt(),
)

internal fun Int.withAlpha(alpha: Float): Int =
    ((alpha.coerceIn(0f, 1f) * 255f).roundToInt() shl 24) or (this and 0x00FFFFFF)

/**
 * Renders an informative Canvas share picture for one session using the chosen [options] mockup.
 * Routes are drawn as clean vector paths with no map tiles or street names to preserve privacy.
 */
fun runPicture(
    data: ShareCardData,
    options: ShareOptions = ShareOptions(),
): Bitmap {
    val w = options.layout.width
    val h = options.layout.height
    val palette = if (options.look == ShareLook.Night) NightPalette else DayPalette
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val surface = ShareCanvas(canvas, w, h, palette)

    canvas.drawColor(palette.ground)
    when (options.layout) {
        ShareLayout.FullRecap -> surface.drawFullRecap(data)
        ShareLayout.SplitsPace -> surface.drawSplitsPace(data)
        ShareLayout.RoutePoster -> surface.drawRoutePoster(data)
        ShareLayout.CompactCard -> surface.drawCompactCard(data)
        ShareLayout.RouteReplay -> drawRouteReplayFrame(canvas, data, progress = 1f, look = options.look)
    }
    return bitmap
}

fun runPicture(
    run: RunEntity,
    summary: RunSummary?,
    bests: List<RunRecord> = emptyList(),
    units: Units = Units.Metric,
    options: ShareOptions = ShareOptions(),
): Bitmap = runPicture(ShareCardData.from(run, summary, bests, units, options), options)

/** Backwards-compatible entry point when only the raw entity and route are available. */
fun runPicture(run: RunEntity, route: List<List<GeoPoint>>, units: Units): Bitmap {
    val data = ShareCardData.from(run, summary = null, bests = emptyList(), units = units).copy(route = route.filter { it.size >= 2 })
    return runPicture(data, ShareOptions())
}

/** Writes the picture or replay video to Pulse's cache and opens the Android share sheet. */
suspend fun shareRun(
    context: Context,
    run: RunEntity,
    summary: RunSummary?,
    bests: List<RunRecord> = emptyList(),
    units: Units,
    options: ShareOptions = ShareOptions(),
    onProgress: (Float) -> Unit = {},
) {
    if (options.layout.isVideo) {
        shareRunReplayVideo(context, run, summary, bests, units, options, onProgress)
        return
    }
    val file = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val suffix = options.layout.name.lowercase()
        File(dir, "pulse-${run.kind.name.lowercase()}-${run.date}-$suffix.png").also { f ->
            f.outputStream().use {
                runPicture(run, summary, bests, units, options).compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }
    launchShareIntent(context, file, "image/png")
}

suspend fun shareRun(context: Context, run: RunEntity, route: List<List<GeoPoint>>, units: Units) {
    val file = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        File(dir, "pulse-${run.kind.name.lowercase()}-${run.date}.png").also { f ->
            f.outputStream().use { runPicture(run, route, units).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    launchShareIntent(context, file, "image/png")
}

internal fun launchShareIntent(context: Context, file: File, mimeType: String = "image/png") {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType(mimeType)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The preview in the share sheet reads the file through the clip.
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, null))
}

internal class ShareCanvas(
    internal val canvas: Canvas,
    private val w: Int,
    private val h: Int,
    internal val p: SharePalette,
) {
    internal val pad = if (h <= 1080) 52f else 56f
    internal val cw = w - pad * 2f

    internal fun makePaint(color: Int, size: Float = 24f, weight: Int = 500, align: Paint.Align = Paint.Align.LEFT) =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.color = color
            this.textSize = size
            this.textAlign = align
            this.typeface = Typeface.create(Typeface.SANS_SERIF, weight, false)
            this.fontFeatureSettings = "tnum"
        }

    internal fun fillPaint(color: Int, shader: Shader? = null) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        if (shader != null) this.shader = shader
    }

    internal fun strokePaint(color: Int, width: Float, dash: FloatArray? = null, round: Boolean = true) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.color = color
            strokeWidth = width
            strokeCap = if (round) Paint.Cap.ROUND else Paint.Cap.BUTT
            strokeJoin = if (round) Paint.Join.ROUND else Paint.Join.MITER
            if (dash != null) pathEffect = DashPathEffect(dash, 0f)
        }

    fun card(x: Float, y: Float, rw: Float, rh: Float, r: Float = 28f, fill: Int = p.card, border: Int? = p.border) {
        val rect = RectF(x, y, x + rw, y + rh)
        canvas.drawRoundRect(rect, r, r, fillPaint(fill))
        if (border != null) canvas.drawRoundRect(rect, r, r, strokePaint(border, 1.5f))
    }

    fun text(
        s: String,
        x: Float,
        baselineY: Float,
        size: Float,
        color: Int,
        weight: Int = 500,
        align: Paint.Align = Paint.Align.LEFT,
        maxWidth: Float = cw,
    ): Float {
        val paint = makePaint(color, size, weight, align)
        val shown = fitText(s, paint, maxWidth, minScale = 0.72f)
        canvas.drawText(shown, x, baselineY, paint)
        return paint.measureText(shown)
    }

    private fun fitText(s: String, paint: Paint, maxWidth: Float, minScale: Float): String {
        val full = paint.measureText(s)
        if (full <= maxWidth || maxWidth <= 0f) return s
        val ratio = (maxWidth / full).coerceAtLeast(minScale)
        paint.textSize = paint.textSize * ratio
        if (paint.measureText(s) <= maxWidth) return s
        var end = s.length
        while (end > 1 && paint.measureText(s.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return if (end <= 1) s.take(1) else s.substring(0, end).trimEnd() + "…"
    }

    fun pill(
        label: String,
        x: Float,
        topY: Float,
        height: Float = 38f,
        bg: Int,
        fg: Int,
        textSize: Float = 21f,
        maxWidth: Float = cw,
    ): Float {
        val paint = makePaint(fg, textSize, 700, Paint.Align.LEFT)
        val padX = 18f
        val shown = fitText(label, paint, (maxWidth - padX * 2f).coerceAtLeast(20f), minScale = 0.85f)
        val tw = paint.measureText(shown)
        val pw = (tw + padX * 2f).coerceAtMost(maxWidth)
        canvas.drawRoundRect(RectF(x, topY, x + pw, topY + height), height / 2f, height / 2f, fillPaint(bg))
        val fm = paint.fontMetrics
        val baseline = topY + (height - (fm.descent - fm.ascent)) / 2f - fm.ascent
        canvas.drawText(shown, x + padX, baseline, paint)
        return pw
    }

    fun drawHeader(data: ShareCardData, topY: Float = 48f, extraTag: String? = null) {
        var px = pad
        val kindTint = p.kindColor(data.kind)
        px += pill(data.kindLabel, px, topY, 38f, kindTint.withAlpha(0.16f), kindTint) + 12f
        if (extraTag != null && px + 140f < w - pad) {
            px += pill(extraTag, px, topY, 38f, p.cardHigh, p.muted) + 12f
        }
        data.feeling?.let { feel ->
            val avail = w - pad - px
            if (avail > 110f) {
                px += pill(feel.uppercase(), px, topY, 38f, p.cardHigh, p.ink, maxWidth = avail) + 12f
            }
        }
        data.badges.firstOrNull()?.let { badge ->
            val avail = w - pad - px
            if (avail > 140f) {
                pill(badge, px, topY, 38f, p.goodContainer, p.good, maxWidth = avail)
            }
        }
        text(data.title, pad, topY + 96f, 50f, p.ink, weight = 700, maxWidth = cw)
        text(data.dateLine, pad, topY + 134f, 26f, p.muted, weight = 500, maxWidth = cw)
    }

    fun drawFooter(data: ShareCardData, baselineY: Float) {
        // Mini Pulse ECG mark next to the brand name.
        val iconW = 34f
        val iy = baselineY - 10f
        val pulsePath = Path().apply {
            moveTo(pad, iy)
            lineTo(pad + 8f, iy)
            lineTo(pad + 13f, iy - 12f)
            lineTo(pad + 19f, iy + 12f)
            lineTo(pad + 24f, iy - 4f)
            lineTo(pad + iconW, iy)
        }
        canvas.drawPath(pulsePath, strokePaint(p.heart, 4f))
        val brandW = text("Pulse", pad + iconW + 12f, baselineY, 26f, p.ink, weight = 700, maxWidth = 140f)
        val midX = pad + iconW + 12f + brandW + 14f
        text("·  ${data.privacyLine}", midX, baselineY, 23f, p.muted, weight = 500, maxWidth = w - pad - midX)
    }

    // ---- Layout 1: Full recap (1080 x 1350) ----

    fun drawFullRecap(data: ShareCardData) {
        drawHeader(data, topY = 50f)

        // Hero visual card (route or telemetry showcase)
        val visY = 214f
        val visH = 394f
        drawHeroVisualCard(data, pad, visY, cw, visH)

        // Hero distance + primary time/pace card
        val heroY = 626f
        val heroH = 144f
        card(pad, heroY, cw, heroH, r = 28f)
        val unitPaint = makePaint(p.activeLabel, 32f, 700)
        val unitW = unitPaint.measureText(data.heroUnit)
        val numW = text(data.heroValue, pad + 32f, heroY + 92f, 84f, p.ink, weight = 800, maxWidth = 340f - unitW)
        canvas.drawText(data.heroUnit, pad + 32f + numW + 10f, heroY + 92f, unitPaint)
        text(data.heroSub, pad + 32f, heroY + 124f, 22f, p.muted, weight = 500, maxWidth = 448f)

        val divX = pad + 492f
        canvas.drawLine(divX, heroY + 26f, divX, heroY + heroH - 26f, strokePaint(p.border, 2f, round = false))

        text("TIME", divX + 34f, heroY + 52f, 20f, p.muted, weight = 600, maxWidth = 180f)
        text(data.movingTime, divX + 34f, heroY + 104f, 44f, p.ink, weight = 700, maxWidth = 190f)
        text("AVG PACE", divX + 244f, heroY + 52f, 20f, p.muted, weight = 600, maxWidth = 190f)
        text(data.avgPace, divX + 244f, heroY + 104f, 40f, p.activeLabel, weight = 700, maxWidth = 200f)

        // 2 x 3 Telemetry stat tiles
        drawStatGrid(data.stats, pad, 788f, cw, cols = 3, tileH = 112f, gap = 16f)

        // Bottom intelligence strip: Zones + Splits (or full-width fallback)
        val stripY = 1046f
        val stripH = 208f
        when {
            data.zones.isNotEmpty() && data.splits.isNotEmpty() -> {
                val halfW = (cw - 16f) / 2f
                drawCompactZonesCard(data, pad, stripY, halfW, stripH)
                drawCompactSplitsCard(data, pad + halfW + 16f, stripY, halfW, stripH)
            }
            data.zones.isNotEmpty() -> drawFullZonesCard(data, pad, stripY, cw, stripH)
            data.splits.isNotEmpty() -> drawCompactSplitsCard(data, pad, stripY, cw, stripH)
            else -> drawNoteOrHighlightsCard(data, pad, stripY, cw, stripH)
        }

        drawFooter(data, 1300f)
    }

    // ---- Layout 2: Pace & splits (1080 x 1350) ----

    fun drawSplitsPace(data: ShareCardData) {
        drawHeader(data, topY = 50f, extraTag = "PACE & SPLITS")

        // 4-column compact hero bar
        val barY = 206f
        val barH = 118f
        card(pad, barY, cw, barH, r = 28f)
        val cols = listOf(
            Triple("DISTANCE", "${data.heroValue} ${data.heroUnit}", p.ink),
            Triple("MOVING TIME", data.movingTime, p.ink),
            Triple("AVG PACE", data.avgPace, p.activeLabel),
            Triple("AVG HEART", data.avgBpmText, p.heartLabel),
        )
        val colW = cw / cols.size
        cols.forEachIndexed { i, (label, value, color) ->
            val cx = pad + i * colW
            if (i > 0) canvas.drawLine(cx, barY + 24f, cx, barY + barH - 24f, strokePaint(p.border, 1.5f, round = false))
            text(label, cx + 22f, barY + 46f, 19f, p.muted, weight = 600, maxWidth = colW - 44f)
            text(value, cx + 22f, barY + 92f, 36f, color, weight = 700, maxWidth = colW - 44f)
        }

        // Dual Heart Rate + Speed Curve Card
        drawTelemetryChartCard(data, pad, 342f, cw, 274f)

        // Splits Table & Pace Bars Card
        drawSplitsTableCard(data, pad, 634f, cw, 406f)

        // Full Heart Rate Zones Card
        if (data.zones.isNotEmpty()) {
            drawFullZonesCard(data, pad, 1058f, cw, 196f)
        } else {
            drawNoteOrHighlightsCard(data, pad, 1058f, cw, 196f)
        }

        drawFooter(data, 1300f)
    }

    // ---- Layout 3: Route poster (1080 x 1350) ----

    fun drawRoutePoster(data: ShareCardData) {
        drawHeader(data, topY = 50f)

        // Large hero visual canvas
        drawHeroVisualCard(data, pad, 206f, cw, 626f, radius = 36f, large = true)

        // Centered Hero Distance
        val heroValPaint = makePaint(p.ink, 112f, 800, Paint.Align.RIGHT)
        val heroUnitPaint = makePaint(p.activeLabel, 42f, 700, Paint.Align.LEFT)
        val fullHero = "${data.heroValue} ${data.heroUnit}"
        val valW = heroValPaint.measureText(data.heroValue)
        val unitW = heroUnitPaint.measureText(data.heroUnit)
        val totalW = valW + 16f + unitW
        val startX = w / 2f - totalW / 2f
        val heroBaseY = 958f
        if (totalW <= cw) {
            canvas.drawText(data.heroValue, startX + valW, heroBaseY, heroValPaint)
            canvas.drawText(data.heroUnit, startX + valW + 16f, heroBaseY, heroUnitPaint)
        } else {
            text(fullHero, w / 2f, heroBaseY, 104f, p.ink, weight = 800, align = Paint.Align.CENTER, maxWidth = cw)
        }
        text(data.heroSub, w / 2f, 1006f, 27f, p.muted, weight = 500, align = Paint.Align.CENTER, maxWidth = cw)

        // 2 x 3 compact stat pills
        drawStatGrid(data.stats, pad, 1036f, cw, cols = 3, tileH = 90f, gap = 14f, compact = true)

        // Slim Zone ribbon along the bottom if HR zones exist
        if (data.zones.isNotEmpty()) {
            drawStackedZoneBar(data.zones, pad, 1244f, cw, 12f)
        }

        drawFooter(data, 1300f)
    }

    // ---- Layout 4: Compact square card (1080 x 1080) ----

    fun drawCompactCard(data: ShareCardData) {
        drawHeader(data, topY = 46f)

        val heroY = 192f
        val heroH = 380f
        card(pad, heroY, cw, heroH, r = 32f)

        // Left framed visual (route or curve)
        val boxX = pad + 24f
        val boxY = heroY + 24f
        val boxW = 438f
        val boxH = heroH - 48f
        card(boxX, boxY, boxW, boxH, r = 24f, fill = p.cardHigh, border = null)
        if (data.hasRoute) {
            drawRouteVector(data.route, boxX + 26f, boxY + 26f, boxW - 52f, boxH - 52f, strokeWidth = 10f)
        } else {
            drawTelemetryCurves(data, boxX + 20f, boxY + 56f, boxW - 40f, boxH - 96f, showLabels = false)
            text(
                if (data.heartSeries.size >= 2) "Heart curve" else RunFormat.label(data.kind),
                boxX + 20f, boxY + 36f, 20f, p.muted, weight = 600, maxWidth = boxW - 40f,
            )
        }

        // Right primary metrics
        val rx = boxX + boxW + 32f
        val rw = pad + cw - 24f - rx
        text("DISTANCE", rx, heroY + 62f, 20f, p.muted, weight = 600, maxWidth = rw)
        val unitPaint = makePaint(p.activeLabel, 30f, 700)
        val unitW = unitPaint.measureText(data.heroUnit)
        val numW = text(data.heroValue, rx, heroY + 148f, 84f, p.ink, weight = 800, maxWidth = (rw - unitW - 14f).coerceAtLeast(120f))
        canvas.drawText(data.heroUnit, rx + numW + 10f, heroY + 148f, unitPaint)

        canvas.drawLine(rx, heroY + 184f, rx + rw, heroY + 184f, strokePaint(p.border, 1.5f, round = false))

        text("TIME", rx, heroY + 226f, 19f, p.muted, weight = 600, maxWidth = rw / 2f)
        text(data.movingTime, rx, heroY + 272f, 40f, p.ink, weight = 700, maxWidth = rw / 2f - 8f)

        text("AVG PACE", rx + rw * 0.52f, heroY + 226f, 19f, p.muted, weight = 600, maxWidth = rw * 0.48f)
        text(data.avgPace, rx + rw * 0.52f, heroY + 272f, 36f, p.activeLabel, weight = 700, maxWidth = rw * 0.48f)

        data.fastestSplitLabel?.let {
            pill("FASTEST $it", rx, heroY + 306f, 36f, p.cardHigh, p.activeLabel, textSize = 19f, maxWidth = rw)
        } ?: text(data.heroSub, rx, heroY + 332f, 22f, p.muted, weight = 500, maxWidth = rw)

        // 2 x 2 Key Stat Grid
        val fourStats = data.stats.drop(2).take(4).ifEmpty { data.stats.take(4) }
        drawStatGrid(fourStats, pad, 592f, cw, cols = 2, tileH = 114f, gap = 16f)

        // Bottom Zones / Splits / Note strip
        val stripY = 854f
        val stripH = 130f
        when {
            data.zones.isNotEmpty() -> {
                card(pad, stripY, cw, stripH, r = 24f)
                text("HEART ZONES", pad + 24f, stripY + 38f, 20f, p.muted, weight = 600, maxWidth = 220f)
                drawStackedZoneBar(data.zones, pad + 24f, stripY + 56f, cw - 48f, 16f)
                val segW = (cw - 48f) / data.zones.size
                data.zones.forEachIndexed { i, z ->
                    val zx = pad + 24f + i * segW
                    canvas.drawCircle(zx + 8f, stripY + 100f, 6f, fillPaint(p.zoneColor(z.zone)))
                    text("${z.label} ${z.percent}%", zx + 22f, stripY + 108f, 21f, p.ink, weight = 600, maxWidth = segW - 28f)
                }
            }
            data.splits.isNotEmpty() -> drawCompactSplitsCard(data, pad, stripY, cw, stripH, compactHeight = true)
            else -> drawNoteOrHighlightsCard(data, pad, stripY, cw, stripH)
        }

        drawFooter(data, 1030f)
    }

    // ---- Shared visual building blocks ----

    private fun drawHeroVisualCard(
        data: ShareCardData,
        x: Float,
        y: Float,
        rw: Float,
        rh: Float,
        radius: Float = 32f,
        large: Boolean = false,
    ) {
        card(x, y, rw, rh, r = radius)
        if (data.hasRoute) {
            // Subtle dashed coordinate grid
            val gridPaint = strokePaint(p.border.withAlpha(0.65f), 1.5f, dash = floatArrayOf(6f, 10f), round = false)
            for (i in 1..3) {
                val gy = y + rh * i / 4f
                canvas.drawLine(x + 28f, gy, x + rw - 28f, gy, gridPaint)
            }
            for (i in 1..4) {
                val gx = x + rw * i / 5f
                canvas.drawLine(gx, y + 28f, gx, y + rh - 28f, gridPaint)
            }

            if (large) {
                // Soft ambient radial glow centered inside the poster route area
                val glow = RadialGradient(
                    x + rw / 2f, y + rh * 0.48f, rw * 0.42f,
                    intArrayOf(p.body.withAlpha(0.14f), p.body.withAlpha(0f)),
                    floatArrayOf(0f, 1f), Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(x + rw / 2f, y + rh * 0.48f, rw * 0.42f, fillPaint(p.body, glow))
            }

            val hasElev = data.elevationProfile.size >= 6
            val bottomReserve = if (hasElev) 94f else 48f
            drawRouteVector(
                data.route,
                x + 48f,
                y + 72f,
                rw - 96f,
                rh - 72f - bottomReserve,
                strokeWidth = if (large) 14f else 11f,
            )

            if (hasElev) {
                drawElevationRibbon(data.elevationProfile, x + 28f, y + rh - 86f, rw - 56f, 64f)
            }

            // Corner telemetry pills
            pill("GPS ROUTE", x + 24f, y + 22f, 34f, p.cardHigh, p.muted, textSize = 18f)
            val rightLabel = data.fastestSplitLabel?.let { "BEST SPLIT $it" }
                ?: data.stats.getOrNull(5)?.let { "+${it.value} m CLIMB" }
            if (rightLabel != null) {
                val maxPillW = rw * 0.48f
                val pillW = (makePaint(p.activeLabel, 18f, 700).measureText(rightLabel) + 36f).coerceAtMost(maxPillW)
                pill(rightLabel, x + rw - 24f - pillW, y + 22f, 34f, p.cardHigh, p.activeLabel, textSize = 18f, maxWidth = maxPillW)
            }
            if (hasElev) {
                val climbVal = data.stats.getOrNull(5)?.value ?: "0"
                text("Elevation  +$climbVal m", x + 30f, y + rh - 96f, 20f, p.bodyLabel, weight = 600, maxWidth = 280f)
            }
        } else {
            // Indoor / Treadmill / No-GPS telemetry showcase
            val tag = when (data.kind) {
                RunKind.Treadmill -> "TREADMILL TELEMETRY"
                else -> "SESSION TELEMETRY"
            }
            pill(tag, x + 24f, y + 22f, 34f, p.cardHigh, p.muted, textSize = 18f)

            val rightNote = when {
                data.heartSeries.size >= 2 -> "AVG ${data.avgBpmText}"
                data.speedSeries.size >= 2 -> "PACE ${data.avgPace}"
                else -> data.movingTime
            }
            val maxPillW = rw * 0.42f
            val pillW = (makePaint(p.heartLabel, 18f, 700).measureText(rightNote) + 36f).coerceAtMost(maxPillW)
            pill(
                rightNote,
                x + rw - 24f - pillW,
                y + 22f,
                34f,
                p.cardHigh,
                if (data.heartSeries.size >= 2) p.heartLabel else p.activeLabel,
                textSize = 18f,
                maxWidth = maxPillW,
            )

            if (data.heartSeries.size >= 2 || data.speedSeries.size >= 2) {
                drawTelemetryCurves(data, x + 32f, y + 84f, rw - 64f, rh - 134f, showLabels = true)
            } else {
                // Step / cadence rhythmic bar showcase when neither HR nor speed stream exists
                val bars = 24
                val barGap = 10f
                val areaW = rw - 96f
                val barW = (areaW - barGap * (bars - 1)) / bars
                val baseY = y + rh - 64f
                for (i in 0 until bars) {
                    val phase = kotlin.math.sin(i * 0.55) * 0.35 + 0.55
                    val bh = ((rh - 180f) * phase).toFloat().coerceAtLeast(24f)
                    val bx = x + 48f + i * (barW + barGap)
                    val col = if (i % 4 == 2) p.active else p.body.withAlpha(0.55f)
                    canvas.drawRoundRect(RectF(bx, baseY - bh, bx + barW, baseY), barW / 2f, barW / 2f, fillPaint(col))
                }
                text("${data.heroValue} ${data.heroUnit}  ·  ${data.movingTime}", x + rw / 2f, y + rh - 24f, 22f, p.muted, weight = 600, align = Paint.Align.CENTER)
            }
        }
    }

    private fun drawRouteVector(
        route: List<List<GeoPoint>>,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        strokeWidth: Float,
    ) {
        val points = route.flatten()
        if (points.size < 2 || width <= 0f || height <= 0f) return
        val minLat = points.minOf { it.lat }
        val maxLat = points.maxOf { it.lat }
        val minLon = points.minOf { it.lon }
        val maxLon = points.maxOf { it.lon }
        val k = cos(Math.toRadians((minLat + maxLat) / 2.0))
        val spanX = ((maxLon - minLon) * k).coerceAtLeast(1e-5)
        val spanY = (maxLat - minLat).coerceAtLeast(1e-5)
        val scale = min(width / spanX, height / spanY)
        val x0 = left + (width - spanX * scale) / 2.0
        val y0 = top + (height - spanY * scale) / 2.0

        fun px(pt: GeoPoint) = (x0 + (pt.lon - minLon) * k * scale).toFloat()
        fun py(pt: GeoPoint) = (y0 + (maxLat - pt.lat) * scale).toFloat()

        val glowPaint = strokePaint(p.body.withAlpha(0.22f), strokeWidth * 2.2f)
        val routeShader = LinearGradient(
            left, top, left + width, top + height,
            intArrayOf(p.body, p.active), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP,
        )
        val linePaint = strokePaint(p.body, strokeWidth).apply { shader = routeShader }

        for (part in route) {
            if (part.size < 2) continue
            val path = Path()
            part.forEachIndexed { i, pt ->
                val x = px(pt)
                val y = py(pt)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, glowPaint)
            canvas.drawPath(path, linePaint)
        }

        // Start ring + Finish dot
        val first = points.first()
        val last = points.last()
        canvas.drawCircle(px(first), py(first), strokeWidth * 0.9f, fillPaint(p.card))
        canvas.drawCircle(px(first), py(first), strokeWidth * 0.9f, strokePaint(p.body, 4f))
        canvas.drawCircle(px(last), py(last), strokeWidth * 1.05f, fillPaint(p.ink))
        canvas.drawCircle(px(last), py(last), strokeWidth * 0.65f, fillPaint(p.active))
    }

    private fun drawElevationRibbon(elev: List<Float>, left: Float, top: Float, width: Float, height: Float) {
        if (elev.size < 4) return
        val lo = elev.min()
        val hi = max(elev.max(), lo + 2f)
        val area = Path()
        val line = Path()
        elev.forEachIndexed { i, v ->
            val x = left + i * width / (elev.size - 1)
            val y = top + height - ((v - lo) / (hi - lo)) * (height - 8f) - 4f
            if (i == 0) {
                area.moveTo(x, top + height)
                area.lineTo(x, y)
                line.moveTo(x, y)
            } else {
                area.lineTo(x, y)
                line.lineTo(x, y)
            }
        }
        area.lineTo(left + width, top + height)
        area.close()
        val fillShader = LinearGradient(
            0f, top, 0f, top + height,
            intArrayOf(p.body.withAlpha(0.24f), p.body.withAlpha(0.02f)),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawPath(area, fillPaint(p.body, fillShader))
        canvas.drawPath(line, strokePaint(p.body.withAlpha(0.85f), 3f))
    }

    private fun drawTelemetryCurves(
        data: ShareCardData,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        showLabels: Boolean,
    ) {
        val grid = strokePaint(p.border.withAlpha(0.75f), 1.5f, round = false)
        for (i in 0..2) {
            val gy = top + height * i / 2f
            canvas.drawLine(left, gy, left + width, gy, grid)
        }
        if (data.speedSeries.size >= 2) {
            drawSeriesCurve(data.speedSeries, left, top, width, height, p.active, fill = data.heartSeries.size < 2, strokeW = 5f)
        }
        if (data.heartSeries.size >= 2) {
            drawSeriesCurve(data.heartSeries, left, top, width, height, p.heart, fill = true, strokeW = 6f)
        }
        if (showLabels) {
            val axisY = top + height + 30f
            text("0:00", left, axisY, 20f, p.muted, weight = 500, maxWidth = 100f)
            text(data.movingTime, left + width, axisY, 20f, p.muted, weight = 500, align = Paint.Align.RIGHT, maxWidth = 140f)
            if (data.heartSeries.size >= 2 && data.speedSeries.size >= 2) {
                text("HR (coral) · Speed (green)", left + width / 2f, axisY, 20f, p.muted, weight = 500, align = Paint.Align.CENTER, maxWidth = width - 220f)
            }
        }
    }

    private fun drawSeriesCurve(
        points: List<Pair<Float, Float>>,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        color: Int,
        fill: Boolean,
        strokeW: Float,
    ) {
        if (points.size < 2) return
        val minY = points.minOf { it.second }
        val maxY = points.maxOf { it.second }
        val span = (maxY - minY).let { if (it <= 0.5f) 10f else it * 1.15f }
        val lo = minY - span * 0.08f
        val hi = lo + span

        fun px(x: Float) = left + x.coerceIn(0f, 1f) * width
        fun py(y: Float) = top + height - ((y - lo) / (hi - lo)).coerceIn(0f, 1f) * (height - 8f) - 4f

        val line = Path()
        val area = Path()
        points.forEachIndexed { i, (x, y) ->
            val sx = px(x)
            val sy = py(y)
            if (i == 0) {
                line.moveTo(sx, sy)
                area.moveTo(sx, top + height)
                area.lineTo(sx, sy)
            } else {
                line.lineTo(sx, sy)
                area.lineTo(sx, sy)
            }
        }
        if (fill) {
            area.lineTo(px(points.last().first), top + height)
            area.close()
            val grad = LinearGradient(
                0f, top, 0f, top + height,
                intArrayOf(color.withAlpha(0.24f), color.withAlpha(0f)),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP,
            )
            canvas.drawPath(area, fillPaint(color, grad))
        }
        canvas.drawPath(line, strokePaint(color, strokeW))
    }

    private fun drawStatGrid(
        stats: List<ShareStat>,
        x: Float,
        y: Float,
        totalW: Float,
        cols: Int,
        tileH: Float,
        gap: Float,
        compact: Boolean = false,
    ) {
        val tileW = (totalW - gap * (cols - 1)) / cols
        stats.forEachIndexed { i, stat ->
            val row = i / cols
            val col = i % cols
            val tx = x + col * (tileW + gap)
            val ty = y + row * (tileH + gap)
            card(tx, ty, tileW, tileH, r = 22f)

            // Small vertical accent bar on the left edge of the tile
            val barColor = p.accentFill(stat.accent)
            canvas.drawRoundRect(
                RectF(tx + 14f, ty + 20f, tx + 20f, ty + tileH - 20f),
                3f, 3f, fillPaint(barColor),
            )

            val contentX = tx + 34f
            val contentW = tileW - 50f
            text(stat.label, contentX, ty + (if (compact) 32f else 36f), if (compact) 17f else 19f, p.muted, weight = 600, maxWidth = contentW)

            val valueSize = if (compact) 32f else 38f
            val valY = ty + (if (compact) 68f else 76f)
            val unitW = if (stat.unit.isNotEmpty()) makePaint(p.muted, 20f, 600).measureText(stat.unit) + 6f else 0f
            val vw = text(stat.value, contentX, valY, valueSize, p.ink, weight = 700, maxWidth = contentW - unitW)
            if (stat.unit.isNotEmpty()) {
                text(stat.unit, contentX + vw + 6f, valY, if (compact) 18f else 20f, p.muted, weight = 600, maxWidth = unitW)
            }
            if (!compact && stat.sub != null) {
                text(stat.sub, contentX, ty + tileH - 14f, 19f, p.accentText(stat.accent), weight = 500, maxWidth = contentW)
            }
        }
    }

    private fun drawCompactZonesCard(data: ShareCardData, x: Float, y: Float, rw: Float, rh: Float) {
        card(x, y, rw, rh, r = 26f)
        text("HEART ZONES", x + 24f, y + 40f, 20f, p.muted, weight = 600, maxWidth = rw - 48f)
        drawStackedZoneBar(data.zones, x + 24f, y + 60f, rw - 48f, 18f)
        val colW = (rw - 48f) / 2f
        data.zones.forEachIndexed { i, z ->
            val col = i % 2
            val row = i / 2
            val zx = x + 24f + col * colW
            val zy = y + 114f + row * 48f
            canvas.drawCircle(zx + 7f, zy - 7f, 6f, fillPaint(p.zoneColor(z.zone)))
            text("${z.label}  ${z.time}", zx + 20f, zy, 21f, p.ink, weight = 600, maxWidth = colW - 26f)
        }
    }

    private fun drawFullZonesCard(data: ShareCardData, x: Float, y: Float, rw: Float, rh: Float) {
        card(x, y, rw, rh, r = 26f)
        text("HEART RATE ZONES", x + 26f, y + 42f, 20f, p.muted, weight = 600, maxWidth = 300f)
        data.stats.getOrNull(4)?.sub?.let { sub ->
            text(sub, x + rw - 26f, y + 42f, 20f, p.heartLabel, weight = 600, align = Paint.Align.RIGHT, maxWidth = 360f)
        }
        val colW = (rw - 76f) / 2f
        val maxShare = data.zones.maxOfOrNull { it.share }?.coerceAtLeast(0.05f) ?: 1f
        data.zones.forEachIndexed { i, z ->
            val col = i % 2
            val row = i / 2
            val zx = x + 26f + col * (colW + 24f)
            val zy = y + 78f + row * 62f
            text(z.label, zx, zy, 22f, p.ink, weight = 600, maxWidth = colW * 0.5f)
            text("${z.time} (${z.percent}%)", zx + colW, zy, 21f, p.muted, weight = 600, align = Paint.Align.RIGHT, maxWidth = colW * 0.5f)
            val barY = zy + 12f
            canvas.drawRoundRect(RectF(zx, barY, zx + colW, barY + 12f), 6f, 6f, fillPaint(p.track))
            val fillW = (colW * (z.share / maxShare)).coerceAtLeast(if (z.percent > 0) 12f else 0f)
            if (fillW > 0f) {
                canvas.drawRoundRect(RectF(zx, barY, zx + fillW, barY + 12f), 6f, 6f, fillPaint(p.zoneColor(z.zone)))
            }
        }
    }

    private fun drawStackedZoneBar(zones: List<ShareZoneBar>, x: Float, y: Float, rw: Float, rh: Float) {
        canvas.drawRoundRect(RectF(x, y, x + rw, y + rh), rh / 2f, rh / 2f, fillPaint(p.track))
        val nonZero = zones.filter { it.share > 0f }
        if (nonZero.isEmpty()) return
        val clip = Path().apply { addRoundRect(RectF(x, y, x + rw, y + rh), rh / 2f, rh / 2f, Path.Direction.CW) }
        val save = canvas.save()
        canvas.clipPath(clip)
        var cur = x
        val gap = 4f
        val usable = (rw - gap * (nonZero.size - 1)).coerceAtLeast(0f)
        nonZero.forEachIndexed { i, z ->
            val wSeg = if (i == nonZero.lastIndex) (x + rw - cur).coerceAtLeast(0f) else usable * z.share
            canvas.drawRect(cur, y, cur + wSeg, y + rh, fillPaint(p.zoneColor(z.zone)))
            cur += wSeg + gap
        }
        canvas.restoreToCount(save)
    }

    private fun drawCompactSplitsCard(
        data: ShareCardData,
        x: Float,
        y: Float,
        rw: Float,
        rh: Float,
        compactHeight: Boolean = false,
    ) {
        card(x, y, rw, rh, r = 26f)
        text("SPLITS (${data.unitLabel.uppercase()})", x + 24f, y + 40f, 20f, p.muted, weight = 600, maxWidth = rw * 0.55f)
        data.fastestSplitLabel?.let {
            text("Best $it", x + rw - 24f, y + 40f, 20f, p.activeLabel, weight = 600, align = Paint.Align.RIGHT, maxWidth = rw * 0.45f)
        }
        val shown = data.splits.take(if (rw > 600f) 8 else 6)
        if (shown.isEmpty()) return
        val topPad = if (compactHeight) 56f else 66f
        val botPad = 38f
        val chartH = (rh - topPad - botPad).coerceAtLeast(32f)
        val areaW = rw - 48f
        val slotW = areaW / shown.size
        val barW = min(44f, slotW * 0.58f)
        val baseY = y + rh - botPad
        shown.forEachIndexed { i, sp ->
            val cx = x + 24f + i * slotW + slotW / 2f
            val bh = (chartH * sp.fraction).coerceAtLeast(12f)
            val col = if (sp.isFastest) p.active else p.body.withAlpha(0.75f)
            canvas.drawRoundRect(
                RectF(cx - barW / 2f, baseY - bh, cx + barW / 2f, baseY),
                8f, 8f, fillPaint(col),
            )
            text(sp.label, cx, y + rh - 14f, 18f, p.muted, weight = 600, align = Paint.Align.CENTER, maxWidth = slotW - 4f)
            if (rw > 600f || sp.isFastest) {
                text(sp.pace, cx, baseY - bh - 8f, 17f, if (sp.isFastest) p.activeLabel else p.muted, weight = 600, align = Paint.Align.CENTER, maxWidth = slotW)
            }
        }
    }

    private fun drawTelemetryChartCard(data: ShareCardData, x: Float, y: Float, rw: Float, rh: Float) {
        card(x, y, rw, rh, r = 28f)
        text("HEART RATE & SPEED", x + 26f, y + 42f, 20f, p.muted, weight = 600, maxWidth = 360f)
        var lx = x + rw - 26f
        if (data.speedSeries.size >= 2) {
            val sw = text("Speed", lx, y + 42f, 20f, p.activeLabel, weight = 600, align = Paint.Align.RIGHT, maxWidth = 120f)
            canvas.drawCircle(lx - sw - 12f, y + 35f, 6f, fillPaint(p.active))
            lx -= sw + 34f
        }
        if (data.heartSeries.size >= 2) {
            val hw = text("Heart bpm", lx, y + 42f, 20f, p.heartLabel, weight = 600, align = Paint.Align.RIGHT, maxWidth = 140f)
            canvas.drawCircle(lx - hw - 12f, y + 35f, 6f, fillPaint(p.heart))
        }

        if (data.heartSeries.size >= 2 || data.speedSeries.size >= 2) {
            drawTelemetryCurves(data, x + 26f, y + 70f, rw - 52f, rh - 118f, showLabels = true)
        } else {
            text(
                "No heart or speed samples for this session",
                x + rw / 2f, y + rh / 2f, 24f, p.muted, weight = 500, align = Paint.Align.CENTER, maxWidth = rw - 64f,
            )
            text(data.heroSub, x + rw / 2f, y + rh / 2f + 38f, 22f, p.ink, weight = 600, align = Paint.Align.CENTER, maxWidth = rw - 64f)
        }
    }

    private fun drawSplitsTableCard(data: ShareCardData, x: Float, y: Float, rw: Float, rh: Float) {
        card(x, y, rw, rh, r = 28f)
        text("SPLITS (${data.unitLabel.uppercase()})", x + 26f, y + 42f, 20f, p.muted, weight = 600, maxWidth = 300f)
        data.fastestSplitLabel?.let {
            text("Fastest $it", x + rw - 26f, y + 42f, 20f, p.activeLabel, weight = 600, align = Paint.Align.RIGHT, maxWidth = 300f)
        }

        if (data.splits.isEmpty()) {
            text("Distance splits will show on longer sessions", x + rw / 2f, y + rh / 2f, 24f, p.muted, weight = 500, align = Paint.Align.CENTER, maxWidth = rw - 64f)
            return
        }

        val cSplit = x + 26f
        val cPace = x + 130f
        val cHeart = x + 290f
        val cClimb = x + 410f
        val cBar = x + 530f
        val barW = x + rw - 26f - cBar

        val headY = y + 80f
        text("#", cSplit, headY, 18f, p.muted, weight = 600, maxWidth = 90f)
        text("PACE", cPace, headY, 18f, p.muted, weight = 600, maxWidth = 140f)
        text("HR", cHeart, headY, 18f, p.muted, weight = 600, maxWidth = 100f)
        text("CLIMB", cClimb, headY, 18f, p.muted, weight = 600, maxWidth = 100f)
        text("EFFORT", cBar, headY, 18f, p.muted, weight = 600, maxWidth = barW)

        val rowH = 38f
        val firstRowY = y + 120f
        data.splits.take(8).forEachIndexed { i, sp ->
            val ry = firstRowY + i * rowH
            val paceColor = if (sp.isFastest) p.activeLabel else p.ink
            text(sp.label, cSplit, ry, 23f, p.muted, weight = 600, maxWidth = 96f)
            text(sp.pace, cPace, ry, 24f, paceColor, weight = 700, maxWidth = 148f)
            text(sp.bpm ?: RunFormat.NONE, cHeart, ry, 23f, if (sp.bpm != null) p.heartLabel else p.muted, weight = 600, maxWidth = 108f)
            text(sp.climb ?: RunFormat.NONE, cClimb, ry, 22f, p.muted, weight = 500, maxWidth = 108f)

            val trackY = ry - 13f
            canvas.drawRoundRect(RectF(cBar, trackY, cBar + barW, trackY + 12f), 6f, 6f, fillPaint(p.track))
            val fillW = (barW * sp.fraction).coerceAtLeast(14f)
            canvas.drawRoundRect(
                RectF(cBar, trackY, cBar + fillW, trackY + 12f),
                6f, 6f, fillPaint(if (sp.isFastest) p.active else p.body),
            )
        }
    }

    private fun drawNoteOrHighlightsCard(data: ShareCardData, x: Float, y: Float, rw: Float, rh: Float) {
        card(x, y, rw, rh, r = 26f)
        val tight = rh < 160f
        if (data.note != null) {
            text("SESSION NOTE", x + 26f, y + (if (tight) 36f else 40f), 20f, p.muted, weight = 600, maxWidth = 300f)
            drawWrappedText(
                data.note,
                x + 26f,
                y + (if (tight) 72f else 82f),
                rw - 52f,
                maxLines = if (tight) 2 else 3,
                size = if (tight) 23f else 25f,
                color = p.ink,
                lineHeight = if (tight) 30f else 34f,
            )
        } else {
            text("SESSION HIGHLIGHTS", x + 26f, y + (if (tight) 36f else 40f), 20f, p.muted, weight = 600, maxWidth = 360f)
            val items = buildList {
                data.feeling?.let { add("Effort felt $it") }
                data.badges.forEach { add(it) }
                data.stats.getOrNull(3)?.sub?.let { add(it) }
                add(data.heroSub)
            }.take(if (tight) 2 else 3)
            val step = if (tight) 32f else 36f
            val base = if (tight) 74f else 84f
            items.forEachIndexed { i, item ->
                text("•  $item", x + 26f, y + base + i * step, if (tight) 22f else 24f, p.ink, weight = 500, maxWidth = rw - 52f)
            }
        }
    }

    private fun drawWrappedText(
        s: String,
        x: Float,
        firstBaselineY: Float,
        maxWidth: Float,
        maxLines: Int,
        size: Float,
        color: Int,
        lineHeight: Float,
    ) {
        val paint = makePaint(color, size, 500)
        val words = s.replace('\n', ' ').split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return
        val lines = mutableListOf<String>()
        var current = StringBuilder()
        var index = 0
        while (index < words.size && lines.size < maxLines) {
            val word = words[index]
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth) {
                current = StringBuilder(candidate)
                index++
            } else if (current.isEmpty()) {
                lines += fitText(word, paint, maxWidth, 1f)
                index++
            } else {
                lines += current.toString()
                current = StringBuilder()
            }
        }
        if (current.isNotEmpty() && lines.size < maxLines) {
            lines += current.toString()
        }
        if (index < words.size && lines.isNotEmpty()) {
            val last = lines.last()
            lines[lines.lastIndex] = fitText("$last…", paint, maxWidth, 1f)
        }
        lines.forEachIndexed { i, line ->
            canvas.drawText(line, x, firstBaselineY + i * lineHeight, paint)
        }
    }
}
