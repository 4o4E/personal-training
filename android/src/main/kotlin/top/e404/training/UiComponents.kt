package top.e404.training

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import android.media.AudioManager
import android.net.Uri
import android.widget.VideoView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import kotlinx.serialization.KSerializer
import top.e404.training.shared.*

fun <T> jsonSaver(serializer: KSerializer<T>) = Saver<T, String>(save = { wireJson.encodeToString(serializer, it) }, restore = { wireJson.decodeFromString(serializer, it) })
fun numericText(value: Double): String = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
fun intInput(text: String, name: String): Int = text.toIntOrNull() ?: throw IllegalArgumentException("请输入有效的$name")
fun doubleInput(text: String, name: String): Double = text.toDoubleOrNull() ?: throw IllegalArgumentException("请输入有效的$name")

@Composable fun FormDialog(title: String, onDismiss: () -> Unit, onSave: (() -> Unit)? = null, dismissLabel: String = "关闭", dismissOnClickOutside: Boolean = true, scrollKey: Int = 0, confirmLabel: String = "保存", content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(scrollKey) { scroll.scrollTo(0) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = dismissOnClickOutside)) {
        Surface(modifier = Modifier.fillMaxWidth(.96f).fillMaxHeight(.92f), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f).verticalScroll(scroll).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text(dismissLabel) }
                    if (onSave != null) Button(onClick = onSave) { Text(confirmLabel) }
                }
            }
        }
    }
}
@Composable fun TextInput(label: String, value: String, onValueChange: (String) -> Unit, numeric: Boolean = false, singleLine: Boolean = true, modifier: Modifier = Modifier, keyboardType: KeyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text) {
    OutlinedTextField(value, onValueChange, label = { Text(label) }, singleLine = singleLine,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType), modifier = modifier.fillMaxWidth())
}
@Composable fun <T> Choice(label: String, value: T, choices: List<Pair<T, String>>, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) { Text(choices.firstOrNull { it.first == value }?.second ?: "请选择") }
        DropdownMenu(expanded, { expanded = false }, modifier = Modifier.heightIn(max = 340.dp)) {
            choices.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { onSelect(id); expanded = false }) }
        }
    }
}
@Composable fun MultiChoiceDialog(title: String, options: List<Pair<String, String>>, selected: Set<String>, onDismiss: () -> Unit, onSelect: (Set<String>) -> Unit) {
    var chosen by rememberSaveable { mutableStateOf(selected) }
    var query by rememberSaveable { mutableStateOf("") }
    val matching = remember(query, options) { val terms = searchTerms(query); options.filter { terms.matchesName(it.second) } }
    Dialog(onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(.96f).fillMaxHeight(.85f), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                TextInput("搜索", query, { query = it })
                LazyColumn(Modifier.weight(1f)) {
                    items(matching, key = { it.first }) { (id, name) ->
                        Row(Modifier.fillMaxWidth().clickable { chosen = if (id in chosen) chosen - id else chosen + id }.padding(vertical = 4.dp)) {
                            Checkbox(id in chosen, { checked -> chosen = if (checked) chosen + id else chosen - id })
                            Text(name, Modifier.padding(top = 12.dp))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Button(onClick = { onSelect(chosen) }) { Text("确认选择（${chosen.size}）") }
                }
            }
        }
    }
}
@Composable fun InfoCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(title, style = MaterialTheme.typography.titleMedium); content() } }
}
@Composable fun EmptyMessage(text: String) { Text(text, Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }

@Composable fun MediaImage(media: Media, repository: TrainingRepository, modifier: Modifier = Modifier) {
    var loaded by remember(media.fileName) { mutableStateOf(repository.hasMedia(media.fileName)) }
    var failure by remember(media.fileName) { mutableStateOf<String?>(null) }
    var attempt by remember(media.fileName) { mutableIntStateOf(0) }
    LaunchedEffect(media.fileName, loaded, attempt) {
        if (!loaded) {
            try {
                repository.ensureMedia(media)
                loaded = true
                failure = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failure = error.message ?: "下载失败"
            }
        }
    }
    if (loaded) {
        SubcomposeAsyncImage(model = repository.mediaModel(media), contentDescription = media.name,
            modifier = modifier.background(if (media.mimeType == "image/svg+xml") Color(0xFF273E48) else MaterialTheme.colorScheme.surfaceContainerHighest),
            contentScale = ContentScale.Fit,
            loading = { Box(Modifier.padding(24.dp)) { CircularProgressIndicator() } },
            error = { Text("素材无法读取", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) })
    } else if (failure != null) {
        Column(modifier.padding(16.dp)) {
            Text("图解下载失败：$failure", color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { failure = null; attempt++ }) { Text("重试下载") }
        }
    } else {
        Box(modifier.padding(24.dp), contentAlignment = androidx.compose.ui.Alignment.Center) { CircularProgressIndicator() }
    }
}
@Composable
internal fun ExerciseCardImage(
    exercise: Exercise, state: AppData, repository: TrainingRepository,
    modifier: Modifier, animate: Boolean = true
) = key(exercise.id) {
    var detail by remember(exercise.id) { mutableStateOf(false) }
    val media = exercise.mediaIds.firstNotNullOfOrNull { state.record(Kind.media, it)?.value<Media>() }
    val thumb by produceState<ExerciseThumb?>(null, repository, media, detail) {
        if (!detail) value = repository.exercisePreview(exercise.id, media)
    }
    thumb?.let { loaded ->
        val open = { detail = true }
        val previewModifier = modifier.clickable(onClickLabel = "查看${exercise.name}原图", onClick = open)
        when {
            loaded.demo != null -> ExercisePreviewThumb(loaded.demo, exercise.name, modifier, animate && !detail, open)
            loaded.illustration != null -> AsyncImage(loaded.illustration, "${exercise.name}动作图", previewModifier, contentScale = ContentScale.Fit)
            media != null -> MediaImage(media, repository, previewModifier)
            else -> Unit
        }
    }
    if (detail) ExerciseDetail(exercise, state, repository) { detail = false }
}

@Composable private fun ExercisePreviewThumb(stem: String, name: String, modifier: Modifier, animate: Boolean, open: () -> Unit) {
    val context = LocalContext.current
    Box(modifier, contentAlignment = androidx.compose.ui.Alignment.Center) {
        if (animate) {
            val uri = remember(stem, context) { Uri.parse("android.resource://${context.packageName}/raw/$stem") }
            ExerciseVideo(uri, Modifier.fillMaxSize())
        } else {
            AsyncImage("file:///android_asset/exercise-posters/$stem.webp", "$name 动作封面",
                Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        Box(Modifier.matchParentSize().semantics { contentDescription = "$name 动作预览" }
            .clickable(onClickLabel = "查看原片", onClick = open))
    }
}

@Composable private fun CachedExerciseMedia(url: String, video: Boolean, repository: TrainingRepository, preview: ExerciseThumb?) {
    var file by remember(url, video) { mutableStateOf<java.io.File?>(null) }
    var failure by remember(url, video) { mutableStateOf<String?>(null) }
    var attempt by remember(url, video) { mutableIntStateOf(0) }
    LaunchedEffect(url, video, attempt) {
        try {
            file = repository.ensureExternalMedia(url, video)
            failure = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = error.message ?: "下载失败"
        }
    }
    val cached = file
    if (cached != null) {
        if (video) ExerciseVideo(Uri.fromFile(cached), Modifier.fillMaxWidth().height(230.dp))
        else SubcomposeAsyncImage(
            model = cached, contentDescription = "动作教学图片",
            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 280.dp),
            contentScale = ContentScale.Fit,
            loading = { Box(Modifier.fillMaxWidth().padding(24.dp)) { CircularProgressIndicator() } },
            error = { Text("已缓存图片无法读取", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
        )
    } else {
        val context = LocalContext.current
        val demo = preview?.demo
        if (demo != null) ExerciseVideo(Uri.parse("android.resource://${context.packageName}/raw/$demo"), Modifier.fillMaxWidth().height(230.dp))
        else if (preview?.illustration != null) AsyncImage(preview.illustration, "动作图解", Modifier.fillMaxWidth().height(230.dp), contentScale = ContentScale.Fit)
        if (failure != null) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text("教学媒体下载失败：$failure", color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { failure = null; attempt++ }) { Text("重试下载") }
            }
        } else Text(if (video) "正在下载原片…" else "正在下载原图…", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable private fun ExerciseVideo(uri: Uri, modifier: Modifier) = key(uri) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var playbackError by remember { mutableStateOf(false) }
    var prepared by remember { mutableStateOf(false) }
    var ratio by remember { mutableFloatStateOf(16f / 9f) }
    val videoView = remember(context, lifecycleOwner) {
        VideoView(context).apply {
            // 动作示范与教学视频保持静音且不申请音频焦点，避免切回应用或预览动作时暂停后台音乐。
            setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE)
            setVideoURI(uri)
            setOnPreparedListener { player ->
                player.setVolume(0f, 0f)
                if (player.videoWidth > 0 && player.videoHeight > 0) ratio = player.videoWidth.toFloat() / player.videoHeight
                player.isLooping = true
                prepared = true
                if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) start()
            }
            setOnCompletionListener { start() }
            setOnErrorListener { _, _, _ -> playbackError = true; true }
        }
    }
    DisposableEffect(videoView, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> videoView.pause()
                Lifecycle.Event.ON_RESUME -> { if (prepared) videoView.start() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            videoView.stopPlayback()
        }
    }
    BoxWithConstraints(modifier, contentAlignment = androidx.compose.ui.Alignment.Center) {
        val width = minOf(maxWidth, maxHeight * ratio)
        AndroidView(factory = { videoView }, modifier = Modifier.size(width, width / ratio))
        if (playbackError) Text("视频无法播放", color = MaterialTheme.colorScheme.error)
    }
}
private val guideStepPrefix = Regex("""^\s*\d+\s*[.、)）:：]\s*""")
private val guideStepWhitespace = Regex("""\s+""")
private fun guideStepKey(step: String) = guideStepWhitespace.replace(guideStepPrefix.replace(step.trim(), ""), " ")
private fun distinctGuideSteps(steps: List<String>, excluding: List<String> = emptyList()): List<String> {
    val excluded = excluding.mapTo(hashSetOf(), ::guideStepKey)
    return steps.filter(String::isNotBlank).distinctBy(::guideStepKey).filterNot { guideStepKey(it) in excluded }
}


@Composable fun ExerciseDetail(exercise: Exercise, state: AppData, repository: TrainingRepository, onDismiss: () -> Unit) {
    var guideResult by remember(exercise.id) { mutableStateOf<ExerciseGuideResult?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(exercise.id, repository) {
        guideResult = repository.loadExerciseGuide(exercise.id)
    }
    val muscles = remember(state.documents[Kind.muscle]) { state.records(Kind.muscle).associate { val m = it.value<Muscle>(); m.id to m } }
    val tagNames = equipmentNames()
    val current = guideResult
    val guide = current?.guide
    val imageUrl = guide?.imageUrl?.takeIf(String::isNotBlank)
    val videoUrl = guide?.videoUrl?.takeIf(String::isNotBlank)
    val media = exercise.mediaIds.firstNotNullOfOrNull { state.record(Kind.media, it)?.value<Media>() }
    val preview by produceState<ExerciseThumb?>(null, exercise.id, media, repository) { value = repository.exercisePreview(exercise.id, media) }
    FormDialog(exercise.name, onDismiss) {
        Text(when (exercise.type) { "stretch" -> "拉伸动作"; "warmup" -> "准备活动"; else -> "力量训练" }, color = MaterialTheme.colorScheme.primary)
        if (videoUrl != null) CachedExerciseMedia(videoUrl, true, repository, preview)
        else if (imageUrl != null) CachedExerciseMedia(imageUrl, false, repository, preview)
        Text("主要部位：" + exercise.muscles.joinToString("、") { muscles[it]?.name ?: it })
        if (exercise.secondaryMuscles.isNotEmpty()) Text("辅助涉及：" + exercise.secondaryMuscles.joinToString("、") { muscles[it]?.name ?: it })
        Text("器械条件：" + equipmentRequirementText(exercise.equipmentTags, tagNames))
        if (current != null && videoUrl == null && imageUrl == null) exercise.mediaIds.forEach { id -> state.record(Kind.media, id)?.value<Media>()?.let { MediaImage(it, repository, Modifier.fillMaxWidth().height(260.dp)) } }
        Text("执行方式", style = MaterialTheme.typography.titleMedium)
        exercise.instructions.forEachIndexed { index, text -> Text("${index + 1}. $text") }
        if (exercise.unilateral) Text("需要区分左右侧时，请在计划组中分别选择左侧和右侧。")
        if (exercise.notes.isNotBlank()) Text(exercise.notes)
        Text("在线教学", style = MaterialTheme.typography.titleMedium)
        if (guide == null) Text(guideStatusText(current?.status, current?.cached, current?.requestFailure, exercise.name), color = MaterialTheme.colorScheme.onSurfaceVariant)
        else {
            if (current?.cached == true) Text("显示已缓存教学；最新状态：${guideStatusText(current.status, true, current.requestFailure, exercise.name)}")
            Text("来源：${runCatching { Uri.parse(guide.sourceUrl).host }.getOrNull() ?: "在线动作库"}", style = MaterialTheme.typography.bodySmall)
            if (guide.description.isNotBlank()) Text(guide.description)
            distinctGuideSteps(guide.instructions, exercise.instructions).forEachIndexed { index, step -> Text("${index + 1}. $step") }
            guide.tips.forEach { Text("提示：$it") }; guide.mistakes.forEach { Text("常见错误：$it") }
        }
        if (current?.status == ExerciseGuideStatus.requestFailed) TextButton(onClick = {
            scope.launch { guideResult = repository.loadExerciseGuide(exercise.id) }
        }) { Text("重试教学请求") }
    }
}

private fun guideStatusText(status: ExerciseGuideStatus?, cached: Boolean?, failure: String?, label: String): String =
    when (status) {
        ExerciseGuideStatus.unconfigured -> "尚未连接后端${if (cached == true) "；显示本地缓存教学" else ""}。"
        ExerciseGuideStatus.notAssociated -> "没有关联的补充教学。"
        ExerciseGuideStatus.requestFailed -> "教学请求失败${failure?.let { "：$it" } ?: ""}${if (cached == true) "；显示旧缓存" else ""}。"
        ExerciseGuideStatus.available -> "教学资料可用。"
        null -> "正在读取${label}的教学资料…"
    }

@Composable fun equipmentNames(): Map<String, String> {
    val context = LocalContext.current
    return remember(context) { context.assets.open("equipment-tags.json").bufferedReader().use { wireJson.decodeFromString<Map<String, String>>(it.readText()) } }
}
internal fun equipmentRequirementText(equipmentTags: List<String>, names: Map<String, String>): String {
    val unknown = SOURCE_UNKNOWN_EQUIPMENT_TAG in equipmentTags
    val labels = equipmentTags.filterNot { it == SOURCE_UNKNOWN_EQUIPMENT_TAG }.map { names[it] ?: it }
    return when {
        unknown && labels.isNotEmpty() -> "器械条件未知（来源标注：${labels.joinToString("、")}）"
        unknown -> "器械条件未知"
        labels.isEmpty() -> "无需专用器械"
        else -> labels.joinToString("、")
    }
}

@Composable internal fun EquipmentList(missing: Set<String>, mark: (String, Boolean) -> Unit,
    selected: String? = null, onSelect: ((String?) -> Unit)? = null) {
    var query by rememberSaveable { mutableStateOf("") }
    val names = equipmentNames()
    val entries = remember(names, missing, query) {
        val terms = searchTerms(query)
        names.entries.filter { terms.matchesName(it.value) }.sortedBy { it.key in missing }
    }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        TextInput("搜索器械", query, { query = it })
        if (onSelect != null) TextButton(onClick = { onSelect(null) }) { Text("全部器械") }
        LazyColumn {
            items(entries, key = { it.key }) { (tag, name) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    if (onSelect == null) Text(name, Modifier.weight(1f))
                    else TextButton(onClick = { onSelect(tag) }, modifier = Modifier.weight(1f)) { Text(if (tag == selected) "$name · 已选" else name) }
                    TextButton(onClick = { mark(tag, tag !in missing) }, modifier = Modifier.semantics {
                        contentDescription = if (tag in missing) "恢复$name" else "标记${name}缺失"
                    }) { Text(if (tag in missing) "缺失 · 恢复" else "标记缺失") }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable internal fun exerciseLibrary(state: AppData, repository: TrainingRepository, type: String): List<ExerciseChoice>? =
    key(repository, type) {
        val docs = state.documents.getValue(Kind.exercise)
        produceState<List<ExerciseChoice>?>(null, docs) { value = repository.exerciseChoices(type, docs) }.value
    }

@Composable fun ExercisePicker(
    state: AppData, repository: TrainingRepository, initialMuscles: Set<String>,
    type: String?, onDismiss: () -> Unit, onChoose: (Exercise) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var filterMuscles by rememberSaveable { mutableStateOf(initialMuscles) }
    var filterType by rememberSaveable { mutableStateOf(type ?: "strength") }
    var muscleDialog by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Exercise?>(null) }
    var equipmentDialog by rememberSaveable { mutableStateOf(false) }
    var equipmentFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val preferences = (LocalContext.current.applicationContext as TrainingApplication).preferences
    val settings by preferences.data.collectAsStateWithLifecycle()
    val all = exerciseLibrary(state, repository, filterType)
    var error by remember { mutableStateOf<String?>(null) }
    var selecting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val muscles = remember(state.documents[Kind.muscle]) { state.records(Kind.muscle).map { it.value<Muscle>() } }
    val names = equipmentNames()
    val recentIds = remember(state.documents[Kind.session]) { recentExerciseIds(state.records(Kind.session).asSequence().map { it.value<Session>() }) }
    val muscleNames = remember(muscles) { muscles.associate { it.id to it.name } }
    val terms = remember(query) { searchTerms(query) }
    val choices = remember(all, recentIds, filterMuscles, settings.missingEquipment, equipmentFilter, terms, muscleNames, names) {
        pickerChoices(all.orEmpty(), recentIds, filterMuscles, settings.missingEquipment, equipmentFilter, terms, muscleNames, names)
    }
    Dialog(onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(.98f).fillMaxHeight(.95f), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (filterType == "stretch") if (filterMuscles.isEmpty()) "按部位选择拉伸" else "选择对应拉伸" else "选择训练动作", style = MaterialTheme.typography.titleLarge)
                TextInput("搜索动作、部位或器械", query, { query = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (type == null) {
                        FilterChip(filterType == "strength", { filterType = "strength" }, label = { Text("力量训练") })
                        FilterChip(filterType == "warmup", { filterType = "warmup" }, label = { Text("准备活动") })
                        FilterChip(filterType == "stretch", { filterType = "stretch" }, label = { Text("拉伸") })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(filterMuscles.isNotEmpty(), { muscleDialog = true }, label = { Text("部位（${filterMuscles.size}）") })
                    FilterChip(equipmentFilter != null, { equipmentDialog = true }, label = { Text(names[equipmentFilter] ?: "器械") })
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (all == null) item { CircularProgressIndicator() }
                    else if (choices.isEmpty()) item { Text("没有匹配的动作") }
                    items(choices, key = { it.exercise.id }) { choice ->
                        val exercise = choice.exercise
                        Card(Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                ExerciseCardImage(exercise, state, repository, Modifier.size(78.dp), animate = detail == null)
                                Column(Modifier.weight(1f)) {
                                    Text(exercise.name, style = MaterialTheme.typography.titleSmall)
                                    Text(exercise.muscles.joinToString("、") { muscleNames[it] ?: it }, style = MaterialTheme.typography.bodySmall)
                                    val absent = exercise.equipmentTags.any(settings.missingEquipment::contains)
                                    Text(equipmentRequirementText(exercise.equipmentTags, names) + if (absent) " · 器械缺失" else "", style = MaterialTheme.typography.bodySmall)
                                    Row {
                                        TextButton(onClick = { detail = exercise }) { Text("查看教学") }
                                        TextButton(enabled = !selecting, onClick = {
                                            selecting = true
                                            scope.launch {
                                                try { onChoose(repository.selectExercise(choice)) }
                                                catch (e: CancellationException) { throw e }
                                                catch (e: Exception) { error = e.message ?: "无法保存动作" }
                                                finally { selecting = false }
                                            }
                                        }) { Text("选择动作") }
                                    }
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = onDismiss) { Text("返回") }
            }
        }
    }
    if (muscleDialog) MultiChoiceDialog("筛选训练部位", muscles.map { it.id to it.name }, filterMuscles, { muscleDialog = false }) { filterMuscles = it; muscleDialog = false }
    detail?.let { ExerciseDetail(it, state, repository) { detail = null } }
    if (equipmentDialog) Dialog({ equipmentDialog = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(.96f).fillMaxHeight(.85f), shape = MaterialTheme.shapes.large) {
            Column {
                Box(Modifier.weight(1f)) { EquipmentList(settings.missingEquipment, preferences::setEquipmentMissing, equipmentFilter) {
                    equipmentFilter = it; equipmentDialog = false
                } }
                TextButton(onClick = { equipmentDialog = false }) { Text("返回动作") }
            }
        }
    }
}
