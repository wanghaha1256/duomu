package io.github.taosama.collie.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun SettledChip(label: String, open: (() -> Unit)? = null) {
    val dark = isSystemInDarkTheme()
    val background = if (dark) Color(0xFF20392E) else Color(0xFFE5F5EB)
    val ink = if (dark) Color(0xFFA4E1B9) else Color(0xFF17653B)
    Box(
        if (open == null) Modifier else Modifier.heightIn(min = 40.dp)
            .clickable(onClick = open, role = Role.Button, onClickLabel = "查看处理记录"),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            "✓  $label", Modifier.testTag("settled").clip(RoundedCornerShape(8.dp))
                .background(background).padding(horizontal = 10.dp, vertical = 4.dp),
            color = ink, style = MaterialTheme.typography.labelLarge,
            maxLines = if (open == null) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Follow the order the user saw. New arrivals should not jump ahead of the next original item. */
internal data class PendingStep(val submitted: String, val order: List<String>) {
    fun next(remaining: List<String>): String? {
        if (submitted in remaining || remaining.isEmpty()) return null
        val index = order.indexOf(submitted)
        return order.drop(index + 1).firstOrNull { it in remaining }
            ?: order.firstOrNull { it in remaining } ?: remaining.first()
    }
}
