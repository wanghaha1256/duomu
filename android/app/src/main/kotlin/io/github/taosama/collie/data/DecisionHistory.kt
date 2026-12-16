package io.github.taosama.collie.data

import org.json.JSONObject

internal data class DecisionRecord(val label: String, val replyId: String? = null)

internal fun JSONObject.settledChoice(): String? {
    if (string("status") != "done") return null
    val answer = optJSONObject("answer")
    val choice = answer.string("choice").trim()
    return when {
        string("kind") == "check" && choice.isBlank() -> "已看"
        answer?.optBoolean("dismissed") == true -> null
        choice.isEmpty() -> null
        choice in strings("options") -> "已选 · $choice"
        else -> "已回复 · $choice"
    }
}

internal fun decisionHistory(
    lines: List<ChatLine>, pending: Set<String>, confirmed: Map<String, String>,
): Map<String, DecisionRecord> {
    val decisions = lines.filter { it.decision && !it.removed && it.id !in pending }.associateBy { it.id }
    val records = mutableMapOf<String, DecisionRecord>()
    for (line in lines) {
        if (line.role != "user" || line.removed || line.receipt in setOf("failed", "unknown", "sending")) continue
        val original = decisions[line.parent] ?: continue
        val choice = line.text.trim()
        if (line.number <= original.number || choice.isEmpty()) continue
        val preset = choice in original.options
        if (!preset && !line.answer && !original.check) continue
        val label = if (preset) "已选 · $choice" else "已回复 · $choice"
        // Only the matching plain-text echo is represented by the chip. Keep free replies and files.
        val echo = line.id.takeIf { preset && line.files.isEmpty() && line.topic == original.topic }
        records.putIfAbsent(original.id, DecisionRecord(label, echo))
    }
    decisions.values.forEach { line ->
        val label = line.automaticChoice?.let { "已代选 · $it" } ?: confirmed[line.id]
        if (label != null) records.putIfAbsent(line.id, DecisionRecord(label))
    }
    return records
}
