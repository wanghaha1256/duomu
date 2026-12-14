package io.github.taosama.collie.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.painterResource
import io.github.taosama.collie.R
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.taosama.collie.data.*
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
    val c = collieColors
    val repo = workspace.repo
    val topic = workspace.topic
    val owner = LocalLifecycleOwner.current
    var retry by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var showPinned by rememberSaveable { mutableStateOf(false) }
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
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CollieMark(Modifier.size(22.dp))
            TextButton(onClick = { menu = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                repo.cards.firstOrNull { it.name == topic }?.let {
                    Box(Modifier.size(8.dp).background(topicTint(it.color, isSystemInDarkTheme()), CircleShape))
                    Spacer(Modifier.width(6.dp))
                }
                Text((topic?.ifEmpty { "其他提问" } ?: "全部话题") + " ▾", Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
            }
            IconButton(onClick = { workspace.open(NativePage(Section.SEARCH)) }) {
                Icon(painterResource(R.drawable.ic_chat_search), "搜索")
            }
            IconButton(onClick = { workspace.open(NativePage(Section.MORE)) }) {
                Icon(painterResource(R.drawable.ic_chat_more), "更多")
            }
        }
        if (menu) TopicDrawer(workspace) { menu = false }
        if (repo.reconnecting) {
            TextButton(onClick = { retry++ }) { Text("同步中断 · 点此重连", color = c.attn) }
        }
        HorizontalDivider(color = c.line)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(topic, repo.revision) { ChatTimeline(workspace, navigate) }
            if (repo.cards.isNotEmpty()) Box(Modifier.align(Alignment.CenterEnd)) {
                TopicRail(repo.cards, { workspace.topic = it }, { menu = true })
            }
        }
        if (data.pending.isNotEmpty() || data.blocked.isNotEmpty() || repo.pinned.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (data.pending.isNotEmpty() || data.blocked.isNotEmpty()) {
                    TextButton(onClick = showTasks) {
                        Text("待确认 ${data.pending.size} · 待回复 ${data.blocked.size}", color = c.attn)
                    }
                }
                if (repo.pinned.isNotEmpty()) {
                    TextButton(onClick = { showPinned = !showPinned }) { Text("钉住 ${repo.pinned.size} ▾") }
                }
            }
            if (showPinned) LazyColumn(Modifier.heightIn(max = 136.dp).padding(horizontal = 16.dp)) {
                items(repo.pinned) { Text(it, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall) }
            }
        }
        MainChatComposer(workspace, data)
    }
}

@Composable
private fun ChatTimeline(workspace: ChatWorkspace, navigate: (String) -> Unit) {
    val repo = workspace.repo
    val topic = workspace.topic
    val scope = rememberCoroutineScope()
    val list = remember { LazyListState() }
    val messages = remember(repo.lines, topic) {
        repo.lines.filter { topic == null || it.topic == topic }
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
            if (start != null && topic == null) repo.around(start)
        } catch (_: IOException) {
            pageError = true
        } finally { loading = false }
        withFrameNanos { }
        if (start != null && latest.any { it.id == start }) {
            locate(ReadingPlace(start, if (target == null) saved?.offset ?: 0 else 0))
        } else {
            if (target != null) unavailable = target
            if (!initialized) bottom()
        }
        if (seen == 0L) seen = if (follow) latest.lastOrNull()?.number ?: 0 else repo.readThrough
        initialized = true
        if (target != null) workspace.jump = null
    }
    LaunchedEffect(initialized, messages.lastOrNull()) {
        if (!initialized) return@LaunchedEffect
        if (follow && !list.isScrollInProgress) bottom()
    }
    LaunchedEffect(initialized) {
        if (!initialized) return@LaunchedEffect
        snapshotFlow { list.isScrollInProgress to list.canScrollForward }.collect { (moving, canScroll) ->
            if (moving) follow = false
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
                    it.id == row.key && it.role != "event"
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
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 8.dp, end = 16.dp, bottom = 20.dp)) {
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
                        Text("还没有消息", Modifier.padding(20.dp), color = collieColors.fg3)
                    }
                }
            }
            items(messages.size, key = { messages[it].id }) { index ->
                val line = messages[index]
                val card = repo.cards.firstOrNull { it.name == line.topic }
                val start = messages.getOrNull(index - 1)?.topic != line.topic
                TopicMessage(workspace, line, card, start, highlight == line.id, navigate,
                    end = messages.getOrNull(index + 1)?.topic != line.topic)
            }
        }
        unavailable?.let { id ->
            FilledTonalButton(onClick = { unavailable = null; workspace.open(NativePage(Section.MESSAGE, id)) },
                modifier = Modifier.align(Alignment.TopCenter)) { Text("未找到消息 · 查看详情") }
        }
        Row(Modifier.align(Alignment.BottomCenter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            previous?.let { saved ->
                FilledTonalButton(onClick = { scope.launch { locate(saved); previous = null } }) { Text("回原处") }
            }
            if (initialized && list.canScrollForward) {
                FilledTonalButton(onClick = {
                    previous = place()
                    scope.launch {
                        val first = unread.firstOrNull()
                        if (first == null) bottom() else locate(ReadingPlace(first.id, 0))
                    }
                }) { Text(if (unread.isEmpty()) "↓ 最新" else "↓ ${unread.size} 条新回复") }
            }
        }
    }
}
