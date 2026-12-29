package com.homefolio.app.data.importing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IncomingStatementIntentTest {

    @Test
    fun `allows only content and file schemes`() {
        assertTrue(IncomingStatementIntent.isAllowedScheme("content"))
        assertTrue(IncomingStatementIntent.isAllowedScheme("CONTENT"))
        assertTrue(IncomingStatementIntent.isAllowedScheme("file"))
        assertFalse(IncomingStatementIntent.isAllowedScheme("https"))
        assertFalse(IncomingStatementIntent.isAllowedScheme("http"))
        assertFalse(IncomingStatementIntent.isAllowedScheme("javascript"))
        assertFalse(IncomingStatementIntent.isAllowedScheme(null))
    }

    @Test
    fun `action view resolves content or file data uri and rejects remote schemes`() {
        assertEquals(
            "content://com.google.android.gm.sapi/mail/123",
            IncomingStatementIntent.resolveTarget(
                action = "android.intent.action.VIEW",
                dataUri = "content://com.google.android.gm.sapi/mail/123",
                dataScheme = "content",
                streamUri = null,
                streamScheme = null,
            ),
        )
        assertNull(
            IncomingStatementIntent.resolveTarget(
                action = "android.intent.action.VIEW",
                dataUri = "https://evil.example/cas.pdf",
                dataScheme = "https",
                streamUri = null,
                streamScheme = null,
            ),
        )
    }

    @Test
    fun `action send resolves extra stream uri and ignores unrelated actions`() {
        assertEquals(
            "content://mail/attachment/1",
            IncomingStatementIntent.resolveTarget(
                action = "android.intent.action.SEND",
                dataUri = null,
                dataScheme = null,
                streamUri = "content://mail/attachment/1",
                streamScheme = "content",
            ),
        )
        assertNull(
            IncomingStatementIntent.resolveTarget(
                action = "android.intent.action.MAIN",
                dataUri = "content://mail/attachment/1",
                dataScheme = "content",
                streamUri = "content://mail/attachment/1",
                streamScheme = "content",
            ),
        )
        assertNull(
            IncomingStatementIntent.resolveTarget(
                action = "android.intent.action.SEND",
                dataUri = null,
                dataScheme = null,
                streamUri = "https://evil.example/cas.pdf",
                streamScheme = "https",
            ),
        )
    }
}
