package io.github.taosama.collie.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.R
import io.github.taosama.collie.data.Dashboard
import io.github.taosama.collie.data.statusCounts

@Composable
internal fun CompanionTabs(selected: Int, onClick: (Int) -> Unit) {
    val colors = collieColors
    Column(Modifier.background(colors.bg).navigationBarsPadding()) {
        HorizontalDivider(color = colors.line)
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp)) {
            val icons = listOf(R.drawable.ic_home_inbox, R.drawable.ic_collie_mark, R.drawable.ic_settings_gear, R.drawable.ic_home_computer)
            listOf("待办", "主会话", "设置", "更多").forEachIndexed { index, title ->
                val active = selected == index
                val color = if (active) colors.fg else colors.fg3
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .selectable(active, role = Role.Tab) { onClick(index) }
                        .heightIn(min = 52.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        Modifier.clip(RoundedCornerShape(24.dp))
                            .background(if (active) colors.bg3 else colors.bg).padding(horizontal = 16.dp, vertical = 3.dp),
                    ) { Icon(painterResource(icons[index]), null, Modifier.size(20.dp), tint = color) }
                    Text(title, color = color, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
internal fun StatusFilters(data: Dashboard, selected: Int, select: (Int) -> Unit) {
    val counts = data.statusCounts()
    val values = listOf(
        data.pendingFetchedAt?.let { counts.pendingConfirm },
        data.stateFetchedAt?.let { counts.awaitingReply },
        data.tasksFetchedAt?.let { counts.inProgress },
        data.completedFetchedAt?.let { counts.completedToday },
    )
    val c = collieColors
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), Arrangement.spacedBy(4.dp)) {
        listOf("待确认", "待回复", "进行中", "今日完成").forEachIndexed { i, label ->
            val active = i == selected
            val tint = if (active) c.onAccent else if (i == 0 && (values[i] ?: 0) > 0) c.attn else c.fg
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(if (active) c.accent else c.bg2)
                    .selectable(active, role = Role.Tab) { select(i) }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(values[i]?.toString() ?: "待同步", color = tint, style = MaterialTheme.typography.titleLarge)
                Text(label, color = if (active) tint else c.fg2, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun ProjectOverview(data: Dashboard, open: (String) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var all by rememberSaveable { mutableStateOf(false) }
    val colors = collieColors
    CompanionCard {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { expanded = !expanded }
                    .heightIn(min = 48.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("项目速览", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(
                    if (data.stateFetchedAt == null) "待同步" else
                        "${data.nodes.count { it.online }} 台在线 · ${data.recentSessions.size} 个会话",
                    color = colors.fg3, style = MaterialTheme.typography.bodySmall,
                )
                Text(if (expanded) "  收起" else "  展开", color = colors.info, style = MaterialTheme.typography.labelLarge)
            }
            if (expanded) {
                val sessions = data.recentSessions
                if (!data.stateAvailable) Text("等待同步，以下可能为缓存", Modifier.padding(12.dp), color = colors.attn)
                val visible = if (all) sessions else sessions.filter { it.pinned } + sessions.filterNot { it.pinned }.take(4)
                visible.groupBy { it.pinned }.toSortedMap(reverseOrder()).forEach { (pinned, group) ->
                    Text(if (pinned) "置顶项目" else "最近会话", Modifier.padding(12.dp, 4.dp),
                        style = MaterialTheme.typography.labelMedium, color = colors.fg3)
                    group.forEach { session ->
                        val route = Routes.pane(session.pane)
                        val folder = session.path.trimEnd('/').split('/').takeLast(2).joinToString("/")
                        Column(Modifier.fillMaxWidth().clickable(enabled = route != null) { route?.let(open) }
                            .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 6.dp)) {
                            Text(session.title.ifBlank { session.pane }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOf(session.machine, folder).filter { it.isNotBlank() }.joinToString(" · "),
                                color = colors.fg3, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (!all && sessions.size > visible.size) TextButton(onClick = { all = true }) { Text("显示全部会话") }
                if (sessions.isEmpty() && data.stateAvailable) Text("暂无活动会话", Modifier.padding(14.dp))
                TextButton(onClick = { open(Routes.devices()) }) { Text("查看电脑") }
            }
        }
    }
}
