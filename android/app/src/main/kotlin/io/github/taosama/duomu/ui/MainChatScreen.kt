package io.github.taosama.duomu.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.taosama.duomu.data.*
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@Composable
internal fun MainChatScreen(
    workspace: ChatWorkspace,
    data: Dashboard,
    navigate: (String) -> Unit,
    showTasks: () -> Unit,
) {
    val c = duomuColors
    val showProcess = rememberProcessSetting().value
    val repo = workspace.repo
    val topic = workspace.topic
    val owner = LocalLifecycleOwner.current
    var retry by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(owner, repo, retry) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { repo.observe() }
    }
    LaunchedEffect(repo.lines) {
        val clients = repo.lines.mapNotNull { it.client.takeIf(String::isNotEmpty) }.toSet()
        workspace.drafts.values.forEach { draft ->
            draft.client?.takeIf { it in clients }?.let(draft::reconcile)
        }
    }
    BackHandler(enabled = topic != null) { workspace.topic = null }
    Column(Modifier.fillMaxSize().imePadding()) {
        ChatHeader(workspace) { menu = true }
        if (menu) TopicDrawer(workspace) { menu = false }
        if (repo.reconnecting) {
            TextButton(onClick = { retry++ }) { Text("同步中断 · 点此重连", color = c.attn) }
        }
        HorizontalDivider(color = c.line)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(topic, repo.revision, showProcess) { ChatTimeline(workspace, navigate, showProcess) }
        }
        MainChatComposer(workspace, data, showTasks)
    }
}

@Composable
private fun ChatTimeline(workspace: ChatWorkspace, navigate: (String) -> Unit, showProcess: Boolean) {
    val repo = workspace.repo
    val topic = workspace.topic
    val scope = rememberCoroutineScope()
    val list = remember { LazyListState() }
    val history = if (showProcess) repo.history else emptyMap()
    val messages = remember(repo.lines, history, topic, showProcess) {
        conversationRows(repo.lines, topic, showProcess, history)
    }
    val latest by rememberUpdatedState(messages)
    var initialized by remember { mutableStateOf(false) }
    var follow by remember { mutableStateOf(false) }
    var seen by remember { mutableLongStateOf(workspace.lastSeen[topic] ?: 0L) }
    var previous by remember { mutableStateOf<ReadingPlace?>(null) }
    var highlight by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var pageError by remember { mutableStateOf(false) }
    var unavailable by remember { mutableStateOf<String?>(null) }
    val unread = remember(messages, seen) { messages.unreadAfter(seen) }

    fun place(): ReadingPlace? {
        val index = list.firstVisibleItemIndex - 1
        return latest.getOrNull(index.coerceAtLeast(0))?.let {
            ReadingPlace(it.id, if (index < 0) 0 else list.firstVisibleItemScrollOffset)
        }
    }
    suspend fun bottom() {
        if (latest.isEmpty()) return
        list.scrollToItem(latest.size)
        val last = list.layoutInfo.visibleItemsInfo.lastOrNull()
        if (last != null) list.scrollBy((last.offset + last.size + list.layoutInfo.afterContentPadding -
            list.layoutInfo.viewportEndOffset).coerceAtLeast(0).toFloat())
        follow = true
    }
    suspend fun locate(target: ReadingPlace) {
        val index = latest.indexOfFirst { it.id == target.id }
        if (index < 0) return
        follow = false
        list.scrollToItem(index + 1, target.offset)
        highlight = target.id
    }
    LaunchedEffect(highlight) {
        if (highlight.isNotEmpty()) { delay(1800); highlight = "" }
    }
    LaunchedEffect(repo.loaded, workspace.jump) {
        if (!repo.loaded) return@LaunchedEffect
        val target = workspace.jump
        if (initialized && target == null) return@LaunchedEffect
        val saved = workspace.places[topic]
        val start = target ?: saved?.id ?: repo.firstUnread.takeIf { topic == null && it.isNotBlank() && !initialized }
        loading = true
        try {
            if (!topic.isNullOrEmpty()) repo.page(topic, initial = true)
            if (start != null && (topic == null || target != null)) repo.around(start)
        } catch (_: IOException) {
            pageError = true
        } finally { loading = false }
        withFrameNanos { }
        val anchor = readingAnchor(start, latest, target != null)
        if (anchor != null) {
            // Leave the preceding question in view when entering from a pending row.
            val context = if (target != null && !topic.isNullOrEmpty()) {
                (list.layoutInfo.viewportSize.height / 3).coerceAtLeast(0)
            } else 0
            locate(ReadingPlace(anchor, if (target == null && anchor == start) saved?.offset ?: 0 else -context))
        } else {
            if (target != null) {
                if (target in repo.pending) workspace.open(NativePage(Section.DECISION, target))
                else if (repo.lines.any { it.id == target }) workspace.open(NativePage(Section.MESSAGE, target))
                else unavailable = target
            }
            if (!initialized) {
                val last = latest.lastOrNull()
                if (!topic.isNullOrEmpty() && last?.decision == true) {
                    locate(ReadingPlace(last.id, -list.layoutInfo.viewportSize.height / 3))
                    highlight = ""
                } else bottom()
            }
        }
        if (seen == 0L) seen = if (follow) latest.lastOrNull { it.tracksRead }?.number ?: 0 else repo.readThrough
        initialized = true
        if (target != null) workspace.jump = null
    }
    // IME, attachment and draft height changes should only move readers already following the tail.
    LaunchedEffect(initialized) {
        if (initialized) snapshotFlow { list.layoutInfo.viewportSize.height }.collect { height ->
            if (height > 0 && follow && !list.isScrollInProgress &&
                list.layoutInfo.visibleItemsInfo.lastOrNull()?.key == latest.lastOrNull()?.id) bottom()
        }
    }
    LaunchedEffect(initialized, messages.lastOrNull()) {
        if (!initialized) return@LaunchedEffect
        if (follow && !list.isScrollInProgress) bottom()
    }
    LaunchedEffect(initialized) {
        if (!initialized) return@LaunchedEffect
        snapshotFlow { list.isScrollInProgress to list.canScrollForward }.collect { (moving, canScroll) ->
            if (moving || list.layoutInfo.visibleItemsInfo.lastOrNull()?.index != latest.size) follow = false
            else if (!canScroll) follow = true
        }
    }
    LaunchedEffect(initialized, messages) {
        if (!initialized) return@LaunchedEffect
        snapshotFlow {
            val visible = list.layoutInfo.visibleItemsInfo
            val end = list.layoutInfo.viewportEndOffset
            visible.lastOrNull { row ->
                row.offset + row.size <= end && latest.getOrNull(row.index - 1)?.let {
                    it.id == row.key && it.tracksRead
                } == true
            }?.key
        }.collectLatest { id ->
            val line = latest.firstOrNull { it.id == id } ?: return@collectLatest
            seen = maxOf(seen, line.number)
            workspace.lastSeen[topic] = seen
            if (topic == null) {
                delay(500)
                try { repo.seen(line) } catch (_: IOException) { /* next visible line retries */ }
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose { if (initialized) place()?.let { workspace.places[topic] = it } }
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 5.dp, end = 7.dp, bottom = 8.dp)) {
            item("history") {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (loading || !repo.loaded) {
                        if (!repo.reconnecting) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp))
                    } else if (pageError || repo.hasMore(topic)) {
                        TextButton(onClick = {
                            if (!loading) scope.launch {
                                loading = true
                                pageError = false
                                try { repo.page(topic) } catch (_: IOException) { pageError = true }
                                finally { loading = false }
                            }
                        }) { Text(if (pageError) "加载历史失败 · 重试" else "加载更早消息") }
                    } else if (messages.isEmpty()) {
                        Text("还没有消息", Modifier.padding(20.dp), color = duomuColors.fg3)
                    }
                }
            }
            items(messages.size, key = { messages[it].id }) { index ->
                val line = messages[index]
                val card = repo.cards.firstOrNull { it.name == line.topic }
                val start = messages.getOrNull(index - 1)?.topic != line.topic
                TopicMessage(workspace, line, card, start, highlight == line.id, navigate,
                    end = messages.getOrNull(index + 1)?.topic != line.topic, showProcess = showProcess)
            }
        }
        unavailable?.let { id ->
            FilledTonalButton(onClick = { unavailable = null; workspace.open(NativePage(Section.MESSAGE, id)) },
                modifier = Modifier.fillMaxWidth()) { Text("未找到消息 · 查看详情") }
        }
        val saved = previous
        if (initialized && (saved != null || list.canScrollForward)) {
            FilledTonalButton(onClick = {
                scope.launch {
                    if (saved != null) {
                        locate(saved)
                        previous = null
                    } else {
                        previous = place()
                        val first = unread.firstOrNull()
                        if (first == null) bottom() else locate(ReadingPlace(first.id, 0))
                    }
                }
            }) {
                Text(when {
                    saved != null -> "回原处"
                    unread.isEmpty() -> "↓ 最新"
                    else -> "↓ ${unread.size} 条新回复"
                })
            }
        }
    }
}
