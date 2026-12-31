package app.voicesms;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.Looper;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;
import android.telephony.SmsManager;
import android.view.View;
import android.widget.TextView;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowSmsManager;
import org.robolectric.shadows.ShadowSpeechRecognizer;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 35, shadows = FlowTest.FakeSms.class, qualifiers = "ko-w400dp-h860dp-xhdpi")
public class FlowTest {
    /** 시험 환경에는 통신사 문자 서비스가 없어 나누기만 대신한다. */
    @Implements(SmsManager.class)
    public static class FakeSms extends ShadowSmsManager {
        @Implementation
        protected ArrayList<String> divideMessage(String text) {
            return new ArrayList<>(Arrays.asList(text));
        }
    }

    /** 이름과 번호는 모두 가짜다. */
    public static class FakeContacts extends android.content.ContentProvider {
        @Override public boolean onCreate() { return true; }
        @Override public android.database.Cursor query(android.net.Uri u, String[] p, String s, String[] a, String o) {
            android.database.MatrixCursor c = new android.database.MatrixCursor(p);
            c.addRow(new Object[] {"박영희", "010-0000-0011"});
            c.addRow(new Object[] {"이철호", "+82 10-0000-0012"});
            c.addRow(new Object[] {"최철호", "010-0000-0013"});
            c.addRow(new Object[] {"사무실", "032-000-0000"});
            return c;
        }
        @Override public String getType(android.net.Uri u) { return null; }
        @Override public android.net.Uri insert(android.net.Uri u, android.content.ContentValues v) { return null; }
        @Override public int delete(android.net.Uri u, String s, String[] a) { return 0; }
        @Override public int update(android.net.Uri u, android.content.ContentValues v, String s, String[] a) { return 0; }
    }

    private Application app;
    private ActivityController<MainActivity> controller;
    private MainActivity activity;

    @Before public void setUp() {
        app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.SEND_SMS, Manifest.permission.RECORD_AUDIO,
                Manifest.permission.READ_CONTACTS);
        Robolectric.buildContentProvider(FakeContacts.class).create("com.android.contacts");
        ComponentName svc = new ComponentName(app, "FakeRecognizer");
        shadowOf(app.getPackageManager()).addServiceIfNotPresent(svc);
        try {
            shadowOf(app.getPackageManager()).addIntentFilterForService(
                    svc, new IntentFilter(RecognitionService.SERVICE_INTERFACE));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        Store s = new Store(app);
        s.recipients.add(new Store.Recipient("엄마", "01000000001"));
        s.recipients.add(new Store.Recipient("김민수", "01000000002"));
        s.save();
        org.robolectric.shadows.ShadowTextToSpeech.addLanguageAvailability(java.util.Locale.KOREAN);
        controller = launch();
        activity = controller.get();
    }

    private ShadowSmsManager.TextMultipartParams sent() {
        ShadowSmsManager sms = Shadow.extract(activity.getSystemService(SmsManager.class));
        return sms.getLastSentMultipartTextMessageParams();
    }

    /** 묻지 않는 첫 화면으로 열고, 읽어 주는 음성이 준비된 것으로 한다. */
    private ActivityController<MainActivity> launch() {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class, new Intent("test")).setup();
        shadowOf(org.robolectric.shadows.ShadowTextToSpeech.getLastTextToSpeechInstance()).getOnInitListener()
                .onInit(android.speech.tts.TextToSpeech.SUCCESS);
        return c;
    }

    private void wait(int ms) {
        shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS);
    }

    private void hear(String... words) {
        wait(400);
        Bundle b = new Bundle();
        b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(Arrays.asList(words)));
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnResults(b);
        wait(0);
    }

    private void ready() {
        wait(5_000);
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnReadyForSpeech(new Bundle());
        wait(0);
    }

    /** 이미 떠 있는 앱을 다시 부를 때 폰이 하는 순서. */
    private void call(Intent i) {
        controller.pause().newIntent(i).resume();
    }

    /** 열린 것처럼 1단계 질문까지 진행한다. */
    private void start() {
        activity.start();
        wait(400);
    }

    private String text(int id) {
        TextView v = activity.findViewById(id);
        return v.isShown() ? v.getText().toString() : "";
    }

    private String title() {
        return text(R.id.title);
    }

    private String message() {
        return text(R.id.message);
    }

    private void tap(String label) {
        ArrayList<View> all = new ArrayList<>();
        activity.findViewById(R.id.body).findViewsWithText(all, label, View.FIND_VIEWS_WITH_TEXT);
        assertEquals(label, 1, all.size());
        all.get(0).performClick();
        wait(0);
    }

    private void speechBegins() {
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnReadyForSpeech(new Bundle());
        // 말하기 시작을 알리는 기능이 시험용 인식기에 없어 등록된 콜백을 직접 부른다.
        listener().onBeginningOfSpeech();
        wait(0);
    }

    private android.speech.RecognitionListener listener() {
        Object state = org.robolectric.util.ReflectionHelpers.callInstanceMethod(
                shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()), "getState");
        return org.robolectric.util.ReflectionHelpers.getField(state, "recognitionListener");
    }

    private void result(int code) throws Exception {
        sent().getSentIntents().get(0).send(code);
        wait(0);
    }

    private String state() {
        return ((TextView) activity.findViewById(R.id.state)).getText().toString();
    }

    private void shot(String name) throws Exception {
        View v = activity.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(b));
        File dir = new File("build/shots");
        dir.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(dir, name + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
    }

    @Test public void 이름과_내용을_말하면_읽어_주고_3초_뒤_한_번_보낸다() throws Exception {
        shot("main");
        call(new Intent(Intent.ACTION_MAIN));
        ready();
        assertEquals("누구에게 보낼까요?", title());
        assertEquals("이름을 말해주세요", state());
        shot("who");
        hear("김민수");
        assertEquals("김민수에게", title());
        ready();
        assertEquals("내용을 말해주세요", state());
        shot("what");
        hear("도착했어");
        assertEquals("도착했어", message());
        wait(400);
        speechReady();
        wait(1000);
        assertEquals("2초 뒤에 보내요", state());
        shot("ready");
        wait(1900);
        assertNull(sent());
        wait(200);
        assertEquals("01000000002", sent().getDestinationAddress());
        assertEquals(Arrays.asList("도착했어"), sent().getParts());
        assertEquals("보내는 중", state());
        Object once = sent();
        wait(10_000);
        assertSame(once, sent());
        result(Activity.RESULT_OK);
        assertEquals("김민수에게 보냈어요", state());
        shot("done");
        wait(5_000);
        assertEquals("누구에게 보낼까요?", title());
        assertTrue(activity.findViewById(R.id.mic).isShown());
    }

    private void speechReady() {
        listener().onReadyForSpeech(new Bundle());
        wait(0);
    }

    @Test public void 눌러서도_똑같이_보낸다() throws Exception {
        tap("엄마");
        assertEquals("엄마에게", title());
        tap("도착했어");
        wait(10_000);
        assertEquals("01000000001", sent().getDestinationAddress());
        assertEquals(Arrays.asList("도착했어"), sent().getParts());
        result(SmsManager.RESULT_ERROR_NO_SERVICE);
        assertEquals("엄마에게 보내지 못했어요", state());
    }

    @Test public void 세는_동안_말하면_멈추고_그_말을_따른다() {
        String[][] cases = {{"취소", "취소했어요", null}, {"보내지 마", "취소했어요", null}, {"보내", "보내는 중", "01000000001"}};
        for (String[] c : cases) {
            Object before = sent();
            tap("엄마");
            tap("도착했어");
            wait(1500);
            speechBegins();
            wait(20_000);
            assertSame("말하는 동안에는 보내지 않는다", before, sent());
            assertEquals("듣고 있어요", state());
            hear(c[0]);
            assertEquals(c[1], state());
            wait(3000);
            assertEquals(c[2], sent() == before ? null : sent().getDestinationAddress());
        }
    }

    @Test public void 세는_동안_잡음만_들리면_다시_세고_또_그러면_묻는다() {
        tap("엄마");
        tap("도착했어");
        for (int i = 0; i < 2; i++) {
            wait(500);
            speechBegins();
            wait(5_000);
            hear();
            assertNull(sent());
        }
        wait(20_000);
        assertNull(sent());
        assertTrue(activity.findViewById(R.id.send).isShown());
        hear("보내");
        assertNotNull(sent());
    }

    @Test public void 세는_동안_모르는_말이_들리면_보내지_않고_묻는다() {
        tap("엄마");
        tap("도착했어");
        hear("다음 신호에서 좌회전");
        wait(20_000);
        assertNull(sent());
        hear("음");
        assertEquals("대답을 못 들어서 보내지 않았어요", state());
        wait(20_000);
        assertNull(sent());
    }

    /** 인식기가 중간 결과로 들려준 말. */
    private void partly(String text) {
        Bundle b = new Bundle();
        b.putStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(Arrays.asList(text)));
        listener().onPartialResults(b);
        wait(0);
    }

    @Test public void 말이_끝나면_인식기를_기다리지_않고_넘어간다() {
        start();
        ready();
        partly("김민");
        wait(400);
        partly("김민수");
        wait(450);
        assertEquals("누구에게 보낼까요?", title());
        wait(100);
        assertEquals("김민수에게", title());
        ready();
        partly("길이");
        wait(1200);
        partly("길이 막혀서 늦어");
        wait(1200);
        assertEquals("쉬었다 이어 말해도 끊지 않는다", "내용을 말해주세요", state());
        wait(1700);
        assertEquals("길이 막혀서 늦어", message());
        assertNull(sent());
        wait(6000);
        assertEquals(Arrays.asList("길이 막혀서 늦어"), sent().getParts());
    }

    @Test public void 일찍_끝낸_인식기가_못_들었다고_해도_들은_말을_쓴다() {
        tap("엄마");
        ready();
        partly("길이 막혀서 늦어");
        wait(1350);
        listener().onError(android.speech.SpeechRecognizer.ERROR_NO_MATCH);
        wait(0);
        assertEquals("길이 막혀서 늦어", message());
        assertNull(sent());
    }

    @Test public void 알림음_대신_음성으로_안내한다() {
        android.media.AudioManager audio = app.getSystemService(android.media.AudioManager.class);
        int music = android.media.AudioManager.STREAM_MUSIC;
        activity.start();
        assertFalse("말할 때는 소리가 나야 한다", audio.isStreamMute(music));
        wait(400);
        assertTrue("들을 때는 알림음을 끈다", audio.isStreamMute(music));
        hear("김민수");
        wait(400);
        hear("도착했어");
        assertEquals(Arrays.asList("누구에게 보낼까요?", "내용을 말해주세요", "김민수에게. 도착했어. 보낼게요."),
                shadowOf(org.robolectric.shadows.ShadowTextToSpeech.getLastTextToSpeechInstance()).getSpokenTextList());
        wait(400);
        assertTrue(audio.isStreamMute(music));
        controller.pause().stop();
        assertFalse("화면을 벗어나면 다시 켠다", audio.isStreamMute(music));
        controller.start().resume();
        audio.adjustStreamVolume(music, android.media.AudioManager.ADJUST_MUTE, 0);
        start();
        activity.findViewById(R.id.cancel).performClick();
        assertTrue("사용자가 끈 소리는 켜지 않는다", audio.isStreamMute(music));
    }

    @Test public void 듣다가_앱이_죽어도_다음에_소리를_되살린다() {
        android.media.AudioManager audio = app.getSystemService(android.media.AudioManager.class);
        audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_MUTE, 0);
        new Store(app).setMuted(true);
        launch();
        assertFalse(audio.isStreamMute(android.media.AudioManager.STREAM_MUSIC));
        assertFalse(new Store(app).muted);
    }

    @Test public void 이름_뒤에_내용을_이어_말하면_끊지_않는다() {
        start();
        ready();
        partly("김민수");
        wait(300);
        partly("김민수한테 도착했다고");
        wait(800);
        assertEquals("누구에게 보낼까요?", title());
        hear("김민수한테 도착했다고 보내 줘");
        assertEquals("김민수에게", title());
        assertEquals("도착했어", message());
    }

    @Test public void 짧은_말은_클로드를_기다리지_않는다() throws Exception {
        claude(200, "{\"recipient\":\"\",\"text\":\"x\"}");
        tap("엄마");
        hear("조금 늦어");
        assertEquals("조금 늦어", message());
        assertEquals(0, server.getRequestCount());
    }

    @Test public void 취소하거나_화면을_벗어나면_보내지_않는다() {
        tap("엄마");
        tap("도착했어");
        wait(2000);
        activity.findViewById(R.id.cancel).performClick();
        wait(20_000);
        assertNull(sent());
        tap("엄마");
        tap("도착했어");
        controller.pause().stop();
        wait(20_000);
        assertNull(sent());
    }

    @Test public void 읽어_줄_수_없으면_대답을_들어야_보낸다() {
        org.robolectric.shadows.ShadowTextToSpeech.reset();
        controller.pause().stop().destroy();
        controller = launch();
        activity = controller.get();
        start();
        hear("김민수한테 도착했어");
        wait(60_000);
        assertNull(sent());
        hear("보내");
        assertEquals("01000000002", sent().getDestinationAddress());
    }

    @Test public void 확인_화면에서_사람이나_내용을_눌러_바꾼다() {
        tap("엄마");
        hear("이따 갈게");
        tap("사람 바꾸기");
        wait(20_000);
        assertEquals("누구에게 보낼까요?", title());
        assertEquals("이따 갈게", message());
        tap("김민수");
        assertEquals("김민수에게", title());
        assertEquals("이따 갈게", message());
        tap("내용 바꾸기");
        wait(20_000);
        assertEquals("", message());
        assertNull(sent());
        hear("조금 늦어요 미안해요");
        wait(10_000);
        assertEquals("01000000002", sent().getDestinationAddress());
        assertEquals("조금 늦어요 미안해요", sent().getParts().get(0));
    }

    private MockWebServer server;

    private void claude(int status, String text) throws Exception {
        JSONObject body = new JSONObject().put("stop_reason", "end_turn").put("content", new JSONArray()
                .put(new JSONObject().put("type", "thinking").put("thinking", ""))
                .put(new JSONObject().put("type", "text").put("text", text)));
        server = new MockWebServer();
        server.enqueue(new MockResponse().setResponseCode(status).setBody(body.toString()));
        server.start();
        ClaudeFormatter.testEndpoint = server.url("/").toString();
        Store s = new Store(app);
        s.claudeKey = "test-key";
        s.save();
        controller = launch();
        activity = controller.get();
    }

    private void awaitProposal() throws Exception {
        for (int i = 0; i < 100 && state().startsWith("Claude"); i++) {
            Thread.sleep(50);
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    @Test public void 클로드가_정리한_내용을_확인하고_보낸다() throws Exception {
        claude(200, "{\"recipient\":\"김민수\",\"text\":\"길이 막혀서 조금 늦을 것 같아.\"}");
        start();
        hear("민수 한태 길이 마켜서 쫌 늦는 다고 해줘");
        awaitProposal();
        RecordedRequest r = server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS);
        String requested = r.getBody().readUtf8();
        assertEquals("test-key", r.getHeader("x-api-key"));
        assertTrue(requested.contains("claude-haiku-5-5"));
        assertFalse("전화번호는 보내지 않는다", requested.contains("0100000000"));
        assertNull(sent());
        hear("보내");
        assertEquals("01000000002", sent().getDestinationAddress());
        assertEquals(Arrays.asList("길이 막혀서 조금 늦을 것 같아."), sent().getParts());
    }

    @Test public void 클로드가_안_되면_들은_대로_확인한다() throws Exception {
        claude(401, "{}");
        tap("엄마");
        hear("길이 막혀서 좀 늦어");
        awaitProposal();
        assertNull(sent());
        hear("보내");
        assertEquals("01000000001", sent().getDestinationAddress());
        assertEquals(Arrays.asList("길이 막혀서 좀 늦어"), sent().getParts());
    }

    @Test public void 출력_형식을_거절하면_형식_없이_다시_묻는다() throws Exception {
        claude(400, "{}");
        server.enqueue(new MockResponse().setBody(new JSONObject().put("stop_reason", "end_turn")
                .put("content", new JSONArray().put(new JSONObject().put("type", "text")
                        .put("text", "```json\n{\"recipient\":\"\",\"text\":\"조금 늦어.\"}\n```"))).toString()));
        tap("엄마");
        hear("길이 마켜서 쫌 늦어");
        awaitProposal();
        assertTrue(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS).getBody().readUtf8().contains("json_schema"));
        assertFalse(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS).getBody().readUtf8().contains("json_schema"));
        hear("보내");
        assertEquals(Arrays.asList("조금 늦어."), sent().getParts());
    }

    @Test public void 키_오류의_원인을_구분한다() {
        assertEquals("abc-123", ClaudeFormatter.cleanKey(" Bearer abc-\n1\u200b23\u00a0\""));
        assertTrue(ClaudeFormatter.detail(new ClaudeFormatter.HttpException(401,
                "{\"detail\":{\"data\":{\"reason\":\"expired\"}}}"), "k").startsWith("만료된"));
        assertTrue(ClaudeFormatter.detail(new ClaudeFormatter.HttpException(401,
                "{\"detail\":\"Invalid API key\"}"), "k").startsWith("서버에 없는"));
        assertTrue(ClaudeFormatter.detail(new ClaudeFormatter.HttpException(403,
                "{\"detail\":{\"code\":8016}}"), "k").startsWith("이 네트워크"));
    }

    /** 시험용 키는 공식 CLI의 규칙으로 만든 가짜다. */
    @Test public void 키를_발급한_서버로_보낸다() {
        String aws = "baze_0123456789abcdefABCDEF01234567893Taxzr";
        String ncp = "baze_0123456789abcdefABCDEF01234567892gQ1NV";
        String opm = "baze_0123456789abcdefABCDEF01234567890bxiPD";
        assertEquals("https://factchat-cloud.mindlogic.ai", ClaudeFormatter.server(aws));
        assertEquals("https://api.baze.co", ClaudeFormatter.server(ncp));
        assertEquals("https://api.baze.co", ClaudeFormatter.server("0123456789abcdefABCDEF0123456789"));
        ClaudeFormatter.HttpException e = new ClaudeFormatter.HttpException(401, "Invalid API key");
        assertTrue(ClaudeFormatter.detail(e, ncp).startsWith("키는 온전한데"));
        assertTrue(ClaudeFormatter.detail(e, opm).startsWith("별도로 설치된"));
        assertTrue(ClaudeFormatter.detail(e, ncp.substring(0, 42)).startsWith("키가 잘못 복사"));
    }

    @Test public void 목록에_없는_사람이면_내용을_두고_누구인지_묻는다() throws Exception {
        claude(200, "{\"recipient\":\"철수\",\"text\":\"도착했어.\"}");
        start();
        hear("철수한테 나 방금 도착했다고 해 줘");
        awaitProposal();
        assertEquals("누구에게 보낼까요?", title());
        assertNull(sent());
        hear("김민수");
        hear("보내");
        assertEquals("01000000002", sent().getDestinationAddress());
        assertEquals("도착했어.", sent().getParts().get(0));
    }

    @Test public void 클로드가_이름을_비우면_폰이_찾은_사람에게_보낸다() throws Exception {
        claude(200, "{\"recipient\":\"\",\"text\":\"길이 막혀서 늦어.\"}");
        start();
        hear("김민수한테 길이 막혀서 늦어");
        awaitProposal();
        hear("보내");
        assertEquals("01000000002", sent().getDestinationAddress());
    }

    @Test public void 이전_문자의_늦은_결과는_새_문자에_쓰지_않는다() throws Exception {
        tap("엄마");
        tap("도착했어");
        wait(6000);
        android.app.PendingIntent old = sent().getSentIntents().get(0);
        wait(40_000);
        tap("엄마");
        tap("어디야?");
        wait(6000);
        assertEquals("보내는 중", state());
        old.send(Activity.RESULT_OK);
        wait(0);
        assertEquals("보내는 중", state());
        result(SmsManager.RESULT_ERROR_NO_SERVICE);
        assertEquals("엄마에게 보내지 못했어요", state());
    }

    @Test public void 대답이_없으면_한_번만_더_묻고_끝낸다() {
        start();
        hear();
        assertEquals("누구에게 보낼까요?", title());
        hear();
        assertEquals("누구인지 몰라서 보내지 않았어요", state());
        // 결과를 알려 주는 중에도 새로 시작할 수 있다.
        call(new Intent(Intent.ACTION_MAIN));
        ready();
        assertEquals("이름을 말해주세요", state());
        hear("엄마");
        hear();
        hear();
        assertEquals("못 들어서 보내지 않았어요", state());
        assertNull(sent());
    }

    @Test public void 이상한_답은_인터넷_문제로_안내하지_않는다() throws Exception {
        claude(200, "죄송하지만 할 수 없어요");
        try {
            ClaudeFormatter.format("k", Arrays.asList("a"), new ArrayList<>(), new ArrayList<>());
            fail();
        } catch (java.io.IOException e) {
            assertTrue(ClaudeFormatter.detail(e, "k").startsWith("연결은 됐지만"));
            assertEquals("Claude의 답을 읽지 못해서", ClaudeFormatter.reason(e));
        }
    }

    @Test public void 등록한_문구는_클로드에_묻지_않는다() throws Exception {
        claude(200, "{\"recipient\":\"\",\"text\":\"x\"}");
        tap("엄마");
        hear("도착해써");
        hear("보내");
        assertEquals(0, server.getRequestCount());
        assertEquals(Arrays.asList("도착했어"), sent().getParts());
    }

    @Test public void 카톡으로_보내_달라면_문자로_보내지_않는다() {
        java.util.List<Store.Recipient> people = Arrays.asList(new Store.Recipient("막내둥이", "01000000004"));
        java.util.List<Store.Recipient> none = new ArrayList<>();
        for (String h : new String[] {"막내둥이 카톡 보내줘", "막내둥이에게 카톡보내기", "막내둥이 카톡", "카톡 보내줘", "카톡보내기",
                "막내둥이한테 도착했다고 카톡 보내 줘", "막내둥이 카톡 하나 보내 줘", "카톡으로 막내둥이한테 도착했다고 보내 줘", "막내둥이에게 카톡으로 이따 갈게"}) {
            assertTrue(h, Addressee.forTalk(h, people, none));
        }
        for (String h : new String[] {"막내둥이한테 카톡 봤어?", "막내둥이한테 카톡 확인하라고 문자 보내 줘", "막내둥이한테 도착하면 카톡 보내 줘",
                "막내둥이한테 카톡으로 보냈어", "카톡 왔어", "이따 카톡"}) {
            assertFalse(h, Addressee.forTalk(h, people, none));
        }
        start();
        hear("김민수 카톡 보내 줘");
        assertEquals("카톡은 보낼 수 없어요. 문자만 보내요", state());
        assertNull(sent());
    }

    @Test public void 연락처의_이름만_불러도_보낸다() {
        start();
        hear("박영희한테 도착했다고 보내 줘");
        assertNull(sent());
        hear("보내");
        assertEquals("01000000011", sent().getDestinationAddress());
        assertEquals(Arrays.asList("도착했어"), sent().getParts());
    }

    @Test public void 같은_이름이_여럿이면_묻는다() throws Exception {
        start();
        hear("철호한테 도착했어");
        assertNull(sent());
        shot("which");
        hear("2번");
        hear("응 보내");
        assertEquals("01000000013", sent().getDestinationAddress());
    }

    @Test public void 이름만_부르면_내용을_묻는다() {
        start();
        hear("박영희한테 문자 보내 줘");
        hear("우유 사 갈까");
        hear("보내");
        assertEquals("01000000011", sent().getDestinationAddress());
        assertEquals(Arrays.asList("우유 사 갈까"), sent().getParts());
    }

    @Test public void 번호를_부르면_그_번호로_보내고_번호는_클로드에_주지_않는다() throws Exception {
        claude(200, "{\"recipient\":\"\",\"text\":\"길이 막혀서 늦어.\"}");
        start();
        hear("010-9999-0021로 길이 막혀서 늦는다고 해 줘", "공일공 구구구구 공공이일로 길이 막혀서 늦는다고 해 줘");
        awaitProposal();
        String requested = server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS).getBody().readUtf8();
        assertFalse(requested, requested.contains("9999") || requested.contains("구구"));
        wait(60_000);
        assertNull("번호는 대답을 들어야 보낸다", sent());
        hear("보내");
        assertEquals("01099990021", sent().getDestinationAddress());
        sent().getSentIntents().get(0).send(Activity.RESULT_OK);
        wait(0);
        assertEquals("010-9999-0021에게 보냈어요", state());
    }

    @Test public void 번호를_덜_부르거나_이름을_못_찾으면_보내지_않는다() {
        start();
        hear("010 9999 002로 도착했어");
        assertEquals("누구에게 보낼까요?", title());
        hear("010 9999 002");
        assertEquals("누구인지 몰라서 보내지 않았어요", state());
        start();
        hear("홍길동한테 도착했다고 보내 줘");
        assertEquals("누구에게 보낼까요?", title());
        hear("홍길동");
        hear("홍길동이라고");
        assertEquals("누구인지 몰라서 보내지 않았어요", state());
        wait(20_000);
        assertNull(sent());
    }

    @Test public void 등록한_사람이_없어도_부르면_보낸다() {
        Store s = new Store(app);
        s.recipients.clear();
        s.save();
        controller = launch();
        activity = controller.get();
        start();
        hear("박영희한테 도착했어");
        hear("보내");
        assertEquals("01000000011", sent().getDestinationAddress());
    }

    @Test public void 말에서_번호를_찾는다() {
        java.util.List<Store.Recipient> none = new ArrayList<>();
        String[][] cases = {
                {"공일공 일이삼사 오육칠팔로 이따 갈게", "01012345678", "이따 갈게"},
                {"공일공에 일이삼사에 오륙칠팔번으로 도착했어", "01012345678", "도착했어"},
                {"01012345678 도착했어", "01012345678", "도착했어"},
                {"도착했다고 010-1234-5678로 보내 줘", "01012345678", "도착했다고 보내 줘"},
                {"010 1234 5678", "01012345678", ""}};
        for (String[] c : cases) {
            Addressee a = Addressee.find(Arrays.asList(c[0]), none, none);
            assertEquals(c[0], 1, a.to.size());
            assertEquals(c[1], a.to.get(0).number);
            assertEquals(c[2], a.rest.get(0));
        }
        assertTrue(Addressee.find(Arrays.asList("내 번호 010-1234-5678이야"), none, none).to.isEmpty());
        assertEquals("공일공, 일이삼사, 오육칠팔", Addressee.say(new Store.Recipient("010-1234-5678", "01012345678")));
    }

    @Test public void 어떻게_열어도_먼저_묻는다() {
        Intent[] opens = {new Intent(), new Intent(Intent.ACTION_MAIN), new Intent(Intent.ACTION_ASSIST), new Intent(Intent.ACTION_VOICE_COMMAND),
                new Intent(Intent.ACTION_MAIN).setClassName(app, "app.voicesms.TalkNow")};
        for (Intent i : opens) {
            call(i);
            ready();
            assertEquals("이름을 말해주세요", state());
            wait(60_000);
            assertNull(sent());
            activity.findViewById(R.id.cancel).performClick();
        }
        call(new Intent(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY));
        wait(5_000);
        assertEquals("", state());
    }

    private static String stateOf(MainActivity a) {
        return a.findViewById(R.id.state).isShown() ? ((TextView) a.findViewById(R.id.state)).getText().toString() : "";
    }

    @Test public void 잠긴_채로_부르면_잠금을_푼_뒤에_듣는다() {
        org.robolectric.shadows.ShadowKeyguardManager lock =
                shadowOf(app.getSystemService(android.app.KeyguardManager.class));
        Intent open = new Intent(Intent.ACTION_MAIN).setClassName(app, "app.voicesms.MainActivity");
        for (long late : new long[] {5_000, 120_000}) {
            lock.setKeyguardLocked(true);
            org.robolectric.android.controller.ActivityController<MainActivity> c =
                    Robolectric.buildActivity(MainActivity.class, open).setup();
            wait(100);
            assertEquals("", stateOf(c.get()));
            c.pause().stop();
            wait((int) late);
            lock.setKeyguardLocked(false);
            c.start().resume();
            wait(100);
            if (late < 60_000) ready();
            assertEquals(late < 60_000 ? "이름을 말해주세요" : "", stateOf(c.get()));
        }
    }

    @Test public void 승인과_거절은_받는_사람으로_듣지_않는다() {
        ArrayList<Store.Recipient> people = new ArrayList<>(new Store(app).recipients);
        people.add(new Store.Recipient("콩콩이", "01000000003"));
        for (String h : new String[] {"보내", "지금 바로 보내", "응 보내 줘", "취소", "보내지 마", "엄마한테 보내지 마", "다시",
                "보내지 말고 기다려", "아니"}) {
            assertNull(h, Addressee.change(Arrays.asList(h, "내일 봐"), people, new ArrayList<>()));
        }
    }

    @Test public void 별명은_조금_틀리게_들려도_찾는다() {
        ArrayList<Store.Recipient> people = new ArrayList<>();
        people.add(new Store.Recipient("콩콩이", "01000000003"));
        people.add(new Store.Recipient("막내둥이", "01000000004"));
        people.add(new Store.Recipient("김민수", "01000000002"));
        ArrayList<Store.Recipient> none = new ArrayList<>();
        String[][] cases = {
                {"공공이한테 도착했다고 보내 줘", "콩콩이"}, {"통통이한테 도착했다고 보내 줘", "콩콩이"},
                {"망내둥이한테 도착했다고 보내 줘", "막내둥이"}, {"막내동이 도착했다고 보내 줘", "막내둥이"}};
        for (String[] c : cases) {
            Addressee a = Addressee.find(Arrays.asList(c[0]), people, none);
            assertEquals(c[0], 1, a.to.size());
            assertEquals(c[1], a.to.get(0).name);
            assertEquals("도착했다고 보내 줘", a.rest.get(0));
        }
        for (String other : new String[] {"박민수한테 도착했다고 보내 줘", "막내둥아 어디야", "오늘은 늦을 것 같아"}) {
            assertTrue(other, Addressee.find(Arrays.asList(other), people, none).to.isEmpty());
        }
    }

    @Test public void 내용에_다른_사람이_나와도_받는_사람은_그대로다() {
        String[][] cases = {{"김민수한테 전화해", "엄마에게", "김민수한테 전화해"}, {"약속 세 시로 바꿔 줘", "엄마에게", "약속 세 시로 바꿔 줘"},
                {"엄마한테 이따 간다고 보내 줘", "엄마에게", "이따 간다고"}, {"김민수", "엄마에게", "김민수"},
                {"김민수한테 이따 간다고 보내 줘", "김민수에게", "이따 간다고"}, {"엄마 말고 김민수", "김민수에게", ""}, {"사람 바꿔 줘", "누구에게 보낼까요?", ""}};
        for (String[] c : cases) {
            tap("엄마");
            hear(c[0]);
            assertEquals(c[0], c[1], title());
            assertEquals(c[0], c[2], message());
            activity.findViewById(R.id.cancel).performClick();
        }
    }

    private void scenario(String[][] cases, String before) {
        Store st = new Store(app);
        st.recipients.clear();
        st.recipients.add(new Store.Recipient("콩콩이", "01000000003"));
        st.recipients.add(new Store.Recipient("막내둥이", "01000000004"));
        st.save();
        controller.pause().stop().destroy();
        StringBuilder wrong = new StringBuilder();
        for (String[] c : cases) {
            controller = launch();
            activity = controller.get();
            Object earlier = sent();
            if (before == null) {
                start();
            } else {
                tap("콩콩이");
                hear(before);
            }
            hear(c[0]);
            String got = sent() != earlier ? "보냄" : state().equals("취소했어요") ? "취소"
                    : state().contains("않았어요") ? "안 보냄"
                    : title().equals("누구에게 보낼까요?") ? ("누구 " + message()).trim()
                    : title() + " " + (message().isEmpty() ? "?" : message());
            if (!got.equals(c[1])) wrong.append(c[0]).append("  =>  ").append(got).append("  (").append(c[1]).append(")\n");
            controller.pause().stop().destroy();
        }
        assertEquals("", wrong.toString());
        controller = launch();
        activity = controller.get();
    }

    @Test public void 시나리오_처음에_하는_말() {
        scenario(new String[][] {
                {"막내둥이한테 도착했다고 보내 줘", "막내둥이에게 도착했어"},
                {"막내둥이 도착했다고 문자 보내 줘", "막내둥이에게 도착했어"},
                {"막내둥이 한테 나 지금 출발해", "막내둥이에게 지금 출발해"},
                {"막내 등이한테 도착했어", "막내둥이에게 도착했어"},
                {"막내한테 도착했어", "막내둥이에게 도착했어"},
                {"막내둥이에게 보내 줘 지금 출발한다고", "막내둥이에게 지금 출발해"},
                {"문자 보내 줘 막내둥이한테 도착했다고", "막내둥이에게 도착했어"},
                {"문자 막내둥이한테 도착했다고 보내 줘", "막내둥이에게 도착했어"},
                {"콩콩이 말고 막내둥이한테 도착했다고 보내 줘", "막내둥이에게 도착했어"},
                {"콩콩이 말고 막내둥이", "막내둥이에게 ?"},
                {"막내둥이", "막내둥이에게 ?"},
                {"막내둥이요", "막내둥이에게 ?"},
                {"막내둥이한테 문자", "막내둥이에게 ?"},
                {"막내둥이 문자 보내 줘", "막내둥이에게 ?"},
                {"수신자 막내둥이로 변경", "막내둥이에게 ?"},
                {"문자 보내 줘", "누구"},
                {"보내 줘", "누구"},
                {"수신자 변경", "누구"},
                {"받는 사람 바꿔 줘", "누구"},
                {"박영희 도착했다고 보내 줘", "박영희에게 도착했어"},
                {"박영희 씨 도착했다고 보내 줘", "박영희에게 도착했어"},
                {"박영희님께 도착했다고 보내 줘", "박영희에게 도착했어"},
                {"영희한테 도착했어", "박영희에게 도착했어"},
                {"철호한테 도착했어", "누구 도착했어"},
                {"삼촌한테 도착했다고 보내 줘", "누구 도착했어"},
                {"공일공 일이삼사 오육칠팔로 이따 갈게", "010-1234-5678에게 이따 갈게"},
                {"010-1234-5678 도착했어", "010-1234-5678에게 도착했어"},
                {"취소", "취소"},
                {"그만", "취소"},
                // 명령을 다르게 말해도 같다.
                {"막내둥이에게 문자보내기", "막내둥이에게 ?"},
                {"막내둥이에게 문자 보내기", "막내둥이에게 ?"},
                {"막내둥이한테 문자 보내기", "막내둥이에게 ?"},
                {"막내둥이 문자보내기", "막내둥이에게 ?"},
                {"막내둥이 문자 보내기", "막내둥이에게 ?"},
                {"막내둥이에게 보내기", "막내둥이에게 ?"},
                {"막내둥이에게 메시지 보내기", "막내둥이에게 ?"},
                {"막내둥이에게 메시지 전송", "막내둥이에게 ?"},
                {"막내둥이에게 문자 보내기 해 줘", "막내둥이에게 ?"},
                {"막내둥이한테 문자 하나 보내 줘", "막내둥이에게 ?"},
                {"막내둥이한테 문자 써 줘", "막내둥이에게 ?"},
                {"막내둥이한테 문자 해 줘", "막내둥이에게 ?"},
                {"막내둥이한테 문자 보낼래", "막내둥이에게 ?"},
                {"막내둥이한테 문자 보낼게", "막내둥이에게 ?"},
                {"막내둥이한테 문자 보내고 싶어", "막내둥이에게 ?"},
                {"막내둥이한테 문자 좀 보내 줄래?", "막내둥이에게 ?"},
                {"망내둥이에게 문자보내기", "막내둥이에게 ?"},
                {"콩콩이 말고 막내둥이에게 문자보내기", "막내둥이에게 ?"},
                {"박영희에게 문자보내기", "박영희에게 ?"},
                {"박영희 문자보내기", "박영희에게 ?"},
                {"삼촌에게 보내기", "누구"},
                {"막내둥이에게 도착했다고 문자보내기", "막내둥이에게 도착했어"},
                {"막내둥이에게 도착했다고 문자 하나 보내 줘", "막내둥이에게 도착했어"},
                {"막내둥이 도착했다고 보내기", "막내둥이에게 도착했어"},
                {"문자보내기", "누구"},
                {"문자 하나 보내 줘", "누구"},
                {"문자 보내고 싶어", "누구"},
                {"막내둥이한테 도착하면 문자 보내 줘", "막내둥이에게 도착하면 문자 보내 줘"},
                {"이따 문자 보낼게", "누구 이따 문자 보낼게"},
                {"문자 해 줘", "누구"},
                {"막내둥이한테 이따 문자 보낼게", "막내둥이에게 이따 문자 보낼게"},
                // 내용만 말하면 그대로 두고 누구에게 보낼지 묻는다.
                {"도착했어", "누구 도착했어"},
                {"사진 보내 줘", "누구 사진 보내 줘"},
                {"문자 왔어", "누구 문자 왔어"},
                {"오늘 말고 내일 보자", "누구 오늘 말고 내일 보자"},
                {"카톡 봤어?", "누구 카톡 봤어?"},
                {"엄마한테 전화 왔었어", "누구 엄마한테 전화 왔었어"}}, null);
    }

    @Test public void 시나리오_보낼까요에_하는_말() {
        ArrayList<String[]> cases = new ArrayList<>();
        for (String h : new String[] {"보내", "보내 줘", "응", "어 보내", "그래", "네 보내 주세요", "보내라", "응 맞아 보내", "전송",
                "보내기", "보내라고", "오케이", "됐어 보내", "지금 바로 보내"}) cases.add(new String[] {h, "보냄"});
        for (String h : new String[] {"막내둥이", "막내둥이요", "아니 막내둥이", "막내둥이라고", "막내둥이로", "막내둥이로 보내 줘", "막내둥이로 해 줘",
                "막내둥이로 바꿔", "망내둥이로 바꿔 줘", "막내둥이한테 보내 줘", "막내둥이한테 보내라고", "막내둥이에게 문자보내기", "막내둥이 문자보내기", "막내둥이에게 보내기", "콩콩이 말고 막내둥이", "콩콩이 말고 막내둥이한테",
                "콩콩이 아니고 막내둥이", "콩콩이 아니야 막내둥이야", "받는 사람을 막내둥이로 바꿔 줘", "수신자 막내둥이로 변경해 줘"}) {
            cases.add(new String[] {h, "막내둥이에게 이따 갈게"});
        }
        cases.add(new String[] {"박영희로 바꿔 줘", "박영희에게 이따 갈게"});
        cases.add(new String[] {"공일공 일이삼사 오육칠팔로 바꿔 줘", "010-1234-5678에게 이따 갈게"});
        for (String h : new String[] {"수신자 변경", "수신자 변경해 줘", "받는 사람 바꿔 줘", "사람이 틀렸어", "콩콩이 아니야", "삼촌으로 바꿔 줘"}) {
            cases.add(new String[] {h, "누구 이따 갈게"});
        }
        for (String h : new String[] {"취소", "취소해 줘", "아니", "아니야", "하지 마", "보내지 마", "막내둥이한테 보내지 마", "그만", "안 보내"}) {
            cases.add(new String[] {h, "취소"});
        }
        for (String h : new String[] {"다시", "다시 말할게", "내용 바꿔 줘", "내용이 틀렸어"}) {
            cases.add(new String[] {h, "콩콩이에게 ?"});
        }
        // 뜻이 분명하지 않으면 보내지 않고 다시 묻는다.
        for (String h : new String[] {"어", "됐어", "이대로 보내", "나중에 보내", "뭐라고"}) {
            cases.add(new String[] {h, "콩콩이에게 이따 갈게"});
        }
        scenario(cases.toArray(new String[0][]), "이따 갈게");
    }

    @Test public void 시나리오_클로드를_켜고_사람을_바꿔_보낸다() throws Exception {
        claude(200, "{\"recipient\":\"김민수\",\"text\":\"길이 막혀서 늦을 것 같아.\"}");
        start();
        hear("엄마 말고 김민수한테 길이 막혀서 늦는다고 보내 줘");
        awaitProposal();
        assertFalse(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS).getBody().readUtf8().contains("말고"));
        assertEquals("김민수에게", title());
        hear("엄마로 바꿔 줘");
        assertEquals("엄마에게", title());
        assertNull(sent());
        hear("보내");
        assertEquals("01000000001", sent().getDestinationAddress());
        assertEquals("길이 막혀서 늦을 것 같아.", sent().getParts().get(0));
        assertEquals("내용을 두 번 묻지 않는다", 1, server.getRequestCount());
    }
}
