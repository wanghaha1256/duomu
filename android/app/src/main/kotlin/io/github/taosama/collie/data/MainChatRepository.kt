package io.github.taosama.collie.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import okhttp3.RequestBody
import org.json.JSONObject

/** One foreground reader per pairing. The notification service keeps its compact stream. */
internal class MainChatRepository(
    private val api: HubApi,
    private val current: () -> HubCredentials?,
) {
    private fun device() = current() ?: throw CancellationException("Pairing changed")
    var lines by mutableStateOf(emptyList<ChatLine>())
        private set
    var topics by mutableStateOf(emptyList<String>())
        private set
    var pinned by mutableStateOf(emptyList<String>())
        private set
    var loaded by mutableStateOf(false)
        private set
    var reconnecting by mutableStateOf(false)
        private set
    var revision by mutableStateOf(0)
        private set
    var before by mutableStateOf("")
        private set
    var firstUnread = ""
        private set
    var readThrough = 0L
        private set
    private var oldest = ""
    private var initialized = false
    private val topicCursors = mutableStateMapOf<String, String>()

    internal fun snapshot(data: JSONObject) {
        val fresh = chatLines(data)
        val nextRevision = data.optInt("chat_revision")
        if (!initialized || revision != nextRevision) {
            revision = nextRevision
            lines = emptyList()
            topicCursors.clear()
            oldest = ""
            initialized = true
        }
        val first = fresh.firstOrNull()?.id.orEmpty()
        if (oldest.isEmpty() || (first.isNotEmpty() &&
            (first.drop(1).toLongOrNull() ?: Long.MAX_VALUE) < (oldest.drop(1).toLongOrNull() ?: 0L))
        ) {
            oldest = first
            before = if (data.optBoolean("earlier")) first else ""
        }
        val read = data.optJSONObject("read")
        readThrough = maxOf(readThrough, read.string("id").drop(1).toLongOrNull() ?: 0)
        firstUnread = read.string("first_unread")
        val late = data.optJSONObject("late_receipts")
        lines = mergeLines(lines, fresh).map { line ->
            val receipt = late?.optJSONObject(line.id).string("state")
            if (receipt.isEmpty()) line else line.copy(receipt = receipt)
        }
        topics = (data.objects("topics").map { it.string("name") } + lines.asReversed().map { it.topic })
            .filter { it.isNotBlank() }.distinct()
        pinned = data.objects("pinned").map { it.string("summary") }.filter { it.isNotBlank() }
        loaded = true
        reconnecting = false
    }

    suspend fun observe() {
        var wait = 1000L
        while (currentCoroutineContext().isActive) {
            try {
                val data = api.get(device(), "/api/super", mapOf("workers" to "summary", "startup" to "1"))
                snapshot(data)
                api.chatEvents(device()).collect { event ->
                    if (event.type == "super") {
                        snapshot(event.data)
                        wait = 1000L
                    }
                }
            } catch (_: IOException) {
                // Retry with a snapshot so a dropped stream cannot strand the reader.
            }
            reconnecting = true
            delay(wait)
            wait = (wait * 2).coerceAtMost(20000L)
        }
    }

    fun hasMore(topic: String?) = if (topic.isNullOrEmpty()) before.isNotEmpty()
        else topicCursors[topic] != ""

    suspend fun page(topic: String?, initial: Boolean = false) {
        val version = revision
        val named = !topic.isNullOrEmpty()
        val cursor = if (named) topicCursors[topic] else before
        if (initial && (!named || cursor != null)) return
        if (cursor == "") return
        val response = api.get(device(), if (named) "/api/super/topic" else "/api/super/earlier", buildMap {
            if (named) put("name", topic.orEmpty())
            if (cursor != null) put("before", cursor)
        })
        if (version != revision) return
        val older = chatLines(response)
        lines = mergeLines(lines, older, history = true)
        val next = response.string("before")
        if (named) {
            topicCursors[topic.orEmpty()] = next
        } else {
            oldest = next.ifEmpty { oldest }
            before = if (response.optBoolean("more")) next else ""
        }
    }

    suspend fun around(id: String) {
        if (lines.any { it.id == id }) return
        val version = revision
        val result = api.get(device(), "/api/super/earlier", mapOf("around" to id))
        if (version == revision) lines = mergeLines(lines, chatLines(result), history = true)
    }

    suspend fun seen(line: ChatLine) {
        if (line.number <= readThrough || line.role == "event") return
        val result = api.post(device(), "/api/super/read", JSONObject().put("id", line.id))
        readThrough = maxOf(readThrough, result.string("id").drop(1).toLongOrNull() ?: 0)
    }

    suspend fun send(message: Outgoing, client: String) {
        val reply = api.post(device(), "/api/super/say", message.body(client))
        val id = reply.string("entry").takeIf { it.matches(Regex("e[0-9]+")) }
            ?: throw IOException("Missing receipt")
        if (lines.none { it.id == id || it.client == client }) {
            val line = ChatLine(
                id, "user", reply.string("text").ifEmpty { message.body(client).getString("text") },
                reply.string("topic").ifEmpty { message.topic.orEmpty() }, client,
                message.quote?.text.orEmpty(), receipt = "queued",
            )
            lines = mergeLines(lines, listOf(line))
        }
    }

    suspend fun upload(name: String, machine: String, file: RequestBody) =
        api.upload(device(), name, machine, file)
}
