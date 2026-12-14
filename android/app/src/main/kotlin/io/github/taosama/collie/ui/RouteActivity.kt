package io.github.taosama.collie.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import io.github.taosama.collie.CollieApplication
import io.github.taosama.collie.R
import io.github.taosama.collie.sync.CompanionState
import java.net.URLDecoder
import kotlinx.coroutines.launch

internal enum class Section(val title: String) {
    MORE("更多功能"), WEB("完整功能"), CHAT("主会话"), MESSAGE("消息详情"), DECISION("待确认"), ASK("会话答复"),
    TASK("任务详情"), DELIVERY("任务交付"), COMPLETED("今日完成"), WORKERS("会话与助手"),
    WORKER("Worker 详情"), PANE("Agent 会话"), HISTORY("历史会话"), TERMINAL("实时终端"),
    INBOX("收件箱"), CONVERSATION("会话消息"), DEVICES("电脑"), MACHINE("机器状态与用量"),
    TIMERS("定时任务"), FILE("附件预览"), SEARCH("搜索"), PROJECTS("项目速览"),
}

internal data class NativePage(
    val kind: Section,
    val id: String = "",
    val detail: String = "",
    val machine: String = "",
)

// Keep existing notification/widget payloads compatible. No generated hash leaves the app.
internal fun parseRoute(route: String): NativePage? {
    if (!Routes.valid(route)) return null
    if (route == "#/auto") return NativePage(Section.WEB, route)
    fun decode(value: String) = URLDecoder.decode(value, Charsets.UTF_8)
    return when {
        route == Routes.home() -> NativePage(Section.CHAT)
        route == Routes.inbox() -> NativePage(Section.INBOX)
        route == Routes.devices() || route == "#/devices" -> NativePage(Section.DEVICES)
        route == Routes.timers() -> NativePage(Section.TIMERS)
        route == Routes.completed() -> NativePage(Section.COMPLETED)
        route.startsWith("#/collie?entry=") -> NativePage(Section.CHAT, route.substringAfter('='))
        route.startsWith("#/collie?delivery=") -> NativePage(Section.DELIVERY, decode(route.substringAfter('=')))
        route.startsWith("#/auto/memory?file=") -> NativePage(Section.TASK, decode(route.substringAfter('=')))
        route.startsWith("#/p/") -> NativePage(Section.PANE, decode(route.substringAfter("#/p/")))
        route.startsWith("#/d/pane/") -> NativePage(Section.ASK, decode(route.substringAfter("#/d/pane/")))
        route.startsWith("#/d/") -> NativePage(Section.DECISION, route.substringAfter("#/d/"))
        route.startsWith("#/inbox/") -> {
            val parts = route.removePrefix("#/inbox/").split('/').map(::decode)
            NativePage(Section.CONVERSATION, parts[1], parts.getOrNull(2).orEmpty(), parts[0])
        }
        else -> null
    }
}

internal fun notificationRoute(state: CompanionState, intent: Intent): Pair<String, String>? {
    val scope = Routes.expectedScope(intent) ?: return null
    if (state.origin == null || scope != state.scopeKey) return null
    val route = Routes.route(intent) ?: return null
    return if (parseRoute(route) != null) scope to route else null
}

internal fun mainIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

class RouteActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val runtime = (application as CollieApplication).runtime
        lifecycleScope.launch {
            runtime.awaitReady()
            val target = notificationRoute(runtime.state.value, intent)
            if (target != null) {
                runtime.nativeDestination.value = target
            } else {
                Toast.makeText(this@RouteActivity, R.string.route_expired, Toast.LENGTH_SHORT).show()
            }
            startActivity(mainIntent(this@RouteActivity))
            finish()
        }
    }
}
