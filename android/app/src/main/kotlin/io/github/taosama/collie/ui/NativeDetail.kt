package io.github.taosama.collie.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.data.*
import java.io.IOException
import org.json.JSONObject

internal val fullPages = listOf(
    "首页与项目" to "#/", "主会话完整功能" to "#/collie", "自动化" to "#/auto",
    "定时任务" to "#/auto/timers", "监听规则与消息触发" to "#/auto/hooks/ext/larkx",
    "接入与扩展" to "#/auto/hooks", "扩展市场" to "#/auto/hooks/markets",
    "Webhook 与来源策略" to "#/auto/hooks/webhooks", "自动回复" to "#/auto/hooks/reply",
    "飞书机器人" to "#/auto/hooks/ext/lark-bot", "GitHub" to "#/auto/hooks/ext/github",
    "小模型" to "#/auto/hooks/ext/small-model", "收件箱高级功能" to "#/auto/inbox",
    "事件" to "#/auto/events/events", "线程" to "#/auto/events/threads",
    "活动日志" to "#/auto/events/logs", "记忆与文件" to "#/auto/memory",
    "知识库" to "#/auto/kb", "知识图谱" to "#/auto/kb/map", "知识库设置" to "#/auto/kb/settings",
    "设备连接" to "#/devices/connect", "机器与订阅" to "#/devices/machines",
    "用量统计" to "#/devices/stats", "全局设置" to "#/auto/settings", "偏好与通知" to "#/prefs",
    "更新日志" to "#/changelog", "工作台" to "#/wb", "工作台模块" to "#/wb/_/modules",
    "工作台概览" to "#/wb/_/overview", "工作台消息" to "#/wb/_/messages",
    "工作台设置" to "#/wb/_/settings", "今日完成" to "#/wb/_/completed/all",
)

internal fun ChatWorkspace.full(hash: String, title: String) = open(NativePage(Section.WEB, hash, title))

@Composable
internal fun NativeDetail(ws: ChatWorkspace, page: NativePage, data: Dashboard, sync: () -> Unit) {
    if (page.kind == Section.WEB) {
        HubWebScreen(ws, page)
        return
    }
    var version by remember { mutableIntStateOf(0) }
    val refresh = { version++; sync() }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = ws::back) { Text("返回") }
            Text(page.kind.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            if (page.kind != Section.MORE) TextButton(onClick = refresh) { Text("刷新") }
        }
        HorizontalDivider(color = collieColors.line)
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp)) {
            when (page.kind) {
                Section.MORE -> MoreScreen(ws)
                Section.SEARCH -> HubSearch(ws, data)
                Section.PROJECTS, Section.WORKERS -> SessionList(ws, data, version)
                Section.WORKER, Section.PANE, Section.HISTORY -> AgentDetail(ws, page, version, refresh)
                Section.TERMINAL -> TerminalScreen(ws, page, version, refresh)
                Section.ASK, Section.DECISION -> DecisionScreen(ws, page, version, refresh)
                Section.INBOX -> InboxList(ws, data)
                Section.CONVERSATION -> ConversationDetail(ws, page, version, refresh)
                Section.TASK, Section.DELIVERY -> TaskScreen(ws, data, page, version)
                Section.FILE -> FileScreen(ws, page, version)
                Section.MESSAGE -> MessageDetail(ws, page, version)
                Section.COMPLETED -> LazyColumn {
                    items(data.completed) { task ->
                        NavRow(task.title, task.path) { ws.open(NativePage(Section.TASK, task.path)) }
                    }
                    item { NavRow("查看工作台全部已完成事项") { ws.full(Routes.completed(), "今日完成") } }
                }
                Section.DEVICES, Section.MACHINE -> LazyColumn {
                    item { NavRow("机器状态与订阅", "资源监控、磁盘与诊断") { ws.full(Routes.devices(), "机器与订阅") } }
                    item { NavRow("用量统计") { ws.full("#/devices/stats", "用量统计") } }
                    item { NavRow("设备连接") { ws.full("#/devices/connect", "设备连接") } }
                    items(data.nodes) { node ->
                        NavRow(node.name, listOf(if (node.online) "在线" else "离线", node.os, node.version,
                            "${node.sessions} 个会话").joinToString(" · ")) { ws.full(Routes.devices(), "机器状态") }
                    }
                }
                Section.TIMERS -> LazyColumn {
                    item { NavRow("管理定时任务") { ws.full(Routes.timers(), "定时任务") } }
                    items(data.timers) { timer ->
                        NavRow(timer.text, timer.spec) { ws.full(Routes.timers(), "定时任务") }
                    }
                }
                Section.CHAT, Section.WEB -> Unit
            }
        }
    }
}

@Composable
internal fun NavRow(title: String, summary: String = "", open: () -> Unit) {
    Surface(onClick = open, modifier = Modifier.fillMaxWidth(), color = collieColors.bg) {
        Row(Modifier.heightIn(min = 50.dp).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (summary.isNotBlank()) Text(summary, color = collieColors.fg3, maxLines = 3,
                    style = MaterialTheme.typography.bodySmall, overflow = TextOverflow.Ellipsis)
            }
            DisclosureChevron()
        }
    }
    HorizontalDivider(color = collieColors.line)
}

@Composable
private fun MoreScreen(ws: ChatWorkspace) {
    LazyColumn {
        items(listOf(Section.SEARCH, Section.WORKERS, Section.PROJECTS, Section.INBOX, Section.COMPLETED)) {
            NavRow(it.title) { ws.open(NativePage(it)) }
        }
        item { Text("Web 完整功能 · 应用内打开", Modifier.padding(12.dp), color = collieColors.info) }
        items(fullPages) { (title, hash) -> NavRow(title) { ws.full(hash, title) } }
    }
}

@Composable
internal fun LoadPage(
    id: Any, version: Int, load: suspend () -> JSONObject,
    content: @Composable (JSONObject) -> Unit,
) {
    var error by remember(id, version) { mutableStateOf(false) }
    var result by remember(id, version) { mutableStateOf<JSONObject?>(null) }
    var retry by remember(id) { mutableIntStateOf(0) }
    LaunchedEffect(id, version, retry) {
        error = false
        try { result = load() } catch (_: IOException) { error = true }
    }
    when {
        error -> TextButton(onClick = { retry++ }) { Text("读取失败，点此重试") }
        result == null -> CircularProgressIndicator(Modifier.padding(16.dp))
        else -> content(requireNotNull(result))
    }
}

@Composable
private fun HubSearch(ws: ChatWorkspace, data: Dashboard) {
    val page = NativePage(Section.SEARCH)
    val text = ws.notes[page].orEmpty()
    Column {
        OutlinedTextField(text, { ws.notes[page] = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("搜索消息、话题、任务和 Worker") })
        val q = text.trim()
        if (q.isBlank()) return@Column
        LoadPage(q, 0, {
            kotlinx.coroutines.delay(300)
            ws.repo.read("/api/super/search", mapOf("q" to q, "workers" to "1", "limit" to "50"))
        }) { result ->
            val topics = ws.repo.cards.filter { it.name.contains(q, true) }
            val tasks = data.tasks.filter { it.title.contains(q, true) || it.summary.contains(q, true) }
            val hits = result.objects("results")
            val workers = result.objects("workers")
            LazyColumn {
                if (topics.isEmpty() && tasks.isEmpty() && hits.isEmpty() && workers.isEmpty()) item { Text("暂无匹配") }
                items(topics) { card -> NavRow(card.name, "话题") { ws.open(NativePage(Section.CHAT, detail = card.name)) } }
                items(tasks) { task -> NavRow(task.title, task.summary) { ws.open(NativePage(Section.TASK, task.path)) } }
                items(workers) { worker ->
                    NavRow(worker.string("title").ifBlank { worker.string("name") }, worker.string("snippet")) {
                        ws.open(NativePage(Section.WORKER, worker.string("name")))
                    }
                }
                items(hits) { hit ->
                    NavRow(hit.string("title").ifBlank { hit.string("topic").ifBlank { "主会话" } }, hit.string("snippet")) {
                        val id = hit.string("id")
                        when {
                            Routes.entry(id) != null -> ws.open(NativePage(Section.CHAT, id))
                            hit.string("topic").isNotEmpty() -> ws.open(NativePage(Section.CHAT, detail = hit.string("topic")))
                            else -> ws.full(Routes.home(), "主会话搜索")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskScreen(ws: ChatWorkspace, data: Dashboard, page: NativePage, version: Int) {
    val task = data.tasks.find { it.path == page.id }
    val route = Routes.task(page.id)
    LazyColumn {
        item {
            Text(task?.title ?: page.id.substringAfterLast('/'), Modifier.padding(vertical = 10.dp),
                style = MaterialTheme.typography.headlineMedium)
            if (task != null) Text(listOf(task.status, task.summary, task.goal, task.next).filter { it.isNotBlank() }.joinToString("\n"))
        }
        task?.decision?.let(Routes::decision)?.let { routeId ->
            item { NavRow("查看待确认") { ws.navigate(routeId) } }
        }
        items(task?.workerNames.orEmpty().ifEmpty { listOfNotNull(task?.worker?.takeIf { it.isNotBlank() }).toSet() }.toList()) { name ->
            NavRow(name, "查看 Worker 汇报与终端") { ws.open(NativePage(Section.WORKER, name)) }
        }
        task?.pane?.let(Routes::pane)?.let { pane -> item { NavRow("打开会话") { ws.navigate(pane) } } }
        if (page.kind == Section.TASK && task != null && Routes.deliveryFor(task) != null) {
            item { NavRow("查看交付") { ws.open(NativePage(Section.DELIVERY, page.id)) } }
        }
        if (page.kind == Section.DELIVERY) item {
            LoadPage(page.id, version, { ws.repo.read("/api/super/task/delivery", mapOf("path" to page.id)) }) {
                val delivery = parseDelivery(it)
                Column {
                    Text(delivery.summary.ifBlank { delivery.status })
                    delivery.artifacts.forEach { file ->
                        NavRow(file.name.ifBlank { file.path }, file.kind) {
                            ws.open(NativePage(Section.FILE, file.path, file.name, task?.machineId.orEmpty()))
                        }
                    }
                }
            }
        }
        item {
            LoadPage("body:" + page.id, version, { ws.repo.read("/api/super/memory", mapOf("file" to page.id)) }) {
                SelectionContainer { Text(it.optJSONObject("file").string("text"), Modifier.padding(vertical = 12.dp)) }
            }
        }
        val full = if (page.kind == Section.DELIVERY) Routes.delivery(page.id) else route
        if (full != null) item { NavRow("完整任务与变更") { ws.full(full, page.kind.title) } }
    }
}
