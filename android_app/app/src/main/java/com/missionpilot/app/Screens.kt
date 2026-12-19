package com.missionpilot.app

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Ticks every 300 ms so "is telemetry fresh" updates on screen. */
@Composable
fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { now = SystemClock.elapsedRealtime(); delay(300) } }
    return now
}

@Composable
fun ScreenColumn(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        content()
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun NotConnectedCard(onConnect: () -> Unit) {
    Panel {
        Text("Rover not connected", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        SmallLabel("Turn the rover on, then connect to the HC-05 over Bluetooth.")
        PillButton("Connect Bluetooth", Pal.Accent, Modifier.fillMaxWidth()) { onConnect() }
    }
}

// ======================================================================
// 1. Drive (Bluetooth only)
// ======================================================================

@Composable
fun DriveScreen(vm: RoverViewModel, onConnect: () -> Unit) {
    val status by vm.link.status.collectAsStateWithLifecycle()
    val t by vm.link.telemetry.collectAsStateWithLifecycle()
    val speed by vm.driveSpeed.collectAsStateWithLifecycle()
    val now = rememberNow()
    val fresh = t.receivedAtMs > 0 && now - t.receivedAtMs < 1000
    val connected = status == BluetoothLink.Status.CONNECTED

    ScreenColumn {
        if (!connected) NotConnectedCard(onConnect)
        StateBanner(t, fresh) { vm.unlock() }
        Panel { TelemetryGauges(t, fresh) }
        Panel(title = "Remote control") {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Joystick(240.dp, enabled = connected) { x, y -> vm.joystick(x, y) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallLabel("Speed ${(speed * 100).toInt()}%")
                Slider(
                    value = speed, onValueChange = { vm.setDriveSpeed(it) }, valueRange = 0.3f..1f,
                    modifier = Modifier.weight(1f).padding(start = 12.dp)
                )
            }
            val bal by vm.balance.collectAsStateWithLifecycle()
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallLabel("Balance ${if (bal > 0f) "L-" else if (bal < 0f) "R-" else ""}${(abs(bal) * 100).toInt()}%")
                Slider(
                    value = bal, onValueChange = { vm.setBalance(it) }, valueRange = -0.07f..0.07f,
                    modifier = Modifier.weight(1f).padding(start = 12.dp)
                )
            }
            SmallLabel("Drifts right when going straight? Move Balance right. Drifts left? Move it left.")
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                StopButton { vm.emergencyStop() }
            }
            SmallLabel("Push the joystick up to drive straight. If it drifts, use Balance. Let go to stop.")
        }
        SensorPanel(vm)
    }
}

// ======================================================================
// 2. Camera + remote control
// ======================================================================

@Composable
fun CameraScreen(vm: RoverViewModel, onConnect: () -> Unit) {
    val status by vm.link.status.collectAsStateWithLifecycle()
    val t by vm.link.telemetry.collectAsStateWithLifecycle()
    val frame by vm.camera.frame.collectAsStateWithLifecycle()
    val camStatus by vm.camera.status.collectAsStateWithLifecycle()
    val streaming by vm.camera.streaming.collectAsStateWithLifecycle()
    val fps by vm.camera.fps.collectAsStateWithLifecycle()
    val markers by vm.markers.collectAsStateWithLifecycle()
    val flash by vm.flashOn.collectAsStateWithLifecycle()
    val now = rememberNow()
    val fresh = t.receivedAtMs > 0 && now - t.receivedAtMs < 1000
    val connected = status == BluetoothLink.Status.CONNECTED
    var full by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        vm.startCamera(); vm.detectionEnabled = true
        onDispose { vm.detectionEnabled = false }
    }

    val shown = if (streaming) frame else null
    val overlay: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize().padding(8.dp)) {
            if (shown != null) {
                Text(
                    "%.0f fps".format(fps), color = Color.White, fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.TopEnd).clip(RoundedCornerShape(6.dp))
                        .background(Color(0x88000000)).padding(horizontal = 6.dp, vertical = 2.dp)
                )
                if (fresh) {
                    Text(
                        "L %.0f cm".format(t.usLeftCm), color = Color.White, fontSize = 12.sp,
                        modifier = Modifier.align(Alignment.BottomStart).clip(RoundedCornerShape(6.dp))
                            .background(Color(0x88000000)).padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    Text(
                        "R %.0f cm".format(t.usRightCm), color = Color.White, fontSize = 12.sp,
                        modifier = Modifier.align(Alignment.BottomEnd).clip(RoundedCornerShape(6.dp))
                            .background(Color(0x88000000)).padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }

    ScreenColumn {
        VideoView(shown, markers, null, camStatus, overlay = overlay)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(if (flash) "Light OFF" else "Light ON", Pal.Accent2, Modifier.weight(1f), filled = false) {
                vm.setFlash(!flash)
            }
            PillButton("Full screen", Pal.Accent, Modifier.weight(1f), filled = false) { full = true }
        }
        val camMode by vm.cameraMode.collectAsStateWithLifecycle()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Slow\nwide view", Pal.Purple, Modifier.weight(1f), filled = camMode == 0) { vm.setCameraMode(0) }
            PillButton("Medium", Pal.Purple, Modifier.weight(1f), filled = camMode == 1) { vm.setCameraMode(1) }
            PillButton("Fast\nsmall picture", Pal.Purple, Modifier.weight(1f), filled = camMode == 2) { vm.setCameraMode(2) }
        }
        SmallLabel("Camera speed. The video pauses about 2 seconds after you switch.")
        if (!connected) NotConnectedCard(onConnect)
        StateBanner(t, fresh) { vm.unlock() }
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Joystick(190.dp, enabled = connected) { x, y -> vm.joystick(x, y) }
                Spacer(Modifier.width(14.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                    StopButton(78.dp) { vm.emergencyStop() }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (fresh) "%.1f V".format(t.batteryV) else "-- V",
                        color = Pal.Text, fontWeight = FontWeight.Bold
                    )
                    SmallLabel("battery")
                }
            }
        }
        SensorPanel(vm, compact = true)
    }

    if (full) {
        Dialog(onDismissRequest = { full = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(
                Modifier.fillMaxSize().background(Color.Black).clickable { full = false },
                contentAlignment = Alignment.Center
            ) {
                VideoView(shown, markers, null, camStatus, overlay = overlay)
                Text(
                    "Tap to close", color = Color.White, fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)
                )
            }
        }
    }
}

// ======================================================================
// 3. Autonomous
// ======================================================================

@Composable
fun AutoScreen(vm: RoverViewModel, onConnect: () -> Unit, onOpenReport: (String) -> Unit) {
    val status by vm.link.status.collectAsStateWithLifecycle()
    val t by vm.link.telemetry.collectAsStateWithLifecycle()
    val frame by vm.camera.frame.collectAsStateWithLifecycle()
    val camStatus by vm.camera.status.collectAsStateWithLifecycle()
    val streaming by vm.camera.streaming.collectAsStateWithLifecycle()
    val markers by vm.markers.collectAsStateWithLifecycle()
    val mission by vm.mission.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val now = rememberNow()
    val fresh = t.receivedAtMs > 0 && now - t.receivedAtMs < 1000
    val connected = status == BluetoothLink.Status.CONNECTED
    var showSettings by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        vm.startCamera(); vm.detectionEnabled = true
        onDispose { vm.detectionEnabled = false }
    }

    ScreenColumn {
        if (!connected) NotConnectedCard(onConnect)
        VideoView(if (streaming) frame else null, markers, mission.targetId, camStatus)

        Panel(title = "Mission") {
            WaypointTimelineLive(s.waypoints, mission.waypointIndex, mission.running)
            Text(mission.text, color = Pal.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (mission.running) {
                val frac = (mission.area / s.targetArea).coerceIn(0f, 1f)
                SmallLabel("Distance to marker (by size): ${(frac * 100).toInt()}%")
                LinearProgressIndicator(
                    progress = { frac }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                    color = Pal.Good, trackColor = Pal.Bg
                )
                SmallLabel("Time %.0f s   Phase: %s".format(mission.elapsedMs / 1000f, Phase.names[mission.phase.coerceIn(0, 3)]))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(
                    "Start mission", Pal.Good, Modifier.weight(1f),
                    enabled = connected && !mission.running && streaming
                ) { vm.startMission() }
                PillButton("STOP", Pal.Bad, Modifier.weight(1f)) { vm.emergencyStop() }
            }
            if (!streaming) SmallLabel("Waiting for camera video before the mission can start.", Pal.Warn)
            val rid = mission.lastReportId
            if (!mission.running && rid != null) {
                PillButton("View mission report", Pal.Accent, Modifier.fillMaxWidth(), filled = false) { onOpenReport(rid) }
            }
        }

        StateBanner(t, fresh) { vm.unlock() }

        Panel {
            Row(
                Modifier.fillMaxWidth().clickable { showSettings = !showSettings },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Mission settings", color = Pal.Text, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(if (showSettings) "Hide" else "Show", color = Pal.Accent, fontSize = 13.sp)
            }
            if (showSettings) MissionSettingsEditor(vm, s, mission.running)
        }
    }
}

@Composable
fun WaypointTimelineLive(planned: List<Int>, index: Int, running: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        planned.forEachIndexed { i, id ->
            val col = when {
                i < index -> Pal.Good
                i == index && running -> Pal.Accent
                else -> Pal.Line
            }
            Box(
                Modifier.width(38.dp).height(38.dp).clip(RoundedCornerShape(19.dp)).background(col),
                contentAlignment = Alignment.Center
            ) {
                Text("$id", color = if (col == Pal.Line) Pal.Muted else Color.Black, fontWeight = FontWeight.Bold)
            }
            if (i < planned.size - 1) {
                Box(Modifier.weight(1f).height(3.dp).background(if (i < index) Pal.Good else Pal.Line))
            }
        }
    }
}

@Composable
fun MissionSettingsEditor(vm: RoverViewModel, s: MissionSettings, running: Boolean) {
    var wps by remember(s) { mutableStateOf(s.waypoints.joinToString(",")) }
    var area by remember(s) { mutableStateOf(s.targetArea.toInt().toString()) }
    var cruise by remember(s) { mutableStateOf(s.cruisePwm.toString()) }
    var approach by remember(s) { mutableStateOf(s.approachMinPwm.toString()) }
    var search by remember(s) { mutableStateOf(s.searchTurnPwm.toString()) }
    var kp by remember(s) { mutableStateOf(s.steerKp.toString()) }
    var msg by remember { mutableStateOf("") }

    Field("Marker IDs in order (e.g. 0,1,2)", wps, KeyboardType.Text) { wps = it }
    Field("Stop size: target marker area (px²)", area) { area = it }
    PillButton("Use the marker I see now as stop size", Pal.Accent2, Modifier.fillMaxWidth(), filled = false) {
        msg = if (vm.useCurrentMarkerArea()) "Saved. Rover will stop at this distance." else "No marker visible."
    }
    if (msg.isNotEmpty()) SmallLabel(msg, Pal.Accent2)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("Cruise PWM", cruise, modifier = Modifier.weight(1f)) { cruise = it }
        Field("Approach PWM", approach, modifier = Modifier.weight(1f)) { approach = it }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("Search turn PWM", search, modifier = Modifier.weight(1f)) { search = it }
        Field("Steer Kp", kp, KeyboardType.Decimal, Modifier.weight(1f)) { kp = it }
    }
    PillButton("Save settings", Pal.Accent, Modifier.fillMaxWidth(), enabled = !running) {
        val d = MissionSettings()
        vm.updateSettings(
            MissionSettings(
                waypoints = wps.split(',').mapNotNull { it.trim().toIntOrNull() }.ifEmpty { d.waypoints },
                targetArea = area.toFloatOrNull() ?: d.targetArea,
                cruisePwm = (cruise.toIntOrNull() ?: d.cruisePwm).coerceIn(0, 255),
                approachMinPwm = (approach.toIntOrNull() ?: d.approachMinPwm).coerceIn(0, 255),
                searchTurnPwm = (search.toIntOrNull() ?: d.searchTurnPwm).coerceIn(0, 255),
                steerKp = kp.toFloatOrNull() ?: d.steerKp
            )
        )
        msg = "Settings saved."
    }
    SmallLabel("Tip: place the rover 35-40 cm from a marker and tap the button above to calibrate the stop size.")
}

@Composable
fun Field(
    label: String,
    value: String,
    keyboard: KeyboardType = KeyboardType.Number,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true,
        label = { Text(label, fontSize = 12.sp) },
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = modifier
    )
}

// ======================================================================
// 4. Reports
// ======================================================================

@Composable
fun ReportsScreen(vm: RoverViewModel, openId: String?, onOpen: (String?) -> Unit) {
    val reports by vm.reports.collectAsStateWithLifecycle()
    val selected = reports.firstOrNull { it.id == openId }

    if (selected != null) {
        ReportDetail(vm, selected) { onOpen(null) }
        return
    }
    ScreenColumn {
        Text("Mission reports", color = Pal.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        if (reports.isEmpty()) {
            Panel {
                Text("No reports yet", color = Pal.Text, fontWeight = FontWeight.Bold)
                SmallLabel("Run an autonomous mission. A report is saved automatically when it ends.")
            }
        }
        reports.forEach { r ->
            val col = if (r.complete) Pal.Good else Pal.Warn
            Panel {
                Row(Modifier.fillMaxWidth().clickable { onOpen(r.id) }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.title, color = Pal.Text, fontWeight = FontWeight.Bold)
                        SmallLabel("%d/%d markers   %.0f s   %d safe stops".format(r.reached, r.planned.size,
                            r.durationMs / 1000f, r.safeStops))
                    }
                    StatusChip(r.result, col)
                }
            }
        }
    }
}

@Composable
fun ReportDetail(vm: RoverViewModel, r: MissionReport, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val times = remember(r) { r.samples.map { it.tMs / 1000f } }
    val col = if (r.complete) Pal.Good else Pal.Warn

    ScreenColumn {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillButton("< Back", Pal.Accent, filled = false) { onBack() }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Mission report", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                SmallLabel(r.title)
            }
            StatusChip(r.result, col)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyValue("markers reached", "${r.reached} / ${r.planned.size}", col, Modifier.weight(1f))
            KeyValue("duration", "%.0f s".format(r.durationMs / 1000f), Pal.Text, Modifier.weight(1f))
            KeyValue("safe stops", "${r.safeStops}", if (r.safeStops > 0) Pal.Warn else Pal.Good, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyValue("closest obstacle", "%.0f cm".format(r.minDistance), Pal.Text, Modifier.weight(1f))
            KeyValue("battery used", "%.2f V".format((r.batteryStart - r.batteryEnd).coerceAtLeast(0f)), Pal.Text, Modifier.weight(1f))
            KeyValue("avg motor power", "%.0f%%".format(r.avgSpeedPct), Pal.Text, Modifier.weight(1f))
        }

        Panel(title = "Waypoints") { WaypointTimeline(r.planned, r.hits) }
        Panel(title = "What the rover was doing") {
            PhaseStrip(r.samples, r.durationMs)
            Spacer(Modifier.height(4.dp))
            PhaseBars(r.phaseTimes())
        }
        Panel(title = "Obstacle distance (closest sensor)") {
            LineChart(times, listOf(ChartSeries("min(L, R)", Pal.Accent, r.samples.map { minOf(it.usL, it.usR).coerceAtMost(150f) })),
                "cm", yMin = 0f, threshold = 10f, thresholdLabel = "stop 10 cm")
        }
        Panel(title = "Motor commands") {
            LineChart(times, listOf(
                ChartSeries("Left", Pal.Accent, r.samples.map { it.left.toFloat() }),
                ChartSeries("Right", Pal.Accent2, r.samples.map { it.right.toFloat() })
            ), "PWM", yMin = -255f, yMax = 255f)
        }
        Panel(title = "Turning rate (gyro)") {
            LineChart(times, listOf(ChartSeries("Gyro Z", Pal.Purple, r.samples.map { it.gyroZ })), "deg/s")
        }
        Panel(title = "Battery") {
            LineChart(times, listOf(ChartSeries("Pack", Pal.Good, r.samples.map { it.vBat })), "V",
                threshold = 10.3f, thresholdLabel = "low 10.3 V")
        }
        Panel(title = "Events") {
            r.events.forEach { e ->
                Row {
                    Text("%6.1f s".format(e.tMs / 1000f), color = Pal.Muted, fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace, modifier = Modifier.width(64.dp))
                    Text(e.text, color = Pal.Text, fontSize = 12.sp)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Share CSV", Pal.Accent, Modifier.weight(1f)) {
                scope.launch {
                    val f = vm.exportCsv(r)
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/csv"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "Mission Pilot report " + r.title)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(send, "Share mission report"))
                }
            }
            PillButton("Delete", Pal.Bad, Modifier.weight(1f), filled = false) {
                vm.deleteReport(r.id); onBack()
            }
        }
    }
}

// ======================================================================
// 5. Tools: connections, test console, test guide
// ======================================================================

@Composable
fun ToolsScreen(vm: RoverViewModel, onConnect: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by vm.link.status.collectAsStateWithLifecycle()
    val message by vm.link.message.collectAsStateWithLifecycle()
    val sent by vm.link.sentCount.collectAsStateWithLifecycle()
    val rxLines by vm.link.rxLineCount.collectAsStateWithLifecycle()
    val t by vm.link.telemetry.collectAsStateWithLifecycle()
    val log by vm.link.log.collectAsStateWithLifecycle()
    val host by vm.cameraHost.collectAsStateWithLifecycle()
    val camStatus by vm.camera.status.collectAsStateWithLifecycle()
    var heartbeat by remember { mutableStateOf(vm.link.heartbeatEnabled) }
    var camInfo by remember { mutableStateOf("") }
    val connected = status == BluetoothLink.Status.CONNECTED

    ScreenColumn {
        Text("Tools", color = Pal.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)

        Panel(title = "Bluetooth (HC-05)") {
            StatusChip(status.name, if (connected) Pal.Good else Pal.Bad)
            val auto by vm.autoUnlock.collectAsStateWithLifecycle()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Auto unlock", color = Pal.Text, fontSize = 14.sp)
                    SmallLabel("Keeps the rover unlocked. The STM32 still stops for obstacles and low battery.")
                }
                Switch(checked = auto, onCheckedChange = { vm.setAutoUnlock(it) })
            }
            if (message.isNotEmpty()) SmallLabel(message)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(if (connected) "Change device" else "Connect", Pal.Accent, Modifier.weight(1f)) { onConnect() }
                PillButton("Disconnect", Pal.Bad, Modifier.weight(1f), enabled = connected, filled = false) { vm.disconnect() }
            }
        }

        Panel(title = "Camera (ESP32-CAM)") {
            SmallLabel("1. Phone Wi-Fi: join MissionPilot-CAM (password missionpilot). If asked, choose \"Stay connected\".")
            SmallLabel("2. Camera address (normally 192.168.4.1):")
            Field("Camera address", host, KeyboardType.Uri) { vm.setCameraHost(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Test camera", Pal.Accent, Modifier.weight(1f)) {
                    camInfo = "Checking..."
                    scope.launch {
                        val r = vm.cameraStatus()
                        camInfo = r?.let { "Camera answered: $it" } ?: "No answer. Is the phone on MissionPilot-CAM Wi-Fi?"
                    }
                }
                PillButton("Open in browser", Pal.Accent, Modifier.weight(1f), filled = false) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://${host.trim()}/")))
                }
            }
            if (camInfo.isNotEmpty()) SmallLabel(camInfo)
            SmallLabel("Video: $camStatus")
        }

        Panel(title = "Test console") {
            val diagnosis = when {
                !connected -> "Not connected."
                sent > 20 && rxLines == 0L && heartbeat ->
                    "Sending, but nothing comes back. Check PA2 -> HC-05 RXD, PA3 -> HC-05 TXD, GND, and that the STM32 runs (PC13 LED)."
                rxLines > 0 && t.packets == 0L -> "Text arrives (test firmware or wrong baud). Read the log below."
                t.packets > 0 && t.rxOk == 0L -> "Telemetry OK, but the STM32 accepts no commands. Check PA3 <- HC-05 TXD."
                t.packets > 0 -> "Link works both ways."
                else -> "Waiting for data..."
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyValue("sent", "$sent", Pal.Text, Modifier.weight(1f))
                KeyValue("lines in", "$rxLines", Pal.Text, Modifier.weight(1f))
                KeyValue("cmds OK", "${t.rxOk}", Pal.Text, Modifier.weight(1f))
            }
            Text(diagnosis, color = if (t.packets > 0 && t.rxOk > 0) Pal.Good else Pal.Warn, fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("App heartbeat", color = Pal.Text, fontSize = 14.sp)
                    SmallLabel("Needed by the main firmware. Turn off to send letters to test 3.")
                }
                Switch(checked = heartbeat, onCheckedChange = { heartbeat = it; vm.link.heartbeatEnabled = it })
            }
            SmallLabel("Send letters (test 3: F forward, B back, L left, R right, S stop):")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("F", "B", "L", "R", "S").forEach { c ->
                    PillButton(c, Pal.Accent2, Modifier.weight(1f), enabled = connected, filled = false) {
                        heartbeat = false; vm.link.heartbeatEnabled = false
                        vm.link.sendRaw(c + "\n")
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Log", color = Pal.Text, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("Clear", color = Pal.Accent, fontSize = 13.sp, modifier = Modifier.clickable { vm.link.clearLog() })
            }
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Pal.Bg).padding(8.dp)
            ) {
                if (log.isEmpty()) SmallLabel("(empty)")
                log.takeLast(30).forEach {
                    Text(it, color = Pal.Text, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }

        Panel(title = "Hardware tests (tests folder)") {
            listOf(
                "test1_blink" to "PC13 LED blinks 1 s on / 1 s off",
                "test2_motor" to "Wheels spin from 10 s to 20 s after power on",
                "test3_bluetooth" to "Log shows LOCKED BAUD, letters move the wheels",
                "test4_ultrasonic" to "Log shows LEFT / RIGHT distances",
                "test5_imu" to "Log shows MPU6050 OK and gyro values",
                "test6_battery" to "Log voltage matches a multimeter",
                "test7_esp32cam" to "Browser at 192.168.4.1 shows photos"
            ).forEach { (n, d) ->
                Row {
                    Text(n, color = Pal.Accent, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(130.dp))
                    Text(d, color = Pal.Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
