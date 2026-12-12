package kr.rnd.visionclicker.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** 스크린샷에서 찾을 영역을 드래그로 지정해 템플릿으로 잘라낸다. */
@Composable
fun CropScreen(source: Bitmap, onSave: (String, Bitmap) -> Unit, onCancel: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var start by remember { mutableStateOf<Offset?>(null) }
    var end by remember { mutableStateOf<Offset?>(null) }
    // 화면 좌표 → 비트맵 좌표 변환값 (그릴 때 갱신)
    var fit by remember { mutableStateOf(Triple(1f, 0f, 0f)) }
    val image = remember(source) { source.asImageBitmap() }

    fun selection(): IntArray? {
        val a = start ?: return null
        val b = end ?: return null
        val (s, ox, oy) = fit
        val l = ((min(a.x, b.x) - ox) / s).roundToInt().coerceIn(0, source.width)
        val t = ((min(a.y, b.y) - oy) / s).roundToInt().coerceIn(0, source.height)
        val r = ((maxOf(a.x, b.x) - ox) / s).roundToInt().coerceIn(0, source.width)
        val bt = ((maxOf(a.y, b.y) - oy) / s).roundToInt().coerceIn(0, source.height)
        return if (r - l >= MIN_SIDE && bt - t >= MIN_SIDE) intArrayOf(l, t, r - l, bt - t) else null
    }

    Column(Modifier.fillMaxSize()) {
        Text(
            "찾을 부분을 드래그해 선택하세요",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(12.dp),
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val boxW = constraints.maxWidth.toFloat()
            val boxH = constraints.maxHeight.toFloat()
            val s = min(boxW / source.width, boxH / source.height)
            val dw = source.width * s
            val dh = source.height * s
            val ox = (boxW - dw) / 2
            val oy = (boxH - dh) / 2
            fit = Triple(s, ox, oy)
            Canvas(
                Modifier.fillMaxSize().pointerInput(source) {
                    detectDragGestures(
                        onDragStart = { start = it; end = it },
                        onDrag = { change, _ -> end = change.position },
                    )
                }
            ) {
                drawImage(
                    image,
                    dstOffset = IntOffset(ox.roundToInt(), oy.roundToInt()),
                    dstSize = IntSize(dw.roundToInt(), dh.roundToInt()),
                )
                val a = start
                val b = end
                if (a != null && b != null) {
                    val topLeft = Offset(min(a.x, b.x), min(a.y, b.y))
                    val size = Size(abs(a.x - b.x), abs(a.y - b.y))
                    drawRect(Color(0x3300B0FF), topLeft, size)
                    drawRect(Color(0xFF00B0FF), topLeft, size, style = Stroke(width = 3f))
                }
            }
        }
        val sel = selection()
        Text(
            if (sel == null) "선택 영역 없음 (최소 ${MIN_SIDE}px)" else "선택 영역 ${sel[2]} × ${sel[3]} px",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        OutlinedTextField(
            name, { name = it }, label = { Text("템플릿 이름") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        )
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                enabled = sel != null,
                onClick = {
                    val r = selection() ?: return@Button
                    onSave(name.ifBlank { "템플릿" }, Bitmap.createBitmap(source, r[0], r[1], r[2], r[3]))
                },
            ) { Text("저장") }
            OutlinedButton(onClick = onCancel) { Text("취소") }
        }
    }
}

private const val MIN_SIDE = 12
