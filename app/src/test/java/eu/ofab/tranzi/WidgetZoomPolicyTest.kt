package eu.ofab.tranzi

import eu.ofab.tranzi.ui.CLOSE_ZOOM
import eu.ofab.tranzi.ui.zoomNeedsRetry
import eu.ofab.tranzi.widget.WidgetSendPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.16: política de envío del widget y zoom cercano. */
class WidgetZoomPolicyTest {

    @Test
    fun widgetForceAlwaysSends() {
        // Toque ↻: siempre, aunque el contenido no cambie.
        assertTrue(WidgetSendPolicy.shouldSend(true, 7, 7, 1_000L, 1_000L))
    }

    @Test
    fun widgetSameContentNeverResends() {
        // La tormenta de v1.10-v1.15: mismo contenido desde 5 vías.
        assertFalse(
            WidgetSendPolicy.shouldSend(false, 7, 7, 10_000_000L, 0L)
        )
    }

    @Test
    fun widgetBurstIsThrottled() {
        val now = 1_000_000L
        assertFalse(
            WidgetSendPolicy.shouldSend(false, 8, 7, now, now - 10_000L)
        )
        assertTrue(
            WidgetSendPolicy.shouldSend(
                false, 8, 7, now, now - WidgetSendPolicy.MIN_INTERVAL_MS
            )
        )
    }

    @Test
    fun widgetPostNetworkRenderMustBypassThrottle() {
        // Bug v1.17 (señalado por Gemini): requestUpdate/onEnabled
        // pintaban la caché (lastSentAt=ahora) y el render con los
        // datos recién descargados, 1-3 s después y con force=false,
        // caía en el throttle de 45 s y se descartaba en silencio.
        // Por eso refreshLocked renderiza con force=true tras la red.
        val now = 1_000_000L
        assertFalse(
            WidgetSendPolicy.shouldSend(false, 9, 7, now + 2_000L, now)
        )
        assertTrue(
            WidgetSendPolicy.shouldSend(true, 9, 7, now + 2_000L, now)
        )
    }

    @Test
    fun widgetFirstSendAllowed() {
        assertTrue(WidgetSendPolicy.shouldSend(false, 8, 0, 1_000L, 0L))
    }

    @Test
    fun closeZoomIsStreetLevel() {
        // z17 abarcaba ~430 m en un móvil típico (barrio); z18 ~215 m.
        assertEquals(19.0, CLOSE_ZOOM, 0.0)
    }

    @Test
    fun zoomRetryOnlyWhenFarFromTarget() {
        assertTrue(zoomNeedsRetry(15.0, CLOSE_ZOOM))
        assertTrue(zoomNeedsRetry(17.0, CLOSE_ZOOM))
        assertTrue(zoomNeedsRetry(18.0, CLOSE_ZOOM))
        assertFalse(zoomNeedsRetry(19.0, CLOSE_ZOOM))
        assertFalse(zoomNeedsRetry(18.95, CLOSE_ZOOM))
    }
}
