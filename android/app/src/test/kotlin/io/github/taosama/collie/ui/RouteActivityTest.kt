package io.github.taosama.collie.ui

import android.app.Application
import android.content.Intent
import io.github.taosama.collie.data.HubCredentials
import io.github.taosama.collie.sync.CompanionState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class RouteActivityTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val origin = "https://hub.example:8443"
    private val scope = "a".repeat(64)
    private val paired = CompanionState(origin = origin, scopeKey = scope)
    private val routes = mapOf(
        Routes.home() to Section.CHAT,
        Routes.entry("e8")!! to Section.CHAT,
        Routes.pane("p:4@desk")!! to Section.PANE,
        Routes.decision("e3")!! to Section.DECISION,
        Routes.paneDecision("p:4@desk")!! to Section.ASK,
        Routes.task("tasks/a b.md")!! to Section.TASK,
        Routes.delivery("tasks/a.md")!! to Section.DELIVERY,
        Routes.inbox() to Section.INBOX,
        Routes.inbox("larkx", "id/42", "a")!! to Section.CONVERSATION,
        Routes.completed() to Section.COMPLETED,
        Routes.devices() to Section.DEVICES, "#/devices" to Section.DEVICES,
        Routes.timers() to Section.TIMERS, "#/auto" to Section.WEB,
    )

    @Test fun allNotificationTypesUseExplicitAppActivities() {
        for ((hash, kind) in routes) {
            val intent = Routes.intent(app, hash, scope)
            assertEquals(RouteActivity::class.java.name, intent.component?.className)
            assertNotEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals(scope to hash, notificationRoute(paired, intent))
            assertEquals(kind, parseRoute(hash)?.kind)
            assertFalse(openThirdParty(app, origin, "$origin/$hash"))
        }
        assertEquals(MainActivity::class.java.name, mainIntent(app).component?.className)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun changedScopeAndMalformedRoutesCannotOpen() {
        assertNull(notificationRoute(paired, Routes.intent(app, Routes.home(), "other")))
        assertNull(notificationRoute(paired, Routes.intent(app, Routes.home())))
        assertNull(notificationRoute(CompanionState(), Routes.intent(app, Routes.home(), scope)))
        assertNull(notificationRoute(paired, Routes.intent(app, "https://other.example", scope)))
        assertNull(parseRoute("#/p/%00"))
    }

    @Test fun onlyHumanExternalLinksMayLeave() {
        assertEquals(LinkTarget.EXTERNAL, linkTarget(origin, "https://github.com/example"))
        assertEquals(LinkTarget.EXTERNAL, linkTarget(origin, "https://a.larkoffice.com/docx/id"))
        for (bad in listOf("javascript:alert(1)", "intent://test", "file:///example",
            "https://hub.example:9999", "http://hub.example/", "https://hub.example@other.example/")) {
            assertEquals(bad, LinkTarget.BLOCKED, linkTarget(origin, bad))
        }
        assertEquals(Section.PANE, nestedRoute(origin, "$origin/#/p/p%40desk")?.kind)
        assertNull(nestedRoute(origin, "$origin/#/auto/kb/map"))
        assertNull(nestedRoute(origin, "https://other.example/#/p/1"))
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun cookieCanOnlyBeInstalledForPairedOriginAndNeverEntersUrl() {
        val fixture = HubCredentials(origin, "phone", "test-only")
        fullPages.forEach { (_, route) ->
            val url = requireNotNull(hubPage(origin, route))
            assertEquals(LinkTarget.HUB, linkTarget(origin, url))
            assertFalse(url.contains(fixture.token))
            assertEquals("collie_token=test-only; Path=/; Secure; HttpOnly; SameSite=Lax", pairingCookie(fixture, url))
            assertFalse(openThirdParty(app, origin, url))
        }
        assertNull(pairingCookie(fixture, "https://other.example"))
        assertNull(pairingCookie(fixture, "https://hub.example/"))
        assertNull(pairingCookie(fixture.copy(token = "a;b"), origin))
        assertNull(hubPage(origin, "https://other.example"))
    }

    @Test fun internalPushDoesNotDuplicateOrLoseBackStack() {
        val ws = ChatWorkspace(scope, io.github.taosama.collie.data.MainChatRepository(io.github.taosama.collie.data.HubApi()) { null })
        ws.navigate(Routes.inbox())
        ws.navigate(Routes.inbox("larkx", "a/b")!!)
        ws.navigate(Routes.inbox("larkx", "a/b")!!)
        assertEquals(2, ws.navigation.size)
        assertEquals("a/b", ws.page?.id)
        ws.back()
        assertEquals(Section.INBOX, ws.page?.kind)
        ws.navigate(Routes.entry("e1")!!)
        assertEquals("e1", ws.jump)
        assertTrue(ws.chatOpen)
        assertNull(ws.page)
        assertNull(shadowOf(app).nextStartedActivity)
        ws.close()
    }
}
