package io.github.taosama.collie.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.data.*
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun MessageDetail(ws: ChatWorkspace, page: NativePage, version: Int) {
    var missing by remember { mutableStateOf(false) }
    LaunchedEffect(page, version) {
        try { ws.repo.around(page.id) } catch (_: IOException) { missing = true }
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        val line = ws.repo.lines.find { it.id == page.id }
        if (line != null) {
            Text(line.topic.ifBlank { "主会话" }, color = collieColors.info)
            SelectionContainer { Text(line.text) }
            AttachmentLinks(ws, line)
            if (line.canQuote) TextButton(onClick = {
                ws.draft(ws.topic).quote = line
                ws.back()
            }) { Text("引用回复") }
        } else if (missing) Text("暂未读取到消息")
        Routes.entry(page.id)?.let { hash -> NavRow("完整消息与引用上下文") { ws.full(hash, "消息") } }
    }
}

@Composable
internal fun AttachmentLinks(ws: ChatWorkspace, line: ChatLine, includeLinks: Boolean = true) {
    line.files.forEach { file ->
        NavRow(file.name, "查看附件") { ws.open(NativePage(Section.FILE, file.path, file.name, file.machine)) }
    }
    if (includeLinks) MessageLinks(ws, line.text)
}

internal val urlPattern = Regex("""https?://[^\s<>"\[\]（）。，、]+""")

@Composable
internal fun MessageLinks(ws: ChatWorkspace, text: String, titles: Map<String, String> = emptyMap()) {
    val context = LocalContext.current
    val links = remember(text) {
        urlPattern.findAll(text).map { it.value.trimEnd('.', ',', ')', ';') }.distinct().toList()
    }
    for (raw in links) {
        val parsed = raw.toHttpUrlOrNull() ?: continue
        val origin = ws.repo.session().origin
        val target = linkTarget(origin, raw)
        if (target == LinkTarget.BLOCKED) continue
        SuggestionChip(onClick = {
            if (target == LinkTarget.EXTERNAL) openThirdParty(context, origin, raw)
            else {
                val native = nestedRoute(origin, raw)
                if (native != null) ws.open(native)
                else if (parsed.encodedPath == "/api/file" && parsed.queryParameter("path") != null) {
                    ws.open(NativePage(Section.FILE, parsed.queryParameter("path").orEmpty(),
                        machine = parsed.queryParameter("machine").orEmpty()))
                } else ws.full("#" + (parsed.encodedFragment ?: "/"), "Duomu")
            }
        }, label = {
            val title = titles[raw] ?: if (target == LinkTarget.HUB) "打开 Duomu 内容" else "打开外链"
            Text("↗ $title · ${parsed.host}", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        })
    }
}

private fun decodePreview(bytes: ByteArray): Bitmap? {
    val config = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, config)
    if (config.outWidth <= 0 || config.outHeight <= 0) return null
    config.inJustDecodeBounds = false
    while (maxOf(config.outWidth, config.outHeight) / config.inSampleSize.coerceAtLeast(1) > 4096) {
        config.inSampleSize = config.inSampleSize.coerceAtLeast(1) * 2
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, config)
}

@Composable
internal fun FileScreen(ws: ChatWorkspace, page: NativePage, version: Int) {
    var image by remember(page, version) { mutableStateOf<Bitmap?>(null) }
    var text by remember(page, version) { mutableStateOf("") }
    var loading by remember(page, version) { mutableStateOf(true) }
    val machine = page.machine.takeUnless { it == LOCAL_NODE_ID }.orEmpty()
    LaunchedEffect(page, version) {
        try {
            val bytes = ws.repo.preview(page.id, machine)
            val decoded = withContext(Dispatchers.Default) { decodePreview(bytes) }
            image = decoded
            if (decoded == null) {
                val length = bytes.size.coerceAtMost(512 * 1024)
                text = if ((0 until length).any { bytes[it].toInt() == 0 }) "二进制附件，请使用内置阅读器"
                    else bytes.decodeToString(0, length) + if (length < bytes.size) "\n…仅展示前 512 KB" else ""
            }
        } catch (_: IOException) { text = "原件读取失败或超过 25 MB，可刷新或打开内置阅读器" }
        finally { loading = false }
    }
    Column {
        Text(page.detail.ifBlank { page.id.substringAfterLast('/') }, maxLines = 2)
        val current = image
        if (current != null) {
            var scale by remember { mutableFloatStateOf(1f) }
            var pan by remember { mutableStateOf(Offset.Zero) }
            Box(Modifier.weight(1f).fillMaxWidth().pointerInput(current) {
                detectTransformGestures { _, delta, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 8f)
                    pan = if (scale == 1f) Offset.Zero else pan + delta
                }
            }, contentAlignment = Alignment.Center) {
                Image(current.asImageBitmap(), page.detail, Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = pan.x
                    translationY = pan.y
                }, contentScale = ContentScale.Fit)
            }
            SuggestionChip(onClick = { pan = Offset.Zero; scale = 1f }) { Text("双指缩放 · 重置") }
        } else if (loading) CircularProgressIndicator(Modifier.padding(16.dp))
        else Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) { SelectionContainer { Text(text) } }
        SuggestionChip(onClick = {
            ws.full("#/file?path=" + Uri.encode(page.id) + "&machine=" + Uri.encode(machine), "文件阅读器")
        }) { Text("内置阅读器") }
    }
}
