package com.aegis.chat.log

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Diagnostic log: ring buffer cap + credential redaction (no plaintext/keys). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class AppLogTest {

    private val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun redactsTokensPasswordsAndQueryCodes() {
        assertEquals("token=<redacted>", AppLog.redact("token=abc.def.ghi"))
        assertTrue(AppLog.redact("?token=secret&q=1").contains("token=<redacted>"))
        assertTrue(AppLog.redact("Authorization: Bearer eyJhbGciOi.abc").contains("<redacted>"))
        assertTrue(AppLog.redact("password=hunter2").contains("password=<redacted>"))
        assertFalse(AppLog.redact("password=hunter2").contains("hunter2"))
    }

    @Test
    fun networkEntriesStripQueryValues() {
        AppLog.clear()
        AppLog.network("GET", "/rooms?token=secret&afterSeq=3", 200, 12)
        val entry = AppLog.snapshot().single()
        assertTrue(entry.message.contains("GET /rooms -> 200"))
        assertFalse(entry.message.contains("secret"))
        assertFalse(entry.message.contains("afterSeq"))
    }

    @Test
    fun ringBufferKeepsAtMost500Entries() {
        AppLog.clear()
        repeat(700) { AppLog.event("TEST", "entry-$it") }
        val entries = AppLog.snapshot()
        assertEquals(500, entries.size)
        assertEquals("entry-200", entries.first().message)
        assertEquals("entry-699", entries.last().message)
    }

    @Test
    fun exportContainsContextButNoCredentialsOrMessages() {
        AppLog.clear()
        AppLog.event("AUTH", "token=supersecret")
        AppLog.ws("Message")
        val text = AppLog.exportText(context)
        assertTrue(text.contains("Aegis diagnostic log"))
        assertTrue(text.contains("app="))
        assertTrue(text.contains("WS Message"))
        assertFalse(text.contains("supersecret"))
        assertFalse(text.contains("message text"))
    }
}
