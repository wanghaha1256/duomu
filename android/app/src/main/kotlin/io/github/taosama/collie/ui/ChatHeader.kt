package io.github.taosama.collie.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.R
import io.github.taosama.collie.data.ChatRouter
import kotlin.math.abs

internal fun nextTopic(names: List<String?>, current: String?, dx: Float, dy: Float, threshold: Float): String? {
    if (abs(dx) < threshold || abs(dx) <= abs(dy)) return current
    val index = names.indexOf(current)
    if (index < 0) return current
    val next = index + if (dx < 0) 1 else -1
    return if (next in names.indices) names[next] else current
}

internal fun routerCaption(router: ChatRouter, compact: Boolean): String {
    val status = when (router.status) {
        "working" -> "处理中"
        "compacting" -> "压缩上下文"
        "idle" -> "空闲"
        "starting" -> "启动中"
        "blocked" -> "等待确认"
        "dreaming" -> "整理记忆"
        "offline" -> "离线"
        "sleeping" -> "休眠"
        else -> router.status
    }
    val effort = when (router.effort) {
        "low" -> "低"
        "medium" -> "中"
        "high" -> "高"
        "xhigh" -> "极高"
        "max" -> "最高"
        else -> router.effort
    }
    val model = if (compact) router.model.substringAfterLast('/').ifBlank { router.model } else router.model
    return listOf(status, model, if (!compact && effort.isNotEmpty()) "思考 $effort" else effort)
        .filter { it.isNotBlank() }.joinToString(" · ")
}

@Composable
internal fun ChatHeader(ws: ChatWorkspace, onOpen: () -> Unit) {
    val repo = ws.repo
    val current = ws.topic
    val card = repo.cards.find { it.name == current }
    val c = collieColors
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 14.dp, end = 4.dp)
        .testTag("chat-header"), verticalAlignment = Alignment.CenterVertically) {
        CollieMark(Modifier.size(22.dp))
        BoxWithConstraints(Modifier.weight(1f)) {
            val caption = routerCaption(repo.router, maxWidth < 236.dp || LocalDensity.current.fontScale > 1.1f)
            Column(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("topic-title")
                    .pointerInput(ws, current) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val order = buildList<String?> {
                                add(null)
                                addAll(repo.topics)
                                if (current == "" || repo.lines.any { it.topic.isBlank() && it.role != "event" }) add("")
                            }
                            while (true) {
                                val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                                if (change.id != down.id || change.isConsumed) break
                                val delta = change.position - down.position
                                if (delta.getDistance() > viewConfiguration.touchSlop) change.consume()
                                if (!change.pressed) {
                                    val next = nextTopic(order, current, delta.x, delta.y, 28.dp.toPx())
                                    if (next != current && (next.isNullOrEmpty() || next in repo.topics)) ws.topic = next
                                    break
                                }
                            }
                        }
                    }
                    .clickable(role = Role.Button, onClickLabel = "选择话题", onClick = onOpen)
                    .padding(horizontal = 9.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (card != null) {
                        Box(Modifier.size(8.dp).background(topicTint(card.color, isSystemInDarkTheme()), CircleShape))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text((current?.ifEmpty { "其他提问" } ?: "全部话题") + " ▾",
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = c.fg, style = MaterialTheme.typography.titleLarge)
                }
                if (caption.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (repo.router.status.isNotBlank()) {
                            val color = when (repo.router.status) {
                                "working", "starting", "compacting" -> c.info
                                "blocked", "offline" -> c.attn
                                else -> c.fg4
                            }
                            Box(Modifier.size(6.dp).background(color, CircleShape))
                            Spacer(Modifier.width(5.dp))
                        }
                        Text(caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, color = c.fg2)
                    }
                }
            }
        }
        IconButton(onClick = { ws.open(NativePage(Section.SEARCH)) }) {
            Icon(painterResource(R.drawable.ic_chat_search), "搜索", tint = c.fg)
        }
        IconButton(onClick = { ws.open(NativePage(Section.MORE)) }) {
            Icon(painterResource(R.drawable.ic_chat_more), "更多", tint = c.fg)
        }
    }
}
