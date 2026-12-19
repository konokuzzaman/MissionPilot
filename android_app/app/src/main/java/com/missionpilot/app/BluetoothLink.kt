package com.missionpilot.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bluetooth Classic (SPP) link to the HC-05.
 * Sends the current drive command 20 times a second (heartbeat) and reads telemetry.
 * The STM32 stops the motors by itself if no command arrives for 300 ms.
 */
class BluetoothLink(private val scope: CoroutineScope) {

    enum class Status { DISCONNECTED, CONNECTING, CONNECTED, FAILED }

    private val _status = MutableStateFlow(Status.DISCONNECTED)
    val status: StateFlow<Status> = _status

    private val _telemetry = MutableStateFlow(Telemetry())
    val telemetry: StateFlow<Telemetry> = _telemetry

    private val _message = MutableStateFlow("")
    val message: StateFlow<String> = _message

    /** Last lines received that are not valid telemetry, plus link events. For the test screen. */
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log

    /** Raw sensor values ($RAW line) and the newest text of each line type, for the Sensors tab. */
    private val _raw = MutableStateFlow(RawSensors())
    val raw: StateFlow<RawSensors> = _raw
    private val _lastLines = MutableStateFlow<Map<String, String>>(emptyMap())
    val lastLines: StateFlow<Map<String, String>> = _lastLines

    private fun keepLine(kind: String, line: String) {
        _lastLines.value = _lastLines.value + (kind to line.trim())
    }

    private val _sentCount = MutableStateFlow(0L)
    val sentCount: StateFlow<Long> = _sentCount

    private val _rxLineCount = MutableStateFlow(0L)
    val rxLineCount: StateFlow<Long> = _rxLineCount

    private fun addLog(line: String) {
        val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        _log.value = (_log.value + "$t  $line").takeLast(40)
    }

    fun clearLog() {
        _log.value = emptyList()
    }

    /**
     * Auto-unlock: every packet carries the recover flag, so COMM_LOSS and SAFE_STOP clear by themselves.
     * Safety stays in the STM32: it still refuses to drive forward into an obstacle closer than 10 cm,
     * stops on low battery, and stops 300 ms after the last packet.
     */
    @Volatile var autoUnlock: Boolean = true

    /** Obstacle avoid mode: the STM32 drives by itself using the ultrasonic sensors. */
    @Volatile var avoidMode: Boolean = false

    /** When false, the 20 Hz $CMD heartbeat pauses (used by the test console to send raw letters). */
    @Volatile var heartbeatEnabled: Boolean = true

    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var left = 0
    @Volatile private var right = 0
    private val recoverOnce = AtomicBoolean(false)
    private var readerJob: Job? = null
    private var writerJob: Job? = null

    val leftCommand: Int get() = left
    val rightCommand: Int get() = right

    /** Sets the drive command that the heartbeat keeps sending. */
    fun setCommand(l: Int, r: Int) {
        left = l
        right = r
    }

    /** Sends the recover (unlock) flag once with the next packet. */
    fun requestRecover() = recoverOnce.set(true)

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice, adapter: BluetoothAdapter) {
        disconnect()
        _status.value = Status.CONNECTING
        _message.value = "Connecting to ${device.name ?: device.address}..."
        scope.launch(Dispatchers.IO) {
            try {
                // Only needed if a scan is running. On Android 12+ it needs BLUETOOTH_SCAN,
                // which this app does not use, so skip it when not allowed.
                try {
                    if (adapter.isDiscovering) adapter.cancelDiscovery()
                } catch (_: SecurityException) {
                }
                val s = openSocket(device)
                socket = s
                _telemetry.value = Telemetry()
                _sentCount.value = 0
                _rxLineCount.value = 0
                _status.value = Status.CONNECTED
                _message.value = "Connected"
                addLog("Connected to ${device.name ?: device.address}")
                startLoops(s)
            } catch (e: Exception) {
                _status.value = Status.FAILED
                _message.value = "Connect failed: ${e.message}. Is the rover on and paired?"
                addLog("Connect failed: ${e.message}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openSocket(device: BluetoothDevice): BluetoothSocket {
        val first = device.createRfcommSocketToServiceRecord(SPP_UUID)
        return try {
            first.connect()
            first
        } catch (e: IOException) {
            // Some HC-05 clones only accept a direct connection on channel 1
            try { first.close() } catch (_: IOException) {}
            val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
            val fallback = m.invoke(device, 1) as BluetoothSocket
            fallback.connect()
            fallback
        }
    }

    private fun startLoops(s: BluetoothSocket) {
        val out: OutputStream = s.outputStream

        writerJob = scope.launch(Dispatchers.IO) {
            var seq = 1L   // the firmware accepts seq 1 as a fresh start
            try {
                while (isActive) {
                    if (heartbeatEnabled) {
                        val pkt = Protocol.buildCommand(seq++, left, right, recoverOnce.getAndSet(false) || autoUnlock, avoidMode)
                        synchronized(this@BluetoothLink) {
                            out.write(pkt.toByteArray(Charsets.US_ASCII))
                            out.flush()
                        }
                        _sentCount.value = _sentCount.value + 1
                    }
                    delay(50)
                }
            } catch (e: IOException) {
                onLinkLost()
            }
        }

        readerJob = scope.launch(Dispatchers.IO) {
            try {
                val reader = BufferedReader(InputStreamReader(s.inputStream, Charsets.US_ASCII))
                while (isActive) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) continue
                    _rxLineCount.value = _rxLineCount.value + 1
                    val rw = Protocol.parseRaw(line)
                    if (rw != null) {
                        _raw.value = rw.copy(receivedAtMs = SystemClock.elapsedRealtime())
                        keepLine("RAW", line)
                        continue
                    }
                    val ex = Protocol.parseExtra(line)
                    if (ex != null) {
                        // second line: gyro status, heading, ultrasonic status, avoid state
                        _telemetry.value = _telemetry.value.copy(
                            imuStatus = ex.imuStatus, headingDeg = ex.headingDeg,
                            usLeftStatus = ex.usLeftStatus, usRightStatus = ex.usRightStatus,
                            avoidState = ex.avoidState
                        )
                        keepLine("TE2", line)
                        continue
                    }
                    val t = Protocol.parseTelemetry(line)
                    if (t == null) {
                        // Not valid telemetry: show it (boot banner, test replies, garbage = wrong baud)
                        addLog("RX: " + line.trim().take(80))
                        continue
                    }
                    keepLine("TEL", line)
                    val prev = _telemetry.value
                    _telemetry.value = t.copy(
                        avoidState = prev.avoidState,
                        // keep the extra fields from the $TE2 line (8-field $TEL has none)
                        imuStatus = if (t.imuStatus == -1) prev.imuStatus else t.imuStatus,
                        headingDeg = if (t.imuStatus == -1) prev.headingDeg else t.headingDeg,
                        usLeftStatus = if (t.usLeftStatus == -1) prev.usLeftStatus else t.usLeftStatus,
                        usRightStatus = if (t.usRightStatus == -1) prev.usRightStatus else t.usRightStatus,
                        packets = prev.packets + 1,
                        receivedAtMs = SystemClock.elapsedRealtime()
                    )
                }
            } catch (_: IOException) {
            }
            onLinkLost()
        }
    }

    /** Sends raw text (for test firmwares, e.g. "F\n"). Runs on a background thread. */
    fun sendRaw(text: String) {
        val s = socket ?: return
        scope.launch(Dispatchers.IO) {
            try {
                synchronized(this@BluetoothLink) {
                    s.outputStream.write(text.toByteArray(Charsets.US_ASCII))
                    s.outputStream.flush()
                }
                addLog("TX: " + text.trim())
            } catch (_: IOException) {
                onLinkLost()
            }
        }
    }

    private fun onLinkLost() {
        if (_status.value == Status.CONNECTED) {
            _status.value = Status.FAILED
            _message.value = "Bluetooth link lost. Rover stopped itself. Tap Connect again."
            addLog("Link lost")
        }
        closeSocket()
    }

    fun disconnect() {
        left = 0
        right = 0
        writerJob?.cancel()
        readerJob?.cancel()
        socket?.let { s ->
            try {
                // Best effort: one stop packet before closing
                s.outputStream.write(Protocol.buildCommand(1, 0, 0, false).toByteArray(Charsets.US_ASCII))
            } catch (_: IOException) {}
        }
        closeSocket()
        if (_status.value != Status.FAILED) _status.value = Status.DISCONNECTED
    }

    private fun closeSocket() {
        try { socket?.close() } catch (_: IOException) {}
        socket = null
    }

    companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
