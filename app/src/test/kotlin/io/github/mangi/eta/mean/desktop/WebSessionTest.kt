package io.github.mangi.eta.mean.desktop

import org.junit.Assert.*
import org.junit.Test

class WebSessionTest {
    @Test fun timeoutReasonSurvivesTokenErasureButExplicitDisconnectDoesNotBecomeTimeout() {
        var time = 0L
        val grant = WebSession { time }
        val revoked = WebSession { time }
        val locked = WebSession { time }
        val unused = WebSession { time }
        assertEquals(180_000L, unused.remainingMs())
        repeat(5) { locked.pair("bad") }
        revoked.pair(revoked.code)
        revoked.revoke()
        grant.pair(grant.code)
        assertEquals(900_000L, grant.remainingMs())
        time = 180_000L
        unused.revoke()
        assertTrue(unused.timedOut())
        assertFalse(grant.timedOut())
        time = 900_000L
        grant.revoke()
        grant.revoke()
        assertTrue(grant.timedOut())
        assertFalse(locked.timedOut())
        assertFalse(revoked.timedOut())
        assertEquals(0L, revoked.remainingMs())
    }

    @Test fun codeIsSingleUseAndExpiryCannotBeRenewedByFailedRequests() {
        var time = 0L
        val grant = WebSession { time }
        assertEquals(8, grant.code.length)
        assertFalse(grant.authorize("Bearer "))
        val token = requireNotNull(grant.pair(grant.code))
        assertNull(grant.pair(grant.code))
        assertTrue(grant.authorize("Bearer $token"))
        time += 899999
        assertFalse(grant.authorize("Bearer other"))
        time++
        assertFalse(grant.authorize("Bearer $token"))
        val unused = WebSession { time }
        time += 180000
        assertNull(unused.pair(unused.code))
    }

    @Test fun lockoutRevocationAndAbsoluteExpiry() {
        var time = 0L
        val grant = WebSession { time }
        repeat(5) { assertNull(grant.pair("bad")) }
        assertNull(grant.pair(grant.code))
        val revoked = WebSession { time }
        val old = revoked.pair(revoked.code)
        revoked.revoke()
        assertFalse(revoked.authorize("Bearer $old"))
        val live = WebSession { time }
        val token = live.pair(live.code)
        repeat(5) { time += 600000; assertTrue(live.authorize("Bearer $token")) }
        assertEquals(600_000L, live.remainingMs())
        time += 600000
        assertFalse(live.authorize("Bearer $token"))
    }

    @Test fun postRequiresPinnedHostOriginAndJson() {
        val host = "192.168.0.5:9000"
        fun parse(raw: String) = readWebRequest(raw.byteInputStream(), host)
        val request = "POST /api/pair HTTP/1.1\r\nHost: $host\r\nOrigin: https://$host\r\nX-Mean: 1\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}"
        assertEquals("{}", parse(request).body)
        for (bad in listOf(request.replace("https://", "http://"), request.replace("Host: $host", "Host: other"),
            request.replace("X-Mean", "Other"), request.replace("Length: 2", "Length: 262145"),
            request.replace("Length: 2", "Length: 2\r\nContent-Length: 3"), request.replace("application/json", "text/plain"))) {
            assertThrows(IllegalArgumentException::class.java) { parse(bad) }
        }
    }
}
