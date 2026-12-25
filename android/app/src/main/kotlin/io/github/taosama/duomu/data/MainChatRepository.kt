package io.github.taosama.duomu.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import okhttp3.RequestBody
import org.json.JSONObject

internal data class ChatRouter(val status: String = "", val model: String = "", val effort: String = "")

/** One foreground reader per pairing. The notification service keeps its compact stream. */
internal class MainChatRepository(
    private val api: HubApi,
    private val current: () -> HubCredentials?,
) {
    private fun device() = current() ?: throw CancellationException("Pairing changed")
    internal fun session() = device()
    internal suspend fun read(path: String, params: Map<String, String> = emptyMap()) =
        api.get(device(), path, params)
    internal suspend fun write(path: String, body: JSONObject) = api.post(device(), path, body)
    internal suspend fun worker(name: String) = api.entity(device(), listOf("super", "worker", name))
    internal suspend fun paneCommand(id: String, command: String, body: JSONObject) =
        api.entity(device(), listOf("panes", id, command), body)
    internal suspend fun tail(id: String) = api.entity(device(), listOf("history", id, "tail"))
    internal fun terminal(id: String) = api.terminal(device(), id)
    internal suspend fun preview(path: String, machine: String) = api.preview(device(), path, machine)
    private var wire by mutableStateOf(emptyList<ChatLine>())
    // A topic page includes quote-chain ancestors whose stored topic may be empty.
    // Keep membership separate from the live payload so edits still win by ID.
    private val pageTopics = mutableStateMapOf<String, String>()
    private val removedIds = mutableSetOf<String>()
    private var pendingTopics by mutableStateOf(emptyMap<String, String>())
    val lines by androidx.compose.runtime.derivedStateOf {
        if (!topicsEnabled) wire else effectiveTopics(wire.map { line ->
            val name = pendingTopics[line.id] ?: pageTopics[line.id]
            if (name != null && line.topic.isBlank()) line.copy(topic = name) else line
        })
    }
    private var views by mutableStateOf(emptyList<JSONObject>())
    private val colors = mutableStateMapOf<String, Int>()
    var router by mutableStateOf(ChatRouter())
        private set
    var topicsEnabled by mutableStateOf(true)
        private set
    var decisionItems by mutableStateOf(emptyMap<String, PendingDecision>())
        private set
    var pending by mutableStateOf(emptySet<String>())
        private set
    private val confirmed = mutableStateMapOf<String, String>()
    val history by androidx.compose.runtime.derivedStateOf { decisionHistory(lines, pending, confirmed) }
    fun recordDecision(id: String, label: String) {
        confirmed[id] = label
        pending = pending - id
    }

    var workers by mutableStateOf(emptyList<JSONObject>())
        private set
    val cards by androidx.compose.runtime.derivedStateOf {
        if (!topicsEnabled) emptyList() else topicCards(views, colors, lines, pending, readThrough)
    }
    val topics get() = cards.map { it.name }
    private fun rememberColors(data: JSONObject) {
        val saved = data.optJSONObject("topic_colors") ?: return
        saved.keys().forEach { key -> saved.optInt(key).takeIf { it in 1..12 }?.let { colors[key] = it } }
    }
    var pinned by mutableStateOf(emptyList<String>())
        private set
    var loaded by mutableStateOf(false)
        private set
    var reconnecting by mutableStateOf(false)
        private set
    var revision by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    var before by mutableStateOf("")
        private set
    var firstUnread = ""
        private set
    var readThrough by androidx.compose.runtime.mutableLongStateOf(0L)
        private set
    private var oldest: ChatLine? = null
    private var initialized = false
    private val topicCursors = mutableStateMapOf<String, String>()

    internal fun snapshot(data: JSONObject) {
        val fresh = chatLines(data)
        val runtime = data.optJSONObject("router")
        router = ChatRouter(runtime.string("status").trim(), runtime.string("model").trim(), runtime.string("effort").trim())
        val nextRevision = data.optInt("chat_revision")
        if (!initialized || revision != nextRevision) {
            revision = nextRevision
            wire = emptyList()
            colors.clear()
            confirmed.clear()
            topicCursors.clear()
            pageTopics.clear()
            removedIds.clear()
            oldest = null
            initialized = true
        }
        val first = fresh.firstOrNull()
        val priorOldest = oldest
        if (priorOldest == null || (first != null && chatLineOrder.compare(first, priorOldest) < 0)) {
            oldest = first
            before = if (data.optBoolean("earlier")) first?.id.orEmpty() else ""
        }
        val read = data.optJSONObject("read")
        readThrough = maxOf(readThrough, read.string("id").drop(1).toLongOrNull() ?: 0)
        firstUnread = read.string("first_unread")
        val late = data.optJSONObject("late_receipts")
        fresh.forEach { line ->
            if (line.removed) removedIds.add(line.id) else removedIds.remove(line.id)
        }
        wire = mergeLines(wire, fresh).mapNotNull { line ->
            val receipt = late?.optJSONObject(line.id).string("state")
            when (receipt) {
                "removed" -> { removedIds.add(line.id); null }
                "" -> line
                else -> line.copy(receipt = receipt)
            }
        }
        topicsEnabled = data.optBoolean("topics_goals", true)
        rememberColors(data)
        views = data.objects("topics")
        pendingTopics = buildMap {
            views.forEach { view ->
                val name = view.string("name")
                if (name.isNotBlank()) (view.strings("pending_ids") + view.string("pending_id"))
                    .filter { it.isNotBlank() }.forEach { put(it, name) }
            }
        }
        views.forEach { view -> view.optInt("color").takeIf { it in 1..12 }?.let { colors[view.string("name")] = it } }
        decisionItems = pendingDecisions(data).associateBy { it.id }
        pending = decisionItems.keys - confirmed.keys
        workers = data.objects("workers") + data.objects("ended_worker_index")
        pinned = data.objects("pinned").map { it.string("summary") }.filter { it.isNotBlank() }
        loaded = true
        reconnecting = false
    }

    suspend fun refresh() {
        snapshot(api.get(device(), "/api/super", mapOf("workers" to "summary", "startup" to "1")))
    }

    suspend fun observe() {
        var wait = 1000L
        while (currentCoroutineContext().isActive) {
            try {
                refresh()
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
        if (initial && !named) return
        val cursor = if (named) topicCursors[topic].takeUnless { initial } else before
        if (cursor == "") return
        val response = api.get(device(), if (named) "/api/super/topic" else "/api/super/earlier", buildMap {
            if (named) put("name", topic.orEmpty())
            if (cursor != null) put("before", cursor)
        })
        if (version != revision) return
        rememberColors(response)
        if (!topic.isNullOrEmpty()) response.optInt("color").takeIf { it in 1..12 }?.let { colors[topic] = it }
        val older = chatLines(response).filterNot { it.id in removedIds }
        if (!topic.isNullOrEmpty()) {
            older.filterNot { it.removed }.forEach { pageTopics[it.id] = topic }
        }
        wire = mergeLines(wire, older, history = true)
        val next = response.string("before")
        if (named) {
            val name = topic.orEmpty()
            if (!initial || name !in topicCursors) topicCursors[name] = next
        } else {
            oldest = older.firstOrNull() ?: oldest
            before = if (response.optBoolean("more")) next else ""
        }
    }

    suspend fun around(id: String) {
        if (lines.any { it.id == id }) return
        val version = revision
        val result = api.get(device(), "/api/super/earlier", mapOf("around" to id))
        if (version == revision) {
            rememberColors(result)
            wire = mergeLines(wire, chatLines(result).filterNot { it.id in removedIds }, history = true)
        }
    }

    suspend fun seen(line: ChatLine) {
        if (line.number <= readThrough || !line.tracksRead) return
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
                message.quote?.text.orEmpty(), receipt = "queued", at = Instant.now(),
            )
            wire = mergeLines(wire, listOf(line))
        }
    }

    suspend fun upload(name: String, machine: String, file: RequestBody) =
        api.upload(device(), name, machine, file)
}
