package eu.ofab.tranzi

import eu.ofab.tranzi.routing.RoutingManifest
import eu.ofab.tranzi.routing.RoutingUpdatePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RoutingUpdateTest {
    private val json = """
        {"version":"2026-12-17-b83cbf06","generated_at":"2026-12-17T22:43:17Z",
         "expires":"2027-01-09","sha256":"abc","size":1508044,
         "url":"https://tranzi.of-ab.eu/static/routing/routing.bin"}
    """.trimIndent()

    @Test fun parseManifest() {
        val m = RoutingManifest.parse(json)
        assertNotNull(m)
        assertEquals("2026-12-17-b83cbf06", m!!.version)
        assertEquals("2027-01-09", m.expires)
        assertEquals(1508044L, m.size)
    }

    @Test fun rejectForeignUrl() {
        assertNull(RoutingManifest.parse(json.replace("tranzi.of-ab.eu", "evil.example")))
    }

    @Test fun shouldDownloadOnlyNewUnexpired() {
        val m = RoutingManifest.parse(json)!!
        assertTrue(RoutingUpdatePolicy.shouldDownload(m, null, LocalDate.of(2026, 12, 18)))
        assertFalse(RoutingUpdatePolicy.shouldDownload(m, m.version, LocalDate.of(2026, 12, 18)))
        assertFalse(RoutingUpdatePolicy.shouldDownload(m, null, LocalDate.of(2027, 1, 10)))
    }

    @Test fun hashValidation() {
        val bytes = "tranzi".toByteArray()
        val m = RoutingManifest(
            "v", "", "2027-01-09", RoutingUpdatePolicy.sha256(bytes),
            bytes.size.toLong(), "https://tranzi.of-ab.eu/static/routing/routing.bin"
        )
        assertTrue(RoutingUpdatePolicy.isValid(bytes, m))
        assertFalse(RoutingUpdatePolicy.isValid("otro".toByteArray(), m))
    }
}
