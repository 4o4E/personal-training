package top.e404.training

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test

/** 传入提供新版同签名测试包、当前版本和故障响应的本地 Release 地址；不覆盖安装测试目标。 */
class OneClickUpdateDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @Test fun oneClickDownloadsVerifiesAndHandsOffToAndroid() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val root = InstrumentationRegistry.getArguments().getString("releaseFixture")
        assumeNotNull(root)
        val controller = mutableStateOf(AppUpdateViewModel(root!!, "$root/current"))
        compose.setContent { TrainingTheme(Appearance.SYSTEM) { AppUpdateCard(controller.value); AppUpdatePrompt(controller.value) } }
        fun await(check: () -> Boolean) = compose.waitUntil(45_000, check)
        for (scenario in listOf("current", "failure", "newer")) {
            val updates = AppUpdateViewModel(root, "$root/$scenario")
            compose.runOnIdle { controller.value = updates }
            compose.onNodeWithText("一键更新").performClick()
            await { !updates.checking }
            when (scenario) {
                "current" -> { assertEquals(BuildConfig.VERSION_NAME, updates.latestVersion); assertEquals(null, updates.prompt) }
                "failure" -> { assertEquals(null, updates.latestVersion); assertEquals(null, updates.prompt) }
                else -> {
                    await { updates.prompt !is AppUpdateViewModel.Prompt.Downloading }
                    assertTrue("未能校验新版：${updates.prompt}", updates.prompt is AppUpdateViewModel.Prompt.Handoff)
                    await { (updates.prompt as? AppUpdateViewModel.Prompt.Handoff)?.step == AppUpdateViewModel.Step.Installer }
                    val until = SystemClock.elapsedRealtime() + 10_000
                    var installer: CharSequence? = null
                    while (SystemClock.elapsedRealtime() < until) {
                        val active = instrumentation.uiAutomation.rootInActiveWindow?.packageName
                        if (active != null && active.toString().contains("packageinstaller", ignoreCase = true)) { installer = active; break }
                        SystemClock.sleep(100)
                    }
                    assertTrue("系统安装确认页未打开", installer != null)
                }
            }
        }
    }
}
