package top.e404.training

import kotlin.test.*
import top.e404.training.shared.*

class ExerciseDiscoveryTest {
    private val exercises = (0..15).map { Exercise("e$it", "Cable 卧推 $it", muscles = listOf("chest"), secondaryMuscles = listOf("tri"), equipmentTags = listOf("cable"), instructions = emptyList()) }
    @Test fun search() {
        for (q in listOf(" 卧推　cABle\t", "CABLE  卧推", "Cable", " \t　")) assertTrue(searchTerms(q).matchesName("Cable 卧推"))
        assertFalse(searchTerms("推 拉").matchesName("卧推"))
    }
    @Test fun recentCrossesPartsButMissingEquipmentAlwaysComesLast() {
        val items = exercises.map { PlanItem("i${it.id}", it.id, sets = listOf(SetTarget(reps = 10))) }
        val results = items.dropLast(1).mapIndexed { i, item -> SetResult(item.id, 0, reps = 10, completedAt = if (i == 0) null else i.toLong()) }
        fun session(date: String, actual: List<SetResult>) = Session("day-$date", "推", null, exercises, null, status = "completed", results = actual, items = items, localDate = date)
        val ids = recentExerciseIds(sequenceOf(session("2026-10-01", results),session("2026-10-02", listOf(results.first()))))
        assertEquals("e0", ids.first()); assertEquals(15, ids.size); assertFalse("e15" in ids)
        val machine = exercises.first().copy(id = "machine", equipmentTags = listOf("machine", "cable"))
        val choices = (exercises + machine).map { ExerciseChoice(it) }
        fun ranked(parts: Set<String>, missing: Set<String> = emptySet(), tag: String? = null) =
            pickerChoices(choices, listOf("machine") + ids, parts, missing, tag, searchTerms("三头　绳索  cABle"),
                mapOf("tri" to "三头"), mapOf("cable" to "绳索")).map { it.exercise.id }
        val recent = listOf("machine", "e0") + (14 downTo 7).map { "e$it" }
        assertEquals(recent, ranked(setOf("legs")))
        assertEquals(recent.drop(1) + "machine", ranked(setOf("legs"), setOf("machine")))
        assertEquals("machine", ranked(emptySet(), setOf("machine")).last())
        assertEquals(listOf("machine"), ranked(emptySet(), setOf("machine"), "machine"))
        assertEquals("machine", ranked(emptySet()).first())
    }

    @Test fun importedIdentityKeepsItsHistoryAndSimilarVariantStaysSelectable() {
        val catalog = SmartWorkoutCatalog.load()
        val source = catalog.list().first { catalog.associatedExerciseId(it.sourceId, "strength") != null }
        val id = catalog.associatedExerciseId(source.sourceId, "strength")!!
        val ex = catalog.exercise(source.sourceId, "strength")!!.copy(id = id)
        val variant = ex.copy(id = "variant", equipmentTags = listOf("cable"))
        val item = PlanItem("i", id, sets = listOf(SetTarget(reps = 9, load = Load(55.0, "lb", "per_side"))))
        val history = Session("day-2026-10-01", "原记录", null, listOf(ex), null, status = "completed",
            results = listOf(SetResult("i", 0, reps = 9, load = item.sets.single().load)), items = listOf(item), localDate = "2026-10-01")
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("data.json"))
            zip.write(wireJson.encodeToString(Backup(6, listOf(document(Kind.exercise, id, ex), document(Kind.session, history.id, history)),
                1, HealthBackupManifest("complete"))).toByteArray())
        }
        val folder = java.nio.file.Files.createTempDirectory("exercise-import")
        try {
            val docs = readBackup(bytes.toByteArray().inputStream(), folder).documents
            val saved = docs.single { it.kind == Kind.exercise }.value<Exercise>()
            val session = docs.single { it.kind == Kind.session }.value<Session>()
            val entries = mergeExerciseChoices(listOf(ExerciseChoice(ex, source.sourceId), ExerciseChoice(variant, "another")),
                sequenceOf(saved), setOf(saved.id))
            assertEquals(listOf(id, variant.id), entries.map { it.exercise.id })
            assertNull(entries.first().sourceId)
            assertEquals(listOf(entries.first().exercise.id), recentExerciseIds(sequenceOf(session)))
            assertEquals(history.results, session.results)
        } finally { java.nio.file.Files.delete(folder) }
    }
}
