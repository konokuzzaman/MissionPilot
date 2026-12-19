package com.missionpilot.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

data class VideoFrame(val bitmap: Bitmap, val timeMs: Long)

/**
 * Reads the ESP32-CAM MJPEG stream and talks to its small web API.
 * The ESP32-CAM is its own Wi-Fi access point with no internet, so Android may prefer
 * mobile data. All requests are therefore sent through the Wi-Fi network on purpose.
 */
class MjpegStream(private val scope: CoroutineScope, context: Context) {

    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _frame = MutableStateFlow<VideoFrame?>(null)
    val frame: StateFlow<VideoFrame?> = _frame

    private val _status = MutableStateFlow("Camera stopped")
    val status: StateFlow<String> = _status

    private val _streaming = MutableStateFlow(false)
    val streaming: StateFlow<Boolean> = _streaming

    private val _fps = MutableStateFlow(0f)
    val fps: StateFlow<Float> = _fps

    private var job: Job? = null
    @Volatile private var conn: HttpURLConnection? = null

    val isRunning: Boolean get() = job?.isActive == true

    @Suppress("DEPRECATION")
    private fun wifiNetwork(): Network? {
        for (n in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(n) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return n
        }
        return null
    }

    private fun open(url: String, timeoutMs: Int): HttpURLConnection {
        val u = URL(url)
        val net = wifiNetwork()
        val c = (net?.openConnection(u) ?: u.openConnection()) as HttpURLConnection
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        return c
    }

    fun start(host: String) {
        stop()
        val url = "http://${host.trim()}:81/stream"
        job = scope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    _status.value = if (wifiNetwork() == null)
                        "Phone Wi-Fi is not connected. Join MissionPilot-CAM."
                    else "Connecting to camera..."
                    readStream(url)
                } catch (e: Exception) {
                    if (!isActive) break
                    _streaming.value = false
                    _status.value = "Camera not reachable (${e.javaClass.simpleName}). Retrying..."
                } finally {
                    conn?.disconnect()
                    conn = null
                }
                delay(1500)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        conn?.disconnect()
        conn = null
        _streaming.value = false
        _status.value = "Camera stopped"
    }

    /** GET a small path on the camera, e.g. "flash?on=1" or "status". Returns the body or null. */
    suspend fun command(host: String, path: String): String? = withContext(Dispatchers.IO) {
        try {
            val c = open("http://${host.trim()}/$path", 2500)
            try {
                c.inputStream.bufferedReader().use { it.readText() }
            } finally {
                c.disconnect()
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun readStream(url: String) {
        val c = open(url, 4000)
        conn = c
        c.connect()
        val input = BufferedInputStream(c.inputStream, 64 * 1024)
        _status.value = "Streaming"
        _streaming.value = true
        var count = 0
        var windowStart = SystemClock.elapsedRealtime()
        while (true) {
            val jpeg = readPart(input)
            val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: continue
            val now = SystemClock.elapsedRealtime()
            _frame.value = VideoFrame(bmp, now)
            count++
            if (now - windowStart >= 1000) {
                _fps.value = count * 1000f / (now - windowStart)
                count = 0
                windowStart = now
            }
        }
    }

    private fun readPart(input: InputStream): ByteArray {
        var length = -1
        while (true) {
            val line = readLine(input)
            if (line.startsWith("Content-Length", ignoreCase = true)) {
                length = line.substringAfter(':').trim().toIntOrNull() ?: -1
            } else if (line.isEmpty() && length > 0) {
                break
            }
        }
        val data = ByteArray(length)
        var off = 0
        while (off < length) {
            val n = input.read(data, off, length - off)
            if (n < 0) throw EOFException("Stream ended")
            off += n
        }
        return data
    }

    private fun readLine(input: InputStream): String {
        val buf = ByteArrayOutputStream(64)
        while (true) {
            val b = input.read()
            if (b < 0) throw EOFException("Stream ended")
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
            if (buf.size() > 256) break
        }
        return buf.toString("US-ASCII")
    }
}
