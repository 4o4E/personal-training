package top.e404.training

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import top.e404.training.shared.wireJson
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

@Serializable
internal data class AppRelease(val version: String, val versionCode: Int, val apk: String, val bytes: Long, val sha256: String, val notes: String)

private data class DownloadProgress(val fraction: Float?, val ready: Boolean)

/** 更新只使用公开 Release；不访问训练资料，也不携带后端 token。系统下载独立于设置页面生命周期。 */
private class AppUpdater(private val context: Context, private val repository: String) {
    private val preferences = context.getSharedPreferences("application-update", Context.MODE_PRIVATE)
    private val downloads = context.getSystemService(DownloadManager::class.java)
    private val downloadId: Long get() = preferences.getLong("download", -1)

    private fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("User-Agent", "PersonalTraining/${BuildConfig.VERSION_NAME}")
        try {
            check(connection.responseCode in 200..299) { "GitHub 请求失败：HTTP ${connection.responseCode}" }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally { connection.disconnect() }
    }

    fun checkRelease(latestApi: String): AppRelease {
        val release = wireJson.parseToJsonElement(get(latestApi)).jsonObject
        val asset = release.getValue("assets").jsonArray.single { it.jsonObject.getValue("name").jsonPrimitive.content == "update.json" }.jsonObject
        return wireJson.decodeFromString(get(asset.getValue("browser_download_url").jsonPrimitive.content))
    }

    private fun file(release: AppRelease) = File(context.getExternalFilesDir("updates"), "update-${release.versionCode}.apk")

    fun startOrReuseDownload(release: AppRelease) {
        val saved = preferences.getString("release", null)?.let { wireJson.decodeFromString<AppRelease>(it) }
        if (saved?.versionCode == release.versionCode && saved.sha256 == release.sha256 && progress() != null) return
        discardDownload()
        val destination = file(release)
        check(destination.parentFile!!.isDirectory || destination.parentFile!!.mkdirs()) { "无法创建更新目录" }
        if (destination.exists()) check(destination.delete()) { "无法清理旧安装包" }
        val request = DownloadManager.Request(Uri.parse("$repository/releases/download/v${release.version}/${release.apk}"))
            .setTitle("个人训练 ${release.version}")
            .setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationUri(Uri.fromFile(destination))
        val id = downloads.enqueue(request)
        check(preferences.edit().putLong("download", id).putString("release", wireJson.encodeToString(release)).commit()) { "无法保存更新任务" }
    }

    fun discardDownload() {
        if (downloadId != -1L) downloads.remove(downloadId)
        preferences.edit().remove("download").remove("release").apply()
    }

    fun progress(): DownloadProgress? = downloads.query(DownloadManager.Query().setFilterById(downloadId)).use { cursor ->
        if (!cursor.moveToFirst()) return null
        val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
        if (status == DownloadManager.STATUS_FAILED) return null
        val received = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
        val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
        return DownloadProgress(if (total > 0) (received.toFloat() / total).coerceIn(0f, 1f) else null, status == DownloadManager.STATUS_SUCCESSFUL)
    }

    @Suppress("DEPRECATION")
    fun verify(release: AppRelease): File {
        val apk = file(release)
        check(apk.length() == release.bytes) { "安装包下载不完整，请重新下载" }
        val digest = MessageDigest.getInstance("SHA-256")
        apk.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } == release.sha256) { "安装包校验失败，请重新下载" }
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = checkNotNull(context.packageManager.getPackageArchiveInfo(apk.absolutePath, flags)) { "无法读取安装包" }
        val installed = context.packageManager.getPackageInfo(context.packageName, flags)
        val versionCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
        check(archive.packageName == context.packageName && archive.versionName == release.version && versionCode == release.versionCode.toLong() && versionCode > BuildConfig.VERSION_CODE) { "安装包身份或版本不符" }
        val newSigners = if (Build.VERSION.SDK_INT >= 28) archive.signingInfo!!.apkContentsSigners else archive.signatures!!
        val currentSigners = if (Build.VERSION.SDK_INT >= 28) installed.signingInfo!!.apkContentsSigners else installed.signatures!!
        check(newSigners.contentEquals(currentSigners)) { "安装包签名与当前应用不一致" }
        return apk
    }

    @Suppress("DEPRECATION")
    fun installerIntent(apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        return Intent(Intent.ACTION_INSTALL_PACKAGE, uri)
            .putExtra(Intent.EXTRA_RETURN_RESULT, true)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

internal class AppUpdateViewModel(
    private val repository: String = "https://github.com/4o4E/personal-training",
    private val latestApi: String = "https://api.github.com/repos/4o4E/personal-training/releases/latest",
) : ViewModel() {
    sealed interface Prompt {
        val release: AppRelease
        data class Offer(override val release: AppRelease, val error: String? = null) : Prompt
        data class Downloading(override val release: AppRelease, val fraction: Float? = null, val verifying: Boolean = false) : Prompt
        data class Handoff(override val release: AppRelease, val apk: File, val step: Step = Step.Ready) : Prompt
    }

    enum class Step { Ready, Permission, Installer }

    var prompt by mutableStateOf<Prompt?>(null)
        private set
    var checking by mutableStateOf(false)
        private set
    var latestVersion by mutableStateOf<String?>(null)
        private set
    private var foreground = false
    private var installJob: Job? = null
    private var installOnResult = false

    fun onForeground(context: Context) {
        if (foreground) return
        foreground = true
        check(context)
    }

    fun onBackground() {
        foreground = false
    }

    fun check(context: Context, oneClick: Boolean = false) {
        if (prompt != null && prompt !is Prompt.Offer) return
        if (oneClick) installOnResult = true
        if (checking) return
        prompt = null
        checking = true
        viewModelScope.launch {
            try {
                val latest = withContext(Dispatchers.IO) { AppUpdater(context, repository).checkRelease(latestApi) }
                val candidate = latest.takeIf { it.versionCode > BuildConfig.VERSION_CODE }
                latestVersion = latest.version
                if (candidate == null) {
                    if (installOnResult) Toast.makeText(context, "已是最新版本", Toast.LENGTH_SHORT).show()
                } else if (installOnResult) startInstall(context, candidate)
                else prompt = Prompt.Offer(candidate)
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { Toast.makeText(context, "检查更新失败：${error.message ?: "无法连接 GitHub"}", Toast.LENGTH_SHORT).show() }
            finally { checking = false; installOnResult = false }
        }
    }

    fun dismiss() {
        when (prompt) {
            is Prompt.Downloading -> installJob?.cancel()
            is Prompt.Offer -> Unit
            else -> return
        }
        prompt = null
    }

    fun install(context: Context) {
        val offer = prompt as? Prompt.Offer ?: return
        if (checking) return
        startInstall(context, offer.release)
    }

    private fun startInstall(context: Context, release: AppRelease) {
        prompt = Prompt.Downloading(release)
        val previous = installJob
        installJob = viewModelScope.launch {
            previous?.join()
            val updater = AppUpdater(context, repository)
            try {
                withContext(Dispatchers.IO) { updater.startOrReuseDownload(release) }
                while (true) {
                    val current = withContext(Dispatchers.IO) { updater.progress() }
                    checkNotNull(current) { "下载失败或已中断，请重试" }
                    if (current.ready) break
                    prompt = Prompt.Downloading(release, current.fraction)
                    delay(750)
                }
                prompt = Prompt.Downloading(release, verifying = true)
                val apk = withContext(Dispatchers.IO) {
                    try {
                        updater.verify(release)
                    } catch (error: Exception) {
                        updater.discardDownload()
                        throw error
                    }
                }
                prompt = Prompt.Handoff(release, apk)
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { prompt = Prompt.Offer(release, error.message ?: "无法准备安装包") }
        }
    }

    fun launchInstaller(context: Context, launch: (Intent) -> Unit) {
        val handoff = prompt as? Prompt.Handoff ?: return
        if (handoff.step != Step.Ready) return
        try {
            if (context.packageManager.canRequestPackageInstalls()) {
                prompt = handoff.copy(step = Step.Installer)
                launch(AppUpdater(context, repository).installerIntent(handoff.apk))
            } else {
                prompt = handoff.copy(step = Step.Permission)
                launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            }
        } catch (error: Exception) {
            prompt = Prompt.Offer(handoff.release, error.message ?: "无法打开系统安装界面")
        }
    }

    fun onInstallerResult(context: Context) {
        val handoff = prompt as? Prompt.Handoff ?: return
        prompt = when (handoff.step) {
            Step.Permission -> if (context.packageManager.canRequestPackageInstalls()) handoff.copy(step = Step.Ready)
                else Prompt.Offer(handoff.release, "未允许安装应用，可重试或取消")
            Step.Installer -> null
            Step.Ready -> return
        }
        // 系统结果可能早于 onResume；授权或取消返回仍属于同一次打开。
        foreground = true
    }
}

@Composable
internal fun AppUpdatePrompt(updates: AppUpdateViewModel) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        updates.onInstallerResult(context)
    }
    when (val prompt = updates.prompt) {
        is AppUpdateViewModel.Prompt.Offer -> AlertDialog(
            onDismissRequest = updates::dismiss,
            title = { Text("发现新版本 ${prompt.release.version}") },
            text = {
                Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (prompt.release.notes.isNotBlank()) Text(prompt.release.notes)
                    prompt.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { TextButton(enabled = !updates.checking, onClick = { updates.install(context) }) { Text("安装更新") } },
            dismissButton = { TextButton(onClick = updates::dismiss) { Text("取消") } },
        )
        is AppUpdateViewModel.Prompt.Downloading -> AlertDialog(
            onDismissRequest = updates::dismiss,
            title = { Text(if (prompt.verifying) "正在校验安装包" else "正在下载 ${prompt.release.version}") },
            text = {
                val progress = prompt.fraction
                if (progress == null) LinearProgressIndicator() else LinearProgressIndicator(progress = { progress })
            },
            confirmButton = { TextButton(onClick = updates::dismiss) { Text("稍后安装") } },
        )
        is AppUpdateViewModel.Prompt.Handoff -> if (prompt.step == AppUpdateViewModel.Step.Ready) {
            LaunchedEffect(lifecycle, prompt) {
                lifecycle.withResumed { updates.launchInstaller(context) { launcher.launch(it) } }
            }
        }
        null -> Unit
    }
}

@Composable
internal fun AppUpdateCard(updates: AppUpdateViewModel) {
    val context = LocalContext.current.applicationContext
    InfoCard("应用更新") {
        Text("当前版本 ${BuildConfig.VERSION_NAME}　最新版本 ${updates.latestVersion ?: "—"}")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !updates.checking && updates.prompt == null, onClick = { updates.check(context) }) {
                Text(if (updates.checking) "正在检查" else "检查更新")
            }
            Button(enabled = updates.prompt == null, onClick = { updates.check(context, oneClick = true) }) { Text("一键更新") }
        }
    }
}
