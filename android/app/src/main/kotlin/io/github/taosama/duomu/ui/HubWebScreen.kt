package io.github.taosama.duomu.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import io.github.taosama.duomu.R
import org.json.JSONObject
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.github.taosama.duomu.data.HubCredentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayInputStream

internal enum class LinkTarget { HUB, EXTERNAL, BLOCKED }

internal fun linkTarget(origin: String, raw: String): LinkTarget {
    val hub = origin.toHttpUrlOrNull() ?: return LinkTarget.BLOCKED
    val link = raw.toHttpUrlOrNull() ?: return LinkTarget.BLOCKED
    if (link.username.isNotEmpty() || link.password.isNotEmpty() || raw.contains('\\') ||
        raw.any { it.isISOControl() }) return LinkTarget.BLOCKED
    if (link.host.trimEnd('.') != hub.host.trimEnd('.')) return LinkTarget.EXTERNAL
    return if (hub.isHttps && link.isHttps && hub.port == link.port && hub.host == link.host)
        LinkTarget.HUB else LinkTarget.BLOCKED
}

// Only the document is navigated. Never place pairing material in a URL, JavaScript or web storage.
internal fun pairingCookie(device: HubCredentials, target: String): String? {
    if (linkTarget(device.origin, target) != LinkTarget.HUB ||
        device.token.isBlank() || device.token.any { it.code !in 33..126 || it in ";,\"\\" }) return null
    return "collie_token=${device.token}; Path=/; Secure; HttpOnly; SameSite=Lax"
}

internal fun openThirdParty(context: Context, origin: String, url: String): Boolean {
    if (linkTarget(origin, url) != LinkTarget.EXTERNAL) return false
    return try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
        true
    } catch (_: ActivityNotFoundException) { false }
}

internal fun hubPage(origin: String, hash: String): String? {
    if (!hash.startsWith("#/") || hash.any { it.isISOControl() }) return null
    return (origin.trimEnd('/') + "/" + hash).takeIf { linkTarget(origin, it) == LinkTarget.HUB }
}

internal fun nestedRoute(origin: String, url: String): NativePage? {
    if (linkTarget(origin, url) != LinkTarget.HUB) return null
    val parsed = url.toHttpUrlOrNull() ?: return null
    if (parsed.encodedPath != "/" || parsed.query != null) return null
    return parseRoute("#" + (parsed.encodedFragment ?: return null))?.takeUnless {
        it.kind in setOf(Section.WEB, Section.DEVICES, Section.TIMERS)
    }
}

private class FileRequest {
    var callback: ValueCallback<Array<Uri>>? = null
    fun finish(result: Array<Uri>?) {
        val target = callback
        callback = null
        target?.onReceiveValue(result)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun HubWebScreen(workspace: ChatWorkspace, page: NativePage) {
    val device = workspace.repo.session()
    val origin = device.origin
    val url = hubPage(origin, page.id)
    val file = remember { FileRequest() }
    val context = LocalContext.current
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        file.finish(uris?.filter { it.scheme == "content" }?.toTypedArray())
    }
    val style = remember(context) {
        context.assets.open("hub-mobile.css").bufferedReader().use { it.readText() }
    }
    var menu by remember { mutableStateOf(false) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var canBack by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    fun back() {
        val view = browser
        if (view != null && view.canGoBack()) view.goBack() else workspace.back()
    }
    BackHandler { back() }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            TextButton(onClick = { back() }) { Text(if (canBack) "上页" else "返回") }
            Text(page.detail.ifBlank { "Duomu" }, Modifier.weight(1f), maxLines = 1,
                style = MaterialTheme.typography.titleMedium, overflow = TextOverflow.Ellipsis)
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(painterResource(R.drawable.ic_chat_more), "网页操作")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("刷新") }, onClick = {
                        menu = false
                        if (browser == null) { error = null; attempt++ } else browser?.reload()
                    })
                    DropdownMenuItem(text = { Text("关闭") }, onClick = { menu = false; workspace.back() })
                }
            }
        }
        if (error != null || url == null) {
            TextButton(onClick = { error = null; attempt++ }) { Text(error ?: "地址无效") }
        } else key(attempt) {
            if (progress < 100) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).also { view ->
                        browser = view
                        view.settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            javaScriptCanOpenWindowsAutomatically = false
                            setSupportMultipleWindows(false)
                        }
                        val cookies = CookieManager.getInstance()
                        cookies.setAcceptThirdPartyCookies(view, false)
                        view.webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
                                val next = req.url.toString()
                                return when (linkTarget(origin, next)) {
                                    LinkTarget.HUB -> {
                                        val native = if (req.isForMainFrame && req.hasGesture()) nestedRoute(origin, next) else null
                                        if (native != null) workspace.open(native)
                                        native != null
                                    }
                                    LinkTarget.EXTERNAL -> {
                                        if (req.isForMainFrame && req.hasGesture()) openThirdParty(context, origin, next)
                                        true
                                    }
                                    LinkTarget.BLOCKED -> true
                                }
                            }

                            override fun shouldInterceptRequest(v: WebView, req: WebResourceRequest): WebResourceResponse? {
                                if (linkTarget(origin, req.url.toString()) == LinkTarget.HUB) return null
                                return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(),
                                    ByteArrayInputStream(ByteArray(0)))
                            }

                            override fun onPageFinished(v: WebView, finished: String?) {
                                if (browser !== v || finished == null || v.url != finished) return
                                embeddedStyle(origin, finished, style)?.let { v.evaluateJavascript(it, null) }
                            }

                            override fun doUpdateVisitedHistory(v: WebView, next: String?, reload: Boolean) {
                                canBack = v.canGoBack()
                            }

                            override fun onReceivedError(v: WebView, req: WebResourceRequest, failure: WebResourceError) {
                                if (req.isForMainFrame && browser === v) error = "加载失败，点此重试"
                            }
                        }
                        view.webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }
                            override fun onShowFileChooser(
                                view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams,
                            ): Boolean {
                                if (linkTarget(origin, view.url.orEmpty()) != LinkTarget.HUB || file.callback != null) return false
                                file.callback = callback
                                try { chooser.launch(params.createIntent()) }
                                catch (_: ActivityNotFoundException) { file.finish(null) }
                                return true
                            }
                        }
                        val cookie = pairingCookie(device, url)
                        if (cookie == null) error = "请核对配对信息"
                        else cookies.setCookie(origin, cookie) { ok ->
                            if (browser === view) {
                                if (ok) view.loadUrl(url) else error = "配对同步失败，点此重试"
                            }
                        }
                    }
                },
                onRelease = { view ->
                    file.finish(null)
                    view.stopLoading()
                    view.webChromeClient = null
                    view.destroy()
                    if (view === browser) {
                        browser = null
                        // New hubs upgrade the legacy pairing cookie on the first request.
                        for (name in listOf("duomu_token", "collie_token")) {
                            CookieManager.getInstance().setCookie(origin,
                                "$name=; Max-Age=0; Path=/; Secure; HttpOnly; SameSite=Lax", null)
                        }
                    }
                },
            )
        }
    }
}

// The app shell stays mounted across hash navigation. Scope the stylesheet to its two page roots.
// Recheck in JS as navigation can race the posted evaluation. No bridge or user data is exposed.
internal fun embeddedStyle(origin: String, url: String, css: String): String? {
    if (linkTarget(origin, url) != LinkTarget.HUB) return null
    val parsed = url.toHttpUrlOrNull() ?: return null
    if (parsed.encodedPath != "/" || parsed.query != null) return null
    val expected = parsed.newBuilder().fragment(null).build().toString()
    return """
        (() => {
          if (location.origin + "/" !== ${JSONObject.quote(expected)} || location.pathname !== "/" ||
              location.search || window !== window.top || document.getElementById("duomu-embedded")) return;
          if (!document.querySelector("#app #v-auto > #auto-tabs") ||
              !document.querySelector("#app #v-devices > #dev-tabs")) return;
          const node = document.createElement("style");
          node.id = "duomu-embedded";
          node.textContent = ${JSONObject.quote(css)};
          document.head.append(node);
        })()
    """.trimIndent()
}
