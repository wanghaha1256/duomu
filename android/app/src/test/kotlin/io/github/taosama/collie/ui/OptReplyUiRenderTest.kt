package io.github.taosama.collie.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.taosama.collie.data.PendingDecision
import io.github.taosama.collie.data.Dashboard
import io.github.taosama.collie.data.MainChatRepository
import io.github.taosama.collie.data.HubApi
import org.json.JSONObject
import io.github.taosama.collie.sync.CompanionState
import io.github.taosama.collie.sync.SyncStatus
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
class OptReplyUiRenderTest {
    private val now: Instant = Instant.parse("2026-12-07T06:46:00Z")

    @Test
    fun rendersCompactOpenButtonAndOptionRows() {
        val densityRef = floatArrayOf(1f)
        val openHeightPx = renderAndMeasure("impl-android-open-button.png", densityOut = densityRef) {
            HomeOpenCollieButton(onClick = {}, iconOnly = false)
        }
        val minTouchPx = (48f * densityRef[0]).toInt()
        assertTrue("Expected >= 48dp touch height, got ${openHeightPx}px", openHeightPx >= minTouchPx)

        val iconOnlyHeightPx = renderAndMeasure("impl-android-open-button-compact.png", widthDp = 360, fontScale = 1.3f, densityOut = densityRef) {
            HomeOpenCollieButton(onClick = {}, iconOnly = true)
        }
        assertTrue("Expected >= 48dp icon-only touch height, got ${iconOnlyHeightPx}px", iconOnlyHeightPx >= (48f * densityRef[0]).toInt())

        renderAndMeasure("impl-android-header-and-rows.png") {
            Column(Modifier.fillMaxWidth().background(collieColors.bg2)) {
                HomeHeader(
                    state = CompanionState(status = SyncStatus.SYNCED, lastSyncAt = now),
                    now = now,
                    syncing = false,
                    onSync = {},
                    onOpenChat = {},
                    onSettings = {},
                )
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    CompanionCard {
                        Column {
                            DecisionRow(
                                item = PendingDecision(
                                    id = "e1",
                                    summary = "shop-api/migrations 整理完了，那 3 个从没在生产跑过的旧回滚脚本怎么处理？",
                                    at = now.minusSeconds(360),
                                    options = listOf("移到 archive 留档", "直接删掉"),
                                ),
                                phase = null,
                                now = now,
                                onRoute = {},
                                onAcknowledge = {},
                                onChoose = {}, initiallyExpanded = true,
                            )
                            CompanionDivider()
                            DecisionRow(
                                item = PendingDecision(
                                    id = "e2",
                                    summary = "发布说明写好了，要我直接开 PR 吗？",
                                    at = now.minusSeconds(180),
                                    options = listOf("直接开 PR", "我先看看", "先不发"),
                                ),
                                phase = null,
                                now = now,
                                onRoute = {},
                                onAcknowledge = {},
                                onChoose = {}, initiallyExpanded = true,
                            )
                            CompanionDivider()
                            DecisionRow(
                                item = PendingDecision(
                                    id = "e3",
                                    summary = "v1.5 范围二选一，只能从卡片上选（强制选择）",
                                    at = now.minusSeconds(120),
                                    options = listOf("先做任务面板", "先做通知"),
                                    requireChoice = true,
                                ),
                                phase = null,
                                now = now,
                                onRoute = {},
                                onAcknowledge = {},
                                onChoose = {}, initiallyExpanded = true,
                            )
                            CompanionDivider()
                            DecisionRow(
                                item = PendingDecision(
                                    id = "e4",
                                    summary = "首屏慢先查哪块？打包体积 / 接口瀑布 / 字体 / 图片，四选一",
                                    at = now.minusSeconds(60),
                                    options = listOf("打包体积", "接口瀑布", "字体", "图片"),
                                ),
                                phase = null,
                                now = now,
                                onRoute = {},
                                onAcknowledge = {},
                                onChoose = {}, initiallyExpanded = true,
                            )
                        }
                    }
                }
            }
        }
        val threeOptBounds = mutableMapOf<String, Rect>()
        val threeOptWidthPx = floatArrayOf(0f)
        renderAndMeasure(
            "impl-android-three-opt-row.png",
            onMeasured = { view ->
                threeOptWidthPx[0] = view.measuredWidth.toFloat()
                collectTextBounds(view, threeOptBounds)
            },
        ) {
            Column(Modifier.fillMaxWidth().background(collieColors.bg2).padding(horizontal = 16.dp, vertical = 10.dp)) {
                CompanionCard {
                    DecisionRow(
                        item = PendingDecision(
                            id = "e2",
                            summary = "发布说明写好了，要我直接开 PR 吗？",
                            at = now.minusSeconds(180),
                            options = listOf("直接开 PR", "我先看看", "先不发"),
                        ),
                        phase = null,
                        now = now,
                        onRoute = {},
                        onAcknowledge = {},
                        onChoose = {}, initiallyExpanded = true,
                    )
                }
            }
        }
        val opt1 = assertNotNull("missing option 1", threeOptBounds["直接开 PR"]).let { threeOptBounds["直接开 PR"]!! }
        val opt2 = assertNotNull("missing option 2", threeOptBounds["我先看看"]).let { threeOptBounds["我先看看"]!! }
        val opt3 = assertNotNull("missing option 3", threeOptBounds["先不发"]).let { threeOptBounds["先不发"]!! }
        val writeBtn = assertNotNull("missing write button", threeOptBounds["自己写"]).let { threeOptBounds["自己写"]!! }
        val delegateBtn = assertNotNull("missing delegate button", threeOptBounds["交给 Collie"]).let { threeOptBounds["交给 Collie"]!! }
        assertTrue("3 options should sit on row 1: $opt1 $opt2 $opt3", abs(opt1.top - opt2.top) < 4f && abs(opt1.top - opt3.top) < 4f)
        assertTrue("自己写 should wrap to row 2 below options: write=$writeBtn opt1=$opt1", writeBtn.top > opt1.bottom)
        assertTrue("自己写 and 交给 Collie should sit on the same row 2: write=$writeBtn delegate=$delegateBtn", abs(writeBtn.top - delegateBtn.top) < 4f)
        assertTrue("交给 Collie should sit right of 自己写: write=$writeBtn delegate=$delegateBtn", delegateBtn.left > writeBtn.right)
        assertTrue("交给 Collie must stay inside 390dp width: delegate=$delegateBtn width=${threeOptWidthPx[0]}", delegateBtn.right <= threeOptWidthPx[0])
    }

    @Test fun chatReadingAreaAndBottomToolsFitPhoneWidths() {
        for ((width, scale) in listOf(390 to 1f, 360 to 1.3f)) {
            val repo = MainChatRepository(HubApi()) { null }
            repo.snapshot(JSONObject("""{"entries":[
                {"id":"e1","role":"user","topic":"移动端","text":"帮我对比这两版的阅读体验。"},
                {"id":"e2","role":"collie","topic":"移动端","text":"## 主会话\n- **阅读区域** 更宽。\n- 工具移到底部，保留发送位置。"},
                {"id":"e3","role":"user","topic":"发布计划","text":"列一下版本信息。"},
                {"id":"e4","role":"collie","topic":"发布计划","text":"版本号是 `0.1.14-dev`，构建号 16。"}
            ],"pinned":[{"summary":"先做真机回归"}]}"""))
            val ws = ChatWorkspace("capture", repo)
            val bounds = mutableMapOf<String, Rect>()
            val density = floatArrayOf(1f)
            renderAndMeasure("chat-$width.png", widthDp = width, fontScale = scale, densityOut = density,
                onMeasured = { collectTextBounds(it, bounds) }) {
                Column(Modifier.fillMaxWidth().height(780.dp).background(collieColors.bg)) {
                    Box(Modifier.weight(1f)) { MainChatScreen(ws, Dashboard(), {}, {}) }
                    CompanionTabs(0) {}
                }
            }
            val title = requireNotNull(bounds["全部话题 ▾"])
            val composer = requireNotNull(bounds["告诉 Collie…"])
            val navigation = requireNotNull(bounds["主会话"])
            assertTrue(title.bottom <= 56 * density[0])
            assertTrue(composer.bottom < navigation.top)
            assertTrue(bounds.containsKey("发布计划"))
            assertTrue(bounds.keys.any { it.startsWith("• 阅读区域") })
            ws.close()
        }
    }

    private fun collectTextBounds(composeView: ComposeView, out: MutableMap<String, Rect>) {
        val root = (0 until composeView.childCount)
            .map { composeView.getChildAt(it) }
            .filterIsInstance<RootForTest>()
            .firstOrNull()
            ?.semanticsOwner
            ?.unmergedRootSemanticsNode ?: return
        fun visit(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.Text)?.forEach { annotated ->
                out[annotated.text] = node.boundsInRoot
            }
            node.children.forEach(::visit)
        }
        visit(root)
    }

    private fun renderAndMeasure(
        fileName: String,
        widthDp: Int = 390,
        fontScale: Float = 1f,
        densityOut: FloatArray? = null,
        onMeasured: ((ComposeView) -> Unit)? = null,
        content: @androidx.compose.runtime.Composable () -> Unit,
    ): Int {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val composeView = ComposeView(activity).apply {
            setContent {
                val base = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = fontScale)) {
                    CompanionTheme(content)
                }
            }
        }
        activity.setContentView(
            composeView,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        shadowOf(activity.mainLooper).idle()
        val density = activity.resources.displayMetrics.density
        densityOut?.set(0, density)
        val widthPx = (widthDp * density).toInt()
        composeView.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        composeView.layout(0, 0, composeView.measuredWidth, composeView.measuredHeight)
        shadowOf(activity.mainLooper).idle()
        onMeasured?.invoke(composeView)
        val height = composeView.measuredHeight
        assertTrue("Expected positive width for $fileName", composeView.measuredWidth > 0)
        assertTrue("Expected positive height for $fileName", height > 0)

        val captureDir = System.getenv("COLLIE_CAPTURE_DIR") ?: System.getProperty("collie.captureDir")
        if (!captureDir.isNullOrBlank()) {
            val bitmap = Bitmap.createBitmap(
                composeView.measuredWidth,
                height,
                Bitmap.Config.ARGB_8888,
            )
            composeView.draw(Canvas(bitmap))
            val outDir = File(captureDir).apply { mkdirs() }
            FileOutputStream(File(outDir, fileName)).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bitmap.recycle()
        }
        controller.pause().stop().destroy()
        return height
    }
}
