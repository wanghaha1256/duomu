package io.github.taosama.collie.ui

import io.github.taosama.collie.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V18LayoutTest {
    @Test fun decisionsRequireExplicitEvidence() {
        val q = ChatLine("e1","collie","pick",decision=true,options=listOf("A","B"))
        val a = ChatLine("e2","user","A",parent="e1")
        fun history(line: ChatLine) = decisionHistory(listOf(q,line), emptySet(), emptyMap())["e1"]
        assertNull(history(a.copy(text="unrelated")))
        assertNull(history(a.copy(receipt="failed")))
        assertNull(history(a.copy(receipt="unknown")))
        assertNull(history(a.copy(removed=true)))
        assertNull(history(a.copy(parent="e0")))
        assertEquals(DecisionRecord("已选 · A","e2"), history(a))
        assertNull(history(a.copy(files=listOf(ChatFile("/doc"))))?.replyId)
        assertNull(history(a.copy(topic="other"))?.replyId)
        assertEquals("已回复 · ok", history(a.copy(text="ok",answer=true))?.label)
        assertTrue(decisionHistory(listOf(q,a),setOf("e1"),emptyMap()).isEmpty())
        assertTrue(decisionHistory(listOf(q),emptySet(),emptyMap()).isEmpty())
    }

    @Test fun checkAndOptionStateAreDistinct() {
        assertEquals("已看",JSONObject("""{"status":"done","kind":"check"}""").settledChoice())
        assertNull(JSONObject("""{"status":"expired","kind":"check"}""").settledChoice())
        assertNull(JSONObject("""{"status":"done","kind":"options","answer":{"dismissed":true}}""").settledChoice())
        assertEquals("已选 · A",JSONObject("""{"status":"done","kind":"options","options":["A","B"],"answer":{"choice":"A"}}""").settledChoice())
    }

    @Test fun nextPendingFollowsTheOriginalOrderEvenWhenNewItemsArrive() {
        val step = PendingStep("b",listOf("a","b","c","d"))
        assertNull(step.next(listOf("b","c")))
        assertNull(step.next(emptyList()))
        assertEquals("d",step.next(listOf("new","a","d")))
        assertEquals("a",step.next(listOf("new","a")))
        assertEquals("new",step.next(listOf("new")))
    }

    @Test fun replyAndWireShareTheSameTopic() {
        val source = ChatLine("e1","collie","x",topic="来源")
        assertEquals("来源", destinationTopic(source, "当前位置"))
        assertEquals("当前位置", destinationTopic(source.copy(topic=""),"当前位置"))
        assertNull(destinationTopic(null, ""))
        val body = Outgoing("answer",source,"当前位置",emptyList(),"").body("fixture")
        assertEquals(body.getString("topic"),destinationTopic(source,"当前位置"))
    }

    @Test fun diffDoesNotCountFileHeadersOrContext() {
        val signs = diffSigns(listOf("diff --git a/b b/b","--- a/b","+++ b/b","@@ -2 +3 @@"," before","-old","+new","+extra","--- literal"))
        assertEquals(listOf(0,0,0,0,0,-1,1,1,-1), signs)
        assertTrue(isPatch(MessageBlock.Code("diff", "+new")))
        assertFalse(isPatch(MessageBlock.Code("kotlin", "+counter")))
    }

    @Test fun assignedWorkDoesNotHideAPendingChoice() {
        val delegated = TaskItem("tasks/d.md",worker="build")
        assertTrue(delegated.isDelegated())
        assertFalse(delegated.copy(decision="e1").isDelegated())
        assertFalse(delegated.copy(worker="").isDelegated())
    }

    @Test fun columnsKeepReadableBounds() {
        val widths = columnWidths(listOf(listOf("A","状态"),listOf("B","中文".repeat(80),"X")))
        assertEquals(listOf(116,280,116),widths)
    }
}
