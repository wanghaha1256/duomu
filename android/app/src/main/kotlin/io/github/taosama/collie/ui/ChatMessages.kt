package io.github.taosama.collie.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import io.github.taosama.collie.data.TopicCard
import kotlin.math.abs
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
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
    ws: ChatWorkspace,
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
    var dragging by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    // Compose's animation clock respects the system animator duration scale, including zero.
    val position by animateFloatAsState(drag, if (dragging) snap() else tween(180), label = "quote return")
    LaunchedEffect(canQuote) {
        if (!canQuote) { dragging = false; drag = 0f }
    }
    val gesture = if (canQuote && !expanded) Modifier.pointerInput(line.id, canQuote) {
        val threshold = 56.dp.toPx()
        detectHorizontalDragGestures(
            onDragStart = { dragging = true },
            onDragEnd = {
                dragging = false
                if (drag >= threshold) onQuote()
                drag = 0f
            },
            onDragCancel = { dragging = false; drag = 0f },
        ) { _, dx ->
            val before = drag
            drag = (drag + dx).coerceIn(0f, threshold * 1.25f)
            if (before < threshold && drag >= threshold) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    } else Modifier
    Box(Modifier.fillMaxWidth()) {
        if (position > 0f) Box(Modifier.align(Alignment.CenterStart)
            .size(with(LocalDensity.current) { position.toDp().coerceAtMost(32.dp) })
            .clip(CircleShape).background(c.bg3), contentAlignment = Alignment.Center) {
            Text("↪", color = c.info)
        }
        Column(
            Modifier.fillMaxWidth().offset { IntOffset(position.roundToInt(), 0) }.then(gesture)
                .background(if (highlighted) c.attnSoft else androidx.compose.ui.graphics.Color.Transparent,
                    RoundedCornerShape(14.dp)),
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.TopEnd else Alignment.TopStart) {
                val shape = RoundedCornerShape(16.dp)
                Column(
                    (if (mine) Modifier.widthIn(max = maxWidth * .84f).clip(shape).background(if (androidx.compose.foundation.isSystemInDarkTheme()) c.bg3 else c.bg2)
                        else Modifier.fillMaxWidth()).testTag("body:${line.id}")
                        .combinedClickable(onClick = { expanded = !expanded }, onClickLabel = "展开操作",
                            onLongClickLabel = if (canQuote && !expanded) "引用消息" else null,
                            onLongClick = if (canQuote && !expanded) quote else null)
                        .padding(horizontal = if (mine) 12.dp else 0.dp, vertical = if (mine) 8.dp else 4.dp),
                ) {
                    if (line.quote.isNotBlank()) {
                        Text("↳ " + line.quote, maxLines = 2, color = c.fg3,
                            style = MaterialTheme.typography.bodySmall, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(6.dp))
                    }
                    val body = line.text.ifEmpty { "查看完整内容" }
                    if (expanded) SelectionContainer { RichMessage(ws, body, true) }
                    else RichMessage(ws, body, false)
                }
            }
            val receipt = receiptLabel(line.receipt)
            if (receipt.isNotEmpty()) Text(receipt, style = MaterialTheme.typography.labelMedium,
                color = if (line.receipt == "failed") c.danger else c.fg3)
            if (expanded || line.decision) Row {
                if (line.canQuote) TextButton(onClick = quote, enabled = allowQuote) { Text("引用") }
                TextButton(onClick = detail) { Text(if (line.decision) "查看决定" else "消息详情") }
            }
        }
    }
}

internal fun railIndex(y: Float, height: Int, count: Int) =
    if (height <= 0 || count <= 0) -1 else (y / height * count).toInt().coerceIn(0, count - 1)

internal fun railSegment(index: Int, count: Int): Int =
    if (index !in 0 until count) -1 else index * minOf(count, 24) / count

@Composable
internal fun TopicRail(
    cards: List<TopicCard>,
    choose: (String) -> Unit,
    openMenu: () -> Unit,
    content: @Composable () -> Unit = {},
) {
    val c = collieColors
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val current by rememberUpdatedState(cards)
    val pick by rememberUpdatedState(choose)
    val open by rememberUpdatedState(openMenu)
    var held by remember { mutableStateOf<List<TopicCard>?>(null) }
    var preview by remember { mutableIntStateOf(-1) }
    var vertical by remember { mutableIntStateOf(0) }
    val shown = held ?: cards
    val trackLimit = (shown.size.coerceIn(2, 24) * 24).dp
    var height by remember { mutableIntStateOf(0) }
    // Observe the stream above the list. A transparent overlay with its own input node
    // would swallow horizontal code scrolling, selection and button taps underneath.
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            val railHeight = height
            val top = (size.height - railHeight) / 2
            if (current.isEmpty() || railHeight == 0 || down.position.x < size.width - 44.dp.toPx() ||
                down.position.y - top !in 0f..railHeight.toFloat()) return@awaitEachGesture
            val frozen = current.toList()
            held = frozen
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                    if (change.id != down.id || change.isConsumed) break
                    val delta = change.position - down.position
                    if (preview < 0 && change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) break
                    if (abs(delta.x) > maxOf(viewConfiguration.touchSlop, abs(delta.y)) || abs(delta.x) > 48.dp.toPx()) break
                    if (change.changedToUp()) {
                        val target = frozen.getOrNull(preview)
                        if (target != null) {
                            change.consume()
                            if (current.any { it.name == target.name }) pick(target.name)
                        } else if (down.position.x >= size.width - 12.dp.toPx()) {
                            change.consume()
                            open()
                        }
                        break
                    }
                    if (preview < 0 && abs(delta.y) < viewConfiguration.touchSlop) continue
                    change.consume()
                    val y = change.position.y - top
                    preview = railIndex(y, railHeight, frozen.size)
                    val limit = (railHeight / 2 - 42.dp.roundToPx()).coerceAtLeast(0)
                    vertical = (y.roundToInt() - railHeight / 2 - 36.dp.roundToPx()).coerceIn(-limit, limit)
                }
            } finally {
                held = null
                preview = -1
            }
        }
    }) {
        content()
        if (shown.isNotEmpty()) Column(
            Modifier.align(Alignment.CenterEnd).heightIn(max = trackLimit).fillMaxHeight(.8f)
                .width(44.dp).onSizeChanged { height = it.height }.testTag("topic-rail"),
            horizontalAlignment = Alignment.End,
        ) {
            val segments = minOf(24, shown.size)
            repeat(segments) { i ->
                val active = railSegment(preview, shown.size) == i
                val card = shown[if (active) preview else (i * shown.size + segments - 1) / segments]
                Spacer(Modifier.weight(1f).padding(top = 1.dp, bottom = 1.dp, end = 6.dp).width(5.dp)
                    .clip(RoundedCornerShape(4.dp)).background(
                        topicTint(card.color, dark).copy(alpha = if (active) 1f else .55f)))
            }
        }
        shown.getOrNull(preview)?.let { card ->
            val gap = with(LocalDensity.current) { 24.dp.roundToPx() }
            val max = with(LocalDensity.current) {
                (LocalWindowInfo.current.containerSize.width.toDp() - 56.dp).coerceIn(1.dp, 260.dp)
            }
            androidx.compose.ui.window.Popup(alignment = Alignment.CenterEnd, offset = IntOffset(-gap, vertical)) {
                Surface(shape = RoundedCornerShape(14.dp), color = c.accent, contentColor = c.onAccent) {
                    Column(Modifier.widthIn(max = max).padding(12.dp)) {
                        Text("${preview + 1}/${shown.size} · ${card.name} · ${card.unread} 未读",
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (card.preview.isNotBlank()) Text(card.preview, maxLines = 1,
                            style = MaterialTheme.typography.bodySmall, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
