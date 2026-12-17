package io.github.taosama.collie.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.taosama.collie.data.*
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp")
class V20InteractionTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val controller by lazy { Robolectric.buildActivity(ComponentActivity::class.java).setup() }
    private val ws by lazy { ChatWorkspace("fixture", MainChatRepository(HubApi()) { null }) }

    @After fun destroyHost() {
        controller.pause().stop().destroy()
        ws.close()
    }

    @Test fun namedTopicIncludesDecisionsWithoutEnablingProcessNoise() {
        ws.repo.snapshot(JSONObject("""{"entries":[
            {"id":"e1","role":"user","topic":"设计","text":"原始问题"},
            {"id":"e2","role":"collie","text":"回复正文","re":{"entry":"e1"}},
            {"id":"e3","role":"event","tone":"spawn","text":"过程通知","topic":"设计"},
            {"id":"e4","role":"collie","tone":"leader-decision","options":["采用","暂停"],"text":"请选择"},
            {"id":"e5","role":"user","topic":"其他","text":"其他会话"}
        ],"topics":[{"name":"设计","pending_ids":["e4"]}],"pending":[{"id":"e4","options":["采用","暂停"]}]}"""))
        val lines = ws.repo.lines
        assertEquals(listOf("e1","e2","e5"), conversationRows(lines,null,false).map { it.id })
        assertEquals(listOf("e1","e2","e4"), conversationRows(lines,"设计",false).map { it.id })
        assertEquals(listOf("e1","e2","e3","e4"), conversationRows(lines,"设计",true).map { it.id })
        controller.get().setContent { CompanionTheme { MainChatScreen(ws, Dashboard(), ws::navigate, {}) } }
        compose.onNodeWithText("采用").assertDoesNotExist()
        compose.onNodeWithTag("message:e1:设计").performClick()
        compose.onNodeWithText("原始问题").assertExists()
        compose.onNodeWithText("回复正文").assertExists()
        compose.onNodeWithText("请选择").assertExists()
        compose.onNodeWithText("采用").assertHasClickAction()
        compose.onNodeWithText("过程通知", true).assertDoesNotExist()
        compose.onNodeWithText("其他会话").assertDoesNotExist()
        compose.onNodeWithText("发到 设计").assertExists()
        compose.onNodeWithTag("fold:e4").performClick()
        compose.onNodeWithText("采用").assertDoesNotExist()
        compose.runOnIdle { ws.review("e4") }
        compose.onNodeWithText("采用").assertExists()
        compose.runOnIdle { assertNull(ws.page); assertEquals("设计", ws.topic) }
    }

    @Test fun foldedReplySurvivesEditsAndLazyReuseAndKeepsSiblingOpen() {
        fun row(n: Int) = JSONObject().put("id","e$n").put("role","collie")
            .put("text","第 $n 条\n详细回复 $n")
        ws.repo.snapshot(JSONObject().put("entries", org.json.JSONArray().apply {
            (1..45).forEach { put(row(it)) }
        }))
        controller.get().setContent { CompanionTheme { MainChatScreen(ws, Dashboard(), {}, {}) } }
        compose.onNodeWithTag("fold:e44").performClick()
        compose.onNodeWithTag("body:e44").assertDoesNotExist()
        compose.onNodeWithTag("body:e45").assertExists()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        compose.onNodeWithTag("fold:e1").assertExists()
        compose.runOnIdle {
            ws.repo.snapshot(JSONObject().put("entries",org.json.JSONArray().put(row(44).put("text","新摘要\n新正文"))))
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(44)
        compose.onNodeWithTag("expand:e44").assertExists()
        compose.onNodeWithText("新摘要").assertExists()
        compose.onNodeWithTag("expand:e44").performClick()
        compose.onNodeWithText("新正文", true).assertExists()
        // Restoring a multiline reply can move the next row below the lazy viewport.
        compose.runOnIdle { assertTrue(ws.foldedReplies.isEmpty()) }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(45)
        compose.onNodeWithTag("body:e45").assertIsDisplayed()
        compose.onNodeWithText("详细回复 45", substring = true).assertIsDisplayed()
    }

    @Test fun summariesSupportAttachmentOnlyRepliesAndBlankLines() {
        assertEquals("正文", replySummary(ChatLine("e1","collie","\n## **正文**\n较长内容")))
        assertEquals("plan.pdf", replySummary(ChatLine("e2","collie","",files=listOf(ChatFile("/plan.pdf")))))
        assertEquals(160, replySummary(ChatLine("e3","collie","文".repeat(500))).length)
    }
}
