package top.e404.training

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.runBlocking
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import top.e404.training.shared.*
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

class ExercisePreviewDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TrainingApplication
    private fun isolate(dir: File) = TrainingRepository(object : ContextWrapper(app) {
        override fun getFilesDir() = dir
    }, app.database, app.vault)

    @Test fun portraitAndLandscapeRetainBothEdgesInSquareBox() {
        val dir = File(app.cacheDir, "image-fit-${UUID.randomUUID()}")
        val repo = isolate(dir)
        val portrait = mutableStateOf(true)
        try {
            val images = listOf(true, false).associateWith { tall ->
                val w = if (tall) 40 else 80; val h = if (tall) 80 else 40
                val m = Media("edge$tall", "图", "edge$tall.png", "image/png")
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                for (y in 0 until h) for (x in 0 until w) bitmap.setPixel(x, y,
                    if ((if (tall) y else x) < 12) android.graphics.Color.RED
                    else if ((if (tall) y else x) >= 68) android.graphics.Color.GREEN else android.graphics.Color.BLUE)
                File(dir, "media/${m.fileName}").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle(); m
            }
            compose.setContent { key(portrait.value) { MediaImage(images.getValue(portrait.value), repo, Modifier.size(100.dp).testTag("fit")) } }
            for (tall in listOf(true, false)) {
                compose.runOnIdle { portrait.value = tall }
                // Wait for the actual photo instead of sampling Coil's loading placeholder.
                compose.waitUntil(10_000) {
                    val px = compose.onNodeWithTag("fit").captureToImage().toPixelMap()
                    val first = px[if (tall) px.width/2 else px.width/16, if (tall) px.height/16 else px.height/2]
                    val last = px[if (tall) px.width/2 else px.width*15/16, if (tall) px.height*15/16 else px.height/2]
                    val bar = px[px.width/16, px.height/16]
                    first.red > .9f && first.green < .15f && last.green > .9f && last.red < .15f && abs(bar.red - bar.green) < .2f
                }
            }
        } finally { dir.deleteRecursively() }
    }

    private fun findPlayingVideo(v: View): VideoView? = if (v is VideoView && v.isPlaying) v else if (v is ViewGroup)
        (0 until v.childCount).firstNotNullOfOrNull { findPlayingVideo(v.getChildAt(it)) } else null

    @Test fun demoVideoDoesNotStealAudioFocus() {
        val dir = File(app.cacheDir, "audio-focus-${UUID.randomUUID()}")
        val repo = isolate(dir)
        val catalog = SmartWorkoutCatalog.load { name -> app.assets.open(name).bufferedReader().use { it.readText() } }
        val exercise = runBlocking {
            catalog.list().asSequence()
                .filter { "STRENGTH" in it.categories }
                .mapNotNull { catalog.exercise(it.sourceId, "strength") }
                .first { repo.exercisePreview(it.id, null).demo != null }
        }
        val audioManager = app.getSystemService(AudioManager::class.java)
        val focusLost = AtomicBoolean(false)
        val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setOnAudioFocusChangeListener({ change ->
                if (change < 0) focusLost.set(true)
            }, Handler(Looper.getMainLooper()))
            .build()
        fun waitPlaying() {
            compose.waitUntil(30_000) {
                compose.runOnUiThread {
                    val playing = findPlayingVideo(compose.activity.window.decorView)
                    playing != null && playing.currentPosition > 0
                }
            }
            SystemClock.sleep(300)
            compose.runOnIdle {}
        }
        try {
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, audioManager.requestAudioFocus(focusRequest))
            compose.setContent {
                ExerciseCardImage(exercise, AppData(), repo, Modifier.size(112.dp, 106.dp))
            }
            waitPlaying()
            assertFalse("首次播放动作示范视频不应抢占后台音乐的音频焦点", focusLost.get())

            // 模拟切到后台再切回应用，验证 Surface 重建与 ON_RESUME 恢复播放时同样不抢占音频焦点。
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            waitPlaying()
            assertFalse("切回应用恢复播放动作示范视频不应抢占后台音乐的音频焦点", focusLost.get())
        } finally {
            audioManager.abandonAudioFocusRequest(focusRequest)
            dir.deleteRecursively()
        }
    }

    /** Opt-in: real public original; the second open uses a new repository with an unreachable proxy. */
    @Test fun smallDemoNeedsNoDownloadAndOriginalReopensOffline() {
        val source = InstrumentationRegistry.getArguments().getString("guideSourceId")
        assumeTrue(app.packageName.endsWith(".e2e") && source != null && Build.VERSION.SDK_INT >= 29)
        val id = requireNotNull(source)
        val dir = File(app.cacheDir, "preview-${UUID.randomUUID()}")
        val old = ProxySelector.getDefault()
        val allowSource = AtomicBoolean(false)
        val selected = SmartWorkoutCatalog.load { name -> app.assets.open(name).bufferedReader().use { it.readText() } }
        val exercise = requireNotNull(selected.exerciseDocument(id, "strength")).value<Exercise>()
        val host = URI(requireNotNull(selected.guide(id)?.videoUrl)).host
        val direct = InstrumentationRegistry.getArguments().getString("guideProxy") == "direct"
        val connection = object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> = when {
                uri.host != host -> old.select(uri)
                !allowSource.get() -> listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1)))
                direct -> listOf(Proxy.NO_PROXY)
                else -> old.select(uri)
            }
            override fun connectFailed(uri: URI, addr: SocketAddress, error: IOException) = Unit
        }
        fun movie(minWidth: Int, maxWidth: Int) {
            compose.waitUntil(45_000) {
                compose.runOnUiThread {
                    WindowInspector.getGlobalWindowViews().mapNotNull(::findPlayingVideo).any { player ->
                        player.width in minWidth..maxWidth && abs(player.width * 9 - player.height * 16) <= 16 && player.currentPosition > 0
                    }
                }
            }
        }
        try {
            ProxySelector.setDefault(connection)
            val instance = mutableStateOf(isolate(dir))
            compose.setContent { key(instance.value) { ExerciseCardImage(exercise, AppData(), instance.value, Modifier.size(112.dp,106.dp)) } }
            val smallWidth = (112 * app.resources.displayMetrics.density + .5f).toInt()
            movie(smallWidth - 1, smallWidth + 1)
            assertTrue(File(dir,"media").listFiles()!!.isEmpty())
            fun openPreview() {
                val label = "${exercise.name} 动作预览"
                compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription(label)).fetchSemanticsNodes().size == 1 }
                compose.onNodeWithContentDescription(label).performClick()
            }
            openPreview(); movie(smallWidth + 2, Int.MAX_VALUE)
            compose.waitUntil(15_000) { compose.onAllNodes(hasText("重试下载")).fetchSemanticsNodes().isNotEmpty() }
            allowSource.set(true)
            compose.onNodeWithText("重试下载").performClick()
            compose.waitUntil(90_000) {
                val failure = compose.onAllNodes(hasText("教学媒体下载失败", substring = true)).fetchSemanticsNodes()
                assertTrue(failure.firstOrNull()?.config?.getOrElse(SemanticsProperties.Text) { emptyList() }.toString(), failure.isEmpty())
                File(dir,"media").listFiles().orEmpty().any { it.extension == "mp4" }
            }
            val original = File(dir,"media").listFiles()!!.single { it.extension == "mp4" }
            val reader = MediaMetadataRetriever()
            try { reader.setDataSource(original.path); assertEquals("1920", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)); assertEquals("1080", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)) } finally { reader.release() }
            val written = original.lastModified()
            compose.onNodeWithText("关闭").performClick()
            allowSource.set(false)
            compose.runOnIdle { instance.value = isolate(dir) }
            movie(smallWidth - 1, smallWidth + 1)
            openPreview(); movie(smallWidth + 2, Int.MAX_VALUE)
            assertEquals(written, original.lastModified())
        } finally { ProxySelector.setDefault(old); dir.deleteRecursively() }
    }
}
