package com.missionpilot.app

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/** Mission tuning values. Same meaning and defaults as laptop_python/settings.py. */
data class MissionSettings(
    val waypoints: List<Int> = listOf(0, 1, 2),
    val targetArea: Float = 6500f,
    val cruisePwm: Int = 145,
    val approachMinPwm: Int = 90,
    val searchTurnPwm: Int = 105,
    val steerKp: Float = 0.35f
)

data class MissionStatus(
    val running: Boolean = false,
    val waypointIndex: Int = 0,
    val targetId: Int? = null,
    val area: Float = 0f,
    val phase: Int = Phase.STOPPED,
    val elapsedMs: Long = 0,
    val text: String = "Ready",
    val lastReportId: String? = null
)

class RoverViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("mission_pilot", Context.MODE_PRIVATE)
    private val btAdapter: BluetoothAdapter? =
        (app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    val link = BluetoothLink(viewModelScope)
    val camera = MjpegStream(viewModelScope, app)
    private val tracker by lazy { ArucoTracker() }
    private val store = ReportStore(app)

    /** Markers found in the newest processed frame (frame size is used to scale the overlay). */
    private val _markers = MutableStateFlow<List<Marker>>(emptyList())
    val markers: StateFlow<List<Marker>> = _markers
    @Volatile private var markersTimeMs = 0L

    private val _mission = MutableStateFlow(MissionStatus())
    val mission: StateFlow<MissionStatus> = _mission

    private val _reports = MutableStateFlow<List<MissionReport>>(emptyList())
    val reports: StateFlow<List<MissionReport>> = _reports

    val cameraHost = MutableStateFlow(prefs.getString("camera_host", "192.168.4.1")!!)
    val settings = MutableStateFlow(loadSettings())
    val driveSpeed = MutableStateFlow(prefs.getFloat("drive_speed", 0.7f))
    val flashOn = MutableStateFlow(false)
    /** Camera speed mode on the ESP32-CAM: 0 slow (wide view), 1 medium, 2 fast (small picture). */
    val cameraMode = MutableStateFlow(prefs.getInt("camera_mode", 1))
    val autoUnlock = MutableStateFlow(prefs.getBoolean("auto_unlock", true))
    /** -0.10..+0.10. Positive slows the left wheel (use when the rover drifts right). */
    val balance = MutableStateFlow(prefs.getFloat("balance", 0f))
    /** Obstacle avoid mode (the STM32 drives using the ultrasonic sensors). */
    val avoidRunning = MutableStateFlow(false)
    val avoidSpeed = MutableStateFlow(prefs.getFloat("avoid_speed", 0.55f))

    /** Last 30 s of telemetry for the live sensor charts. */
    private val _history = MutableStateFlow<List<LiveSample>>(emptyList())
    val history: StateFlow<List<LiveSample>> = _history

    var lastDeviceAddress: String? = prefs.getString("bt_address", null)
        private set

    private var missionJob: Job? = null

    init {
        link.autoUnlock = autoUnlock.value
        viewModelScope.launch {
            link.telemetry.collect { t ->
                if (t.receivedAtMs == 0L) return@collect
                val s = LiveSample(t.receivedAtMs, t.state, t.usLeftCm, t.usRightCm, t.batteryV, t.gyroZ,
                    link.leftCommand, link.rightCommand)
                val cutoff = t.receivedAtMs - 30_000L
                _history.value = (_history.value + s).dropWhile { it.tMs < cutoff }
            }
        }
        // ArUco detection on the newest frame only. Runs only while a camera screen needs it.
        viewModelScope.launch(Dispatchers.Default) {
            camera.frame.filterNotNull().conflate().collect { f ->
                if (!detectionEnabled) return@collect
                val m = try { tracker.detect(f.bitmap) } catch (e: Exception) { emptyList() }
                _markers.value = m
                markersTimeMs = f.timeMs
            }
        }
        // Link lost: leave avoid mode, so the rover does not drive off by itself after reconnecting
        viewModelScope.launch {
            link.status.collect { st ->
                if (st != BluetoothLink.Status.CONNECTED && avoidRunning.value) stopAvoid()
            }
        }
        refreshReports()
    }

    @Volatile var detectionEnabled = false

    // ---------------- Bluetooth ----------------

    val bluetoothAvailable: Boolean get() = btAdapter != null
    val bluetoothEnabled: Boolean get() = btAdapter?.isEnabled == true

    @SuppressLint("MissingPermission")
    fun pairedDevices(): List<BluetoothDevice> =
        try { btAdapter?.bondedDevices?.toList()?.sortedBy { it.name ?: "" } ?: emptyList() }
        catch (e: SecurityException) { emptyList() }

    fun connect(device: BluetoothDevice) {
        val adapter = btAdapter ?: return
        lastDeviceAddress = device.address
        prefs.edit().putString("bt_address", device.address).apply()
        link.connect(device, adapter)
    }

    fun disconnect() {
        stopMission()
        link.disconnect()
    }

    // ---------------- Camera ----------------

    fun setCameraHost(host: String) {
        cameraHost.value = host
        prefs.edit().putString("camera_host", host.trim()).apply()
    }

    fun startCamera() {
        if (!camera.isRunning) camera.start(cameraHost.value)
    }

    fun stopCamera() = camera.stop()

    fun setFlash(on: Boolean) {
        viewModelScope.launch {
            val r = camera.command(cameraHost.value, "flash?on=" + if (on) "1" else "0")
            if (r != null) flashOn.value = on
        }
    }

    suspend fun cameraStatus(): String? = camera.command(cameraHost.value, "status")

    /** Asks the ESP32-CAM to switch speed mode. The video restarts by itself after ~2 s. */
    fun setCameraMode(m: Int) {
        cameraMode.value = m
        prefs.edit().putInt("camera_mode", m).apply()
        viewModelScope.launch { camera.command(cameraHost.value, "mode?m=$m") }
    }

    // ---------------- Manual drive ----------------

    fun setDriveSpeed(v: Float) {
        driveSpeed.value = v
        prefs.edit().putFloat("drive_speed", v).apply()
    }

    fun setBalance(v: Float) {
        balance.value = v
        prefs.edit().putFloat("balance", v).apply()
    }

    /**
     * Joystick: x = turn (-1 left .. 1 right), y = throttle (-1 back .. 1 forward).
     * Shaped for easy driving:
     *  - pushing mostly forward/back snaps to dead straight (both wheels get the same command; use Balance to trim)
     *  - soft response near the centre, gentler turning while moving
     */
    fun joystick(xIn: Float, yIn: Float) {
        val dead = 0.10f
        if (abs(xIn) < dead && abs(yIn) < dead) {
            drive(0, 0)
            return
        }
        var x = xIn
        val y = yIn
        if (abs(y) > 0.2f && abs(x) < 0.35f * abs(y)) x = 0f          // straight snap
        val throttle = y * (0.45f + 0.55f * abs(y))                      // soft start
        val turnGain = if (abs(y) < 0.2f) 0.75f else 0.45f               // spin in place vs. curve
        val turn = x * (0.35f + 0.65f * abs(x)) * turnGain
        var l = throttle + turn
        var r = throttle - turn
        val m = maxOf(1f, abs(l), abs(r))
        l /= m; r /= m
        // Balance trim for motors that are not identical
        val b = balance.value
        if (b > 0f) l *= (1f - b) else if (b < 0f) r *= (1f + b)
        val maxPwm = 255f * driveSpeed.value
        drive((l * maxPwm).toInt(), (r * maxPwm).toInt())
    }

    // ---------------- Obstacle avoid mode ----------------

    fun setAvoidSpeed(v: Float) {
        avoidSpeed.value = v
        prefs.edit().putFloat("avoid_speed", v).apply()
        if (avoidRunning.value) {
            val sp = (255f * v).toInt()
            link.setCommand(sp, sp)
        }
    }

    fun startAvoid() {
        stopMission()
        val sp = (255f * avoidSpeed.value).toInt()
        link.requestRecover()
        link.setCommand(sp, sp)      // in avoid mode the STM32 only uses this as the speed
        link.avoidMode = true
        avoidRunning.value = true
    }

    fun stopAvoid() {
        link.avoidMode = false
        link.setCommand(0, 0)
        avoidRunning.value = false
    }

    fun drive(left: Int, right: Int) {
        if (_mission.value.running) return
        if (avoidRunning.value) stopAvoid()  // touching the manual controls ends avoid mode
        // Moving also unlocks COMM_LOSS / SAFE_STOP. The STM32 still blocks driving forward into an obstacle.
        if ((left != 0 || right != 0) && link.telemetry.value.state != 0) link.requestRecover()
        link.setCommand(left, right)
    }

    fun unlock() = link.requestRecover()

    fun setAutoUnlock(on: Boolean) {
        autoUnlock.value = on
        link.autoUnlock = on
        prefs.edit().putBoolean("auto_unlock", on).apply()
    }

    fun emergencyStop() {
        stopMission()
        stopAvoid()
        link.setCommand(0, 0)
    }

    // ---------------- Settings ----------------

    fun updateSettings(s: MissionSettings) {
        settings.value = s
        prefs.edit()
            .putString("waypoints", s.waypoints.joinToString(","))
            .putFloat("target_area", s.targetArea)
            .putInt("cruise", s.cruisePwm)
            .putInt("approach", s.approachMinPwm)
            .putInt("search", s.searchTurnPwm)
            .putFloat("kp", s.steerKp)
            .apply()
    }

    /** Calibration helper: use the area of the marker currently seen as the stop size. */
    fun useCurrentMarkerArea(): Boolean {
        val m = _markers.value.maxByOrNull { it.area } ?: return false
        updateSettings(settings.value.copy(targetArea = m.area))
        return true
    }

    private fun loadSettings(): MissionSettings {
        val d = MissionSettings()
        val wps = prefs.getString("waypoints", null)
            ?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
            ?.takeIf { it.isNotEmpty() } ?: d.waypoints
        return MissionSettings(
            waypoints = wps,
            targetArea = prefs.getFloat("target_area", d.targetArea),
            cruisePwm = prefs.getInt("cruise", d.cruisePwm),
            approachMinPwm = prefs.getInt("approach", d.approachMinPwm),
            searchTurnPwm = prefs.getInt("search", d.searchTurnPwm),
            steerKp = prefs.getFloat("kp", d.steerKp)
        )
    }

    // ---------------- Reports ----------------

    fun refreshReports() {
        viewModelScope.launch(Dispatchers.IO) { _reports.value = store.list() }
    }

    fun deleteReport(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            store.delete(id)
            _reports.value = store.list()
        }
    }

    suspend fun exportCsv(r: MissionReport): File = withContext(Dispatchers.IO) { store.exportCsv(r) }

    // ---------------- Autonomous mission ----------------

    fun startMission() {
        if (_mission.value.running) return
        stopAvoid()
        if (link.status.value != BluetoothLink.Status.CONNECTED) {
            _mission.value = MissionStatus(text = "Connect Bluetooth first")
            return
        }
        if (!camera.isRunning) {
            _mission.value = MissionStatus(text = "Start the camera first (join Wi-Fi MissionPilot-CAM)")
            return
        }
        missionJob = viewModelScope.launch(Dispatchers.Default) { runMission(settings.value) }
    }

    fun stopMission() {
        val j = missionJob
        missionJob = null
        j?.cancel()
        link.setCommand(0, 0)
    }

    private fun taperedPwm(area: Float, s: MissionSettings): Int {
        val ratio = minOf(1f, area / s.targetArea)
        val pwm = s.cruisePwm - ratio * (s.cruisePwm - s.approachMinPwm)
        return pwm.toInt().coerceIn(s.approachMinPwm, s.cruisePwm)
    }

    private suspend fun runMission(s: MissionSettings) {
        val t0 = SystemClock.elapsedRealtime()
        val startedAt = System.currentTimeMillis()
        val samples = ArrayList<Sample>()
        val hits = ArrayList<WaypointHit>()
        val events = ArrayList<MissionEvent>()
        var lastSampleMs = 0L
        var wp = 0
        var result = "Stopped by user"
        var phase = Phase.STOPPED
        var area = 0f
        var lastPhaseLogged = -1

        fun now() = SystemClock.elapsedRealtime() - t0
        fun event(text: String) { events += MissionEvent(now(), text) }
        fun record(l: Int, r: Int) {
            val t = now()
            if (t - lastSampleMs < 200 && samples.isNotEmpty()) return
            lastSampleMs = t
            val tel = link.telemetry.value
            samples += Sample(t, tel.state, tel.usLeftCm, tel.usRightCm, tel.batteryV, tel.gyroZ, l, r, phase, area)
        }
        fun publish(text: String) {
            _mission.value = MissionStatus(true, wp, s.waypoints.getOrNull(wp), area, phase, now(), text)
        }

        suspend fun backOff() {
            phase = Phase.BACKOFF
            val end = SystemClock.elapsedRealtime() + BACKOFF_MS
            while (SystemClock.elapsedRealtime() < end) {
                link.setCommand(-BACKOFF_PWM, -BACKOFF_PWM)
                link.requestRecover()   // reversing is not "forward", so the firmware accepts it
                record(-BACKOFF_PWM, -BACKOFF_PWM)
                publish("Backing off")
                delay(LOOP_MS)
            }
            link.setCommand(0, 0)
            delay(300)
        }

        event("Mission started, markers ${s.waypoints.joinToString(", ")}")
        publish("Unlocking...")
        try {
            repeat(5) {
                link.setCommand(0, 0)
                link.requestRecover()
                delay(LOOP_MS)
            }

            while (currentCoroutineContext().isActive && wp < s.waypoints.size) {
                val target = s.waypoints[wp]
                val tel = link.telemetry.value
                val nowMs = SystemClock.elapsedRealtime()
                var l = 0
                var r = 0
                area = 0f
                val text: String

                if (link.status.value != BluetoothLink.Status.CONNECTED) {
                    result = "Bluetooth lost"
                    event("Bluetooth link lost")
                    break
                }

                val fresh = nowMs - markersTimeMs < FRAME_MAX_AGE_MS &&
                    nowMs - (camera.frame.value?.timeMs ?: 0L) < FRAME_MAX_AGE_MS
                if (!fresh) {
                    phase = Phase.STOPPED
                    text = "No camera. Stopped (not driving blind)"
                } else {
                    val det = _markers.value.firstOrNull { it.id == target }

                    if (tel.state == 1 && tel.batteryV > 0f && tel.batteryV < LOW_BATTERY_V) {
                        result = "Low battery"
                        event("Low battery: %.2f V".format(tel.batteryV))
                        break
                    }

                    if (tel.state == 1) {
                        event("Safe stop at %.0f cm".format(tel.minDistanceCm))
                        if (det != null && abs(det.errorX) < CENTERED_ERR) {
                            hits += WaypointHit(target, now(), "ultrasonic stop")
                            event("Reached marker $target (ultrasonic)")
                            wp++
                        }
                        backOff()
                        continue
                    }

                    if (det != null) {
                        area = det.area
                        if (area >= s.targetArea) {
                            hits += WaypointHit(target, now(), "camera")
                            event("Reached marker $target")
                            wp++
                            link.setCommand(0, 0)
                            phase = Phase.STOPPED
                            record(0, 0)
                            publish("Reached marker $target")
                            delay(600)
                            continue
                        }
                        phase = Phase.APPROACH
                        val base = taperedPwm(area, s)
                        val steer = (det.errorX * base * s.steerKp).toInt()
                        l = base + steer
                        r = base - steer
                        text = "Approaching marker $target"
                    } else {
                        phase = Phase.SEARCH
                        l = s.searchTurnPwm
                        r = -s.searchTurnPwm
                        text = "Searching for marker $target"
                    }
                }

                if (phase != lastPhaseLogged && (phase == Phase.SEARCH || phase == Phase.APPROACH)) {
                    event(Phase.names[phase] + " marker $target")
                    lastPhaseLogged = phase
                }
                if (tel.state != 0) link.requestRecover()
                link.setCommand(l, r)
                record(l, r)
                publish(text)
                delay(LOOP_MS)
            }

            if (wp >= s.waypoints.size) {
                result = "Complete"
                event("Mission complete")
            }
        } finally {
            link.setCommand(0, 0)
            phase = Phase.STOPPED
            if (result == "Stopped by user") event("Stopped by user")
            record(0, 0)
            val report = MissionReport(
                id = startedAt.toString(),
                startedAt = startedAt,
                durationMs = now(),
                result = result,
                planned = s.waypoints,
                hits = hits,
                events = events,
                samples = samples
            )
            try { store.save(report) } catch (_: Exception) {}
            _reports.value = try { store.list() } catch (_: Exception) { _reports.value }
            _mission.value = MissionStatus(
                running = false, waypointIndex = wp, targetId = null, area = 0f, phase = Phase.STOPPED,
                elapsedMs = now(),
                text = when (result) {
                    "Complete" -> "Mission complete! Report saved."
                    else -> "$result. Report saved."
                },
                lastReportId = report.id
            )
        }
    }

    override fun onCleared() {
        link.disconnect()
        camera.stop()
        super.onCleared()
    }

    companion object {
        const val LOOP_MS = 50L              // 20 Hz
        const val FRAME_MAX_AGE_MS = 600L
        const val BACKOFF_PWM = 100
        const val BACKOFF_MS = 600L
        const val CENTERED_ERR = 0.35f
        const val LOW_BATTERY_V = 10.3f
    }
}
