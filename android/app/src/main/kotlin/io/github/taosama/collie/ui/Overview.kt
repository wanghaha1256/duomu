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
import io.github.taosama.collie.data.TaskItem
import io.github.taosama.collie.data.statusCounts

@Composable
internal fun CompanionTabs(selected: Int, onClick: (Int) -> Unit) {
    val colors = collieColors
    Column(Modifier.background(colors.bg).navigationBarsPadding()) {
        HorizontalDivider(color = colors.line)
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)) {
            val icons = listOf(R.drawable.ic_collie_mark, R.drawable.ic_home_inbox, R.drawable.ic_settings_gear, R.drawable.ic_home_computer)
            listOf("主会话", "待办", "设置", "更多").forEachIndexed { index, title ->
                val active = selected == index
                val color = if (active) colors.fg else colors.fg3
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .selectable(active, role = Role.Tab) { onClick(index) }
                        .heightIn(min = 48.dp),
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
    var expanded by rememberSaveable { mutableStateOf(true) }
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
                val labels = remember(sessions) { projectLabels(sessions) }
                val ordered = sessions.sortedByDescending { it.pinned }
                val visible = if (all) ordered else ordered.take(5)
                if (visible.isNotEmpty()) Text("最近会话", Modifier.padding(12.dp, 4.dp),
                    style = MaterialTheme.typography.labelMedium, color = colors.fg3)
                visible.forEach { session ->
                    GroupRow(session.title.ifBlank { session.pane }, labels.getValue(session.pane),
                        indicator = if (session.pinned) "置顶" else "", dense = true) {
                        Routes.pane(session.pane)?.let(open)
                    }
                }
                if (!all && sessions.size > visible.size) TextButton(onClick = { all = true }) { Text("显示全部会话") }
                if (sessions.isEmpty() && data.stateAvailable) Text("暂无活动会话", Modifier.padding(14.dp))
                TextButton(onClick = { open(Routes.devices()) }) { Text("查看电脑") }
            }
        }
    }
}

@Composable
internal fun OverviewHeading(title: String, detail: String, action: (() -> Unit)? = null) {
    val c = collieColors
    Row(
        Modifier.fillMaxWidth().then(if (action == null) Modifier else Modifier.clickable(role = Role.Button, onClick = action))
            .heightIn(min = 48.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = c.fg)
        Text(detail, color = if (action != null) c.info else c.fg3, style = MaterialTheme.typography.labelMedium)
        if (action != null) { Spacer(Modifier.width(6.dp)); DisclosureChevron() }
    }
}

@Composable
internal fun DeviceOverview(data: Dashboard, open: (String) -> Unit) {
    val c = collieColors
    val known = data.stateAvailable && data.stateFetchedAt != null
    val online = data.nodes.count { it.online }
    val detail = if (known) "$online / ${data.nodes.size} 在线" else "待同步"
    Column {
        OverviewHeading("设备状态", detail) { open(Routes.devices()) }
        if (known && data.nodes.isNotEmpty()) CompanionCard {
            Column {
                data.nodes.forEachIndexed { index, device ->
                    if (index > 0) CompanionDivider()
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { open(Routes.devices()) }
                            .heightIn(min = 48.dp).padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val tint = if (device.online) c.ok else c.fg4
                        Box(Modifier.size(8.dp).background(tint, androidx.compose.foundation.shape.CircleShape))
                        Text(device.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium)
                        Text(if (device.online) "在线 · ${device.sessions} 个会话" else "离线",
                            style = MaterialTheme.typography.bodySmall, color = c.fg2)
                        DisclosureChevron()
                    }
                }
            }
        }
    }
}

internal fun TaskItem.isDelegated() = decision.isBlank() && (worker.isNotBlank() || workerNames.isNotEmpty())

@Composable
internal fun FoldHeading(title: String, count: Int, open: Boolean, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = toggle)
        .heightIn(min = 44.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$title · $count", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = collieColors.fg2)
        Text(if (open) "收起  ▴" else "展开  ▾", style = MaterialTheme.typography.labelMedium, color = collieColors.info)
    }
}
