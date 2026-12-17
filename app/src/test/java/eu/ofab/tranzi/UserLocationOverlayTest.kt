package eu.ofab.tranzi

import eu.ofab.tranzi.ui.normalizeDegrees
import eu.ofab.tranzi.ui.smoothAzimuth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UserLocationOverlayTest {

    @Test
    fun normalizeDegreesWraps() {
        assertEquals(10f, normalizeDegrees(370f), 0.001f)
        assertEquals(350f, normalizeDegrees(-10f), 0.001f)
        assertEquals(0f, normalizeDegrees(360f), 0.001f)
    }

    @Test
    fun smoothAzimuthCrossesNorthTheShortWay() {
        // De 350° a 10° el suavizado pasa por 0°, no por 180°.
        val smoothed = smoothAzimuth(350f, 10f, alpha = 0.5f)
        assertTrue("esperado cerca de 0°, fue $smoothed", smoothed < 5f || smoothed > 355f)
        // Sin rumbo previo se adopta el nuevo.
        assertEquals(90f, smoothAzimuth(null, 90f), 0.001f)
        // Rumbo estable apenas se mueve.
        assertEquals(180f, smoothAzimuth(180f, 180f), 0.001f)
    }
}
