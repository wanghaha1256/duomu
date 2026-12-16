package io.github.taosama.collie.ui

import android.content.Context
import androidx.core.content.edit
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.data.ChatLine
import io.github.taosama.collie.data.DecisionRecord

private const val PROCESS_KEY = "showProcess"

@Composable
internal fun rememberProcessSetting(): MutableState<Boolean> {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("chat_display", Context.MODE_PRIVATE) }
    return remember(prefs) { mutableStateOf(prefs.getBoolean(PROCESS_KEY, false)) }
}

@Composable
internal fun ProcessSettingRow() {
    var enabled by rememberProcessSetting()
    val context = LocalContext.current
    val label = "主会话显示过程消息"
    CompanionCard {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            SettingsText(label, "显示任务动态、决策卡和投递回执", Modifier.weight(1f))
            CompanionSwitch(enabled, { value ->
                context.getSharedPreferences("chat_display", Context.MODE_PRIVATE)
                    .edit { putBoolean(PROCESS_KEY, value) }
                enabled = value
            }, Modifier.semantics { contentDescription = label })
        }
    }
}

// Keep the wire model intact for search, replies, attachments, pending actions and full history.
// An ordinary --check or --opt can carry the actual final answer. Keep its text, hide its controls.
internal fun conversationRows(
    lines: List<ChatLine>, topic: String?, showProcess: Boolean,
    history: Map<String, DecisionRecord> = emptyMap(),
): List<ChatLine> {
    val echoes = if (showProcess) history.values.mapNotNull { it.replyId }.toSet() else emptySet()
    return lines.filter { line ->
        !line.removed && (topic == null || topic == line.topic) && when {
            showProcess -> line.id !in echoes
            line.role == "user" -> true
            !topic.isNullOrEmpty() && line.decision -> true
            line.role != "collie" -> false
            line.files.isNotEmpty() -> true
            else -> !line.reminder && line.tone !in processCards
        }
    }
}

private val processCards = setOf("leader", "leader-decision", "dream-skill", "info", "spawn", "send", "remind")

internal fun readingAnchor(start: String?, rows: List<ChatLine>, explicit: Boolean): String? {
    if (start == null) return null
    if (rows.any { it.id == start }) return start
    if (explicit) return null
    val number = start.drop(1).toLongOrNull() ?: return null
    return rows.firstOrNull { it.number > number }?.id
}
