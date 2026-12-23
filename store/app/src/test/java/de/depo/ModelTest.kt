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

    @Test fun notes() {
        assertEquals("Заголовок\n\n• жирный пункт\n• ссылка", plainNotes("## Заголовок\r\n\r\n\r\n- **жирный** пункт\r\n* [ссылка](https://a.b/c)"))
    }
}
