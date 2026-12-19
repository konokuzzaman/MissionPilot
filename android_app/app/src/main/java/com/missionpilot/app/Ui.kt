package com.missionpilot.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min
import kotlin.math.sqrt

// ======================================================================
// Theme
// ======================================================================

object Pal {
    val Bg = Color(0xFF0B1220)
    val Surface = Color(0xFF131D31)
    val Surface2 = Color(0xFF1B2741)
    val Line = Color(0xFF2A3956)
    val Text = Color(0xFFE6EDF3)
    val Muted = Color(0xFF8B9BB4)
    val Accent = Color(0xFF4FC3F7)
    val Accent2 = Color(0xFFFFB74D)
    val Good = Color(0xFF4CAF50)
    val Warn = Color(0xFFFFA726)
    val Bad = Color(0xFFEF5350)
    val Purple = Color(0xFFB388FF)
}

val AppColors = darkColorScheme(
    primary = Pal.Accent,
    onPrimary = Color(0xFF00121C),
    secondary = Pal.Accent2,
    background = Pal.Bg,
    onBackground = Pal.Text,
    surface = Pal.Surface,
    onSurface = Pal.Text,
    surfaceVariant = Pal.Surface2,
    onSurfaceVariant = Pal.Muted,
    error = Pal.Bad,
    outline = Pal.Line
)

fun stateColor(state: Int): Color = when (state) {
    0 -> Pal.Good
    1 -> Pal.Warn
    else -> Pal.Bad
}

/** Rough charge level of a 3S Li-ion pack (9.9 V empty, 12.6 V full). */
fun batteryPercent(v: Float): Int = (((v - 9.9f) / (12.6f - 9.9f)) * 100f).toInt().coerceIn(0, 100)

// ======================================================================
// Building blocks
// ======================================================================

@Composable
fun Panel(modifier: Modifier = Modifier, title: String? = null, content: @Composable () -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Pal.Surface)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Pal.Text)
            content()
        }
    }
}

@Composable
fun StatusChip(label: String, color: Color, onClick: (() -> Unit)? = null) {
    val m = Modifier
        .clip(RoundedCornerShape(50))
        .background(color.copy(alpha = 0.16f))
        .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(50))
        .let { if (onClick != null) it.clickable { onClick() } else it }
        .padding(horizontal = 10.dp, vertical = 5.dp)
    Row(m, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(label, color = Pal.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun PillButton(
    text: String,
    color: Color = Pal.Accent,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = true,
    onClick: () -> Unit
) {
    val c = if (enabled) color else Pal.Line
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (filled) c else Color.Transparent)
            .border(1.5.dp, c, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = if (filled) Color(0xFF0B1220) else c,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            textAlign = TextAlign.Center
        )
    }
}

/** Big round emergency stop. */
@Composable
fun StopButton(size: Dp = 84.dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.radialGradient(listOf(Color(0xFFFF6B6B), Color(0xFFC62828))))
            .border(3.dp, Color(0x55FFFFFF), CircleShape)
            .pointerInput(Unit) { detectTapGestures(onPress = { onClick() }) },
        contentAlignment = Alignment.Center
    ) {
        Text("STOP", color = Color.White, fontWeight = FontWeight.Black, fontSize = 18.sp)
    }
}

/** Arc gauge, 240 degrees. */
@Composable
fun Gauge(
    label: String,
    valueText: String,
    fraction: Float,
    color: Color,
    modifier: Modifier = Modifier,
    sub: String? = null
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(74.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val sw = 7.dp.toPx()
                val d = min(size.width, size.height) - sw
                val tl = Offset((size.width - d) / 2, (size.height - d) / 2)
                drawArc(Pal.Line, 150f, 240f, false, tl, Size(d, d), style = Stroke(sw, cap = StrokeCap.Round))
                drawArc(color, 150f, 240f * fraction.coerceIn(0f, 1f), false, tl, Size(d, d),
                    style = Stroke(sw, cap = StrokeCap.Round))
            }
            Text(valueText, color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
        Text(label, color = Pal.Muted, fontSize = 11.sp)
        if (sub != null) Text(sub, color = color, fontSize = 10.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun TelemetryGauges(t: Telemetry, fresh: Boolean) {
    val bp = batteryPercent(t.batteryV)
    val bc = if (!fresh) Pal.Muted else if (t.batteryV < 10.5f) Pal.Bad else if (t.batteryV < 11.1f) Pal.Warn else Pal.Good
    fun distColor(d: Float) = if (!fresh) Pal.Muted else if (d < 10f) Pal.Bad else if (d < 50f) Pal.Warn else Pal.Good
    fun distText(d: Float) = if (!fresh) "--" else if (d >= 249f) "far" else "%.0f".format(d)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        Gauge("Battery", if (fresh) "%.1fV".format(t.batteryV) else "--", bp / 100f, bc, sub = if (fresh) "$bp%" else null)
        Gauge("Left", distText(t.usLeftCm), 1f - (t.usLeftCm / 250f).coerceIn(0f, 1f), distColor(t.usLeftCm), sub = "cm")
        Gauge("Right", distText(t.usRightCm), 1f - (t.usRightCm / 250f).coerceIn(0f, 1f), distColor(t.usRightCm), sub = "cm")
        Gauge("Turn", if (fresh) "%.0f".format(t.gyroZ) else "--", (kotlin.math.abs(t.gyroZ) / 180f), Pal.Purple, sub = "deg/s")
    }
}

/** State banner with an Unlock action. */
@Composable
fun StateBanner(t: Telemetry, fresh: Boolean, onUnlock: () -> Unit) {
    val (title, msg) = when {
        !fresh -> "NO DATA" to "No telemetry from the rover"
        t.state == 0 -> "READY" to "Rover accepts commands"
        t.state == 1 -> "SAFE STOP" to "Obstacle closer than 10 cm. Back up or turn."
        else -> "WAITING" to "Waiting for commands from the app"
    }
    val c = if (!fresh) Pal.Muted else stateColor(t.state)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.copy(alpha = 0.14f))
            .border(1.dp, c.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = c, fontWeight = FontWeight.Black, fontSize = 16.sp)
            Text(msg, color = Pal.Muted, fontSize = 12.sp)
        }
        if (fresh && t.state != 0) PillButton("Unlock", c, filled = false) { onUnlock() }
    }
}

/**
 * Virtual joystick. Reports x (turn) and y (throttle, up = +1) in -1..1.
 * Releasing returns to the centre and reports (0, 0).
 */
@Composable
fun Joystick(size: Dp = 220.dp, enabled: Boolean = true, onMove: (Float, Float) -> Unit) {
    var knob by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.radialGradient(listOf(Pal.Surface2, Pal.Bg)))
            .border(2.dp, if (enabled) Pal.Accent.copy(alpha = 0.5f) else Pal.Line, CircleShape)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val radius = this.size.width / 2f
                val maxR = radius * 0.72f
                fun update(p: Offset) {
                    var v = p - Offset(radius, radius)
                    val len = sqrt(v.x * v.x + v.y * v.y)
                    if (len > maxR) v = v * (maxR / len)
                    knob = v
                    onMove(v.x / maxR, -v.y / maxR)
                }
                detectDragGestures(
                    onDragStart = { update(it) },
                    onDragEnd = { knob = Offset.Zero; onMove(0f, 0f) },
                    onDragCancel = { knob = Offset.Zero; onMove(0f, 0f) },
                    onDrag = { change, _ -> update(change.position) }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(this.size.width / 2, this.size.height / 2)
            val r = this.size.width / 2
            drawCircle(Pal.Line, r * 0.72f, c, style = Stroke(1.5.dp.toPx()))
            drawLine(Pal.Line, Offset(c.x, c.y - r * 0.72f), Offset(c.x, c.y + r * 0.72f), 1.dp.toPx())
            drawLine(Pal.Line, Offset(c.x - r * 0.72f, c.y), Offset(c.x + r * 0.72f, c.y), 1.dp.toPx())
            val kc = c + knob
            drawCircle(Brush.radialGradient(listOf(Color(0xFF81D4FA), Pal.Accent), center = kc, radius = r * 0.28f),
                r * 0.26f, kc)
            drawCircle(Color.White.copy(alpha = 0.35f), r * 0.26f, kc, style = Stroke(2.dp.toPx()))
        }
        Text("FWD", color = Pal.Muted, fontSize = 10.sp, modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
        Text("BACK", color = Pal.Muted, fontSize = 10.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
    }
}

/** Camera picture with ArUco overlay. */
@Composable
fun VideoView(
    frame: VideoFrame?,
    markers: List<Marker>,
    targetId: Int?,
    status: String,
    modifier: Modifier = Modifier,
    overlay: @Composable () -> Unit = {}
) {
    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(4f / 3f)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black)
    ) {
        if (frame == null) {
            Column(
                Modifier.fillMaxSize().padding(20.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("📷", fontSize = 34.sp)
                Spacer(Modifier.height(8.dp))
                Text(status, color = Pal.Muted, fontSize = 13.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
                Text("Phone Wi-Fi: MissionPilot-CAM  (password missionpilot)", color = Pal.Muted, fontSize = 11.sp,
                    textAlign = TextAlign.Center)
            }
        } else {
            val w = frame.bitmap.width.toFloat()
            val h = frame.bitmap.height.toFloat()
            Image(frame.bitmap.asImageBitmap(), "Camera", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            Canvas(Modifier.fillMaxSize()) {
                val sx = this.size.width / w
                val sy = this.size.height / h
                markers.forEach { m ->
                    val c = m.corners
                    val p = Path().apply {
                        moveTo(c[0] * sx, c[1] * sy); lineTo(c[2] * sx, c[3] * sy)
                        lineTo(c[4] * sx, c[5] * sy); lineTo(c[6] * sx, c[7] * sy); close()
                    }
                    val col = if (m.id == targetId) Pal.Good else Pal.Accent2
                    drawPath(p, col, style = Stroke(3.dp.toPx()))
                    drawCircle(col, 4.dp.toPx(), Offset(m.cx * sx, m.cy * sy))
                }
                drawLine(Color.White.copy(alpha = 0.25f), Offset(this.size.width / 2, 0f),
                    Offset(this.size.width / 2, this.size.height), 1.dp.toPx())
            }
            Row(
                Modifier.align(Alignment.TopStart).padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                markers.forEach { m ->
                    val col = if (m.id == targetId) Pal.Good else Pal.Accent2
                    Text(
                        "ID ${m.id}",
                        color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(col)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
        overlay()
    }
}

@Composable
fun SmallLabel(text: String, color: Color = Pal.Muted) = Text(text, color = color, fontSize = 12.sp)

@Composable
fun KeyValue(k: String, v: String, color: Color = Pal.Text, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Pal.Surface2)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(v, color = color, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(k, color = Pal.Muted, fontSize = 11.sp)
    }
}
