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
import android.media.AudioManager;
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
import android.widget.EditText;
import android.widget.FrameLayout;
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

/**
 * "누구에게 보낼까요?" → "내용을 말해주세요" → 읽어 주고 3초 뒤 보낸다. 화면도 이 세 단계뿐이고, 말로도 손으로도 똑같이 할 수 있다.
 */
public class MainActivity extends Activity {
    private enum Step { IDLE, WHO, WHICH, WHAT, WORKING, READY, DONE }

    static final int COUNTDOWN_SECONDS = 3;
    private static final String CANCEL = "(?:취소|그만)(?:해|할래|해 ?줘|해 ?주세요)?[.!]?";
    /** 읽어 주는 음성이 이때까지 준비되지 않으면 소리 없이 듣기부터 시작한다. */
    private static final int VOICE_WAIT_MS = 4_000;
    private static final float VOICE_SPEED = 1.2f;
    private static final long MIC_WAIT_MS = 800;
    /** 들리는 말이 이만큼 바뀌지 않으면 말이 끝난 것으로 본다. 내용을 말할 때는 중간에 쉴 수 있어 더 기다린다. */
    private static final long PAUSE_MS = 900;
    private static final long CONTENT_PAUSE_MS = 1_300;
    /** 아는 이름이나 "취소"만 들리면 더 빨리 넘어간다. */
    private static final long SURE_MS = 500;
    private static final long RESULT_WAIT_MS = 1_500;
    /** 등록한 문구가 아니어도 이보다 짧으면 다듬을 것이 거의 없어 Claude를 기다리지 않는다. */
    private static final int SHORT_TEXT = 6;
    private static final long UNLOCK_WAIT_MS = 60_000;
    private static final int MAX_CHOICES = 4;
    private static final long SEND_TIMEOUT_MS = 30_000;
    static final long CLAUDE_TIMEOUT_MS = 5_000;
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
    /** 받아 적은 내용. 아직 없으면 비어 있다. */
    private String message = "";
    /** 듣는 동안 들리는 말을 화면에 보여 줄지. 고를 이름이나 보낼 내용이 떠 있을 때는 덮지 않는다. */
    private boolean showPartial;
    private FutureTask<List<Store.Recipient>> contactsTask;
    private Runnable afterPermission;


    private Step step = Step.IDLE;
    private TextView titleView;
    private TextView messageView;
    private LinearLayout body;
    private TextView heardView;
    private TextView stateView;
    private TextView sendButton;
    private TextView cancelButton;
    private TextView micButton;
    private TextView claudeButton;
    /** "몇 번이에요?"에서 고를 사람들 */
    private List<Store.Recipient> choices = Collections.emptyList();
    /** 새로 셀 때마다 바뀐다. */
    private int counting;
    private AudioManager audio;
    /** 음성 준비가 끝났다(실패도 포함). */
    private boolean ttsAnswered;
    /** 이때까지 화면이 열리면 묻기 시작한다. 0이면 묻지 않는다. */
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
        ClaudeFormatter.plain = store.claudePlain;
        buildUi();
        audio = getSystemService(AudioManager.class);
        // 듣는 중에 앱이 죽었으면 꺼 둔 소리가 남아 있다.
        unmute();
        tts = new TextToSpeech(this, status -> {
            if (isDestroyed()) return;
            ttsAnswered = true;
            if (status != TextToSpeech.SUCCESS || tts == null) {
                warnNoVoice();
                return;
            }
            int r = tts.setLanguage(Locale.KOREAN);
            tts.setSpeechRate(VOICE_SPEED);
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
        if (a == null || Arrays.asList(Intent.ACTION_MAIN, Intent.ACTION_VOICE_COMMAND, Intent.ACTION_ASSIST).contains(a)) {
            listenUntil = SystemClock.elapsedRealtime() + UNLOCK_WAIT_MS;
        }
    }

    /** 잠긴 채로 불렀으면 잠금을 푼 뒤에 묻는다. 너무 늦게 풀면 묻지 않는다. */
    @Override
    protected void onResume() {
        super.onResume();
        if (listenUntil == 0 || getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
        boolean inTime = SystemClock.elapsedRealtime() < listenUntil;
        listenUntil = 0;
        if (inTime) main.post(this::start);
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
        if (step == Step.IDLE) super.onBackPressed();
        else if (!sending) cancelFlow();
    }

    // ---- 보내기 흐름 ----

    /** 처음부터: 누구에게 보낼지 묻는다. */
    void start() {
        if (active || !canTalk(this::start)) return;
        int f = begin();
        whenVoiceReady(f, VOICE_WAIT_MS, () -> askWho(f, "", "", true));
    }

    private boolean canTalk(Runnable retry) {
        if (!ready(retry, Manifest.permission.SEND_SMS, Manifest.permission.RECORD_AUDIO)) return false;
        if (SpeechRecognizer.isRecognitionAvailable(this)) return true;
        toast("이 폰에서 음성인식을 찾지 못했어요. 구글 앱이 켜져 있는지 확인해 주세요.");
        return false;
    }

    private int begin() {
        active = true;
        target = null;
        message = "";
        heardView.setText("");
        loadContacts();
        if (!store.claudeKey.isEmpty()) ClaudeFormatter.warmUp(store.claudeKey);
        return interrupt();
    }

    /** 말하거나 듣던 것을 멈추고 새로 이어 간다. */
    private int interrupt() {
        flow++;
        stopListening();
        if (ttsReady) tts.stop();
        return flow;
    }

    /** 이름을 눌렀다. 이미 받아 적은 내용이 있으면 그대로 둔다. */
    private void tapPerson(Store.Recipient p) {
        if (sending) return;
        if (!active) {
            if (!canTalk(() -> tapPerson(p))) return;
            begin();
        }
        choose(interrupt(), Collections.singletonList(p), message, "");
    }

    private void tapPhrase(String phrase) {
        if (active && !sending) propose(interrupt(), phrase, "");
    }

    /** 앱을 막 열었을 때는 읽어 주는 음성이 준비될 때까지 잠깐 기다린다. */
    private void whenVoiceReady(int f, int left, Runnable next) {
        if (f != flow) return;
        if (ttsAnswered || left <= 0) next.run();
        else main.postDelayed(() -> whenVoiceReady(f, left - 100, next), 100);
    }

    /** 1단계. text는 이미 들은 내용이고, 없으면 "막내둥이한테 도착했다고"처럼 한 번에 말해도 된다. */
    private void askWho(int f, String notice, String text, boolean mayAskAgain) {
        message = text;
        showPartial = text.isEmpty();
        show(Step.WHO);
        stateView.setText("");
        speak(notice + (text.isEmpty() ? "" : text + ". ") + "누구에게 보낼까요?", () -> {
            if (f != flow) return;
            listen(f, "이름을 말해주세요", said -> {
                if (said.isEmpty()) {
                    askWhoAgain(f, "못 들었어요. ", text, mayAskAgain);
                } else if (said.get(0).trim().matches(CANCEL + "|아니(?:야|요)?|됐어요?")) {
                    finishFlow("취소했어요");
                } else if (text.isEmpty()) {
                    understand(f, said, mayAskAgain);
                } else {
                    List<Store.Recipient> to = Addressee.who(said, store.recipients, contacts());
                    if (!to.isEmpty()) choose(f, to, text, "");
                    else if (SpeechParser.answer(said) == SpeechParser.Answer.NO) finishFlow("취소했어요");
                    else askWhoAgain(f, missing(said.get(0)), text, mayAskAgain);
                }
            });
        });
    }

    private void askWhoAgain(int f, String notice, String text, boolean mayAskAgain) {
        if (mayAskAgain) askWho(f, notice, text, false);
        else finishFlow("누구인지 몰라서 보내지 않았어요");
    }

    /** 첫마디를 알아듣는다. 이름만, 이름과 내용, 내용만 말한 경우가 모두 있다. */
    private void understand(int f, List<String> said, boolean mayAskAgain) {
        List<String> heard = Addressee.inOrder(said, store.recipients, contacts());
        String first = heard.get(0).trim();
        if (Addressee.forTalk(said.get(0), store.recipients, contacts())) {
            finishFlow("카톡은 보낼 수 없어요. 문자만 보내요");
            return;
        }
        if (Addressee.onlyOrder(heard)) {
            askWhoAgain(f, "", "", mayAskAgain);
            return;
        }
        Addressee c = Addressee.change(heard, store.recipients, contacts());
        if (c != null && !c.to.isEmpty()) {
            choose(f, c.to, "", "");
            return;
        }
        if (c != null && first.matches("(?:받는\\s?사람|수신자|사람(?:을|를|좀)?\\s*(?:바꿔|바꾸|변경)).*")) {
            askWhoAgain(f, missing(c.unknown), "", mayAskAgain);
            return;
        }
        if (first.matches("\\S+(?:\\s(?:씨|님))?")) {
            // "영희"처럼 이름의 일부만 답했거나, 이름을 잘못 들었다.
            List<Store.Recipient> to = Addressee.who(heard, store.recipients, contacts());
            if (!to.isEmpty()) {
                choose(f, to, "", "");
                return;
            }
            if (Addressee.soundsLikeName(first) && !store.phrases.contains(first)) {
                askWhoAgain(f, missing(first), "", mayAskAgain);
                return;
            }
        }
        Addressee a = Addressee.find(heard, store.recipients, contacts());
        if (a.brokenNumber) {
            askWhoAgain(f, "번호를 다 못 들었어요. ", "", mayAskAgain);
            return;
        }
        SpeechParser.Result r = SpeechParser.parse(
                a.rest, a.to.isEmpty() ? store.names() : new ArrayList<>(), store.phrases);
        if (r != null) arrange(f, a.withoutNumber, r, a.to, a.unknown);
        else if (!a.to.isEmpty()) choose(f, a.to, "", "");
        else if (a.unknown != null) askWhoAgain(f, missing(a.unknown), "", mayAskAgain);
        else askWhoAgain(f, "못 들었어요. ", "", mayAskAgain);
    }

    /** 한 명이면 바로, 여럿이면 물어서 정한 뒤 다음 단계로 간다. */
    private void choose(int f, List<Store.Recipient> people, String text, String notice) {
        if (people.size() > MAX_CHOICES) {
            askWho(f, "비슷한 이름이 많아요. 이름 전체를 말해 주세요. ", text, false);
        } else if (people.size() > 1) {
            askWhich(f, people, text, true);
        } else {
            target = people.get(0);
            if (text.isEmpty()) askContent(f, "", true);
            else propose(f, text, notice);
        }
    }

    private void askWhich(int f, List<Store.Recipient> people, String text, boolean mayAskAgain) {
        message = text;
        choices = people;
        showPartial = false;
        show(Step.WHICH);
        stateView.setText("");
        StringBuilder said = new StringBuilder();
        for (int i = 0; i < people.size(); i++) {
            String tail = tail(people, i);
            said.append(i + 1).append("번, ").append(people.get(i).name)
                    .append(tail.isEmpty() ? "" : " 끝번호 " + Addressee.sayDigits(tail)).append(". ");
        }
        speak(said + "몇 번?", () -> {
            if (f != flow) return;
            listen(f, "번호를 말해주세요", heard -> {
                int i = Addressee.choice(heard, people);
                if (i >= 0) choose(f, Collections.singletonList(people.get(i)), text, "");
                else if (SpeechParser.answer(heard) == SpeechParser.Answer.NO) finishFlow("취소했어요");
                else if (mayAskAgain) askWhich(f, people, text, false);
                else finishFlow("누구인지 몰라서 보내지 않았어요");
            });
        });
    }

    /** 이름이 같은 사람이 있으면 끝번호 네 자리 */
    private static String tail(List<Store.Recipient> people, int i) {
        Store.Recipient p = people.get(i);
        for (Store.Recipient q : people) {
            if (q != p && q.name.equals(p.name)) return p.number.substring(Math.max(0, p.number.length() - 4));
        }
        return "";
    }

    /** 2단계 */
    private void askContent(int f, String notice, boolean mayAskAgain) {
        message = "";
        showPartial = true;
        show(Step.WHAT);
        stateView.setText("");
        speak(notice + "내용을 말해주세요", () -> {
            if (f != flow) return;
            listen(f, "내용을 말해주세요", said -> {
                List<String> heard = Addressee.inOrder(said, store.recipients, contacts());
                if (!said.isEmpty() && said.get(0).trim().matches(CANCEL)) {
                    finishFlow("취소했어요");
                    return;
                }
                if (!said.isEmpty() && Addressee.redirects(said.get(0), heard, target, store.recipients, contacts())) {
                    understand(f, said, true);
                    return;
                }
                SpeechParser.Result r = SpeechParser.parse(heard, new ArrayList<>(), store.phrases);
                if (r != null) arrange(f, heard, r, Collections.singletonList(target), null);
                else if (mayAskAgain) askContent(f, "못 들었어요. ", false);
                else finishFlow("못 들어서 보내지 않았어요");
            });
        });
    }

    /** 들은 말을 문자로 다듬고 받는 사람을 정한다. to가 비어 있으면 이름을 못 찾은 것이다. */
    private void arrange(int f, List<String> heard, SpeechParser.Result local, List<Store.Recipient> to, String unknown) {
        List<Store.Recipient> people = to.isEmpty() && local.recipient >= 0
                ? Collections.singletonList(store.recipients.get(local.recipient)) : to;
        // 등록한 문구로 맞춰졌으면 그대로 쓰는 편이 빠르고 정확하다.
        boolean plain = !people.isEmpty() && !local.text.endsWith("고")
                && SpeechParser.strip(local.text).length() <= SHORT_TEXT;
        if (!store.claudeKey.isEmpty() && !plain && !store.phrases.contains(local.text)) {
            askClaude(f, heard, local, people, unknown);
        } else if (people.isEmpty() && unknown != null) {
            askWho(f, missing(unknown), local.text, true);
        } else {
            deliver(f, people, local.text, "");
        }
    }

    private void askClaude(int f, List<String> heard, SpeechParser.Result local,
                           List<Store.Recipient> people, String unknown) {
        show(Step.WORKING);
        messageView.setText(local.text);
        stateView.setText("Claude가 정리하고 있어요");
        String key = store.claudeKey;
        List<String> names = store.names();
        List<String> phrases = new ArrayList<>(store.phrases);
        boolean[] answered = {false};
        String[] problem = {"Claude 응답이 늦어서"};
        Consumer<SpeechParser.Result> done = r -> {
            if (answered[0] || f != flow) return;
            answered[0] = true;
            if (r == null) {
                if (people.isEmpty() && unknown != null) askWho(f, missing(unknown), local.text, true);
                else deliver(f, people, local.text, problem[0] + " 들은 대로 읽을게요. ");
                return;
            }
            List<Store.Recipient> to = people;
            if (to.isEmpty() && r.recipient >= 0) {
                to = Collections.singletonList(store.recipients.get(r.recipient));
            } else if (to.isEmpty() && r.called != null) {
                to = Addressee.match(r.called, store.recipients, contacts());
                if (to.isEmpty()) {
                    askWho(f, missing(r.called), r.text, true);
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
                if (store.claudePlain != ClaudeFormatter.plain) {
                    store.claudePlain = ClaudeFormatter.plain;
                    store.save();
                }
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
        if (to.isEmpty()) askWho(f, notice, text, true);
        else choose(f, to, text, notice);
    }

    /** 3단계: 읽어 주고 3초 뒤 보낸다. 그 사이에 말하면 멈추고 그 말을 따른다. */
    private void propose(int f, String text, String notice) {
        message = text;
        showPartial = false;
        show(Step.READY);
        stateView.setText("");
        String read = notice + Addressee.say(target) + "에게. " + message + ". ";
        // 읽어 주지 못하면 확인할 수 없고, 말로 부른 번호는 틀리면 모르는 사람에게 간다. 이때는 대답을 듣고 보낸다.
        if (!ttsReady || Addressee.isNumber(target)) confirm(f, read + "보낼까요?", true);
        else speak(read + "보낼게요.", () -> {
            if (f == flow) countdown(f, true);
        });
    }

    private void countdown(int f, boolean mayListenAgain) {
        int c = ++counting;
        boolean[] started = {false};
        boolean[] speaking = {false};
        Runnable go = () -> {
            if (f != flow || c != counting || started[0]) return;
            started[0] = true;
            tick(f, c, COUNTDOWN_SECONDS, speaking);
        };
        stateView.setText(COUNTDOWN_SECONDS + "초 뒤에 보내요");
        main.postDelayed(go, MIC_WAIT_MS);
        listen(f, go, () -> speaking[0] = true, said -> {
            // 조용했으면 그대로 센다. 무슨 말인지 모르면 보내지 않고 묻는다.
            if (said.isEmpty() && !speaking[0]) return;
            counting++;
            if (!said.isEmpty()) obey(f, said, true);
            else if (mayListenAgain) countdown(f, false);
            else confirm(f, "보낼까요?", true);
        });
    }

    private void tick(int f, int c, int left, boolean[] speaking) {
        if (f != flow || c != counting) return;
        if (speaking[0]) {
            stateView.setText("듣고 있어요");
            return;
        }
        if (left == 0) {
            send();
            return;
        }
        stateView.setText(left + "초 뒤에 보내요");
        main.postDelayed(() -> tick(f, c, left - 1, speaking), 1000);
    }

    /** "보내"라는 대답을 들어야 보낸다. */
    private void confirm(int f, String prompt, boolean mayAskAgain) {
        sendButton.setVisibility(View.VISIBLE);
        stateView.setText("보낼까요?");
        speak(prompt, () -> {
            if (f == flow) listen(f, "\"보내\" 또는 \"취소\"라고 말하세요", said -> obey(f, said, mayAskAgain));
        });
    }

    /** 읽어 준 뒤에 들은 말을 따른다. */
    private void obey(int f, List<String> said, boolean mayAskAgain) {
        Addressee c = Addressee.change(said, store.recipients, contacts());
        if (c != null) {
            if (c.to.isEmpty()) askWho(f, missing(c.unknown), message, true);
            else choose(f, c.to, message, "");
            return;
        }
        switch (SpeechParser.answer(said)) {
            case YES:
                send();
                break;
            case NO:
                finishFlow("취소했어요");
                break;
            case RETRY:
                askContent(f, "", true);
                break;
            default:
                if (mayAskAgain) confirm(f, "보내, 또는 취소라고 말해 주세요", false);
                else finishFlow("대답을 못 들어서 보내지 않았어요");
        }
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

    /** 아직 읽는 중이면 기다리지 않는다. */
    private List<Store.Recipient> contactsNow() {
        return contactsTask != null && contactsTask.isDone() ? contacts() : new ArrayList<>();
    }

    private void loadContacts() {
        contactsTask = null;
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return;
        contactsTask = new FutureTask<>(() -> Addressee.contacts(getContentResolver()));
        new Thread(contactsTask).start();
    }

    private void send() {
        if (sending || !active || message.isEmpty()) return;
        int f = ++flow;
        sending = true;
        stopListening();
        if (ttsReady) tts.stop();
        show(Step.DONE);
        stateView.setText("보내는 중");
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
        active = false;
        sending = false;
        int f = interrupt();
        show(Step.DONE);
        stateView.setText(result);
        speak(said, null);
        main.postDelayed(() -> {
            if (f == flow) show(Step.IDLE);
        }, 2500);
    }

    private void cancelFlow() {
        active = false;
        interrupt();
        show(Step.IDLE);
    }

    // ---- 말하기와 듣기 ----

    private void speak(String text, Runnable then) {
        int f = flow;
        if (!ttsReady) {
            if (then != null) main.post(then);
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
        stateView.setText("잠시만요");
        listen(f, () -> stateView.setText(prompt), () -> {}, onHeard);
    }

    private void listen(int f, Runnable onReady, Runnable onSpeech, Consumer<List<String>> onHeard) {
        stopListening();
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener() {
            private boolean done;
            private String hearing = "";

            /** 인식기가 말이 끝났다고 판단하기를 기다리지 않고 앞당긴다. */
            private void settle(String text) {
                boolean sure = text.matches(CANCEL) || step == Step.WHO
                        && Addressee.known(text, store.recipients, contactsNow());
                main.postDelayed(() -> {
                    if (done || f != flow || !text.equals(hearing)) return;
                    if (sure) {
                        finish(Collections.singletonList(text));
                        return;
                    }
                    recognizer.stopListening();
                    main.postDelayed(() -> finish(Collections.singletonList(hearing)), RESULT_WAIT_MS);
                }, sure ? SURE_MS : step == Step.WHAT ? CONTENT_PAUSE_MS : PAUSE_MS);
            }

            private void finish(List<String> heard) {
                if (done || f != flow) return;
                done = true;
                stopListening();
                if (!heard.isEmpty()) heardView.setText("들은 말: " + heard.get(0));
                onHeard.accept(heard);
            }

            @Override public void onResults(Bundle b) {
                List<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                finish(r == null ? new ArrayList<>() : r);
            }

            @Override public void onError(int error) {
                if (done || f != flow) return;
                if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    // 일찍 끝내면 결과 대신 이 오류가 올 수 있다. 이미 들은 말이 있으면 그것을 쓴다.
                    finish(hearing.isEmpty() ? new ArrayList<>() : Collections.singletonList(hearing));
                    return;
                }
                done = true;
                finishFlow(error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                        ? "인터넷이 불안정해서 보내지 않았어요"
                        : "음성인식 오류로 보내지 않았어요 (" + error + ")");
            }

            @Override public void onPartialResults(Bundle b) {
                List<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (done || f != flow || r == null || r.isEmpty() || r.get(0).trim().isEmpty()) return;
                String text = r.get(0).trim();
                if (text.equals(hearing)) return;
                hearing = text;
                onSpeech.run();
                if (showPartial) messageView.setText(text);
                settle(text);
            }

            @Override public void onReadyForSpeech(Bundle b) {
                if (done || f != flow) return;
                onReady.run();
                titleView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }

            @Override public void onBeginningOfSpeech() {
                if (!done && f == flow) onSpeech.run();
            }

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
        mute();
        recognizer.startListening(i);
    }

    private void stopListening() {
        if (recognizer != null) {
            recognizer.destroy();
            recognizer = null;
        }
        unmute();
    }

    /**
     * 듣는 동안 인식기의 알림음을 끈다. 언제 말할지는 음성으로 알려 주므로 필요 없다.
     * 읽어 줄 수 없으면 알림음이 유일한 신호라 그대로 둔다.
     */
    private void mute() {
        if (!ttsReady || store.muted || audio.isStreamMute(AudioManager.STREAM_MUSIC)) return;
        store.setMuted(true);
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0);
    }

    /** 앱이 끈 소리만 다시 켠다. */
    private void unmute() {
        if (!store.muted) return;
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
        store.setMuted(false);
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
            store.save();
            show(Step.IDLE);
        }
    }

    // ---- 화면 ----

    private void buildUi() {
        LinearLayout root = column();
        root.setPadding(dp(20), dp(20), dp(20), dp(16));
        titleView = label("", 32, ACCENT);
        titleView.setId(R.id.title);
        root.addView(titleView);
        messageView = label("", 36, TEXT);
        messageView.setId(R.id.message);
        messageView.setMaxLines(6);
        messageView.setPadding(0, dp(12), 0, 0);
        root.addView(messageView);

        body = column();
        body.setId(R.id.body);
        ScrollView sv = new ScrollView(this);
        sv.addView(body);
        LinearLayout.LayoutParams fill = new LinearLayout.LayoutParams(-1, 0, 1);
        fill.setMargins(0, dp(16), 0, dp(12));
        root.addView(sv, fill);

        heardView = label("", 16, MUTED);
        heardView.setMaxLines(2);
        heardView.setPadding(0, 0, 0, dp(6));
        root.addView(heardView);
        stateView = label("", 24, TEXT);
        stateView.setId(R.id.state);
        stateView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        root.addView(stateView);

        sendButton = wide(root, "보내기", ACCENT);
        sendButton.setId(R.id.send);
        sendButton.setOnClickListener(v -> send());
        cancelButton = wide(root, "취소", DANGER);
        cancelButton.setId(R.id.cancel);
        cancelButton.setOnClickListener(v -> cancelFlow());
        micButton = wide(root, "말하기", ACCENT);
        micButton.setId(R.id.mic);
        micButton.setOnClickListener(v -> start());
        claudeButton = button("", 15, BG, MUTED);
        claudeButton.setMinHeight(dp(48));
        claudeButton.setOnClickListener(v -> editClaudeKey());
        root.addView(claudeButton);

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.addView(root);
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
        show(Step.IDLE);
    }

    private TextView wide(LinearLayout root, String text, int color) {
        TextView b = button(text, 28, color, BG);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(104));
        lp.topMargin = dp(12);
        root.addView(b, lp);
        return b;
    }

    private void show(Step s) {
        step = s;
        boolean idle = s == Step.IDLE;
        boolean named = s == Step.WHAT || s == Step.READY || (s == Step.WORKING || s == Step.DONE) && target != null;
        titleView.setText(idle || s == Step.WHO || s == Step.WHICH ? "누구에게 보낼까요?" : named ? target.name + "에게" : "");
        messageView.setText(idle ? "" : message);
        messageView.setVisibility(idle ? View.GONE : View.VISIBLE);
        if (idle) {
            stateView.setText("");
            heardView.setText("");
        }
        sendButton.setVisibility(View.GONE);
        cancelButton.setVisibility(idle || s == Step.DONE ? View.GONE : View.VISIBLE);
        micButton.setVisibility(idle ? View.VISIBLE : View.GONE);
        claudeButton.setVisibility(idle ? View.VISIBLE : View.GONE);
        claudeButton.setText(store.claudeKey.isEmpty() ? "Claude 꺼짐" : "Claude 켜짐");

        List<TextView> items = new ArrayList<>();
        if (idle || s == Step.WHO) {
            for (Store.Recipient p : store.recipients) {
                TextView b = item(p.name, TEXT, () -> tapPerson(p));
                if (idle) b.setOnLongClickListener(v -> removePerson(p));
                items.add(b);
            }
            if (idle) items.add(item("+ 추가", MUTED, this::pickContact));
        } else if (s == Step.WHICH) {
            for (int i = 0; i < choices.size(); i++) {
                Store.Recipient p = choices.get(i);
                items.add(item((i + 1) + "번 " + (p.name + " " + tail(choices, i)).trim(), TEXT, () -> tapPerson(p)));
            }
        } else if (s == Step.WHAT) {
            for (int i = 0; i < store.phrases.size(); i++) {
                int index = i;
                String phrase = store.phrases.get(i);
                TextView b = item(phrase, TEXT, () -> tapPhrase(phrase));
                b.setOnLongClickListener(v -> {
                    editPhrase(index);
                    return true;
                });
                items.add(b);
            }
            items.add(item("+ 문구", MUTED, () -> editPhrase(-1)));
        } else if (s == Step.READY) {
            items.add(item("사람 바꾸기", TEXT, () -> askWho(interrupt(), "", message, true)));
            items.add(item("내용 바꾸기", TEXT, () -> askContent(interrupt(), "", true)));
        }
        fill(items);
        if (idle) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private TextView item(String text, int color, Runnable onTap) {
        TextView b = button(text, 22, CARD, color);
        b.setMinHeight(dp(84));
        b.setOnClickListener(v -> onTap.run());
        return b;
    }

    /** 두 칸씩 늘어놓는다. */
    private void fill(List<TextView> items) {
        body.removeAllViews();
        for (int i = 0; i < items.size(); i += 2) {
            LinearLayout row = new LinearLayout(this);
            for (int j = i; j < i + 2; j++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
                lp.setMargins(j == i ? 0 : dp(5), dp(5), j == i ? dp(5) : 0, dp(5));
                row.addView(j < items.size() ? items.get(j) : new View(this), lp);
            }
            body.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private boolean removePerson(Store.Recipient p) {
        new AlertDialog.Builder(this)
                .setMessage(p.name + "을(를) 목록에서 뺄까요? 연락처는 그대로 남아요.")
                .setPositiveButton("빼기", (d, w) -> {
                    store.recipients.remove(p);
                    store.save();
                    show(step);
                })
                .setNegativeButton("닫기", null)
                .show();
        return true;
    }

    private void editPhrase(int index) {
        // 고치는 동안에는 듣지 않는다.
        cancelFlow();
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
                })
                .setNegativeButton("닫기", null);
        if (index >= 0) {
            b.setNeutralButton("삭제", (d, w) -> {
                store.phrases.remove(index);
                store.save();
            });
        }
        b.show();
    }

    private void editClaudeKey() {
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
                    if (!k.isEmpty()) saveClaudeKey(k);
                })
                .setNegativeButton("닫기", null);
        if (!store.claudeKey.isEmpty()) b.setNeutralButton("끄기", (d, w) -> saveClaudeKey(""));
        b.show();
    }

    private void saveClaudeKey(String key) {
        store.claudeKey = key;
        store.save();
        show(step);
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
