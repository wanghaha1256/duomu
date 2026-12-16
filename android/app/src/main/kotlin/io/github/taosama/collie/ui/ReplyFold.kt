package io.github.taosama.collie.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.data.ChatLine

internal fun replySummary(line: ChatLine): String =
    line.text.lineSequence().map { it.trim().trimStart('#', '*', '>', ' ', '`') }
        .firstOrNull { it.isNotBlank() }?.take(160)?.replace("**", "")
        ?: line.files.firstOrNull()?.name ?: "查看回复"

@Composable
internal fun FoldedReply(line: ChatLine, pending: Boolean, expand: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().testTag("expand:${line.id}").heightIn(min = 44.dp)
            .clickable(role = Role.Button, onClick = expand)
            .semantics { contentDescription = "展开回复" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(replySummary(line), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium, color = collieColors.fg2)
        Text(if (pending) "待确认 · 展开" else "展开",
            style = MaterialTheme.typography.labelLarge, color = collieColors.info)
        DisclosureChevron()
    }
}

@Composable
internal fun FoldReplyButton(id: String, fold: () -> Unit) {
    // Compact visual control with Compose's expanded minimum touch target.
    Box(Modifier.size(width = 22.dp, height = 28.dp).testTag("fold:$id")
        .clickable(role = Role.Button, onClick = fold)
        .semantics { contentDescription = "收起回复" }, contentAlignment = Alignment.Center) {
        Box(Modifier.rotate(-90f)) { DisclosureChevron() }
    }
}
