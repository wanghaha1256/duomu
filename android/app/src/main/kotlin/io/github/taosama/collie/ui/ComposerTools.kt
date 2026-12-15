package io.github.taosama.collie.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.data.DispatchTarget
import io.github.taosama.collie.data.objects
import io.github.taosama.collie.data.string
import io.github.taosama.collie.data.strings
import java.io.IOException

internal data class WorkerDefaults(val kind: String, val machine: String, val model: String)
internal data class ModelChoice(val id: String, val label: String, val efforts: List<String>)

internal fun ChatDraft.destination(): String? = if (files.isEmpty()) target.machine else machine

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ComposerTools(
    workspace: ChatWorkspace,
    draft: ChatDraft,
    targets: Map<String, String>,
    close: () -> Unit,
    attach: (String) -> Unit,
) {
    val c = collieColors
    var defaults by remember { mutableStateOf<WorkerDefaults?>(null) }
    var choices by remember { mutableStateOf(emptyList<ModelChoice>()) }
    var loadModels by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val destination = draft.destination()
    val machine = destination ?: defaults?.machine
    val target = draft.target
    LaunchedEffect(loadModels, destination) {
        if (!loadModels) return@LaunchedEffect
        choices = emptyList()
        error = false
        try {
            val settings = workspace.repo.read("/api/super/settings").optJSONObject("settings")
            val config = WorkerDefaults(settings.string("worker_kind"), settings.string("worker_machine"),
                settings.string("worker_model"))
            defaults = config
            if (config.kind.isBlank()) { error = true; return@LaunchedEffect }
            val response = workspace.repo.read("/api/models", buildMap {
                put("kind", config.kind)
                (destination ?: config.machine).takeIf { it.isNotBlank() }?.let { put("machine", it) }
            })
            choices = response.objects("models").mapNotNull {
                val id = it.string("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
                ModelChoice(id, it.string("label").ifBlank { id },
                    (if (it.isNull("efforts")) response else it).strings("efforts"))
            }
            error = choices.isEmpty()
        } catch (_: IOException) { error = true }
    }
    ModalBottomSheet(onDismissRequest = close, containerColor = c.bg,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
            .navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("发送工具", style = MaterialTheme.typography.titleLarge)
            Text("发送设备", style = MaterialTheme.typography.titleMedium, color = c.fg2)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = destination == null, onClick = { draft.target = DispatchTarget() },
                    enabled = draft.files.isEmpty(), label = { Text("跟随默认") })
                targets.forEach { (id, label) ->
                    FilterChip(selected = destination == id, enabled = draft.files.isEmpty(), onClick = {
                        if (destination != id) draft.target = DispatchTarget(machine = id)
                    }, label = { Text(label) })
                }
            }
            val fileMachine = machine ?: ""
            val label = targets[fileMachine] ?: fileMachine
            OutlinedButton(onClick = { attach(fileMachine) }, enabled = fileMachine in targets,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("添加附件", Modifier.weight(1f))
                Text(label, color = c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(if (draft.files.isEmpty()) "每个文件最多 25 MB，附件和任务发到同一台设备"
                else "已绑定附件设备，移除全部附件后可切换", style = MaterialTheme.typography.bodySmall, color = c.fg3)
            HorizontalDivider(color = c.line)
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("本次派活模型", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { loadModels = !loadModels }) {
                    Text(if (loadModels) "收起" else target.model.ifEmpty { "跟随默认" } + "  ▾")
                }
            }
            if (loadModels) {
                if (error) Text("设备暂未返回可选模型", color = c.fg3)
                else if (choices.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                val selected = choices.find { it.id == target.model }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(target.model.isBlank(), { draft.target = DispatchTarget(target.machine) },
                        { Text(defaults?.model?.takeIf(String::isNotEmpty)?.let { "默认 · $it" } ?: "默认") })
                    choices.forEach { option ->
                        FilterChip(option == selected, {
                            draft.target = DispatchTarget(target.machine, defaults?.kind.orEmpty(), option.id)
                        }, { Text(option.label) })
                    }
                }
                if (selected != null && selected.efforts.isNotEmpty()) {
                    Text("思考强度", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (listOf("") + selected.efforts).forEach { value ->
                            FilterChip(target.effort == value, { draft.target = target.copy(effort = value) },
                                { Text(value.ifEmpty { "默认" }) })
                        }
                    }
                }
            }
            Button(onClick = close, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("完成") }
            Spacer(Modifier.height(10.dp))
        }
    }
}
