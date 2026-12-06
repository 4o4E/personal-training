package top.e404.training

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.unit.dp
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import top.e404.training.shared.*

/** 只统一用户编辑过的字段；来自历史的逐组目标和重量含义原样保留。 */
@Serializable
internal data class RoundTargetEdit(val amount: String? = null, val unit: String? = null, val goal: String? = null,
    val count: String? = null, val rest: String? = null) {
    fun applyTo(item: PlanItem, exercise: Exercise, equipment: Equipment?): PlanItem {
        val first = item.sets.first()
        val timed = targetMeasurement(first, exercise.measurement) == "seconds"
        val size = count?.let { intInput(it, "组数").also { n -> require(n in 1..999) { "每个动作可设 1–999 组" } } } ?: item.sets.size
        val quantity = goal?.let { intInput(it, if (timed) "时长" else "次数") }
        val secondsRest = rest?.let { intInput(it, "组间休息") }
        val weight = amount?.takeIf { it.isNotBlank() }?.let { doubleInput(it, "重量") }
        val weightUnit = unit ?: first.load?.unit ?: equipment?.unit ?: "kg"
        return item.copy(sets = List(size) { i ->
            val old = item.sets.getOrElse(i) { item.sets.last() }
            val load = when {
                amount != null && weight == null -> null
                weight != null -> old.load?.copy(value = weight, unit = weightUnit) ?: Load(weight, weightUnit, equipment?.meaning ?: "total",
                    if (exercise.loadMode == "assistance") "assistance" else "external")
                unit != null -> old.load?.copy(unit = unit)
                else -> old.load
            }
            old.copy(
                reps = if (quantity == null) old.reps else quantity.takeUnless { timed },
                seconds = if (quantity == null) old.seconds else quantity.takeIf { timed },
                repsMax = if (quantity == null) old.repsMax else null, load = load, restSeconds = secondsRest ?: old.restSeconds
            ).also(::checkTarget)
        })
    }
}

/** 编辑器中的动作和分化在整轮保存时一起持久化。 */
@Composable
fun RoundEditorScreen(state: AppData, viewModel: TrainingViewModel, existing: Program?, onDismiss: () -> Unit) {
    val exercises = remember(state.documents[Kind.exercise]) { state.records(Kind.exercise).associate { it.id to it.value<Exercise>() } }
    val muscles = remember(state.documents[Kind.muscle]) { state.records(Kind.muscle).map { it.value<Muscle>() } }
    var program by rememberSaveable(stateSaver = jsonSaver(Program.serializer())) {
        mutableStateOf(existing ?: Program(newId(), "3分化", initialSplitSlots(3, ::newId)))
    }
    val count = program.slots.size
    var step by rememberSaveable { mutableIntStateOf(if (existing == null) 0 else 2) }
    var index by rememberSaveable { mutableIntStateOf(0) }
    var plans by rememberSaveable(stateSaver = jsonSaver(ListSerializer(Plan.serializer()))) {
        val savedPlans = state.records(Kind.plan).map { it.value<Plan>() }
        val sessions = state.records(Kind.session).map { it.value<Session>() }
        mutableStateOf(program.slots.map { slot ->
            existing?.let { resolveTrainingPlan(it, slot, savedPlans, sessions, state.arrangement?.selectedPlans?.get(it.id).orEmpty(),
                java.time.LocalDate.now(java.time.ZoneOffset.ofHours(8))) } ?: Plan(newId(), slot.name, program.id, slot.id)
        })
    }
    var choosingMuscles by rememberSaveable { mutableStateOf<String?>(null) }
    var pickerType by rememberSaveable { mutableStateOf<String?>(null) }
    var replacingId by rememberSaveable { mutableStateOf<String?>(null) }
    var edits by rememberSaveable(stateSaver = jsonSaver(MapSerializer(String.serializer(), RoundTargetEdit.serializer()))) {
        mutableStateOf(emptyMap<String, RoundTargetEdit>())
    }
    var resizeTo by rememberSaveable { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    val current = program
    fun updateSlot(slot: SplitSlot) { program = program.copy(slots = program.slots.map { if (it.id == slot.id) slot else it }) }
    fun updatePlan(plan: Plan) { plans = plans.map { if (it.id == plan.id) plan else it } }
    fun resize(n: Int, confirmed: Boolean = false) {
        if (n == count) return
        val defaults = initialSplitSlots(count) { "" }
        val bySlot = plans.associateBy { it.slotId }
        fun modified(i: Int): Boolean {
            val slot = program.slots[i]
            val plan = bySlot.getValue(slot.id)
            return slot.name != defaults[i].name || slot.muscles != defaults[i].muscles || plan.items.isNotEmpty() || plan.notes.isNotBlank()
        }
        if (!confirmed && (n until count).any(::modified)) { resizeTo = n; return }
        val slots = initialSplitSlots(n, ::newId).mapIndexed { i, preset ->
            if (i < count && modified(i)) program.slots[i] else preset
        }
        plans = slots.map { bySlot[it.id] ?: Plan(newId(), it.name, program.id, it.id) }
        program = program.copy(name = "${n}分化", slots = slots)
    }
    fun save() {
        val round = program
        saving = true
        viewModel.action {
            try {
                val configured = round.copy(slots = round.slots.map { slot ->
                    val plan = plans.single { it.slotId == slot.id }
                    require(plan.items.any { exercises[it.exerciseId]?.type == "strength" }) { "${slot.name}至少需要一个力量动作" }
                    val previous = slot.start
                    val start = if (previous != null && previous.items == plan.items && previous.gymId == plan.gymId && previous.notes == plan.notes) previous else
                        SlotStart(plan.items, plan.gymId, java.time.LocalDate.now(java.time.ZoneOffset.ofHours(8)).toString(), System.currentTimeMillis(), plan.notes)
                    slot.copy(start = start)
                })
                viewModel.repository.saveRound(configured)
                if (existing == null) viewModel.repository.selectProgram(round.id)
                onDismiss()
            } finally { saving = false }
        }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(step, index) { scroll.scrollTo(0) }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (step) {
            0 -> {
                Text("新增分化 · 1 / 3", style = MaterialTheme.typography.labelLarge)
                Text("一轮安排几次训练？", style = MaterialTheme.typography.headlineSmall)
                Text("分化是一轮中的训练顺序，不是每周必须训练的天数。")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { resize(count - 1) }, enabled = count > 1) { Text("−") }
                    Text("${count} 分化", Modifier.padding(12.dp), style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(onClick = { resize(count + 1) }) { Text("＋") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (2..5).forEach { n -> FilterChip(selected = count == n, onClick = { resize(n) }, label = { Text("$n 分化") }) }
                }
                current.slots.forEachIndexed { i, slot ->
                    MuscleRow("${i + 1}. ${slot.name}", slot, muscles) { choosingMuscles = slot.id }
                }
                Button(onClick = { index = 0; step = 1 }, enabled = current.slots.all { it.muscles.isNotEmpty() },
                    modifier = Modifier.fillMaxWidth()) { Text("下一步：安排训练") }
            }
            1 -> {
                val slot = current.slots[index]
                val plan = plans.single { it.slotId == slot.id }
                fun leave(next: () -> Unit) = viewModel.action {
                    if (edits.isNotEmpty()) {
                        updatePlan(plan.copy(items = plan.items.map { item ->
                            edits[item.id]?.applyTo(item, exercises.getValue(item.exerciseId), item.equipmentId?.let { state.record(Kind.equipment, it)?.value<Equipment>() }) ?: item
                        }))
                        edits = emptyMap()
                    }
                    next()
                }
                Text(if (existing == null) "新增分化 · 2 / 3" else "编辑整轮", style = MaterialTheme.typography.labelLarge)
                Text("第 ${index + 1} 项：${slot.name}", style = MaterialTheme.typography.headlineSmall)
                TextInput("训练名称", slot.name, { name ->
                    updateSlot(slot.copy(name = name))
                    if (plan.name == slot.name) updatePlan(plan.copy(name = name))
                })
                MuscleRow("训练部位", slot, muscles) { choosingMuscles = slot.id }
                Text("训练动作 · ${plan.items.size} 个", style = MaterialTheme.typography.titleMedium)
                if (plan.items.isEmpty()) Text("至少选择一个力量动作。", style = MaterialTheme.typography.bodySmall)
                plan.items.forEachIndexed { itemIndex, item ->
                    val exercise = exercises[item.exerciseId]
                    InfoCard("${itemIndex + 1}. ${exercise?.name ?: "动作资料尚未取得"}") {
                        if (exercise != null) {
                            PlanTargetForm(item, exercise, state, viewModel.repository, edits[item.id] ?: RoundTargetEdit()) {
                                edits = edits + (item.id to it)
                            }
                        }
                        Row {
                            TextButton(onClick = { replacingId = item.id; pickerType = exercise?.type ?: "strength" }) { Text("替换") }
                            TextButton(onClick = { updatePlan(plan.copy(items = plan.items.toMutableList().apply { add(itemIndex - 1, removeAt(itemIndex)) })) }, enabled = itemIndex > 0) { Text("上移") }
                            TextButton(onClick = { updatePlan(plan.copy(items = plan.items.toMutableList().apply { add(itemIndex + 1, removeAt(itemIndex)) })) }, enabled = itemIndex < plan.items.lastIndex) { Text("下移") }
                            TextButton(onClick = { updatePlan(plan.copy(items = plan.items.filterNot { it.id == item.id })) }) { Text("移除") }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { replacingId = null; pickerType = "strength" }) { Text("添加动作") }
                    OutlinedButton(onClick = { replacingId = null; pickerType = "stretch" }) { Text("添加拉伸") }
                }
                TextInput("训练备注", plan.notes, { updatePlan(plan.copy(notes = it)) }, singleLine = false)
                if (existing == null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { leave { if (index > 0) index-- else step = 0 } }) { Text("上一步") }
                        Button(onClick = { leave { require(slot.name.isNotBlank() && slot.muscles.isNotEmpty()) { "请填写训练名称并选择部位" }; if (index < current.slots.lastIndex) index++ else step = 2 } }) { Text(if (index < current.slots.lastIndex) "下一项训练" else "查看整轮") }
                    }
                } else Button(onClick = { leave { step = 2 } }) { Text("返回整轮") }
            }
            2 -> {
                Text(if (existing == null) "新增分化 · 3 / 3" else "编辑整轮计划", style = MaterialTheme.typography.labelLarge)
                TextInput("分化方案名称", current.name, { program = current.copy(name = it) })
                Text("按顺序轮换；修改不影响已开始的训练和指定日期安排。", style = MaterialTheme.typography.bodySmall)
                current.slots.forEachIndexed { i, slot ->
                    val plan = plans.single { it.slotId == slot.id }
                    InfoCard("${i + 1}. ${slot.name}") {
                        MuscleRow("训练部位", slot, muscles) { choosingMuscles = slot.id }
                        Text("${plan.items.size} 个动作 · ${plan.items.sumOf { it.sets.size }} 组")
                        Text(plan.items.joinToString("、") { exercises[it.exerciseId]?.name ?: "动作资料尚未取得" }.ifEmpty { "尚未选择动作" }, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { index = i; step = 1 }) { Text("编辑本项") }
                        if (existing != null) Row {
                            TextButton(onClick = { program = current.copy(slots = current.slots.toMutableList().apply { add(i - 1, removeAt(i)) }) }, enabled = i > 0) { Text("上移") }
                            TextButton(onClick = { program = current.copy(slots = current.slots.toMutableList().apply { add(i + 1, removeAt(i)) }) }, enabled = i < current.slots.lastIndex) { Text("下移") }
                            TextButton(onClick = { program = current.copy(slots = current.slots - slot); plans = plans - plan }, enabled = current.slots.size > 1) { Text("移除此项") }
                        }
                    }
                }
                if (existing != null) OutlinedButton(onClick = {
                    val slot = SplitSlot(newId(), "训练${current.slots.size + 1}", emptyList())
                    program = current.copy(slots = current.slots + slot)
                    plans = plans + Plan(newId(), slot.name, current.id, slot.id)
                    index = current.slots.size
                    step = 1
                }) { Text("添加一项训练") }
                if (existing == null) TextButton(onClick = { index = current.slots.lastIndex; step = 1 }) { Text("返回上一项") }
                Button(onClick = ::save, enabled = !saving && current.slots.all { it.name.isNotBlank() && it.muscles.isNotEmpty() } &&
                    plans.all { plan -> plan.items.any { exercises[it.exerciseId]?.type == "strength" } }, modifier = Modifier.fillMaxWidth()) { Text(if (existing == null) "确认保存分化" else "保存修改") }
            }
        }
    }
    current.slots.firstOrNull { it.id == choosingMuscles }?.let { slot ->
        MultiChoiceDialog("选择训练部位", muscles.map { it.id to it.name }, slot.muscles.toSet(), { choosingMuscles = null }) { selected ->
            updateSlot(slot.copy(muscles = selected.toList())); choosingMuscles = null
        }
    }
    if (step == 1) {
        val slot = current.slots[index]
        val plan = plans.single { it.slotId == slot.id }
        pickerType?.let { type ->
            val targets = if (type == "stretch") plan.items.flatMap { exercises[it.exerciseId]?.let { e -> e.muscles + e.secondaryMuscles }.orEmpty() }.toSet() else slot.muscles.toSet()
            ExercisePicker(state, viewModel.repository, targets, type, { pickerType = null; replacingId = null }) { exercise ->
                val old = plan.items.firstOrNull { it.id == replacingId }
                val item = newPlanItem(exercise, state, old?.sets?.size)
                updatePlan(plan.copy(items = if (old == null) plan.items + item else plan.items.map { if (it.id == old.id) item else it }))
                pickerType = null; replacingId = null
            }
        }
    }
    resizeTo?.let { n -> AlertDialog(onDismissRequest = { resizeTo = null },
        title = { Text("移除第 ${n + 1} 项及之后的训练？") },
        confirmButton = { TextButton(onClick = { resizeTo = null; resize(n, confirmed = true) }) { Text("移除") } },
        dismissButton = { TextButton(onClick = { resizeTo = null }) { Text("保留") } })
    }
}

@Composable private fun MuscleRow(title: String, slot: SplitSlot, muscles: List<Muscle>, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium)
            Text(slot.muscles.joinToString("、") { id -> muscles.firstOrNull { it.id == id }?.name ?: id }.ifEmpty { "选择训练部位" },
                color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable internal fun PlanTargetForm(item: PlanItem, exercise: Exercise, state: AppData, repository: TrainingRepository,
    edit: RoundTargetEdit, change: (RoundTargetEdit) -> Unit) {
    val choices by (LocalContext.current.applicationContext as TrainingApplication).preferences.data.collectAsStateWithLifecycle()
    val first = item.sets.first()
    val timed = targetMeasurement(first, exercise.measurement) == "seconds"
    val unit = edit.unit ?: first.load?.unit ?: item.equipmentId?.let { state.record(Kind.equipment, it)?.value<Equipment>()?.unit } ?: "kg"
    if (item.sets.any { it.load != first.load || it.reps != first.reps || it.repsMax != first.repsMax || it.seconds != first.seconds || it.restSeconds != first.restSeconds }) {
        Text("显示首组；修改的字段应用到各组。", style = MaterialTheme.typography.bodySmall)
    }
    WorkoutTargetInputs(edit.amount ?: first.load?.let { numericText(it.value) } ?: "0",
        { change(edit.copy(amount = it)) }, unit, choices.weightSteps[weightStepKey(exercise.id, item.equipmentId, unit)] ?: 1.0,
        { change(edit.copy(unit = if (unit == "kg") "lb" else "kg")) },
        edit.goal ?: (if (timed) first.seconds else first.reps)?.toString().orEmpty(),
        { change(edit.copy(goal = it)) }, timed
    ) { ExerciseCardImage(exercise, state, repository, it, animate = true) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column {
            Text("组数", style = MaterialTheme.typography.labelMedium)
            WorkoutRockerInput(edit.count ?: item.sets.size.toString(), { change(edit.copy(count = it)) }, "组", Modifier.width(92.dp))
        }
        Column {
            Text("组间休息", style = MaterialTheme.typography.labelMedium)
            WorkoutRockerInput(edit.rest ?: first.restSeconds.toString(), { change(edit.copy(rest = it)) }, "秒", Modifier.width(92.dp), allowZero = true)
        }
    }
}
