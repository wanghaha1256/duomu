package io.github.taosama.collie.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.notification.shortChoiceLabel

internal fun pairFits(widths: List<Int>, available: Int, padding: Int, gap: Int) =
    widths.size == 2 && widths.all { it + padding <= (available - gap) / 2 }

@Composable
internal fun DecisionOptions(
    options: List<String>, enabled: Boolean, compactLabels: Boolean = false, onChoose: (String) -> Unit,
) {
    if (options.isEmpty()) return
    val measure = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val labels = options.map { if (compactLabels) shortChoiceLabel(it) ?: it else it }
        val pair = with(LocalDensity.current) {
            options.size == 2 && options.none { '\n' in it } && pairFits(
                options.map { measure.measure(it, style).size.width }, constraints.maxWidth, 32.dp.roundToPx(), 8.dp.roundToPx())
        }
        @Composable fun option(index: Int, modifier: Modifier) {
            OutlinedButton(onClick = { onChoose(options[index]) }, enabled = enabled,
                modifier = modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(12.dp, 8.dp)) {
                Text(labels[index], style = style)
            }
        }
        if (pair) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.indices.forEach { option(it, Modifier.weight(1f)) }
        } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.indices.forEach { option(it, Modifier.fillMaxWidth()) }
        }
    }
}
