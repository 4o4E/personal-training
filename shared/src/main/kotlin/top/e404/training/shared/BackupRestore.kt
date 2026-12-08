package top.e404.training.shared

import kotlinx.serialization.json.*

val Kind.isTrainingPlan: Boolean get() = this == Kind.program || this == Kind.plan || this == Kind.arrangement

/** The v7 slot save time is an actual user edit; revisions and export times are not. */
private fun Document.planTime(): Long? = data["modifiedAt"]?.jsonPrimitive?.longOrNull
    ?: if (kind == Kind.program && !deleted) value<Program>().slots.maxOfOrNull { it.start?.savedAt ?: 0L }?.takeIf { it > 0 } else null

/** Called at the editing boundary, never on backup import or sync acknowledgement. */
fun Document.stampPlanEdit(previous: Document?, now: Long = System.currentTimeMillis()): Document {
    if (!kind.isTrainingPlan && kind != Kind.session) return this
    val field: String
    val changed: Boolean
    if (kind == Kind.session) {
        if (deleted) return this
        field = "planModifiedAt"
        val next = value<Session>()
        val old = previous?.takeUnless { it.deleted }?.value<Session>()
        changed = old == null || next.items != old.items || next.skippedItems != old.skippedItems
    } else {
        field = "modifiedAt"
        changed = previous == null || deleted != previous.deleted || (data - field) != (previous.data - field)
    }
    val last = previous?.data?.get(field)?.jsonPrimitive?.longOrNull
    val stamp = if (changed) maxOf(now, (last ?: 0) + 1) else last
    if (stamp == data[field]?.jsonPrimitive?.longOrNull) return this
    return copy(data = JsonObject(if (stamp == null) data - field else data + (field to JsonPrimitive(stamp))))
}

/** Return only incoming documents that should be applied; the caller validates and commits atomically. */
fun restoreTrainingDocuments(existing: List<Document>, incoming: List<Document>, replaceConflicts: Boolean): List<Document> {
    val existingByKey = existing.associateBy { it.kind to it.id }
    val selected = incoming.filter { doc ->
        val current = existingByKey[doc.kind to doc.id]
        when {
            current == null -> true
            doc.kind.isTrainingPlan -> (doc.planTime() ?: 0) > (current.planTime() ?: 0)
            doc.kind == Kind.activity && doc.deleted && !current.deleted -> false
            else -> true
        }
    }
    return mergeImportedSessions(existing.filter { it.kind == Kind.session }, selected, replaceConflicts)
}
