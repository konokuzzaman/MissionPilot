package com.missionpilot.app

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.ArucoDetector
import org.opencv.objdetect.DetectorParameters
import org.opencv.objdetect.Objdetect
import kotlin.math.abs

/** One detected ArUco marker, in image pixel coordinates. */
data class Marker(
    val id: Int,
    val corners: FloatArray,   // x0,y0, x1,y1, x2,y2, x3,y3
    val cx: Float,
    val cy: Float,
    val area: Float,
    val errorX: Float          // -1 = far left, 0 = center, +1 = far right
)

data class VisionFrame(
    val bitmap: Bitmap,
    val markers: List<Marker>,
    val timeMs: Long
)

/** ArUco DICT_4X4_50 detector (same dictionary as the laptop Python code). */
class ArucoTracker {

    private val detector = ArucoDetector(
        Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_50),
        DetectorParameters()
    )

    fun detect(bitmap: Bitmap): List<Marker> {
        val rgba = Mat()
        val gray = Mat()
        val ids = Mat()
        val corners = ArrayList<Mat>()
        try {
            Utils.bitmapToMat(bitmap, rgba)
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            detector.detectMarkers(gray, corners, ids)

            val half = bitmap.width / 2f
            val result = ArrayList<Marker>()
            for (i in 0 until ids.rows()) {
                val id = ids.get(i, 0)[0].toInt()
                val pts = FloatArray(8)
                corners[i].get(0, 0, pts)
                val cx = (pts[0] + pts[2] + pts[4] + pts[6]) / 4f
                val cy = (pts[1] + pts[3] + pts[5] + pts[7]) / 4f
                result += Marker(id, pts, cx, cy, polygonArea(pts), (cx - half) / half)
            }
            return result
        } finally {
            rgba.release()
            gray.release()
            ids.release()
            corners.forEach { it.release() }
        }
    }

    /** Shoelace formula, same result as cv2.contourArea for a 4-point marker. */
    private fun polygonArea(p: FloatArray): Float {
        var sum = 0f
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            sum += p[2 * i] * p[2 * j + 1] - p[2 * j] * p[2 * i + 1]
        }
        return abs(sum) / 2f
    }
}
