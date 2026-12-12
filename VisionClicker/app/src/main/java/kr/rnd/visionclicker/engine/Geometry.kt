package kr.rnd.visionclicker.engine

import kotlin.math.hypot
import kotlin.math.roundToInt

/** 플랫폼 독립적인 정수 사각형 (left/top 포함, right/bottom 제외). */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val isEmpty: Boolean get() = width <= 0 || height <= 0

    fun intersects(o: Box): Boolean =
        left < o.right && o.left < right && top < o.bottom && o.top < bottom

    fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom

    /** 각 변을 사각형 크기의 [factor] 배만큼 넓히고 [boundsW]x[boundsH] 안으로 자른다. */
    fun expanded(factor: Float, boundsW: Int, boundsH: Int): Box {
        val dx = (width * factor).roundToInt()
        val dy = (height * factor).roundToInt()
        return Box(
            (left - dx).coerceAtLeast(0),
            (top - dy).coerceAtLeast(0),
            (right + dx).coerceAtMost(boundsW),
            (bottom + dy).coerceAtMost(boundsH),
        )
    }

    fun scaled(f: Float): Box = Box(
        (left * f).roundToInt(), (top * f).roundToInt(),
        (right * f).roundToInt(), (bottom * f).roundToInt(),
    )

    fun centerDistance(o: Box): Float =
        hypot((centerX - o.centerX).toFloat(), (centerY - o.centerY).toFloat())
}

object Geometry {
    /**
     * 캡처 좌표계(축소된 프레임)의 점을 실제 화면 좌표로 바꾼다.
     * [captureScale] = 캡처 픽셀 / 실제 픽셀.
     */
    fun toScreen(cx: Int, cy: Int, captureScale: Float, screenW: Int, screenH: Int): Pair<Int, Int> {
        val x = (cx / captureScale).roundToInt().coerceIn(0, screenW - 1)
        val y = (cy / captureScale).roundToInt().coerceIn(0, screenH - 1)
        return x to y
    }
}
