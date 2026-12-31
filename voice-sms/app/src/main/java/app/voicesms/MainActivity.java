package app.voicesms;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.telephony.SmsManager;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

public class MainActivity extends Activity {
    static final int COUNTDOWN_SECONDS = 3;
    private static final String CANCEL = "(?:취소|그만)(?:해|할래|해 ?줘|해 ?주세요)?[.!]?";
    private static final int VOICE_WAIT_MS = 3_000;
    private static final long UNLOCK_WAIT_MS = 60_000;
    private static final int MAX_CHOICES = 4;
    private static final long SEND_TIMEOUT_MS = 30_000;
    static final long CLAUDE_TIMEOUT_MS = 10_000;
    private static final int REQ_CONTACT = 1;
    private static final int REQ_PERMISSIONS = 2;
    private static final String ACTION_SENT = "app.voicesms.SENT";

    private static final int BG = 0xFF101418;
    private static final int CARD = 0xFF222B33;
    private static final int TEXT = 0xFFF2F5F7;
    private static final int MUTED = 0xFFA9B4BD;
    private static final int ACCENT = 0xFF7FD1AE;
    private static final int DANGER = 0xFFFFB4A9;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Store store;
    private TextToSpeech tts;
    private boolean ttsReady;
    private SpeechRecognizer recognizer;

    /** 취소하거나 새로 시작할 때마다 바뀐다. 이전 흐름에서 늦게 온 콜백은 이 값이 달라 무시된다. */
    private int flow;
    private boolean active;
    private boolean sending;
    /** 전송마다 다른 번호. 이전 문자의 늦은 결과를 이번 결과로 착각하지 않게 한다. */
    private int sendId;
    private int partsLeft;
    private boolean partFailed;
    private Store.Recipient target;
    private String message;
    /** 듣는 동안 들리는 말을 화면에 보여 줄지. 고를 이름이나 보낼 내용이 떠 있을 때는 덮지 않는다. */
    private boolean showPartial;
    private FutureTask<List<Store.Recipient>> contactsTask;
    private Runnable afterPermission;

    private LinearLayout people;
    private LinearLayout grid;
    private View panel;
    private TextView panelTo;
    private TextView panelText;
    private TextView panelState;
    private TextView panelHeard;
    private LinearLayout panelPeople;
    private View panelPicker;
    private TextView sendButton;
    private TextView cancelButton;
    /** 이름을 부르지 않았을 때 받는 사람. null이면 묻는다. */
    private Store.Recipient fallback;
    /** 음성 준비가 끝났다(실패도 포함). */
    private boolean ttsAnswered;
    /** 이때까지 화면이 열리면 듣기 시작한다. 0이면 듣지 않는다. */
    private long listenUntil;

    private final BroadcastReceiver sentReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (!sending || i.getIntExtra("send", 0) != sendId) return;
            if (getResultCode() != RESULT_OK) partFailed = true;
            if (--partsLeft == 0) {
                finishSend(!partFailed);
            }
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(this);
        buildUi();
        tts = new TextToSpeech(this, status -> {
            if (isDestroyed()) return;
            ttsAnswered = true;
            if (status != TextToSpeech.SUCCESS || tts == null) {
                warnNoVoice();
                return;
            }
            int r = tts.setLanguage(Locale.KOREAN);
            ttsReady = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
            if (!ttsReady) warnNoVoice();
        });
        IntentFilter f = new IntentFilter(ACTION_SENT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(sentReceiver, f, RECEIVER_NOT_EXPORTED);
        else registerReceiver(sentReceiver, f);
        if (state == null) handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleIntent(i);
    }

    private void warnNoVoice() {
        toast("한국어 음성이 없어서 소리로 읽어 줄 수 없어요. 폰 설정의 '글자 읽어주기(TTS)'에서 한국어를 설치해 주세요.");
    }

    private void handleIntent(Intent i) {
        // 최근 앱 목록에서 다시 연 것은 말하려고 부른 것이 아니다.
        if ((i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return;
        String a = i.getAction();
        boolean talkNow = i.getComponent() != null && i.getComponent().getClassName().endsWith(".TalkNow");
        boolean opened = store.listenOnOpen && (a == null || Intent.ACTION_MAIN.equals(a));
        if (talkNow || opened || Intent.ACTION_VOICE_COMMAND.equals(a) || Intent.ACTION_ASSIST.equals(a)) {
            listenUntil = SystemClock.elapsedRealtime() + UNLOCK_WAIT_MS;
        }
    }

    /** 잠긴 채로 불렀으면 잠금을 푼 뒤에 듣기 시작한다. 너무 늦게 풀면 듣지 않는다. */
    @Override
    protected void onResume() {
        super.onResume();
        if (listenUntil == 0 || getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
        boolean inTime = SystemClock.elapsedRealtime() < listenUntil;
        listenUntil = 0;
        if (inTime) main.post(this::startAsking);
    }

    @Override
    protected void onStop() {
        super.onStop();
        // 화면을 벗어나면 아직 보내지 않은 문자는 취소한다. 이미 전송 중이면 결과를 기다린다.
        if (!sending) cancelFlow();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        main.removeCallbacksAndMessages(null);
        flow++;
        stopListening();
        unregisterReceiver(sentReceiver);
        tts.shutdown();
        tts = null;
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (panel.getVisibility() == View.VISIBLE) {
            if (!sending) cancelFlow();
        } else {
            super.onBackPressed();
        }
    }

    // ---- 보내기 흐름 ----

    /** 문구 버튼: 읽어 주면서 3초를 센 뒤 보낸다. */
    void startPhrase(String phrase) {
        if (store.current() == null) {
            toast("먼저 받는 사람을 추가해 주세요");
            return;
        }
        if (active || !ready(() -> startPhrase(phrase), Manifest.permission.SEND_SMS)) return;
        int f = begin(store.current(), phrase);
        sendButton.setVisibility(View.VISIBLE);
        speak(target.name + "에게. " + phrase, null);
        countdown(f, COUNTDOWN_SECONDS);
    }

    private void countdown(int f, int left) {
        if (f != flow) return;
        if (left == 0) {
            send();
            return;
        }
        panelState.setText(left + "초 뒤 보냅니다");
        main.postDelayed(() -> countdown(f, left - 1), 1000);
    }

    /** 말하기 버튼: 듣고, 읽어 주고, "보내"라는 대답을 들어야 보낸다. */
    void startVoice() {
        if (active || !ready(this::startVoice,
                Manifest.permission.SEND_SMS, Manifest.permission.RECORD_AUDIO)) return;
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("이 폰에서 음성인식을 찾지 못했어요. 구글 앱이 켜져 있는지 확인해 주세요.");
            return;
        }
        loadContacts();
        int f = begin(store.current(), "");
        fallback = store.current();
        listenForMessage(f, null);
    }

    /** 앱이 먼저 "누구에게 보낼까요?"라고 묻는다. 고른 사람이 있어도 부르지 않으면 보내지 않는다. */
    void startAsking() {
        if (active || !ready(this::startAsking,
                Manifest.permission.SEND_SMS, Manifest.permission.RECORD_AUDIO)) return;
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("이 폰에서 음성인식을 찾지 못했어요. 구글 앱이 켜져 있는지 확인해 주세요.");
            return;
        }
        loadContacts();
        int f = begin(null, "");
        fallback = null;
        whenVoiceReady(f, VOICE_WAIT_MS, () -> askFirst(f, true));
    }

    /** 앱을 막 열었을 때는 읽어 주는 음성이 준비될 때까지 잠깐 기다린다. */
    private void whenVoiceReady(int f, int left, Runnable next) {
        if (f != flow) return;
        if (ttsAnswered || left <= 0) next.run();
        else main.postDelayed(() -> whenVoiceReady(f, left - 100, next), 100);
    }

    private void askFirst(int f, boolean mayAskAgain) {
        panelTo.setText("누구에게 보낼까요?");
        panelState.setText("");
        speak(mayAskAgain ? "누구에게 보낼까요?" : "못 들었어요. 누구에게 보낼까요?", () -> {
            if (f == flow) listenForMessage(f, mayAskAgain ? () -> askFirst(f, false) : null);
        });
    }

    /** onSilence가 있으면 아무 말도 못 들었을 때 그만두지 않고 이어 간다. */
    private void listenForMessage(int f, Runnable onSilence) {
        message = "";
        panelText.setText("");
        sendButton.setVisibility(View.GONE);
        panelHeard.setText("");
        showPicker(true);
        showPartial = true;
        listen(f, "듣고 있어요", said -> {
            if (said.isEmpty()) {
                if (onSilence != null) onSilence.run();
                else finishFlow("잘 못 들었어요. 보내지 않았어요");
                return;
            }
            if (said.get(0).trim().matches(CANCEL)
                    || fallback == null && said.get(0).trim().matches("아니(?:야|요)?|됐어요?")) {
                finishFlow("취소했어요");
                return;
            }
            List<String> heard = Addressee.inOrder(said, store.recipients, contacts());
            if (Addressee.forTalk(said.get(0), store.recipients, contacts())) {
                finishFlow("카톡은 보낼 수 없어요. 문자만 보내요");
                return;
            }
            if (Addressee.onlyOrder(heard)) {
                askWho(f, "", () -> askContent(f));
                return;
            }
            // "막내둥이"처럼 받는 사람만 말했거나 "받는 사람 바꿔 줘"라고 한 경우
            Addressee c = Addressee.change(heard, store.recipients, contacts());
            if (c != null && !c.to.isEmpty()) {
                choose(f, c.to, () -> askContent(f));
                return;
            }
            if (c != null && heard.get(0).trim().matches("(?:받는\\s?사람|수신자).*")) {
                askWho(f, missing(c.unknown), () -> askContent(f));
                return;
            }
            if (fallback == null && heard.get(0).trim().matches("\\S+(?:\\s(?:씨|님))?")) {
                // "누구에게 보낼까요?"에 "영희"처럼 이름의 일부만 답했거나, 이름을 잘못 들었다.
                List<Store.Recipient> to = Addressee.who(heard, store.recipients, contacts());
                if (!to.isEmpty()) {
                    choose(f, to, () -> askContent(f));
                    return;
                }
                if (Addressee.soundsLikeName(heard.get(0)) && !store.phrases.contains(heard.get(0).trim())) {
                    askWho(f, missing(heard.get(0).trim()), () -> askContent(f));
                    return;
                }
            }
            Addressee a = Addressee.find(heard, store.recipients, contacts());
            if (a.brokenNumber) {
                finishFlow("번호를 다 듣지 못했어요. 보내지 않았어요");
                return;
            }
            SpeechParser.Result r = SpeechParser.parse(
                    a.rest, a.to.isEmpty() ? store.names() : new ArrayList<>(), store.phrases);
            if (r != null) {
                arrange(f, a.withoutNumber, r, a.to, a.unknown);
            } else if (!a.to.isEmpty()) {
                // 받는 사람만 불렀다.
                choose(f, a.to, () -> askContent(f));
            } else {
                finishFlow("잘 못 들었어요. 보내지 않았어요");
            }
        });
    }

    private void askContent(int f) {
        askContent(f, true);
    }

    private void askContent(int f, boolean mayAskAgain) {
        List<Store.Recipient> to = Collections.singletonList(target);
        message = "";
        sendButton.setVisibility(View.GONE);
        panelText.setText("");
        showPicker(true);
        panelState.setText("뭐라고 보낼까요?");
        speak(Addressee.say(target) + "에게 " + "뭐라고 보낼까요?", () -> {
            if (f != flow) return;
            showPartial = true;
            listen(f, "듣고 있어요", heard -> {
                SpeechParser.Result r = SpeechParser.parse(heard, new ArrayList<>(), store.phrases);
                if (r == null && mayAskAgain) askContent(f, false);
                else if (r == null) finishFlow("잘 못 들었어요. 보내지 않았어요");
                else if (r.text.matches(CANCEL)) finishFlow("취소했어요");
                else arrange(f, heard, r, to, null);
            });
        });
    }

    /** 들은 말을 문자로 다듬고 받는 사람을 정한다. to가 비어 있으면 이름을 못 찾은 것이다. */
    private void arrange(int f, List<String> heard, SpeechParser.Result local, List<Store.Recipient> to, String unknown) {
        List<Store.Recipient> people = to.isEmpty() && local.recipient >= 0
                ? Collections.singletonList(store.recipients.get(local.recipient)) : to;
        // 등록한 문구로 맞춰졌으면 그대로 쓰는 편이 빠르고 정확하다.
        if (store.claudeKey.isEmpty() || store.phrases.contains(local.text)) {
            if (people.isEmpty() && unknown != null) askWho(f, missing(unknown), local.text);
            else deliver(f, people, local.text, "");
        } else {
            askClaude(f, heard, local, people, unknown);
        }
    }

    private void askClaude(int f, List<String> heard, SpeechParser.Result local,
                           List<Store.Recipient> people, String unknown) {
        panelText.setText(local.text);
        showPicker(false);
        panelState.setText("Claude가 정리하고 있어요");
        String key = store.claudeKey;
        List<String> names = store.names();
        List<String> phrases = new ArrayList<>(store.phrases);
        boolean[] answered = {false};
        String[] problem = {"Claude 응답이 늦어서"};
        Consumer<SpeechParser.Result> done = r -> {
            if (answered[0] || f != flow) return;
            answered[0] = true;
            if (r == null) {
                if (people.isEmpty() && unknown != null) askWho(f, missing(unknown), local.text);
                else deliver(f, people, local.text, problem[0] + " 들은 대로 읽을게요. ");
                return;
            }
            List<Store.Recipient> to = people;
            if (to.isEmpty() && r.recipient >= 0) {
                to = Collections.singletonList(store.recipients.get(r.recipient));
            } else if (to.isEmpty() && r.called != null) {
                to = Addressee.match(r.called, store.recipients, contacts());
                if (to.isEmpty()) {
                    if (r.text.isEmpty()) askWho(f, missing(r.called), () -> askContent(f));
                    else askWho(f, missing(r.called), r.text);
                    return;
                }
            }
            if (r.text.isEmpty()) finishFlow("무슨 말인지 몰라서 보내지 않았어요");
            else deliver(f, to, r.text, "");
        };
        main.postDelayed(() -> done.accept(null), CLAUDE_TIMEOUT_MS);
        new Thread(() -> {
            SpeechParser.Result r = null;
            String why = problem[0];
            try {
                r = ClaudeFormatter.format(key, heard, names, phrases);
            } catch (IOException | JSONException | RuntimeException e) {
                Log.e("VoiceSms", "claude failed", e);
                why = ClaudeFormatter.reason(e);
            }
            SpeechParser.Result result = r;
            String reason = why;
            main.post(() -> {
                problem[0] = reason;
                done.accept(result);
            });
        }).start();
    }

    private String missing(String name) {
        if (name == null) return "";
        boolean allowed = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
        return (allowed ? "" : "연락처 권한이 없어서 ") + name + ", 찾지 못했어요. ";
    }

    private void deliver(int f, List<Store.Recipient> to, String text, String notice) {
        if (to.isEmpty() && fallback == null) {
            askWho(f, notice, text);
            return;
        }
        choose(f, to.isEmpty() ? Collections.singletonList(fallback) : to, () -> propose(f, text, notice));
    }

    /** 한 명이면 바로, 여럿이면 물어서 target을 정한 뒤 이어 간다. */
    private void choose(int f, List<Store.Recipient> people, Runnable next) {
        if (people.size() > MAX_CHOICES) {
            finishFlow("비슷한 이름이 너무 많아요. 이름 전체를 불러 주세요. 보내지 않았어요");
        } else if (people.size() > 1) {
            askWhich(f, people, next, true);
        } else {
            target = people.get(0);
            panelTo.setText(target.name + "에게");
            markPicked();
            next.run();
        }
    }

    private void askWhich(int f, List<Store.Recipient> people, Runnable next, boolean mayAskAgain) {
        StringBuilder shown = new StringBuilder();
        StringBuilder said = new StringBuilder();
        for (int i = 0; i < people.size(); i++) {
            Store.Recipient p = people.get(i);
            boolean sameName = false;
            for (Store.Recipient q : people) sameName |= q != p && q.name.equals(p.name);
            String tail = sameName ? p.number.substring(Math.max(0, p.number.length() - 4)) : "";
            shown.append(i + 1).append("번 ").append(p.name).append(sameName ? " " + tail : "").append('\n');
            said.append(i + 1).append("번, ").append(p.name)
                    .append(sameName ? " 끝번호 " + Addressee.sayDigits(tail) : "").append(". ");
        }
        showPartial = false;
        showPicker(false);
        sendButton.setVisibility(View.GONE);
        panelTo.setText("누구에게 보낼까요?");
        panelText.setText(shown.toString().trim());
        panelState.setText("몇 번이에요?");
        speak(said + "몇 번이에요?", () -> {
            if (f != flow) return;
            listen(f, "번호를 말하세요", heard -> {
                int i = Addressee.choice(heard, people);
                if (i >= 0) choose(f, Collections.singletonList(people.get(i)), next);
                else if (SpeechParser.answer(heard) == SpeechParser.Answer.NO) finishFlow("취소했어요");
                else if (mayAskAgain) askWhich(f, people, next, false);
                else finishFlow("누구인지 못 들어서 보내지 않았어요");
            });
        });
    }

    /** 내용은 들었고 받는 사람만 모를 때 */
    private void askWho(int f, String notice, String text) {
        panelText.setText(text);
        askWho(f, notice + text + ". ", () -> propose(f, text, ""));
    }

    /** 받는 사람을 묻는다. notice는 먼저 읽어 줄 말이다. */
    private void askWho(int f, String notice, Runnable next) {
        askWho(f, notice, next, true);
    }

    private void askWho(int f, String notice, Runnable next, boolean mayAskAgain) {
        showPartial = false;
        showPicker(false);
        sendButton.setVisibility(View.GONE);
        panelTo.setText("누구에게 보낼까요?");
        panelState.setText("");
        speak(notice + "누구에게 보낼까요?", () -> {
            if (f != flow) return;
            listen(f, "이름이나 번호를 말하세요", heard -> {
                List<Store.Recipient> to = Addressee.who(heard, store.recipients, contacts());
                if (!to.isEmpty()) choose(f, to, next);
                else if (SpeechParser.answer(heard) == SpeechParser.Answer.NO) finishFlow("취소했어요");
                else if (mayAskAgain) askWho(f, heard.isEmpty() ? "못 들었어요. " : missing(heard.get(0)), next, false);
                else finishFlow("누구인지 못 들어서 보내지 않았어요");
            });
        });
    }

    /** 듣는 화면에서 받는 사람을 눌러 바꾼다. 이미 받아 적은 내용은 그대로 두고 다시 확인받는다. */
    private void pick(int index) {
        if (!active || sending) return;
        store.selected = index;
        store.save();
        refresh();
        int f = ++flow;
        stopListening();
        if (ttsReady) tts.stop();
        String text = message;
        choose(f, Collections.singletonList(store.current()), () -> {
            if (text.isEmpty()) askContent(f);
            else propose(f, text, "");
        });
    }

    private void markPicked() {
        for (int i = 0; i < panelPeople.getChildCount(); i++) {
            boolean on = target != null && store.recipients.get(i).number.equals(target.number);
            TextView b = (TextView) panelPeople.getChildAt(i);
            b.setSelected(on);
            b.setTextColor(on ? BG : TEXT);
            b.setBackground(background(on ? ACCENT : CARD));
        }
    }

    private void showPicker(boolean on) {
        panelPicker.setVisibility(on && !store.recipients.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void propose(int f, String text, String notice) {
        message = text;
        showPartial = false;
        panelText.setText(message);
        showPicker(true);
        sendButton.setVisibility(View.VISIBLE);
        confirm(f, notice + Addressee.say(target) + "에게. " + message + ". 보낼까요?", true);
    }

    /** 말하기를 시작할 때 따로 읽기 시작하므로 여기서는 거의 기다리지 않는다. */
    private List<Store.Recipient> contacts() {
        if (contactsTask == null) return new ArrayList<>();
        try {
            return contactsTask.get(3, TimeUnit.SECONDS);
        } catch (InterruptedException | ExecutionException | TimeoutException e) {
            Log.e("VoiceSms", "contacts failed", e);
            return new ArrayList<>();
        }
    }

    private void loadContacts() {
        contactsTask = null;
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return;
        contactsTask = new FutureTask<>(() -> Addressee.contacts(getContentResolver()));
        new Thread(contactsTask).start();
    }

    private void confirm(int f, String prompt, boolean mayAskAgain) {
        panelState.setText("보낼까요?");
        speak(prompt, () -> {
            if (f != flow || sending) return;
            listen(f, "\"보내\" 또는 \"취소\"라고 말하세요", heard -> {
                Addressee c = Addressee.change(heard, store.recipients, contacts());
                if (c != null) {
                    String text = message;
                    Runnable next = () -> propose(f, text, "");
                    if (c.to.isEmpty()) askWho(f, missing(c.unknown), next);
                    else choose(f, c.to, next);
                    return;
                }
                switch (SpeechParser.answer(heard)) {
                    case YES:
                        send();
                        break;
                    case NO:
                        finishFlow("취소했어요");
                        break;
                    case RETRY:
                        // 이름을 다시 부르지 않으면 지금 받는 사람에게 보낸다.
                        fallback = target;
                        panelState.setText("다시 말해 주세요");
                        speak("다시 말해 주세요", () -> {
                            if (f == flow) listenForMessage(f, null);
                        });
                        break;
                    default:
                        if (mayAskAgain) confirm(f, "보내, 또는 취소라고 말해 주세요", false);
                        else finishFlow("대답을 못 들어서 보내지 않았어요");
                }
            });
        });
    }

    private boolean busy() {
        return panel.getVisibility() == View.VISIBLE;
    }

    private int begin(Store.Recipient to, String text) {
        flow++;
        active = true;
        // 이전 결과를 읽는 중이면 멈춘다. 그 소리를 새 문자로 들으면 안 된다.
        if (ttsReady) tts.stop();
        target = to;
        message = text;
        panelTo.setText(to == null ? "누구에게 보낼까요?" : to.name + "에게");
        markPicked();
        panelText.setText(text);
        panelHeard.setText("");
        showPicker(true);
        cancelButton.setVisibility(View.VISIBLE);
        panel.setVisibility(View.VISIBLE);
        applyScreenOn();
        return flow;
    }

    private void send() {
        if (sending || !active || message.isEmpty()) return;
        int f = ++flow;
        sending = true;
        stopListening();
        if (ttsReady) tts.stop();
        showPicker(false);
        sendButton.setVisibility(View.GONE);
        cancelButton.setVisibility(View.GONE);
        panelState.setText("보내는 중");
        try {
            SmsManager sms = Build.VERSION.SDK_INT >= 31
                    ? getSystemService(SmsManager.class) : SmsManager.getDefault();
            ArrayList<String> parts = sms.divideMessage(message);
            partsLeft = parts.size();
            partFailed = false;
            sendId = new Random().nextInt(Integer.MAX_VALUE - 1000) + 1;
            ArrayList<PendingIntent> sent = new ArrayList<>();
            for (int i = 0; i < parts.size(); i++) {
                Intent done = new Intent(ACTION_SENT).setPackage(getPackageName()).putExtra("send", sendId);
                sent.add(PendingIntent.getBroadcast(this, sendId + i, done,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            }
            sms.sendMultipartTextMessage(target.number, null, parts, sent, null);
        } catch (RuntimeException e) {
            Log.e("VoiceSms", "send failed", e);
            finishSend(false);
            return;
        }
        // 결과가 안 오면 보냈는지 알 수 없다. 두 번 보내지 않도록 다시 시도하지 않는다.
        main.postDelayed(() -> {
            if (f == flow && sending) finishFlow("보냈는지 확인하지 못했어요. 문자 앱에서 확인해 주세요");
        }, SEND_TIMEOUT_MS);
    }

    private void finishSend(boolean ok) {
        String result = ok ? "에게 보냈어요" : "에게 보내지 못했어요";
        finishFlow(target.name + result, Addressee.say(target) + result);
    }

    private void finishFlow(String result) {
        finishFlow(result, result);
    }

    private void finishFlow(String result, String said) {
        int f = ++flow;
        active = false;
        sending = false;
        stopListening();
        showPicker(false);
        sendButton.setVisibility(View.GONE);
        cancelButton.setVisibility(View.GONE);
        panelState.setText(result);
        speak(said, null);
        main.postDelayed(() -> {
            if (f == flow) hidePanel();
        }, 2500);
    }

    private void cancelFlow() {
        flow++;
        active = false;
        stopListening();
        if (ttsReady) tts.stop();
        hidePanel();
    }

    private void hidePanel() {
        panel.setVisibility(View.GONE);
        applyScreenOn();
    }

    // ---- 말하기와 듣기 ----

    private void speak(String text, Runnable then) {
        int f = flow;
        if (!ttsReady) {
            if (then != null) main.postDelayed(then, 300);
            return;
        }
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) {}

            @Override public void onDone(String id) {
                if (then != null && id.equals("u" + f)) main.post(then);
            }

            @Override public void onError(String id) {
                onDone(id);
            }
        });
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "u" + f) != TextToSpeech.SUCCESS && then != null) {
            main.post(then);
        }
    }

    /** 결과는 빈 목록일 수 있다(못 들음). 마이크가 준비된 뒤에 prompt를 보여 준다. 먼저 보여 주면 첫말이 잘린다. */
    private void listen(int f, String prompt, Consumer<List<String>> onHeard) {
        stopListening();
        panelState.setText("잠시만요");
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener() {
            private boolean done;

            private void finish(List<String> heard) {
                if (done || f != flow) return;
                done = true;
                stopListening();
                if (!heard.isEmpty()) panelHeard.setText("들은 말: " + heard.get(0));
                onHeard.accept(heard);
            }

            @Override public void onResults(Bundle b) {
                List<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                finish(r == null ? new ArrayList<>() : r);
            }

            @Override public void onError(int error) {
                if (done || f != flow) return;
                if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    finish(new ArrayList<>());
                    return;
                }
                done = true;
                finishFlow(error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                        ? "인터넷이 불안정해서 보내지 않았어요"
                        : "음성인식 오류로 보내지 않았어요 (" + error + ")");
            }

            @Override public void onPartialResults(Bundle b) {
                List<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (!done && f == flow && showPartial && r != null && !r.isEmpty()) {
                    panelText.setText(r.get(0));
                }
            }

            @Override public void onReadyForSpeech(Bundle b) {
                if (done || f != flow) return;
                panelState.setText(prompt);
                panel.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }

            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float v) {}
            @Override public void onBufferReceived(byte[] b) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onEvent(int t, Bundle b) {}
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        if (Build.VERSION.SDK_INT >= 33) {
            // 등록한 이름과 문구를 알려 주면 그쪽으로 더 잘 알아듣는다(지원하는 인식기에서만).
            ArrayList<String> hints = new ArrayList<>(store.names());
            hints.addAll(store.phrases);
            hints.addAll(Arrays.asList("보내", "취소", "다시"));
            i.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, hints);
        }
        recognizer.startListening(i);
    }

    private void stopListening() {
        if (recognizer != null) {
            recognizer.destroy();
            recognizer = null;
        }
    }

    // ---- 준비: 받는 사람과 권한 ----

    private boolean ready(Runnable retry, String... permissions) {
        List<String> missing = new ArrayList<>();
        for (String p : permissions) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        }
        // 연락처는 이름으로 찾을 때만 쓴다. 허락하지 않아도 나머지는 된다.
        if (Arrays.asList(permissions).contains(Manifest.permission.RECORD_AUDIO) && !store.askedContacts) {
            store.askedContacts = true;
            store.save();
            if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.READ_CONTACTS);
            }
        }
        if (missing.isEmpty()) return true;
        afterPermission = retry;
        requestPermissions(missing.toArray(new String[0]), REQ_PERMISSIONS);
        return false;
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        Runnable next = afterPermission;
        afterPermission = null;
        if (req != REQ_PERMISSIONS || next == null) return;
        boolean ok = results.length > 0;
        for (int i = 0; i < results.length; i++) {
            ok &= results[i] == PackageManager.PERMISSION_GRANTED || perms[i].equals(Manifest.permission.READ_CONTACTS);
        }
        if (ok) {
            next.run();
        } else {
            new AlertDialog.Builder(this)
                    .setTitle("권한이 필요해요")
                    .setMessage("폰 설정 > 애플리케이션 > 말로 문자 > 권한에서 SMS와 마이크를 허용해 주세요.\n\n"
                            + "허용이 막혀 있으면 같은 화면 오른쪽 위 ⋮에서 '제한된 설정 허용'을 먼저 누르세요.")
                    .setPositiveButton("확인", null)
                    .show();
        }
    }

    private void pickContact() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_PICK, Phone.CONTENT_URI), REQ_CONTACT);
        } catch (ActivityNotFoundException e) {
            toast("연락처 앱을 찾지 못했어요");
        }
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req != REQ_CONTACT || result != RESULT_OK || data == null || data.getData() == null) return;
        try (Cursor c = getContentResolver().query(data.getData(),
                new String[] {Phone.DISPLAY_NAME, Phone.NUMBER}, null, null, null)) {
            if (c == null || !c.moveToFirst() || c.getString(1) == null) {
                toast("번호를 읽지 못했어요");
                return;
            }
            String number = c.getString(1);
            String name = c.getString(0) == null ? number : c.getString(0).trim();
            if (store.names().contains(name)) {
                toast("이름이 같은 사람이 이미 있어요");
                return;
            }
            store.recipients.add(new Store.Recipient(name, number));
            store.selected = store.recipients.size() - 1;
            store.save();
            refresh();
        }
    }

    // ---- 화면 ----

    private void buildUi() {
        LinearLayout root = column();
        root.setPadding(dp(16), dp(12), dp(16), dp(16));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(0, 0, 0, dp(10));
        TextView claude = button("", 16, CARD, ACCENT);
        claude.setMinHeight(dp(48));
        claude.setText(store.claudeKey.isEmpty() ? "Claude 꺼짐" : "Claude 켜짐");
        claude.setOnClickListener(v -> editClaudeKey(claude));
        top.addView(claude);
        CheckBox keep = new CheckBox(this);
        keep.setText("화면 켜 두기");
        keep.setTextColor(MUTED);
        keep.setTextSize(16);
        keep.setMinHeight(dp(48));
        keep.setChecked(store.keepScreenOn);
        keep.setOnCheckedChangeListener((v, on) -> {
            store.keepScreenOn = on;
            store.save();
            applyScreenOn();
        });
        top.addView(keep);
        root.addView(top);

        TextView who = label("받는 사람", 16, MUTED);
        who.setPadding(0, 0, 0, dp(6));
        root.addView(who);
        people = new LinearLayout(this);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(people);
        root.addView(hs);

        grid = column();
        ScrollView sv = new ScrollView(this);
        sv.addView(grid);
        LinearLayout.LayoutParams fill = new LinearLayout.LayoutParams(-1, 0, 1);
        fill.setMargins(0, dp(12), 0, dp(12));
        root.addView(sv, fill);

        CheckBox open = new CheckBox(this);
        open.setId(R.id.listen_on_open);
        open.setText("앱을 열면 먼저 물어보기");
        open.setTextColor(MUTED);
        open.setTextSize(16);
        open.setMinHeight(dp(48));
        open.setChecked(store.listenOnOpen);
        open.setOnCheckedChangeListener((v, on) -> {
            store.listenOnOpen = on;
            store.save();
        });
        root.addView(open);

        TextView mic = button("누르고 말하기", 26, ACCENT, BG);
        mic.setId(R.id.mic);
        mic.setOnClickListener(v -> startVoice());
        root.addView(mic, new LinearLayout.LayoutParams(-1, dp(104)));

        LinearLayout p = column();
        p.setBackgroundColor(BG);
        p.setPadding(dp(24), dp(24), dp(24), dp(24));
        p.setClickable(true);
        panelTo = label("", 24, ACCENT);
        panelText = label("", 38, TEXT);
        panelText.setMaxLines(6);
        panelText.setId(R.id.message);
        panelState = label("", 22, MUTED);
        panelState.setId(R.id.state);
        panelState.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        p.addView(panelTo);
        panelPeople = new LinearLayout(this);
        HorizontalScrollView picker = new HorizontalScrollView(this);
        picker.setHorizontalScrollBarEnabled(false);
        picker.addView(panelPeople);
        picker.setPadding(0, dp(12), 0, 0);
        picker.setId(R.id.picker);
        panelPicker = picker;
        p.addView(picker);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, 0, 1);
        tp.setMargins(0, dp(12), 0, dp(12));
        p.addView(panelText, tp);
        panelHeard = label("", 16, MUTED);
        panelHeard.setMaxLines(2);
        panelHeard.setPadding(0, 0, 0, dp(6));
        p.addView(panelHeard);
        p.addView(panelState);
        sendButton = button("지금 보내기", 24, ACCENT, BG);
        sendButton.setId(R.id.send);
        sendButton.setOnClickListener(v -> send());
        cancelButton = button("취소", 28, DANGER, BG);
        cancelButton.setId(R.id.cancel);
        cancelButton.setOnClickListener(v -> cancelFlow());
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(84));
        bp.topMargin = dp(16);
        p.addView(sendButton, bp);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, dp(120));
        cp.topMargin = dp(16);
        p.addView(cancelButton, cp);
        panel = p;
        panel.setVisibility(View.GONE);

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.addView(root);
        frame.addView(panel);
        frame.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets b = in.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(b.left, b.top, b.right, b.bottom);
            } else {
                v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                        in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            }
            return in;
        });
        setContentView(frame);
        applyScreenOn();
        refresh();
    }

    private void refresh() {
        people.removeAllViews();
        panelPeople.removeAllViews();
        for (int i = 0; i < store.recipients.size(); i++) {
            int index = i;
            boolean on = i == store.selected;
            String name = store.recipients.get(i).name;
            TextView chip = button(name, 20, on ? ACCENT : CARD, on ? BG : TEXT);
            chip.setSelected(on);
            chip.setOnClickListener(v -> {
                store.selected = index;
                store.save();
                refresh();
            });
            chip.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this)
                        .setMessage(name + "을(를) 목록에서 뺄까요? 연락처는 그대로 남아요.")
                        .setPositiveButton("빼기", (d, w) -> {
                            store.removeRecipient(index);
                            refresh();
                        })
                        .setNegativeButton("닫기", null)
                        .show();
                return true;
            });
            addChip(people, chip);
            TextView other = button(name, 20, on ? ACCENT : CARD, on ? BG : TEXT);
            other.setOnClickListener(v -> pick(index));
            addChip(panelPeople, other);
        }
        TextView add = button("+ 추가", 20, CARD, MUTED);
        add.setOnClickListener(v -> pickContact());
        addChip(people, add);

        grid.removeAllViews();
        LinearLayout row = null;
        for (int i = 0; i <= store.phrases.size(); i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                grid.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            TextView b;
            if (i < store.phrases.size()) {
                int index = i;
                String phrase = store.phrases.get(i);
                b = button(phrase, 21, CARD, TEXT);
                b.setOnClickListener(v -> startPhrase(phrase));
                b.setOnLongClickListener(v -> {
                    editPhrase(index);
                    return true;
                });
            } else {
                b = button("+ 문구", 21, CARD, MUTED);
                b.setOnClickListener(v -> editPhrase(-1));
            }
            b.setMinHeight(dp(92));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
            lp.setMargins(i % 2 == 0 ? 0 : dp(5), dp(5), i % 2 == 0 ? dp(5) : 0, dp(5));
            row.addView(b, lp);
        }
        if (store.phrases.size() % 2 == 0) row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
    }

    private void addChip(LinearLayout row, TextView chip) {
        chip.setMinWidth(dp(96));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(64));
        lp.rightMargin = dp(10);
        row.addView(chip, lp);
    }

    private void editPhrase(int index) {
        EditText input = new EditText(this);
        if (index >= 0) input.setText(store.phrases.get(index));
        input.setHint("예: 주차하고 연락할게");
        FrameLayout box = new FrameLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(input);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(index >= 0 ? "문구 고치기" : "문구 추가")
                .setView(box)
                .setPositiveButton("저장", (d, w) -> {
                    String t = input.getText().toString().trim();
                    if (t.isEmpty()) return;
                    if (index >= 0) store.phrases.set(index, t);
                    else store.phrases.add(t);
                    store.save();
                    refresh();
                })
                .setNegativeButton("닫기", null);
        if (index >= 0) {
            b.setNeutralButton("삭제", (d, w) -> {
                store.phrases.remove(index);
                store.save();
                refresh();
            });
        }
        b.show();
    }

    private void editClaudeKey(TextView label) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint(store.claudeKey.isEmpty() ? "안뇽 GPT에서 만든 API 키" : "저장된 키가 있어요");
        FrameLayout box = new FrameLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(input);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("Claude로 정리하기")
                .setMessage("안뇽 GPT의 API 키를 넣으면 말한 내용을 Claude가 문자로 다듬어요. "
                        + "말한 내용, 받는 사람 이름, 등록한 문구가 안뇽 GPT로 전송되고 크레딧이 쓰여요.")
                .setView(box)
                .setPositiveButton("저장", (d, w) -> {
                    String k = ClaudeFormatter.cleanKey(input.getText().toString());
                    if (!k.isEmpty()) saveClaudeKey(label, k);
                })
                .setNegativeButton("닫기", null);
        if (!store.claudeKey.isEmpty()) b.setNeutralButton("끄기", (d, w) -> saveClaudeKey(label, ""));
        b.show();
    }

    private void saveClaudeKey(TextView label, String key) {
        store.claudeKey = key;
        store.save();
        label.setText(key.isEmpty() ? "Claude 꺼짐" : "Claude 켜짐");
        if (key.isEmpty()) return;
        toast("Claude 연결을 확인하고 있어요");
        new Thread(() -> {
            String failure = null;
            try {
                ClaudeFormatter.format(key, Arrays.asList("지금 가고 있어"), new ArrayList<>(), new ArrayList<>());
            } catch (IOException | JSONException | RuntimeException e) {
                Log.e("VoiceSms", "claude check failed", e);
                failure = ClaudeFormatter.detail(e, key);
            }
            String problem = failure;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (problem == null) {
                    toast("Claude에 연결됐어요");
                    return;
                }
                String hint = key.length() < 12 ? key.length() + "자"
                        : key.substring(0, 4) + "…" + key.substring(key.length() - 4) + " (" + key.length() + "자)";
                new AlertDialog.Builder(this)
                        .setTitle("Claude를 쓸 수 없어요")
                        .setMessage(problem + "\n\n넣은 키: " + hint)
                        .setPositiveButton("확인", null)
                        .show();
            });
        }).start();
    }

    private void applyScreenOn() {
        if (store.keepScreenOn || busy()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView label(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private TextView button(String s, int sp, int bg, int fg) {
        TextView t = label(s, sp, fg);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        t.setClickable(true);
        t.setFocusable(true);
        t.setBackground(background(bg));
        return t;
    }

    private RippleDrawable background(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(18));
        return new RippleDrawable(ColorStateList.valueOf(Color.argb(70, 255, 255, 255)), shape, null);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
