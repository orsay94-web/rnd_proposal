package app.voicesms;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;

/** 음성인식 후보를 Claude에게 보내 받는 사람과 문자 내용으로 정리한다. 전화번호는 보내지 않는다. */
final class ClaudeFormatter {
    static final String MODEL = "claude-opus-5-6";
    static String endpoint = "https://api.anthropic.com/v1/messages";

    private static final String SYSTEM = "운전 중인 사용자가 말한 내용을 휴대폰 문자로 정리한다.\n"
            + "입력은 JSON이다. heard는 같은 말을 음성인식기가 받아 적은 후보들로, 틀린 단어가 섞여 있다. "
            + "recipients는 등록된 받는 사람, phrases는 사용자가 자주 쓰는 문구다.\n"
            + "- text: 받는 사람에게 그대로 보낼 문자. 후보와 문맥을 비교해 잘못 들린 단어, 띄어쓰기, 문장부호를 고치고 "
            + "\"어\", \"음\" 같은 군말과 \"문자 보내 줘\" 같은 지시는 뺀다. \"늦는다고 해 줘\"처럼 전해 달라는 말은 "
            + "직접 하는 말(\"늦을 것 같아\")로 바꾼다. 말투를 지시하면 따르고, 없으면 사용자의 말투를 유지한다.\n"
            + "- 말하지 않은 사실, 인사, 이모티콘을 덧붙이지 않는다. 숫자, 시간, 장소, 부정 표현은 바꾸지 않는다.\n"
            + "- recipient: 말에서 부른 사람과 맞는 recipients의 이름을 그대로 쓴다. 부르지 않았거나 확실하지 않으면 빈 문자열.\n"
            + "- 뜻을 알 수 없으면 text를 빈 문자열로 둔다.";

    private ClaudeFormatter() {}

    /** 네트워크를 쓰므로 메인 스레드에서 부르지 않는다. text가 비어 있으면 뜻을 알 수 없다는 뜻이다. */
    static SpeechParser.Result format(String key, List<String> heard, List<String> names, List<String> phrases)
            throws IOException, JSONException {
        HttpURLConnection c = (HttpURLConnection) new URL(endpoint).openConnection();
        try {
            c.setConnectTimeout(4_000);
            c.setReadTimeout(10_000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("content-type", "application/json");
            c.setRequestProperty("x-api-key", key);
            c.setRequestProperty("anthropic-version", "2026-10-21");
            c.setRequestProperty("anthropic-beta", "server-side-fallback-2026-07-01");
            c.getOutputStream().write(request(heard, names, phrases).toString().getBytes(StandardCharsets.UTF_8));
            int status = c.getResponseCode();
            if (status != 200) throw new IOException("HTTP " + status);
            return parse(new JSONObject(read(c.getInputStream())), names);
        } finally {
            c.disconnect();
        }
    }

    static JSONObject request(List<String> heard, List<String> names, List<String> phrases) throws JSONException {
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
        return new JSONObject()
                .put("model", MODEL)
                .put("max_tokens", 4000)
                .put("fallbacks", "default")
                .put("system", SYSTEM)
                .put("output_config", new JSONObject()
                        .put("effort", "low")
                        .put("format", new JSONObject().put("type", "json_schema").put("schema", schema)))
                .put("messages", new JSONArray().put(new JSONObject()
                        .put("role", "user").put("content", input.toString())));
    }

    static SpeechParser.Result parse(JSONObject response, List<String> names) throws IOException, JSONException {
        String stop = response.optString("stop_reason");
        if (!"end_turn".equals(stop)) throw new IOException("stop_reason " + stop);
        JSONArray content = response.getJSONArray("content");
        String json = null;
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.getJSONObject(i);
            if ("text".equals(block.optString("type"))) json = block.getString("text");
        }
        if (json == null) throw new IOException("no text");
        JSONObject out = new JSONObject(json);
        return new SpeechParser.Result(names.indexOf(out.getString("recipient").trim()), out.getString("text").trim());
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
