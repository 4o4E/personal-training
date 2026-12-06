package top.e404.training

import android.app.Notification
import android.app.NotificationManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import top.e404.training.shared.*

/** Checks SystemUI's real notification (not the OEM floating window). */
class TimerDeviceTest {
    @get:Rule val activity = createAndroidComposeRule<MainActivity>()
    @Test fun activeActionsSurviveZeroAndRejectStaleEnd() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TrainingApplication
        check(app.packageName.endsWith(".e2e")); val repo=app.repository; repo.initialize(false)
        val nm=app.getSystemService(NotificationManager::class.java)
        suspend fun notification(title: String) = withTimeout(6000) {
            var result: Notification? = null
            while (result == null) { val all = nm.activeNotifications.filter { it.id == 4101 || it.id == 4102 }; result=all.singleOrNull()?.takeIf { it.id == 4101 && it.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.startsWith(title)==true }?.notification; if(result==null) delay(35) }; result
        }
        val records = repo.data.value.records(Kind.session)
        try {
            for ((type,prefix,expired) in listOf(Triple("rest","休息 ","额外休息"),Triple("exercise","拉伸 ","拉伸计时结束"),Triple("timed","计时 ","计时结束"))) {
                val timer=TimerState(System.currentTimeMillis()+2300,"独立计时验证","device-test","test",0,type); repo.setTimer(timer)
                val before=notification(prefix).actions.single();assertEquals(if(type=="rest") "结束休息" else "结束计时",before.title.toString()); val after=notification(expired).actions.single();assertEquals(before.title.toString(),after.title.toString());assertEquals(before.actionIntent,after.actionIntent)
                after.actionIntent.send()
                withTimeout(5000) { while(repo.timer.value!=null || nm.activeNotifications.any { it.id==4101 || it.id==4102 }) delay(35) }
                val fresh=timer.copy(deadline=System.currentTimeMillis()+15_000);repo.setTimer(fresh); before.actionIntent.send(); val current=notification(prefix).actions.single();assertNotEquals(before.actionIntent,current.actionIntent);assertEquals(fresh,repo.timer.value);current.actionIntent.send()
                withTimeout(5000) { while(repo.timer.value!=null || nm.activeNotifications.any { it.id==4101 || it.id==4102 }) delay(35) }
            }
            assertEquals(records,repo.data.value.records(Kind.session))
        } finally { repo.setTimer(null) }
        Unit
    }
}
