package top.e404.training

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import top.e404.training.shared.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/** Run against a fresh private backend; test credentials are supplied at invocation only. */
class DietDeviceTest {
    @Test fun offlinePhotosSyncAndConflict() = runBlocking {
        val instr = InstrumentationRegistry.getInstrumentation()
        val app = instr.targetContext.applicationContext as TrainingApplication
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(app.packageName.endsWith(".e2e") && args.containsKey("dietTestUrl"))
        val url = args.getString("dietTestUrl")!!; val token = args.getString("dietTestToken")!!
        check(!app.vault.load().configured)
        // Only this test process contacts the isolated LAN backend directly. Leave the device proxy untouched.
        val priorProxy = java.net.ProxySelector.getDefault()
        val testHost = URL(url).host
        java.net.ProxySelector.setDefault(object : java.net.ProxySelector() {
            override fun select(uri: java.net.URI) = if (uri.host == testHost) listOf(java.net.Proxy.NO_PROXY) else priorProxy.select(uri)
            override fun connectFailed(uri: java.net.URI, address: java.net.SocketAddress, error: java.io.IOException) = priorProxy.connectFailed(uri, address, error)
        })
        val repo = TrainingRepository(app, app.database, app.vault)
        fun request(path: String, body: String? = null): ByteArray {
            val c = URL(url + path).openConnection() as HttpURLConnection
            c.setRequestProperty("Authorization", "Bearer $token"); c.connectTimeout = 8000; c.readTimeout = 20000
            return try { if (body != null) { c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type","application/json"); c.outputStream.use { it.write(body.toByteArray()) } }; check(c.responseCode in 200..299) { "Test API HTTP ${c.responseCode}" }; c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
        }
        val now = System.currentTimeMillis(); val id = UUID.randomUUID().toString(); val day = Instant.ofEpochMilli(now).atOffset(ZoneOffset.ofHours(8)).toLocalDate().toString()
        val entry = DietEntry(id,day,now); val original = document(Kind.diet,id,entry)
        val folder = File(app.cacheDir,"device-test-$id").apply { mkdirs() }
        try {
            val uris = listOf(Color.RED,Color.BLUE).mapIndexed { i, color ->
                val f = File(folder,"$i.png"); val b = Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888); b.eraseColor(color); f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }; b.recycle(); Uri.fromFile(f)
            }
            repo.saveMeal(entry, uris, original)
            val cold = TrainingRepository(app,app.database,app.vault); cold.initialize(triggerStartupSync=false)
            val meal = cold.data.value.record(Kind.diet,id)!!.value<DietEntry>(); assertNull(meal.caloriesKcal); assertEquals(2,meal.mediaIds.size)
            val media = meal.mediaIds.map { cold.data.value.record(Kind.media,it)!!.value<Media>() }
            fun checkImages(pixels:List<Int>) { assertTrue(Color.red(pixels[0])>220 && Color.blue(pixels[0])<30); assertTrue(Color.blue(pixels[1])>220 && Color.red(pixels[1])<30) }
            checkImages(media.map { BitmapFactory.decodeFile((cold.mediaModel(it) as File).path).getPixel(0,0) })
            media.forEachIndexed { i,m -> assertArrayEquals(File(folder,"$i.png").readBytes(), (cold.mediaModel(m) as File).readBytes()) }
            val connection = BackendConnection(url,token); repo.saveConnection(connection); repo.sync()
            fun remote() = wireJson.decodeFromString<Document>(request("/v1/documents/diet/$id").decodeToString())
            val synced = remote(); assertEquals(meal,synced.value<DietEntry>())
            checkImages(media.mapIndexed { i,m -> val b=request("/v1/files/${m.fileName}");assertArrayEquals(File(folder,"$i.png").readBytes(),b);BitmapFactory.decodeByteArray(b,0,b.size).getPixel(0,0) })
            repo.disconnect(); val remoteChange=document(Kind.diet,id,meal.copy(caloriesKcal=210.0)); request("/v1/sync",wireJson.encodeToString(SyncRequest(mutations=listOf(Mutation(remoteChange,synced.revision)))))
            repo.saveMeal(meal.copy(caloriesKcal=0.0),emptyList(),synced)
            repo.saveConnection(connection); repo.sync(); assertEquals(210.0,repo.data.value.conflicts.single { it.local.id==id }.remote.value<DietEntry>().caloriesKcal!!,0.0)
            repo.resolveConflict(Kind.diet,id,true);repo.sync();assertEquals(0.0,remote().value<DietEntry>().caloriesKcal!!,0.0)
        } finally { try { repo.disconnect(); folder.deleteRecursively() } finally { java.net.ProxySelector.setDefault(priorProxy) } }
        Unit
    }
}
