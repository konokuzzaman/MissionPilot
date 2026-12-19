package com.missionpilot.app

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class ChartSeries(val label: String, val color: Color, val values: List<Float>)

/**
 * Simple line chart. x = time in seconds (same for all series), y auto-scaled
 * unless yMin / yMax are given. An optional dashed threshold line.
 */
@Composable
fun LineChart(
    timesSec: List<Float>,
    series: List<ChartSeries>,
    unit: String,
    yMin: Float? = null,
    yMax: Float? = null,
    threshold: Float? = null,
    thresholdLabel: String = "",
    height: Int = 170
) {
    if (timesSec.size < 2) {
        Text("Not enough data", color = Pal.Muted, fontSize = 12.sp)
        return
    }
    val all = series.flatMap { it.values }
    var lo = yMin ?: (all.minOrNull() ?: 0f)
    var hi = yMax ?: (all.maxOrNull() ?: 1f)
    if (threshold != null) { lo = minOf(lo, threshold); hi = maxOf(hi, threshold) }
    if (hi - lo < 1e-3f) { hi += 1f; lo -= 1f }
    val pad = (hi - lo) * 0.08f
    if (yMin == null) lo -= pad
    if (yMax == null) hi += pad
    val tMax = timesSec.last().coerceAtLeast(0.1f)

    Column {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(height.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Pal.Bg)
        ) {
            val left = 40.dp.toPx(); val right = 8.dp.toPx(); val top = 8.dp.toPx(); val bottom = 20.dp.toPx()
            val w = size.width - left - right
            val h = size.height - top - bottom
            fun xOf(t: Float) = left + (t / tMax) * w
            fun yOf(v: Float) = top + (1f - (v - lo) / (hi - lo)) * h

            val paint = Paint().apply {
                color = Pal.Muted.toArgb(); textSize = 9.sp.toPx(); isAntiAlias = true
            }
            // grid + y labels
            for (i in 0..4) {
                val v = lo + (hi - lo) * i / 4f
                val y = yOf(v)
                drawLine(Pal.Line.copy(alpha = 0.6f), Offset(left, y), Offset(left + w, y), 1f)
                paint.textAlign = Paint.Align.RIGHT
                drawContext.canvas.nativeCanvas.drawText(fmtNum(v), left - 4.dp.toPx(), y + 3.dp.toPx(), paint)
            }
            // x labels
            paint.textAlign = Paint.Align.CENTER
            for (i in 0..4) {
                val t = tMax * i / 4f
                drawContext.canvas.nativeCanvas.drawText("%.0fs".format(t), xOf(t), size.height - 5.dp.toPx(), paint)
            }
            // threshold
            if (threshold != null) {
                val y = yOf(threshold)
                drawLine(Pal.Bad, Offset(left, y), Offset(left + w, y), 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
                paint.textAlign = Paint.Align.RIGHT
                paint.color = Pal.Bad.toArgb()
                drawContext.canvas.nativeCanvas.drawText(thresholdLabel, left + w - 2.dp.toPx(), y - 3.dp.toPx(), paint)
            }
            // series (downsampled to at most ~400 points)
            series.forEach { s ->
                val n = minOf(s.values.size, timesSec.size)
                if (n < 2) return@forEach
                val step = maxOf(1, n / 400)
                val p = Path()
                var first = true
                var i = 0
                while (i < n) {
                    val x = xOf(timesSec[i]); val y = yOf(s.values[i].coerceIn(lo, hi))
                    if (first) { p.moveTo(x, y); first = false } else p.lineTo(x, y)
                    i += step
                }
                drawPath(p, s.color, style = Stroke(2.dp.toPx()))
            }
        }
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            series.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(width = 12.dp, height = 3.dp).background(s.color))
                    Spacer(Modifier.width(4.dp))
                    Text(s.label, color = Pal.Muted, fontSize = 11.sp)
                }
            }
            Text(unit, color = Pal.Muted, fontSize = 11.sp)
        }
    }
}

private fun fmtNum(v: Float): String =
    if (kotlin.math.abs(v) >= 100f) "%.0f".format(v) else if (kotlin.math.abs(v) >= 10f) "%.1f".format(v) else "%.2f".format(v)

/** Coloured strip showing which phase the rover was in over time. */
@Composable
fun PhaseStrip(samples: List<Sample>, durationMs: Long) {
    val colors = listOf(Pal.Accent2, Pal.Accent, Pal.Purple, Pal.Muted)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(22.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Pal.Bg)
        ) {
            if (samples.size < 2 || durationMs <= 0) return@Canvas
            for (i in 0 until samples.size - 1) {
                val x0 = samples[i].tMs.toFloat() / durationMs * size.width
                val x1 = samples[i + 1].tMs.toFloat() / durationMs * size.width
                drawRect(colors[samples[i].phase.coerceIn(0, 3)], Offset(x0, 0f), Size(maxOf(1f, x1 - x0), size.height))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Phase.names.forEachIndexed { i, n ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(RoundedCornerShape(2.dp)).background(colors[i]))
                    Spacer(Modifier.width(4.dp))
                    Text(n, color = Pal.Muted, fontSize = 11.sp)
                }
            }
        }
    }
}

/** Horizontal bars: share of time in each phase. */
@Composable
fun PhaseBars(times: LongArray) {
    val total = times.sum().coerceAtLeast(1L)
    val colors = listOf(Pal.Accent2, Pal.Accent, Pal.Purple, Pal.Muted)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Phase.names.forEachIndexed { i, n ->
            val frac = times[i].toFloat() / total
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(n, color = Pal.Text, fontSize = 12.sp, modifier = Modifier.width(92.dp))
                Box(
                    Modifier
                        .weight(1f)
                        .height(14.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(Pal.Bg)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(frac.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(7.dp))
                            .background(colors[i])
                    )
                }
                Text(
                    "%.0f s  (%.0f%%)".format(times[i] / 1000f, frac * 100f),
                    color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 8.dp).width(92.dp)
                )
            }
        }
    }
}

/** Waypoint timeline: one dot per planned marker, green when reached, with the time. */
@Composable
fun WaypointTimeline(planned: List<Int>, hits: List<WaypointHit>) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        planned.forEachIndexed { i, id ->
            val hit = hits.getOrNull(i)
            val col = if (hit != null) Pal.Good else Pal.Line
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(70.dp)) {
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(17.dp)).background(col),
                    contentAlignment = Alignment.Center
                ) {
                    Text("$id", color = if (hit != null) Color.Black else Pal.Muted, fontSize = 14.sp)
                }
                Text(
                    if (hit != null) "%.1f s".format(hit.tMs / 1000f) else "not reached",
                    color = if (hit != null) Pal.Text else Pal.Muted, fontSize = 11.sp
                )
                if (hit != null) Text(hit.how, color = Pal.Muted, fontSize = 9.sp)
            }
            if (i < planned.size - 1) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(3.dp)
                        .background(if (hits.size > i + 1) Pal.Good else Pal.Line)
                )
            }
        }
    }
}
