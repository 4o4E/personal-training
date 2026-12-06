package top.e404.training

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.unit.dp
import top.e404.training.shared.*

@Composable fun SetEditor(
    original: SetTarget, exercise: Exercise, equipment: Equipment?,
    viewModel: TrainingViewModel, onDismiss: () -> Unit, onSave: (SetTarget) -> Unit
) {
    var reps by rememberSaveable { mutableStateOf(original.reps?.toString() ?: "") }
    var seconds by rememberSaveable { mutableStateOf(original.seconds?.toString() ?: "") }
    var rest by rememberSaveable { mutableStateOf(original.restSeconds.toString()) }
    var weight by rememberSaveable { mutableStateOf(original.load?.let { numericText(it.value) } ?: "0") }
    var unit by rememberSaveable { mutableStateOf(original.load?.unit ?: equipment?.unit ?: "kg") }
    val meaning = original.load?.meaning ?: equipment?.meaning ?: "total"
    val mode = original.load?.mode ?: "external"
    val measurement = targetMeasurement(original, exercise.measurement)
    val context = LocalContext.current
    val preferences = remember { (context.applicationContext as TrainingApplication).preferences }
    val choices by preferences.data.collectAsStateWithLifecycle()
    FormDialog("实际完成情况", onDismiss, {
        viewModel.action {
            val load = doubleInput(weight, "重量").takeIf { original.load != null || it != 0.0 }
                ?.let { Load(it, unit, meaning, mode) }
            val target = SetTarget(
                reps = if (measurement == "reps") intInput(reps, "次数") else null,
                seconds = if (measurement == "seconds") intInput(seconds, "时长") else null,
                load = load,
                side = original.side, restSeconds = intInput(rest, "休息秒数")
            )
            checkTarget(target); onSave(target)
        }
    }, confirmLabel = "完成并记录") {
        Text(exercise.name, style = MaterialTheme.typography.titleMedium)
        val timed = measurement == "seconds"
        val key = weightStepKey(exercise.id, equipment?.id, unit)
        WorkoutWeightRocker(weight, { weight = it }, unit, choices.weightSteps[key] ?: 1.0) {
            unit = if (unit == "kg") "lb" else "kg"
        }
        WorkoutRockerInput(if (timed) seconds else reps, { if (timed) seconds = it else reps = it },
            if (timed) "秒" else "次", Modifier.width(92.dp))
        Text("组间休息", style = MaterialTheme.typography.labelMedium)
        WorkoutRockerInput(rest, { rest = it }, "秒", Modifier.width(92.dp), allowZero = true)
    }
}
