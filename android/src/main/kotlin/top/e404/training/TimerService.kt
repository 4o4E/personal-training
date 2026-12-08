package top.e404.training

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import top.e404.training.shared.TimerState
import top.e404.training.shared.wireJson

/** 首帧由 startForeground 发布；后续按截止时刻对齐秒边界，错过的秒不补发，到点交给提醒。 */
internal suspend fun awaitChipCountdown(
    deadline: Long,
    now: () -> Long = System::currentTimeMillis,
    waitMillis: suspend (Long) -> Unit = { delay(it) },
    update: (Long) -> Unit,
) {
    var remaining = deadline - now()
    while (remaining > 0) {
        waitMillis(1 + (remaining - 1) % 1000)
        val tick = now()
        remaining = deadline - tick
        if (remaining > 0) update(tick)
    }
}

/** Timer and screen state are serialized on the main dispatcher; storage operations remain in the repository. */
class TimerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var timerJob: Job? = null
    private var activeBuilder: NotificationCompat.Builder? = null
    private var builderTimer: TimerState? = null
    private fun builderFor(timer: TimerState, now: Long): NotificationCompat.Builder {
        val identity = timer.copy(notified = false, alertDismissed = false)
        if (builderTimer != identity) {
            activeBuilder = TimerEngine.activeBuilder(this, timer, now)
            builderTimer = identity
        }
        return requireNotNull(activeBuilder)
    }
    private var wakeLock: PowerManager.WakeLock? = null
    private var wakeLockDeadline: Long? = null
    private val alertPlayback = AlertPlayback()


    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val encoded = intent?.getStringExtra("timer") ?: run { stopSelf(startId); return START_NOT_STICKY }
        val timer = wireJson.decodeFromString(TimerState.serializer(), encoded)
        val now = System.currentTimeMillis()
        // A new timer requires a new action identity, not a new notification ID.
        if (timerJob != null && builderTimer == timer.copy(notified = false, alertDismissed = false)) return START_NOT_STICKY
        val notification = builderFor(timer, now).build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(TimerEngine.ACTIVE, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(TimerEngine.ACTIVE, notification)
        }
        if (timerJob == null) {
            timerJob = scope.launch {
                val repository = (application as TrainingApplication).repository
                repository.initialize(triggerStartupSync = false)
                val preferences = (application as TrainingApplication).preferences
                combine(repository.timer, preferences.data) { state, choices -> state to choices }
                    .collectLatest { (state, choices) ->
                        if (state == null) {
                            stopSelf()
                            return@collectLatest
                        }
                        val autoEnd = if (state.type == "rest" && choices.restAlertSeconds > 0)
                            state.deadline + choices.restAlertSeconds * 1000L else null
                        try {
                            if (autoEnd != null && System.currentTimeMillis() >= autoEnd) {
                                repository.endTimerFromNotification(state)
                                return@collectLatest
                            }
                            if (!state.notified) {
                                alertPlayback.stop()
                                updateWakeLock(state.deadline)
                                if (Build.VERSION.SDK_INT >= 36 && TimerEngine.canNotify(this@TimerService)) {
                                    val builder = builderFor(state, System.currentTimeMillis())
                                    awaitChipCountdown(state.deadline) { tick ->
                                        TimerEngine.updateActive(builder, state, tick)
                                        TimerEngine.postActive(this@TimerService, builder)
                                    }
                                } else {
                                    delay((state.deadline - System.currentTimeMillis()).coerceAtLeast(0L))
                                }
                                repository.notifyTimer(state)
                            } else {
                                if (state.alertDismissed && state.type != "rest") {
                                    TimerEngine.finishExercise(this@TimerService)
                                    stopSelf()
                                    return@collectLatest
                                }
                                // 先更新同一张带停止操作的卡片，再开始音振；额外休息由系统正计时。
                                val now = System.currentTimeMillis()
                                val builder = builderFor(state, now)
                                TimerEngine.updateActive(builder, state, now)
                                TimerEngine.postActive(this@TimerService, builder)
                                if (state.alertDismissed) alertPlayback.stop()
                                else alertPlayback.start(this@TimerService, state, choices.timerRingtoneUri)
                                if (autoEnd != null) {
                                    updateWakeLock(autoEnd)
                                    delay((autoEnd - System.currentTimeMillis()).coerceAtLeast(0L))
                                    repository.endTimerFromNotification(state)
                                }
                            }
                        } finally {
                            releaseWakeLock()
                        }
                    }
            }
        }

        return START_NOT_STICKY
    }

    private fun updateWakeLock(deadline: Long) {
        if (deadline <= System.currentTimeMillis()) {
            releaseWakeLock()
            return
        }
        if (wakeLock?.isHeld == true && wakeLockDeadline == deadline) return
        releaseWakeLock()
        val remaining = deadline - System.currentTimeMillis()
        if (remaining <= 0L) return
        val lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:training-timer")
        lock.acquire(remaining + 5_000L)
        wakeLock = lock
        wakeLockDeadline = deadline
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        wakeLockDeadline = null
    }

    override fun onDestroy() {
        timerJob?.cancel()
        timerJob = null
        releaseWakeLock()
        alertPlayback.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
