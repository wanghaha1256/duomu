package io.github.taosama.duomu.data

import androidx.compose.ui.text.input.TextFieldValue
import io.github.taosama.duomu.ui.*
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class MainChatTest {
    @org.junit.Before fun setup() = Dispatchers.setMain(Dispatchers.Unconfined)
    @org.junit.After fun tearDown() = Dispatchers.resetMain()

    private val device = HubCredentials("https://example.org", "test", "fixture")
    private val calls = CopyOnWriteArrayList<Request>()
    private val api = HubApi(OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        calls.add(request)
        var mime = "application/json"
        val body = when (request.url.encodedPath) {
            "/api/super/say" -> """{"entry":"e20","trigger":"t17"}"""
            "/api/super/read" -> """{"id":"e20"}"""
            "/api/uploads" -> """{"path":"/uploads/notes.txt"}"""
            "/api/super/earlier" -> """{"entries":[{"id":"e1","text":"first","role":"user"}],"before":"e1","more":false}"""
            "/api/super/topic" -> if (request.url.queryParameter("name") == "上下文") {
                if (request.url.queryParameter("before") == "e4") """{"entries":[{"id":"e1","role":"user","text":"最早"}]}"""
                else """{"name":"上下文","before":"e4","entries":[
                    {"id":"e4","role":"user","text":"引用链原文"},
                    {"id":"e5","role":"collie","topic":"上下文","text":"旧正文"},
                    {"id":"e6","role":"collie","text":"已删除"}]}"""
            } else """{"entries":[{"id":"e7","text":"topic","topic":"甲","role":"collie"}]}"""
            "/api/events" -> {
                mime = "text/event-stream"
                "event: super\ndata: {\"entries\":[]}\n\n"
            }
            else -> throw IOException("Unexpected route")
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("ok")
            .body(body.toResponseBody(mime.toMediaType())).build()
    }.build())
    private val repo = MainChatRepository(api) { device }

    @Test fun historyKeepsNewerEditsAndCountsNewRepliesOnlyOnce() {
        val first = ChatLine("e5", "collie", "old")
        val fresh = first.copy(text = "updated")
        val a = mergeLines(listOf(first), listOf(fresh, ChatLine("e11", "collie", "new")))
        val b = mergeLines(a, listOf(first, ChatLine("e3", "user", "before")), history = true)
        assertEquals(listOf("before", "updated", "new"), b.map { it.text })
        assertEquals(listOf("e11"), b.unreadAfter(5).map { it.id })
        assertEquals(2, mergeLines(b, listOf(first.copy(removed = true))).size)
    }

    @Test fun feishuHistoryUsesMessageTimeAndDoesNotAdvanceTheMainReadCursor() = runBlocking {
        val rows = """{"entries":[
            {"id":"e30","at":"2026-01-01T00:00:00.000000001Z","thread":"chat:main","role":"user","channel":"lark-bot","text":"old Feishu"},
            {"id":"e8","at":"2026-01-01T08:00:00.000000002+08:00","thread":"chat:main","role":"collie","text":"native"},
            {"id":"e31","at":"2026-01-01T00:00:01Z","thread":"chat:main","role":"collie","channel":"lark-bot","text":"Feishu reply"}],
            "earlier":true}"""
        repo.snapshot(JSONObject(rows))
        repo.snapshot(JSONObject(rows))
        assertEquals(listOf("e30", "e8", "e31"), repo.lines.map { it.id })
        assertEquals(listOf("e8"), repo.lines.unreadAfter(0).map { it.id })
        assertTrue(repo.lines.last().canQuote)
        repo.seen(repo.lines.last())
        assertTrue(calls.isEmpty())
        repo.page(null)
        assertEquals("e30", calls.last().url.queryParameter("before"))
    }

    @Test fun snapshotDropsOtherThreadsAndResetsHistoryOnRevisionChange() {
        repo.snapshot(JSONObject("""{"entries":[
            {"id":"e2","role":"user","text":"ok"},
            {"id":"e3","role":"user","thread":"chat:other"},
            {"id":"e4","role":"user","stashed_with":"e2"},
            {"id":"e5","role":"event","removed":true}],"earlier":true,
            "read":{"id":"e1","first_unread":"e2"},"pinned":[{"summary":"note"}]}"""))
        assertEquals("ok", repo.lines.single().text)
        assertEquals("note", repo.pinned.single())
        assertEquals("e2", repo.firstUnread)
        repo.snapshot(JSONObject("""{"entries":[],"chat_revision":2}"""))
        assertTrue(repo.lines.isEmpty())
        assertFalse(repo.hasMore(null))
        assertThrows(IOException::class.java) { repo.snapshot(JSONObject("""{"pending":[]}""")) }
    }

    @Test fun nativeRequestsMatchUpstreamAndKeepCompactEventsSeparate() = runBlocking {
        repo.snapshot(JSONObject("""{"entries":[{"id":"e8","role":"collie"}],"earlier":true}"""))
        repo.page(null)
        assertEquals("e8", calls.last().url.queryParameter("before"))
        repo.page("甲", initial = true)
        assertEquals("甲", calls.last().url.queryParameter("name"))
        assertEquals(listOf("e1", "e7", "e8"), repo.lines.map { it.id })
        api.events(device).first()
        assertEquals("0", calls.last().url.queryParameter("entries"))
        api.chatEvents(device).first()
        assertNull(calls.last().url.queryParameter("entries"))
        val path = repo.upload("notes.txt", "desk", "hello".toRequestBody())
        assertEquals("desk", calls.last().url.queryParameter("machine"))
        assertEquals("notes.txt", calls.last().url.queryParameter("name"))
        repo.send(Outgoing("read", repo.lines[1], null, listOf(path), "desk"), "uuid")
        val payload = JSONObject(Buffer().also { calls.last().body!!.writeTo(it) }.readUtf8())
        assertEquals("read\n\n附件：\n/uploads/notes.txt", payload.getString("text"))
        assertEquals("甲", payload.getString("topic"))
        assertEquals("e7", payload.getString("re"))
        assertEquals("desk", payload.getString("machine"))
        assertFalse(payload.has("answer"))
        assertEquals("uuid", payload.getString("client_id"))
        repo.seen(repo.lines.last())
        assertEquals(20L, repo.readThrough)
        repo.snapshot(JSONObject("""{"entries":[{"id":"e20","role":"user","client_id":"uuid","receipt":{"state":"delivered"}}]}"""))
        assertEquals("delivered", repo.lines.single { it.client == "uuid" }.receipt)
        assertEquals("已送达", receiptLabel("delivered"))
    }

    @Test fun reuseIdOnlyForSameSubmissionAndIgnoreStaleAcknowledgement() {
        val draft = ChatDraft()
        draft.field = TextFieldValue("first")
        val first = draft.prepare(null).second
        assertEquals(first, draft.prepare(null).second)
        draft.field = TextFieldValue("corrected")
        val second = draft.prepare(null).second
        assertNotEquals(first, second)
        draft.reconcile(first)
        assertEquals("corrected", draft.field.text)
        draft.reconcile(second)
        assertTrue(draft.field.text.isEmpty())
        draft.field = TextFieldValue("corrected")
        assertNotEquals(second, draft.prepare(null).second)
    }

    @Test fun draftsAreIsolatedAndClearedWithPairing() {
        val ws = ChatWorkspace("a", repo)
        ws.updateReply("e1", "first", "decision A")
        ws.updateReply("e2", "second", "decision B")
        ws.updateReply("e2", "second", "")
        assertEquals(mapOf("e1" to "decision A"), ws.replies.toMap())
        ws.draft("alpha").field = TextFieldValue("topic A")
        assertEquals("", ws.draft(null).field.text)
        assertEquals("", ws.draft("").field.text)
        val another = ChatWorkspace("b", repo)
        assertTrue(another.replies.isEmpty())
        ws.close()
        assertTrue(ws.replies.isEmpty())
        assertTrue(ws.drafts.isEmpty())
        another.close()
    }

    @Test fun decisionsCannotBeSentAsPlainQuotes() {
        val q = ChatLine("e12", "collie", "choose", decision = true)
        assertThrows(IllegalArgumentException::class.java) { Outgoing("yes", q, null, emptyList(), "").body("c") }
    }

    @Test fun projectOverviewSeparatesIdenticalFoldersAndExcludesArchivedOrRouter() {
        val agents = (1..4).map { n ->
            JSONObject().put("pane_id", "p$n").put("is_agent", true).put("machine", "node$n")
                .put("project_path", "/work/shared").put("is_router", n == 4).put("archived", n == 3)
                .put("human_at", "2026-01-0${n}T12:00:00Z")
        }
        assertEquals(listOf("node2", "node1"), projectSessions(agents).map { it.machine })
    }

    @Test fun feishuTopicBackfillFromLiveSnapshotKeepsChannelAndExactOrder() = runBlocking {
        repo.snapshot(JSONObject("""{"entries":[
            {"id":"e30","role":"user","channel":"lark-bot","at":"2026-01-01T10:00:00.000000001Z"},
            {"id":"e5","role":"collie","topic":"Review","re":{"entry":"e30"},"at":"2026-01-01T10:00:00.000000003Z"},
            {"id":"e31","role":"user","channel":"lark-bot","re":{"entry":"e5"},"at":"2026-01-01T10:00:00.000000005Z"}
        ],"topics_goals":true}"""))
        assertEquals(listOf("e5"), conversationRows(repo.lines, "Review", false).map { it.id })
        repo.snapshot(JSONObject("""{"entries":[
            {"id":"e30","role":"user","channel":"lark-bot","at":"2026-01-01T10:00:00.000000001Z"},
            {"id":"e31","role":"user","channel":"lark-bot","topic":"Review","at":"2026-01-01T10:00:00.000000002Z"},
            {"id":"e5","role":"collie","topic":"Review","re":{"entry":"e30"},"at":"2026-01-01T10:00:00.000000003Z"},
            {"id":"e35","role":"collie","channel":"lark-bot","topic":"Review","re":{"entry":"e31"},"at":"2026-01-01T10:00:00.000000004Z"}
        ],"topics_goals":true}"""))
        val rows = conversationRows(repo.lines, "Review", false)
        assertEquals(listOf("e31", "e5", "e35"), rows.map { it.id })
        assertEquals(listOf("lark-bot", "", "lark-bot"), rows.map { it.channel })
        assertEquals("e31", rows.last().parent)
    }

    @Test fun topicPagesKeepUntitledAncestorsAndLiveEditsAndRespectRemovals() = runBlocking {
        repo.snapshot(JSONObject("""{"entries":[
            {"id":"e5","role":"collie","topic":"上下文","text":"实时正文"},
            {"id":"e6","role":"collie","receipt":{"state":"removed"}},
            {"id":"e8","role":"user","topic":"另一个话题","text":"其他"}
        ]}"""))
        repo.page("上下文", initial = true)
        assertTrue(repo.hasMore("上下文"))
        repo.page("上下文")
        assertEquals("e4", calls.last().url.queryParameter("before"))
        repo.page("上下文", initial = true)
        assertNull(calls.last().url.queryParameter("before"))
        assertFalse(repo.hasMore("上下文"))
        assertEquals(listOf("最早","引用链原文","实时正文"),
            conversationRows(repo.lines,"上下文",false).map { it.text })
        repo.snapshot(JSONObject("""{"entries":[{"id":"e4","text":"变更","role":"user","topic":"另一个话题"}]}"""))
        assertEquals(listOf("e1","e5"), conversationRows(repo.lines,"上下文",false).map { it.id })
        repo.snapshot(JSONObject("""{"entries":[{"id":"e4","role":"user"}],"chat_revision":2}"""))
        assertTrue(conversationRows(repo.lines,"上下文",false).isEmpty())
    }
}
