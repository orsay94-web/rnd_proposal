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
        /** 카카오톡 상대. 이때 name은 부른 이름이고 번호는 없다. */
        final boolean kakao;

        Recipient(String name, String number) {
            this(name, number, false);
        }

        private Recipient(String name, String number, boolean kakao) {
            this.name = name;
            this.number = number;
            this.kakao = kakao;
        }

        static Recipient kakao(String room) {
            return new Recipient(room, room, true);
        }
    }

    final List<Recipient> recipients = new ArrayList<>();
    final List<String> phrases = new ArrayList<>();
    int selected;
    boolean keepScreenOn;
    /** 앱을 열면 바로 듣는다. */
    boolean listenOnOpen;
    /** 연락처 권한은 없어도 쓸 수 있으므로 한 번만 묻는다. */
    boolean askedContacts;
    /** 비어 있으면 Claude를 쓰지 않는다. */
    String claudeKey;

    private final SharedPreferences prefs;

    Store(Context c) {
        prefs = c.getSharedPreferences("store", Context.MODE_PRIVATE);
        keepScreenOn = prefs.getBoolean("keepScreenOn", false);
        listenOnOpen = prefs.getBoolean("listenOnOpen", true);
        askedContacts = prefs.getBoolean("askedContacts", false);
        claudeKey = prefs.getString("claudeKey", "");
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
        selected = Math.max(0, Math.min(prefs.getInt("selected", 0), recipients.size() - 1));
    }

    Recipient current() {
        return recipients.isEmpty() ? null : recipients.get(selected);
    }

    List<String> names() {
        List<String> out = new ArrayList<>();
        for (Recipient r : recipients) out.add(r.name);
        return out;
    }

    void removeRecipient(int i) {
        recipients.remove(i);
        if (i < selected) selected--;
        selected = Math.max(0, Math.min(selected, recipients.size() - 1));
        save();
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
                    .putInt("selected", selected)
                    .putBoolean("keepScreenOn", keepScreenOn)
                    .putBoolean("listenOnOpen", listenOnOpen)
                    .putBoolean("askedContacts", askedContacts)
                    .putString("claudeKey", claudeKey)
                    .apply();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }
}
