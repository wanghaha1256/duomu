package io.github.taosama.collie.ui

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import org.robolectric.Robolectric
import org.junit.After
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.data.*
import io.github.taosama.collie.sync.*
import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp")
class NativeInteractionTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val controller by lazy { Robolectric.buildActivity(ComponentActivity::class.java).setup() }

    @After fun destroyHost() {
        controller.pause().stop().destroy()
    }

    @Test fun draftSurvivesSheetDismissalAndStatusSwitch() {
        val workspace = ChatWorkspace("test", MainChatRepository(HubApi()) { null })
        val dashboard = Dashboard(
            pending = listOf(PendingDecision("e1", "确认一下", options = listOf("继续", "暂停"))),
            pendingFetchedAt = Instant.now(), stateFetchedAt = Instant.now(),
        )
        controller.get().setContent {
            CompanionTheme {
                DashboardScreen(
                    CompanionState(dashboard = dashboard, status = SyncStatus.SYNCED, busy = false),
                    workspace, {}, {}, {}, false, {}, {}, { _, _ -> },
                    { _, _ -> error("Dismissal must never submit") }, {},
                    { AutoPickCancelResult.NOT_SCHEDULED }, {},
                )
            }
        }
        compose.onNodeWithText("自己写").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextInput("先看草稿")
        compose.onNodeWithText("保留草稿").performScrollTo().performClick()
        compose.onNodeWithText("待回复").performClick()
        compose.onNodeWithText("暂无待回复会话").assertIsDisplayed()
        compose.onNodeWithText("待确认").performClick()
        compose.onNodeWithText("自己写").performScrollTo().performClick()
        compose.onNodeWithText("先看草稿").assertExists()
        compose.onNodeWithText("丢弃").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(workspace.replies.isEmpty()); workspace.close() }
    }

    @Test fun visibleQuoteUndoAndTopicDraftIsolation() {
        val repo = MainChatRepository(HubApi()) { null }
        repo.snapshot(JSONObject("""{"entries":[{"id":"e1","role":"collie","topic":"项目甲","text":"示例正文"}]}"""))
        val workspace = ChatWorkspace("test", repo)
        controller.get().setContent {
            CompanionTheme {
                Box(Modifier.width(360.dp).fillMaxHeight()) {
                    MainChatScreen(workspace, Dashboard(), {}, {})
                }
            }
        }
        compose.onNodeWithText("引用").performClick()
        compose.onNodeWithText("移除").performClick()
        compose.onNodeWithText("撤销移除引用").performClick()
        compose.onNodeWithText("移除").assertExists()
        compose.onNode(hasSetTextAction()).performTextInput("第一段")
        compose.onNodeWithText("全部话题 ▾").performClick()
        compose.onNodeWithText("其他提问").performClick()
        compose.onNodeWithText("第一段").assertDoesNotExist()
        compose.onNodeWithText("移除").assertDoesNotExist()
        compose.onNodeWithText("其他提问 ▾").performClick()
        compose.onNodeWithText("全部话题").performClick()
        compose.onNodeWithText("第一段").assertExists()
        compose.onNodeWithText("移除").assertExists()
        compose.runOnIdle { workspace.close() }
    }

    @Test fun newRepliesDoNotPullAReaderToTheBottom() {
        val repo = MainChatRepository(HubApi()) { null }
        fun frame(rows: IntRange) = JSONObject().put("entries", org.json.JSONArray().apply {
            rows.forEach { index ->
                put(JSONObject().put("id", "e$index").put("role", "collie").put("text", "正文 $index"))
            }
        })
        repo.snapshot(frame(1..30))
        val workspace = ChatWorkspace("test", repo)
        controller.get().setContent {
            CompanionTheme { MainChatScreen(workspace, Dashboard(), {}, {}) }
        }
        compose.onNodeWithText("正文 30").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeDown() }
        compose.waitForIdle()
        compose.onNodeWithText("↓ 最新").assertExists()
        compose.runOnIdle { repo.snapshot(frame(30..32)) }
        compose.onNodeWithText("↓ 2 条新回复").performClick()
        compose.onNodeWithText("正文 31").assertIsDisplayed()
        compose.onNodeWithText("回原处").performClick()
        compose.onNodeWithText("↓ 最新").assertExists()
        compose.runOnIdle { workspace.close() }
    }
}
