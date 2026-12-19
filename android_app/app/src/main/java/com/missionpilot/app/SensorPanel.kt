package com.missionpilot.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private fun distText(d: Float, fresh: Boolean) = when {
    !fresh -> "--"
    d >= 249f -> "far"
    else -> "%.0f cm".format(d)
}

private fun distColor(d: Float, fresh: Boolean) = when {
    !fresh -> Pal.Muted
    d < STOP_CM -> Pal.Bad
    d < 50f -> Pal.Warn
    else -> Pal.Good
}

// ---------- ultrasonic ----------

private const val VIEW_MAX_CM = 150f
private const val STOP_CM = 10f

/** Short word for the distance card. */
private fun usValue(d: Float, st: Int, fresh: Boolean) = when {
    !fresh -> "--"
    st == 2 -> "ERROR"
    st == 1 || d >= 249f -> "clear"
    else -> "%.0f cm".format(d)
}

private fun usColor(d: Float, st: Int, fresh: Boolean) = when {
    !fresh -> Pal.Muted
    st == 2 -> Pal.Bad
    st == 1 || d >= 249f -> Pal.Good
    d < STOP_CM -> Pal.Bad
    d < 50f -> Pal.Warn
    else -> Pal.Good
}

/** One line explaining what the sensor is doing. */
private fun usExplain(side: String, d: Float, st: Int, fresh: Boolean): Pair<String, Color> = when {
    !fresh -> "$side: no data" to Pal.Muted
    st == -1 -> "$side: ${distText(d, true)} (flash the new main hex to see sensor status)" to Pal.Muted
    st == 2 -> "$side: ECHO pin HIGH for over 1 second. Check the ECHO wire (left PB12, right PB11) and the sensor's 5V/GND." to Pal.Bad
    st == 1 -> "$side: no echo. Nothing within 2.5 m, or check TRIG, ECHO, 5V and GND if this never changes when you put your hand 20 cm in front." to Pal.Muted
    d < STOP_CM -> "$side: obstacle at %.0f cm. Inside the 10 cm stop zone, forward is blocked.".format(d) to Pal.Bad
    d < 50f -> "$side: obstacle at %.0f cm. Getting close.".format(d) to Pal.Warn
    else -> "$side: obstacle at %.0f cm. Working.".format(d) to Pal.Good
}

/** Top view: the rover at the bottom, a beam per sensor whose length is the distance. */
@Composable
private fun ObstacleView(t: Telemetry, fresh: Boolean) {
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(170.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Pal.Bg)
    ) {
        val w = size.width
        val h = size.height
        val roverW = w * 0.16f
        val roverH = h * 0.20f
        val roverTop = h - roverH - 6f
        val cx = w / 2f
        val usable = roverTop - 10f                     // pixels for VIEW_MAX_CM
        fun cmToPx(cm: Float) = (cm.coerceIn(0f, VIEW_MAX_CM) / VIEW_MAX_CM) * usable

        // range rings every 50 cm and the 10 cm stop line (10 cm)
        for (r in listOf(50f, 100f, 150f)) {
            val y = roverTop - cmToPx(r)
            drawLine(Pal.Line, Offset(0f, y), Offset(w, y), strokeWidth = 1.5f)
        }
        val stopY = roverTop - cmToPx(STOP_CM)
        drawLine(Pal.Bad.copy(alpha = 0.7f), Offset(0f, stopY), Offset(w, stopY), strokeWidth = 2f)

        // beams
        fun beam(x0: Float, d: Float, st: Int) {
            val col = usColor(d, st, fresh)
            val len = if (!fresh || st == 2) usable * 0.25f else cmToPx(d)
            val beamHalf = w * 0.07f
            val y0 = roverTop
            val y1 = roverTop - len
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(x0, y0)
                lineTo(x0 - beamHalf, y1)
                lineTo(x0 + beamHalf, y1)
                close()
            }
            drawPath(path, col.copy(alpha = 0.28f))
            // obstacle wall at the end of the beam (only when something was really seen)
            if (fresh && st != 1 && st != 2 && d < 249f) {
                drawLine(col, Offset(x0 - beamHalf, y1), Offset(x0 + beamHalf, y1), strokeWidth = 7f, cap = StrokeCap.Round)
            }
        }
        beam(cx - roverW * 0.32f, t.usLeftCm, t.usLeftStatus)
        beam(cx + roverW * 0.32f, t.usRightCm, t.usRightStatus)

        // rover body
        drawRoundRect(
            Pal.Accent, topLeft = Offset(cx - roverW / 2f, roverTop),
            size = Size(roverW, roverH), cornerRadius = CornerRadius(10f, 10f)
        )
    }
}

// ---------- gyro ----------

private fun imuText(st: Int, fresh: Boolean): Pair<String, Color> = when {
    !fresh -> "--" to Pal.Muted
    st == -1 -> "old firmware" to Pal.Muted
    st == 0 -> "NOT FOUND" to Pal.Bad
    st == 1 -> "calibrating" to Pal.Warn
    st == 2 -> "OK" to Pal.Good
    st == 3 -> "LOST" to Pal.Bad
    else -> "?" to Pal.Muted
}

/** Small compass: the needle shows where the rover points compared with power-on. */
@Composable
private fun HeadingDial(headingDeg: Int, active: Boolean) {
    Canvas(Modifier.size(84.dp)) {
        val r = size.minDimension / 2f - 4f
        val c = Offset(size.width / 2f, size.height / 2f)
        drawCircle(Pal.Bg, r, c)
        drawCircle(Pal.Line, r, c, style = Stroke(width = 3f))
        // tick at the power-on direction (top)
        drawLine(Pal.Muted, Offset(c.x, c.y - r), Offset(c.x, c.y - r + 10f), strokeWidth = 3f)
        if (active) {
            // + heading = turned left = needle rotates counter-clockwise
            val a = Math.toRadians((-90.0 - headingDeg))
            val tip = Offset(c.x + (r - 8f) * cos(a).toFloat(), c.y + (r - 8f) * sin(a).toFloat())
            drawLine(Pal.Purple, c, tip, strokeWidth = 6f, cap = StrokeCap.Round)
        }
        drawCircle(Pal.Text, 5f, c)
    }
}

/** Live sensor readings with 30-second charts. compact = numbers and motor bars only. */
@Composable
fun SensorPanel(vm: RoverViewModel, compact: Boolean = false) {
    val t by vm.link.telemetry.collectAsStateWithLifecycle()
    val hist by vm.history.collectAsStateWithLifecycle()
    val raw by vm.link.raw.collectAsStateWithLifecycle()
    val now = rememberNow()
    val fresh = t.receivedAtMs > 0 && now - t.receivedAtMs < 1000
    val last = hist.lastOrNull()
    val rate = if (hist.size >= 2) {
        val span = (hist.last().tMs - hist.first().tMs).coerceAtLeast(1L)
        (hist.size - 1) * 1000f / span
    } else 0f

    Panel(title = "Live sensors") {
        if (!fresh) SmallLabel("No data from the rover. Connect Bluetooth and turn the rover on.", Pal.Warn)

        // ---- Ultrasonic ----
        Text("Obstacles (ultrasonic)", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyValue("left sensor", usValue(t.usLeftCm, t.usLeftStatus, fresh), usColor(t.usLeftCm, t.usLeftStatus, fresh), Modifier.weight(1f))
            KeyValue("right sensor", usValue(t.usRightCm, t.usRightStatus, fresh), usColor(t.usRightCm, t.usRightStatus, fresh), Modifier.weight(1f))
            val blocked = fresh && t.state == 1
            KeyValue("forward", if (!fresh) "--" else if (blocked) "BLOCKED" else "free", if (!fresh) Pal.Muted else if (blocked) Pal.Bad else Pal.Good, Modifier.weight(1f))
        }
        if (!compact) {
            ObstacleView(t, fresh)
            SmallLabel("Lines: 50 / 100 / 150 cm. Red line = 10 cm stop zone. Beams show up to 150 cm, the sensors measure up to 250 cm.")
        }
        usExplain("Left", t.usLeftCm, t.usLeftStatus, fresh).let { (txt, col) -> SmallLabel(txt, col) }
        usExplain("Right", t.usRightCm, t.usRightStatus, fresh).let { (txt, col) -> SmallLabel(txt, col) }

        // ---- Gyro ----
        Text("Gyro (MPU6050)", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        val (imuS, imuC) = imuText(t.imuStatus, fresh)
        val gyroLive = fresh && (t.imuStatus == 2 || t.imuStatus == -1)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KeyValue("status", imuS, imuC, Modifier.weight(1f))
                    KeyValue(
                        "turn rate (+ = left)", if (gyroLive) "%.1f °/s".format(t.gyroZ) else "--",
                        if (gyroLive && abs(t.gyroZ) > 20f) Pal.Purple else if (gyroLive) Pal.Text else Pal.Muted, Modifier.weight(1f)
                    )
                }
                KeyValue(
                    "heading (0 = start direction, + = left)",
                    if (fresh && t.imuStatus == 2) "${t.headingDeg}°" else "--",
                    if (fresh && t.imuStatus == 2) Pal.Text else Pal.Muted
                )
            }
            if (!compact) HeadingDial(t.headingDeg, fresh && t.imuStatus == 2)
        }
        when {
            !fresh -> {}
            (t.imuStatus == 0 || t.imuStatus == 3) && raw.i2cDiag >= 10 -> SmallLabel("Gyro not answering. " + i2cDiagText(raw.i2cDiag), Pal.Bad)
            t.imuStatus == 0 -> SmallLabel("Gyro not answering. Check: VCC to 3.3V (a GY-521 board can also use 5V), GND, SCL to PB8, SDA to PB9 (not swapped). The rover retries every second, so it shows OK as soon as the wiring is right.", Pal.Bad)
            t.imuStatus == 3 -> SmallLabel("Gyro stopped answering. A wire came loose (SCL PB8 / SDA PB9 / power). Driving still works, without straight-line help.", Pal.Bad)
            t.imuStatus == 1 -> SmallLabel("Keep the rover still for 2 seconds.", Pal.Warn)
            t.imuStatus == -1 -> SmallLabel("This is the old firmware. Flash the new main hex to see the gyro status and heading.", Pal.Muted)
        }

        // ---- Battery ----
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val bc = if (!fresh) Pal.Muted else if (t.batteryV < 10.5f) Pal.Bad else if (t.batteryV < 11.1f) Pal.Warn else Pal.Good
            KeyValue("battery", if (fresh) "%.2f V".format(t.batteryV) else "--", bc, Modifier.weight(1f))
            KeyValue("charge", if (fresh) "${batteryPercent(t.batteryV)}%" else "--", bc, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyValue("rover state", if (fresh) t.stateName else "--", if (fresh) stateColor(t.state) else Pal.Muted, Modifier.weight(1f))
            KeyValue("data rate", if (fresh) "%.0f /s".format(rate) else "--", Pal.Text, Modifier.weight(1f))
            KeyValue("cmds OK / bad", "${t.rxOk} / ${t.rxBad}", if (t.rxBad > 0) Pal.Warn else Pal.Text, Modifier.weight(1f))
        }

        Text("Motor commands", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        MotorBar("Left", last?.cmdLeft ?: vm.link.leftCommand)
        MotorBar("Right", last?.cmdRight ?: vm.link.rightCommand)

        if (!compact && hist.size >= 2) {
            val t0 = hist.first().tMs
            val times = hist.map { (it.tMs - t0) / 1000f }
            Text("Distance (last 30 s)", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            LineChart(times, listOf(
                ChartSeries("Left", Pal.Accent, hist.map { it.usL.coerceAtMost(150f) }),
                ChartSeries("Right", Pal.Accent2, hist.map { it.usR.coerceAtMost(150f) })
            ), "cm (max 150 shown)", yMin = 0f, yMax = 150f, threshold = STOP_CM, thresholdLabel = "stop 10 cm", height = 150)
            Text("Turning rate (gyro)", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            LineChart(times, listOf(ChartSeries("Gyro Z", Pal.Purple, hist.map { it.gyroZ })), "deg/s", height = 130)
            Text("Battery", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            LineChart(times, listOf(ChartSeries("Pack", Pal.Good, hist.map { it.vBat })), "V", height = 120)
            SmallLabel("Gyro check: turn the rover LEFT by hand. \"turn rate\" must go POSITIVE. If it goes negative, set GYRO_SIGN to -1 in config.h.")
        }
    }
}

/** Signed bar: right of centre = forward, left of centre = backward. */
@Composable
fun MotorBar(label: String, pwm: Int) {
    val frac = (abs(pwm) / 255f).coerceIn(0f, 1f)
    val col = if (pwm >= 0) Pal.Good else Pal.Warn
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.width(44.dp))
        Row(
            Modifier
                .weight(1f)
                .height(14.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(Pal.Bg)
        ) {
            // backward half
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
                if (pwm < 0) Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(col))
            }
            Box(Modifier.width(2.dp).fillMaxHeight().background(Pal.Muted))
            // forward half
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                if (pwm > 0) Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(col))
            }
        }
        Text(
            if (pwm == 0) "stop" else if (pwm > 0) "fwd $pwm" else "back ${-pwm}",
            color = Pal.Text, fontSize = 11.sp, modifier = Modifier.padding(start = 8.dp).width(64.dp)
        )
    }
}
