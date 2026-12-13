package kr.rnd.benefitnote

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.ZoneId

object ReminderScheduler {
    const val ACTION_FIRE = "kr.rnd.benefitnote.REMINDER"
    private const val EXTRA_ID = "id"
    private const val EXTRA_LABEL = "label"
    private const val EXTRA_HOUR = "hour"
    private const val EXTRA_MINUTE = "minute"
    private const val CHANNEL = "reminders"

    /** [now] 이후 처음 오는 hour:minute 의 시각(ms). */
    fun nextTrigger(hour: Int, minute: Int, now: LocalDateTime, zone: ZoneId = ZoneId.systemDefault()): Long {
        var t = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        if (!t.isAfter(now)) t = t.plusDays(1)
        return t.atZone(zone).toInstant().toEpochMilli()
    }

    private fun pending(ctx: Context, r: Reminder): PendingIntent = PendingIntent.getBroadcast(
        ctx, r.id.toInt(),
        Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_FIRE)
            .putExtra(EXTRA_ID, r.id).putExtra(EXTRA_LABEL, r.label)
            .putExtra(EXTRA_HOUR, r.hour).putExtra(EXTRA_MINUTE, r.minute),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun schedule(ctx: Context, r: Reminder) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = pending(ctx, r)
        am.cancel(pi)
        if (r.enabled) {
            // 정확 알람 권한이 필요 없는 방식. 절전 상태에서는 몇 분 늦을 수 있다.
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextTrigger(r.hour, r.minute, LocalDateTime.now()), pi)
        }
    }

    fun cancel(ctx: Context, r: Reminder) {
        ctx.getSystemService(AlarmManager::class.java).cancel(pending(ctx, r))
    }

    fun fromIntent(i: Intent): Reminder? {
        val id = i.getLongExtra(EXTRA_ID, -1)
        if (id < 0) return null
        return Reminder(id, i.getStringExtra(EXTRA_LABEL).orEmpty(), i.getIntExtra(EXTRA_HOUR, 0), i.getIntExtra(EXTRA_MINUTE, 0))
    }

    fun notify(ctx: Context, r: Reminder) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "혜택 알림", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(ctx, CHANNEL)
            .setContentTitle(r.label.ifBlank { "혜택 확인 시간" })
            .setContentText("눌러서 혜택노트를 엽니다.")
            .setSmallIcon(android.R.drawable.ic_menu_agenda)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        // 알림 권한이 없으면 시스템이 조용히 무시한다.
        nm.notify(r.id.toInt(), n)
    }
}

/** 알림 시각이 되었을 때와 기기 재부팅 후에 호출된다. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ReminderScheduler.ACTION_FIRE -> {
                val r = ReminderScheduler.fromIntent(intent) ?: return
                ReminderScheduler.notify(context, r)
                ReminderScheduler.schedule(context, r) // 내일 같은 시각으로 다시 예약
            }
            Intent.ACTION_BOOT_COMPLETED -> {
                val app = context.applicationContext as App
                val result = goAsync()
                app.scope.launch {
                    try {
                        app.db.reminders().all().forEach { ReminderScheduler.schedule(context, it) }
                    } finally {
                        result.finish()
                    }
                }
            }
        }
    }
}
