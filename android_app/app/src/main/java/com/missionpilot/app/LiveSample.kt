package com.missionpilot.app

/** One telemetry reading kept for the live sensor charts (last 30 s). */
data class LiveSample(
    val tMs: Long,
    val state: Int,
    val usL: Float,
    val usR: Float,
    val vBat: Float,
    val gyroZ: Float,
    val cmdLeft: Int,
    val cmdRight: Int
)
