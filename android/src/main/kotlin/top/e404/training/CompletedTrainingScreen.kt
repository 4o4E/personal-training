package top.e404.training

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.e404.training.shared.*

@Composable
fun CompletedTrainingScreen(session: Session, today: java.time.LocalDate, viewModel: TrainingViewModel) {
    val state by viewModel.repository.data.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Button(onClick = { viewModel.resumeToday(today) }, modifier = Modifier.fillMaxWidth()) { Text("继续训练") }
        }
        items(session.items.filter { item -> item.id !in session.skippedItems || session.results.any { it.itemId == item.id } }, key = { it.id }) { item ->
            val exercise = session.exercises.singleOrNull { it.id == item.exerciseId } ?: return@items
            val results = session.results.filter { it.itemId == item.id }.sortedBy { it.setIndex }
            val complete = item.id !in session.skippedItems && item.sets.isNotEmpty() &&
                item.sets.indices.all { index -> results.binarySearchBy(index) { it.setIndex } >= 0 }
            val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
            val bg = if (complete) {
                if (dark) Color(0xFF1B3A25) else Color(0xFFE8F5E9)
            } else MaterialTheme.colorScheme.surfaceVariant
            val fg = if (complete) {
                if (dark) Color(0xFFD9F2DC) else Color(0xFF1B5E20)
            } else MaterialTheme.colorScheme.onSurfaceVariant
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = bg, contentColor = fg)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(exercise.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (complete) Icon(Icons.Default.Check, contentDescription = "动作已完成", tint = if (dark) Color(0xFF81C784) else Color(0xFF2E7D32))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        ExerciseCardImage(exercise, state, viewModel.repository, Modifier.size(96.dp))
                        Column(Modifier.weight(1f)) {
                            if (results.isEmpty()) Text("无实际记录", style = MaterialTheme.typography.bodySmall)
                            results.forEach { result ->
                                Text(workoutResultSummary(result), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

