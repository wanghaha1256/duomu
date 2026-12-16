package io.github.taosama.collie.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import io.github.taosama.collie.data.*
import io.github.taosama.collie.sync.CompanionRuntime
import io.github.taosama.collie.sync.cancelAutoPick
import io.github.taosama.collie.sync.AutoPickCancelResult
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink

/** Hold text in memory across rotation, never in a saved-state parcel or on disk. */
internal class WorkspaceModel : ViewModel() {
    private var current: ChatWorkspace? = null

    fun bind(runtime: CompanionRuntime, scope: String?): ChatWorkspace? {
        if (current?.scope != scope) {
            current?.close()
            current = scope?.let { key ->
                ChatWorkspace(key, MainChatRepository(runtime.api) {
                    runtime.paired.value?.takeIf { it.scope == key }?.credentials
                }).also { ws -> ws.cancelPick = { id -> runtime.cancelAutoPick(id, key) } }
            }
        }
        return current
    }

    override fun onCleared() { current?.close() }
}

internal class DraftFile(val uri: Uri, initialName: String) {
    var name by mutableStateOf(initialName)
    var path by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
    var job: Job? = null
}

internal data class RemovedFile(val index: Int, val file: DraftFile, val machine: String)

internal class ChatDraft {
    var field by mutableStateOf(TextFieldValue())
    private var quoteState by mutableStateOf<ChatLine?>(null)
    private var quoteVersion = 0L
    private var submittedQuoteVersion = 0L
    var quote: ChatLine?
        get() = quoteState
        set(value) {
            quoteVersion++
            quoteState = value
        }
    var target by mutableStateOf(DispatchTarget())
    val files = mutableStateListOf<DraftFile>()
    var machine by mutableStateOf("")
    var sending by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var client by mutableStateOf<String?>(null)
        private set
    private var submitted: Outgoing? = null
    val ready get() = !sending && (field.text.isNotBlank() || files.isNotEmpty()) && files.all { it.path.isNotEmpty() }

    fun removeFile(file: DraftFile): RemovedFile? {
        val index = files.indexOf(file)
        if (sending || index < 0) return null
        val removed = RemovedFile(index, file, machine)
        file.job?.cancel()
        files.removeAt(index)
        if (files.isEmpty()) machine = ""
        return removed
    }

    // Replay removals backwards so each index refers to its original list. Reuse completed uploads.
    fun restore(removed: List<RemovedFile>): List<DraftFile> {
        if (sending) return emptyList()
        val restart = mutableListOf<DraftFile>()
        for ((index, file, destination) in removed.asReversed()) {
            if (files.isNotEmpty() && machine != destination || files.any { it.uri == file.uri }) continue
            machine = destination
            files.add(index.coerceAtMost(files.size), file)
            if (file.path.isEmpty() && file.error == null) restart.add(file)
        }
        return restart
    }

    fun prepare(topic: String?): Pair<Outgoing, String> {
        check(ready)
        val message = Outgoing(field.text, quote, topic, files.map { it.path }, machine, target)
        if (message != submitted) client = UUID.randomUUID().toString()
        submittedQuoteVersion = quoteVersion
        submitted = message
        return message to requireNotNull(client)
    }

    fun reconcile(id: String) {
        if (client != id) return
        val pending = submitted ?: return
        if (submittedQuoteVersion == quoteVersion && pending == Outgoing(field.text, quote, pending.topic, files.map { it.path }, machine, target)) {
            field = TextFieldValue()
            quote = null
            files.clear()
            target = DispatchTarget()
            machine = ""
        }
        submitted = null
        client = null
        error = null
    }
}

internal data class ReadingPlace(val id: String, val offset: Int)

internal class ChatWorkspace(val scope: String, val repo: MainChatRepository) {
    private val jobs = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var cancelPick: suspend (String) -> AutoPickCancelResult = { AutoPickCancelResult.UNREACHABLE }
    val replies = mutableStateMapOf<String, String>()
    val replySummaries = mutableStateMapOf<String, String>()
    val drafts = mutableMapOf<String?, ChatDraft>()
    val places = mutableMapOf<String?, ReadingPlace>()
    val foldedReplies = mutableStateMapOf<String, Boolean>()

    fun review(id: String) {
        val name = repo.cards.firstOrNull { id in it.pending }?.name
            ?: repo.lines.firstOrNull { it.id == id }?.topic
        if (name.isNullOrBlank()) open(NativePage(Section.DECISION, id))
        else {
            foldedReplies.remove(id)
            open(NativePage(Section.CHAT, id, name))
        }
    }
    val lastSeen = mutableMapOf<String?, Long>()
    var topic by mutableStateOf<String?>(null)
    var jump by mutableStateOf<String?>(null)
    val navigation = mutableStateListOf<NativePage>()
    val page get() = navigation.lastOrNull()
    val notes = mutableStateMapOf<NativePage, String>()

    fun navigate(route: String) { parseRoute(route)?.let(::open) }

    fun open(destination: NativePage) {
        if (destination.kind == Section.CHAT) {
            navigation.clear()
            chatOpen = true
            topic = destination.detail.ifEmpty { null }
            jump = destination.id.ifEmpty { null }
        } else if (destination != page) {
            navigation.add(destination)
        }
    }

    fun back() {
        if (navigation.isNotEmpty()) navigation.removeAt(navigation.lastIndex)
    }
    var chatOpen by mutableStateOf(true)
    var pickMachine = ""
    var pickTarget: String? = null
    var pickScope: String? = null
    fun draft(key: String?) = drafts.getOrPut(key) { ChatDraft() }

    fun updateReply(id: String, summary: String, text: String) {
        if (text.isEmpty()) {
            replies.remove(id)
            replySummaries.remove(id)
        } else {
            replies[id] = text
            replySummaries[id] = summary
        }
    }

    fun send(key: String?) {
        val draft = draft(key)
        if (!draft.ready) return
        val (message, client) = draft.prepare(key)
        draft.sending = true
        draft.error = null
        jobs.launch {
            try {
                repo.send(message, client)
                draft.reconcile(client)
            } catch (e: IOException) {
                if (draft.client == client) {
                    draft.error = if (e is HubHttpException && e.status in 400..499) "发送失败，修改后重试"
                        else "结果待核实，请核对消息后重试"
                }
            } finally {
                draft.sending = false
            }
        }
    }

    fun upload(resolver: ContentResolver, draft: ChatDraft, file: DraftFile) {
        if (file.job?.isActive == true) return
        file.error = null
        file.job = jobs.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    resolver.query(file.uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                }
                file.name = name?.takeIf { it.isNotBlank() } ?: file.name
                file.path = repo.upload(file.name, draft.machine, DocumentBody(resolver, file.uri))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                file.error = if (e is TooLarge || (e is HubHttpException && e.status == 413)) "超过 25 MB" else "上传失败"
            }
        }
    }

    fun close() {
        jobs.cancel()
        navigation.clear()
        notes.clear()
        replies.clear()
        replySummaries.clear()
        drafts.clear()
        places.clear()
        foldedReplies.clear()
        lastSeen.clear()
    }
}

private class TooLarge : IOException()

private class DocumentBody(private val resolver: ContentResolver, private val uri: Uri) : RequestBody() {
    override fun contentType() = "application/octet-stream".toMediaType()
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) {
        try {
            require(uri.scheme == ContentResolver.SCHEME_CONTENT)
            val input = resolver.openInputStream(uri) ?: throw IOException("Document unavailable")
            input.use {
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val n = it.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > 25L * 1024 * 1024) throw TooLarge()
                    sink.write(buffer, 0, n)
                }
            }
        } catch (e: RuntimeException) {
            throw IOException("Document unavailable", e)
        }
    }
}
