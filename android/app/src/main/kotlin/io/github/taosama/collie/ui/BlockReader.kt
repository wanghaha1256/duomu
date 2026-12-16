package io.github.taosama.collie.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal data class PatchStats(val added: Int, val removed: Int)

internal fun isPatch(code: MessageBlock.Code): Boolean {
    val language = code.language.substringBefore(' ').lowercase()
    return language in setOf("diff", "patch", "udiff") ||
        (language.isEmpty() && (code.source.startsWith("diff --git ") ||
            code.source.startsWith("--- ") && code.source.contains("\n+++ ")))
}

// File headers are not edits. Within a hunk, a code line can itself start with ++ or --.
internal fun diffSigns(lines: List<String>): List<Int> {
    var inHunk = false
    return lines.mapIndexed { index, line ->
        when {
            line.startsWith("diff --git ") -> { inHunk = false; 0 }
            line.startsWith("@@") -> { inHunk = true; 0 }
            !inHunk && line.startsWith("--- ") && lines.getOrNull(index + 1)?.startsWith("+++ ") == true -> 0
            !inHunk && line.startsWith("+++ ") && lines.getOrNull(index - 1)?.startsWith("--- ") == true -> 0
            line.startsWith('+') -> 1
            line.startsWith('-') -> -1
            else -> 0
        }
    }
}

@Composable
private fun PatchBadge(stats: PatchStats) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((label, color) in listOf("+${stats.added}" to collieColors.ok, "−${stats.removed}" to collieColors.danger)) {
            Text(label, Modifier.background(color.copy(alpha = .11f), RoundedCornerShape(6.dp)).padding(6.dp, 3.dp),
                style = MaterialTheme.typography.labelLarge, color = color, maxLines = 1)
        }
    }
}

@Composable
private fun CopyBlock(title: String, text: String) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    TextButton(onClick = {
        try {
            val clipboard = requireNotNull(context.getSystemService(ClipboardManager::class.java))
            clipboard.setPrimaryClip(ClipData.newPlainText(title, text))
            failed = false
        } catch (_: RuntimeException) { failed = true }
    }, contentPadding = PaddingValues(horizontal = 7.dp)) {
        Text(if (failed) "复制失败" else "复制$title", style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun TableRow(cells: List<String>, widths: List<Int>, index: Int) {
    val c = collieColors
    val fill = when {
        index == 0 -> c.bg3
        index % 2 == 0 -> c.bg2
        else -> c.bg
    }
    Row(Modifier.background(fill)) {
        widths.forEachIndexed { col, width ->
            Text(cells.getOrElse(col) { "" }, Modifier.width(width.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                color = c.fg, style = if (index == 0) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge)
        }
    }
}

internal fun columnWidths(rows: List<List<String>>): List<Int> =
    List(rows.maxOfOrNull { it.size } ?: 0) { index ->
        val chars = rows.take(50).maxOf { row ->
            row.getOrNull(index).orEmpty().take(48).sumOf { if (it.code < 128) 8L else 15L }
        }
        (chars.toInt() + 32).coerceIn(116, 280)
    }

@Composable
internal fun TableBlock(table: MessageBlock.Table, expanded: Boolean) {
    var reading by rememberSaveable { mutableStateOf(false) }
    val widths = remember(table) { columnWidths(table.rows) }
    val preview = if (expanded) table.rows else table.rows.take(8)
    Surface(color = collieColors.bg2, shape = RoundedCornerShape(12.dp)) {
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${table.rows.size - 1} 行 · ${widths.size} 列", Modifier.weight(1f), color = collieColors.fg2,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { reading = true }) { Text("全屏表格") }
                CopyBlock("表格", table.source)
            }
            Column(Modifier.horizontalScroll(rememberScrollState())) {
                preview.forEachIndexed { index, row -> TableRow(row, widths, index) }
            }
        }
    }
    if (reading) Reader("表格", table.source, null, { reading = false }) {
        Column(Modifier.horizontalScroll(rememberScrollState()).testTag("reader-table")) {
            TableRow(table.rows.first(), widths, 0)
            LazyColumn(Modifier.width(widths.sum().dp)) {
                items(table.rows.size - 1) { i -> TableRow(table.rows[i+1], widths, i+1) }
            }
        }
    }
}

@Composable
internal fun CodeBlock(code: MessageBlock.Code) {
    val lines = remember(code.source) { code.source.lines() }
    val signs = remember(code) { if (isPatch(code)) diffSigns(lines) else emptyList() }
    val stats = remember(signs) {
        if (signs.isEmpty()) null else PatchStats(signs.count { it == 1 }, signs.count { it == -1 })
    }
    val title = if (stats == null) "代码" else "差异"
    val collapsible = lines.size > 12
    var open by rememberSaveable { mutableStateOf(false) }
    var reading by rememberSaveable { mutableStateOf(false) }
    val visible = if (collapsible && !open) lines.take(8).joinToString("\n") else code.source
    Surface(color = collieColors.bg2, shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (stats != null) PatchBadge(stats)
                    else Text(code.language.ifBlank { title }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium, color = collieColors.fg3)
                }
                TextButton(onClick = { reading = true }) { Text("全屏$title") }
                CopyBlock(title, code.source)
            }
            Text(visible, Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                color = collieColors.fg, softWrap = false)
            if (collapsible) TextButton(onClick = { open = !open }, modifier = Modifier.fillMaxWidth()) {
                Text(if (open) "收起" else "展开 ${lines.size} 行")
            }
        }
    }
    if (reading) Reader(title, code.source, stats, { reading = false }) {
        LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).testTag("reader-code")) {
            itemsIndexed(lines) { index, line ->
                val c = collieColors
                val tint = when (signs.getOrNull(index)) { 1 -> c.ok; -1 -> c.danger; else -> null }
                Row(Modifier.fillParentMaxWidth().background(tint?.copy(alpha = .09f) ?: c.bg)
                    .padding(vertical = 3.dp, horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text((index + 1).toString(), Modifier.widthIn(min = 36.dp), style = MaterialTheme.typography.labelMedium,
                        color = c.fg3, fontFamily = FontFamily.Monospace)
                    SelectionContainer {
                        Text(line.ifEmpty { " " }, fontFamily = FontFamily.Monospace, fontSize = 15.sp,
                            lineHeight = 24.sp, color = tint ?: c.fg, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun Reader(title: String, source: String, stats: PatchStats?, close: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = collieColors.bg) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = close) { Text("返回") }
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    if (stats != null) PatchBadge(stats)
                    CopyBlock(title, source)
                }
                HorizontalDivider(color = collieColors.line)
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            }
        }
    }
}
