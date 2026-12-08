package top.e404.training

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.serialization.builtins.nullable
import top.e404.training.shared.*

private fun Session.positions(excluding: String? = null): List<Pair<Int, String>> {
    val others = items.filterNot { it.id == excluding }
    val names = exercises.associate { it.id to it.name }
    return listOf(0 to "最前面") + others.mapIndexed { i, item -> i + 1 to "${i + 1}. ${names.getValue(item.exerciseId)} 之后" }
}

/** 新增动作属于插入位置所在的训练来源；移动既有动作不改变其来源归属。 */
internal fun Session.insertHistoryItem(item: PlanItem, exercise: Exercise, position: Int): Session {
    val adjacent = items.getOrNull(position - 1) ?: items.firstOrNull()
    return copy(items = items.toMutableList().apply { add(position, item) },
        exercises = if (exercises.any { it.id == exercise.id }) exercises else exercises + exercise,
        sourceRecords = sourceRecords.map { source ->
            if (adjacent?.id in source.itemIds) source.copy(itemIds = source.itemIds + item.id) else source
        })
}

@Composable internal fun HistoryAddItem(session: Session, state: AppData, vm: TrainingViewModel, change: (Session) -> Unit) {
    var choose by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable(stateSaver = jsonSaver(Exercise.serializer().nullable)) { mutableStateOf<Exercise?>(null) }
    TextButton({ choose = true }) { Text("添加动作") }
    if (choose) ExercisePicker(state, vm.repository, emptySet(), null, { choose = false }) { selected = it; choose = false }
    selected?.let { ex ->
        val item = remember(ex.id) { newPlanItem(ex, state) }
        PlanItemEditor(item, ex, state, vm, session.positions(), session.items.size, { selected = null }, allowMeasurementChange = true) { edited, at ->
            change(session.insertHistoryItem(edited, ex, at)); selected = null
        }
    }
}

@Composable internal fun HistoryPlanItem(session: Session, item: PlanItem, exercise: Exercise, state: AppData, vm: TrainingViewModel, change: (Session) -> Unit) {
    var edit by rememberSaveable(item.id) { mutableStateOf(false) }
    val skipped = item.id in session.skippedItems
    Row {
        if (!skipped) TextButton({ edit = true }) { Text("编辑计划") }
        TextButton({ change(session.copy(skippedItems = if (skipped) session.skippedItems - item.id else session.skippedItems + item.id)) }) {
            Text(if (skipped) "恢复到计划" else "移出计划")
        }
    }
    if (edit) {
        val results = session.results.filter { it.itemId == item.id }.associateBy { it.setIndex }
        val last = results.keys.maxOrNull() ?: -1
        // 历史导入可能只有实绩没有目标；仅在用户编辑并保存计划时补出这些组。
        val original = remember(item, session.results) {
            if (item.sets.isNotEmpty() && last < item.sets.size) item else {
                val default = newPlanItem(exercise, state, 1).sets.single()
                item.copy(sets = List(maxOf(1, last + 1, item.sets.size)) { i -> item.sets.getOrNull(i) ?: results[i]?.let { r ->
                    val tail = r.segments.lastOrNull()
                    SetTarget(reps = tail?.reps ?: r.reps, seconds = r.seconds, load = if (tail == null) r.load else tail.load, side = r.side, restSeconds = default.restSeconds)
                } ?: default })
            }
        }
        val position = session.items.indexOfFirst { it.id == item.id }
        PlanItemEditor(original, exercise, state, vm, session.positions(item.id), position, { edit = false },
            allowMeasurementChange = results.isEmpty(), lockedThrough = last) { revised, to ->
            change(session.copy(items = session.items.toMutableList().apply { removeAt(position); add(to, revised) })); edit = false
        }
    }
}
