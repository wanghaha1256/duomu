package io.github.taosama.collie.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.background
import androidx.compose.ui.unit.sp
import io.github.taosama.collie.data.activeBlocked
import io.github.taosama.collie.data.NodeItem
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.taosama.collie.data.ChatLine
import io.github.taosama.collie.data.Dashboard
import kotlinx.coroutines.delay

internal fun uploadTargets(nodes: List<NodeItem>): Map<String, String> =
    linkedMapOf("" to "Hub 本机").apply {
        nodes.filter { it.online && !it.local && it.id.isNotBlank() }.forEach { put(it.id, it.name.ifBlank { it.id }) }
    }

internal fun shortFileName(name: String): String =
    if (name.length <= 20) name else name.take(11) + "…" + name.takeLast(8)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun MainChatComposer(workspace: ChatWorkspace, data: Dashboard, showTasks: () -> Unit) {
    val c = collieColors
    val screenHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val compact = screenHeight in 1.dp..499.dp || WindowInsets.isImeVisible
    val targets = remember(data.nodes) { uploadTargets(data.nodes) }
    val pins = workspace.repo.pinned
    val blocked = data.activeBlocked.size
    val count = data.pending.size + blocked + pins.size
    var tray by remember { mutableStateOf(false) }
    if (tray) ModalBottomSheet(onDismissRequest = { tray = false }) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            if (blocked + data.pending.size > 0) item {
                TextButton(onClick = { tray = false; showTasks() }) {
                    Text("待确认 ${data.pending.size} · 待回复 $blocked  ›")
                }
            }
            if (pins.isNotEmpty()) item { Text("已钉住 · ${pins.size}", style = MaterialTheme.typography.titleMedium) }
            items(pins) { Text(it, Modifier.padding(vertical = 10.dp)) }
        }
    }
    if (!compact && count > 0) {
        TextButton(onClick = { tray = true }, shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.textButtonColors(containerColor = if (blocked + data.pending.size > 0) c.attnSoft
                else c.info.copy(alpha = .06f)), modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(48.dp)) {
            Text(listOfNotNull(
                "待确认 ${data.pending.size}".takeIf { data.pending.isNotEmpty() },
                "待回复 $blocked".takeIf { blocked > 0 },
                pins.firstOrNull()?.let { "钉住 ${pins.size} · $it" },
            ).joinToString("   "), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (blocked + data.pending.size > 0) c.attn else c.info)
            Text("▴")
        }
    }
    val resolver = LocalContext.current.applicationContext.contentResolver
    val topic = workspace.topic
    val draft = workspace.draft(topic)
    var editor by remember(draft) { mutableStateOf(false) }
    var chooseMachine by remember(draft) { mutableStateOf(false) }
    var removals by remember(draft) { mutableStateOf(emptyList<RemovedFile>()) }
    LaunchedEffect(removals, draft.sending) {
        if (removals.isNotEmpty()) {
            if (!draft.sending) delay(5000)
            removals = emptyList()
        }
    }
    var undo by remember(draft) { mutableStateOf<ChatLine?>(null) }
    var lineCount by remember(draft) { mutableIntStateOf(1) }
    LaunchedEffect(undo, draft.quote) {
        if (draft.quote != null) undo = null
        delay(5000)
        undo = null
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (workspace.pickScope != workspace.scope) return@rememberLauncherForActivityResult
        workspace.pickScope = null
        val target = workspace.draft(workspace.pickTarget)
        if (!target.sending && uris.isNotEmpty()) {
            if (target === draft && target.machine != workspace.pickMachine) removals = emptyList()
            target.machine = workspace.pickMachine
            uris.distinct().filter { uri -> target.files.none { it.uri == uri } }.forEach { uri ->
                val file = DraftFile(uri, "附件 ${target.files.size + 1}")
                target.files.add(file)
                workspace.upload(resolver, target, file)
            }
        }
    }
    fun select(machine: String) {
        chooseMachine = false
        workspace.pickMachine = machine
        workspace.pickScope = workspace.scope
        workspace.pickTarget = topic
        pick.launch(arrayOf("*/*"))
    }

    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        shape = RoundedCornerShape(22.dp), color = c.bg, border = BorderStroke(1.dp, c.line2),
        shadowElevation = 2.dp,
    ) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {
            draft.quote?.let { quote ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("引用 · " + quote.topic.ifEmpty { "主会话" } + "　" + quote.text,
                        Modifier.weight(1f).padding(start = 8.dp), color = c.info,
                        style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { undo = quote; draft.quote = null }, enabled = !draft.sending) { Text("移除") }
                }
            }
            undo?.let { previous ->
                TextButton(onClick = { draft.quote = previous; undo = null }, enabled = !draft.sending) {
                    Text("撤销移除引用")
                }
            }
            val failed = draft.files.filter { it.error != null && it.path.isEmpty() }
            if (removals.isNotEmpty() || failed.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    if (removals.isNotEmpty()) TextButton(enabled = !draft.sending, onClick = {
                        draft.restore(removals).forEach { workspace.upload(resolver, draft, it) }
                        removals = emptyList()
                    }) { Text("撤销移除 ${removals.size} 个附件") }
                    if (failed.isNotEmpty()) TextButton(enabled = !draft.sending, onClick = {
                        failed.forEach { workspace.upload(resolver, draft, it) }
                    }) { Text("重试 ${failed.size} 个失败项") }
                }
            }
            if (draft.files.isNotEmpty()) {
                Text("附件发往 " + (targets[draft.machine] ?: draft.machine), Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.labelSmall, color = c.fg3)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    draft.files.forEach { file ->
                        Surface(shape = RoundedCornerShape(12.dp), color = c.bg2) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(shortFileName(file.name), Modifier.widthIn(max = 128.dp).padding(start = 10.dp),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                if (file.error != null) {
                                    TextButton(onClick = { workspace.upload(resolver, draft, file) }) {
                                        Text("${file.error} · 重试", color = c.danger)
                                    }
                                } else if (file.path.isEmpty()) {
                                    CircularProgressIndicator(Modifier.padding(start = 6.dp).size(14.dp), strokeWidth = 2.dp)
                                } else Text(" ✓", color = c.ok)
                                TextButton(enabled = !draft.sending, onClick = {
                                    draft.removeFile(file)?.let { removals = removals + it }
                                }) { Text("移除") }
                            }
                        }
                    }
                }
            }
            draft.error?.let { Text(it, Modifier.padding(start = 8.dp), color = c.attn,
                style = MaterialTheme.typography.bodySmall) }
            val expandable = lineCount >= (if (compact && screenHeight < 500.dp) 2 else 4) ||
                draft.field.text.length >= 160
            val reminder = compact && count > 0
            // Keep the editor in place when the keyboard opens, including the IME composing span.
            Box(Modifier.fillMaxWidth()) {
                if (!editor) BasicTextField(
                    value = draft.field,
                    onValueChange = { draft.field = it; draft.error = null },
                    enabled = !draft.sending,
                    modifier = Modifier.fillMaxWidth().padding(
                        start = if (!compact) 10.dp else if (reminder) 96.dp else 48.dp,
                        end = if (compact) 96.dp else 10.dp,
                        bottom = if (compact) 0.dp else 48.dp,
                    ).heightIn(min = if (compact) 48.dp else 28.dp)
                        .padding(vertical = if (compact) 12.dp else 3.dp),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.fg),
                    cursorBrush = SolidColor(c.accent),
                    maxLines = if (compact && screenHeight < 500.dp) 2 else 5,
                    onTextLayout = { lineCount = it.lineCount },
                    decorationBox = { inner ->
                        Box {
                            if (draft.field.text.isEmpty()) Text(
                                if (topic.isNullOrEmpty()) "告诉 Collie…" else "发到 $topic",
                                color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            inner()
                        }
                    },
                )
                Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (reminder) IconButton(onClick = { tray = true },
                        modifier = Modifier.semantics { contentDescription = "待办和钉住 $count" }) {
                        Badge { Text(count.toString()) }
                    }
                    Box {
                        IconButton(enabled = !draft.sending, onClick = {
                            when {
                                draft.files.isNotEmpty() -> select(draft.machine)
                                targets.size == 1 -> select(targets.keys.single())
                                else -> chooseMachine = true
                            }
                        }, modifier = Modifier.semantics { contentDescription = targets.values.singleOrNull()?.let { "添加附件到 $it" } ?: "添加附件" }) {
                            Text("＋", fontSize = 22.sp)
                        }
                        DropdownMenu(expanded = chooseMachine, onDismissRequest = { chooseMachine = false }) {
                            Text("选择附件和任务的目标设备 · 单件 25 MB", Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodySmall)
                            targets.forEach { (id, label) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = { select(id) })
                            }
                        }
                    }
                    if (!compact) Text(if (draft.files.isNotEmpty()) targets[draft.machine] ?: draft.machine
                        else targets.values.singleOrNull() ?: "选择设备", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, color = c.fg3, maxLines = 1)
                    else Spacer(Modifier.weight(1f))
                    if (expandable) TextButton(onClick = { editor = true }, enabled = !draft.sending,
                        modifier = Modifier.width(48.dp), contentPadding = PaddingValues(0.dp)) { Text("展开") }
                    val label = if (draft.sending) "发送中" else if (draft.error != null) "重试" else "发送"
                    IconButton(enabled = draft.ready, onClick = { undo = null; removals = emptyList(); workspace.send(topic) },
                        modifier = Modifier.testTag("send").semantics { contentDescription = label }) {
                        Box(Modifier.size(38.dp).background(if (draft.ready) c.accent else c.bg3, CircleShape),
                            contentAlignment = Alignment.Center) {
                            if (draft.sending) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Text(if (draft.error != null) "↻" else "↑", fontSize = 20.sp,
                                color = if (draft.ready) c.onAccent else c.fg3)
                        }
                    }
                }
            }
        }
    }

    if (editor) {
        Dialog(onDismissRequest = { editor = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.safeDrawingPadding().imePadding().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("编辑长草稿 · ${draft.field.text.length} 字", Modifier.weight(1f))
                        TextButton(onClick = { editor = false }) { Text("完成") }
                    }
                    OutlinedTextField(draft.field, { draft.field = it; draft.error = null },
                        Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
}
