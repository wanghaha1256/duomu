package io.github.taosama.collie.ui

import io.github.taosama.collie.data.NodeItem
import org.junit.Assert.*
import org.junit.Test
import io.github.taosama.collie.data.ProjectSession
import java.time.Instant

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
        assertTrue(choicesFit(listOf(120, 100), 312, 32, 8))
        assertFalse(choicesFit(listOf(121, 10), 312, 32, 8))
        assertTrue(choicesFit(listOf(10, 10, 10), 312, 32, 8))
        assertFalse(choicesFit(listOf(10, 10, 120), 312, 32, 8))
    }

    @Test fun longRailsKeepEveryCandidateReachable() {
        for (count in listOf(1, 8, 30)) {
            assertEquals((0 until count).toList(), (0 until count).map { railIndex(it + .5f, count, count) })
            assertEquals(minOf(count, 24), (0 until count).map { railSegment(it, count) }.distinct().size)
        }
    }

    @Test fun duplicateDirectoriesUseShortestUniqueSuffixOnEachMachine() {
        fun session(id: String, path: String, machine: String = "Hub") =
            ProjectSession(id, "测试", path, machine, false, Instant.EPOCH)
        val rows = listOf(session("a", "/src/one/app/"), session("b", "/src/two/app"),
            session("c", "/src/two/app", "Mac"), session("d", "/src/two/app"))
        val labels = projectLabels(rows)
        assertEquals("Hub · one/app", labels["a"])
        assertEquals("Hub · two/app", labels["b"])
        assertEquals(labels["b"], labels["d"])
        assertEquals("Mac · app", labels["c"])
    }

    @Test fun embeddedStylesAreOnlyForThePairedHttpsShell() {
        val origin = "https://hub.example"
        val code = requireNotNull(embeddedStyle(origin, "$origin/#/auto/settings", "a { color: red }"))
        assertTrue(code.contains("location.origin"))
        assertFalse(code.contains("cookie"))
        for (url in listOf("http://hub.example/", "$origin:444/", "$origin/file", "$origin/?q=1", "https://other.example/")) {
            assertNull(embeddedStyle(origin, url, ""))
        }
    }
}
