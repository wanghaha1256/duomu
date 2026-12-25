package io.github.taosama.duomu.data

import org.json.JSONObject

internal data class TopicCard(
    val name: String,
    val color: Int,
    val state: String,
    val count: Int,
    val unread: Int,
    val pending: List<String>,
    val preview: String,
    val latest: String,
)

internal fun topicColor(name: String, explicit: Int = 0, saved: Int = 0): Int {
    if (explicit in 1..12) return explicit
    if (saved in 1..12) return saved
    var h = 0x811c9dc5u
    name.encodeToByteArray().forEach { h = (h xor it.toUByte().toUInt()) * 0x01000193u }
    return (h % 12u).toInt() + 1
}

private val quoteHeader = Regex("""(?m)^\[引用 \d+\] 聊天消息 ([a-zA-Z0-9_-]+) · [^\r\n]+ · [^\r\n]+\r?\n> """)

// Resolve from the wire values each time, so a later conflicting child can undo a backfill.
internal fun effectiveTopics(lines: List<ChatLine>): List<ChatLine> {
    val talk = lines.filter { !it.removed && it.role != "event" }
    val known = lines.filter { it.topic.isNotBlank() && !it.removed }.associate { it.id to it.topic }.toMutableMap()
    val references = talk.associate { line ->
        line.id to if (line.role == "user" && line.text.startsWith("[引用 ")) {
            quoteHeader.findAll(line.text).map { it.groupValues[1] }.toList()
        } else emptyList()
    }
    fun inherit() {
        repeat(12) {
            var changed = false
            for (line in talk) {
                if (line.id in known || line.channel == "lark-bot") continue
                val name = known[line.parent] ?: references.getValue(line.id).mapNotNull(known::get).distinct().singleOrNull()
                if (name != null) {
                    known[line.id] = name
                    changed = true
                }
            }
            if (!changed) return
        }
    }
    inherit()
    val children = talk.filter { it.parent.isNotEmpty() }.groupBy { it.parent }
    for (i in 1..12) {
        var changed = false
        for (line in talk) {
            if (line.id in known || line.channel == "lark-bot") continue
            children[line.id]?.mapNotNull { known[it.id] }?.distinct()?.singleOrNull()?.let {
                known[line.id] = it
                changed = true
            }
        }
        if (!changed) break
    }
    inherit()
    return lines.map { if (it.topic.isBlank() && it.id in known) it.copy(topic = known.getValue(it.id)) else it }
}

internal fun topicCards(
    views: List<JSONObject>,
    colors: Map<String, Int>,
    lines: List<ChatLine>,
    pending: Set<String>,
    read: Long,
): List<TopicCard> {
    val groups = lines.filterNot { it.removed }.groupBy { it.topic }
    val byName = views.associateBy { it.string("name") }
    return (byName.keys + groups.keys).filter { it.isNotBlank() }.map { name ->
        val view = byName[name]
        val rows = groups[name].orEmpty().filterNot { it.role == "event" }
        val ids = (view.strings("pending_ids") + view.string("pending_id") + rows.map { it.id })
            .distinct().filter { it.isNotBlank() && it in pending }
        TopicCard(
            name, topicColor(name, view?.optInt("color") ?: 0, colors[name] ?: 0),
            if (ids.isNotEmpty()) "pending" else view.string("state").ifBlank { "done" },
            maxOf(view?.optInt("count") ?: 0, rows.size), rows.unreadAfter(read).size,
            ids, rows.lastOrNull()?.text.orEmpty(), rows.lastOrNull()?.id.orEmpty(),
        )
    }.sortedWith(compareBy<TopicCard> { when (it.state) { "pending" -> 0; "doing" -> 1; else -> 2 } }
        .thenByDescending { it.latest.drop(1).toLongOrNull() ?: 0L })
}
