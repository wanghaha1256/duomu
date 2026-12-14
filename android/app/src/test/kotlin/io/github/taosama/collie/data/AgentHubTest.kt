package io.github.taosama.collie.data

import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AgentHubTest {
    private val requests = CopyOnWriteArrayList<Request>()
    private val api = HubApi(OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        requests += request
        val payload = when (request.url.encodedPath) {
            "/api/panes/p1@desk/stream" -> "event: frame\ndata: {\"text\":\"terminal output\"}\n\nevent: gone\ndata: {}\n\n"
            "/api/super/worker/first" -> """{"worker":{"name":"first","last_report":"report"}}"""
            "/api/file" -> "file bytes"
            "/api/panes/p1@desk/submit" -> """{"ok":true}"""
            else -> throw IOException("Unexpected route")
        }
        val media = if (request.url.encodedPath.endsWith("stream")) "text/event-stream" else "application/json"
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("ok")
            .body(payload.toResponseBody(media.toMediaType())).build()
    }.build())

    @Test fun streamAndFilesStayOnOneHub() = runBlocking {
        val device = HubCredentials("https://hub.example", "phone", "fixture")
        val repo = MainChatRepository(api) { device }
        assertEquals("report", repo.worker("first").getJSONObject("worker").getString("last_report"))
        val frames = repo.terminal("p1@desk").toList()
        assertEquals(listOf("frame", "gone"), frames.map { it.type })
        assertEquals("terminal output", frames.first().data.getString("text"))
        assertEquals("log", requests.last().url.queryParameter("mode"))
        assertTrue(repo.paneCommand("p1@desk", "submit", JSONObject().put("text", "test")).getBoolean("ok"))
        assertEquals("file bytes", repo.preview("/a b/图.png", "desk").decodeToString())
        assertEquals("/a b/图.png", requests.last().url.queryParameter("path"))
        assertEquals("desk", requests.last().url.queryParameter("machine"))
        assertTrue(requests.all { it.url.host == "hub.example" && it.url.isHttps && it.header("Authorization") != null })
    }

    @Test fun attachmentOriginsAndNamesArePreserved() {
        val data = JSONObject("""{"entries":[{"id":"e1","role":"collie","text":"附件：\n/a.txt",
            "files":[{"path":"/pic.png","machine":"desk","name":"预览图"}]}]}""")
        assertEquals(listOf(ChatFile("/pic.png", "desk", "预览图"), ChatFile("/a.txt")), chatLines(data).single().files)
    }
}
