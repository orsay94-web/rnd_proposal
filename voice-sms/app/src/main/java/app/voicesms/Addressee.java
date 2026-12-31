package app.voicesms;

import android.content.ContentResolver;
import android.database.Cursor;
import android.provider.ContactsContract.CommonDataKinds.Phone;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 말에서 받는 사람(이름이나 전화번호)을 찾아 떼어 낸다. 연락처는 폰 안에서만 비교한다. */
final class Addressee {
    /** 맞는 사람. 여럿이면 누구인지 물어야 한다. */
    final List<Store.Recipient> to;
    /** 받는 사람을 부른 것이 분명한데 찾지 못한 이름. 없으면 null. */
    final String unknown;
    /** 번호를 부르다 만 것처럼 들렸다. */
    final boolean brokenNumber;
    /** 받는 사람을 뺀 나머지 말. */
    final List<String> rest;
    /** 이름은 두고 받는 번호만 뺀 말. 받는 번호는 폰 밖으로 보내지 않는다. */
    final List<String> withoutNumber;

    private Addressee(List<Store.Recipient> to, String unknown, boolean brokenNumber,
                      List<String> rest, List<String> withoutNumber) {
        this.to = to;
        this.unknown = unknown;
        this.brokenNumber = brokenNumber;
        this.rest = rest;
        this.withoutNumber = withoutNumber;
    }

    private static final String ZERO = "[0공영]";
    private static final String DIGIT = "[0-9공영일이삼사오육륙칠팔구]";
    private static final Pattern NUMBER = Pattern.compile("(?<![0-9])(" + ZERO + "[\\s-]*[1일][\\s-]*" + ZERO
            + "(?:[\\s-]*에?[\\s-]*" + DIGIT + "){8})(?![0-9])\\s*번?\\s*(으로|로|한테|에게|에다가?|에)?(?=\\s|$|[^가-힣]|문자|메시지|보내)\\s*");
    private static final Pattern NUMBER_START =
            Pattern.compile("^" + ZERO + "[\\s-]*[1일][\\s-]*" + ZERO + "[\\s-]*" + DIGIT + "[\\s-]*" + DIGIT);
    private static final Pattern SEND = Pattern.compile("^(?:문자|메시지|메세지)?\\s*(?:로|를|좀)?\\s*(?:보내|전해)");

    private static final String TALK = "(?:카\\s?톡|까\\s?톡|카카오\\s?톡)";
    private static final Pattern NAME_ONLY = Pattern.compile("^(.{1,12}?)\\s+((?:문자|메시지|메세지)\\s*(?:보내|전해)\\s*(?:줘|줘요|주세요|줄래)?[.!]?)$");

    private static final String MSG = "(?:문자|메시지|메세지)(?:로|를|좀)?";
    private static final String GIVE = "(?:보내|전해)\\s*(?:줘요|줘|주세요|줄래)";
    private static final String TO = "(?:한테|에게|께)";
    private static final Pattern ORDER_FIRST = Pattern.compile("^" + MSG + "\\s*" + GIVE + "[,.]?\\s+(.+)$");
    private static final Pattern MSG_FIRST = Pattern.compile("^" + MSG + "\\s+(.{1,12}?" + TO + "\\s.*(?:보내|전해)\\s*(?:줘요|줘|주세요|줄래)?[.!]?)$");
    private static final Pattern ORDER_MIDDLE = Pattern.compile(
            "^(.{1,12}?" + TO + ")\\s*(?:" + MSG + ")?\\s*" + GIVE + "[,.]?\\s+(.+[라다냐자]고)[.!]?$");
    private static final Pattern RATHER = Pattern.compile("^(.{1,12}?)\\s*(?:말고|아니고|아니라)\\s+(.+)$");
    private static final Pattern QUOTED_TO = Pattern.compile(
            "^(\\S+(?:\\s+(?:씨|님))?)\\s+(.+[라다냐자]고\\s*(?:" + MSG + "\\s*)?(?:보내|전해)\\s*(?:줘요|줘|주세요|줄래)?[.!]?)$");
    private static final Pattern ORDER_ONLY = Pattern.compile(
            "^(?:" + MSG + "\\s*(?:하나만|하나|한\\s?통|좀)?\\s*(?:보내|전해|전송|써)?|보내|전해|전송)"
                    + "\\s*(?:줘요|줘|주세요|줄래|기|고\\s?싶어|하기|해\\s?줘)?[.!?]?$");

    private static final String ORDER = "(?:(?:보내|전송하|쓰|하)기(?:\\s*해\\s?(?:줘|주세요))?|(?:보내|전송해|써|적어|남겨|해)\\s*(?:줘요|줘라|줘|주세요|줄래|줄래요|달라고|봐)"
            + "|보내|보내라|보내자|보낼래|보낼게|보낼게요|보내고\\s?싶어|보내려고|보내야\\s?돼|전송|전송해|쓸래|할래)";
    private static final Pattern NAME_ORDER = Pattern.compile("^(.{1,12}?)\\s*" + TO + "?\\s*(?:" + MSG
            + "\\s*(?:하나만|하나|한\\s?통|좀)?\\s*" + ORDER + ")[.!?]?$");
    private static final Pattern TO_ORDER = Pattern.compile("^(.{1,12}?)\\s*" + TO
            + "\\s*(?:보내|전송하)기(?:\\s*해\\s?(?:줘|주세요))?[.!?]?$");
    private static final Pattern QUOTED_ORDER = Pattern.compile("^(.+[라다냐자]고)\\s*(?:" + MSG
            + ")?\\s*(?:하나만|하나|한\\s?통|좀)?\\s*(?:(?:보내|전송하)기(?:\\s*해\\s?(?:줘|주세요))?"
            + "|(?:보내|전송해|써|적어|남겨)\\s*(?:줘요|줘라|줘|주세요|줄래|줄래요|봐)|보내|보내라|전송|전송해)[.!?]?$");

    /** "막내둥이에게 문자보내기", "막내둥이 문자 하나 써 줘"처럼 여러 가지로 하는 지시를 "보내 줘"로 맞춘다. */
    private static String plainOrder(String t, List<Store.Recipient> registered, List<Store.Recipient> contacts) {
        Matcher m = NAME_ORDER.matcher(t);
        if (m.matches() && !person(m.group(1), false, registered, contacts).isEmpty()) {
            return m.group(1) + "한테 문자 보내 줘";
        }
        m = TO_ORDER.matcher(t);
        if (m.matches()) return m.group(1) + "한테 문자 보내 줘";
        m = QUOTED_ORDER.matcher(t);
        return m.matches() ? m.group(1) + " 보내 줘" : t;
    }

    /** 말의 순서를 "누구한테 무엇이라고 보내 줘"로 맞춘다. "콩콩이 말고 막내둥이한테"에서는 앞사람을 뺀다. */
    static List<String> inOrder(List<String> heard, List<Store.Recipient> registered, List<Store.Recipient> contacts) {
        List<String> out = new ArrayList<>();
        for (String h : heard) {
            if (h == null) continue;
            String t = h.trim();
            Matcher m = ORDER_FIRST.matcher(t);
            if (m.matches()) t = m.group(1).matches(".*[라다냐자]고[.!]?") ? m.group(1) + " 보내 줘" : m.group(1);
            m = MSG_FIRST.matcher(t);
            if (m.matches()) t = m.group(1);
            m = RATHER.matcher(t);
            if (m.matches() && !person(m.group(1), false, registered, contacts).isEmpty()) t = m.group(2);
            m = ORDER_MIDDLE.matcher(t);
            if (m.matches()) t = m.group(1) + " " + m.group(2) + " 보내 줘";
            out.add(plainOrder(t, registered, contacts));
        }
        return out;
    }

    /** "문자 보내 줘"처럼 받는 사람도 내용도 없는 말. */
    static boolean onlyOrder(List<String> heard) {
        return !heard.isEmpty() && ORDER_ONLY.matcher(heard.get(0)).matches();
    }

    /** "막내딩이"처럼 한마디이고 문장으로 끝나지 않으면 이름을 잘못 들은 것으로 본다. "도착했어"는 내용이다. */
    static boolean soundsLikeName(String said) {
        String t = SpeechParser.strip(said);
        return t.length() >= 2 && t.length() <= 8 && !t.matches(".*(?:[어아해야요지까네게니래자줘다고음임중]|ㅋ+|ㅎ+)$");
    }

    private static final Pattern TALK_ORDER = Pattern.compile("^(?:.*?(?<!면)(?<!면\\s))?" + TALK
            + "\\s*(?:으로|로|을|를|좀)?\\s*(?:하나만|하나|한\\s?통|답장)?\\s*" + ORDER + "[.!?]?$");
    private static final Pattern BY_TALK = Pattern.compile("^(?:.{1,12}?" + TO + "\\s*" + TALK
            + "(?:으로|로)\\s+(?!보냈|보낸|봤|줬|온|왔).+|" + TALK + "(?:으로|로)\\s.*(?:보내|전해)\\s*(?:줘요|줘|주세요|줄래|기)[.!?]?)$");
    private static final Pattern NAME_TALK = Pattern.compile("^(.{1,12}?)\\s*" + TO + "?\\s*" + TALK + "[.!?]?$");

    /** 카카오톡으로 보내 달라는 말. 이 앱은 문자만 보내므로 문자로 잘못 보내지 않게 가려낸다. "카톡 봤어?"는 내용이다. */
    static boolean forTalk(String heard, List<Store.Recipient> registered, List<Store.Recipient> contacts) {
        String t = heard.trim();
        Matcher m = NAME_TALK.matcher(t);
        return TALK_ORDER.matcher(t).matches() || BY_TALK.matcher(t).matches()
                || m.matches() && !person(m.group(1), false, registered, contacts).isEmpty();
    }

    /** "내용을 말해주세요"에 내용 대신 받는 사람을 바꾸거나 다시 불렀는지. "엄마한테 전화해"처럼 다른 사람이 나오는 내용은 그대로 둔다. */
    static boolean redirects(String said, List<String> heard, Store.Recipient target,
                             List<Store.Recipient> registered, List<Store.Recipient> contacts) {
        if (forTalk(said, registered, contacts)) return true;
        Addressee c = change(heard, registered, contacts);
        if (c != null && (said.trim().matches("(?:받는\\s?사람|수신자|사람(?:을|를|좀)?\\s*(?:바꿔|바꾸|변경)).*")
                || !c.to.isEmpty() && said.matches(".*(?:말고|아니고|아니라|바꿔|변경).*"))) return true;
        List<Store.Recipient> to = find(heard, registered, contacts).to;
        return !to.isEmpty() && (SpeechParser.COMMAND.matcher(heard.get(0)).find()
                || to.size() == 1 && to.get(0).number.equals(target.number));
    }

    static Addressee find(List<String> heard, List<Store.Recipient> registered, List<Store.Recipient> contacts) {
        String number = null;
        List<String> rest = new ArrayList<>();
        for (String h : heard) {
            if (h == null) continue;
            Matcher m = NUMBER.matcher(h.trim());
            if (!m.find()) continue;
            String before = h.trim().substring(0, m.start()).trim();
            String after = h.trim().substring(m.end()).trim();
            // 말 중간의 번호는 "…로 보내 줘"일 때만 받는 번호다. 아니면 문자 내용이다.
            if (!before.isEmpty() && (m.group(2) == null || !SEND.matcher(after).find())) continue;
            if (number == null) number = digits(m.group(1));
            rest.add((before + " " + after).trim());
        }
        if (number != null) {
            Store.Recipient r = new Store.Recipient(pretty(number), number);
            for (List<Store.Recipient> people : java.util.Arrays.asList(contacts, registered)) {
                for (Store.Recipient p : people) {
                    if (number.equals(mobile(p.number))) r = p;
                }
            }
            return new Addressee(Collections.singletonList(r), null, false, rest, rest);
        }
        List<Store.Recipient> to = Collections.emptyList();
        String unknown = null;
        boolean first = true;
        for (String h : heard) {
            if (h == null || h.trim().isEmpty()) continue;
            if (first && NUMBER_START.matcher(h.trim()).find()) {
                return new Addressee(to, null, true, heard, Collections.emptyList());
            }
            Matcher m = SpeechParser.TO.matcher(h.trim());
            if (m.matches()) {
                if (to.isEmpty()) to = match(m.group(1), registered, contacts);
                if (first && SpeechParser.strip(m.group(1)).length() >= 2
                        && SpeechParser.COMMAND.matcher(m.group(2)).find()) unknown = m.group(1).trim();
                rest.add(m.group(2));
            } else {
                // "엄마 문자 보내 줘"처럼 조사 없이 부르면 이름이 똑같을 때만 받는 사람으로 본다.
                Matcher only = NAME_ONLY.matcher(h.trim());
                if (to.isEmpty() && only.matches()) to = named(only.group(1), registered, contacts);
                Matcher quoted = QUOTED_TO.matcher(h.trim());
                if (quoted.matches()) {
                    List<Store.Recipient> p = named(quoted.group(1).replaceFirst("\\s*(?:씨|님)$", ""), registered, contacts);
                    if (to.isEmpty()) to = p;
                    if (!p.isEmpty() && p.equals(to)) {
                        rest.add(quoted.group(2));
                        first = false;
                        continue;
                    }
                }
                int space = h.trim().indexOf(' ');
                List<Store.Recipient> called = space < 0 || only.matches() ? Collections.emptyList()
                        : nickname(h.trim().substring(0, space), registered);
                if (to.isEmpty()) to = called;
                if (!called.isEmpty() && called.equals(to)) rest.add(h.trim().substring(space + 1).trim());
                else rest.add(only.matches() && !to.isEmpty() ? only.group(2) : h);
            }
            first = false;
        }
        // 못 찾은 이름은 내용에서 뺀다. 이름을 다시 물어 그 내용을 다른 사람에게 보내게 된다.
        if (to.isEmpty()) return new Addressee(to, unknown, false, unknown == null ? heard : rest, heard);
        return new Addressee(to, null, false, rest, heard);
    }

    private static List<Store.Recipient> named(
            String said, List<Store.Recipient> registered, List<Store.Recipient> contacts) {
        for (List<Store.Recipient> people : java.util.Arrays.asList(registered, contacts)) {
            List<Store.Recipient> hit = new ArrayList<>();
            for (Store.Recipient p : people) {
                if (SpeechParser.strip(p.name).equals(SpeechParser.strip(said))) hit.add(p);
            }
            if (!hit.isEmpty()) return distinct(hit);
        }
        return Collections.emptyList();
    }

    private static final Pattern WHO = Pattern.compile("^(?:받는\\s?사람|수신자|상대)(?:을|를|은|만|좀)?(?:\\s+(.*))?$");
    private static final Pattern NOT_BUT = Pattern.compile("^.+?\\s*(?:말고|아니고|아니라|아니야|아니에요)[,\\s]\\s*(.+)$");
    private static final Pattern WRONG = Pattern.compile("^(?:사람|이름|받는\\s?사람|수신자|상대)(?:이|가|은|는)?\\s*(?:틀렸|틀려|잘못|아니).*$");
    private static final Pattern NOT_HIM = Pattern.compile("^(.{1,12}?)(?:이|가)?\\s*(?:아니야|아니에요|아니라고|아니라니까|아닌데)$");
    private static final Pattern BY = Pattern.compile("^(.{1,12}?)(?:으로|로)\\s*(?:(?:보내|전해|해)\\s*(?:줘요|줘|주세요|줄래|라)?)?$");
    private static final Pattern CHANGE = Pattern.compile("^(.*?)\\s*(?:으로|로|한테|에게|께)?\\s*(?:바꿔|바꾸|변경|고쳐)"
            + "\\s*(?:해\\s?줘|해\\s?주세요|줘|줘요|주세요|줄래|해)?$");
    private static final Pattern ONLY_TO = Pattern.compile("^(.{1,12}?)\\s*(?:한테|에게|께)\\s*(?:문자|메시지|메세지)?"
            + "\\s*(?:(?:보내|전해)\\s*(?:줘|줘요|주세요|줄래|라|라고|라니까|달라고)?|로|요|야|라고|라니까)?$");

    /**
     * 받는 사람만 말했거나 바꿔 달라는 말이면 그 사람, 아니면 null.
     * 바꿔 달라면서 이름이 없거나 못 찾았으면 to가 비어 있다.
     */
    static Addressee change(List<String> heard, List<Store.Recipient> registered, List<Store.Recipient> contacts) {
        Addressee missing = null;
        boolean first = true;
        for (String h : heard) {
            if (h == null || h.trim().isEmpty()) continue;
            String t = h.trim().replaceAll("[.!?,]+$", "")
                    .replaceFirst("^(?:아니(?:야|요|에요)?|아냐|잠깐만?)[,\\s]+", "")
                    .replaceFirst("^사람(?=(?:을|를|좀)?\\s*(?:바꿔|바꾸|변경))", "받는 사람");
            t = plainOrder(t, registered, contacts);
            boolean asked = false;
            boolean named = false;
            if (t.matches("(?:내용|문구).*")) return null;
            Matcher m = NOT_HIM.matcher(t);
            if (WRONG.matcher(t).matches() || m.matches() && !person(m.group(1), false, registered, contacts).isEmpty()) {
                return new Addressee(Collections.emptyList(), null, false, heard, heard);
            }
            m = WHO.matcher(t);
            if (m.matches()) {
                asked = true;
                t = m.group(1) == null ? "" : m.group(1);
            }
            m = NOT_BUT.matcher(t);
            if (m.matches()) {
                named = true;
                t = m.group(1);
            }
            m = CHANGE.matcher(t);
            if (m.matches()) {
                asked = true;
                t = m.group(1);
            }
            m = ONLY_TO.matcher(t);
            if (m.matches()) {
                named = true;
                t = m.group(1);
            }
            m = BY.matcher(t);
            List<Store.Recipient> to = !asked && !named && m.matches()
                    ? person(m.group(1), false, registered, contacts) : Collections.emptyList();
            if (to.isEmpty() && !t.isEmpty()) to = person(t, asked || named, registered, contacts);
            if (!to.isEmpty()) return new Addressee(to, null, false, heard, heard);
            if (asked && missing == null) missing = new Addressee(to, t.isEmpty() ? null : t, false, heard, heard);
            // 가장 유력한 말이 승인이나 거절이면 다른 후보에서 이름을 찾지 않는다.
            if (first && !asked && SpeechParser.answer(Collections.singletonList(h)) != SpeechParser.Answer.UNKNOWN) {
                return null;
            }
            first = false;
        }
        return missing;
    }

    /** 이름만 말했고 그 이름이 한 명과 똑같다. */
    static boolean known(String said, List<Store.Recipient> registered, List<Store.Recipient> contacts) {
        return named(said, registered, contacts).size() == 1;
    }

    /** "누구에게 보낼까요?"에 대한 대답. */
    static List<Store.Recipient> who(List<String> heard, List<Store.Recipient> registered, List<Store.Recipient> contacts) {
        Addressee a = change(heard, registered, contacts);
        if (a != null && !a.to.isEmpty()) return a.to;
        for (String h : heard) {
            if (h == null || SpeechParser.answer(Collections.singletonList(h)) != SpeechParser.Answer.UNKNOWN) continue;
            List<Store.Recipient> to = person(h.trim().replaceAll("[.!?]+$", ""), true, registered, contacts);
            if (!to.isEmpty()) return to;
        }
        return Collections.emptyList();
    }

    /** 이름 뒤에 붙은 "요", "이라고" 같은 말은 떼고도 찾아본다. */
    private static List<Store.Recipient> person(String said, boolean similar,
                                                List<Store.Recipient> registered, List<Store.Recipient> contacts) {
        List<Store.Recipient> to = findPerson(said, similar, registered, contacts);
        for (String end : new String[] {"(?:라고|라니까|요|야|예요|에요)$", "(?:이라고|이라니까|이요|이야|이에요|씨|님)$"}) {
            String shorter = said.trim().replaceFirst(end, "").trim();
            if (to.isEmpty() && shorter.length() >= 2 && !shorter.equals(said.trim())) {
                to = findPerson(shorter, similar, registered, contacts);
            }
        }
        return to;
    }

    private static List<Store.Recipient> findPerson(String said, boolean similar,
                                                    List<Store.Recipient> registered, List<Store.Recipient> contacts) {
        Matcher m = NUMBER.matcher(said.trim());
        if (m.matches()) {
            String number = digits(m.group(1));
            return Collections.singletonList(new Store.Recipient(pretty(number), number));
        }
        if (similar) return match(said, registered, contacts);
        List<Store.Recipient> to = named(said, registered, contacts);
        return to.isEmpty() ? nickname(said, registered) : to;
    }

    private static final Pattern FULL_NAME = Pattern.compile("^[김이박최정강조윤장임한오서신권황안송류유전홍고문손양배백허남심노]..$");

    /**
     * 등록한 별명은 음성인식이 자주 틀린다("콩콩이"를 "공공이"로). 몇 명뿐이니 조금 더 너그럽게 찾는다.
     * 성과 이름은 한 글자만 달라도 다른 사람이라 여기서 찾지 않는다.
     */
    static List<Store.Recipient> nickname(String said, List<Store.Recipient> registered) {
        String s = SpeechParser.strip(said);
        List<Store.Recipient> best = new ArrayList<>();
        double score = 0.7;
        for (Store.Recipient p : registered) {
            String n = SpeechParser.strip(p.name);
            // "콩콩아 어디야"는 상대를 부르는 말이다.
            if (n.length() < 3 || FULL_NAME.matcher(n).matches() || s.matches(".*[야아]") && !n.matches(".*[야아]")) continue;
            double v = SpeechParser.similarity(s, n);
            if (v < score) continue;
            if (v > score) best.clear();
            score = v;
            best.add(p);
        }
        return distinct(best);
    }

    /** 똑같은 이름, 이름의 일부, 비슷한 소리 순서로 찾는다. 각 단계에서 앱에 등록한 사람이 먼저다. */
    static List<Store.Recipient> match(String said, List<Store.Recipient> registered, List<Store.Recipient> contacts) {
        String full = SpeechParser.strip(said);
        List<String> forms = new ArrayList<>(Collections.singletonList(full));
        String shorter = full.replaceAll("(?:님|씨|이)$", "");
        if (shorter.length() >= 2 && !shorter.equals(full)) forms.add(shorter);
        for (String name : forms) {
            for (boolean exact : new boolean[] {true, false}) {
                if (!exact && name.length() < 2) continue;
                for (List<Store.Recipient> people : java.util.Arrays.asList(registered, contacts)) {
                    List<Store.Recipient> hit = new ArrayList<>();
                    for (Store.Recipient p : people) {
                        String n = SpeechParser.strip(p.name);
                        if (exact ? n.equals(name) : n.contains(name)) hit.add(p);
                    }
                    if (!hit.isEmpty()) return distinct(hit);
                }
            }
        }
        List<Store.Recipient> best = new ArrayList<>();
        double score = SpeechParser.NAME_THRESHOLD;
        if (full.length() < 2) return best;
        for (List<Store.Recipient> people : java.util.Arrays.asList(registered, contacts)) {
            for (Store.Recipient p : people) {
                double s = SpeechParser.similarity(full, SpeechParser.strip(p.name));
                if (s <= SpeechParser.NAME_THRESHOLD || s < score) continue;
                if (s > score) best.clear();
                score = s;
                best.add(p);
            }
        }
        return best.isEmpty() ? nickname(said, registered) : distinct(best);
    }

    private static List<Store.Recipient> distinct(List<Store.Recipient> in) {
        List<Store.Recipient> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Store.Recipient r : in) {
            String n = mobile(r.number);
            if (seen.add(n == null ? r.number : n)) out.add(r);
        }
        return out;
    }

    /** "몇 번이에요?"에 대한 대답. 못 알아들으면 -1. */
    static int choice(List<String> heard, List<Store.Recipient> people) {
        String[] words = {"1|일|첫|하나", "2|이|두|둘", "3|삼|세|셋", "4|사|네(?=번)|넷"};
        for (String h : heard) {
            if (h == null) continue;
            String t = SpeechParser.strip(h);
            for (int i = 0; i < Math.min(words.length, people.size()); i++) {
                if (t.matches("(?:" + words[i] + ")(?:번째|번|째)?(?:이요|요|이야|이에요|입니다|으로|로)?")) return i;
            }
            int byName = -1;
            for (int i = 0; i < people.size(); i++) {
                if (!SpeechParser.strip(people.get(i).name).equals(t)) continue;
                byName = byName == -1 ? i : -2;
            }
            if (byName >= 0) return byName;
        }
        return -1;
    }

    static String digits(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) {
            int i = "공일이삼사오육칠팔구".indexOf(c);
            if (c >= '0' && c <= '9') out.append(c);
            else if (c == '영') out.append('0');
            else if (c == '륙') out.append('6');
            else if (i >= 0) out.append(i);
        }
        return out.toString();
    }

    /** 문자를 받을 수 있는 휴대전화 번호면 숫자만 남겨 돌려주고, 아니면 null. */
    static String mobile(String number) {
        String d = number.replaceAll("[^0-9+]", "").replaceFirst("^(?:\\+|00)820?", "0");
        return d.matches("01[016789][0-9]{7,8}") ? d : null;
    }

    static String pretty(String d) {
        return d.substring(0, 3) + "-" + d.substring(3, d.length() - 4) + "-" + d.substring(d.length() - 4);
    }

    /** 연락처에 없이 번호로만 부른 사람 */
    static boolean isNumber(Store.Recipient r) {
        return r.name.equals(r.number) || r.name.matches("01[0-9]-[0-9]{3,4}-[0-9]{4}");
    }

    /** 번호로 부른 사람은 숫자를 하나씩 읽는다. */
    static String say(Store.Recipient r) {
        return isNumber(r) ? sayDigits(r.name) : r.name;
    }

    static String sayDigits(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c >= '0' && c <= '9') out.append("공일이삼사오육칠팔구".charAt(c - '0'));
            else if (c == '-') out.append(", ");
        }
        return out.toString();
    }

    static List<Store.Recipient> contacts(ContentResolver resolver) {
        List<Store.Recipient> out = new ArrayList<>();
        try (Cursor c = resolver.query(Phone.CONTENT_URI,
                new String[] {Phone.DISPLAY_NAME, Phone.NUMBER}, null, null, null)) {
            while (c != null && c.moveToNext()) {
                String name = c.getString(0);
                String number = c.getString(1) == null ? null : mobile(c.getString(1));
                if (name != null && !name.trim().isEmpty() && number != null) {
                    out.add(new Store.Recipient(name.trim(), number));
                }
            }
        }
        return out;
    }
}
