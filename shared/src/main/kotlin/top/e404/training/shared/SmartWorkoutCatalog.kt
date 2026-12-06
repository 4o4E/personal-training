package top.e404.training.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import java.net.URI

@Serializable
data class SmartWorkoutExerciseEntry(
    val sourceId: String,
    val name: String,
    val categories: List<String>,
    val sourceBodyPart: String,
    val mappedMuscles: List<String>?,
    val equipmentCategories: List<String>,
    val mappedEquipmentTags: List<String>?,
)

@Serializable
data class SmartWorkoutGuide(
    val sourceUrl: String,
    val imageUrl: String?,
    val videoUrl: String?,
    val description: String,
    val tips: List<String>,
    val mistakes: List<String>,
    val instructions: List<String>,
)

@Serializable
private data class SmartWorkoutSelectionMapping(
    val muscles: List<String>,
    val secondaryMuscles: List<String>,
    val equipmentTags: List<String>,
    val unilateral: Boolean,
    val bodyweight: Boolean,
    val loadMode: String,
)

/** Resource-backed catalog shared verbatim by Android offline selection and server endpoints. */
class SmartWorkoutCatalog private constructor(
    private val entries: List<SmartWorkoutExerciseEntry>,
    private val sourceGuides: Map<String, SmartWorkoutGuide>,
    private val selections: Map<String, SmartWorkoutSelectionMapping>,
    private val associations: Map<String, String>,
) {
    private val bySourceId = entries.associateBy(SmartWorkoutExerciseEntry::sourceId)

    private val sourceIdByExerciseId = associations.entries.associate { (key, exerciseId) ->
        exerciseId to key.substringBefore(':')
    }
    fun list(): List<SmartWorkoutExerciseEntry> = entries
    fun recommend(type: String, muscles: Set<String>): List<SmartWorkoutExerciseEntry> {
        val category = type.uppercase()
        return entries.asSequence().filter { category in it.categories }
            .map { entry -> val mapping = selections.getValue(entry.sourceId)
                entry to (mapping.muscles.count(muscles::contains) * 2 + mapping.secondaryMuscles.count(muscles::contains)) }
            .filter { it.second > 0 }.sortedWith(compareByDescending<Pair<SmartWorkoutExerciseEntry, Int>> { it.second }.thenBy { it.first.name })
            .map { it.first }.toList()
    }

    fun guide(sourceId: String): SmartWorkoutGuide? = sourceGuides[sourceId]

    fun associatedExerciseId(sourceId: String, type: String): String? = associations[associationKey(sourceId, type)]

    fun guideForExercise(exerciseId: String): SmartWorkoutGuide? {
        val sourceId = sourceIdByExerciseId[exerciseId] ?: when {
            exerciseId.endsWith("_strength") -> exerciseId.removeSuffix("_strength")
            exerciseId.endsWith("_stretch") -> exerciseId.removeSuffix("_stretch")
            exerciseId.endsWith("_warmup") -> exerciseId.removeSuffix("_warmup")
            else -> null
        }
        return sourceId?.takeIf(bySourceId::containsKey)?.let(sourceGuides::get)
    }
    fun exerciseDocument(sourceId: String, type: String): Document? =
        exercise(sourceId, type)?.let { document(Kind.exercise, it.id, it) }

    fun exercise(sourceId: String, type: String): Exercise? {
        require(type in exerciseTypes) { "动作类型不正确" }
        val entry = bySourceId[sourceId] ?: return null
        require(type != "warmup" || "WARMUP" in entry.categories) { "该来源动作不属于准备活动" }
        val selection = requireNotNull(selections[sourceId]) { "动作目录缺少选择映射：$sourceId" }
        val exerciseId = "${sourceId}_$type"
        return Exercise(
            id = exerciseId,
            name = entry.name,
            type = type,
            muscles = selection.muscles,
            secondaryMuscles = selection.secondaryMuscles,
            equipmentTags = selection.equipmentTags,
            instructions = requireNotNull(sourceGuides[sourceId]) { "动作目录缺少教学资料：$sourceId" }.instructions,
            unilateral = selection.unilateral,
            bodyweight = selection.bodyweight,
            measurement = if (type == "stretch") "seconds" else "reps",
            notes = "",
            loadMode = selection.loadMode,
        )
    }

    companion object {
        fun load(): SmartWorkoutCatalog {
            val classLoader = SmartWorkoutCatalog::class.java.classLoader
            return load { name -> readResource(classLoader, name) }
        }

        /** Android callers provide AssetManager-backed reads; JVM callers use classpath resources. */
        fun load(readResource: (String) -> String): SmartWorkoutCatalog {
            val entries = readResource("smartworkout-directory.json")
                .let { wireJson.decodeFromString<List<SmartWorkoutExerciseEntry>>(it) }
            val sourceGuides = readResource("smartworkout-source-guides.json")
                .let { wireJson.decodeFromString<Map<String, SmartWorkoutGuide>>(it) }
            val selections = readResource("smartworkout-selections.json")
                .let { wireJson.decodeFromString<Map<String, SmartWorkoutSelectionMapping>>(it) }
            val associations = readResource("smartworkout-associations.json")
                .let { wireJson.decodeFromString<Map<String, String>>(it) }
            require(entries.isNotEmpty()) { "smartworkout-directory.json为空" }
            require(entries.map(SmartWorkoutExerciseEntry::sourceId).distinct().size == entries.size) {
                "smartworkout-directory.json含重复sourceId"
            }
            val sourceIds = entries.mapTo(hashSetOf(), SmartWorkoutExerciseEntry::sourceId)
            require(sourceGuides.keys == sourceIds) { "smartworkout-source-guides.json与动作目录不一致" }
            entries.forEach { entry ->
                require(validId(entry.sourceId)) { "SmartWorkout目录含无效sourceId：${entry.sourceId}" }
                require(entry.categories.all(String::isNotBlank)) { "SmartWorkout动作${entry.sourceId}含空来源分类" }
            }
            sourceGuides.forEach { (sourceId, guide) ->
                requireHttpUrl(guide.sourceUrl, "sourceUrl", sourceId)
                guide.imageUrl?.let { requireHttpUrl(it, "imageUrl", sourceId) }
                guide.videoUrl?.let { requireHttpUrl(it, "videoUrl", sourceId) }
            }
            require(selections.keys == sourceIds) { "smartworkout-selections.json与动作目录不一致" }
            associations.forEach { (key, exerciseId) ->
                val (sourceId, type) = key.split(":", limit = 2).let { parts ->
                    require(parts.size == 2) { "smartworkout-associations.json键格式错误：$key" }
                    parts[0] to parts[1]
                }
                require(sourceId in selections && type in exerciseTypes && validId(exerciseId)) {
                    "smartworkout-associations.json含无效关联：$key"
                }
            }
            return SmartWorkoutCatalog(entries, sourceGuides, selections, associations)
        }

        private fun readResource(classLoader: ClassLoader, name: String): String {
            val stream = requireNotNull(classLoader.getResourceAsStream(name)) { "缺少共享动作资源：$name" }
            return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        }

        private fun requireHttpUrl(value: String, field: String, sourceId: String) {
            val uri = runCatching { URI(value) }.getOrNull()
            require(uri != null && uri.isAbsolute &&
                (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank()) {
                "SmartWorkout动作${sourceId}的${field}必须是有效HTTP(S)网址"
            }
        }

        private fun associationKey(sourceId: String, type: String): String = "$sourceId:$type"
    }
}
