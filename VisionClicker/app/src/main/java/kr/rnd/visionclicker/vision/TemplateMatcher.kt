package kr.rnd.visionclicker.vision

import android.graphics.Bitmap
import kr.rnd.visionclicker.engine.Box
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt

class MatchResult(val score: Float, val rect: Box, val scale: Float)

/**
 * OpenCV 템플릿 매칭(TM_CCOEFF_NORMED) 기반 이미지 인식 엔진.
 * 기준 배율(캡처 해상도 / 템플릿 원본 해상도) 주변의 여러 배율을 시도해 화면 크기·배율 차이에 대응한다.
 */
class TemplateMatcher {
    private val cache = HashMap<String, Mat>()

    fun toGray(bitmap: Bitmap): Mat {
        val src = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap
        else bitmap.copy(Bitmap.Config.ARGB_8888, false)
        val rgba = Mat()
        Utils.bitmapToMat(src, rgba)
        val gray = Mat()
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        rgba.release()
        return gray
    }

    private fun scaledTemplate(id: Long, template: Bitmap, scale: Float): Mat? {
        val w = (template.width * scale).roundToInt()
        val h = (template.height * scale).roundToInt()
        if (w < MIN_SIDE || h < MIN_SIDE) return null
        val key = "$id:$w:$h"
        cache[key]?.let { return it }
        val gray = toGray(template)
        val out = Mat()
        val interp = if (scale < 1f) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR
        Imgproc.resize(gray, out, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, interp)
        gray.release()
        cache[key] = out
        return out
    }

    /**
     * [frameGray] (또는 그 안의 [roi]) 에서 템플릿과 가장 비슷한 위치를 찾는다.
     * 임계값 판정은 호출자가 한다.
     */
    fun match(frameGray: Mat, templateId: Long, template: Bitmap, baseScale: Float, roi: Box?): MatchResult? {
        var ox = 0
        var oy = 0
        val search: Mat
        if (roi != null) {
            val l = roi.left.coerceIn(0, frameGray.cols())
            val t = roi.top.coerceIn(0, frameGray.rows())
            val r = roi.right.coerceIn(l, frameGray.cols())
            val b = roi.bottom.coerceIn(t, frameGray.rows())
            if (r - l < MIN_SIDE || b - t < MIN_SIDE) return null
            search = frameGray.submat(Rect(l, t, r - l, b - t))
            ox = l
            oy = t
        } else {
            search = frameGray
        }
        var best: MatchResult? = null
        try {
            for (s in SCALE_STEPS) {
                val tpl = scaledTemplate(templateId, template, baseScale * s) ?: continue
                if (tpl.cols() > search.cols() || tpl.rows() > search.rows()) continue
                val result = Mat()
                Imgproc.matchTemplate(search, tpl, result, Imgproc.TM_CCOEFF_NORMED)
                val mm = Core.minMaxLoc(result)
                result.release()
                val score = mm.maxVal.toFloat()
                if (!score.isFinite()) continue
                if (best == null || score > best.score) {
                    val x = ox + mm.maxLoc.x.toInt()
                    val y = oy + mm.maxLoc.y.toInt()
                    best = MatchResult(score.coerceIn(-1f, 1f), Box(x, y, x + tpl.cols(), y + tpl.rows()), s)
                }
                if (score >= EARLY_EXIT) break
            }
        } finally {
            if (roi != null) search.release()
        }
        return best
    }

    fun release() {
        cache.values.forEach { it.release() }
        cache.clear()
    }

    companion object {
        private const val MIN_SIDE = 8
        private const val EARLY_EXIT = 0.97f

        /** 기준 배율에 곱해 시도하는 보정 배율. 가까운 것부터 시도한다. */
        private val SCALE_STEPS = floatArrayOf(1.0f, 0.95f, 1.05f, 0.9f, 1.1f, 0.85f, 1.15f)
    }
}
