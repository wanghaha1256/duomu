package io.github.taosama.collie.ui

import androidx.compose.ui.text.input.TextFieldValue
import io.github.taosama.collie.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PhoneLayoutTest {
    @Test fun swipeBoundariesUseActualDistanceAndDominantAxis() {
        val order = listOf(null, "A", "B", "")
        fun change(name: String?, dx: Float, dy: Float = 0f) = nextTopic(order, name, dx, dy, 28f)
        assertNull(change(null, -27.9f))
        assertEquals("A", change(null, -28f))
        assertEquals("B", change("A", -40f, 39f))
        assertEquals("A", change("A", -40f, 40f))
        assertEquals("A", change("A", 29f, -35f))
        assertNull(change("A", 28f))
        assertNull(change(null, 100f))
        assertEquals("", change("", -100f))
        assertEquals("unlisted", change("unlisted", -30f))
    }

    @Test fun routerStateComesOnlyFromLatestSuperPayload() {
        val repo = MainChatRepository(HubApi()) { null }
        repo.snapshot(JSONObject("""{"router":{"status":"working","model":"vendor/demo","effort":"high"},
            "entries":[],"topics":[{"name":"A","state":"done"}]}"""))
        assertEquals(ChatRouter("working", "vendor/demo", "high"), repo.router)
        assertEquals("处理中 · vendor/demo · 思考 高", routerCaption(repo.router, false))
        assertEquals("处理中 · demo · 高", routerCaption(repo.router, true))
        assertEquals("done", repo.cards.single().state)
        repo.snapshot(JSONObject("""{"router":{"status":"idle"},"entries":[]}"""))
        assertEquals("空闲", routerCaption(repo.router, false))
        repo.snapshot(JSONObject("""{"entries":[],"topics":[{"name":"A","state":"doing"}]}"""))
        assertTrue(routerCaption(repo.router, true).isEmpty())
    }

    @Test fun receiptOfEarlierAttemptDoesNotDiscardAReattachedQuote() {
        val draft = ChatDraft()
        val line = ChatLine("e12", "collie", "source", "A")
        draft.quote = line
        draft.field = TextFieldValue("follow up")
        val client = draft.prepare("A").second
        draft.quote = null
        draft.quote = line.copy()
        draft.reconcile(client)
        assertEquals(line, draft.quote)
        assertEquals("follow up", draft.field.text)
        assertNull(draft.client)
    }

    @Test fun explicitTargetIsPerDraftAndAttachmentsStayOnTheirMachine() {
        val draft = ChatDraft()
        draft.field = TextFieldValue("start")
        val defaults = draft.prepare("A").first.body("first")
        assertFalse(defaults.has("machine"))
        assertFalse(defaults.has("model"))
        draft.target = DispatchTarget("", "codex", "sample", "high")
        val (msg, id) = draft.prepare("A")
        val json = msg.body(id)
        assertEquals("local", json.getString("machine"))
        assertEquals("sample", json.getString("model"))
        assertEquals("high", json.getString("effort"))
        assertEquals("A", json.getString("topic"))
        assertEquals("node", msg.copy(machine = "node", paths = listOf("/document")).body("next").getString("machine"))
        draft.reconcile(id)
        assertNull(draft.destination())
    }
}
