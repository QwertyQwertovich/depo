package de.depo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelTest {
    @Test fun versions() {
        assertTrue(compareVersions("1.10", "1.9.4") > 0)
        assertTrue(compareVersions("2.3.4", "2.3.4") == 0)
        assertTrue(compareVersions("1.0", "1") == 0)
        assertTrue(compareVersions("0.8", "0.10") < 0)
    }

    @Test fun tags() {
        assertEquals("1.10", versionOf("v1.10", ""))
        assertEquals("1.2", versionOf("telemetry-v1.2", "telemetry-"))
    }

    @Test fun feed() {
        val feed = parseFeed("<feed><link href=\"https://github.com/a/b/releases\"/>" + listOf("perron-v0.4", "depo-v1.0", "perron-v0.3").joinToString("") {
            "<entry><updated>2026-12-24T00:10:00Z</updated><link rel=\"alternate\" type=\"text/html\" href=\"https://github.com/a/b/releases/tag/$it\"/></entry>" })
        assertEquals(3, feed.size)
        val app = AppInfo("perron", "de.perron", "", "", "", "", "", "a/b", "perron-", "Perron.apk", 29, "", "", 0, "")
        val old = listOf(Release("0.3", "notes", "", "u", 5, "sum"))
        val all = mergeFeed(old, feed, app)
        assertEquals(listOf("0.4", "0.3"), all.map { it.version })
        assertEquals("notes", all[1].notes)
        assertEquals("https://github.com/a/b/releases/download/perron-v0.4/Perron.apk", all[0].url)
        assertEquals("2026-12-24", all[0].date)
    }

    @Test fun notes() {
        assertEquals("Заголовок\n\n• жирный пункт\n• ссылка", plainNotes("## Заголовок\r\n\r\n\r\n- **жирный** пункт\r\n* [ссылка](https://a.b/c)"))
    }
}
