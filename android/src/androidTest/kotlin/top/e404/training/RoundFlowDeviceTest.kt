package top.e404.training

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.util.Log
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertTextEquals
import top.e404.training.shared.*
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 在独立应用标识中演示从首次启动到训练和编辑，不能连接或重置正式应用。 */
class RoundFlowDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val traceSession by lazy { InstrumentationRegistry.getArguments().getString("flowSession") ?: "standalone" }

    private fun trace(node: SemanticsNodeInteraction, description: String) {
        val target = node.fetchSemanticsNode()
        val point = target.positionOnScreen + androidx.compose.ui.geometry.Offset(target.size.width / 2f, target.size.height / 2f)
        Log.i("RoundFlowTrace", "$traceSession|${System.currentTimeMillis()}|${point.x}|${point.y}|$description")
    }

    private fun tap(node: SemanticsNodeInteraction, description: String) {
        if (!node.isDisplayed()) node.performScrollTo()
        trace(node, description)
        node.performClick()
        Thread.sleep(1000)
    }

    private fun waitText(text: String, substring: Boolean = false) {
        compose.waitUntil(20_000) {
            compose.onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun click(text: String, description: String = text) {
        waitText(text)
        tap(compose.onNodeWithText(text), description)
    }

    private fun rotate(landscape: Boolean) {
        compose.activityRule.scenario.onActivity {
            it.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        val orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        compose.waitUntil(10_000) { compose.activity.resources.configuration.orientation == orientation }
        compose.waitForIdle()
    }

    private fun assertFeedback(expected: String) {
        val field = compose.onNodeWithText("训练反馈（可空）").performScrollTo().fetchSemanticsNode()
        org.junit.Assert.assertEquals(expected, field.config[SemanticsProperties.EditableText].text)
    }

    private fun chooseFirstExercise() {
        click("添加动作", "打开动作选择")
        waitText("选择动作")
        tap(compose.onAllNodesWithText("选择动作").onFirst(), "选择当前训练部位的动作")
        waitText("训练动作 · 1 个")
    }

    @Test fun createTrainAndEditRound() {
        waitText("跳过教程")
        click("跳过教程", "跳过教程，开始离线配置")
        tap(compose.onNodeWithContentDescription("打开菜单"), "打开菜单")
        compose.onNodeWithText("健身房与器械", substring = true).assertDoesNotExist()
        click("器械设置")
        tap(compose.onNodeWithContentDescription("标记杠铃缺失"), "标记缺少杠铃")
        waitText("搜索器械")
        compose.onNodeWithText("搜索器械").performTextReplacement("杠铃")
        val absent = compose.onNodeWithContentDescription("恢复杠铃").fetchSemanticsNode().boundsInRoot
        val available = compose.onNodeWithContentDescription("标记杠铃片缺失").fetchSemanticsNode().boundsInRoot
        assertTrue("缺失器械应排在可用匹配项之后", absent.top > available.top)
        click("返回")
        tap(compose.onNodeWithContentDescription("打开菜单"), "返回抽屉")
        click("分化设置", "新建分化")
        click("4 分化")
        compose.onNodeWithText("4. 肩部与腹部").assertExists()
        click("2 分化")
        compose.onNodeWithText("下一步：安排训练").assertIsNotEnabled()
        click("3 分化")
        click("1. 推类训练")
        click("胸部")
        click("确认选择（2）")
        compose.onNodeWithText("肩部、肱三头肌").assertExists()
        click("下一步：安排训练", "选择三分化，开始逐项安排")
        click("肩部、肱三头肌", "直接点击第二步显示的部位")
        click("胸部")
        click("确认选择（3）")
        compose.onNodeWithText("选择训练部位").assertDoesNotExist()
        click("添加动作")
        click("器械")
        compose.onNodeWithText("搜索器械").performTextReplacement("杠铃")
        tap(compose.onNodeWithContentDescription("恢复杠铃"), "在选动作时恢复同一个器械标记")
        compose.onNodeWithContentDescription("标记杠铃缺失").assertExists()
        tap(compose.onNode(hasText("杠铃") and hasAnySibling(hasContentDescription("标记杠铃缺失"))), "筛选杠铃动作")
        waitText("选择动作")
        compose.onNodeWithText("本地动作").assertDoesNotExist()
        compose.onNodeWithText("SmartWorkout 内置动作").assertDoesNotExist()
        tap(compose.onAllNodesWithText("选择动作").onFirst(), "选择器械筛选后的动作")
        waitText("训练动作 · 1 个")

        fun enter(unit: String, value: String) {
            compose.onNodeWithContentDescription("输入$unit").performScrollTo().performTextReplacement(value)
        }
        enter("kg", "12.5")
        enter("次", "8")
        enter("组", "4")
        enter("秒", "45")
        click("下一项训练", "进入拉日安排")
        chooseFirstExercise()
        click("下一项训练", "进入腿日安排")
        click("查看整轮", "腿日尚未选择动作")
        compose.onNodeWithText("确认保存分化").assertIsNotEnabled()
        click("返回上一项", "回到空白腿日补选力量动作")
        chooseFirstExercise()
        click("查看整轮", "查看三分化整轮计划")
        waitText("1 个动作 · 4 组")
        click("确认保存分化", "保存分化并返回当天训练")
        waitText("完成一组")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TrainingApplication
        val targets = app.repository.preparedTraining.value!!.items.single().sets
        assertTrue(targets.size == 4 && targets.all { it.load?.value == 12.5 && it.load?.unit == "kg" && it.reps == 8 && it.repsMax == null && it.restSeconds == 45 })
        compose.onNodeWithContentDescription("输入kg").assertTextEquals("12.5")
        repeat(4) { completed ->
            click("完成一组", "记录第 ${completed + 1} 组")
            if (compose.onAllNodesWithText("继续操作").fetchSemanticsNodes().isNotEmpty()) click("继续操作", "暂不授权提醒，继续记录")
            val progress = ProgressBarRangeInfo((completed + 1) / 4f, 0f..1f)
            compose.waitUntil(20_000) {
                compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, progress))
                    .fetchSemanticsNodes().isNotEmpty()
            }
        }
        click("取消本次训练")
        waitText("取消本次训练？")
        click("继续训练")
        click("完成本次训练", "直接完成并查看训练记录")
        waitText("编辑")
        compose.onNodeWithText("添加动作").assertDoesNotExist()
        compose.onNodeWithContentDescription("修改实际记录").assertDoesNotExist()
        click("编辑")
        click("编辑计划")
        enter("组", "5")
        rotate(true)
        compose.onNodeWithContentDescription("输入组").assertTextEquals("5")
        tap(compose.onAllNodesWithText("保存").onLast(), "保存动作组数草稿")
        waitText("补记第 5 组")
        tap(compose.onAllNodesWithText("撤销完成").onLast(), "撤销末组实绩")
        compose.onNodeWithText("训练反馈（可空）").performScrollTo().performTextReplacement("旋转后保存")
        assertFeedback("旋转后保存")
        rotate(false)
        waitText("补记第 4 组")
        waitText("补记第 5 组")
        assertFeedback("旋转后保存")
        click("保存")
        compose.onNodeWithText("饮食热量").assertDoesNotExist()
        val todayDoc = app.repository.data.value.records(Kind.session).single()
        val finished = todayDoc.value<Session>()
        assertTrue(finished.status == "completed" && finished.items.single().sets.size == 5 && finished.results.size == 3 && app.repository.timer.value == null)
        assertTrue(finished.notes == "旋转后保存")
        val prg = app.repository.data.value.records(Kind.program).single().value<Program>()
        val slot = prg.slots.single { it.id == finished.snapshot!!.slotId }
        val next = resolveTrainingPlan(prg, slot, emptyList(), listOf(finished), emptyMap(), java.time.LocalDate.parse(finished.localDate).plusDays(1))!!
        assertTrue(next.items.single().sets == finished.items.single().sets)
        val yesterday = java.time.LocalDate.parse(finished.localDate).minusDays(1)
        val past = finished.copy(id = dailySessionId(yesterday), localDate = yesterday.toString(),
            startedAt = finished.startedAt?.minus(86_400_000L), endedAt = finished.endedAt?.minus(86_400_000L),
            results = finished.results.map { it.copy(completedAt = it.completedAt?.minus(86_400_000L)) }, sourceRecords = emptyList())
        val pastDoc = document(Kind.session, past.id, past)
        kotlinx.coroutines.runBlocking { app.repository.save(pastDoc, pastDoc) }
        tap(compose.onNodeWithContentDescription("打开菜单"), "从菜单打开运动记录")
        click("运动记录")
        waitText("估算总消耗（kcal）")
        tap(compose.onNodeWithContentDescription(yesterday.toString()), "查看往日训练")
        click("编辑")
        waitText("$yesterday 编辑训练")
        compose.onNodeWithText("训练反馈（可空）").performScrollTo().performTextReplacement("取消时丢弃")
        assertFeedback("取消时丢弃")
        rotate(true)
        assertFeedback("取消时丢弃")
        click("取消")
        assertTrue(app.repository.data.value.record(Kind.session, past.id)!!.value<Session>() == past)
        click("编辑")
        assertFeedback("旋转后保存")
        rotate(false)
        compose.onNodeWithText("训练反馈（可空）").performScrollTo().performTextReplacement("昨日补记")
        click("保存")
        compose.waitUntil(5000) { app.repository.data.value.record(Kind.session, past.id)?.value<Session>()?.notes == "昨日补记" }
        assertTrue(app.repository.data.value.record(Kind.session, finished.id)?.value<Session>() == finished)
        waitText("编辑")
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        click("返回")
        waitText("编辑")
        Thread.sleep(1000)

        tap(compose.onNodeWithContentDescription("打开菜单"), "打开菜单")
        click("分化设置", "编辑整轮")
        waitText("编辑本项")
        tap(compose.onAllNodesWithText("编辑本项").onFirst(), "编辑推日训练内容")
        tap(compose.onNodeWithContentDescription("增加组"), "在编辑整轮中单独调整下一次计划")
        click("返回整轮", "返回整轮检查修改")
        waitText("1 个动作 · 6 组")
        click("保存修改", "保存未来训练计划")
        tap(compose.onNodeWithContentDescription("打开菜单"), "打开菜单")
        click("分化设置", "重新打开，核对保存结果")
        compose.onNodeWithText("1 个动作 · 6 组").assertIsDisplayed()
        tap(compose.onAllNodesWithText("编辑本项").onFirst(), "修改但不保存")
        tap(compose.onNodeWithContentDescription("增加组"), "临时增加一组")
        click("返回整轮")
        waitText("1 个动作 · 7 组")
        click("返回", "放弃本次分化编辑")
        tap(compose.onNodeWithContentDescription("打开菜单"), "打开菜单")
        click("分化设置")
        compose.onNodeWithText("1 个动作 · 6 组").assertIsDisplayed()
    }
}
