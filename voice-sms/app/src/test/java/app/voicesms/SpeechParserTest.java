package app.voicesms;

import static app.voicesms.SpeechParser.Answer.*;
import static org.junit.Assert.*;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class SpeechParserTest {
    private static final List<String> NAMES = Arrays.asList("엄마", "김민수", "김민수 과장");
    private static final List<String> PHRASES = Arrays.asList("지금 출발해", "도착했어", "10분 늦어", "어디야?");

    private static void check(int who, String text, String... heard) {
        SpeechParser.Result r = SpeechParser.parse(Arrays.asList(heard), NAMES, PHRASES);
        assertEquals(text, r.text);
        assertEquals(who, r.recipient);
    }

    @Test public void 비슷하게_들리면_등록한_문구로_바꾼다() {
        check(-1, "도착했어", "도착해써");
        check(-1, "도착했어", "도 착했어");
        check(-1, "지금 출발해", "지금 출발 회", "지금 출바래");
        check(-1, "어디야?", "어디야");
    }

    @Test public void 첫_후보가_틀려도_다른_후보에서_찾는다() {
        check(-1, "도착했어", "도자기 샀어", "도착했어");
    }

    @Test public void 숫자나_부정어가_다르면_바꾸지_않는다() {
        check(-1, "20분 늦어", "20분 늦어");
        check(-1, "도착 못 했어", "도착 못 했어");
    }

    @Test public void 뒤쪽_후보가_뜻을_바꾸지_못한다() {
        check(-1, "20분 늦어", "20분 늦어", "10분 늦어");
        check(-1, "도착 못 했어", "도착 못 했어", "도착했어");
        check(-1, "도착했어요", "도착했어요", "도착했어");
        check(0, "도착했어", "엄마한테 도자기 샀어", "도착했어");
    }

    @Test public void 상대에게_하는_부탁은_자르지_않는다() {
        check(0, "사진 보내 줘", "엄마한테 사진 보내 줘");
        check(0, "도착했어", "엄마한테 도착했어 보내 줘");
        assertNull(SpeechParser.parse(Arrays.asList("엄마한테 문자 보내 줘"), NAMES, PHRASES));
    }

    @Test public void 다른_이름은_같은_사람으로_보지_않는다() {
        SpeechParser.Result r = SpeechParser.parse(Arrays.asList("김민지한테 도착했어"), Arrays.asList("엄마", "김민수"), PHRASES);
        assertEquals(-1, r.recipient);
        r = SpeechParser.parse(Arrays.asList("민수한테 도착했어"), Arrays.asList("엄마", "김민수"), PHRASES);
        assertEquals(1, r.recipient);
        assertEquals("도착했어", r.text);
    }

    @Test public void 보내라는_말이_섞인_다른_대답은_승인이_아니다() {
        for (String s : new String[] {"아빠한테 보내", "나중에 보내", "보내면 어떡해"}) {
            assertEquals(s, UNKNOWN, SpeechParser.answer(Arrays.asList(s)));
        }
        assertEquals(UNKNOWN, SpeechParser.answer(Arrays.asList("아빠한테 보내", "보내")));
        assertEquals(NO, SpeechParser.answer(Arrays.asList("보내면 안 되지")));
        for (String s : new String[] {"보내", "응 보내 줘", "네, 보내 주세요", "지금 보내", "전송해 줘", "좋아요"}) {
            assertEquals(s, YES, SpeechParser.answer(Arrays.asList(s)));
        }
    }

    @Test public void 받는_사람을_말에서_찾는다() {
        check(0, "도착했어", "엄마한테 도착했다고 문자 보내 줘");
        check(0, "도착했어", "엄마 도착했어");
        check(1, "지금 출발해", "김민수에게 지금 출발해");
        check(1, "지금 출발해", "김밍수한테 지금 출발해");
        check(2, "지금 출발해", "김민수 과장 지금 출발해");
    }

    @Test public void 등록하지_않은_말은_그대로_둔다() {
        check(-1, "너한테 갈게", "너한테 갈게");
        check(-1, "우유 사 갈까", "우유 사 갈까");
        assertNull(SpeechParser.parse(Arrays.asList("", " "), NAMES, PHRASES));
    }

    @Test public void 대답을_구분한다() {
        for (String s : new String[] {"보내", "보내 줘", "응", "네 네", "전송"}) {
            assertEquals(s, YES, SpeechParser.answer(Arrays.asList(s)));
        }
        for (String s : new String[] {"취소", "아니", "보내지 마", "안 보내", "응 아니야"}) {
            assertEquals(s, NO, SpeechParser.answer(Arrays.asList(s)));
        }
        assertEquals(NO, SpeechParser.answer(Arrays.asList("보내", "보내지 마")));
        assertEquals(RETRY, SpeechParser.answer(Arrays.asList("다시")));
        for (String s : new String[] {"어", "우회전입니다", ""}) {
            assertEquals(s, UNKNOWN, SpeechParser.answer(Arrays.asList(s)));
        }
    }
}
