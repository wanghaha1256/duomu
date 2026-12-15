package io.github.taosama.collie.ui

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
        compose.onNodeWithText("引用").assertDoesNotExist()
        compose.onNodeWithTag("body:e1").assertWidthIsAtLeast(315.dp).performClick()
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

    @Test fun topicChipsFilterMessagesAndKeepAllInternalClicksInTheApp() {
        val repo = MainChatRepository(HubApi()) { null }
        repo.snapshot(JSONObject("""{"entries":[
            {"id":"e1","role":"user","topic":"设计","text":"甲问题"},
            {"id":"e2","role":"collie","text":"甲回复","re":{"entry":"e1"}},
            {"id":"e3","role":"collie","topic":"构建","text":"乙回复"}],
            "topics_goals":true,"topics":[{"name":"设计","color":4},{"name":"构建","color":7}]}"""))
        val workspace = ChatWorkspace("test", repo)
        controller.get().setContent {
            CompanionTheme { MainChatScreen(workspace, Dashboard(), workspace::navigate, {}) }
        }
        compose.onNodeWithTag("message:e2:设计").assertDoesNotExist()
        compose.onNodeWithTag("message:e1:设计").assertIsDisplayed().performClick()
        compose.onNodeWithText("乙回复").assertDoesNotExist()
        compose.onNodeWithText("甲回复").assertExists()
        compose.onNodeWithTag("message:e1:设计").assertExists()
        compose.onNodeWithTag("message:e1:设计").performClick()
        compose.onNodeWithText("乙回复").assertExists()
        compose.onNodeWithTag("message:e3:构建").performClick()
        compose.onNodeWithText("甲问题").assertDoesNotExist()
        compose.onNodeWithText("乙回复").assertIsDisplayed()
        compose.onNodeWithContentDescription("搜索").performClick()
        compose.runOnIdle {
            assertEquals(Section.SEARCH, workspace.page?.kind)
            assertNull(org.robolectric.Shadows.shadowOf(controller.get()).nextStartedActivity)
            workspace.close()
        }
    }

    @Test fun taskAgentWorkerDecisionAndInboxOpenWithoutExternalIntents() {
        val repo = MainChatRepository(HubApi()) { null }
        repo.snapshot(JSONObject("""{"entries":[{"id":"e10","role":"collie","ref":"worker-1","text":"处理完成"}],
            "workers":[{"name":"worker-1","status":"working"}]}"""))
        val ws = ChatWorkspace("test", repo)
        val data = Dashboard(inbox = listOf(InboxItem("larkx:xyz","larkx","xyz","测试收件箱")))
        controller.get().setContent {
            CompanionTheme {
                Column {
                    TaskDashboardRow(TaskItem("tasks/a.md", title = "任务详情"), null, ws::navigate)
                    SessionRow(BlockedPane("p1", title = "Agent 测试"), Instant.now(), ws::navigate)
                    DecisionRow(PendingDecision("e1", summary = "决策测试", taskTitle = "确认任务"),
                        null, Instant.now(), ws::navigate, {}, {})
                    TopicMessage(ws, repo.lines.single(), null, true, false, ws::navigate)
                    InboxList(ws, data)
                }
            }
        }
        fun check(title: String, expected: Section) {
            compose.onNodeWithText(title).performClick()
            compose.runOnIdle {
                assertEquals(expected, ws.page?.kind)
                assertNull(org.robolectric.Shadows.shadowOf(controller.get()).nextStartedActivity)
                ws.back()
            }
        }
        check("任务详情", Section.TASK)
        check("Agent 测试", Section.ASK)
        check("决策测试", Section.DECISION)
        check("worker-1", Section.WORKER)
        check("测试收件箱", Section.CONVERSATION)
        compose.runOnIdle { ws.close() }
    }

    @Test fun embeddedHubUsesPairedCookieBeforeFirstNavigation() {
        val origin = "https://hub.example"
        val device = HubCredentials(origin, "unit", "fixture-only")
        val workspace = ChatWorkspace("scope", MainChatRepository(HubApi()) { device })
        val page = NativePage(Section.WEB, "#/auto/hooks/markets", "扩展市场")
        val host = controller.get()
        host.setContent { CompanionTheme { HubWebScreen(workspace, page) } }
        compose.onNodeWithText("扩展市场").assertIsDisplayed()
        fun find(view: android.view.View): android.webkit.WebView? {
            if (view is android.webkit.WebView) return view
            if (view is android.view.ViewGroup) for (i in 0 until view.childCount) {
                find(view.getChildAt(i))?.let { return it }
            }
            return null
        }
        compose.runOnIdle {
            val embedded = requireNotNull(find(host.window.decorView))
            val shadow = org.robolectric.Shadows.shadowOf(embedded)
            assertEquals("$origin/#/auto/hooks/markets", shadow.lastLoadedUrl)
            assertNull(shadow.lastEvaluatedJavascript)
            assertTrue(embedded.settings.javaScriptEnabled)
            assertTrue(embedded.settings.domStorageEnabled)
            assertFalse(embedded.settings.allowFileAccess)
            val cookies = android.webkit.CookieManager.getInstance()
            assertTrue(cookies.getCookie(origin).orEmpty().contains("collie_token=fixture-only"))
            assertFalse(cookies.getCookie("https://external.example").orEmpty().contains("fixture-only"))
            assertNull(org.robolectric.Shadows.shadowOf(host).nextStartedActivity)
            workspace.close()
        }
    }

    @Test fun sendPositionIsStableWhenLongEditorBecomesAvailable() {
        val ws = ChatWorkspace("test", MainChatRepository(HubApi()) { null })
        controller.get().setContent { CompanionTheme { MainChatComposer(ws, Dashboard()) {} } }
        fun right() = compose.onNodeWithTag("send").fetchSemanticsNode().boundsInRoot.right
        val start = right()
        compose.onNode(hasSetTextAction()).performTextInput("草稿".repeat(82))
        compose.onNodeWithText("展开").assertIsDisplayed()
        assertEquals(start, right(), 1f)
        compose.onNodeWithText("展开").performClick()
        compose.onNodeWithText("完成").performClick()
        compose.runOnIdle {
            assertEquals(164, ws.draft(null).field.text.length)
            assertFalse(ws.draft(null).sending)
            ws.close()
        }
    }

    @Test fun railHoldsCandidatesUntilReleaseAndCancelsWithoutSelecting() {
        fun card(name: String) = TopicCard(name, 1, "doing", 1, 0, emptyList(), "", "")
        val initial = (1..8).map { card("话题$it") }
        val cards = androidx.compose.runtime.mutableStateOf(initial)
        val picked = mutableListOf<String>()
        controller.get().setContent {
            CompanionTheme { TopicRail(cards.value, { picked.add(it) }, { error("drag must not open menu") }) }
        }
        val rail = compose.onNodeWithTag("topic-rail")
        rail.performTouchInput { down(topCenter); moveTo(center); cancel() }
        compose.runOnIdle { assertTrue(picked.isEmpty()) }
        rail.performTouchInput { down(topCenter); moveTo(center) }
        compose.runOnIdle {
            assertTrue(picked.isEmpty())
            cards.value = initial.reversed()
        }
        rail.performTouchInput { moveTo(bottomCenter); up() }
        compose.runOnIdle { assertEquals(listOf("话题8"), picked) }
    }

    @Test fun inboxSearchHidesSecondaryActionsAndKeepsUnreadCount() {
        val ws = ChatWorkspace("test", MainChatRepository(HubApi()) { null })
        val dashboard = Dashboard(inbox = listOf(InboxItem("a", name = "讨论组", unread = 3)))
        controller.get().setContent { CompanionTheme { InboxList(ws, dashboard) } }
        compose.onNodeWithText("高级功能").assertExists()
        compose.onNode(hasSetTextAction()).performTextInput("讨论")
        compose.onNodeWithText("高级功能").assertDoesNotExist()
        compose.onNodeWithText("3 未读").assertExists()
        compose.runOnIdle { ws.close() }
    }

    @Test fun attachmentUndoRestoresOrderWithoutUploadingFinishedFilesAgain() {
        val draft = ChatDraft()
        fun file(key: String) = DraftFile(android.net.Uri.parse("content://test/$key"), key)
        val a = file("a").apply { path = "files/a" }
        val b = file("b")
        val c = file("c").apply { error = "上传失败" }
        draft.machine = "mac"
        draft.files.addAll(listOf(a, b, c))
        val removed = listOf(b, a, c).map { requireNotNull(draft.removeFile(it)) }
        assertEquals("", draft.machine)
        assertEquals(listOf(b), draft.restore(removed))
        assertEquals("mac", draft.machine)
        assertEquals(listOf(a, b, c), draft.files.toList())
        assertTrue(draft.restore(removed).isEmpty())
        assertFalse(draft.ready)
        val old = listOf(a, b, c).map { requireNotNull(draft.removeFile(it)) }
        draft.files.add(file("local"))
        assertTrue(draft.restore(old).isEmpty())
        assertEquals("local", draft.files.single().name)
    }
    @Test fun titleSwipeMovesExactlyOneTopicAndLeavesDraftIntact() {
        val repo = MainChatRepository(HubApi()) { null }
        val frame = JSONObject("""{"entries":[{"id":"e1","role":"collie","topic":"甲","text":"内容"}],
            "router":{"status":"working","model":"demo","effort":"high"}}""")
        repo.snapshot(frame)
        val ws = ChatWorkspace("test", repo)
        val draft = ws.draft(null)
        draft.quote = repo.lines.single()
        draft.field = androidx.compose.ui.text.input.TextFieldValue("未发出")
        controller.get().setContent { CompanionTheme { MainChatScreen(ws, Dashboard(), ws::navigate, {}) } }
        val title = compose.onNodeWithTag("topic-title")
        compose.onNodeWithText("处理中", substring = true).assertExists()
        title.performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals("甲", ws.topic); repo.snapshot(frame) }
        title.performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals("甲", ws.topic) }
        title.performTouchInput { swipeRight() }
        compose.runOnIdle { assertNull(ws.topic); assertEquals("e1", draft.quote?.id) }
        compose.onNodeWithText("未发出").assertExists()
        compose.onNodeWithText("移除").assertExists()
        compose.onNodeWithTag("topic-rail").assertWidthIsEqualTo(44.dp)
        compose.runOnIdle { ws.close() }
    }

    @Test fun codeHasAnIndependentEightLinePreviewAndHorizontalScrolling() {
        val ws = ChatWorkspace("test", MainChatRepository(HubApi()) { null })
        val body = (1..13).joinToString("\n") { "line$it " + "long content ".repeat(8) }
        controller.get().setContent {
            CompanionTheme { RichMessage(ws, "```text\n$body\n```", false) }
        }
        val code = compose.onNodeWithText("line8 ", substring = true)
        code.assertExists().performTouchInput { swipeLeft() }
        compose.onNodeWithText("line9 ", substring = true).assertDoesNotExist()
        compose.onNodeWithText("展开 13 行").performClick()
        compose.onNodeWithText("line13 ", substring = true).assertExists()
        compose.onNodeWithText("收起").performClick()
        compose.onNodeWithText("line13 ", substring = true).assertDoesNotExist()
        compose.runOnIdle { ws.close() }
    }

    // Use real glyph advances when measuring the row, not the legacy stub text widths.
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun shortChoicesStayInOneRowAndLongOnesCanWrap() {
        val choices = androidx.compose.runtime.mutableStateOf(listOf("继续整理", "先看结果", "暂时不用"))
        var picked = ""
        controller.get().setContent {
            CompanionTheme { DecisionOptions(choices.value, true) { picked = it } }
        }
        val bounds = choices.value.map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        assertTrue(bounds.all { kotlin.math.abs(it.top - bounds.first().top) < 1f })
        compose.onNodeWithText("先看结果").performClick()
        assertEquals("先看结果", picked)
        compose.runOnIdle { choices.value = listOf("需要完整保留的特别长的选项内容", "结束") }
        val first = compose.onNodeWithText(choices.value.first()).fetchSemanticsNode().boundsInRoot
        val last = compose.onNodeWithText("结束").fetchSemanticsNode().boundsInRoot
        assertTrue("Long choice must have its own row: $first, $last", last.top > first.bottom)
    }

    @Test fun transparentRailAllowsHorizontalScrollingAndButtonTaps() {
        val picked = mutableListOf<String>()
        val cards = (1..8).map { TopicCard("话题$it", it, "doing", 1, 0, emptyList(), "", "") }
        val scroll = androidx.compose.foundation.ScrollState(0)
        var tapped = false
        controller.get().setContent {
            CompanionTheme {
                TopicRail(cards, { picked.add(it) }, { error("Should not open topic drawer") }) {
                    Box(Modifier.fillMaxSize().horizontalScroll(scroll)) {
                        Box(Modifier.width(1000.dp).fillMaxHeight().clickable { tapped = true })
                    }
                }
            }
        }
        val rail = compose.onNodeWithTag("topic-rail")
        rail.performTouchInput { click(center) }
        compose.runOnIdle { assertTrue(tapped) }
        rail.performTouchInput { swipe(center, center.copy(x = center.x - 180.dp.toPx())) }
        compose.runOnIdle { assertTrue(scroll.value > 0); assertTrue(picked.isEmpty()) }
    }
}
