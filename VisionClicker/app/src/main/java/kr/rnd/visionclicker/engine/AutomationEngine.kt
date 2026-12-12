package kr.rnd.visionclicker.engine

import android.graphics.Bitmap
import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kr.rnd.visionclicker.capture.FrameSignature
import kr.rnd.visionclicker.data.TemplateType
import kr.rnd.visionclicker.ocr.OcrEngine
import kr.rnd.visionclicker.vision.TemplateMatcher
import org.opencv.core.Mat
import kotlin.coroutines.coroutineContext
import kotlin.math.min

/**
 * 캡처 → 탐색 → 재검증 → 클릭 → 결과 확인을 [StateMachine] 전환표에 따라 수행하는 엔진.
 * 각 단계는 독립 컴포넌트([FrameSource], [TemplateMatcher], [OcrEngine], [ClickGateway])에 위임한다.
 */
class AutomationEngine(
    private val frames: FrameSource,
    private val matcher: TemplateMatcher,
    private val ocr: OcrEngine,
    private val clicker: ClickGateway,
    private val templates: List<LoadedTemplate>,
    private val config: EngineConfig,
    private val overlayMask: () -> Box?,
    private val log: (LogLevel, AutoState, String) -> Unit,
    private val publish: (EngineStatus) -> Unit,
) {
    @Volatile
    private var stopRequested = false

    var state: AutoState = AutoState.IDLE
        private set
    private var status = EngineStatus()

    private var taskIndex = 0
    private var cycle = 0
    private var runCount = 0
    private var errorCount = 0

    private class LastClick(val templateId: Long, val rect: Box, val atMs: Long)

    private var lastClick: LastClick? = null

    fun requestStop() {
        stopRequested = true
    }

    private fun fire(event: AutoEvent, message: String? = null, level: LogLevel = LogLevel.INFO) {
        val next = StateMachine.transition(state, event) ?: return
        if (message != null) log(level, next, message)
        state = next
        update { copy(state = next, message = message ?: this.message) }
    }

    private fun update(block: EngineStatus.() -> EngineStatus) {
        status = status.block().copy(
            state = state,
            runCount = runCount,
            errorCount = errorCount,
            progress = progress(),
        )
        publish(status)
    }

    private fun progress(): Float {
        val n = templates.size.coerceAtLeast(1)
        return when (config.mode) {
            RunMode.SEQUENTIAL -> (cycle * n + taskIndex).toFloat() / (config.maxCycles * n)
            RunMode.ANY -> runCount.toFloat() / config.maxCycles
        }.coerceIn(0f, 1f)
    }

    private fun taskNo(): Int = when (config.mode) {
        RunMode.SEQUENTIAL -> taskIndex + 1
        RunMode.ANY -> min(runCount + 1, config.maxCycles)
    }

    private fun taskTotal(): Int = when (config.mode) {
        RunMode.SEQUENTIAL -> templates.size
        RunMode.ANY -> config.maxCycles
    }

    private fun fault(reason: String) {
        errorCount++
        fire(AutoEvent.FAULT, reason, LogLevel.ERROR)
    }

    suspend fun run() {
        try {
            loop()
        } finally {
            // 취소(긴급 정지)로 빠져나온 경우에도 최종 상태를 남긴다.
            if (!state.isTerminal) {
                fire(AutoEvent.STOP_REQUESTED, "사용자에 의해 중단됨")
            }
        }
    }

    private suspend fun loop() {
        if (templates.isEmpty()) {
            fire(AutoEvent.START)
            fault("활성화된 템플릿이 없습니다")
            return
        }
        update { copy(taskNo = taskNo(), taskTotal = taskTotal()) }
        fire(AutoEvent.START, "자동화 시작 (${config.mode.label}, 작업 ${templates.size}개)")

        var frame: Frame? = null
        var target: Target? = null
        var preClickSignature: IntArray? = null
        var missSignature: IntArray? = null
        var retries = 0
        var searchStart = SystemClock.elapsedRealtime()
        var pausedNoticeFor: String? = null

        while (coroutineContext.isActive && !state.isTerminal) {
            if (stopRequested) {
                fire(AutoEvent.STOP_REQUESTED, "사용자에 의해 중단됨")
                break
            }
            when (state) {
                AutoState.SCREEN_CAPTURE -> {
                    if (!clicker.ready) {
                        fault("접근성 서비스가 비활성화되었습니다"); continue
                    }
                    if (frames.expired) {
                        fault("화면 캡처 권한이 만료되었습니다"); continue
                    }
                    val pkg = clicker.foregroundPackage()
                    if (pkg == null || pkg !in config.allowedPackages) {
                        // 사용자가 승인하지 않은 화면에서는 캡처·클릭 모두 하지 않고 기다린다.
                        if (pausedNoticeFor != pkg) {
                            pausedNoticeFor = pkg
                            log(LogLevel.WARN, state, "승인되지 않은 화면(${pkg ?: "알 수 없음"}) — 일시 대기")
                        }
                        update { copy(message = "승인되지 않은 화면 — 대기 중") }
                        delay(config.pollIntervalMs)
                        searchStart += config.pollIntervalMs
                        continue
                    }
                    pausedNoticeFor = null
                    val f = frames.acquire()
                    if (f == null) {
                        fire(AutoEvent.FRAME_UNAVAILABLE)
                        delay(config.pollIntervalMs)
                    } else {
                        frame = f
                        fire(AutoEvent.FRAME_CAPTURED)
                    }
                }

                AutoState.IMAGE_SEARCH -> {
                    val f = frame!!
                    val miss = missSignature
                    // 직전에 대상을 못 찾은 화면과 달라진 게 없으면 다시 분석하지 않는다.
                    val found = if (miss != null && !FrameSignature.changed(miss, f.signature)) {
                        null
                    } else {
                        search(f)
                    }
                    if (found != null) {
                        missSignature = null
                        target = found
                        update {
                            copy(
                                taskNo = taskNo(), taskTotal = taskTotal(),
                                templateName = found.template.entity.name, score = found.score,
                            )
                        }
                        fire(
                            AutoEvent.TARGET_MATCHED,
                            "'${found.template.entity.name}' 발견 (점수 ${"%.3f".format(found.score)})",
                        )
                    } else {
                        missSignature = f.signature
                        val waited = SystemClock.elapsedRealtime() - searchStart
                        if (waited > config.searchTimeoutSec * 1000L) {
                            if (config.mode == RunMode.ANY && runCount > 0) {
                                fire(AutoEvent.NO_MORE_TARGETS, "더 이상 대상이 없어 종료")
                            } else {
                                errorCount++
                                fire(
                                    AutoEvent.SEARCH_TIMED_OUT,
                                    "${config.searchTimeoutSec}초 동안 대상을 찾지 못함",
                                    LogLevel.ERROR,
                                )
                            }
                        } else {
                            fire(AutoEvent.TARGET_NOT_FOUND)
                            delay(config.pollIntervalMs)
                        }
                    }
                }

                AutoState.TARGET_FOUND -> {
                    val t = target!!
                    delay(t.template.entity.preClickDelayMs)
                    // 클릭 직전에 새 프레임에서 같은 위치에 대상이 그대로 있는지 다시 확인한다.
                    val f2 = frames.acquire()
                    val again = f2?.let { fr ->
                        val roi = t.rect.expanded(0.5f, fr.bitmap.width, fr.bitmap.height)
                        withGray(fr) { gray -> locate(fr, gray, t.template, roi) }
                    }
                    val tolerance = min(t.rect.width, t.rect.height) / 2f
                    if (f2 == null || again == null || again.rect.centerDistance(t.rect) > tolerance) {
                        fire(AutoEvent.POSITION_LOST, "'${t.template.entity.name}' 위치 재검증 실패 — 다시 탐색", LogLevel.WARN)
                        continue
                    }
                    val blocked = securityGuard(f2)
                    if (blocked != null) {
                        fault(blocked); continue
                    }
                    frame = f2
                    target = again
                    preClickSignature = f2.signature
                    update { copy(score = again.score) }
                    fire(AutoEvent.POSITION_CONFIRMED)
                }

                AutoState.CLICK_READY -> {
                    val t = target!!
                    val f = frame!!
                    val (x, y) = Geometry.toScreen(t.rect.centerX, t.rect.centerY, f.scale, f.screenW, f.screenH)
                    update { copy(clickX = x, clickY = y) }
                    if (clicker.tap(x, y)) {
                        runCount++
                        fire(AutoEvent.CLICK_DISPATCHED, "'${t.template.entity.name}' 클릭 ($x, $y)")
                    } else {
                        errorCount++
                        retries++
                        if (retries > config.maxRetries) {
                            fire(AutoEvent.RETRIES_EXHAUSTED, "클릭 전달 실패 — 재시도 한도 초과", LogLevel.ERROR)
                        } else {
                            fire(AutoEvent.CLICK_FAILED, "클릭 전달 실패 — 재시도 $retries/${config.maxRetries}", LogLevel.WARN)
                        }
                    }
                }

                AutoState.CLICK_EXECUTED -> {
                    delay(config.verifyDelayMs)
                    fire(AutoEvent.VERIFY_DELAY_ELAPSED)
                }

                AutoState.VERIFY -> {
                    val t = target!!
                    val after = frames.acquire()
                    val before = preClickSignature
                    val changed = after != null && before != null &&
                        FrameSignature.changed(before, after.signature)
                    if (changed) {
                        retries = 0
                        lastClick = LastClick(t.template.entity.id, t.rect, SystemClock.elapsedRealtime())
                        fire(AutoEvent.SCREEN_CHANGED, "화면 변화 확인 — 클릭 성공")
                    } else {
                        errorCount++
                        retries++
                        if (retries > config.maxRetries) {
                            fire(AutoEvent.RETRIES_EXHAUSTED, "클릭 후 화면 변화 없음 — 재시도 한도 초과", LogLevel.ERROR)
                        } else {
                            fire(
                                AutoEvent.SCREEN_UNCHANGED,
                                "클릭 후 화면 변화 없음 — 재시도 $retries/${config.maxRetries}",
                                LogLevel.WARN,
                            )
                        }
                    }
                }

                AutoState.NEXT_TASK -> {
                    val done = when (config.mode) {
                        RunMode.SEQUENTIAL -> {
                            taskIndex++
                            if (taskIndex >= templates.size) {
                                taskIndex = 0
                                cycle++
                            }
                            cycle >= config.maxCycles
                        }
                        RunMode.ANY -> runCount >= config.maxCycles
                    }
                    if (done) {
                        // 진행률 100% 로 마무리
                        if (config.mode == RunMode.SEQUENTIAL) {
                            cycle = config.maxCycles; taskIndex = 0
                        }
                        fire(AutoEvent.ALL_TASKS_DONE, "모든 작업 완료 (클릭 ${runCount}회)")
                    } else {
                        searchStart = SystemClock.elapsedRealtime()
                        missSignature = null
                        update { copy(taskNo = taskNo(), taskTotal = taskTotal()) }
                        fire(AutoEvent.MORE_TASKS)
                    }
                }

                else -> break
            }
        }
    }

    private inline fun <T> withGray(frame: Frame, block: (Mat) -> T): T {
        val gray = matcher.toGray(frame.bitmap)
        try {
            return block(gray)
        } finally {
            gray.release()
        }
    }

    /** 현재 모드에 맞는 후보 템플릿을 화면에서 찾는다. */
    private suspend fun search(frame: Frame): Target? {
        val candidates = when (config.mode) {
            RunMode.SEQUENTIAL -> listOf(templates[taskIndex])
            RunMode.ANY -> templates
        }
        val mask = overlayMask()?.scaled(frame.scale)
        val now = SystemClock.elapsedRealtime()
        var best: Target? = null
        val gray = matcher.toGray(frame.bitmap)
        try {
            for (tpl in candidates) {
                val t = locate(frame, gray, tpl, null) ?: continue
                // 상태 오버레이 아래에 있는 대상은 누르지 않는다.
                if (mask != null && mask.intersects(t.rect)) continue
                // 방금 성공한 클릭과 같은 대상·같은 위치는 일정 시간 다시 인식하지 않는다.
                val last = lastClick
                if (last != null && last.templateId == tpl.entity.id &&
                    now - last.atMs < config.dedupeWindowMs &&
                    last.rect.centerDistance(t.rect) < min(t.rect.width, t.rect.height) / 2f
                ) continue
                if (best == null || t.score > best.score) best = t
            }
        } finally {
            gray.release()
        }
        return best
    }

    /** 템플릿 하나를 프레임(또는 [roi])에서 찾는다. 임계값 미만이면 null. */
    private suspend fun locate(frame: Frame, gray: Mat, tpl: LoadedTemplate, roi: Box?): Target? {
        val e = tpl.entity
        if (e.type == TemplateType.TEXT) {
            val keyword = e.keyword?.takeIf { it.isNotBlank() } ?: return null
            val box = findText(frame.bitmap, keyword, roi) ?: return null
            return Target(tpl, box, 1f)
        }
        val bmp = tpl.bitmap ?: return null
        val shortSide = min(frame.bitmap.width, frame.bitmap.height)
        val baseScale = if (e.sourceShortSide > 0) shortSide.toFloat() / e.sourceShortSide else frame.scale
        val m = matcher.match(gray, e.id, bmp, baseScale, roi) ?: return null
        if (m.score < e.threshold) return null
        // 이미지 인식 + OCR 결합: 매칭 영역 주변에 지정 텍스트가 있어야 대상으로 인정한다.
        val required = e.requiredText?.takeIf { it.isNotBlank() }
        if (required != null) {
            val around = m.rect.expanded(1.0f, frame.bitmap.width, frame.bitmap.height)
            findText(frame.bitmap, required, around) ?: return null
        }
        return Target(tpl, m.rect, m.score)
    }

    private suspend fun findText(bitmap: Bitmap, keyword: String, roi: Box?): Box? {
        if (roi == null) return ocr.find(bitmap, keyword)
        if (roi.width < 8 || roi.height < 8) return null
        val crop = Bitmap.createBitmap(bitmap, roi.left, roi.top, roi.width, roi.height)
        val b = ocr.find(crop, keyword) ?: return null
        return Box(b.left + roi.left, b.top + roi.top, b.right + roi.left, b.bottom + roi.top)
    }

    /**
     * 클릭 직전 보안 검사. 로그인(비밀번호 입력)·CAPTCHA 화면으로 보이면 사유를 돌려주고
     * 엔진은 오류 상태로 멈춘다. 이런 화면은 자동화 대상이 아니다.
     */
    private suspend fun securityGuard(frame: Frame): String? {
        if (clicker.passwordFieldVisible()) {
            return "비밀번호 입력 화면이 감지되어 자동화를 중단했습니다"
        }
        val hit = ocr.containsAny(frame.bitmap, GUARD_KEYWORDS)
        if (hit != null) {
            return "보안 인증 화면('$hit')이 감지되어 자동화를 중단했습니다"
        }
        return null
    }

    companion object {
        val GUARD_KEYWORDS = listOf(
            "captcha", "보안문자", "자동입력방지", "자동등록방지", "로봇이아닙니다", "notarobot",
        )
    }
}
