package io.github.taosama.collie.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.data.ChatLine
import kotlin.math.roundToInt

internal fun receiptLabel(state: String) = when (state) {
    "queued", "received" -> "Hub 已接收"
    "started", "sending" -> "投递中"
    "submitted" -> "已投递"
    "confirmed", "delivered" -> "已送达"
    "in_session" -> "已送进会话"
    "interrupted" -> "处理受阻"
    "offline" -> "等待电脑上线"
    "failed" -> "投递失败"
    "unknown", "unconfirmed" -> "待核实"
    "replied" -> "已回复"
    else -> ""
}

@Composable
internal fun MessageRow(
    line: ChatLine,
    highlighted: Boolean,
    allowQuote: Boolean,
    quote: () -> Unit,
    detail: () -> Unit,
) {
    val c = collieColors
    var expanded by rememberSaveable(line.id) { mutableStateOf(false) }
    if (line.role == "event" && !line.decision) {
        Text(
            (if (expanded) "▾ " else "▸ ") + line.text,
            Modifier.fillMaxWidth().clickable(role = Role.Button) { expanded = !expanded }
                .heightIn(min = 48.dp).padding(vertical = 12.dp),
            style = MaterialTheme.typography.bodySmall, color = c.fg3,
            maxLines = if (expanded) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
        )
        return
    }
    val mine = line.role == "user"
    val canQuote = line.canQuote && allowQuote
    val onQuote by rememberUpdatedState(quote)
    var drag by remember { mutableFloatStateOf(0f) }
    val gesture = if (canQuote) Modifier.pointerInput(line.id) {
        val threshold = 56.dp.toPx()
        detectHorizontalDragGestures(
            onDragEnd = {
                if (drag >= threshold) onQuote()
                drag = 0f
            },
            onDragCancel = { drag = 0f },
        ) { _, dx -> drag = (drag + dx).coerceIn(0f, threshold * 1.25f) }
    } else Modifier
    Box(Modifier.fillMaxWidth()) {
        if (drag > 0f) Text("引用", Modifier.align(Alignment.CenterStart), color = c.info)
        Column(
            Modifier.fillMaxWidth().offset { IntOffset(drag.roundToInt(), 0) }.then(gesture)
                .background(if (highlighted) c.attnSoft else c.bg, RoundedCornerShape(14.dp)),
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOf(if (mine) "我" else "Collie", line.topic, receiptLabel(line.receipt))
                        .filter { it.isNotEmpty() }.joinToString(" · "),
                    Modifier.weight(1f, fill = false), color = if (line.receipt == "failed") c.danger else c.fg3,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (line.canQuote) TextButton(onClick = quote, enabled = allowQuote,
                    contentPadding = PaddingValues(horizontal = 8.dp)) { Text("引用", color = c.info) }
                else TextButton(onClick = detail) { Text("查看决定") }
            }
            val shape = RoundedCornerShape(16.dp)
            Column(
                Modifier.clip(shape).background(if (mine) c.bg3 else c.bg2)
                    .combinedClickable(onClick = { expanded = !expanded }, onClickLabel = "展开操作",
                        onLongClickLabel = if (canQuote) "引用消息" else null,
                        onLongClick = if (canQuote) quote else null)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
            ) {
                if (line.quote.isNotBlank()) {
                    Text("↳ " + line.quote, maxLines = 2, color = c.fg3,
                        style = MaterialTheme.typography.bodySmall, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                }
                val body = line.text.ifEmpty { "查看完整内容" }
                if (expanded) {
                    SelectionContainer { Text(body, color = c.fg, style = MaterialTheme.typography.bodyLarge) }
                    TextButton(onClick = detail) { Text("消息详情") }
                } else Text(body, color = c.fg, style = MaterialTheme.typography.bodyLarge,
                    maxLines = 18, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

internal fun railIndex(y: Float, height: Int, count: Int) =
    if (height <= 0 || count <= 0) -1 else (y / height * count).toInt().coerceIn(0, count - 1)

@Composable
internal fun TopicRail(cards: List<io.github.taosama.collie.data.TopicCard>, choose: (String) -> Unit, openMenu: () -> Unit) {
    val c = collieColors
    val names = cards.map { it.name }
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    var preview by remember(names) { mutableIntStateOf(-1) }
    val pick by rememberUpdatedState(choose)
    Box(Modifier.fillMaxHeight().width(44.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.fillMaxHeight(.8f).fillMaxWidth().padding(end = 6.dp)
                .clickable(role = Role.Button, onClickLabel = "选择话题", onClick = openMenu)
                .pointerInput(names) {
                    detectVerticalDragGestures(
                        onDragStart = { preview = railIndex(it.y, size.height, names.size) },
                        onDragCancel = { preview = -1 },
                        onDragEnd = {
                            names.getOrNull(preview)?.let(pick)
                            preview = -1
                        },
                    ) { change, _ -> preview = railIndex(change.position.y, size.height, names.size) }
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val segments = names.size.coerceAtMost(24)
            repeat(segments) { index ->
                val active = preview >= 0 && preview * segments / names.size == index
                Spacer(Modifier.weight(1f).padding(vertical = 2.dp).width(if (active) 10.dp else 5.dp)
                    .clip(RoundedCornerShape(4.dp)).background(
                        topicTint(cards[index * names.size / segments].color, dark).copy(alpha = if (active) 1f else .65f),
                    ))
            }
        }
        names.getOrNull(preview)?.let {
            androidx.compose.ui.window.Popup(alignment = Alignment.CenterEnd, offset = IntOffset(-80, 0)) {
                Surface(shape = RoundedCornerShape(16.dp), color = c.accent, contentColor = c.onAccent) {
                    Text(it, Modifier.widthIn(max = 220.dp).padding(14.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
