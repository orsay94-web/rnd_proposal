package kr.rnd.visionclicker.capture

import android.graphics.Bitmap
import kr.rnd.visionclicker.engine.Box

/**
 * 화면 변화 감지용 저해상도 서명. 프레임을 N×N 회색조 격자로 줄여 셀 단위로 비교한다.
 * 상태 오버레이가 덮은 셀은 -1 로 표시해 비교에서 뺀다(오버레이 글자가 바뀌어도 "변화"로 치지 않음).
 */
object FrameSignature {
    const val N = 40

    fun compute(bitmap: Bitmap, mask: Box?): IntArray {
        val small = Bitmap.createScaledBitmap(bitmap, N, N, true)
        val px = IntArray(N * N)
        small.getPixels(px, 0, N, 0, 0, N, N)
        if (small !== bitmap) small.recycle()
        val w = bitmap.width
        val h = bitmap.height
        val out = IntArray(N * N)
        for (j in 0 until N) {
            for (i in 0 until N) {
                val c = px[j * N + i]
                val gray = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
                val masked = mask != null && mask.intersects(
                    Box(i * w / N, j * h / N, (i + 1) * w / N, (j + 1) * h / N)
                )
                out[j * N + i] = if (masked) -1 else gray
            }
        }
        return out
    }

    /**
     * 두 서명이 의미 있게 다른지. 밝기가 [cellDelta] 이상 달라진 셀이 [minCells] 개 이상이면 변화로 본다.
     * (상태바 시계처럼 한두 셀만 바뀌는 경우는 무시)
     */
    fun changed(a: IntArray, b: IntArray, cellDelta: Int = 14, minCells: Int = 6): Boolean {
        if (a.size != b.size) return true
        var n = 0
        for (i in a.indices) {
            val x = a[i]
            val y = b[i]
            if (x < 0 || y < 0) continue
            if (kotlin.math.abs(x - y) >= cellDelta && ++n >= minCells) return true
        }
        return false
    }
}
