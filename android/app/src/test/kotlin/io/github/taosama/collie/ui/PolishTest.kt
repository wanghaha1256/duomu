package io.github.taosama.collie.ui

import io.github.taosama.collie.data.NodeItem
import org.junit.Assert.*
import org.junit.Test

class PolishTest {
    @Test fun onlyOnlineRemoteDevicesAddAnAttachmentChoice() {
        val local = NodeItem("@local", "Hub", local = true, online = true)
        val remote = NodeItem("node", "Mac")
        assertEquals(listOf(""), uploadTargets(listOf(local, remote)).keys.toList())
        assertEquals(listOf("", "node"), uploadTargets(listOf(local, remote.copy(online = true))).keys.toList())
    }

    @Test fun filenamePreservesExtension() {
        assertEquals("报告.md", shortFileName("报告.md"))
        assertTrue(shortFileName("a".repeat(30) + ".json").endsWith(".json"))
    }
}
