package top.e404.training

import androidx.compose.foundation.layout.Arrangement
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import top.e404.training.shared.*
import android.media.RingtoneManager
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Composable private fun PermissionButton(label: String, configured: Boolean, onClick: () -> Unit) {
    if (configured) OutlinedButton(onClick) { Text(label) } else Button(onClick) { Text(label) }
}

@Composable internal fun TimerPermissionSettings(permissionRevision: Int) {
    val context = LocalContext.current
    val preferences = (context.applicationContext as TrainingApplication).preferences
    val choices by preferences.data.collectAsState()
    var changed by remember { mutableIntStateOf(0) }
    val notifications = remember(permissionRevision, changed) { TimerEngine.canNotify(context) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { changed++ }
    fun notificationSettings() = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    val appUri = Uri.fromParts("package", context.packageName, null)
    PermissionButton("通知授权与声音设置", notifications) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            request.launch(Manifest.permission.POST_NOTIFICATIONS)
        else context.startActivity(notificationSettings())
    }
    if (Build.VERSION.SDK_INT >= 31) {
        val exact = remember(permissionRevision) { TimerEngine.canSchedule(context) }
        PermissionButton("定时唤醒", exact) { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, appUri)) }
    }
    val unrestricted = remember(permissionRevision) {
        context.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }
    PermissionButton("应用电池与后台设置", unrestricted || choices.backgroundSettingsVisited) {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri))
        preferences.visitedBackgroundSettings()
    }
    if (Build.VERSION.SDK_INT >= 36) {
        val allowed = remember(permissionRevision, changed) { TimerEngine.canRequestLiveUpdates(context) }
        PermissionButton("流体云（灵动岛）", allowed) {
            val promotion = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            try { context.startActivity(promotion) }
            catch (_: android.content.ActivityNotFoundException) { context.startActivity(notificationSettings()) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun SettingsScreen(viewModel: TrainingViewModel, permissionRevision: Int, preferences: AppPreferences, updates: AppUpdateViewModel) {
    val context = LocalContext.current
    val repository = viewModel.repository
    val connection = remember { repository.vault.load() }
    var url by rememberSaveable { mutableStateOf(connection.url) }
    // token 草稿不进入 SavedState，也不进入业务数据库和备份。
    var token by remember { mutableStateOf(connection.token) }
    var importUri by rememberSaveable { mutableStateOf<String?>(null) }
    var transferMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    var choosingCompleteRestore by rememberSaveable { mutableStateOf(false) }
    var exportFrom by rememberSaveable { mutableStateOf(LocalDate.now(ZoneOffset.ofHours(8)).toString()) }
    var exportTo by rememberSaveable { mutableStateOf(exportFrom) }
    var exportItemNames by rememberSaveable { mutableStateOf(arrayListOf(SelectiveExportItem.training.name)) }
    val exportItems = remember(exportItemNames) { exportItemNames.mapTo(linkedSetOf(), SelectiveExportItem::valueOf) }
    val from = LocalDate.parse(exportFrom)
    val to = LocalDate.parse(exportTo)
    val exportRequest = if (to >= from && exportItems.isNotEmpty()) Triple(from, to, exportItems.toSet()) else null
    val exportFileName = "所选资料-$exportFrom-$exportTo.zip"
    var selectiveExportBusy by remember { mutableStateOf(false) }
    var datePickerTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var awaitingExportFile by rememberSaveable { mutableStateOf(false) }
    var selectiveExportMessage by rememberSaveable { mutableStateOf<String?>(null) }
    fun selectedExportMessage(summary: SelectiveExportSummary): String =
        when {
            summary.online + summary.cached + summary.missing == 0 -> "ZIP 已生成。"
            else -> "ZIP 已生成。健康数据：在线 ${summary.online} 项，缓存 ${summary.cached} 项，不完整 ${summary.partial} 项，缺失 ${summary.missing} 项。"
        }
    suspend fun makeSelectedExport(request: Triple<LocalDate, LocalDate, Set<SelectiveExportItem>>, output: java.io.OutputStream) =
        repository.exportSelected(request.first, request.second, request.third,
            (context.applicationContext as TrainingApplication).database, output)
    val selectiveSave = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val request = exportRequest.takeIf { awaitingExportFile }
        awaitingExportFile = false
        if (uri != null && request != null) viewModel.action {
            selectiveExportBusy = true
            try {
                val summary = requireNotNull(context.contentResolver.openOutputStream(uri)) { "无法创建所选资料 ZIP" }.use { makeSelectedExport(request, it) }
                selectiveExportMessage = selectedExportMessage(summary)
            } finally {
                selectiveExportBusy = false
            }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) viewModel.action {
            requireNotNull(context.contentResolver.openOutputStream(uri)) { "无法创建本机备份文件" }.use { repository.export(it) }
            transferMessage = "已导出本机训练资料；健康数据仅包含已下载缓存，不是完整健康备份。"
        }
    }
    val exportComplete = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) viewModel.action {
            requireNotNull(context.contentResolver.openOutputStream(uri)) { "无法创建完整备份文件" }.use { repository.exportCompleteBackup(it) }
            transferMessage = "已从后端导出完整备份，包含其完整健康资料。"
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> importUri = uri?.toString() }
    val chooseTimerSound = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val uri = result.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            preferences.timerRingtone(uri?.toString() ?: "")
        }
    }
    fun importBackup(uri: String, complete: Boolean, replace: Boolean) {
        importing = true
        viewModel.action {
            try {
                requireNotNull(context.contentResolver.openInputStream(Uri.parse(uri))) { "无法打开所选备份文件" }.use { input ->
                    if (complete) repository.restoreCompleteBackup(input, replace) else repository.import(input, replace)
                }
                transferMessage = if (complete) "完整备份已恢复。" else "本机备份已恢复。"
                importUri = null
                choosingCompleteRestore = false
            } finally {
                importing = false
            }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val choices by preferences.data.collectAsState()
        Card(Modifier.fillMaxWidth()) {
            Choice("深色模式", choices.appearance, Appearance.entries.map { it to it.title }, preferences::appearance, Modifier.padding(14.dp))
        }
        AppUpdateCard(updates)
        InfoCard("计时与系统提醒") {
            var seconds by rememberSaveable { mutableStateOf(choices.restAlertSeconds.toString()) }
            TextInput("休息结束提醒持续时长（秒）", seconds, { input ->
                if (input.isEmpty() || input.all(Char::isDigit) && input.toIntOrNull() != null) {
                    seconds = input
                    input.toIntOrNull()?.let(preferences::restAlertSeconds)
                }
            }, numeric = true, modifier = Modifier.widthIn(max = 200.dp))
            val ringtoneLabel = when {
                choices.timerRingtoneUri.isNullOrEmpty() -> "无声音（仅振动）"
                else -> RingtoneManager.getRingtone(context, Uri.parse(choices.timerRingtoneUri))?.getTitle(context) ?: "已选择的系统铃声"
            }
            Text("到时铃声：$ringtoneLabel")
            OutlinedButton(onClick = {
                chooseTimerSound.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                    putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                    putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "选择提醒铃声")
                    putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                    putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                    putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, choices.timerRingtoneUri?.takeIf { it.isNotEmpty() }?.let(Uri::parse))
                })
            }) { Text("选择提醒铃声") }
            TimerPermissionSettings(permissionRevision)
        }
        InfoCard("自有后端") {
            TextInput("后端地址", url, { url = it }, keyboardType = KeyboardType.Uri)
            OutlinedTextField(value = token, onValueChange = { token = it }, label = { Text("唯一 token") }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false), singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("公网连接使用 HTTPS；离线训练不需要网络。")
            Row {
                Button(onClick = { viewModel.action { repository.saveConnection(BackendConnection(url, token.trim())) } }) { Text("保存连接") }
            }
            TextButton(onClick = { viewModel.action { repository.disconnect(); url = ""; token = "" } }) { Text("断开连接，保留手机资料") }
        }
        InfoCard("导入与导出") {
            Text("本机资料备份的健康内容仅含已下载缓存；后端完整备份包含完整健康资料，在线导出与恢复。")
            Button(onClick = { export.launch("本机资料-${java.time.LocalDate.now(java.time.ZoneOffset.ofHours(8))}.zip") }) { Text("导出本机资料 ZIP") }
            OutlinedButton(onClick = { exportComplete.launch("完整备份-${java.time.LocalDate.now(java.time.ZoneOffset.ofHours(8))}.zip") }) { Text("导出后端完整备份") }
            OutlinedButton(onClick = { import.launch(arrayOf("application/zip", "application/octet-stream")) }, enabled = !importing) { Text("选择 ZIP 导入或恢复") }
            transferMessage?.let { Text(it) }
        }
        InfoCard("按日期导出数据") {
            Text("选择 UTC+8 日期（含首尾日期）和实际需要的项目。健康数据优先读取后端；离线时只包含手机缓存并标明缺失，不会把未知写成零。")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { datePickerTarget = "from" }, modifier = Modifier.weight(1f)) {
                    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        Text("开始日期"); Text(exportFrom, maxLines = 1)
                    }
                }
                OutlinedButton(onClick = { datePickerTarget = "to" }, modifier = Modifier.weight(1f)) {
                    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        Text("结束日期"); Text(exportTo, maxLines = 1)
                    }
                }
            }
            SelectiveExportItem.entries.forEach { item ->
                val checked = item in exportItems
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(value = checked, role = Role.Checkbox) { selected ->
                        exportItemNames = ArrayList(if (selected) exportItemNames + item.name else exportItemNames - item.name)
                    }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(horizontal = 12.dp))
                    Text(item.label)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = exportRequest != null && !selectiveExportBusy, onClick = {
                    awaitingExportFile = true
                    selectiveSave.launch(exportFileName)
                }) { Text("保存 ZIP") }
                OutlinedButton(enabled = exportRequest != null && !selectiveExportBusy, onClick = {
                    val selected = requireNotNull(exportRequest)
                    viewModel.action {
                        selectiveExportBusy = true
                        try {
                            val directory = File(context.cacheDir, "selective-exports")
                            check(directory.isDirectory || directory.mkdirs()) { "无法创建临时导出目录" }
                            val file = File(directory, "export-${System.currentTimeMillis()}.zip")
                            val summary = file.outputStream().use { makeSelectedExport(selected, it) }
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.selective-exports", file, exportFileName)
                            val send = Intent(Intent.ACTION_SEND).setType("application/zip")
                                .putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                .apply { clipData = android.content.ClipData.newUri(context.contentResolver, "所选资料 ZIP", uri) }
                            context.startActivity(Intent.createChooser(send, "分享所选资料 ZIP"))
                            selectiveExportMessage = selectedExportMessage(summary)
                        } finally {
                            selectiveExportBusy = false
                        }
                    }
                }) { Text("分享 ZIP") }
            }
            if (selectiveExportBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            selectiveExportMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
    if (datePickerTarget != null) {
        val target = datePickerTarget!!
        val current = runCatching { LocalDate.parse(if (target == "from") exportFrom else exportTo) }
            .getOrElse { LocalDate.now(ZoneOffset.ofHours(8)) }
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = current.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { datePickerTarget = null },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { millis ->
                        val chosen = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate().toString()
                        if (target == "from") exportFrom = chosen else exportTo = chosen
                    }
                    datePickerTarget = null
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { datePickerTarget = null }) { Text("取消") } }
        ) { DatePicker(state = pickerState) }
    }
    if (importUri != null && !choosingCompleteRestore) {
        val uri = importUri!!
        AlertDialog(
            onDismissRequest = { if (!importing) importUri = null },
            title = { Text("选择导入方式") },
            text = { Text("训练记录合并，计划保留最后修改的版本。完整健康备份需在线恢复。") },
            confirmButton = {
                Column(Modifier.fillMaxWidth()) {
                    TextButton(enabled = !importing, onClick = { choosingCompleteRestore = true }) { Text("在线完整恢复…") }
                    TextButton(enabled = !importing, onClick = { importBackup(uri, complete = false, replace = false) }) { Text("恢复本机备份") }
                    TextButton(enabled = !importing, onClick = { importBackup(uri, complete = false, replace = true) }) { Text("恢复并采用备份中的冲突读数和资料") }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(enabled = !importing, onClick = { importUri = null }) { Text("取消") }
                    }
                }
            }
        )
    }
    if (importUri != null && choosingCompleteRestore) {
        val uri = importUri!!
        AlertDialog(
            onDismissRequest = { if (!importing) choosingCompleteRestore = false },
            title = { Text("在线完整备份恢复") },
            text = { Text("训练记录合并，计划保留最后修改的版本。同一组读数或健康资料不一致时，默认停止恢复。") },
            confirmButton = {
                Column(Modifier.fillMaxWidth()) {
                    TextButton(enabled = !importing, onClick = { importBackup(uri, complete = true, replace = false) }) { Text("恢复完整备份") }
                    TextButton(enabled = !importing, onClick = { importBackup(uri, complete = true, replace = true) }) { Text("恢复并采用备份中的冲突读数和资料") }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(enabled = !importing, onClick = { choosingCompleteRestore = false }) { Text("返回") }
                    }
                }
            }
        )
    }
}

