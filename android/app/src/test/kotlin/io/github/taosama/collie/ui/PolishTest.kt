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

    @Test fun pairRequiresRoomForBothLabelsAndSpacing() {
        assertTrue(pairFits(listOf(120, 100), 312, 32, 8))
        assertFalse(pairFits(listOf(121, 10), 312, 32, 8))
        assertFalse(pairFits(listOf(10, 10, 10), 312, 32, 8))
    }

    @Test fun longRailsKeepEveryCandidateReachable() {
        for (count in listOf(1, 8, 30)) {
            assertEquals((0 until count).toList(), (0 until count).map { railIndex(it + .5f, count, count) })
            assertEquals(minOf(count, 24), (0 until count).map { railSegment(it, count) }.distinct().size)
        }
    }
}
