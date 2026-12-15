package io.github.taosama.collie.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.notification.shortChoiceLabel

internal fun choicesFit(widths: List<Int>, available: Int, padding: Int, gap: Int) =
    widths.size in 2..3 && widths.all { it + padding <= (available - gap * (widths.size - 1)) / widths.size }

@Composable
internal fun DecisionOptions(
    options: List<String>, enabled: Boolean, compactLabels: Boolean = false, onChoose: (String) -> Unit,
) {
    if (options.isEmpty()) return
    val measure = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val labels = options.map { if (compactLabels) shortChoiceLabel(it) ?: it else it }
        val inline = with(LocalDensity.current) {
            options.size in 2..3 && options.none { '\n' in it } && choicesFit(
                labels.map { measure.measure(it, style).size.width }, constraints.maxWidth, 26.dp.roundToPx(), 8.dp.roundToPx())
        }
        @Composable fun option(index: Int, modifier: Modifier) {
            val primary = index == 0
            val colors = collieColors
            Button(
                onClick = { onChoose(options[index]) }, enabled = enabled,
                modifier = modifier.heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (primary) colors.accent else colors.bg,
                    contentColor = if (primary) colors.onAccent else colors.fg,
                ),
                border = if (primary) null else BorderStroke(1.dp, colors.line2),
            ) {
                Text(labels[index], style = style)
            }
        }
        if (inline) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.indices.forEach { option(it, Modifier.weight(1f)) }
        } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.indices.forEach { option(it, Modifier.fillMaxWidth()) }
        }
    }
}
