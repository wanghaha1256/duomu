package io.github.taosama.collie.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.taosama.collie.data.*
import io.github.taosama.collie.sync.*
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp")
class V19InteractionTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val controller by lazy { Robolectric.buildActivity(ComponentActivity::class.java).setup() }
    private val ws by lazy { ChatWorkspace("fixture", MainChatRepository(HubApi()) { null }) }

    @After fun destroyHost() {
        controller.pause().stop().destroy()
        ws.close()
    }

    @Test fun compactKeepsHumanAnswersFilesAndFinalTextEvenWithCheck() {
        val lines = chatLines(JSONObject("""{"entries":[
            {"id":"e1","role":"user","text":"进度","silent_ack":true},
            {"id":"e2","role":"event","tone":"spawn","text":"派出"},
            {"id":"e3","role":"collie","tone":"leader","text":"任务卡"},
            {"id":"e4","role":"collie","options":["好"],"text":"选择"},
            {"id":"e5","role":"user","answer":true,"text":"好","re":{"entry":"e4"}},
            {"id":"e6","role":"collie","check":true,"text":"最终结果"},
            {"id":"e7","role":"collie","files":[{"path":"/demo.png"}]},
            {"id":"e8","role":"collie","inbox_reminder":{},"text":"提醒"}
        ]}"""))
        val history = decisionHistory(lines, emptySet(), emptyMap())
        val simple = conversationRows(lines, null, false, history)
        assertEquals(listOf("e1","e4","e5","e6","e7"), simple.map { it.id })
        assertEquals("e4", readingAnchor("e2", simple, false))
        assertNull(readingAnchor("e2", simple, true))
        assertEquals(lines.filterNot { it.id == "e5" }, conversationRows(lines, null, true, history))
        assertEquals("e5", history["e4"]?.replyId)
        assertTrue(conversationRows(lines, "另一个话题", false).isEmpty())
    }

    @Test fun processSwitchRestoresEventsAndReceiptsWithoutChangingWireData() {
        val settings = mutableStateOf(false)
        ws.repo.snapshot(JSONObject("""{"entries":[
            {"id":"e1","role":"user","text":"检查","receipt":{"state":"delivered"}},
            {"id":"e2","role":"event","text":"过程记录"},
            {"id":"e3","role":"collie","text":"结果"}
        ]}"""))
        controller.get().setContent {
            CompanionTheme {
                if (settings.value) ProcessSettingRow() else MainChatScreen(ws, Dashboard(), {}, {})
            }
        }
        compose.onNodeWithText("过程记录", true).assertDoesNotExist()
        compose.onNodeWithText("已送达").assertDoesNotExist()
        compose.onNodeWithText("检查").assertExists()
        compose.onNodeWithText("结果").assertExists()
        compose.runOnIdle { settings.value = true }
        compose.onNodeWithContentDescription("主会话显示过程消息").assertIsOff().performClick().assertIsOn()
        compose.runOnIdle { settings.value = false }
        compose.onNodeWithText("过程记录", true).assertExists()
        compose.onNodeWithText("已送达").assertExists()
        compose.runOnIdle { assertEquals(3, ws.repo.lines.size) }
    }

    @Test fun firstTabIsChatAndMoreIsStillAvailable() {
        assertTrue(ws.chatOpen)
        controller.get().setContent {
            CompanionTheme { CompanionTabs(0) { if (it == 3) ws.open(NativePage(Section.MORE)) } }
        }
        val first = compose.onNodeWithText("主会话").assertIsSelected().fetchSemanticsNode()
        assertTrue(first.boundsInRoot.left < compose.onNodeWithText("待办").fetchSemanticsNode().boundsInRoot.left)
        compose.onNodeWithText("更多").performClick()
        compose.runOnIdle { assertEquals(Section.MORE, ws.page?.kind) }
    }

    @Test fun pendingUsesSnapshotColorAndOpensItsConversationAtTheDecision() {
        val rows = listOf(PendingDecision("e1","摘要"), PendingDecision("e2","确认下一步"))
        ws.repo.snapshot(JSONObject("""{"entries":[{"id":"e1","role":"collie","text":"完整正文"}],
            "topics":[{"name":"设计","pending_ids":["e1"],"color":6}],"pending":[{"id":"e1"}]}"""))
        val previews = pendingPreviews(rows, ws.repo.lines, ws.repo.cards)
        assertEquals(PendingPreview("设计",6,"完整正文"), previews["e1"])
        controller.get().setContent {
            CompanionTheme { MainChatScreen(ws, Dashboard(pending = rows), ws::navigate) { error("No intermediate page") } }
        }
        compose.onNodeWithText("待确认 2").performClick()
        compose.onNodeWithTag("pending:e2").assertExists()
        compose.onNodeWithTag("pending:e1").assertHasClickAction().performClick()
        compose.runOnIdle {
            assertEquals("设计", ws.topic)
            assertNull(ws.page)
            ws.review("e2")
            assertEquals(NativePage(Section.DECISION,"e2"), ws.page)
        }
    }

    @Test fun optionsStayCollapsedUntilRequestedAndNeverSubmitOnToggle() {
        val picked = mutableListOf<String>()
        controller.get().setContent {
            CompanionTheme {
                DecisionRow(PendingDecision("e3","确定吗", options=listOf("继续","停止")),
                    null, Instant.EPOCH, {}, {}, { picked.add(it) })
            }
        }
        compose.onNodeWithText("继续").assertDoesNotExist()
        compose.onNodeWithTag("options:e3").performClick()
        compose.onNodeWithText("继续").assertIsDisplayed()
        compose.onNodeWithTag("options:e3").performClick()
        compose.onNodeWithText("继续").assertDoesNotExist()
        compose.runOnIdle { assertTrue(picked.isEmpty()) }
        compose.onNodeWithTag("options:e3").performClick()
        compose.onNodeWithText("停止").performClick()
        compose.runOnIdle { assertEquals(listOf("停止"),picked) }
    }

    @Test fun drawerPreservesVisibleAnchorOnReorderAndResetsForSearch() {
        fun frame(order: IntProgression) = JSONObject().put("entries", org.json.JSONArray())
            .put("topics", org.json.JSONArray().apply {
                order.forEach { put(JSONObject().put("name", "分组$it").put("state", "doing")) }
            })
        ws.repo.snapshot(frame(1..60))
        controller.get().setContent { CompanionTheme { TopicDrawer(ws) {} } }
        val list = compose.onNodeWithTag("topic-list")
        list.performScrollToIndex(24)
        val card = compose.onNodeWithTag("drawer:分组25")
        val top = card.fetchSemanticsNode().boundsInRoot.top
        compose.runOnIdle { ws.repo.snapshot(frame(60 downTo 1)) }
        assertEquals(top, card.fetchSemanticsNode().boundsInRoot.top, 1f)
        list.performScrollToIndex(35).performScrollToIndex(24)
        card.assertExists()
        compose.onNode(hasSetTextAction()).performTextInput("分组59")
        compose.onNodeWithTag("drawer:分组59").assertExists()
        card.assertDoesNotExist()
    }
}
