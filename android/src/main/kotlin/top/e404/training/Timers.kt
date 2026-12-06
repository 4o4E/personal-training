package top.e404.training

import android.Manifest
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.serialization.encodeToString
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import top.e404.training.shared.*

/** 每次训练只有一个当前计时；截止时间持久化，前台服务和系统闹钟竞争同一提醒闸门。 */
object TimerEngine {
    const val CHANNEL = "training-timer-status"
    const val ACTIVE = 4101

    fun createChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.deleteNotificationChannel("training-timers")
        manager.deleteNotificationChannel("training-rest-notifications")
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "训练计时", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "静默显示训练倒计时与完成状态"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null)
                enableVibration(false)
            })
        }
        manager.deleteNotificationChannel("training-timer-alerts")
    }

    fun canSchedule(context: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun canNotify(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** Android原生提升展示仅从API36开始提供；此判断只表示当前系统与应用设置允许请求。 */
    fun canRequestLiveUpdates(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 36 && canNotify(context) &&
            context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE &&
            context.getSystemService(NotificationManager::class.java).canPostPromotedNotifications()

    /** 检查系统实际授予该活动通知的提升标记，不把请求成功误报为展示成功。 */
    fun isActiveNotificationPromoted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        return context.getSystemService(NotificationManager::class.java).activeNotifications
            .firstOrNull { it.id == ACTIVE }?.notification?.flags
            ?.let { it and Notification.FLAG_PROMOTED_ONGOING != 0 } ?: false
    }

    fun showIntent(context: Context) = PendingIntent.getActivity(context, ACTIVE,
        Intent(context, MainActivity::class.java)
            .putExtra("training.destination", "workout")
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun stopAlertIntent(context: Context, timer: TimerState) = PendingIntent.getBroadcast(
        context, ACTIVE, Intent(context, TimerAlertReceiver::class.java).apply {
            data = Uri.Builder().scheme("training-timer-alert").authority(context.packageName)
                .appendPath(timer.sessionId).appendPath(timer.itemId).appendPath(timer.setIndex.toString())
                .appendPath(timer.deadline.toString()).appendPath(timer.type).build()
            putExtra("timer", wireJson.encodeToString(TimerState.serializer(), timer))
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun alarmIntent(context: Context, timer: TimerState? = null) = PendingIntent.getBroadcast(context, ACTIVE,
        Intent(context, TimerReceiver::class.java).apply {
            if (timer != null) putExtra("timer", wireJson.encodeToString(TimerState.serializer(), timer))
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun schedule(context: Context, timer: TimerState) {
        createChannel(context)
        cancelAlarm(context)
        if (!timer.notified && canSchedule(context)) {
            context.getSystemService(AlarmManager::class.java)
                .setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, timer.deadline, alarmIntent(context, timer))
        }
        ContextCompat.startForegroundService(context, Intent(context, TimerService::class.java).apply {
            putExtra("timer", wireJson.encodeToString(TimerState.serializer(), timer))
        })
    }

    fun cancelAlarm(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(alarmIntent(context))
    }

    fun clearActive(context: Context) {
        cancelAlarm(context)
        context.stopService(Intent(context, TimerService::class.java))
        context.getSystemService(NotificationManager::class.java).cancel(ACTIVE)
    }

    fun finishExercise(context: Context) {
        clearActive(context)
    }

    fun cancel(context: Context) {
        clearActive(context)
    }

    fun activeBuilder(context: Context, timer: TimerState, now: Long): NotificationCompat.Builder {
        createChannel(context)
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentIntent(showIntent(context))
            .setOnlyAlertOnce(true).setOngoing(true).setCategory(Notification.CATEGORY_PROGRESS)
            .setStyle(NotificationCompat.BigTextStyle().bigText(timer.label))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setRequestPromotedOngoing(Build.VERSION.SDK_INT >= 36)
            .addAction(android.R.drawable.ic_lock_idle_alarm, if (timer.type == "rest") "停止休息" else "结束计时", stopAlertIntent(context, timer))
            .apply { updateActive(this, timer, now) }
    }

    fun updateActive(builder: NotificationCompat.Builder, timer: TimerState, now: Long) {
        val overtime = timer.notified
        val title = if (overtime && timer.type == "rest") "额外休息"
            else if (overtime) timer.displayText(now)
            else when (timer.type) { "rest" -> "休息"; "exercise" -> "拉伸"; else -> "计时" }
        val ticking = !overtime || timer.type == "rest"
        builder.setContentTitle(title).setContentText(timer.label)
            .setWhen(timer.deadline).setUsesChronometer(ticking).setChronometerCountDown(!overtime).setShowWhen(ticking)
    }

    fun postActive(context: Context, builder: NotificationCompat.Builder) {
        context.getSystemService(NotificationManager::class.java).notify(ACTIVE, builder.build())
    }

}

class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val encoded = intent.getStringExtra("timer") ?: return
        val timer = wireJson.decodeFromString(TimerState.serializer(), encoded)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                (context.applicationContext as TrainingApplication).repository.notifyTimer(timer)
            } finally { pending.finish() }
        }
    }
}
 
class TimerAlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val encoded = intent.getStringExtra("timer") ?: return
        val expected = wireJson.decodeFromString(TimerState.serializer(), encoded)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repository = (context.applicationContext as TrainingApplication).repository
                repository.endTimerFromNotification(expected)
            } finally { pending.finish() }
        }
    }
}
