package io.github.taosama.duomu.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import io.github.taosama.duomu.sync.canWriteReply
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.taosama.duomu.R
import io.github.taosama.duomu.data.activeLeaders
import io.github.taosama.duomu.data.activeTasks
import io.github.taosama.duomu.data.statusCounts
import io.github.taosama.duomu.notification.decisionHeadline
import io.github.taosama.duomu.sync.CompanionState
import io.github.taosama.duomu.sync.AutoPickCancelResult
import io.github.taosama.duomu.sync.DELEGATE_REPLY_TEXT
import io.github.taosama.duomu.sync.DecisionResult
import io.github.taosama.duomu.sync.SyncStatus
import io.github.taosama.duomu.sync.canDelegateToDuomu
import io.github.taosama.duomu.sync.nativeChoices
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DashboardScreen(
    state: CompanionState,
    workspace: ChatWorkspace,
    onSync: () -> Unit,
    onRoute: (String) -> Unit,
    onSettings: () -> Unit,
    showDiagnostics: Boolean,
    onDiagnostics: () -> Unit,
    onAcknowledge: (String) -> Unit,
    onDecide: (String, String) -> Unit,
    onReply: suspend (String, String) -> DecisionResult,
    onDelegate: (String) -> Unit,
    onCancelAutoPick: suspend (String) -> AutoPickCancelResult,
    onMessage: (Int) -> Unit,
) {
    val data = state.dashboard
    val counts = remember(data) { data.statusCounts() }
    val runningLeaders = remember(data) { data.activeLeaders }
    val runningTasks = remember(data) { data.activeTasks }
    val otherTasks = remember(data, runningTasks) {
        val runningPaths = runningTasks.map { it.path }.toSet()
        data.tasks.filterNot { it.path in runningPaths }
    }
    val (direct, delegated) = remember(runningTasks) { runningTasks.partition { !it.isDelegated() } }
    var delegatedOpen by rememberSaveable { mutableStateOf(false) }
    val pendingIds = remember(data) { data.pending.map { it.id }.toSet() }
    // The compact dashboard feed omits topics. Refresh the existing chat snapshot when
    // opening Tasks directly or when a new decision arrives while chat isn't visible.
    LaunchedEffect(pendingIds) {
        if (pendingIds.any { it !in workspace.repo.decisionItems } && !workspace.chatOpen) {
            try { workspace.repo.refresh() } catch (_: java.io.IOException) { /* keep cached summaries */ }
        }
    }
    val previews = rememberPreviews(data.pending, workspace.repo)
    val now = rememberHomeClock()
    val colors = duomuColors
    val pullState = rememberPullToRefreshState()
    val syncing = state.busy || state.status == SyncStatus.CONNECTING
    val offline = state.status == SyncStatus.OFFLINE
    val diagnosticsVisible = showDiagnostics && (offline || counts.attentionTotal > 0)

    var completedExpanded by rememberSaveable { mutableStateOf(false) }
    var tasksExpanded by rememberSaveable { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<ChoiceConfirmation?>(null) }
    var replyTarget by remember { mutableStateOf<ReplySheetTarget?>(null) }
    val replyDraft = workspace.replies[replyTarget?.id].orEmpty()
    var filter by rememberSaveable { androidx.compose.runtime.mutableIntStateOf(-1) }
    val list = rememberLazyListState()
    val pendingOrder = remember(data.pending) { data.pending.map { it.id } }
    val detached = workspace.replies.keys.filter { id -> data.pending.none { it.id == id && it.canWriteReply } }
    var step by remember(filter) { mutableStateOf<PendingStep?>(null) }
    var continuing by remember(filter) { mutableStateOf(false) }
    fun follow(id: String) { step = PendingStep(id, pendingOrder) }

    LaunchedEffect(step, pendingOrder) {
        val sent = step ?: return@LaunchedEffect
        // Submission alone isn't evidence. Wait until the authoritative list drops the item.
        if (sent.submitted in pendingOrder || data.pendingFetchedAt == null) return@LaunchedEffect
        val next = sent.next(pendingOrder)
        val firstRow = (if (offline) 1 else 0) + 1 + if (filter == -1) detached.size else 0
        continuing = true
        val index = when {
            next != null -> firstRow + pendingOrder.indexOf(next)
            filter == -1 && data.blocked.isNotEmpty() -> firstRow
            else -> 0
        }
        try { list.animateScrollToItem(index) } finally { if (step == sent) step = null }
    }
    var replySubmitting by remember { mutableStateOf(false) }
    var replyError by remember { mutableStateOf<Int?>(null) }
    var autoPickCancelId by remember { mutableStateOf<String?>(null) }
    val sheetScope = rememberCoroutineScope()
    val cancelAutoPick: suspend (String) -> AutoPickCancelResult = { id ->
        onCancelAutoPick(id).also { result -> result.message?.let(onMessage) }
    }
    val runAutoPickCancel = { id: String, action: suspend () -> Unit ->
        if (autoPickCancelId == null) {
            autoPickCancelId = id
            sheetScope.launch {
                try {
                    action()
                } finally {
                    autoPickCancelId = null
                }
            }
        }
    }
    val requestAutoPickCancel = { id: String -> runAutoPickCancel(id) { cancelAutoPick(id) } }
    Column(Modifier.fillMaxSize()) {
        HomeHeader(state, now, syncing, onSync, { onRoute(Routes.home()) }, onSettings)
        StatusFilters(data, filter) { next ->
            filter = if (next == filter) -1 else next
            list.requestScrollToItem(0)
        }
        if (continuing && data.pendingFetchedAt != null) {
            val count = if (filter == 0) counts.pendingConfirm else counts.attentionTotal
            Text("剩余 $count 条" + if (count > 0) " · 请逐项确认" else " · 处理完毕",
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 5.dp),
                color = if (count > 0) colors.info else colors.ok, style = MaterialTheme.typography.labelLarge)
        }
        PullToRefreshBox(
            isRefreshing = syncing,
            onRefresh = onSync,
            state = pullState,
            modifier = Modifier.fillMaxSize(),
            indicator = {
                if (!syncing && pullState.distanceFraction > 0.05f) {
                    HomePullLabel(
                        release = pullState.distanceFraction >= 1f,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                    )
                }
            },
        ) {
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),

            ) {
                if (offline) {
                    section("offline") {
                        HomeNotice(
                            stringResource(
                                if (state.lastSyncAt == null) R.string.home_offline_initial
                                else R.string.home_offline_cached,
                            ),
                        )
                    }
                }
                if (filter == -1) item("attention") {
                    Column {
                        val known = data.pendingFetchedAt != null && data.stateFetchedAt != null
                        val detail = if (known) "${counts.pendingConfirm} 待确认 · ${counts.awaitingReply} 待回复" else "待同步"
                        OverviewHeading("等你回复", detail)
                        if (known && counts.attentionTotal == 0) HomeEmpty("暂无需要处理的事项")
                    }
                }
                if (filter == -1) sectionRows(detached, key = { "draft:$it" }) { id ->
                    val summary = workspace.replySummaries[id].orEmpty()
                    CompanionButton("查看已失效的回复草稿 · " + summary.take(24), {
                        replyTarget = ReplySheetTarget(id, summary)
                        replyError = null
                    })
                }
                if (filter == -1 || filter == 0) {
                    if (filter == 0) section("pending") {
                        SectionHeading(data.pendingFetchedAt != null, R.string.home_pending_count,
                            counts.pendingConfirm, R.string.companion_pending_empty, colors.attn)
                    }
                    sectionRows(data.pending, key = { "decision:" + it.id }) { item ->
                        val preview = previews.getValue(item.id)
                        if (filter == 0) {
                            PendingPreviewRow(item.id, preview) { workspace.review(item.id) }
                            CompanionDivider()
                            return@sectionRows
                        }
                        CompanionCard {
                            val fallback = stringResource(R.string.home_decision_source)
                            val summaryFallback = stringResource(R.string.companion_attention_fallback)
                            val headline = decisionHeadline(item.summary, item.taskTitle, item.task)
                                .ifBlank { fallback }
                            Column {
                                if (workspace.replies.containsKey(item.id)) {
                                    Text("有未发送的草稿", Modifier.padding(start = 14.dp, top = 8.dp),
                                        color = colors.info, style = MaterialTheme.typography.labelMedium)
                                }
                                DecisionRow(
                                    item, state.decisionPhases[item.id], now, { workspace.review(item.id) },
                                    preview = preview,
                                    onAcknowledge = { follow(item.id); onAcknowledge(item.id) },
                                    onChoose = { option ->
                                        confirmation = ChoiceConfirmation(item.id, headline, option)
                                    },
                                    onWrite = {
                                        runAutoPickCancel(item.id) {
                                            openDecisionReply(
                                                item = item,
                                                summaryFallback = summaryFallback,
                                                replySubmitting = replySubmitting,
                                                onCancelAutoPick = cancelAutoPick,
                                                onOpen = { target ->
                                                    replyTarget = target
                                                    replyError = null
                                                },
                                            )
                                        }
                                    },
                                    onDelegate = {
                                        confirmation = ChoiceConfirmation(
                                            item.id,
                                            headline,
                                            DELEGATE_REPLY_TEXT,
                                            delegated = true,
                                        )
                                    },
                                    autoPickCancelling = autoPickCancelId == item.id,
                                    onCancelAutoPick = { requestAutoPickCancel(item.id) },
                                )
                            }
                        }
                    }
                }
                if (filter == -1 || filter == 1) {
                    if (filter == 1) section("reply") {
                        SectionHeading(data.stateFetchedAt != null, R.string.home_reply_count,
                            counts.awaitingReply, R.string.home_reply_empty, colors.info)
                    }
                    sectionRows(data.blocked, key = { "pane:" + it.id }) { item ->
                        CompanionCard { SessionRow(item, now, onRoute) }
                    }
                }
                if (diagnosticsVisible) {
                    section("diagnostics") { HomeNotice(stringResource(R.string.home_diagnostics), onDiagnostics) }
                }
                if (filter == -1 || filter == 2) {
                    item("running") {
                        Column {
                            val more = filter == -1 && otherTasks.isNotEmpty()
                            val detail = when {
                                data.tasksFetchedAt == null -> "待同步"
                                more && tasksExpanded -> "收起"
                                more -> stringResource(R.string.home_all_tasks)
                                else -> stringResource(R.string.home_running_count, counts.inProgress)
                            }
                            OverviewHeading("任务进展", detail, if (more) ({ tasksExpanded = !tasksExpanded }) else null)
                            if (data.tasksFetchedAt != null && runningLeaders.isEmpty() && data.tasks.isEmpty()) {
                                HomeEmpty(stringResource(R.string.home_running_empty))
                            }
                        }
                    }
                    sectionRows(runningLeaders, key = { "leader:" + it.id }) { item ->
                        CompanionCard { LeaderRow(item, onRoute) }
                    }
                    if (delegated.isNotEmpty()) item("delegated") {
                        FoldHeading("已派出", delegated.size, delegatedOpen) { delegatedOpen = !delegatedOpen }
                    }
                    val rows = (if (delegatedOpen) delegated else emptyList()) + direct +
                        (if (tasksExpanded || filter == 2) otherTasks else emptyList())
                    items(rows, key = { "task:" + it.path }) { item ->
                        Column {
                            TaskDashboardRow(item, item.decision.takeIf { it in pendingIds }, onRoute)
                            GroupDivider()
                        }
                    }
                }
                if (filter == -1) {
                    section("devices") { DeviceOverview(data, onRoute) }
                    section("projects") { ProjectOverview(data, onRoute) }
                }
                if (filter == -1 || filter == 3) {
                    section("completed") {
                        val canExpand = filter == -1 && data.completed.isNotEmpty()
                        Column {
                            HomeCardHeading(
                                if (data.completedFetchedAt == null) "今日完成 · 待同步" else stringResource(R.string.home_completed_count, counts.completedToday),
                                actionLabel = if (canExpand) {
                                    stringResource(if (completedExpanded) R.string.home_collapse else R.string.home_expand)
                                } else null,
                                expand = completedExpanded,
                                onAction = { completedExpanded = !completedExpanded },
                            )
                            if (data.completedFetchedAt != null && data.completed.isEmpty()) {
                                HomeEmpty(stringResource(R.string.home_completed_empty))
                            }
                        }
                    }
                    val rows = if (completedExpanded || filter == 3) data.completed else emptyList()
                    sectionRows(rows, key = { "done:" + it.path }) { item ->
                        CompanionCard { CompletedTaskRow(item.title, Routes.task(item.path), onRoute) }
                    }
                }
                item("summary") { HomeSummary(data, onRoute) }
            }
        }
    }
    confirmation?.let { selected ->
        ChoiceConfirmationDialog(
            selected,
            onDismiss = { confirmation = null },
            onConfirm = {
                confirmation = null
                val current = data.pending.firstOrNull { it.id == selected.id }
                if (selected.delegated) {
                    if (current != null && current.canDelegateToDuomu) {
                        follow(selected.id)
                        onDelegate(selected.id)
                    } else {
                        onMessage(R.string.home_choice_unavailable)
                    }
                } else if (current != null && selected.option in current.nativeChoices) {
                    follow(selected.id)
                    onDecide(selected.id, selected.option)
                } else {
                    onMessage(R.string.home_choice_unavailable)
                }
            },
        )
    }
    replyTarget?.let { target ->
        val phase = state.decisionPhases[target.id]
        val busy = replySubmitting || phase != null
        val eligible = data.pending.any { it.id == target.id && it.canWriteReply }
        WriteReplySheet(
            eligible = eligible,
            onDiscard = {
                workspace.updateReply(target.id, target.summary, "")
                replyTarget = null
            },
            summary = target.summary,
            draft = replyDraft,
            phase = phase,
            busy = busy,
            errorRes = replyError,
            onDraftChange = { next ->
                workspace.updateReply(target.id, target.summary, next)
                if (replyError != null) replyError = null
            },
            onDismiss = {
                if (!busy) {
                    replyTarget = null
                    replyError = null
                }
            },
            onSend = {
                if (!eligible || busy || replyDraft.isBlank()) return@WriteReplySheet
                val text = replyDraft.trim()
                if (text.isEmpty()) return@WriteReplySheet
                replySubmitting = true
                replyError = null
                sheetScope.launch {
                    try {
                        val result = onReply(target.id, text)
                        when (result) {
                            DecisionResult.REPLIED, DecisionResult.SESSION_CHANGED -> {
                                if (result == DecisionResult.REPLIED) follow(target.id)
                                workspace.updateReply(target.id, target.summary, "")
                                replyTarget = null
                                replyError = null
                                result.message?.let(onMessage)
                            }
                            DecisionResult.IN_FLIGHT -> Unit
                            else -> {
                                replyError = result.message
                                result.message?.let(onMessage)
                            }
                        }
                    } finally {
                        replySubmitting = false
                    }
                }
            },
        )
    }
}

@Composable
private fun HomeCardHeading(
    title: String,
    color: Color = duomuColors.fg,
    actionLabel: String? = null,
    expand: Boolean? = null,
    onAction: () -> Unit = {},
) {
    val action = if (actionLabel == null) Modifier
        else Modifier.clickable(role = Role.Button, onClick = onAction)
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (actionLabel == null) 41.dp else 48.dp)
            .then(action).padding(horizontal = 14.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            Modifier.weight(1f).semantics { heading() },
            color = color,
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
        )
        if (actionLabel != null) {
            Text(actionLabel, color = duomuColors.fg3, style = MaterialTheme.typography.labelMedium)
            val down = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 90f else -90f
            val rotation = when (expand) {
                null -> 0f
                true -> -down
                false -> down
            }
            Box(Modifier.rotate(rotation)) { DisclosureChevron() }
        }
    }
    CompanionDivider()
}

@Composable
private fun HomeEmpty(text: String) {
    Text(
        text,
        Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
        style = MaterialTheme.typography.bodySmall,
        color = duomuColors.fg3,
    )
}

@Composable
private fun SectionHeading(known: Boolean, label: Int, count: Int, empty: Int, tint: Color) {
    Column {
        val title = if (known) stringResource(label, count)
            else if (label == R.string.home_pending_count) "待确认 · 待同步" else "待回复 · 待同步"
        HomeCardHeading(title,
            if (count > 0) tint else duomuColors.fg)
        if (known && count == 0) HomeEmpty(stringResource(empty))
    }
}


private fun LazyListScope.section(name: String, content: @Composable () -> Unit) {
    item(name) { Column(Modifier.padding(bottom = 6.dp)) { content() } }
}

private fun <T> LazyListScope.sectionRows(rows: List<T>, key: (T) -> String, content: @Composable (T) -> Unit) {
    items(rows, key = key) { row -> Column(Modifier.padding(bottom = 6.dp)) { content(row) } }
}
