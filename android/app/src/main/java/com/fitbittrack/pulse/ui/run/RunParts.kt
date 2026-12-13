package com.fitbittrack.pulse.ui.run

import androidx.compose.ui.draw.alpha
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fitbittrack.pulse.run.GeoPoint
import com.fitbittrack.pulse.run.Zone
import com.fitbittrack.pulse.ui.theme.PulseTheme
import kotlin.math.cos

/** Icons only the run screens need, drawn like the rest of Pulse's. */
object RunIcons {
    private fun icon(d: String): ImageVector = ImageVector.Builder("run", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString(d).toNodes(), stroke = SolidColor(Color.Black), strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()

    val Lock = icon("M7 11h10a2 2 0 0 1 2 2v5a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2v-5a2 2 0 0 1 2-2z M8 11V8a4 4 0 0 1 8 0v3")
    val Map = icon("M9 4L3 6v14l6-2 6 2 6-2V4l-6 2-6-2z M9 4v14 M15 6v14")
    val Numbers = icon("M5 5h5v5H5z M14 5h5v5h-5z M5 14h5v5H5z M14 14h5v5h-5z")
    val Voice = icon("M5 10v4h3l5 4V6l-5 4H5z M16.5 9a4 4 0 0 1 0 6")
    val VoiceOff = icon("M5 10v4h3l5 4V6l-5 4H5z M17 10l4 4 M21 10l-4 4")
    val Walk = icon("M13 3a2 2 0 1 0 0 4a2 2 0 1 0 0-4z M11 21l2-6-2-3v-4l-3 2v3 M11 8l3 3 3 1 M13 15l2 6")
    val Treadmill = icon("M4 18h13a2 2 0 0 0 0-4H4a2 2 0 0 0 0 4z M17 14l3-9h-4 M9 4a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3z M8 14l2-4 3 2")
}

/**
 * A number whose digits roll upward when they change; only the changed ones move. A screen reader hears the
 * whole value. Phones with animations switched off get a plain change (Compose follows that setting).
 */
@Composable
fun RollingNumber(value: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, label: String = value) {
    // Digits are read left to right in every language.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier.clearAndSetSemantics { contentDescription = label }) {
        // Never seen: animated digits report no text baseline, and numbers beside labels line up by it.
        Text(value, style = style, maxLines = 1, softWrap = false, modifier = Modifier.alpha(0f))
        Row {
            value.forEachIndexed { i, ch ->
                // Counted from the right, so a new digit in front does not make all of them jump.
                key(value.length - i) {
                    AnimatedContent(
                        targetState = ch,
                        transitionSpec = { (slideInVertically(tween(320)) { it } + fadeIn(tween(320))) togetherWith (slideOutVertically(tween(320)) { -it } + fadeOut(tween(200))) },
                        label = "digit",
                    ) { c -> Text(c.toString(), style = style, color = color, maxLines = 1, softWrap = false) }
                }
            }
        }
        }
    }
}

/** The one big number of a screen, as large as fits. */
@Composable
fun HeroNumber(value: String, unit: String, color: Color = MaterialTheme.colorScheme.onSurface, max: Float = 96f) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val fit = minOf(max, maxWidth.value / (value.length.coerceAtLeast(1) * 0.62f) / LocalDensity.current.fontScale)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            RollingNumber(value, TextStyle(fontSize = fit.sp, lineHeight = (fit * 1.1f).sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum", letterSpacing = (-1).sp), color, label = "$value $unit")
            Text(unit, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

/** A small number with its name, one of two or three in a row. */
@Composable
fun RowScope.Stat(name: String, value: String, unit: String = "", color: Color = MaterialTheme.colorScheme.onSurface, extra: @Composable ColumnScope.() -> Unit = {}) {
    Column(Modifier.weight(1f).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        BoxWithConstraints(contentAlignment = Alignment.Center) {
            val fit = minOf(30f, maxWidth.value / (value.length.coerceAtLeast(1) * 0.64f) / LocalDensity.current.fontScale)
            RollingNumber(value, TextStyle(fontSize = fit.sp, lineHeight = (fit * 1.2f).sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"), color, label = "$name $value $unit")
        }
        if (unit.isNotEmpty()) Text(unit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        extra()
    }
}

@Composable
fun StatRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)

@Composable
fun zoneColor(zone: Zone): Color = when (zone) {
    Zone.Light -> PulseTheme.colors.sleep
    Zone.Moderate -> PulseTheme.colors.active
    Zone.Vigorous -> PulseTheme.colors.move
    Zone.Peak -> PulseTheme.colors.heart
}

/** Four blocks, the current heart zone filled. */
@Composable
fun ZoneBar(zone: Zone?, modifier: Modifier = Modifier) {
    val off = PulseTheme.colors.track
    val colors = Zone.entries.map { zoneColor(it) }
    Row(modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Zone.entries.forEachIndexed { i, z -> Box(Modifier.weight(1f).height(5.dp).clip(CircleShape).background(if (z == zone) colors[i] else off)) }
    }
}

/** A round button with an icon; the touch area is never smaller than the icon's circle. */
@Composable
fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit, size: Dp = 60.dp, fill: Color = MaterialTheme.colorScheme.surfaceContainerHigh, tint: Color = MaterialTheme.colorScheme.onSurface) {
    Box(
        Modifier.size(size).clip(CircleShape).background(fill).clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(size * 0.4f)) }
}

/** The big filled button. */
@Composable
fun BigButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, fill: Color = PulseTheme.colors.active, ink: Color = Color(0xFF0B1018), enabled: Boolean = true) {
    Box(
        modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(30.dp)).background(if (enabled) fill else MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = MaterialTheme.typography.titleLarge, color = if (enabled) ink else MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center) }
}

/** A choice that is on or off, as a small rounded pill. */
@Composable
fun Choice(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.heightIn(min = 48.dp).clip(CircleShape)
            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(role = Role.RadioButton, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
    }
}

/** The route as a line, scaled to fill the space. Used where there is no street map. */
@Composable
fun RouteSketch(route: List<List<GeoPoint>>, modifier: Modifier = Modifier, color: Color = PulseTheme.colors.body) {
    val end = MaterialTheme.colorScheme.onSurface
    Canvas(modifier.clearAndSetSemantics { contentDescription = "Your route" }) {
        val all = route.flatten()
        if (all.isEmpty()) return@Canvas
        // Degrees east are shorter than degrees north away from the equator.
        val squeeze = cos(Math.toRadians(all.first().lat))
        val xs = all.map { it.lon * squeeze }
        val ys = all.map { -it.lat }
        val minX = xs.min()
        val minY = ys.min()
        val w = (xs.max() - minX).coerceAtLeast(1e-6)
        val h = (ys.max() - minY).coerceAtLeast(1e-6)
        val pad = 24.dp.toPx()
        val scale = minOf((size.width - 2 * pad) / w, (size.height - 2 * pad) / h)
        val dx = (size.width - w * scale) / 2
        val dy = (size.height - h * scale) / 2
        fun at(p: GeoPoint) = Offset((dx + (p.lon * squeeze - minX) * scale).toFloat(), (dy + (-p.lat - minY) * scale).toFloat())
        route.forEach { part ->
            val path = Path()
            part.forEachIndexed { i, p -> at(p).let { if (i == 0) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) } }
            drawPath(path, color, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        drawCircle(color, 7.dp.toPx(), at(all.first()))
        drawCircle(end, 7.dp.toPx(), at(all.last()))
    }
}
