package kr.rnd.visionclicker.engine

import android.graphics.Bitmap
import kr.rnd.visionclicker.data.TemplateEntity

/** 캡처된 한 장의 화면. [scale] = 캡처 픽셀 / 실제 화면 픽셀. */
class Frame(
    val bitmap: Bitmap,
    val scale: Float,
    val screenW: Int,
    val screenH: Int,
    val signature: IntArray,
)

interface FrameSource {
    /** 화면 캡처 권한이 만료(회수)되었는지. */
    val expired: Boolean

    /** 최신 프레임. 화면에 변화가 없으면 직전 프레임을 그대로 돌려준다. */
    fun acquire(): Frame?
}

interface ClickGateway {
    /** 접근성 서비스가 연결되어 있는지. */
    val ready: Boolean
    fun foregroundPackage(): String?
    fun passwordFieldVisible(): Boolean
    suspend fun tap(x: Int, y: Int): Boolean
}

class LoadedTemplate(val entity: TemplateEntity, val bitmap: Bitmap?)

/** 화면에서 찾은 대상. [rect] 는 캡처 좌표계. */
class Target(val template: LoadedTemplate, val rect: Box, val score: Float)

enum class RunMode(val label: String) {
    SEQUENTIAL("순차 실행 (등록 순서대로)"),
    ANY("동시 탐색 (먼저 보이는 대상)"),
}

data class EngineConfig(
    val mode: RunMode = RunMode.SEQUENTIAL,
    /** 순차 모드: 전체 목록 반복 횟수. 동시 탐색 모드: 최대 클릭 횟수. */
    val maxCycles: Int = 1,
    val maxRetries: Int = 3,
    val searchTimeoutSec: Int = 30,
    val pollIntervalMs: Long = 300,
    val verifyDelayMs: Long = 800,
    val dedupeWindowMs: Long = 1500,
    val allowedPackages: Set<String> = emptySet(),
)

data class EngineStatus(
    val state: AutoState = AutoState.IDLE,
    val taskNo: Int = 0,
    val taskTotal: Int = 0,
    val templateName: String = "-",
    val score: Float = 0f,
    val clickX: Int = -1,
    val clickY: Int = -1,
    val runCount: Int = 0,
    val errorCount: Int = 0,
    val progress: Float = 0f,
    val message: String = "",
)

enum class LogLevel { INFO, WARN, ERROR }
