package io.github.taosama.collie.ui

import org.junit.Assert.*
import org.junit.Test

class RichMessageTest {
    @Test fun fencedCodePreservesLiteralMarkupAndIndentation() {
        val blocks = messageBlocks("# 结论\n- **完成**\n```kt\n  val a = 1\n# literal\n```")
        assertEquals(MessageBlock.Prose("结论", 1), blocks[0])
        assertEquals(MessageBlock.Prose("• **完成**"), blocks[1])
        assertEquals(MessageBlock.Code("kt", "  val a = 1\n# literal"), blocks[2])
        assertEquals(MessageBlock.Code("", "x"), messageBlocks("~~~\nx").single())
    }

    @Test fun tablesAndInlineTokensRequireExplicitDelimiters() {
        val table = messageBlocks("|a|b|\n|---|:---:|\n|1|2|").single() as MessageBlock.Table
        assertEquals(listOf("1", "2"), table.rows.last())
        assertTrue(messageBlocks("a | b\nregular text").single() is MessageBlock.Prose)
        val inputs = inlineMarkup.findAll("`**raw**` **ok** [文档](https://example.org/a) [bad](javascript:x)").toList()
        assertEquals(3, inputs.size)
        assertEquals("https://example.org/a", inputs.last().groupValues[4])
    }
}
