package top.e404.training

import top.e404.training.shared.*

private val whitespace = Regex("[\\s\\p{Z}\\u0085]+")
internal fun searchTerms(query: String) = query.trim().split(whitespace).filter(String::isNotEmpty)
internal fun List<String>.matchesName(name: String) = all { name.contains(it, ignoreCase = true) }

/** Only a result for this item establishes recent use; an untimed historical result still has a date. */
internal fun recentExerciseIds(sessions: Sequence<Session>): List<String> {
    data class Use(val date: String, val time: Long)
    val order = compareBy<Use> { it.date }.thenBy { it.time }
    val latest = mutableMapOf<String, Use>()
    for (session in sessions) {
        if (session.results.isEmpty()) continue
        val ids = session.items.associate { it.id to it.exerciseId }
        for (result in session.results) {
            val id = ids.getValue(result.itemId)
            val use = Use(session.localDate, result.completedAt ?: Long.MIN_VALUE)
            val previous = latest[id]
            if (previous == null || order.compare(use, previous) > 0) latest[id] = use
        }
    }
    return latest.keys.sortedWith(compareByDescending<String, Use>(order) { latest.getValue(it) }.thenBy { it })
}

internal data class ExerciseChoice(val exercise: Exercise, val sourceId: String? = null)

/** Saved and deleted documents take precedence over the same packaged identity. */
internal fun mergeExerciseChoices(bundled: List<ExerciseChoice>, saved: Sequence<Exercise>, knownIds: Set<String>): List<ExerciseChoice> =
    buildList {
        saved.forEach { add(ExerciseChoice(it)) }
        bundled.filterTo(this) { it.exercise.id !in knownIds }
    }

internal fun pickerChoices(all: List<ExerciseChoice>, recentIds: List<String>, parts: Set<String>, missing: Set<String>,
    equipmentFilter: String?, terms: List<String>, muscleNames: Map<String, String>, equipmentNames: Map<String, String>): List<ExerciseChoice> {
    val matching = all.filter { (ex) ->
        (equipmentFilter == null || equipmentFilter in ex.equipmentTags) && terms.all { word ->
            fun String.hit() = contains(word, ignoreCase = true)
            ex.name.hit() || ex.muscles.any { muscleNames[it]?.hit() == true } || ex.secondaryMuscles.any { muscleNames[it]?.hit() == true } ||
                equipmentRequirementText(ex.equipmentTags, equipmentNames).hit()
        }
    }
    val ids = matching.mapTo(hashSetOf()) { it.exercise.id }
    val priority = recentIds.asSequence().filter(ids::contains).take(10).withIndex().associate { it.value to it.index }
    return matching.filter { (ex) ->
        ex.id in priority || parts.isEmpty() || ex.muscles.any(parts::contains) || ex.type != "strength" && ex.secondaryMuscles.any(parts::contains)
    }.sortedWith(compareBy<ExerciseChoice> { it.exercise.equipmentTags.any(missing::contains) }
        .thenBy { priority[it.exercise.id] ?: Int.MAX_VALUE }.thenBy { it.exercise.name }.thenBy { it.exercise.id })
}
