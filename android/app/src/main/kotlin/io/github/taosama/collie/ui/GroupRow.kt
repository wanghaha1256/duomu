package io.github.taosama.collie.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.data.ProjectSession

internal fun projectLabels(sessions: List<ProjectSession>): Map<String, String> {
    val paths = sessions.groupBy { it.machine }.mapValues { (_, rows) ->
        rows.map { it.path.trimEnd('/') }.distinct().groupBy { it.substringAfterLast('/') }
    }
    return sessions.associate { session ->
        val path = session.path.trimEnd('/')
        val peers = paths[session.machine]?.get(path.substringAfterLast('/')).orEmpty()
        val parts = path.split('/')
        val suffix = (1..parts.size).asSequence().map { parts.takeLast(it).joinToString("/") }
            .firstOrNull { short -> peers.none { it != path && (it == short || it.endsWith("/" + short)) } } ?: path
        session.pane to listOf(session.machine, suffix).filter(String::isNotBlank).joinToString(" · ")
    }
}

internal fun workerState(status: String, ended: Boolean) = when {
    ended -> "已结束"
    status in setOf("running", "working", "busy") -> "进行中"
    status in setOf("blocked", "waiting", "waiting_human") -> "等待中"
    status == "idle" -> "空闲"
    status == "offline" -> "离线"
    else -> status
}

@Composable
internal fun StatusDot(state: String) {
    val c = collieColors
    val color = when (state) {
        "work", "进行中" -> c.info
        "offline", "wait", "stalled", "等待中", "离线" -> c.attn
        "ship", "已结束" -> c.ok
        else -> c.fg4
    }
    Box(Modifier.size(8.dp).background(color, CircleShape))
}

@Composable
internal fun GroupDivider() {
    HorizontalDivider(Modifier.padding(start = 28.dp, end = 12.dp), color = collieColors.line)
}

@Composable
internal fun GroupRow(title: String, summary: String, indicator: String = "", unread: Int = 0, dense: Boolean = false, open: () -> Unit) {
    val c = collieColors
    Column(Modifier.fillMaxWidth().background(c.bg).clickable(role = Role.Button, onClick = open)) {
        Row(Modifier.fillMaxWidth().heightIn(min = if (dense) 48.dp else 60.dp).padding(horizontal = 12.dp, vertical = if (dense) 4.dp else 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (indicator.isNotBlank()) StatusDot(indicator)
            Column(Modifier.weight(1f)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                if (summary.isNotBlank()) Text(summary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = c.fg3, style = MaterialTheme.typography.bodySmall)
            }
            if (indicator.isNotBlank()) Text(indicator, Modifier.widthIn(max = 76.dp),
                color = c.fg3, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (unread > 0) Badge(containerColor = c.info, contentColor = c.bg) { Text("$unread 未读") }
        }
        GroupDivider()
    }
}
