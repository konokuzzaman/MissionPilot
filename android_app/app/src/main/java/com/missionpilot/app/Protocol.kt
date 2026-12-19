package com.missionpilot.app

import java.util.Locale

/** Telemetry sent by the STM32 10 times a second. */
data class Telemetry(
    val state: Int = 2,          // 0 NORMAL, 1 SAFE_STOP, 2 COMM_LOSS
    val usLeftCm: Float = 0f,
    val usRightCm: Float = 0f,
    val batteryV: Float = 0f,
    val gyroZ: Float = 0f,
    val rxOk: Long = 0,
    val rxBad: Long = 0,
    val imuStatus: Int = -1,     // -1 old firmware, 0 not found, 1 calibrating, 2 OK, 3 lost
    val headingDeg: Int = 0,     // -180..180, 0 = direction at power-on
    val usLeftStatus: Int = -1,  // -1 old firmware, 0 OK, 1 no echo, 2 echo stuck HIGH
    val usRightStatus: Int = -1,
    val avoidState: Int = 0,     // 0 off, 1 forward, 2 backing up, 3 turning left, 4 turning right, 5 no sensor
    val packets: Long = 0,       // telemetry lines received by the app
    val receivedAtMs: Long = 0   // SystemClock.elapsedRealtime() of the last line
) {
    val stateName: String
        get() = when (state) {
            0 -> "NORMAL"
            1 -> "SAFE_STOP"
            2 -> "COMM_LOSS"
            else -> "UNKNOWN"
        }
    val minDistanceCm: Float get() = minOf(usLeftCm, usRightCm)
    val avoidStateName: String
        get() = when (avoidState) {
            0 -> "off"
            1 -> "driving forward"
            2 -> "obstacle! backing up"
            3 -> "turning left to find a way"
            4 -> "turning right to find a way"
            5 -> "stopped: both ultrasonic sensors not working"
            else -> "?"
        }
}

/** Raw sensor values from the "$RAW" line (twice a second). */
data class RawSensors(
    val echoLeftUs: Long = -1,   // ultrasonic echo time in microseconds, 0 = no echo, -1 = no data yet
    val echoRightUs: Long = -1,
    val gyroRawZ: Int = 0,       // raw MPU6050 Z value: 131 = 1 deg/s
    val batteryAdc: Int = -1,    // PA4 ADC reading 0..4095
    val i2cDiag: Int = -1,       // where the gyro was found / why not (see i2cDiagText)
    val echoLevelL: Int = -1,    // ECHO pin level right now: 1 = HIGH
    val echoLevelR: Int = -1,
    val receivedAtMs: Long = 0
)

/** Plain words for the gyro search result code. */
fun i2cDiagText(code: Int): String = when (code) {
    1 -> "Found on SCL PB8 / SDA PB9 (as planned)."
    2 -> "Found, but SCL and SDA are swapped (SCL on PB9, SDA on PB8). It works anyway."
    3 -> "Found on PB6 (SCL) / PB7 (SDA) instead of PB8/PB9. It works anyway."
    4 -> "Found on PB7 (SCL) / PB6 (SDA) instead of PB8/PB9. It works anyway."
    10 -> "No answer, but the wires look fine. SCL/SDA probably go to the wrong STM32 pins (must be PB8 and PB9), or the module is bad."
    11 -> "Both SCL and SDA are LOW: the gyro board has NO POWER. Check its VCC (3.3V or 5V) and GND wires."
    12 -> "SCL (PB8) is stuck LOW: that wire touches GND or the module is damaged."
    13 -> "SDA (PB9) is stuck LOW: that wire touches GND or the module is damaged."
    0 -> "Still searching..."
    else -> "Unknown (old firmware?)"
}

/**
 * Same text protocol as the laptop Python code and the STM32 firmware.
 *   App -> STM32 : $CMD,<seq>,<left>,<right>,<recover>*<XOR hex>\n
 *   STM32 -> App : $TEL,<state>,<usL>,<usR>,<vBat>,<gyroZ>,<rxOk>,<rxBad>[,<imu>,<heading>,<usLst>,<usRst>]*<XOR hex>\r\n
 *   (the 4 fields in [] come from firmware v2; older firmware sends 8 fields)
 * The checksum is the XOR of every character between '$' and '*'.
 */
/** Extra sensor details from the "$TE2" line (firmware v2 and later). */
data class TelemetryExtra(val imuStatus: Int, val headingDeg: Int, val usLeftStatus: Int, val usRightStatus: Int, val avoidState: Int = 0)

object Protocol {

    fun checksum(payload: String): Int {
        var cs = 0
        for (ch in payload) cs = cs xor (ch.code and 0xFF)
        return cs
    }

    /** Flags: bit 0 = recover (unlock), bit 1 = obstacle avoid mode. */
    fun buildCommand(seq: Long, left: Int, right: Int, recover: Boolean, avoid: Boolean = false): String {
        val l = left.coerceIn(-255, 255)
        val r = right.coerceIn(-255, 255)
        val flags = (if (recover) 1 else 0) or (if (avoid) 2 else 0)
        val payload = "CMD,$seq,$l,$r,$flags"
        return "$" + payload + "*" + String.format(Locale.US, "%02X", checksum(payload)) + "\n"
    }

    fun parseTelemetry(line: String): Telemetry? {
        val raw = line.trim()
        if (!raw.startsWith("\$TEL,")) return null
        val star = raw.indexOf('*')
        if (star < 0 || raw.length < star + 3) return null

        val body = raw.substring(1, star)
        val provided = raw.substring(star + 1, star + 3).toIntOrNull(16) ?: return null
        if (checksum(body) != provided) return null

        val p = body.split(',')
        if (p.size != 8 && p.size != 12) return null
        val v2 = p.size == 12
        return try {
            Telemetry(
                state = p[1].toInt(),
                usLeftCm = p[2].toFloat(),
                usRightCm = p[3].toFloat(),
                batteryV = p[4].toFloat(),
                gyroZ = p[5].toFloat(),
                rxOk = p[6].toLong(),
                rxBad = p[7].toLong(),
                imuStatus = if (v2) p[8].toInt() else -1,
                headingDeg = if (v2) p[9].toInt() else 0,
                usLeftStatus = if (v2) p[10].toInt() else -1,
                usRightStatus = if (v2) p[11].toInt() else -1
            )
        } catch (e: NumberFormatException) {
            null
        }
    }

    /** $TE2,<imu>,<heading>,<usLst>,<usRst>*CS */
    fun parseExtra(line: String): TelemetryExtra? {
        val raw = line.trim()
        if (!raw.startsWith("\$TE2,")) return null
        val star = raw.indexOf('*')
        if (star < 0 || raw.length < star + 3) return null
        val body = raw.substring(1, star)
        val provided = raw.substring(star + 1, star + 3).toIntOrNull(16) ?: return null
        if (checksum(body) != provided) return null
        val p = body.split(',')
        if (p.size != 5 && p.size != 6) return null
        return try {
            TelemetryExtra(p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt(), if (p.size == 6) p[5].toInt() else 0)
        } catch (e: NumberFormatException) {
            null
        }
    }

    /** $RAW,<echoL us>,<echoR us>,<gyro raw Z>,<battery ADC>*CS */
    fun parseRaw(line: String): RawSensors? {
        val raw = line.trim()
        if (!raw.startsWith("\$RAW,")) return null
        val star = raw.indexOf('*')
        if (star < 0 || raw.length < star + 3) return null
        val body = raw.substring(1, star)
        val provided = raw.substring(star + 1, star + 3).toIntOrNull(16) ?: return null
        if (checksum(body) != provided) return null
        val p = body.split(',')
        if (p.size != 5 && p.size != 8) return null
        return try {
            if (p.size == 8) RawSensors(p[1].toLong(), p[2].toLong(), p[3].toInt(), p[4].toInt(),
                p[5].toInt(), p[6].toInt(), p[7].toInt())
            else RawSensors(p[1].toLong(), p[2].toLong(), p[3].toInt(), p[4].toInt())
        } catch (e: NumberFormatException) {
            null
        }
    }
}
