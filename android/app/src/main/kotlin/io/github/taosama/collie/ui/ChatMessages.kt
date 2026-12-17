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
import androidx.compose.ui.platform.LocalDensity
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
    showReceipt: Boolean = true,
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
                        .padding(horizontal = if (mine) 12.dp else 0.dp, vertical = if (mine) 6.dp else 1.dp),
                ) {
                    if (line.role != "collie" && line.quote.isNotBlank()) {
                        Text("↳ " + line.quote, maxLines = 2, color = c.fg3,
                            style = MaterialTheme.typography.bodySmall, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(3.dp))
                    }
                    val body = line.text.ifEmpty { "查看完整内容" }
                    if (expanded) SelectionContainer { RichMessage(ws, body, true) }
                    else RichMessage(ws, body, false)
                }
            }
            val receipt = if (showReceipt || line.receipt == "failed") receiptLabel(line.receipt) else ""
            if (receipt.isNotEmpty()) Text(receipt, style = MaterialTheme.typography.labelMedium,
                color = if (line.receipt == "failed") c.danger else c.fg3)
            if (expanded) Row {
                if (line.canQuote) TextButton(onClick = quote, enabled = allowQuote) { Text("引用") }
                TextButton(onClick = detail) { Text(if (line.decision) "查看决定" else "消息详情") }
            }
        }
    }
}
