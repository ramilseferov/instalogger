package com.instalogger.app.util

import org.junit.Assert.assertEquals
import org.junit.Test

class TextSanitizerTest {

    @Test
    fun cleanDisplayText_preservesUrlsWithSlashNWhileConvertingStandaloneMarker() {
        val raw = "Check https://example.com/news and /notes/item /n Second line"
        val cleaned = raw.cleanDisplayText()
        assertEquals("Check https://example.com/news and /notes/item \n Second line", cleaned)
    }

    @Test
    fun cleanDisplayText_decodesEntitiesAndEscapesAndCollapsesBlankLines() {
        val raw = "Hello &amp; welcome\\n\\n\\n&quot;Test&quot; &#39;ok&#x27; &lt;tag&gt;\\r\\nDone"
        val cleaned = raw.cleanDisplayText()
        assertEquals("Hello & welcome\n\n\"Test\" 'ok' <tag>\nDone", cleaned)
    }

    @Test
    fun cleanDisplayText_handlesNullAndBlank() {
        val nullText: String? = null
        assertEquals("", nullText.cleanDisplayText())
        assertEquals("", "   ".cleanDisplayText())
    }
}
