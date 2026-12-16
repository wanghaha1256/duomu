package io.github.taosama.collie.ui

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.data.*
import io.github.taosama.collie.sync.canWriteReply
import java.io.IOException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun TopicMessage(
    ws: ChatWorkspace, line: ChatLine, card: TopicCard?, start: Boolean,
    highlighted: Boolean, navigate: (String) -> Unit, end: Boolean = true, showProcess: Boolean = true,
) {
    val draft = ws.draft(ws.topic)
    val tint = card?.let { topicTint(it.color, isSystemInDarkTheme()) }
    // Keep one lazy item per message so an existing reading anchor survives paging.
    val paint = if (tint == null) Modifier else Modifier.drawBehind {
        val r = minOf(14.dp.toPx(), size.height / 2)
        val w = 2.dp.toPx()
        val edge = Path().apply {
            if (start) {
                moveTo(r + w / 2, w / 2)
                arcTo(Rect(w / 2, w / 2, w / 2 + 2*r, w / 2 + 2*r), 270f, -90f, false)
            } else moveTo(w / 2, 0f)
            lineTo(w / 2, if (end) size.height - r - w / 2 else size.height)
            if (end) arcTo(Rect(w / 2, size.height - 2*r - w / 2, 2*r + w / 2, size.height - w / 2),
                180f, -90f, false)
        }
        drawPath(edge, tint.copy(alpha = .45f), style = Stroke(w))
        edge.lineTo(size.width, size.height)
        edge.lineTo(size.width, 0f)
        edge.close()
        drawPath(edge, Brush.horizontalGradient(listOf(tint.copy(alpha = .06f), tint.copy(alpha = 0f)),
            endX = size.width * .35f))
    }
    Box(Modifier.fillMaxWidth().padding(top = if (start) 5.dp else 0.dp).then(paint)) {
        Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 2.dp, top = 2.dp, bottom = if (end) 5.dp else 2.dp)) {
            if (card != null && start) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { ws.topic = if (ws.topic == card.name) null else card.name },
                        contentPadding = PaddingValues(end = 10.dp),
                        modifier = Modifier.testTag("message:${line.id}:${card.name}").widthIn(max = 240.dp)) {
                        Text(card.name, color = collieColors.fg2, style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    HorizontalDivider(Modifier.weight(1f), color = collieColors.line)
                }
            }
            val assistant = line.role == "collie"
            if (assistant && ws.foldedReplies[line.id] == true) {
                FoldedReply(line, line.id in ws.repo.pending) { ws.foldedReplies.remove(line.id) }
                return@Column
            }
            Row(Modifier.fillMaxWidth()) {
                Box(Modifier.weight(1f)) {
                    MessageRow(ws, line, highlighted, !draft.sending, showReceipt = showProcess,
                        quote = { draft.quote = line },
                        detail = { if (line.decision) Routes.decision(line.id)?.let(navigate)
                            else ws.open(NativePage(Section.MESSAGE, line.id)) })
                }
                if (assistant) FoldReplyButton(line.id) { ws.foldedReplies[line.id] = true }
            }
            val readingTopic = !ws.topic.isNullOrEmpty()
            if (showProcess || readingTopic) InlineDecision(ws, line, navigate)
            if (showProcess) WorkerLinks(ws, line)
            AttachmentLinks(ws, line, includeLinks = false)
        }
    }
}

@Composable
private fun InlineDecision(ws: ChatWorkspace, line: ChatLine, navigate: (String) -> Unit) {
    if (line.decision && line.id !in ws.repo.pending) {
        val record = ws.repo.history[line.id]
        if (record != null) {
            SettledChip(record.label) {
                if (record.replyId != null) ws.open(NativePage(Section.MESSAGE, record.replyId))
                else Routes.decision(line.id)?.let(navigate)
            }
        } else if (line.check) {
            // A missing pending row can also mean an expired entry. Verify before labelling.
            LaunchedEffect(line.id) {
                try {
                    ws.repo.read("/api/super/decision", mapOf("id" to line.id)).settledChoice()
                        ?.let { ws.repo.recordDecision(line.id, it) }
                } catch (_: IOException) { /* keep the original detail accessible */ }
            }
        }
    }
    if (line.id in ws.repo.pending && line.decision) {
        val item = ws.repo.decisionItems[line.id]
        DecisionActions(ws, NativePage(Section.DECISION, line.id), line.options, line.check, "",
            item?.canWriteReply == true, false) {}
    }
}

@Composable
private fun WorkerLinks(ws: ChatWorkspace, line: ChatLine) {
    val worker = if (line.worker.isEmpty()) null else ws.repo.workers.firstOrNull { it.string("name") == line.worker }
    if (worker != null) {
        NavRow(line.worker, worker.string("status") + " · 查看汇报和终端") {
            ws.open(NativePage(Section.WORKER, line.worker))
        }
    } else if (line.pane.isNotEmpty()) {
        NavRow("打开 Agent 会话") { ws.open(NativePage(Section.PANE, line.pane)) }
    }
}

@Composable
internal fun DecisionScreen(ws: ChatWorkspace, page: NativePage, version: Int, refresh: () -> Unit) {
    val pane = page.kind == Section.ASK
    val key = if (pane) "pane" else "id"
    LoadPage(page, version, { ws.repo.read("/api/super/decision", mapOf(key to page.id)) }) { detail ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(detail.string("task").ifBlank { page.id }, style = MaterialTheme.typography.titleLarge)
            SelectionContainer { Text(detail.string("summary")) }
            val options = detail.strings("options")
            if (detail.string("status") == "open") {
                DecisionActions(ws, page, options, detail.string("kind") == "check",
                    detail.string("sig"), !pane && !detail.optBoolean("require_choice") && options.isNotEmpty(), true, refresh)
            } else {
                val label = detail.settledChoice()
                if (label == null) Text("该事项已处理或已失效", color = collieColors.fg3)
                else SettledChip(label)
            }
            if (pane) NavRow("查看实时终端") { ws.open(NativePage(Section.TERMINAL, page.id)) }
            else NavRow("返回原消息") { ws.open(NativePage(Section.CHAT, page.id)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DecisionActions(
    ws: ChatWorkspace, page: NativePage, options: List<String>, check: Boolean,
    signature: String, allowReply: Boolean, detail: Boolean, refresh: () -> Unit,
) {
    val pane = page.kind == Section.ASK
    val typed = ws.replies[page.id].orEmpty()
    var status by remember(page) { mutableStateOf("") }
    var busy by remember(page) { mutableStateOf(false) }
    var writing by remember(page) { mutableStateOf(false) }
    var resolved by remember(page) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun submit(choice: String? = null, reply: String? = null) {
        if (busy || resolved) return
        busy = true
        scope.launch {
            try {
                val key = if (pane) "pane" else "id"
                val current = ws.repo.read("/api/super/decision", mapOf(key to page.id))
                if (current.string(key) != page.id || current.string("status") != "open" ||
                    (pane && (signature.isBlank() || current.string("sig") != signature)) ||
                    (check && current.string("kind") != "check") ||
                    (choice != null && choice !in current.strings("options")) ||
                    (reply != null && (current.optBoolean("require_choice") || current.string("kind") != "options"))
                ) {
                    status = "内容已变化，请刷新后重新选择"
                    return@launch
                }
                val body = JSONObject().put(key, page.id)
                if (pane) body.put("sig", signature)
                if (choice != null) body.put("choice", choice)
                if (reply != null) body.put("reply", reply)
                if (!ws.repo.write("/api/super/decide", body).optBoolean("ok")) throw IOException()
                if (reply != null) ws.updateReply(page.id, "", "")
                resolved = true
                val label = when {
                    check -> "已看"
                    choice != null -> "已选 · $choice"
                    else -> "已回复 · $reply"
                }
                if (!pane) ws.repo.recordDecision(page.id, label)
                status = label
                refresh()
            } catch (_: IOException) { status = "状态待核实，请刷新后确认" }
            finally { busy = false }
        }
    }
    if (!resolved) {
        if (check) Button(onClick = { submit() }, enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("已看") }
        DecisionOptions(options, !busy) { submit(it) }
        if (allowReply && !writing && !busy) {
            WriteReplyButton {
                val item = ws.repo.decisionItems[page.id]
                if (item == null) writing = true
                else scope.launch {
                    busy = true
                    try {
                        openDecisionReply(item, page.id, false, { id ->
                            status = if (ws.cancelPick(id).message == null) "" else "请核对自动选择状态"
                        }) { writing = true }
                    } finally { busy = false }
                }
            }
        }
        if (allowReply && writing) {
            OutlinedTextField(typed, { ws.updateReply(page.id, page.id, it) }, Modifier.fillMaxWidth(),
                label = { Text("自己写") }, enabled = !busy, maxLines = 5)
            Button(onClick = { submit(reply = typed.trim()) }, enabled = !busy && typed.isNotBlank()) { Text("提交答复") }
        }
        if (detail && !check && options.isEmpty()) {
            Text("当前弹窗没有可直接选择的选项。请核对会话内容。")
            if (pane) NavRow("打开会话") { ws.open(NativePage(Section.PANE, page.id)) }
        }
    }
    if (resolved) SettledChip(status) else if (status.isNotEmpty()) Text(status, color = collieColors.info)
}

@Composable
internal fun InboxList(ws: ChatWorkspace, data: Dashboard) {
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    val visible = data.inbox.filter { it.name.contains(query, true) || it.preview.contains(query, true) }
    Column {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().onFocusChanged { searching = it.hasFocus }, label = { Text("搜索收件箱") }, singleLine = true)
        if (!searching) Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { ws.full(Routes.inbox(), "收件箱高级功能") }) { Text("高级功能") }
            TextButton(onClick = { ws.full("#/auto/hooks", "接入与规则") }) { Text("接入与规则") }
        }
        LazyColumn {
            if (visible.isEmpty()) item { Text(if (data.inboxFetchedAt == null) "等待同步" else "暂无消息") }
            items(visible, key = { it.id }) { item ->
                GroupRow(item.name, item.preview, unread = item.unread) {
                    ws.open(NativePage(Section.CONVERSATION, item.chat, machine = item.channel))
                }
            }
        }
    }
}

@Composable
internal fun ConversationDetail(ws: ChatWorkspace, page: NativePage, version: Int, refresh: () -> Unit) {
    val id = page.machine + ":" + page.id
    val route = Routes.inbox(page.machine, page.id, page.detail.ifEmpty { null }) ?: Routes.inbox()
    val draft = ws.notes[page].orEmpty()
    val scope = rememberCoroutineScope()
    var confirmation by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    Column {
        TextButton(onClick = { ws.full(route, "收件箱高级功能") }) { Text("线程、附件与高级功能") }
        if (page.machine == "github") {
            LoadPage(id, version, { ws.repo.read("/api/inbox") }) { json ->
                val item = json.optJSONObject("channels")?.optJSONObject("github")?.optJSONObject("view")
                    .objects("items").firstOrNull { it.string("id") == page.id }
                Text(listOf(item.string("title"), item.string("repo"), item.string("summary"), item.string("body"))
                    .filter(String::isNotBlank).joinToString("\n").ifEmpty { "此事项已更新" })
            }
            return@Column
        }
        LoadPage(id, version, { ws.repo.read("/api/inbox/conv", mapOf("id" to id)) }) { response ->
            val conv = response.optJSONObject("conv")
            val title = conv.string("name").ifBlank { id }
            val sender = conv.string("send_as")
            Text(title, style = MaterialTheme.typography.titleLarge)
            val rows = response.objects("msgs")
            LazyColumn(Modifier.weight(1f), reverseLayout = true) {
                items(rows.asReversed()) { msg ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(if (msg.optBoolean("mine")) "我" else msg.string("sender_name").ifEmpty { msg.string("sender") },
                            style = MaterialTheme.typography.labelLarge, color = collieColors.info)
                        SelectionContainer { Text(msg.string("text")) }
                        MessageLinks(ws, msg.string("text"))
                    }
                }
                if (rows.isEmpty()) item { Text("暂无消息") }
            }
            if (result.isNotBlank()) Text(result, color = collieColors.attn)
            if (sender in setOf("self", "bot") && conv.string("id") == id && page.detail.isBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(draft, { ws.notes[page] = it }, Modifier.weight(1f), enabled = !busy,
                        maxLines = 4, label = { Text("回复 $title") })
                    TextButton(enabled = draft.isNotBlank() && !busy, onClick = { confirmation = true }) { Text("发送") }
                }
                if (confirmation) AlertDialog(onDismissRequest = { confirmation = false },
                    title = { Text("确认发给 $title？") }, text = { Text((if (sender == "self") "本人" else "机器人") + " · " + draft) },
                    dismissButton = { TextButton(onClick = { confirmation = false }) { Text("取消") } },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmation = false
                            busy = true
                            scope.launch {
                                try {
                                    val ack = ws.repo.write("/api/inbox/reply", JSONObject().put("id", id).put("text", draft))
                                    if (!ack.optBoolean("ok")) throw IOException()
                                    ws.notes.remove(page)
                                    result = "已提交 · " + ack.string("state")
                                    refresh()
                                } catch (_: IOException) { result = "结果待核实，请刷新核对" }
                                finally { busy = false }
                            }
                        }) { Text("确认发送") }
                    })
            }
        }
    }
}
