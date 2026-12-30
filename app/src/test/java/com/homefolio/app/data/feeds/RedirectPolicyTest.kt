package com.homefolio.app.data.feeds

import java.net.URL
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Redirect revalidation: same registrable domain, HTTPS only. */
class RedirectPolicyTest {

    @Test
    fun `same domain redirect is allowed`() {
        val target = allowedRedirectTarget(
            URL("https://portal.amfiindia.com/spages/NAVAll.txt"),
            "https://www.amfiindia.com/spages/NAVAll.txt",
        )
        assertEquals("www.amfiindia.com", target?.host)
    }

    @Test
    fun `relative redirect stays on host`() {
        val target = allowedRedirectTarget(
            URL("https://api.mfapi.in/mf/120716"),
            "/mf/120716?x=1",
        )
        assertEquals("api.mfapi.in", target?.host)
    }

    @Test
    fun `cross domain redirect is blocked`() {
        assertNull(
            allowedRedirectTarget(
                URL("https://api.mfapi.in/mf/120716"),
                "https://evil.example/mf/120716",
            ),
        )
    }

    @Test
    fun `https downgrade is blocked`() {
        assertNull(
            allowedRedirectTarget(
                URL("https://api.mfapi.in/mf/120716"),
                "http://api.mfapi.in/mf/120716",
            ),
        )
    }
}
