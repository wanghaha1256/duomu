package io.github.taosama.collie.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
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

// The header owns the entire toggle target. The body remains full width and keeps
// its own tap, long-press, text selection and swipe-to-quote gestures.
@Composable
internal fun ReplyHeader(line: ChatLine, folded: Boolean, pending: Boolean, toggle: () -> Unit) {
    val action = if (folded) "展开回复" else "收起回复"
    val tag = if (folded) "expand" else "fold"
    Row(
        Modifier.fillMaxWidth().testTag("$tag:${line.id}")
            .clickable(role = Role.Button, onClick = toggle)
            .semantics { contentDescription = action }
            .heightIn(min = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.testTag("chevron:${line.id}").rotate(if (folded) 0f else 90f)) {
            DisclosureChevron()
        }
        when {
            folded -> {
                Text(replySummary(line), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, color = collieColors.fg2)
                Text(if (pending) "待确认 · 展开" else "展开",
                    style = MaterialTheme.typography.labelLarge, color = collieColors.info)
            }
            line.quote.isNotBlank() -> Text(
                "↳ " + line.quote, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = collieColors.fg3,
            )
            else -> HorizontalDivider(Modifier.weight(1f), color = collieColors.line)
        }
    }
}
