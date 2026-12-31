package app.voicesms;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 카카오톡 알림의 "답장" 단추를 대화방 이름별로 기억한다. 카카오톡은 다른 앱이 대화방에 바로 보내는 방법을 주지 않는다.
 * 방 이름과 답장 단추만 메모리에 두고, 알림 내용은 읽거나 저장하지 않는다.
 */
public final class KakaoReplies extends NotificationListenerService {
    static final String KAKAO = "com.kakao.talk";
    private static final Map<String, Notification.Action> ROOMS = new LinkedHashMap<>();

    @Override
    public void onListenerConnected() {
        StatusBarNotification[] shown = getActiveNotifications();
        if (shown == null) return;
        for (StatusBarNotification s : shown) remember(s.getPackageName(), s.getNotification());
    }

    @Override
    public void onNotificationPosted(StatusBarNotification s) {
        remember(s.getPackageName(), s.getNotification());
    }

    @Override
    public void onListenerDisconnected() {
        clear();
    }

    static void clear() {
        synchronized (ROOMS) {
            ROOMS.clear();
        }
    }

    static void remember(String app, Notification n) {
        if (!KAKAO.equals(app)) return;
        String room = room(n.extras);
        if (room == null) return;
        List<Notification.Action> actions = new ArrayList<>();
        if (n.actions != null) actions.addAll(Arrays.asList(n.actions));
        actions.addAll(new Notification.WearableExtender(n).getActions());
        for (Notification.Action a : actions) {
            if (a.actionIntent == null || a.getRemoteInputs() == null) continue;
            for (RemoteInput in : a.getRemoteInputs()) {
                if (!in.getAllowFreeFormInput()) continue;
                synchronized (ROOMS) {
                    ROOMS.put(room, a);
                }
                return;
            }
        }
    }

    /** 단체방이면 방 이름, 1:1이면 상대 이름. 단체방인데 방 이름을 모르면 엉뚱한 곳에 보낼 수 있어 쓰지 않는다. */
    private static String room(Bundle extras) {
        for (String key : new String[] {
                Notification.EXTRA_CONVERSATION_TITLE, Notification.EXTRA_SUB_TEXT, Notification.EXTRA_SUMMARY_TEXT}) {
            String s = text(extras, key);
            if (s != null) return s;
        }
        return extras.getBoolean("android.isGroupConversation") ? null : text(extras, Notification.EXTRA_TITLE);
    }

    private static String text(Bundle extras, String key) {
        CharSequence s = extras.getCharSequence(key);
        return s == null || s.toString().trim().isEmpty() ? null : s.toString().trim();
    }

    static List<Store.Recipient> rooms() {
        List<Store.Recipient> out = new ArrayList<>();
        synchronized (ROOMS) {
            for (String room : ROOMS.keySet()) out.add(Store.Recipient.kakao(room));
        }
        return out;
    }

    static boolean canReply(String room) {
        synchronized (ROOMS) {
            return ROOMS.containsKey(room);
        }
    }

    /** 카카오톡에 답장을 넘긴다. 카카오톡이 실제로 보냈는지는 알 수 없다. */
    static boolean reply(Context c, String room, String text) {
        Notification.Action a;
        synchronized (ROOMS) {
            a = ROOMS.get(room);
        }
        if (a == null) return false;
        Bundle results = new Bundle();
        for (RemoteInput in : a.getRemoteInputs()) results.putCharSequence(in.getResultKey(), text);
        Intent fill = new Intent();
        RemoteInput.addResultsToIntent(a.getRemoteInputs(), fill, results);
        try {
            a.actionIntent.send(c, 0, fill);
            return true;
        } catch (PendingIntent.CanceledException e) {
            Log.e("VoiceSms", "kakao reply expired", e);
            synchronized (ROOMS) {
                ROOMS.remove(room);
            }
            return false;
        }
    }

    static boolean allowed(Context c) {
        String on = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        return on != null && on.contains(c.getPackageName() + "/");
    }
}
