package io.github.taosama.collie.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

internal sealed interface MessageBlock {
    data class Prose(val text: String, val heading: Int = 0) : MessageBlock
    data class Code(val language: String, val source: String) : MessageBlock
    data class Table(val rows: List<List<String>>) : MessageBlock
}

private val heading = Regex("""^(#{1,6})\s+(.+)""")
private val bullet = Regex("""^(\s*)[-*+]\s+""")
private val fence = Regex("""^\s*(```+|~~~+)(.*)""")
private val separator = Regex(""":?-{3,}:?""")
private fun cells(line: String) = line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

// Only parse the display text. Quoting, searching and copying code use the original message.
internal fun messageBlocks(body: String): List<MessageBlock> = buildList {
    val lines = body.lines()
    var i = 0
    val prose = mutableListOf<String>()
    fun flush() {
        if (prose.isNotEmpty()) add(MessageBlock.Prose(prose.joinToString("\n")))
        prose.clear()
    }
    while (i < lines.size) {
        val line = lines[i++]
        val opening = fence.matchEntire(line)
        val title = heading.matchEntire(line)
        when {
            opening != null -> {
                flush()
                val marker = opening.groupValues[1]
                val start = i
                while (i < lines.size && !lines[i].trim().let { end ->
                        end.length >= marker.length && end.all { it == marker.first() }
                    }) i++
                add(MessageBlock.Code(opening.groupValues[2].trim(), lines.subList(start, i).joinToString("\n")))
                if (i < lines.size) i++
            }
            title != null -> { flush(); add(MessageBlock.Prose(title.groupValues[2], title.groupValues[1].length)) }
            '|' in line && i < lines.size && '|' in lines[i] && cells(lines[i]).all(separator::matches) -> {
                flush()
                i++
                val rows = mutableListOf(cells(line))
                while (i < lines.size && '|' in lines[i]) rows.add(cells(lines[i++]))
                add(MessageBlock.Table(rows))
            }
            line.isBlank() -> flush()
            else -> prose.add(line.replaceFirst(bullet, "$1• "))
        }
    }
    flush()
}

internal val inlineMarkup = Regex("""`([^`\n]+)`|\*\*([^*\n]+)\*\*|\[([^\]\n]+)]\((https?://[^\s)]+)\)""")

@Composable
private fun Prose(ws: ChatWorkspace, block: MessageBlock.Prose, expanded: Boolean) {
    val c = collieColors
    val normal = MaterialTheme.typography
    val style = when (block.heading) {
        0 -> normal.bodyLarge
        1, 2 -> normal.titleLarge
        else -> normal.titleMedium
    }
    val (text, links) = remember(block, c) {
        val links = linkedMapOf<String, String>()
        val text = buildAnnotatedString {
            var start = 0
            for (m in inlineMarkup.findAll(block.text)) {
                append(block.text.substring(start, m.range.first))
                val (_, code, strong, label, url) = m.groupValues
                when {
                    code.isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = c.bg3)) { append(code) }
                    strong.isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(strong) }
                    else -> {
                        withStyle(SpanStyle(color = c.info)) { append(label) }
                        links[url] = label
                    }
                }
                start = m.range.last + 1
            }
            append(block.text.substring(start))
        }
        text to links
    }
    Text(text, color = c.fg, style = style, maxLines = if (expanded) Int.MAX_VALUE else 18,
        overflow = TextOverflow.Ellipsis)
    val plain = remember(block) { inlineMarkup.replace(block.text, " ") }
    if (links.isNotEmpty() || plain.contains("http")) MessageLinks(ws, links.keys.joinToString("\n") + "\n" + plain, links)
}

@Composable
private fun CodeBlock(code: MessageBlock.Code) {
    val lines = remember(code.source) { code.source.lines() }
    val collapsible = lines.size > 12
    var open by rememberSaveable { mutableStateOf(false) }
    val visible = if (collapsible && !open) lines.take(8).joinToString("\n") else code.source
    val context = LocalContext.current
    Surface(color = collieColors.bg2, shape = RoundedCornerShape(10.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(code.language.ifBlank { "代码" }, Modifier.weight(1f), maxLines = 1,
                    style = MaterialTheme.typography.labelMedium, color = collieColors.fg3)
                if (collapsible) TextButton(onClick = { open = !open }) {
                    Text(if (open) "收起" else "展开 ${lines.size} 行")
                }
                TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("代码", code.source))
                }) { Text("复制代码") }
            }
            Text(visible, Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                softWrap = false)
        }
    }
}

@Composable
internal fun RichMessage(ws: ChatWorkspace, body: String, expanded: Boolean) {
    val blocks = remember(body) { messageBlocks(body) }
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        for (block in if (expanded) blocks else blocks.take(18)) {
            when (block) {
                is MessageBlock.Prose -> Prose(ws, block, expanded)
                is MessageBlock.Code -> CodeBlock(block)
                is MessageBlock.Table -> Column(Modifier.horizontalScroll(rememberScrollState())) {
                    block.rows.take(if (expanded) Int.MAX_VALUE else 12).forEachIndexed { index, row ->
                        Row {
                            row.forEach {
                                Text(it, Modifier.width(136.dp).background(if (index == 0) collieColors.bg3 else collieColors.bg2)
                                    .padding(8.dp), style = if (index == 0) MaterialTheme.typography.titleMedium
                                    else MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
        if (!expanded && (blocks.size > 18 || blocks.any { it is MessageBlock.Table && it.rows.size > 12 || it is MessageBlock.Prose && it.text.lines().size > 18 })) {
            Text("点按展开", style = MaterialTheme.typography.labelMedium, color = collieColors.info)
        }
    }
}
