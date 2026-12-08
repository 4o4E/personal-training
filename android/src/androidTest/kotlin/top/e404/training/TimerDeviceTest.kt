package top.e404.training

import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import top.e404.training.shared.*

/** Observe the real timer notification; the opt-in surface case is stopped through SystemUI. */
class TimerDeviceTest {
    @get:Rule val activity = ActivityScenarioRule(MainActivity::class.java)
    /** 由真机操作者展开系统顶部窗口并点停止；不通过应用或 PendingIntent 代点。 */
    @Test fun stopFromExpandedSystemSurface() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("verifySystemSurface") == "true")
        val app = instrumentation.targetContext.applicationContext as TrainingApplication
        check(app.packageName.endsWith(".e2e") && android.os.Build.VERSION.SDK_INT >= 36)
        val repo = app.repository
        repo.initialize(false)
        val nm = app.getSystemService(NotificationManager::class.java)
        val seconds = app.preferences.data.value.restAlertSeconds
        val records = repo.data.value.records(Kind.session)
        try {
            app.preferences.restAlertSeconds(0)
            repo.setTimer(TimerState(System.currentTimeMillis() + 15_000, "训练休息", "system-surface", "rest", 0))
            app.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            withTimeout(25_000) { while (repo.timer.value?.notified != true) delay(100) }
            withTimeout(90_000) { while (repo.timer.value != null || nm.activeNotifications.any { it.id == 4101 }) delay(100) }
            assertEquals(records, repo.data.value.records(Kind.session))
        } finally {
            repo.setTimer(null)
            app.preferences.restAlertSeconds(seconds)
        }
    }
    @Test fun activeActionsSurviveZeroAndRejectStaleEnd() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TrainingApplication
        check(app.packageName.endsWith(".e2e")); val repo=app.repository; repo.initialize(false)
        val nm=app.getSystemService(NotificationManager::class.java)
        suspend fun notification(title: String, countdown: Boolean = false) = withTimeout(6000) {
            var result: Notification? = null
            while (result == null) {
                val current = nm.activeNotifications.filter { it.id == 4101 || it.id == 4102 }.singleOrNull()
                result = current?.takeIf { it.id == 4101 }?.notification?.takeIf {
                    val text = it.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
                    if (countdown && Build.VERSION.SDK_INT >= 36) text.matches(Regex("""\d+秒""")) && text == it.shortCriticalText
                    else text.startsWith(title)
                }
                if (result == null) delay(35)
            }
            result
        }
        val records = repo.data.value.records(Kind.session)
        try {
            for ((type,prefix,expired) in listOf(Triple("rest","休息","额外休息"),Triple("exercise","拉伸","拉伸计时结束"),Triple("timed","计时","计时结束"))) {
                val timer=TimerState(System.currentTimeMillis()+2300,"独立计时验证","device-test","test",0,type); repo.setTimer(timer)
                val before=notification(prefix, countdown = true).actions.single();assertEquals(if(type=="rest") "停止休息" else "结束计时",before.title.toString()); val after=notification(expired).actions.single();assertEquals(before.title.toString(),after.title.toString());assertEquals(before.actionIntent,after.actionIntent)
                after.actionIntent.send()
                withTimeout(5000) { while(repo.timer.value!=null || nm.activeNotifications.any { it.id==4101 || it.id==4102 }) delay(35) }
                val fresh=timer.copy(deadline=System.currentTimeMillis()+15_000);repo.setTimer(fresh); before.actionIntent.send()
                val first=notification(prefix, countdown = true)
                if (Build.VERSION.SDK_INT >= 36) {
                    val seconds=first.shortCriticalText!!.removeSuffix("秒").toInt()
                    val next=notification("${seconds - 1}秒")
                    assertEquals("${seconds - 1}秒", next.shortCriticalText)
                    assertEquals(first.actions.single().actionIntent, next.actions.single().actionIntent)
                }
                val current=first.actions.single();assertNotEquals(before.actionIntent,current.actionIntent);assertEquals(fresh,repo.timer.value);current.actionIntent.send()
                withTimeout(5000) { while(repo.timer.value!=null || nm.activeNotifications.any { it.id==4101 || it.id==4102 }) delay(35) }
            }
            val previous = app.preferences.data.value.restAlertSeconds
            try {
                for (seconds in listOf(1, 0)) {
                    app.preferences.restAlertSeconds(seconds)
                    val timer = TimerState(System.currentTimeMillis()+1200,"休息提醒时长验证","device-test","test",0)
                    repo.setTimer(timer)
                    val stop = notification("额外休息").actions.single().actionIntent
                    if (seconds == 0) {
                        delay(1600)
                        assertTrue(repo.timer.value?.notified == true)
                        stop.send()
                    }
                    withTimeout(5000) { while(repo.timer.value != null || nm.activeNotifications.any { it.id == 4101 }) delay(30) }
                }
            } finally { app.preferences.restAlertSeconds(previous) }
            assertEquals(records,repo.data.value.records(Kind.session))
        } finally { repo.setTimer(null) }
        Unit
    }
}
