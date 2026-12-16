package io.github.taosama.collie.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.data.*

internal data class PendingPreview(val topic: String, val color: Int, val body: String)

internal fun pendingPreviews(
    items: List<PendingDecision>, lines: List<ChatLine>, cards: List<TopicCard>,
): Map<String, PendingPreview> {
    val byId = lines.associateBy { it.id }
    val byName = cards.associateBy { it.name }
    val byPending = cards.flatMap { card -> card.pending.map { it to card } }.toMap()
    return items.associate { item ->
        val line = byId[item.id]
        val card = byPending[item.id] ?: byName[line?.topic]
        val title = card?.name ?: line?.topic?.ifBlank { null } ?: item.displayTitle.ifBlank { "其他提问" }
        val text = line?.text?.takeIf { it.isNotBlank() } ?: item.summary
        item.id to PendingPreview(title, card?.color ?: topicColor(title),
            text.trim().replace(Regex("\\s+"), " ").ifBlank { "查看待确认内容" })
    }
}

@Composable
internal fun rememberPreviews(items: List<PendingDecision>, repo: MainChatRepository) =
    remember(items, repo.lines, repo.cards) { pendingPreviews(items, repo.lines, repo.cards) }

@Composable
internal fun TopicLabel(name: String, color: Int, modifier: Modifier = Modifier) {
    val tint = topicTint(color, isSystemInDarkTheme())
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(8.dp).background(tint, CircleShape))
        Text(name, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun PendingPreviewRow(id: String, preview: PendingPreview, open: () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("pending:$id").clickable(role = Role.Button, onClick = open)
        .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        TopicLabel(preview.topic, preview.color)
        Text(preview.body, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium, color = collieColors.fg)
    }
}
