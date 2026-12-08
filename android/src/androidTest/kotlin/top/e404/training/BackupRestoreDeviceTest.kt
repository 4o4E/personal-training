package top.e404.training

import android.content.ContentValues
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import top.e404.training.shared.*
import java.io.ByteArrayOutputStream
import java.util.UUID

class BackupRestoreDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun restoreFromSettingsKeepsOfflineArrangementAndMergesActualSets() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as TrainingApplication
        assumeTrue(app.packageName.endsWith(".e2e") && android.os.Build.VERSION.SDK_INT >= 29)
        val repo = app.repository
        val id = UUID.randomUUID().toString()
        val plan = Program(id, "推拉", listOf(SplitSlot("push", "推", listOf("chest"))))
        val name = "training-$id.zip"
        val resolver = app.contentResolver
        val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        try {
            runBlocking { repo.initialize(false); repo.saveRound(plan); repo.selectProgram(id) }
            val exercise = repo.data.value.records(Kind.exercise).first { it.value<Exercise>().type == "strength" }.value<Exercise>()
            val stamp = repo.data.value.record(Kind.program, id)!!.value<Program>().modifiedAt!!
            val date = generateSequence(java.time.LocalDate.of(2000, 1, 1)) { it.plusDays(1) }
                .first { repo.data.value.record(Kind.session, dailySessionId(it)) == null }
            val day = Session(dailySessionId(date), "测试", null, listOf(exercise), null, status = "completed",
                items = listOf(PlanItem(id, exercise.id, sets = List(2) { SetTarget(reps = 8) })), localDate = date.toString(),
                results = listOf(SetResult(id, 0, reps = 8)))
            fun backup(session: Session) = ByteArrayOutputStream().also { output ->
                writeBackup(Backup(documents = listOf(document(Kind.session, session.id, session),
                    document(Kind.program, id, plan.copy(name = "旧计划", modifiedAt = stamp - 1))), exportedAt = stamp + 1000), output) { null }
            }.toByteArray()
            val incoming = backup(day.copy(results = listOf(SetResult(id, 1, reps = 10))))
            runBlocking { repo.import(backup(day).inputStream(), false) }
            resolver.openOutputStream(uri)!!.use { it.write(incoming) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            val vm = TrainingViewModel(app)
            val updates = AppUpdateViewModel()
            compose.setContent { TrainingTheme(Appearance.SYSTEM) { SettingsScreen(vm, 0, app.preferences, updates) } }
            compose.onNodeWithText("选择 ZIP 导入或恢复").performScrollTo().performClick()
            var file: AccessibilityNodeInfo? = null
            compose.waitUntil(15_000) {
                file = instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(name)?.firstOrNull()
                file != null
            }
            var target = file
            while (target != null && !target.isClickable) target = target.parent
            check(requireNotNull(target).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            compose.waitUntil(10_000) { compose.onAllNodes(hasText("恢复本机备份")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("在线完整恢复…").performClick()
            compose.onNodeWithText("恢复完整备份").assertIsDisplayed()
            compose.onNodeWithText("返回").performClick()
            compose.onNodeWithText("恢复本机备份").performClick()
            compose.waitUntil(20_000) { compose.onAllNodes(hasText("本机备份已恢复。")).fetchSemanticsNodes().isNotEmpty() }
            runBlocking { repo.import(incoming.inputStream(), true) }
            val state = repo.data.value
            assertEquals(listOf(0 to 8, 1 to 10), state.record(Kind.session, day.id)!!.value<Session>().results.map { it.setIndex to it.reps })
            assertEquals(plan.copy(modifiedAt = stamp), state.record(Kind.program, id)!!.value<Program>())
            val output = ByteArrayOutputStream().also { runBlocking { repo.export(it) } }
            val dir = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "backup-check-")
            try {
                val arrangement = readBackup(output.toByteArray().inputStream(), dir).documents.single { it.kind == Kind.arrangement }.value<Arrangement>()
                assertEquals(id, arrangement.programId); assertNotNull(arrangement.modifiedAt)
            } finally { dir.toFile().deleteRecursively() }
        } finally { resolver.delete(uri, null, null) }
    }
}
