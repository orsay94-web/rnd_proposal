package app.voicesms;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 받는 사람과 문구를 폰 안에만 저장한다. */
final class Store {
    static final class Recipient {
        final String name;
        final String number;

        Recipient(String name, String number) {
            this.name = name;
            this.number = number;
        }
    }

    final List<Recipient> recipients = new ArrayList<>();
    final List<String> phrases = new ArrayList<>();
    /** 연락처 권한은 없어도 쓸 수 있으므로 한 번만 묻는다. */
    boolean askedContacts;
    /** 비어 있으면 Claude를 쓰지 않는다. */
    String claudeKey;

    /** 게이트웨이가 추가 설정을 받지 않는다. */
    boolean claudePlain;

    /** 앱이 미디어 소리를 꺼 둔 상태다. */
    boolean muted;

    private final SharedPreferences prefs;

    Store(Context c) {
        prefs = c.getSharedPreferences("store", Context.MODE_PRIVATE);
        askedContacts = prefs.getBoolean("askedContacts", false);
        claudeKey = prefs.getString("claudeKey", "");
        muted = prefs.getBoolean("muted", false);
        claudePlain = prefs.getBoolean("claudePlain", false);
        try {
            JSONArray r = new JSONArray(prefs.getString("recipients", "[]"));
            for (int i = 0; i < r.length(); i++) {
                JSONObject o = r.getJSONObject(i);
                recipients.add(new Recipient(o.getString("name"), o.getString("number")));
            }
            String saved = prefs.getString("phrases", null);
            if (saved == null) {
                phrases.addAll(Arrays.asList(
                        "지금 출발해", "도착했어", "10분 늦어", "운전 중이야. 이따 연락할게", "어디야?", "전화해 줘"));
            } else {
                JSONArray p = new JSONArray(saved);
                for (int i = 0; i < p.length(); i++) phrases.add(p.getString(i));
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    List<String> names() {
        List<String> out = new ArrayList<>();
        for (Recipient r : recipients) out.add(r.name);
        return out;
    }

    void setMuted(boolean on) {
        muted = on;
        prefs.edit().putBoolean("muted", on).apply();
    }

    void save() {
        try {
            JSONArray r = new JSONArray();
            for (Recipient x : recipients) {
                r.put(new JSONObject().put("name", x.name).put("number", x.number));
            }
            prefs.edit()
                    .putString("recipients", r.toString())
                    .putString("phrases", new JSONArray(phrases).toString())
                    .putBoolean("askedContacts", askedContacts)
                    .putString("claudeKey", claudeKey)
                    .putBoolean("claudePlain", claudePlain)
                    .apply();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }
}
