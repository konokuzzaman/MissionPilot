package com.missionpilot.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// ======================================================================
// Obstacle avoid mode: the STM32 drives by itself with the ultrasonic sensors
// ======================================================================

private fun avoidColor(state: Int) = when (state) {
    1 -> Pal.Good
    2 -> Pal.Bad
    3, 4 -> Pal.Warn
    5 -> Pal.Bad
    else -> Pal.Muted
}

@Composable
fun AvoidScreen(vm: RoverViewModel, onConnect: () -> Unit) {
    val status by vm.link.status.collectAsStateWithLifecycle()
    val t by vm.link.telemetry.collectAsStateWithLifecycle()
    val running by vm.avoidRunning.collectAsStateWithLifecycle()
    val speed by vm.avoidSpeed.collectAsStateWithLifecycle()
    val now = rememberNow()
    val fresh = t.receivedAtMs > 0 && now - t.receivedAtMs < 1000
    val connected = status == BluetoothLink.Status.CONNECTED

    ScreenColumn {
        if (!connected) NotConnectedCard(onConnect)

        Panel(title = "Obstacle avoid") {
            SmallLabel(
                "The rover drives forward by itself. When something is closer than 30 cm it backs up, " +
                    "turns toward the side with more space, and carries on."
            )
            // Big status box
            val stText = when {
                !running -> "Stopped"
                !fresh -> "Waiting for the rover..."
                t.avoidState == 0 -> "Starting... (flash the new main firmware if this stays)"
                else -> t.avoidStateName
            }
            val stColor = if (!running || !fresh) Pal.Muted else avoidColor(t.avoidState)
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(stColor.copy(alpha = 0.18f))
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(stText, color = stColor, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyValue("left", if (fresh) "%.0f cm".format(t.usLeftCm) else "--", Pal.Text, Modifier.weight(1f))
                KeyValue("right", if (fresh) "%.0f cm".format(t.usRightCm) else "--", Pal.Text, Modifier.weight(1f))
                KeyValue("battery", if (fresh) "%.1f V".format(t.batteryV) else "--", Pal.Text, Modifier.weight(1f))
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallLabel("Speed ${(speed * 100).toInt()}%")
                Slider(
                    value = speed, onValueChange = { vm.setAvoidSpeed(it) }, valueRange = 0.3f..0.9f,
                    modifier = Modifier.weight(1f).padding(start = 12.dp)
                )
            }
            SmallLabel("Start slow (about 50%). Faster speeds need more room to stop.")

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(
                    if (running) "Running..." else "Start", Pal.Good, Modifier.weight(1f),
                    enabled = connected && !running
                ) { vm.startAvoid() }
                PillButton("STOP", Pal.Bad, Modifier.weight(1f)) { vm.stopAvoid() }
            }
            SmallLabel("Leaving this tab, touching the joystick, or losing Bluetooth stops avoid mode.")
        }

        StateBanner(t, fresh) { vm.unlock() }
        SensorPanel(vm, compact = true)
    }
}

// ======================================================================
// Sensors: every value the rover sends, as raw as possible
// ======================================================================

@Composable
private fun RawRow(name: String, value: String, note: String = "", color: Color = Pal.Text) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(130.dp))
        Text(value, color = color, fontSize = 14.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold,
            modifier = Modifier.width(110.dp))
        Text(note, color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
    }
}

private fun usStatusText(st: Int) = when (st) {
    -1 -> "old firmware"
    0 -> "OK"
    1 -> "no echo"
    2 -> "ECHO stuck HIGH"
    else -> "?"
}

private fun imuStatusText(st: Int) = when (st) {
    -1 -> "old firmware"
    0 -> "NOT FOUND"
    1 -> "calibrating"
    2 -> "OK"
    3 -> "LOST"
    else -> "?"
}

@Composable
fun SensorsScreen(vm: RoverViewModel, onConnect: () -> Unit) {
    val status by vm.link.status.collectAsStateWithLifecycle()
    val t by vm.link.telemetry.collectAsStateWithLifecycle()
    val raw by vm.link.raw.collectAsStateWithLifecycle()
    val lines by vm.link.lastLines.collectAsStateWithLifecycle()
    val sent by vm.link.sentCount.collectAsStateWithLifecycle()
    val rxLines by vm.link.rxLineCount.collectAsStateWithLifecycle()
    val now = rememberNow()
    val fresh = t.receivedAtMs > 0 && now - t.receivedAtMs < 1000
    val rawFresh = raw.receivedAtMs > 0 && now - raw.receivedAtMs < 2000
    val connected = status == BluetoothLink.Status.CONNECTED

    ScreenColumn {
        if (!connected) NotConnectedCard(onConnect)

        Panel(title = "Ultrasonic (HC-SR04)") {
            RawRow("left distance", "%.1f cm".format(t.usLeftCm), usStatusText(t.usLeftStatus))
            RawRow("right distance", "%.1f cm".format(t.usRightCm), usStatusText(t.usRightStatus))
            RawRow("left echo", if (!rawFresh) "--" else "${raw.echoLeftUs} µs", "0 = no echo. cm = µs / 58")
            RawRow("right echo", if (!rawFresh) "--" else "${raw.echoRightUs} µs", "")
            RawRow("left status code", "${t.usLeftStatus}", "0 OK, 1 no echo, 2 stuck")
            RawRow("right status code", "${t.usRightStatus}", "")
            RawRow("left ECHO pin now", if (!rawFresh || raw.echoLevelL < 0) "--" else if (raw.echoLevelL == 1) "HIGH" else "LOW",
                "LOW when idle is normal")
            RawRow("right ECHO pin now", if (!rawFresh || raw.echoLevelR < 0) "--" else if (raw.echoLevelR == 1) "HIGH" else "LOW", "")
        }

        Panel(title = "Gyro (MPU6050)") {
            RawRow("status", imuStatusText(t.imuStatus), "code ${t.imuStatus}",
                if (t.imuStatus == 2) Pal.Good else if (t.imuStatus == 0 || t.imuStatus == 3) Pal.Bad else Pal.Text)
            RawRow("turn rate", "%.1f °/s".format(t.gyroZ), "+ = turning left")
            RawRow("raw Z", if (!rawFresh) "--" else "${raw.gyroRawZ}", "131 = 1 °/s")
            RawRow("heading", "${t.headingDeg}°", "0 = direction at power-on")
            RawRow("search code", if (rawFresh && raw.i2cDiag >= 0) "${raw.i2cDiag}" else "--", "")
            if (rawFresh && raw.i2cDiag >= 0) {
                SmallLabel(i2cDiagText(raw.i2cDiag),
                    if (raw.i2cDiag in 1..4) Pal.Good else if (raw.i2cDiag >= 10) Pal.Bad else Pal.Muted)
            }
        }

        Panel(title = "Battery") {
            RawRow("pack voltage", "%.2f V".format(t.batteryV), "after the 30k/10k divider")
            RawRow("ADC raw", if (!rawFresh || raw.batteryAdc < 0) "--" else "${raw.batteryAdc}", "0..4095 on PA4")
            if (rawFresh && raw.batteryAdc >= 0) {
                RawRow("PA4 pin", "%.3f V".format(raw.batteryAdc * 3.3f / 4095f), "pack ≈ pin × 4")
            }
        }

        Panel(title = "Rover state") {
            RawRow("state", "${t.state} ${t.stateName}", "", stateColor(t.state))
            RawRow("avoid mode", "${t.avoidState}", t.avoidStateName)
            RawRow("motor cmd L / R", "${vm.link.leftCommand} / ${vm.link.rightCommand}", "sent by the app")
        }

        Panel(title = "Bluetooth link") {
            RawRow("data", if (fresh) "live" else "no data", if (fresh) "${now - t.receivedAtMs} ms old" else "",
                if (fresh) Pal.Good else Pal.Bad)
            RawRow("telemetry lines", "${t.packets}", "valid \$TEL lines")
            RawRow("all lines in", "$rxLines", "")
            RawRow("commands out", "$sent", "20 per second")
            RawRow("rover got OK / bad", "${t.rxOk} / ${t.rxBad}", "bad > 0 = noise or wrong baud")
        }

        Panel(title = "Last raw lines from the rover") {
            for (k in listOf("TEL", "TE2", "RAW")) {
                Text(
                    lines[k] ?: "\$$k  (nothing yet)",
                    color = if (lines[k] != null) Pal.Text else Pal.Muted,
                    fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(vertical = 2.dp)
                )
            }
            SmallLabel("\$RAW comes twice a second. If it never shows up, flash the new main firmware.")
        }

        SensorPanel(vm)
    }
}
