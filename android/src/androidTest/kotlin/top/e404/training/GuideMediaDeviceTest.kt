package top.e404.training

import android.media.MediaMetadataRetriever
import androidx.test.platform.app.InstrumentationRegistry
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in: exercise the managed phone's real connection to the catalog's public video host. */
class GuideMediaDeviceTest {
    @Test fun recommendedVideoDecodesOnPhone() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TrainingApplication
        val sourceId = InstrumentationRegistry.getArguments().getString("guideSourceId")
        assumeTrue(app.packageName.endsWith(".e2e") && sourceId != null)
        val choice = app.repository.exerciseChoices("strength", emptyMap()).single { it.sourceId == sourceId }
        val guide = app.repository.loadExerciseGuide(choice.exercise.id).guide!!
        val url = requireNotNull(guide.videoUrl)
        val host = URI(url).host
        val original = ProxySelector.getDefault()
        try {
            // Scope direct access to this source and test process; never change the phone's network settings.
            ProxySelector.setDefault(object : ProxySelector() {
                override fun select(uri: URI) = if (uri.host == host) listOf(Proxy.NO_PROXY) else original.select(uri)
                override fun connectFailed(uri: URI, addr: SocketAddress, error: IOException) = original.connectFailed(uri, addr, error)
            })
            val repository = TrainingRepository(app, app.database, app.vault)
            val video = repository.ensureExternalMedia(url, video = true)
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(video.absolutePath)
                val durationMs = requireNotNull(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
                assertTrue(durationMs > 0)
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    val count = requireNotNull(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)).toInt()
                    val first = requireNotNull(reader.getFrameAtIndex(0))
                    try {
                        assertTrue("教学演示应有不同姿势", (1..4).any { part ->
                            val other = requireNotNull(reader.getFrameAtIndex((count - 1) * part / 5))
                            try { !first.sameAs(other) } finally { other.recycle() }
                        })
                    } finally { first.recycle() }
                } else {
                    val frame = requireNotNull(reader.getFrameAtTime(0))
                    try { assertTrue(frame.width > 0 && frame.height > 0) } finally { frame.recycle() }
                }
            } finally { reader.release() }
        } finally { ProxySelector.setDefault(original) }
    }
}
