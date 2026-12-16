package io.github.taosama.collie.ui

import android.app.Application
import android.content.ClipboardManager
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
class V18InteractionTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val controller by lazy { Robolectric.buildActivity(ComponentActivity::class.java).setup() }
    private val ws by lazy { ChatWorkspace("fixture", MainChatRepository(HubApi()) { null }) }

    @After fun destroyHost() {
        controller.pause().stop().destroy()
        ws.close()
    }

    @Test fun tableReaderCopiesTheOriginalAndCanReturn() {
        val source = "| 列一 | 列二 | 列三 | 列四 |\n|:---|---|---|---:|\n| A | B | C | D |"
        controller.get().setContent { CompanionTheme { RichMessage(ws, source, false) } }
        compose.onNodeWithText("全屏表格").performClick()
        compose.onNodeWithTag("reader-table").assertExists().performTouchInput { swipeLeft() }
        compose.onNode(hasText("复制表格") and hasAnyAncestor(isDialog())).performClick()
        compose.runOnIdle {
            val clipboard = controller.get().getSystemService(ClipboardManager::class.java)
            assertEquals(source, clipboard?.primaryClip?.getItemAt(0)?.text.toString())
        }
        compose.onNodeWithText("返回").performClick()
        compose.onNodeWithTag("reader-table").assertDoesNotExist()
    }

    @Test fun decisionLabelAndExplicitQuoteDestination() {
        ws.repo.snapshot(JSONObject("""{"entries":[
            {"id":"e1","role":"collie","topic":"设计","text":"方案","options":["继续","停止"]},
            {"id":"e2","role":"user","re":{"entry":"e1"},"text":"继续","answer":true}
        ],"pending":[]}"""))
        controller.get().getSharedPreferences("chat_display", 0).edit().putBoolean("showProcess", true).apply()
        ws.draft(null).quote = ws.repo.lines.last()
        controller.get().setContent { CompanionTheme { MainChatScreen(ws, Dashboard(), ws::navigate, {}) } }
        compose.onNodeWithText("已选 · 继续", substring = true).assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("发到 「设计」").assertIsDisplayed()
        compose.onNodeWithText("已选 · 继续", substring = true).performClick()
        compose.runOnIdle { assertEquals(NativePage(Section.MESSAGE,"e2"), ws.page) }
    }

    @Test fun queueWaitsForFreshStateAndNeverSubmitsTheNextItem() {
        val ready = (1..6).map { PendingDecision("e$it", summary="发布事项 $it", check=true) }
        val calls = mutableListOf<String>()
        val rows = mutableStateOf(ready)
        controller.get().setContent {
            CompanionTheme {
                DashboardScreen(
                    CompanionState(dashboard=Dashboard(pending = rows.value, pendingFetchedAt = Instant.EPOCH,
                        stateFetchedAt = Instant.EPOCH), status=SyncStatus.SYNCED, busy=false),
                    ws, {}, {}, {}, false, {}, { calls.add(it) }, { _, _ -> }, { _, _ -> error("no reply") },
                    {}, { AutoPickCancelResult.NOT_SCHEDULED }, {},
                )
            }
        }
        compose.onAllNodesWithText("已看").onFirst().performClick()
        compose.onNodeWithText("剩余", substring = true).assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("e1"),calls); rows.value = ready.drop(1) }
        compose.onNodeWithText("剩余 5 条", substring = true).assertIsDisplayed()
        compose.onNodeWithText("发布事项 2").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("e1"),calls) }
    }
}
