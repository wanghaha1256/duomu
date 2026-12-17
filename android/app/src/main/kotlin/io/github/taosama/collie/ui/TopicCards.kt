package io.github.taosama.collie.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.data.TopicCard

// Keep in sync with web/app-topics.css, including the dark palette and selected border.
private val day = listOf(0x1e60d5, 0x5344cc, 0x962eb8, 0xc72472, 0xcc313d, 0xc24c15,
    0x9c6704, 0x5d7a0d, 0x17823a, 0x0a8072, 0x0973ab, 0x805236)
private val night = listOf(0x6ba6ff, 0x9a8cff, 0xd97ef5, 0xfa75b5, 0xfc7984, 0xf7925e,
    0xebb849, 0xa9cf4c, 0x52d17c, 0x45cfc2, 0x54bee8, 0xd1a07e)

internal fun topicTint(index: Int, dark: Boolean) =
    Color(0xff000000L + (if (dark) night else day)[index.coerceIn(1, 12) - 1])

@Composable
internal fun TopicChip(card: TopicCard, selected: Boolean, tag: String, select: () -> Unit) {
    val dark = isSystemInDarkTheme()
    val tint = topicTint(card.color, dark)
    val fill = if (dark) (if (selected) .22f else .16f) else (if (selected) .18f else .15f)
    val stroke = if (dark) (if (selected) .70f else .30f) else (if (selected) .66f else .26f)
    val ink = if (dark) (if (selected) .80f else .82f) else (if (selected) .68f else .76f)
    Surface(
        onClick = select,
        modifier = Modifier.testTag("$tag:${card.name}").widthIn(max = 245.dp),
        color = tint.copy(alpha = fill).compositeOver(collieColors.bg),
        contentColor = tint.copy(alpha = ink).compositeOver(collieColors.fg),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, tint.copy(alpha = stroke)),
        shape = CircleShape,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(tint, CircleShape))
            Text(card.name, Modifier.weight(1f, fill = false), maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            if (selected) Text("×")
            if (card.unread > 0) Badge(containerColor = collieColors.info, contentColor = collieColors.bg) {
                Text(card.unread.toString())
            }
            if (card.pending.isNotEmpty()) Badge(containerColor = collieColors.attn, contentColor = collieColors.bg) {
                Text("待 ${card.pending.size}")
            }
        }
    }
}

// Keep the reading order stable across live snapshots. Refresh labels and counts in place.
// Newly active topics remain discoverable even if they were in the folded group on open.
internal fun drawerOrder(previous: List<String>, current: List<TopicCard>): List<TopicCard> {
    val byName = current.associateBy { it.name }.toMutableMap()
    return previous.mapNotNull { byName.remove(it) } + byName.values
}

// Let Material handle the sheet and its header. Only claim downward motion
// left over after the expanded list has reached its first item.
internal class TopicListScroll(private val expanded: () -> Boolean) : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (expanded() && available.y > 0f) Offset(0f, available.y) else Offset.Zero

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (expanded() && available.y > 0f) Velocity(0f, available.y) else Velocity.Zero
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TopicDrawer(ws: ChatWorkspace, close: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    fun choose(name: String?) { ws.topic = name; close() }
    val sheet = rememberModalBottomSheetState()
    val list = rememberLazyListState()
    var order by remember { mutableStateOf(emptyList<String>()) }
    val ordered = remember(ws.repo.cards, order) { drawerOrder(order, ws.repo.cards) }
    SideEffect { order = ordered.map { it.name } }
    val listScroll = remember(sheet) { TopicListScroll { sheet.currentValue == SheetValue.Expanded } }
    ModalBottomSheet(
        onDismissRequest = close, sheetState = sheet, containerColor = collieColors.bg,
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.9f).padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("话题", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                TextButton(onClick = { choose(null) }) { Text("全部话题") }
                TextButton(onClick = { choose("") }) { Text("其他提问") }
                TextButton(onClick = close) { Text("关闭") }
            }
            OutlinedTextField(query, {
                query = it
                list.requestScrollToItem(0)
            }, Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("搜索话题或输入新话题") })
            val cards = remember(ordered, query) { ordered.filter { it.name.contains(query.trim(), true) } }
            if (query.isNotBlank() && cards.none { it.name == query.trim() }) {
                TextButton(onClick = { choose(query.trim()) }) { Text("带新话题发送 · " + query.trim()) }
            }
            val (history, active) = cards.partition {
                it.state == "done" && it.pending.isEmpty() && it.unread == 0
            }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f).nestedScroll(listScroll).testTag("topic-list"),
                state = list,
            ) {
                val visible = if (query.isNotBlank()) cards else active
                fun androidx.compose.foundation.lazy.LazyListScope.topicRows(rows: List<TopicCard>) {
                    items(rows, key = { "topic:" + it.name }) { card ->
                        Column(Modifier.fillMaxWidth().clickable { choose(card.name) }.padding(vertical = 3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) {
                                    TopicChip(card, ws.topic == card.name, "drawer") { choose(card.name) }
                                }
                                val state = when (card.state) {
                                    "pending" -> "待拍板"
                                    "doing" -> "进行中"
                                    else -> "已完成"
                                }
                                Text("$state · ${card.count}", style = MaterialTheme.typography.labelMedium)
                            }
                            Text(card.preview, maxLines = 1, overflow = TextOverflow.Ellipsis, color = collieColors.fg2)
                            Row {
                                TextButton(onClick = { choose(card.name) }) { Text("只看此话题") }
                                if (card.latest.isNotEmpty()) TextButton(onClick = {
                                    choose(null)
                                    ws.jump = card.latest
                                }) { Text("定位原文") }
                                card.pending.lastOrNull()?.let { id ->
                                    TextButton(onClick = { close(); ws.review(id) }) { Text("去确认") }
                                }
                            }
                        }
                        HorizontalDivider(color = collieColors.line)
                    }
                }
                topicRows(visible)
                if (query.isBlank() && history.isNotEmpty()) {
                    item("history") { FoldHeading("已完成话题", history.size, showHistory) { showHistory = !showHistory } }
                    if (showHistory) topicRows(history)
                }
            }
        }
    }
}
