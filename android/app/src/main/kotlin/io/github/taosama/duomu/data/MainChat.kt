package io.github.taosama.duomu.data

import java.io.IOException
import java.time.Instant
import org.json.JSONObject

data class ProjectSession(
    val pane: String,
    val title: String,
    val path: String,
    val machine: String,
    val pinned: Boolean,
    val lastActive: Instant,
)

internal fun projectSessions(agents: List<JSONObject>) = agents.filter {
    it.optBoolean("is_agent") && !it.optBoolean("is_router") && !it.optBoolean("archived") &&
        it.string("pane_id").isNotBlank()
}.map {
    ProjectSession(
        it.string("pane_id"),
        it.string("topic").ifBlank { it.string("title") }.ifBlank { it.string("name") },
        it.string("project_path").ifBlank { it.string("cwd") },
        it.string("machine").ifBlank { "Hub" },
        it.optBoolean("pinned"),
        it.instant("human_at") ?: it.instant("started_at") ?: Instant.EPOCH,
    )
}.distinctBy { it.pane }.sortedByDescending { it.lastActive }

internal data class ChatLine(
    val id: String,
    val role: String,
    val text: String,
    val topic: String = "",
    val client: String = "",
    val quote: String = "",
    val receipt: String = "",
    val decision: Boolean = false,
    val removed: Boolean = false,
    val parent: String = "",
    val worker: String = "",
    val files: List<ChatFile> = emptyList(),
    val options: List<String> = emptyList(),
    val check: Boolean = false,
    val pane: String = "",
    val answer: Boolean = false,
    val automaticChoice: String? = null,
    val tone: String = "",
    val reminder: Boolean = false,
    val at: Instant? = null,
    val channel: String = "",
) {
    val number get() = id.drop(1).toLongOrNull() ?: 0L
    val canQuote get() = !decision && role != "event" && !removed
    val tracksRead get() = channel.isEmpty() && role != "event"
}

internal val chatLineOrder = compareBy<ChatLine>({ it.at ?: Instant.MAX }, { it.number })

internal fun chatLines(json: JSONObject): List<ChatLine> {
    if (!json.has("entries") || (!json.isNull("entries") && json.optJSONArray("entries") == null)) {
        throw IOException("Missing chat entries")
    }
    return json.objects("entries").mapNotNull { row ->
        val id = row.string("id")
        val role = row.string("role")
        if (!id.matches(Regex("e[0-9]+")) || row.string("thread") !in setOf("", "chat:main") ||
            row.string("stashed_with").isNotEmpty() || role !in setOf("user", "collie", "event")
        ) return@mapNotNull null
        ChatLine(
            id, role, row.string("text"), row.string("topic"), row.string("client_id"),
            row.optJSONObject("re").string("text"), row.optJSONObject("receipt").string("state"),
            row.optBoolean("check") || row.optJSONArray("options")?.length()?.let { it > 0 } == true ||
                row.string("tone") == "leader-decision",
            row.optBoolean("removed") || row.optJSONObject("receipt").string("state") == "removed",
            row.optJSONObject("re").string("entry"),
            row.optJSONObject("re").string("worker").ifBlank { row.string("ref") },
            attachedFiles(row), row.strings("options"), row.optBoolean("check"), row.string("pane_id"),
            answer = row.optBoolean("answer"),
            tone = row.string("tone"),
            reminder = row.optJSONObject("inbox_reminder") != null,
            at = runCatching { Instant.parse(row.string("at")) }.getOrNull(),
            channel = row.string("channel"),
            automaticChoice = row.optJSONObject("auto_pick")?.takeIf {
                it.string("state") == "fired" && it.optJSONObject("correction") == null
            }?.string("choice")?.takeIf { it.isNotBlank() },
        )
    }
}

// A historical page may overlap a newer live snapshot. Never roll back a live edit.
internal fun mergeLines(old: List<ChatLine>, incoming: List<ChatLine>, history: Boolean = false): List<ChatLine> {
    val ordered = if (history) incoming + old else old + incoming
    val merged = ordered.associateBy { it.id }.values.filterNot { it.removed }
        .distinctBy { it.client.ifBlank { it.id } }
    return if (merged.any { it.channel.isNotEmpty() }) merged.sortedWith(chatLineOrder) else merged.sortedBy { it.number }
}

internal fun List<ChatLine>.unreadAfter(number: Long) = filter { it.tracksRead && it.role == "collie" && it.number > number }

// Per-draft overrides for /api/super/say. null machine means the Hub default,
// while an explicitly selected empty machine means execution on the Hub itself.
internal data class DispatchTarget(
    val machine: String? = null,
    val kind: String = "",
    val model: String = "",
    val effort: String = "",
)

internal fun destinationTopic(quote: ChatLine?, topic: String?) =
    quote?.topic?.takeIf { it.isNotBlank() } ?: topic?.takeIf { it.isNotBlank() }

internal data class Outgoing(
    val text: String,
    val quote: ChatLine?,
    val topic: String?,
    val paths: List<String>,
    val machine: String,
    val target: DispatchTarget = DispatchTarget(),
) {
    fun body(client: String): JSONObject {
        require(quote == null || quote.canQuote)
        val content = buildList {
            if (text.isNotBlank()) add(text.trim())
            if (paths.isNotEmpty()) add("附件：\n" + paths.joinToString("\n"))
        }.joinToString("\n\n")
        require(content.isNotBlank())
        return JSONObject().put("client_id", client).put("text", content).apply {
            if (quote != null) put("re", quote.id)
            destinationTopic(quote, topic)?.let { put("topic", it) }
            val destination = if (paths.isNotEmpty()) machine else target.machine
            if (destination != null) put("machine", destination.ifEmpty { "local" })
            if (target.kind.isNotBlank()) put("kind", target.kind)
            if (target.model.isNotBlank()) {
                put("model", target.model)
                put("alias", "")
            }
            if (target.effort.isNotBlank()) put("effort", target.effort)
        }
    }
}

internal data class ChatFile(val path: String, val machine: String = "", val name: String = path.substringAfterLast('/'))

internal fun attachedFiles(row: JSONObject): List<ChatFile> {
    val staged = row.objects("files").mapNotNull {
        val path = it.string("path")
        if (path.isBlank()) null else ChatFile(path, it.string("machine"), it.string("name").ifBlank { path.substringAfterLast('/') })
    }
    val text = row.string("text")
    val attachments = if (text.startsWith("附件：\n") || text.contains("\n附件：\n")) {
        text.substringAfterLast("附件：\n").lines().filter { it.startsWith("/") || it.startsWith("~/") }
    } else emptyList()
    val inline = Regex("""!?\[[^\]]*]\(((?:/|~/)[^\n)]+)\)""").findAll(text).map { it.groupValues[1] }
    return (staged + (attachments + inline).map { ChatFile(it, row.string("machine")) })
        .distinctBy { it.path to it.machine }
}
