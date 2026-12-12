package kr.rnd.visionclicker.engine

/** 자동화 엔진의 상태. */
enum class AutoState(val label: String) {
    IDLE("대기"),
    SCREEN_CAPTURE("화면 캡처"),
    IMAGE_SEARCH("이미지 탐색"),
    TARGET_FOUND("대상 발견"),
    CLICK_READY("클릭 준비"),
    CLICK_EXECUTED("클릭 실행"),
    VERIFY("결과 확인"),
    NEXT_TASK("다음 작업"),
    ERROR("오류"),
    STOPPED("중단");

    val isTerminal: Boolean get() = this == ERROR || this == STOPPED
}

/** 상태 전환을 일으키는 이벤트. */
enum class AutoEvent {
    START,
    FRAME_CAPTURED,
    FRAME_UNAVAILABLE,
    TARGET_MATCHED,
    TARGET_NOT_FOUND,
    SEARCH_TIMED_OUT,
    NO_MORE_TARGETS,
    POSITION_CONFIRMED,
    POSITION_LOST,
    CLICK_DISPATCHED,
    CLICK_FAILED,
    VERIFY_DELAY_ELAPSED,
    SCREEN_CHANGED,
    SCREEN_UNCHANGED,
    RETRIES_EXHAUSTED,
    MORE_TASKS,
    ALL_TASKS_DONE,
    FAULT,
    STOP_REQUESTED,
    RESET,
}

/**
 * 이벤트 기반 상태 전환표. 부수 효과가 없는 순수 함수라 JVM 단위 테스트로 검증한다.
 * 정의되지 않은 (상태, 이벤트) 조합은 null 을 돌려주며 엔진은 이를 무시한다.
 */
object StateMachine {
    fun transition(state: AutoState, event: AutoEvent): AutoState? {
        // 어느 상태에서든 처리되는 공통 이벤트
        when (event) {
            AutoEvent.STOP_REQUESTED -> return AutoState.STOPPED
            AutoEvent.FAULT -> return if (state.isTerminal) null else AutoState.ERROR
            AutoEvent.RESET -> return if (state.isTerminal) AutoState.IDLE else null
            else -> Unit
        }
        return when (state) {
            AutoState.IDLE -> when (event) {
                AutoEvent.START -> AutoState.SCREEN_CAPTURE
                else -> null
            }
            AutoState.SCREEN_CAPTURE -> when (event) {
                AutoEvent.FRAME_CAPTURED -> AutoState.IMAGE_SEARCH
                AutoEvent.FRAME_UNAVAILABLE -> AutoState.SCREEN_CAPTURE
                else -> null
            }
            AutoState.IMAGE_SEARCH -> when (event) {
                AutoEvent.TARGET_MATCHED -> AutoState.TARGET_FOUND
                AutoEvent.TARGET_NOT_FOUND -> AutoState.SCREEN_CAPTURE
                AutoEvent.SEARCH_TIMED_OUT -> AutoState.ERROR
                AutoEvent.NO_MORE_TARGETS -> AutoState.STOPPED
                else -> null
            }
            AutoState.TARGET_FOUND -> when (event) {
                AutoEvent.POSITION_CONFIRMED -> AutoState.CLICK_READY
                AutoEvent.POSITION_LOST -> AutoState.SCREEN_CAPTURE
                else -> null
            }
            AutoState.CLICK_READY -> when (event) {
                AutoEvent.CLICK_DISPATCHED -> AutoState.CLICK_EXECUTED
                AutoEvent.CLICK_FAILED -> AutoState.SCREEN_CAPTURE
                AutoEvent.RETRIES_EXHAUSTED -> AutoState.ERROR
                else -> null
            }
            AutoState.CLICK_EXECUTED -> when (event) {
                AutoEvent.VERIFY_DELAY_ELAPSED -> AutoState.VERIFY
                else -> null
            }
            AutoState.VERIFY -> when (event) {
                AutoEvent.SCREEN_CHANGED -> AutoState.NEXT_TASK
                AutoEvent.SCREEN_UNCHANGED -> AutoState.SCREEN_CAPTURE
                AutoEvent.RETRIES_EXHAUSTED -> AutoState.ERROR
                else -> null
            }
            AutoState.NEXT_TASK -> when (event) {
                AutoEvent.MORE_TASKS -> AutoState.SCREEN_CAPTURE
                AutoEvent.ALL_TASKS_DONE -> AutoState.STOPPED
                else -> null
            }
            AutoState.ERROR, AutoState.STOPPED -> null
        }
    }
}
