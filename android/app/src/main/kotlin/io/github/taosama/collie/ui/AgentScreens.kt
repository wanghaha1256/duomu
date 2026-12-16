package io.github.taosama.collie.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.taosama.collie.data.*
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun SessionList(ws: ChatWorkspace, data: Dashboard, version: Int) {
    var historyOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(if (ws.page?.kind == Section.PROJECTS) 1 else 0) }
    Column {
        Row {
            listOf("Worker", "项目会话", "历史").forEachIndexed { index, label ->
                FilterChip(tab == index, { tab = index }, { Text(label) })
                Spacer(Modifier.width(6.dp))
            }
        }
        when (tab) {
            0 -> LoadPage(tab, version, { ws.repo.read("/api/super", mapOf("workers" to "summary", "startup" to "1")) }) {
                val workers = (it.objects("workers") + it.objects("ended_worker_index") + ws.repo.workers)
                    .distinctBy { row -> row.string("name") }.sortedBy { row -> row.optBoolean("ended") }
                LazyColumn {
                    if (workers.isEmpty()) item { Text("暂无 Worker") }
                    val (ended, active) = workers.partition { row -> row.optBoolean("ended") }
                    fun androidx.compose.foundation.lazy.LazyListScope.workerRows(rows: List<JSONObject>) {
                        items(rows, key = { row -> row.string("name") }) { worker ->
                            val name = worker.string("name")
                            val state = workerState(worker.string("status"), worker.optBoolean("ended"))
                            GroupRow(name, worker.string("topic").ifEmpty { worker.string("title").ifEmpty { worker.string("kind") } },
                                indicator = state, dense = true) {
                                ws.open(NativePage(Section.WORKER, name))
                            }
                        }
                    }
                    workerRows(active)
                    if (ended.isNotEmpty()) item("history-heading") {
                        FoldHeading("历史子任务", ended.size, historyOpen) { historyOpen = !historyOpen }
                    }
                    if (historyOpen) workerRows(ended)
                }
            }
            1 -> LazyColumn {
                if (data.recentSessions.isEmpty()) item { Text("暂无项目会话") }
                val labels = projectLabels(data.recentSessions)
                items(data.recentSessions.sortedByDescending { it.pinned }) { session ->
                    GroupRow(session.title.ifBlank { session.pane }, labels.getValue(session.pane),
                        indicator = if (session.pinned) "置顶" else "", dense = true) {
                        ws.open(NativePage(Section.PANE, session.pane))
                    }
                }
            }
            else -> LoadPage(tab, version, { ws.repo.read("/api/history") }) {
                val history = it.objects("sessions")
                LazyColumn {
                    if (history.isEmpty()) item { Text("暂无历史会话") }
                    items(history) { row ->
                        NavRow(row.string("title").ifEmpty { row.string("name").ifEmpty { row.string("kind") } },
                            row.string("cwd") + " · " + row.string("ended").take(16)) {
                            ws.open(NativePage(Section.HISTORY, row.string("id")))
                        }
                    }
                }
            }
        }
    }
}

internal fun paneTarget(row: JSONObject): JSONObject = JSONObject().apply {
    put("kind", row.string("kind"))
    for (key in listOf("gen", "session")) row.string(key).takeIf { it.isNotBlank() }?.let { put(key, it) }
}

internal suspend fun resolveAgent(repo: MainChatRepository, page: NativePage): JSONObject {
    val row = when (page.kind) {
        Section.WORKER -> repo.worker(page.id).optJSONObject("worker")
        Section.HISTORY -> repo.read("/api/history").objects("sessions").find { it.string("id") == page.id }
        else -> repo.read("/api/state").objects("agents").find { it.string("pane_id") == page.id }
    }
    return row ?: throw IOException("Session unavailable")
}

@Composable
internal fun AgentDetail(ws: ChatWorkspace, page: NativePage, version: Int, refresh: () -> Unit) {
    LoadPage(page, version, { resolveAgent(ws.repo, page) }) { row ->
        val pane = row.string("pane_id")
        val ended = page.kind == Section.HISTORY || row.optBoolean("ended") || row.optBoolean("stopped")
        val worker = page.kind == Section.WORKER
        val title = row.string("title").ifBlank { row.string("name").ifBlank { page.id } }
        val session = row.string("session").ifBlank { row.string("stop_session") }
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 12.dp))
                    Text(listOf(row.string("kind"), row.string("machine").ifBlank { "Hub" },
                        if (ended) "已结束" else row.string("status"), row.string("cwd"))
                        .filter(String::isNotEmpty).joinToString(" · "), color = collieColors.fg3)
                }
                listOf("task" to "任务", "last_report" to "最新汇报", "note" to "进展", "last_error" to "异常").forEach { (key, label) ->
                    val body = row.string(key)
                    if (body.isNotBlank()) item {
                        Text(label, color = collieColors.info)
                        SelectionContainer { Text(body) }
                    }
                }
                val name = row.string("name")
                if (worker) items(ws.repo.lines.filter { it.worker == name && it.text.isNotEmpty() }) {
                    line -> NavRow("主会话记录", line.text) { ws.open(NativePage(Section.MESSAGE, line.id)) }
                }
                if (pane.isNotEmpty() && !ended) item {
                    NavRow("实时终端", "连续查看输出、发送指令和停止") {
                        ws.open(NativePage(Section.TERMINAL, pane, if (worker) page.id else ""))
                    }
                    NavRow("查看并答复当前弹窗") { ws.open(NativePage(Section.ASK, pane)) }
                    Routes.pane(pane)?.let { path ->
                        NavRow("完整会话与快捷键") { ws.full(path, title) }
                    }
                }
                if (session.isNotEmpty()) item {
                    Transcript(ws, row, session, version)
                }
                if (page.kind == Section.HISTORY) item {
                    if (row.optInt("tail_lines") > 0) {
                        LoadPage(page.id, version, { ws.repo.tail(page.id) }) { snapshot ->
                            SelectionContainer { Text(snapshot.string("text"), fontFamily = FontFamily.Monospace) }
                        }
                    }
                    NavRow("历史会话完整记录") { ws.full("#/h/" + android.net.Uri.encode(page.id), title) }
                }
            }
            if (!ended && (worker || pane.isNotEmpty())) AgentControls(ws, page, row, refresh)
        }
    }
}

@Composable
private fun Transcript(ws: ChatWorkspace, row: JSONObject, session: String, version: Int) {
    val params = mapOf("kind" to row.string("kind"), "cwd" to row.string("cwd"),
        "machine" to row.string("machine"), "session" to session)
    LoadPage(params, version, { ws.repo.read("/api/transcript", params) }) { result ->
        Column {
            Text("对话记录", color = collieColors.info)
            result.objects("messages").forEach { message ->
                val content = message.string("text").ifBlank { message.string("output") }
                if (content.isNotBlank()) {
                    Text(message.string("kind"), color = collieColors.fg3, style = MaterialTheme.typography.labelSmall)
                    SelectionContainer { Text(content, Modifier.padding(bottom = 8.dp)) }
                }
            }
        }
    }
}

@Composable
internal fun TerminalScreen(ws: ChatWorkspace, page: NativePage, version: Int, refresh: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    var output by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("正在连接…") }
    val target = if (page.detail.isNotEmpty()) NativePage(Section.WORKER, page.detail) else NativePage(Section.PANE, page.id)
    val scroll = rememberScrollState()
    LaunchedEffect(owner, page, version) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                try {
                    ws.repo.terminal(page.id).collect { event ->
                        when (event.type) {
                            "frame" -> {
                                val follow = !scroll.canScrollForward
                                output = event.data.string("text")
                                status = "实时输出"
                                if (follow) { withFrameNanos { }; scroll.scrollTo(scroll.maxValue) }
                            }
                            "gone" -> status = "会话已结束"
                        }
                    }
                    if (status == "会话已结束") return@repeatOnLifecycle
                } catch (_: IOException) { status = "连接中断，正在重连" }
                delay(3000)
            }
        }
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(status, Modifier.weight(1f), color = collieColors.fg2)
            TextButton(onClick = { ws.open(NativePage(Section.ASK, page.id)) }) { Text("答复弹窗") }
        }
        Surface(Modifier.weight(1f).fillMaxWidth(), color = collieColors.bg2) {
            SelectionContainer {
                Text(output, Modifier.verticalScroll(scroll).horizontalScroll(rememberScrollState()).padding(10.dp),
                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (status != "会话已结束") LoadPage(target, version, { resolveAgent(ws.repo, target) }) {
            if (it.string("pane_id") == page.id && !it.optBoolean("ended")) AgentControls(ws, target, it, refresh)
        }
    }
}

@Composable
private fun AgentControls(ws: ChatWorkspace, page: NativePage, row: JSONObject, refresh: () -> Unit) {
    val worker = page.kind == Section.WORKER
    val draft = ws.notes[page].orEmpty()
    var confirm by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun act(stop: Boolean) {
        if (sending) return
        sending = true
        scope.launch {
            try {
                val text = draft.trim()
                val result = if (worker) {
                    val created = row.string("created_at")
                    if (created.isBlank() || resolveAgent(ws.repo, page).string("created_at") != created) {
                        throw IOException("Worker changed")
                    }
                    if (stop) ws.repo.write("/api/super/stop", JSONObject().put("worker", page.id).put("created_at", created))
                    else ws.repo.write("/api/super/send", JSONObject().put("to", page.id).put("text", text))
                } else {
                    val body = JSONObject().put("expect", paneTarget(row))
                    if (!stop) body.put("text", text)
                    ws.repo.paneCommand(page.id, if (stop) "close" else "submit", body)
                }
                if (!result.optBoolean("ok") && result.string("trigger").isEmpty()) throw IOException("Unconfirmed")
                if (stop) {
                    ws.back()
                    refresh()
                } else {
                    ws.notes.remove(page)
                    notice = if (worker) "指令已排队" else "指令已提交"
                }
            } catch (_: IOException) { notice = "未确认成功，刷新核对后再操作" }
            finally { sending = false }
        }
    }
    if (notice.isNotEmpty()) Text(notice, style = MaterialTheme.typography.bodySmall)
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(draft, { ws.notes[page] = it }, Modifier.weight(1f), enabled = !sending,
            maxLines = 4, placeholder = { Text("发送指令") })
        TextButton(enabled = !sending && draft.isNotBlank(), onClick = { act(false) }) { Text("发送") }
        if (!row.optBoolean("is_router")) TextButton(enabled = !sending, onClick = { confirm = true }) {
            Text(if (worker) "停止" else "关闭会话", color = collieColors.danger)
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text(if (worker) "停止 Worker？" else "关闭当前会话？") },
        text = { Text(page.id + " 的运行将终止。") },
        confirmButton = { TextButton(onClick = { confirm = false; act(true) }) { Text("确认停止") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
}
