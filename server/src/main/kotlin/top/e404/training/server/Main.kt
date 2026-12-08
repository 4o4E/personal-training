package top.e404.training.server

import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.utils.io.jvm.javaio.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*
import top.e404.training.shared.*
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.ZoneOffset
import java.util.Base64
import java.util.Properties

private fun isSameSmartWorkoutExercise(existing: Document, proposed: Document): Boolean =
    existing.kind == Kind.exercise &&
        !existing.deleted &&
        existing.data["name"] == proposed.data["name"] &&
        existing.data["type"] == proposed.data["type"] &&
        existing.data["instructions"] == proposed.data["instructions"]

fun main() {
    val data = Path.of(System.getenv("TRAINING_DATA") ?: "data").toAbsolutePath()
    Files.createDirectories(data)
    val token = if (System.getenv("TRAINING_TOKEN") != null) {
        System.getenv("TRAINING_TOKEN").also { require(it.isNotBlank()) { "TRAINING_TOKEN 不能为空" } }
    } else {
        val tokenFile = data.resolve("token")
        if (Files.notExists(tokenFile)) {
            val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
            Files.writeString(tokenFile, Base64.getUrlEncoder().withoutPadding().encodeToString(bytes))
        }
        Files.readString(tokenFile).trim().also { require(it.isNotBlank()) { "token 文件不能为空" } }
    }
    val guides = ExerciseGuides.load()
    val smartWorkout = SmartWorkoutCatalog.load()
    val classLoader = Thread.currentThread().contextClassLoader
    val seed = classLoader.getResourceAsStream("catalog.json")!!.bufferedReader().use {
        wireJson.decodeFromString<List<Document>>(it.readText())
    }
    val store = Store(data, seed)
    val archives = Archives(data, store)
    Runtime.getRuntime().addShutdownHook(Thread { store.close() })
    embeddedServer(Netty, host = System.getenv("TRAINING_HOST") ?: "0.0.0.0", port = (System.getenv("PORT") ?: "8080").toInt()) {
        trainingApplication(store, archives, token, guides, smartWorkout)
    }.start(wait = true)
}

fun Application.trainingApplication(
    store: Store,
    archives: Archives,
    token: String,
    guides: ExerciseGuides,
    smartWorkout: SmartWorkoutCatalog,
) {
    install(ContentNegotiation) { json(wireJson) }
    install(StatusPages) {
        exception<ImportConflict> { call, error -> call.respond(HttpStatusCode.Conflict, ApiError(error.message!!)) }
        exception<SerializationException> { call, _ -> call.respond(HttpStatusCode.BadRequest, ApiError("请求内容与数据格式不符")) }
        exception<DateTimeParseException> { call, _ -> call.respond(HttpStatusCode.BadRequest, ApiError("日期必须为有效的 YYYY-MM-DD")) }
        exception<IllegalArgumentException> { call, error -> call.respond(HttpStatusCode.BadRequest, ApiError(error.message ?: "请求参数不正确")) }
    }
    val tokenBytes = token.toByteArray(Charsets.UTF_8)
    install(Authentication) {
        bearer("personal-token") {
            realm = "personal-training"
            authenticate { credentials ->
                if (MessageDigest.isEqual(tokenBytes, credentials.token.toByteArray(Charsets.UTF_8))) UserIdPrincipal("personal") else null
            }
        }
    }
    val appVersion = Properties().also { properties ->
        val resource = requireNotNull(Thread.currentThread().contextClassLoader.getResourceAsStream("app-version.properties")) {
            "缺少app-version.properties，无法声明服务端版本"
        }
        resource.use { properties.load(it) }
    }.getProperty("version")?.trim()?.takeIf { it.isNotEmpty() }
        ?: error("app-version.properties缺少version")
    routing {
        get("/health") { call.respond(buildJsonObject { put("status", "ok") }) }
        authenticate("personal-token") {
            route("/v1") {
                get("/capabilities") {
                    call.respond(HealthCapabilities(appVersion))
                }
                post("/health/import") {
                    call.respond(withContext(Dispatchers.IO) { store.healthImport(call.receive<HealthImportRequest>()) })
                }
                get("/health/status") { call.respond(withContext(Dispatchers.IO) { store.healthStatus() }) }
                get("/health/basal") {
                    val date = LocalDate.parse(requireNotNull(call.request.queryParameters["date"]) { "缺少日期" })
                    call.respond(withContext(Dispatchers.IO) { store.basalAt(date) })
                }
                get("/health/days") {
                    val from = LocalDate.parse(requireNotNull(call.request.queryParameters["from"]) { "缺少from日期" })
                    val to = LocalDate.parse(requireNotNull(call.request.queryParameters["to"]) { "缺少to日期" })
                    val energy = call.request.queryParameters["energy"] == "true"
                    call.respond(withContext(Dispatchers.IO) { store.healthDays(from, to, energy) })
                }
                get("/health/records") {
                    val date = LocalDate.parse(requireNotNull(call.request.queryParameters["date"]) { "缺少date日期" })
                    val dataset = HealthDataset.valueOf(requireNotNull(call.request.queryParameters["dataset"]) { "缺少dataset" })
                    call.respond(withContext(Dispatchers.IO) { store.healthRecords(date, dataset, call.request.queryParameters["cursor"]) })
                }
                post("/health/collection/request") {
                    call.respond(withContext(Dispatchers.IO) { store.collectionRequest() })
                }
                post("/health/collection/state") {
                    call.respond(withContext(Dispatchers.IO) { store.collectionState(call.receive<HealthCollectionStateRequest>()) })
                }
                get("/documents") {
                    val kind = call.request.queryParameters["kind"]?.let(Kind::valueOf)
                    val deleted = call.request.queryParameters["includeDeleted"] == "true"
                    call.respond(withContext(Dispatchers.IO) { store.list(kind, deleted) })
                }
                get("/documents/{kind}/{id}") {
                    val doc = withContext(Dispatchers.IO) { store.get(Kind.valueOf(call.parameters["kind"]!!), call.parameters["id"]!!) }
                    if (doc == null || doc.deleted) call.respond(HttpStatusCode.NotFound, ApiError("资料不存在")) else call.respond(doc)
                }
                put("/documents/{kind}/{id}") {
                    val mutation = call.receive<Mutation>()
                    require(mutation.document.kind.name == call.parameters["kind"] && mutation.document.id == call.parameters["id"]) { "路径与资料标识不一致" }
                    val response = withContext(Dispatchers.IO) {
                        val doc = mutation.document
                        val edit = if (mutation.restoreSession) mutation else mutation.copy(document = doc.stampPlanEdit(store.get(doc.kind, doc.id)))
                        store.sync(SyncRequest(mutations = listOf(edit)))
                    }
                    call.respond(if (response.conflicts.isEmpty()) HttpStatusCode.OK else HttpStatusCode.Conflict, response)
                }
                delete("/documents/{kind}/{id}") {
                    val kind = Kind.valueOf(call.parameters["kind"]!!)
                    val id = call.parameters["id"]!!
                    val base = call.request.queryParameters["revision"]!!.toLong()
                    val old = withContext(Dispatchers.IO) { store.get(kind, id) }
                    if (old == null) call.respond(HttpStatusCode.NotFound, ApiError("资料不存在")) else {
                        val response = withContext(Dispatchers.IO) { store.sync(SyncRequest(mutations = listOf(Mutation(old.copy(deleted = true).stampPlanEdit(old), base)))) }
                        call.respond(if (response.conflicts.isEmpty()) HttpStatusCode.OK else HttpStatusCode.Conflict, response)
                    }
                }
                post("/sync") {
                    val request = call.receive<SyncRequest>()
                    call.respond(withContext(Dispatchers.IO) { store.sync(request) })
                }
                get("/history") {
                    val from = call.request.queryParameters["from"]?.let(LocalDate::parse)
                    val until = call.request.queryParameters["to"]?.let(LocalDate::parse)
                    val documents = withContext(Dispatchers.IO) { store.list() }
                    val sessions = documents.filter { it.kind == Kind.session }.map { it.value<Session>() }
                        .filter { session -> (from == null || sessionDate(session) >= from) && (until == null || sessionDate(session) <= until) }
                    val activities = documents.filter { it.kind == Kind.activity }.map { it.value<ActivityRecord>() }
                        .filterNot(ActivityRecord::isXiaomiAutoProjection)
                        .filter { activity ->
                            val date = LocalDate.parse(activity.localDate)
                            (from == null || date >= from) && (until == null || date <= until)
                        }
                    call.respond(summarizeHistory(sessions, activities))
                }
                get("/recommendations") {
                    val type = call.request.queryParameters["type"] ?: "strength"
                    require(type in exerciseTypes) { "推荐类型不正确" }
                    val muscleIds = call.request.queryParameters["muscles"]?.split(',')?.filter { it.isNotBlank() }?.toMutableSet() ?: mutableSetOf()
                    val sourceIds = call.request.queryParameters["exercises"]?.split(',')?.filter { it.isNotBlank() } ?: emptyList()
                    val docs = withContext(Dispatchers.IO) { store.list() }
                    val exercises = docs.filter { it.kind == Kind.exercise }.map { it.value<Exercise>() }
                    sourceIds.forEach { id ->
                        val ex = requireNotNull(exercises.singleOrNull { it.id == id }) { "训练动作不存在：$id" }
                        require(ex.type == "strength") { "对应拉伸的来源必须是力量训练动作，其他情况请按部位筛选" }
                        muscleIds.addAll(ex.muscles); muscleIds.addAll(ex.secondaryMuscles)
                    }
                    call.respond(recommendExercises(exercises, muscleIds, type))
                }
                get("/smartworkout/exercises") {
                    call.respond(smartWorkout.list())
                }
                get("/smartworkout/exercises/{sourceId}/guide") {
                    val sourceId = call.parameters["sourceId"]!!
                    val guide = smartWorkout.guide(sourceId)
                    if (guide == null) call.respond(HttpStatusCode.NotFound, ApiError("线上动作不存在"))
                    else call.respond(guide)
                }
                post("/smartworkout/exercises/{sourceId}/select") {
                    val sourceId = call.parameters["sourceId"]!!
                    val request = call.receive<SmartWorkoutSelectionRequest>()
                    require(request.type in exerciseTypes) { "动作类型不正确" }
                    val existingId = smartWorkout.associatedExerciseId(sourceId, request.type)
                    if (existingId != null) {
                        val existing = withContext(Dispatchers.IO) { store.get(Kind.exercise, existingId) }
                        if (existing == null || existing.deleted) {
                            call.respond(HttpStatusCode.Conflict, ApiError("已关联的既有动作不存在或已删除；为保护历史不自动恢复"))
                        } else {
                            call.respond(existing)
                        }
                    } else {
                        val document = smartWorkout.exerciseDocument(sourceId, request.type)
                        if (document == null) {
                            call.respond(HttpStatusCode.NotFound, ApiError("线上动作不存在"))
                        } else {
                            val current = withContext(Dispatchers.IO) { store.get(Kind.exercise, document.id) }
                            when {
                                current != null && isSameSmartWorkoutExercise(current, document) ->
                                    call.respond(current)
                                current != null ->
                                    call.respond(HttpStatusCode.Conflict, ApiError("动作目录与已有资料冲突；原资料未被覆盖"))
                                else -> {
                                    val response = withContext(Dispatchers.IO) {
                                        store.sync(SyncRequest(mutations = listOf(Mutation(document, 0))))
                                    }
                                    if (response.conflicts.isNotEmpty()) {
                                        val raced = withContext(Dispatchers.IO) { store.get(Kind.exercise, document.id) }
                                        if (raced != null && isSameSmartWorkoutExercise(raced, document)) {
                                            call.respond(raced)
                                        } else {
                                            call.respond(HttpStatusCode.Conflict, ApiError("动作目录与已有资料冲突；原资料未被覆盖"))
                                        }
                                    } else {
                                        call.respond(requireNotNull(response.accepted.singleOrNull()) {
                                            "新动作写入后没有服务端确认资料"
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
                get("/exercise-guide/{exerciseId}") {
                    val exerciseId = call.parameters["exerciseId"]!!
                    val guide = guides[exerciseId]
                    if (guide == null) call.respond(HttpStatusCode.NotFound, ApiError("动作教学资料不存在")) else call.respond(guide)
                }
                get("/programs/{id}/next") {
                    val docs = withContext(Dispatchers.IO) { store.list() }
                    val program = docs.singleOrNull { it.kind == Kind.program && it.id == call.parameters["id"] }
                    if (program == null) call.respond(HttpStatusCode.NotFound, ApiError("分化方案不存在")) else {
                        val value = program.value<Program>()
                        val sessions = docs.filter { it.kind == Kind.session }.map { it.value<Session>() }
                        val arrangement = docs.singleOrNull { it.kind == Kind.arrangement && it.id == "current" }?.value<Arrangement>()
                        call.respond(nextSlot(value, sessions, arrangement?.nextOverrides?.get(value.id)))
                    }
                }
                get("/files/{name}") {
                    val name = call.parameters["name"]!!
                    require(validId(name)) { "素材文件名不正确" }
                    val stream = archives.openMedia(name)
                    if (stream == null) call.respond(HttpStatusCode.NotFound, ApiError("素材文件不存在")) else {
                        call.respondOutputStream(ContentType.parse(mediaMime(name))) { stream.use { it.copyTo(this) } }
                    }
                }
                put("/files/{name}") {
                    val name = call.parameters["name"]!!
                    require(validId(name)) { "素材文件名不正确" }
                    mediaMime(name)
                    withContext(Dispatchers.IO) { call.receiveChannel().toInputStream().use { archives.saveMedia(name, it) } }
                    call.respond(HttpStatusCode.NoContent)
                }
                get("/export") {
                    call.response.header(HttpHeaders.ContentDisposition, "attachment; filename=training-backup.zip")
                    call.respondOutputStream(ContentType.Application.Zip) { withContext(Dispatchers.IO) { archives.export(this@respondOutputStream) } }
                }
                post("/import") {
                    val replace = call.request.queryParameters["replace"] == "true"
                    val result = withContext(Dispatchers.IO) { call.receiveChannel().toInputStream().use { archives.import(it, replace) } }
                    call.respond(result)
                }
            }
        }
    }
}

fun mediaMime(name: String): String {
    val ext = name.substringAfterLast('.').lowercase()
    return when (ext) {
        "jpeg" -> "image/jpeg"
        "svg" -> "image/svg+xml"
        else -> photoExtensions.entries.firstOrNull { it.value == ext }?.key ?: throw IllegalArgumentException("不支持此素材文件类型")
    }
}
