package app.voicesms;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 음성인식 결과(후보 여러 개)를 받는 사람과 보낼 문구로 바꾼다. 안드로이드에 의존하지 않는다. */
final class SpeechParser {
    static final double PHRASE_THRESHOLD = 0.75;
    static final double NAME_THRESHOLD = 0.8;

    enum Answer { YES, NO, RETRY, UNKNOWN }

    static final class Result {
        /** 목록에 없는 사람을 불렀다. */
        static final int UNREGISTERED = -2;

        /** 말에서 받는 사람을 찾지 못했으면 -1. */
        final int recipient;
        final String text;
        /** 목록에 없는 사람을 불렀을 때 그 이름. */
        final String called;

        Result(int recipient, String text) {
            this(recipient, text, null);
        }

        Result(int recipient, String text, String called) {
            this.recipient = recipient;
            this.text = text;
            this.called = called;
        }
    }

    static final Pattern TO = Pattern.compile("^(.{1,12}?)\\s*(?:한테|에게|께)\\s*(.*)$");
    private static final String SEND = "(?:보내|전해)\\s*(?:줘|줘요|주세요|줄래)?[.!]?$";
    /** 앱에 하는 지시. "사진 보내 줘"처럼 상대에게 하는 말은 남긴다. */
    static final Pattern COMMAND = Pattern.compile(
            // "도착하면 문자 보내 줘"는 상대에게 하는 말이다.
            "(?:^|(?<!면)(?<!면\\s)\\s*(?:문자|메시지|메세지)(?:로|를|좀)?|(?<=[라다냐자]고))\\s*" + SEND);
    private static final Pattern LOOSE_COMMAND = Pattern.compile("\\s*(?:문자|메시지|메세지)?\\s*" + SEND);
    private static final Pattern NO = Pattern.compile(
            "아니|취소|지마|지말|지않|말고|안보내|못보내|안돼|안되|안해|싫|그만|멈춰|잠깐|틀렸");
    private static final String OK = "(?:응|네|예|그래요?|맞아요?|좋아요?|오케이|ok)";
    /** 대답 전체가 승인일 때만 맞는다. "아빠한테 보내", "나중에 보내"는 승인이 아니다. */
    private static final Pattern YES = Pattern.compile("^(?:" + OK + "+|(?:" + OK
            + "|어|됐어|지금|바로|빨리|그냥|이제|문자)*(?:(?:보내|전송)해?(?:줘요?|주세요|요|라고?|줄래|기)?)+)$");

    private SpeechParser() {}

    static Result parse(List<String> heard, List<String> names, List<String> phrases) {
        Result best = null;
        double bestScore = 0;
        Result fallback = null;
        String first = null;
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
            String loose = LOOSE_COMMAND.matcher(body).replaceFirst("");
            if (commanded || !loose.equals(body)) loose = loose.replaceAll("(?:라고|고)$", "");
            if (fallback == null) {
                fallback = new Result(who, body);
                first = loose;
            }

            for (String p : phrases) {
                // 가장 유력한 첫 후보와 뜻이 어긋나는 문구로는 바꾸지 않는다.
                if (!sameSense(strip(first), strip(p)) && !sameSense(strip(fallback.text), strip(p))) continue;
                double s = Math.max(phraseScore(body, p), phraseScore(loose, p));
                if (s >= PHRASE_THRESHOLD && s > bestScore) {
                    bestScore = s;
                    best = new Result(fallback.recipient >= 0 ? fallback.recipient : who, p);
                }
            }
        }
        return best != null ? best : fallback;
    }

    static Answer answer(List<String> heard) {
        boolean yes = false;
        boolean retry = false;
        boolean unclear = false;
        // 후보 가운데 하나라도 거절로 들리면 보내지 않는다.
        for (String h : heard) {
            if (h == null) continue;
            String t = strip(h);
            // "내용이 틀렸어", "내용 바꿔 줘"는 그만두라는 말이 아니라 다시 받아 적으라는 말이다.
            if (t.matches("(?:내용|문구)(?:이|을|은)?(?:틀렸|잘못|아니|바꿔|바꾸|변경|고쳐|다시).*")) return Answer.RETRY;
            if (NO.matcher(t).find()) return Answer.NO;
            if (t.contains("다시")) retry = true;
            else if (YES.matcher(t).find()) yes = true;
            else if (t.contains("보내") || t.contains("전송")) unclear = true;
        }
        return retry ? Answer.RETRY : yes && !unclear ? Answer.YES : Answer.UNKNOWN;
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
        if (best >= 0 || strip(said).length() < 2) return best;
        // "민수"처럼 이름 일부만 불렀으면 해당하는 사람이 한 명일 때만 고른다.
        for (int i = 0; i < names.size(); i++) {
            if (!strip(names.get(i)).contains(strip(said))) continue;
            if (best >= 0) return -1;
            best = i;
        }
        return best;
    }

    /** 숫자, 부정어, 높임말이 같은지 본다. 소리가 비슷해도 이것이 다르면 다른 말이다. */
    private static boolean sameSense(String a, String b) {
        if (!a.replaceAll("\\D", "").equals(b.replaceAll("\\D", ""))) return false;
        for (String neg : new String[] {"못", "안", "않"}) {
            if (a.contains(neg) != b.contains(neg)) return false;
        }
        return a.endsWith("요") == b.endsWith("요");
    }

    static double phraseScore(String heard, String phrase) {
        String a = strip(heard);
        String b = strip(phrase);
        return sameSense(a, b) ? similarity(a, b) : 0;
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
