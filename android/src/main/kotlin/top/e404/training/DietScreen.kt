package top.e404.training

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import kotlinx.serialization.builtins.nullable
import top.e404.training.shared.*
import java.io.File
import java.time.*

private val dietZone = ZoneOffset.ofHours(8)
private fun chooseDay(context: Context, day: LocalDate, picked: (LocalDate) -> Unit) {
    DatePickerDialog(context, { _, y, m, d -> picked(LocalDate.of(y, m + 1, d)) }, day.year, day.monthValue - 1, day.dayOfMonth).show()
}

@Composable internal fun DietScreen(state: AppData, today: LocalDate, vm: TrainingViewModel) {
    var dayText by rememberSaveable(today.toString()) { mutableStateOf(today.toString()) }
    val date = LocalDate.parse(dayText)
    val context = LocalContext.current
    var editing by rememberSaveable(stateSaver = jsonSaver(Document.serializer().nullable)) { mutableStateOf<Document?>(null) }
    var removing by remember { mutableStateOf<Document?>(null) }
    LaunchedEffect(date) { vm.refreshHealthDays(date, date); vm.refreshBasal(date) }
    val day = state.health.days.firstOrNull { it.localDate == dayText }
    val basal = state.health.basalByDate[dayText]
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row { TextButton({ dayText = date.minusDays(1).toString() }) { Text("前一天") }; OutlinedButton({ chooseDay(context, date) { dayText = it.toString() } }) { Text(dayText) }; TextButton({ dayText = date.plusDays(1).toString() }) { Text("后一天") } }
        InfoCard("小米健康") {
            Text("基础代谢：" + (basal?.kcal?.let { "${numericText(it)} kcal（${basal.date}）" } ?: "未取得"))
            Text("活动消耗：" + day.activityEnergyText())
        }
        Button({ val id = newId(); editing = document(Kind.diet, id, DietEntry(id, dayText, date.atTime(LocalTime.now(dietZone)).toInstant(dietZone).toEpochMilli())) }) { Text("记录饮食") }
        DietDay(dayText, state, vm, onEdit = { editing = it }, onDelete = { removing = it })
    }
    editing?.let { doc -> DietEditor(doc, state, vm) { editing = null } }
    removing?.let { doc -> AlertDialog(onDismissRequest = { removing = null }, title = { Text("删除这条饮食记录？") }, confirmButton = { TextButton({ vm.action { vm.repository.remove(doc); removing = null } }) { Text("删除") } }, dismissButton = { TextButton({ removing = null }) { Text("取消") } }) }
}

internal fun HealthDaySummary?.activityEnergyText() = this?.calorieMinutesKcal?.let { "${numericText(it)} kcal（分钟热量）" }
    ?: this?.stepCaloriesKcal?.let { "${numericText(it)} kcal（步数热量）" } ?: "未取得"

@Composable internal fun DietDay(date: String, state: AppData, vm: TrainingViewModel, onEdit: ((Document) -> Unit)? = null, onDelete: ((Document) -> Unit)? = null) {
    val entries = remember(state.documents[Kind.diet], date) { state.records(Kind.diet).asSequence().filter { it.data["localDate"] == kotlinx.serialization.json.JsonPrimitive(date) }.map { it to it.value<DietEntry>() }.sortedByDescending { it.second.recordedAt }.toList() }
    val (sum, missing) = remember(entries) {
        var total = 0.0
        var unknown = 0
        entries.forEach { (_, entry) -> val kcal = entry.caloriesKcal; if (kcal == null) unknown++ else total += kcal }
        total to unknown
    }
    var preview by remember { mutableStateOf<Media?>(null) }
    InfoCard("饮食记录") {
        if (entries.isEmpty()) Text("当天没有饮食记录") else {
            Text(if (missing == entries.size) "未填热量" else "已记摄入 ${numericText(sum)} kcal")
            if (missing > 0) Text("另有 $missing 条未填热量")
        }
        for ((doc, entry) in entries) {
            HorizontalDivider(); Text(localDateTime(entry.recordedAt).substringAfter(' ') + " · " + (entry.caloriesKcal?.let { "${numericText(it)} kcal" } ?: "未填热量"))
            if (entry.text.isNotBlank()) Text(entry.text)
            if (entry.notes.isNotBlank()) Text(entry.notes)
            if (entry.mediaIds.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState())) {
                entry.mediaIds.forEach { id -> state.record(Kind.media, id)?.value<Media>()?.let { m -> MediaImage(m, vm.repository, Modifier.size(80.dp).clickable { preview = m }) } }
            }
            if (onEdit != null && onDelete != null) Row { TextButton({ onEdit(doc) }) { Text("编辑") }; TextButton({ onDelete(doc) }) { Text("删除") } }
        }
    }
    preview?.let { m -> FormDialog(m.name, { preview = null }) { MediaImage(m, vm.repository, Modifier.fillMaxWidth().height(420.dp)) } }
}

@Composable private fun DietEditor(original: Document, state: AppData, vm: TrainingViewModel, close: () -> Unit) {
    val context = LocalContext.current
    var draft by rememberSaveable(original.id, stateSaver = jsonSaver(DietEntry.serializer())) { mutableStateOf(original.value<DietEntry>()) }
    var kcal by rememberSaveable(original.id) { mutableStateOf(draft.caloriesKcal?.let(::numericText).orEmpty()) }
    var added by rememberSaveable(original.id) { mutableStateOf(arrayListOf<String>()) }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    fun releaseCameraFiles() { added.map(Uri::parse).filter { it.scheme == "file" }.forEach { it.path?.let { p -> File(p).delete() } } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris -> added = ArrayList((added + uris.map(Uri::toString)).distinct()) }
    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> cameraPath?.let { path -> if (ok) added = ArrayList(added + Uri.fromFile(File(path)).toString()) else File(path).delete() }; cameraPath = null }
    val at = Instant.ofEpochMilli(draft.recordedAt).atOffset(dietZone)
    fun setTime(day: LocalDate, time: LocalTime) { draft = draft.copy(localDate = day.toString(), recordedAt = day.atTime(time).toInstant(dietZone).toEpochMilli()) }
    FormDialog("饮食记录", { if (!saving) { releaseCameraFiles(); close() } }, onSave = if (saving) null else ({
        saving = true
        vm.action { try {
            val value = kcal.trim().takeIf { it.isNotEmpty() }?.let { doubleInput(it, "热量").also { n -> require(n.isFinite() && n >= 0) { "热量必须是非负有限数值" } } }
            require(draft.text.isNotBlank() || draft.mediaIds.isNotEmpty() || added.isNotEmpty()) { "请填写说明或添加照片" }
            vm.repository.saveMeal(draft.copy(caloriesKcal = value), added.map(Uri::parse), original)
            releaseCameraFiles(); close()
        } finally { saving = false } }
    })) {
        Row { TextButton({ chooseDay(context, at.toLocalDate()) { setTime(it, at.toLocalTime()) } }) { Text(draft.localDate) }; TextButton({ TimePickerDialog(context, { _, h, m -> setTime(at.toLocalDate(), LocalTime.of(h, m)) }, at.hour, at.minute, true).show() }) { Text(localDateTime(draft.recordedAt).substringAfter(' ')) } }
        TextInput("饮食说明", draft.text, { draft = draft.copy(text = it) }, singleLine = false)
        TextInput("热量（kcal，选填）", kcal, { kcal = it }, numeric = true)
        Row { OutlinedButton({ pick.launch("image/*") }, enabled = !saving) { Text("从相册选图") }; OutlinedButton({
            val dir = File(context.cacheDir, "meal-camera").apply { mkdirs() }; val file = File.createTempFile("meal-", ".jpg", dir)
            cameraPath = file.absolutePath
            try { take.launch(FileProvider.getUriForFile(context, "${context.packageName}.meal-camera", file)) }
            catch (e: android.content.ActivityNotFoundException) { file.delete(); cameraPath = null; vm.action { throw IllegalArgumentException("设备没有可用的相机应用", e) } }
        }, enabled = !saving) { Text("拍照") } }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            draft.mediaIds.forEach { id -> Column { state.record(Kind.media, id)?.value<Media>()?.let { MediaImage(it, vm.repository, Modifier.size(80.dp)) }; TextButton({ draft = draft.copy(mediaIds = draft.mediaIds - id) }) { Text("移除") } } }
            added.forEach { uri -> Column { AsyncImage(Uri.parse(uri), "已选照片", Modifier.size(80.dp)); TextButton({ added = ArrayList(added - uri); val u = Uri.parse(uri); if (u.scheme == "file") u.path?.let { File(it).delete() } }) { Text("移除") } } }
        }
    }
}

class MealCameraProvider : FileProvider()
