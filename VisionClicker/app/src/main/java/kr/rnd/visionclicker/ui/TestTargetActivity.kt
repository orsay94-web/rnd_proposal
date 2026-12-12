package kr.rnd.visionclicker.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.random.Random

/**
 * 인식 정확도·오클릭 방지 성능을 실제 화면에서 검증하기 위한 내장 테스트 화면.
 * 표적을 누르면 "명중", 표적 밖을 누르면 "오클릭"으로 집계하고 표적은 무작위 위치로 이동한다.
 * (이 화면의 스크린샷에서 표적을 잘라 템플릿으로 등록하고, 허용 앱에 '비전클리커'를 추가해 시험한다.)
 */
class TestTargetActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    var hits by remember { mutableIntStateOf(0) }
                    var misses by remember { mutableIntStateOf(0) }
                    var fx by remember { mutableFloatStateOf(0.5f) }
                    var fy by remember { mutableFloatStateOf(0.5f) }

                    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val total = hits + misses
                            val rate = if (total == 0) "-" else "${hits * 100 / total}%"
                            Text("명중 $hits · 오클릭 $misses · 정확도 $rate", Modifier.weight(1f))
                            TextButton(onClick = { hits = 0; misses = 0 }) { Text("초기화") }
                        }
                        BoxWithConstraints(
                            Modifier.fillMaxSize().background(Color(0xFFF1F3F4)).pointerInput(Unit) {
                                detectTapGestures { misses++ }
                            }
                        ) {
                            val size = 96.dp
                            val x = (maxWidth - size) * fx
                            val y = (maxHeight - size) * fy
                            Box(
                                Modifier.offset(x, y).size(size)
                                    .background(Color(0xFF1565C0), RoundedCornerShape(16.dp))
                                    .pointerInput(Unit) {
                                        detectTapGestures {
                                            hits++
                                            fx = Random.nextFloat()
                                            fy = Random.nextFloat()
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("표적", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}
