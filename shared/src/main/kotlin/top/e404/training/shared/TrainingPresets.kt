package top.e404.training.shared

private data class PresetSection(val name: String, val muscles: List<String>)
private val sections = mapOf(
    "push" to PresetSection("推类训练", listOf("chest", "shoulders", "triceps")),
    "pull" to PresetSection("拉类训练", listOf("lats", "upper_back", "biceps")),
    "legs" to PresetSection("腿部训练", listOf("quadriceps", "hamstrings", "glutes", "calves")),
    "chestArms" to PresetSection("胸部与三头", listOf("chest", "triceps")),
    "shoulders" to PresetSection("肩部与腹部", listOf("shoulders", "abdominals")),
    "chest" to PresetSection("胸部训练", listOf("chest")),
    "back" to PresetSection("背部训练", listOf("lats", "upper_back")),
    "arms" to PresetSection("手臂训练", listOf("biceps", "triceps", "forearms"))
)
private val splitSections = mapOf(3 to listOf("push", "pull", "legs"), 4 to listOf("chestArms", "pull", "legs", "shoulders"), 5 to listOf("chest", "back", "legs", "shoulders", "arms"))

/** Only names and muscle groups are prefilled; initial exercises always come from the user. */
fun initialSplitSlots(count: Int, newId: () -> String): List<SplitSlot> {
    val defaults = splitSections[count]
    return List(count) { i ->
        val section = defaults?.let { sections.getValue(it[i]) }
        SplitSlot(newId(), section?.name ?: "训练${i + 1}", section?.muscles.orEmpty())
    }
}

data class RotationPlan(val slot: SplitSlot, val plan: Plan?)

/** Previews and the workout screen use the same per-slot continuation. */
fun rotationPlans(
    program: Program, plans: List<Plan>, sessions: List<Session>, selectedPlans: Map<String, String>,
    override: ArrangementOverride? = null,
    date: java.time.LocalDate = java.time.Instant.now().atZone(java.time.ZoneId.of("Asia/Shanghai")).toLocalDate()
): List<RotationPlan> {
    val next = nextSlot(program, sessions, override)
    val start = program.slots.indexOfFirst { it.id == next.id }
    return List(program.slots.size) { offset ->
        val slot = program.slots[(start + offset) % program.slots.size]
        RotationPlan(slot, resolveTrainingPlan(program, slot, plans, sessions, selectedPlans, date.plusDays(offset.toLong())))
    }
}

/** Shared deterministic resolver for daily preparation and previews. */
fun resolveTrainingPlan(
    program: Program,
    slot: SplitSlot,
    plans: List<Plan>,
    sessions: List<Session>,
    selectedPlans: Map<String, String>,
    date: java.time.LocalDate
): Plan? {
    val matching = plans.filter { it.programId == program.id && it.slotId == slot.id }
    val usedPlans = recordedPlanIds(sessions)
    val selectedId = selectedPlans[slot.id]
    val selected = selectedId?.let { id ->
        matching.singleOrNull { it.id == id }
            ?: throw IllegalArgumentException("已选训练计划不存在或与分化项不匹配：$id")
    }
    matching.filter { it.date == date.toString() && it.id !in usedPlans }.minByOrNull { it.id }?.let { return it }
    val legacyLabel = splitTrainingLabel(slot.name)?.takeIf { label -> program.slots.count { splitTrainingLabel(it.name) == label } == 1 }
    data class ActualSource(val session: Session, val source: SessionSource, val itemIds: Set<String>)
    val actualSources = sessions.flatMap { session ->
        if (session.results.isEmpty() || sessionDate(session).isAfter(date) ||
            slot.start?.let { start ->
                start.savedDate?.let { session.localDate < it || session.localDate == it && start.savedAt != null &&
                    (session.results.maxOfOrNull { r -> r.completedAt ?: Long.MIN_VALUE } ?: Long.MIN_VALUE) < start.savedAt } == true
            } == true) return@flatMap emptyList()
        val sourcedItems = session.sourceRecords.flatMapTo(hashSetOf()) { it.itemIds }
        val nativeItems = session.items.map { it.id }.filterNot { it in sourcedItems }
        val sources = session.sourceRecords + if (nativeItems.isNotEmpty()) listOf(
            SessionSource(session.id, session.name, session.localDate, session.snapshot, session.startedAt,
                session.endedAt, null, session.arrangementOverrideId, session.splitSlotName, nativeItems)
        ) else emptyList()
        sources.mapNotNull { source ->
            val ids = source.itemIds.toHashSet()
            if (session.results.none { it.itemId in ids }) return@mapNotNull null
            val snapshot = source.snapshot
            val matchesSlot = when {
                snapshot != null && snapshot.programId != program.id -> false
                snapshot?.programId == program.id -> snapshot.slotId == slot.id
                else -> legacyLabel != null && splitTrainingLabel(source.splitSlotName) == legacyLabel
            }
            if (!matchesSlot) null else ActualSource(session, source, ids)
        }
    }
    val selectedSource = actualSources.maxWithOrNull(
        compareBy<ActualSource> { sessionDate(it.session) }
            .thenBy { it.source.endedAt ?: it.source.startedAt ?: Long.MIN_VALUE }
            .thenBy { it.source.sourceId }
    ) ?: return slot.start?.let { Plan(slot.id, slot.name, program.id, slot.id, it.gymId, items = it.items, notes = it.notes) }
        ?: selected?.takeIf { it.date == null || it.date <= date.toString() }
        ?: matching.singleOrNull { it.date == null }
    val session = selectedSource.session
    val source = selectedSource.source
    val items = session.items.asSequence().filter { it.id in selectedSource.itemIds && it.id !in session.skippedItems }
        .mapNotNull { item ->
            val actual = session.results.filter { it.itemId == item.id }.associateBy { it.setIndex }
            val rest = if (session.exercises.single { it.id == item.exerciseId }.type == "strength") 90 else 15
            fun target(result: SetResult, restSeconds: Int): SetTarget {
                val segment = result.segments.lastOrNull()
                return SetTarget(segment?.reps ?: result.reps, seconds = result.seconds,
                    load = if (segment != null) segment.load else result.load, side = result.side, restSeconds = restSeconds)
            }
            // Imported records can contain actual sets without corresponding historical targets.
            val sets = item.sets.mapIndexed { i, planned -> actual[i]?.let { target(it, planned.restSeconds) } ?: planned } +
                actual.values.filter { it.setIndex >= item.sets.size }.sortedBy { it.setIndex }.map { target(it, rest) }
            (item.nextTimePrefix + sets).takeIf { it.isNotEmpty() }?.let { item.copy(sets = it, nextTimePrefix = emptyList()) }
        }.toList()
    val snapshot = source.snapshot ?: session.snapshot
    return Plan(slot.id, slot.name, program.id, slot.id, snapshot?.gymId, items = items, notes = snapshot?.notes.orEmpty())
}
