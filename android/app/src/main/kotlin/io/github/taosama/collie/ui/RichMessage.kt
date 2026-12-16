package io.github.taosama.collie.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
    data class Table(val rows: List<List<String>>, val source: String) : MessageBlock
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
                val beginning = i - 1
                i++
                val rows = mutableListOf(cells(line))
                while (i < lines.size && '|' in lines[i]) rows.add(cells(lines[i++]))
                add(MessageBlock.Table(rows, lines.subList(beginning, i).joinToString("\n")))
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
internal fun RichMessage(ws: ChatWorkspace, body: String, expanded: Boolean) {
    val blocks = remember(body) { messageBlocks(body) }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        for (block in if (expanded) blocks else blocks.take(18)) {
            when (block) {
                is MessageBlock.Prose -> Prose(ws, block, expanded)
                is MessageBlock.Code -> CodeBlock(block)
                is MessageBlock.Table -> TableBlock(block, expanded)
            }
        }
        if (!expanded && (blocks.size > 18 || blocks.any { it is MessageBlock.Table && it.rows.size > 8 || it is MessageBlock.Prose && it.text.lines().size > 18 })) {
            Text("点按展开", style = MaterialTheme.typography.labelMedium, color = collieColors.info)
        }
    }
}
