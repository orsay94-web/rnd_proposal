package app.voicesms;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 음성인식 결과(후보 여러 개)를 받는 사람과 보낼 문구로 바꾼다. 안드로이드에 의존하지 않는다. */
final class SpeechParser {
    static final double PHRASE_THRESHOLD = 0.75;
    static final double NAME_THRESHOLD = 0.6;

    enum Answer { YES, NO, RETRY, UNKNOWN }

    static final class Result {
        /** 말에서 받는 사람을 찾지 못했으면 -1. */
        final int recipient;
        final String text;

        Result(int recipient, String text) {
            this.recipient = recipient;
            this.text = text;
        }
    }

    private static final Pattern TO = Pattern.compile("^(.{1,12}?)\\s*(?:한테|에게|께)\\s*(.*)$");
    private static final Pattern COMMAND =
            Pattern.compile("\\s*(?:문자|메시지|메세지)?\\s*(?:보내|전해)\\s*(?:줘|줘요|주세요|줄래)?[.!]?$");
    private static final Pattern NO = Pattern.compile(
            "아니|취소|지마|지말|지않|말고|안보내|못보내|안돼|안해|싫|그만|멈춰|잠깐|틀렸");
    private static final Pattern YES = Pattern.compile(
            "보내|전송|^(?:응|네|예|그래|맞아|맞아요|좋아|오케이|ok)+$");

    private SpeechParser() {}

    static Result parse(List<String> heard, List<String> names, List<String> phrases) {
        Result best = null;
        double bestScore = 0;
        Result fallback = null;
        for (String h : heard) {
            if (h == null || h.trim().isEmpty()) continue;
            int who = -1;
            String body = h.trim();
            Matcher m = TO.matcher(body);
            if (m.matches()) {
                int n = closestName(m.group(1), names);
                if (n >= 0) {
                    who = n;
                    body = m.group(2);
                }
            }
            if (who < 0) {
                // "엄마 도착했어"처럼 조사 없이 이름을 먼저 부른 경우. 짧은 이름이 긴 이름을 가리지 않게 가장 긴 것을 고른다.
                int len = 0;
                for (int i = 0; i < names.size(); i++) {
                    String name = names.get(i);
                    if (name.length() > len && body.startsWith(name + " ")) {
                        who = i;
                        len = name.length();
                    }
                }
                if (who >= 0) body = body.substring(len).trim();
            }
            Matcher c = COMMAND.matcher(body);
            boolean commanded = c.find();
            if (commanded) body = body.substring(0, c.start()).trim();
            if (body.isEmpty()) continue;
            if (fallback == null) fallback = new Result(who, body);

            for (String p : phrases) {
                double s = phraseScore(body, p);
                if (commanded) s = Math.max(s, phraseScore(body.replaceAll("(?:라고|고)$", ""), p));
                if (s >= PHRASE_THRESHOLD && s > bestScore) {
                    bestScore = s;
                    best = new Result(who, p);
                }
            }
        }
        return best != null ? best : fallback;
    }

    static Answer answer(List<String> heard) {
        boolean yes = false;
        boolean retry = false;
        // 후보 가운데 하나라도 거절로 들리면 보내지 않는다.
        for (String h : heard) {
            if (h == null) continue;
            String t = strip(h);
            if (NO.matcher(t).find()) return Answer.NO;
            if (t.contains("다시")) retry = true;
            else if (YES.matcher(t).find()) yes = true;
        }
        return retry ? Answer.RETRY : yes ? Answer.YES : Answer.UNKNOWN;
    }

    private static int closestName(String said, List<String> names) {
        int best = -1;
        double score = NAME_THRESHOLD;
        for (int i = 0; i < names.size(); i++) {
            double s = similarity(strip(said), strip(names.get(i)));
            if (s > score) {
                score = s;
                best = i;
            }
        }
        return best;
    }

    /** 소리가 비슷해도 숫자나 부정어가 다르면 뜻이 달라지므로 0으로 본다. */
    static double phraseScore(String heard, String phrase) {
        String a = strip(heard);
        String b = strip(phrase);
        if (!a.replaceAll("\\D", "").equals(b.replaceAll("\\D", ""))) return 0;
        for (String neg : new String[] {"못", "안", "않"}) {
            if (a.contains(neg) != b.contains(neg)) return 0;
        }
        return similarity(a, b);
    }

    static String strip(String s) {
        return s.toLowerCase().replaceAll("[\\s\\p{Punct}~…]", "");
    }

    /** 자모로 풀어 비교한 0~1 사이의 유사도. */
    static double similarity(String a, String b) {
        String x = jamo(a);
        String y = jamo(b);
        int max = Math.max(x.length(), y.length());
        if (max == 0) return 0;
        int[] prev = new int[y.length() + 1];
        for (int j = 0; j <= y.length(); j++) prev[j] = j;
        for (int i = 1; i <= x.length(); i++) {
            int[] cur = new int[y.length() + 1];
            cur[0] = i;
            for (int j = 1; j <= y.length(); j++) {
                int sub = prev[j - 1] + (x.charAt(i - 1) == y.charAt(j - 1) ? 0 : 1);
                cur[j] = Math.min(sub, Math.min(prev[j], cur[j - 1]) + 1);
            }
            prev = cur;
        }
        return 1.0 - (double) prev[y.length()] / max;
    }

    private static String jamo(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c < 0xAC00 || c > 0xD7A3) {
                out.append(c);
                continue;
            }
            int n = c - 0xAC00;
            out.append((char) (0x1100 + n / 588)).append((char) (0x1161 + n % 588 / 28));
            if (n % 28 > 0) out.append((char) (0x11A7 + n % 28));
        }
        return out.toString();
    }
}
