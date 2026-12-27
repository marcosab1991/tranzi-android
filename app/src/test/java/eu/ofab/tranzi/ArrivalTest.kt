package eu.ofab.tranzi

import eu.ofab.tranzi.data.Arrival
import eu.ofab.tranzi.data.FavoritesStore
import eu.ofab.tranzi.data.Stop
import eu.ofab.tranzi.data.TranziApi
import eu.ofab.tranzi.widget.WidgetCache
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class ArrivalTest {

    @Test
    fun etaMinutesParsesFormats() {
        assertEquals(0, Arrival("L3", "Aeroport", "Próximo", true, null).etaMinutes)
        assertEquals(3, Arrival("12", "Benimaclet", "3 min", false, null).etaMinutes)
        assertEquals(2, Arrival("L9", "Alboraia", "2 min", true, 155).etaMinutes)
        assertEquals(
            Int.MAX_VALUE,
            Arrival("12", "Benimaclet", "?", false, null).etaMinutes
        )
    }

    @Test
    fun arrivalsSortByEta() {
        val arrivals = listOf(
            Arrival("L3", "Aeroport", "12 min", true, 766),
            Arrival("L9", "Riba-roja", "2 min", true, 155),
            Arrival("L5", "Marítim", "Próximo", true, 35)
        ).sortedBy { it.etaMinutes }
        assertEquals(listOf("L5", "L9", "L3"), arrivals.map { it.line })
    }

    @Test
    fun widgetToggleMultiStop() {
        fun stop(id: String) = Stop(id, "bus", "Parada $id", 0.0, 0.0, listOf("62"))
        var list = emptyList<Stop>()
        // Añade varias paradas al widget.
        for (id in listOf("384", "397", "100")) {
            val (next, inside) = FavoritesStore.toggleInList(list, stop(id), 4)
            assertEquals(true, inside)
            list = next
        }
        assertEquals(3, list.size)
        // Quitar una del medio.
        val (afterRemove, insideAfterRemove) =
            FavoritesStore.toggleInList(list, stop("397"), 4)
        assertEquals(false, insideAfterRemove)
        assertEquals(listOf("384", "100"), afterRemove.map { it.id })
        // No supera el máximo.
        var full = afterRemove
        for (id in listOf("200", "300")) {
            full = FavoritesStore.toggleInList(full, stop(id), 4).first
        }
        assertEquals(4, full.size)
        val (stillFull, added) = FavoritesStore.toggleInList(full, stop("400"), 4)
        assertEquals(false, added)
        assertEquals(4, stillFull.size)
    }

    @Test
    fun widgetStopsReconciledWithFavorites() {
        // Caso v1.6: el widget mostraba Pintor Garnelo (396) ya no
        // favorita y Favoritos contaba 2/4.
        fun stop(id: String, type: String = "bus") =
            Stop(id, type, "Parada $id", 0.0, 0.0, emptyList())
        val favorites = listOf(stop("metro-57", "metro"), stop("397"))
        val widget = listOf(stop("397"), stop("metro-57", "metro"), stop("396"), stop("397"))
        val reconciled = FavoritesStore.reconcileWidgetStops(widget, favorites, 4)
        assertEquals(listOf("397", "metro-57"), reconciled.map { it.id })
        assertEquals(
            emptyList<Stop>(),
            FavoritesStore.reconcileWidgetStops(widget, emptyList(), 4)
        )
        // v1.9: tipo guardado con alias («metrovalencia») casa con la
        // favorita «metro» y no se pierde la selección.
        val aliased = listOf(stop("metro-57", "metrovalencia"), stop(" 397 "))
        assertEquals(
            listOf("metro-57", "397"),
            FavoritesStore.reconcileWidgetStops(aliased, favorites, 4).map { it.id }
        )
    }

    @Test
    fun widgetCacheArrivalsAgeOut() {
        // Caché de la 01:19 pintada a las 18:58: las ETAs ya pasaron.
        val t0 = 1_000_000_000L
        val entry = WidgetCache.Entry(
            arrivals = listOf(
                Arrival("62", "Est.del Nord", "3 min", true, 180),
                Arrival("62", "Est.del Nord", "27 min", true, 1620)
            ),
            updatedAt = t0, error = false
        )
        assertTrue(WidgetCache.isStale(entry, t0 + 17 * 3600_000L))
        assertEquals(
            emptyList<Arrival>(),
            WidgetCache.freshArrivals(entry, t0 + 17 * 3600_000L)
        )
        // A los 2 minutos: la de 3 queda en 1, la de 27 en 25.
        val fresh = WidgetCache.freshArrivals(entry, t0 + 120_000L)
        assertEquals(listOf("1 min", "25 min"), fresh.map { it.eta })
    }

    @Test
    fun refreshBackoffOnError() {
        // 30 s en éxito; en error sube a 60/120 s y se queda ahí.
        assertEquals(30_000L, TranziApi.refreshDelayMs(0))
        assertEquals(60_000L, TranziApi.refreshDelayMs(1))
        assertEquals(120_000L, TranziApi.refreshDelayMs(2))
        assertEquals(120_000L, TranziApi.refreshDelayMs(9))
    }

    @Test
    fun parseBusEtaXmlGeoportal() {
        // Formato del geoportal EMT que usa la PWA (parada 384, línea 62).
        val xml = """<estimacion><bus><linea>62</linea><destino>Benimàmet</destino><minutos>44</minutos></bus>""" +
            """<bus><linea>62</linea><destino><![CDATA[Benimàmet]]></destino><minutos>Pròxim</minutos></bus></estimacion>"""
        val arrivals = TranziApi.parseBusEtaXml(xml)
        assertEquals(2, arrivals.size)
        assertEquals("Pròxim", arrivals[0].eta)
        assertEquals(0, arrivals[0].etaMinutes)
        assertEquals("44 min", arrivals[1].eta)
        assertEquals("Benimàmet", arrivals[1].destination)
    }
}
