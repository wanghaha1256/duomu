package io.github.taosama.collie.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.taosama.collie.data.*
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp")
class V21ReplyHeaderTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val controller by lazy { Robolectric.buildActivity(ComponentActivity::class.java).setup() }
    private val ws by lazy { ChatWorkspace("fixture", MainChatRepository(HubApi()) { null }) }

    @After fun destroyHost() {
        controller.pause().stop().destroy()
        ws.close()
    }

    private val frame = JSONObject("""{"entries":[
        {"id":"e1","role":"user","topic":"游记","text":"怎么安排","re":{"text":"路线资料"}},
        {"id":"e2","role":"collie","topic":"游记","text":"沿湖出发\n下午返程",
         "re":{"entry":"e1","text":"怎么安排"},"files":[{"path":"/map.pdf","name":"路线图.pdf"}]},
        {"id":"e3","role":"collie","topic":"游记","text":"选择路线","options":["短线","长线"]}
    ],"pending":[{"id":"e3","options":["短线","长线"]}]}""")

    private fun render(topic: String?) {
        ws.repo.snapshot(frame)
        ws.topic = topic
        controller.get().setContent { CompanionTheme { MainChatScreen(ws, Dashboard(), ws::navigate, {}) } }
    }

    private fun checkHeader(id: String, folded: Boolean) {
        val tag = if (folded) "expand" else "fold"
        val header = compose.onNodeWithTag("$tag:$id").assertHasClickAction().assertWidthIsAtLeast(337.dp)
            .fetchSemanticsNode().boundsInRoot
        val arrow = compose.onNodeWithTag("chevron:$id", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(header.left, arrow.left, 1f)
        assertEquals(header.center.y, arrow.center.y, 1f)
        if (folded) {
            compose.onNodeWithTag("body:$id").assertDoesNotExist()
        } else {
            val body = compose.onNodeWithTag("body:$id").fetchSemanticsNode().boundsInRoot
            assertEquals(header.left, body.left, 1f)
            assertEquals(header.right, body.right, 1f)
            assertEquals(header.bottom, body.top, 1f)
        }
    }

    @Test fun quoteIsOneFullWidthControlAboveBodyAndDoesNotAffectHumanQuotes() {
        render(null)
        compose.onNodeWithTag("fold:e1").assertDoesNotExist()
        compose.onNodeWithText("↳ 路线资料").assertExists()
        compose.onAllNodesWithText("↳ 怎么安排", useUnmergedTree = true).assertCountEquals(1)
        checkHeader("e2", false)
        compose.onNodeWithTag("fold:e2").performTouchInput { click(centerRight.copy(x = width * .94f)) }
        checkHeader("e2", true)
        compose.onNodeWithText("路线图.pdf").assertDoesNotExist()
        checkHeader("e3", false)
        compose.onNodeWithTag("expand:e2").performTouchInput { click(center) }
        checkHeader("e2", false)
        compose.onNodeWithText("路线图.pdf", substring = true).assertExists()
        compose.onNodeWithTag("body:e2").performClick()
        compose.onNodeWithText("引用").assertExists()
        checkHeader("e2", false)
    }

    @Test fun plainHeaderTogglesDecisionAndQuotedHeaderWorksInTopic() {
        render("游记")
        checkHeader("e2", false)
        compose.onNodeWithText("↳ 怎么安排").performClick()
        checkHeader("e2", true)
        checkHeader("e3", false)
        compose.onNodeWithTag("fold:e3").performTouchInput { click(center) }
        compose.onNodeWithText("短线").assertDoesNotExist()
        compose.onNodeWithText("待确认 · 展开").assertExists()
        compose.runOnIdle { ws.repo.snapshot(frame) }
        checkHeader("e3", true)
        compose.onNodeWithTag("expand:e3").performTouchInput { click(centerRight.copy(x = width * .9f)) }
        compose.onNodeWithText("短线").assertHasClickAction()
        checkHeader("e2", true)
        checkHeader("e3", false)
        compose.onNodeWithTag("expand:e2").performClick()
        checkHeader("e2", false)
    }
}
