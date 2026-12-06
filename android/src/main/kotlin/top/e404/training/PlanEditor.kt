package top.e404.training

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import top.e404.training.shared.*

@Composable fun PlanItemEditor(
    original: PlanItem, exercise: Exercise, state: AppData, viewModel: TrainingViewModel,
    positions: List<Pair<Int, String>>, initialPosition: Int,
    onDismiss: () -> Unit, allowMeasurementChange: Boolean = false,
    lockedThrough: Int = -1,
    onSave: (PlanItem, Int) -> Unit
) {
    var draft by rememberSaveable(stateSaver = jsonSaver(PlanItem.serializer())) { mutableStateOf(original) }
    var position by rememberSaveable { mutableStateOf(initialPosition) }
    val measurement = targetMeasurement(draft.sets.firstOrNull(), exercise.measurement)
    var edit by rememberSaveable(stateSaver = jsonSaver(RoundTargetEdit.serializer())) { mutableStateOf(RoundTargetEdit()) }
    val equipment = draft.equipmentId?.let { state.record(Kind.equipment, it)?.value<Equipment>() }
    FormDialog(exercise.name, onDismiss, {
        viewModel.action {
            val revised = edit.applyTo(draft, exercise, equipment)
            require(revised.sets.size > lockedThrough) { "不能移除已有记录的组" }
            onSave(revised, position)
        }
    }) {
        if (positions.size > 1) Choice("加入位置", position, positions, { position = it })
        if (allowMeasurementChange) {
            Choice("该计划动作录入方式", measurement, listOf("reps" to "按次数", "seconds" to "按时长（秒）"), { next ->
                edit = edit.copy(goal = null)
                draft = draft.copy(sets = draft.sets.map { target ->
                    if (next == "seconds") target.copy(reps = null, repsMax = null, seconds = target.seconds ?: exercise.defaultSeconds)
                    else target.copy(reps = target.reps ?: 10, seconds = null)
                })
            })
        }
        PlanTargetForm(draft, exercise, state, viewModel.repository, edit) { edit = it }
        TextInput("动作备注", draft.notes, { draft = draft.copy(notes = it) }, singleLine = false)
    }
}

