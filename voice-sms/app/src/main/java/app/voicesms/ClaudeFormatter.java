package app.voicesms;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/**
 * 음성인식 후보를 Claude에게 보내 받는 사람과 문자 내용으로 정리한다. 전화번호는 보내지 않는다.
 * 인하대 안뇽 GPT(베이즈)의 API Gateway를 쓴다. Anthropic Messages API와 형식이 같다.
 * 문서: https://docs.mindlogic.ai/docs/inha-ac/api-gateway/reference/messages-api
 */
final class ClaudeFormatter {
    static final String MODEL = "claude-haiku-5-5";
    /** 베이즈 서버는 둘로 나뉘어 있고, 키는 발급한 서버에서만 통한다. 인하대는 NCP 쪽이다. */
    static final String NCP = "https://api.baze.co";
    static final String AWS = "https://factchat-cloud.mindlogic.ai";
    /** 시험용 주소. 앱에서는 쓰지 않는다. */
    static String testEndpoint;

    /** "baze_" + 32자 + 서버 이름을 섞어 계산한 확인용 6자. 공식 CLI(@mindlogic-ai/baze)의 keys.js와 같은 규칙이다. */
    private static final Pattern TAGGED = Pattern.compile("(baze_[0-9A-Za-z]{32})([0-9A-Za-z]{6})");
    private static final String BASE62 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

    private static final String SYSTEM = "운전 중인 사용자가 말한 내용을 휴대폰 문자로 정리한다.\n"
            + "입력은 JSON이다. heard는 같은 말을 음성인식기가 받아 적은 후보들로, 틀린 단어가 섞여 있다. "
            + "recipients는 등록된 받는 사람, phrases는 사용자가 자주 쓰는 문구다.\n"
            + "- text: 받는 사람에게 그대로 보낼 문자. 후보와 문맥을 비교해 잘못 들린 단어, 띄어쓰기, 문장부호를 고치고 "
            + "\"어\", \"음\" 같은 군말과 \"문자 보내 줘\" 같은 지시는 뺀다. \"늦는다고 해 줘\"처럼 전해 달라는 말은 "
            + "직접 하는 말(\"늦을 것 같아\")로 바꾼다. 말투를 지시하면 따르고, 없으면 사용자의 말투를 유지한다.\n"
            + "- 말하지 않은 사실, 인사, 이모티콘을 덧붙이지 않는다. 숫자, 시간, 장소, 부정 표현은 바꾸지 않는다.\n"
            + "- recipient: 말에서 부른 사람과 맞는 recipients의 이름을 그대로 쓴다. 목록에 없는 사람에게 보내 달라고 했으면 부른 이름을 그대로 쓴다. 받는 사람을 부르지 않았으면 빈 문자열.\n"
            + "- 뜻을 알 수 없으면 text를 빈 문자열로 둔다.\n"
            + "설명 없이 {\"recipient\":\"...\",\"text\":\"...\"} 형식의 JSON만 출력한다.";

    static final class HttpException extends IOException {
        final int status;
        final String body;

        HttpException(int status, String body) {
            super("HTTP " + status + " " + body);
            this.status = status;
            this.body = body;
        }

        String shortMessage() {
            return getMessage().substring(0, Math.min(200, getMessage().length()));
        }
    }

    /** 연결은 됐지만 답을 쓸 수 없다. */
    static final class BadAnswerException extends IOException {
        BadAnswerException(String message) {
            super(message);
        }
    }

    private static boolean badAnswer(Exception e) {
        return e instanceof BadAnswerException || e instanceof JSONException;
    }

    private static final Pattern REASON = Pattern.compile("\"reason\"\\s*:\\s*\"(\\w+)\"");

    private ClaudeFormatter() {}

    /** 복사할 때 섞인 공백, 줄바꿈, 따옴표, 보이지 않는 글자와 앞의 "Bearer"를 뺀다. */
    static String cleanKey(String pasted) {
        return pasted.replaceFirst("(?i)^\\W*bearer\\s+", "").replaceAll("[^\\x21-\\x7E]|[\"'`]", "");
    }

    private static boolean issuedBy(String deployment, String key) {
        Matcher m = TAGGED.matcher(key);
        if (!m.matches()) return false;
        CRC32 crc = new CRC32();
        crc.update((deployment + ":" + m.group(1)).getBytes(StandardCharsets.UTF_8));
        long value = crc.getValue();
        StringBuilder tag = new StringBuilder();
        for (int i = 0; i < 6; i++, value /= 62) tag.insert(0, BASE62.charAt((int) (value % 62)));
        return tag.toString().equals(m.group(2));
    }

    static String server(String key) {
        return issuedBy("aws", key) ? AWS : NCP;
    }

    /** 서버가 키를 모른다고 할 때 그 이유를 키 모양에서 찾는다. */
    private static String unknownKey(String key, HttpException e) {
        if (issuedBy("ncp", key) || issuedBy("aws", key)) {
            return "키는 온전한데 서버가 거절했어요. (" + URI.create(server(key)).getHost() + ", " + e.shortMessage() + ")";
        }
        if (issuedBy("opm", key)) return "별도로 설치된 서버의 키라서 이 앱에서는 쓸 수 없어요.";
        if (key.startsWith("baze_")) return "키가 잘못 복사됐어요. 전체를 다시 복사해 주세요.";
        return "서버에 없는 키예요. (" + e.shortMessage() + ")";
    }

    /** 키를 저장할 때 보여 줄 자세한 원인. 문서의 401, 403 설명을 따른다. */
    static String detail(Exception e, String key) {
        if (badAnswer(e)) return "연결은 됐지만 서버가 예상과 다른 답을 보냈어요. (" + e.getMessage() + ")";
        if (!(e instanceof HttpException)) return "인터넷 연결을 확인해 주세요.";
        HttpException h = (HttpException) e;
        Matcher m = REASON.matcher(h.body);
        switch (m.find() ? m.group(1) : "") {
            case "revoked": return "삭제된 키예요. 새 키를 만들어 주세요.";
            case "disabled": return "꺼져 있는 키예요. API Gateway 화면에서 다시 켜 주세요.";
            case "admin_disabled": return "학교 관리자가 끈 키예요. 관리자에게 문의하거나 새 키를 만들어 주세요.";
            case "auto_disabled": return "오래 쓰지 않아 자동으로 꺼진 키예요. 새 키를 만들어 주세요.";
            case "held": return "학교에서 검토 중인 키예요. 관리자에게 문의해 주세요.";
            case "rejected": return "검토에서 거절된 키예요. 새 키를 만들어 주세요.";
            case "expired": return "만료된 키예요. 재발급하거나 새 키를 만들어 주세요.";
            default:
        }
        if (h.status == 401) return unknownKey(key, h);
        if (h.body.contains("8016")) return "이 네트워크에서는 쓸 수 없는 키예요. 와이파이나 LTE로 바꿔 보세요.";
        return "서버 응답: " + h.shortMessage();
    }

    static String reason(Exception e) {
        if (badAnswer(e)) return "Claude의 답을 읽지 못해서";
        int status = e instanceof HttpException ? ((HttpException) e).status : 0;
        switch (status) {
            case 0: return "연결이 안 돼서";
            case 401: return "API 키가 맞지 않아서";
            case 402: return "크레딧이 부족해서";
            case 403: return "학교 서비스가 접속을 막아서";
            case 429: return "사용 한도를 넘어서";
            default: return "서버 오류 " + status + "번으로";
        }
    }

    /** 게이트웨이가 출력 형식이나 생각 끄기를 받지 않는다. 다음부터는 처음부터 빼고 보낸다. */
    static volatile boolean plain;

    /** 말하는 동안 서버와 미리 연결해 둔다. 개인 정보는 보내지 않는다. */
    static void warmUp(String key) {
        if (testEndpoint != null) return;
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(server(key) + "/").openConnection();
                c.setConnectTimeout(4_000);
                c.setReadTimeout(4_000);
                c.setInstanceFollowRedirects(false);
                InputStream in = c.getResponseCode() < 400 ? c.getInputStream() : c.getErrorStream();
                if (in != null) read(in);
            } catch (IOException | RuntimeException e) {
                Log.w("VoiceSms", "warm up failed", e);
            }
        }).start();
    }

    /** 네트워크를 쓰므로 메인 스레드에서 부르지 않는다. text가 비어 있으면 뜻을 알 수 없다는 뜻이다. */
    static SpeechParser.Result format(String key, List<String> heard, List<String> names, List<String> phrases)
            throws IOException, JSONException {
        try {
            return call(key, request(heard, names, phrases, !plain), names);
        } catch (HttpException e) {
            // 게이트웨이가 출력 형식 지정을 받지 않으면 프롬프트의 형식 안내만으로 다시 요청한다.
            if (e.status != 400) throw e;
            plain = true;
            return call(key, request(heard, names, phrases, false), names);
        }
    }

    private static SpeechParser.Result call(String key, JSONObject body, List<String> names)
            throws IOException, JSONException {
        HttpURLConnection c = (HttpURLConnection) new URL(
                testEndpoint != null ? testEndpoint : server(key) + "/v1/gateway/claude/v1/messages/").openConnection();
        // 끊지 않고 두어 다음 요청이 같은 연결을 쓰게 한다.
        c.setConnectTimeout(4_000);
        c.setReadTimeout(6_000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("content-type", "application/json");
        c.setRequestProperty("x-api-key", key);
        c.setRequestProperty("anthropic-version", "2023-06-01");
        c.getOutputStream().write(body.toString().getBytes(StandardCharsets.UTF_8));
        int status = c.getResponseCode();
        if (status != 200) {
            InputStream err = c.getErrorStream();
            throw new HttpException(status, err == null ? "" : read(err));
        }
        return parse(new JSONObject(read(c.getInputStream())), names);
    }

    static JSONObject request(List<String> heard, List<String> names, List<String> phrases, boolean schemaFormat)
            throws JSONException {
        JSONObject input = new JSONObject()
                .put("heard", array(heard))
                .put("recipients", array(names))
                .put("phrases", array(phrases));
        JSONObject string = new JSONObject().put("type", "string");
        JSONObject schema = new JSONObject()
                .put("type", "object")
                .put("properties", new JSONObject().put("recipient", string).put("text", string))
                .put("required", new JSONArray().put("recipient").put("text"))
                .put("additionalProperties", false);
        JSONObject output = new JSONObject().put("effort", "low");
        if (schemaFormat) output.put("format", new JSONObject().put("type", "json_schema").put("schema", schema));
        JSONObject body = new JSONObject()
                .put("model", MODEL)
                .put("max_tokens", 1500)
                .put("system", SYSTEM)
                .put("output_config", output)
                .put("messages", new JSONArray().put(new JSONObject()
                        .put("role", "user").put("content", input.toString())));
        // 짧은 문장을 다듬는 일이라 생각 없이 바로 답하게 한다.
        if (schemaFormat) body.put("thinking", new JSONObject().put("type", "disabled"));
        return body;
    }

    static SpeechParser.Result parse(JSONObject response, List<String> names) throws IOException, JSONException {
        String stop = response.optString("stop_reason");
        if (!"end_turn".equals(stop)) throw new BadAnswerException("stop_reason " + stop);
        JSONArray content = response.getJSONArray("content");
        String json = null;
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.getJSONObject(i);
            if ("text".equals(block.optString("type"))) json = block.getString("text");
        }
        int from = json == null ? -1 : json.indexOf('{');
        int to = json == null ? -1 : json.lastIndexOf('}');
        if (from < 0 || to < from) throw new BadAnswerException("no json");
        JSONObject out = new JSONObject(json.substring(from, to + 1));
        String name = out.getString("recipient").trim();
        int who = names.indexOf(name);
        if (who < 0 && !name.isEmpty()) who = SpeechParser.Result.UNREGISTERED;
        return new SpeechParser.Result(who, out.getString("text").trim(),
                who == SpeechParser.Result.UNREGISTERED ? name : null);
    }

    private static JSONArray array(Collection<String> c) {
        return new JSONArray(c);
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
