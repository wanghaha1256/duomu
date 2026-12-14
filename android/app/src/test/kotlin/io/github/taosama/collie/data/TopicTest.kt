package io.github.taosama.collie.data

import androidx.compose.ui.graphics.toArgb
import io.github.taosama.collie.ui.topicTint
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TopicTest {
    @Test fun twelveSlotsAndUtf8MatchTheBrowser() {
        "mbctafgdenol".forEachIndexed { i, letter -> assertEquals(i + 1, topicColor(letter.toString())) }
        assertEquals(2, topicColor("项目甲"))
        assertEquals(8, topicColor("开发任务"))
        assertEquals(10, topicColor("测试 🎉"))
        assertEquals(9, topicColor("项目甲", 9, 7))
        assertEquals(7, topicColor("项目甲", 14, 7))
        assertEquals(2, topicColor("项目甲", 0, -1))
        val day = listOf(0x1e60d5,0x5344cc,0x962eb8,0xc72472,0xcc313d,0xc24c15,0x9c6704,0x5d7a0d,0x17823a,0x0a8072,0x0973ab,0x805236)
        val night = listOf(0x6ba6ff,0x9a8cff,0xd97ef5,0xfa75b5,0xfc7984,0xf7925e,0xebb849,0xa9cf4c,0x52d17c,0x45cfc2,0x54bee8,0xd1a07e)
        for (i in 1..12) {
            assertEquals(day[i - 1], topicTint(i, false).toArgb() and 0xffffff)
            assertEquals(night[i - 1], topicTint(i, true).toArgb() and 0xffffff)
        }
    }

    @Test fun inheritedAndConflictingChildrenMatchWebRules() {
        val a = ChatLine("e1", "user", "first")
        val b = ChatLine("e2", "collie", "answer", "A", parent = "e1")
        val c = ChatLine("e3", "user", "follow up", parent = "e2")
        val d = ChatLine("e4", "collie", "another", "B", parent = "e1")
        assertEquals(listOf("A","A","A"), effectiveTopics(listOf(a,b,c)).map { it.topic })
        assertEquals(listOf("","A","A","B"), effectiveTopics(listOf(a,b,c,d)).map { it.topic })
        val quote = ChatLine("e5", "user", "[引用 1] 聊天消息 e2 · 回复 · 时间\n> 摘录")
        assertEquals("A", effectiveTopics(listOf(a,b,quote)).last().topic)
        assertEquals("A", Outgoing("x", b, "B", emptyList(), "").body("id").getString("topic"))
    }

    @Test fun snapshotCountsAndColorPrecedence() {
        val repo = MainChatRepository(HubApi()) { null }
        repo.snapshot(JSONObject("""{"entries":[{"role":"user","id":"e1","topic":"A"},
            {"role":"collie","id":"e2","re":{"entry":"e1"}},{"role":"collie","id":"e3","topic":"B"}],
            "read":{"id":"e1"},"pending":[{"id":"e2"}],"topics_goals":true,
            "topics":[{"name":"A","color":4,"pending_ids":["e2","e8"]}],"topic_colors":{"A":7,"B":9}}"""))
        assertEquals(listOf(4,9), repo.cards.map { it.color })
        assertEquals(listOf("e2"), repo.cards.first().pending)
        assertEquals(1, repo.cards.first().unread)
        assertEquals("pending", repo.cards.first().state)
        repo.snapshot(JSONObject("""{"entries":[],"topics_goals":false}"""))
        assertTrue(repo.cards.isEmpty())
    }
}
