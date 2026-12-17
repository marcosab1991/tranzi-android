package eu.ofab.tranzi

import eu.ofab.tranzi.data.TranziApi
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchZoneTest {

    @Test
    fun nearestZoneByLocation() {
        // Centro de cada ciudad cubierta.
        assertEquals("Valencia", TranziApi.nearestZone(39.4699, -0.3763).name)
        assertEquals("Alicante", TranziApi.nearestZone(38.3452, -0.4815).name)
        assertEquals("Barcelona", TranziApi.nearestZone(41.3874, 2.1686).name)
        // Benidorm (TRAM d'Alacant) y L'Hospitalet (TMB) caen en su zona.
        assertEquals("Alicante", TranziApi.nearestZone(38.5411, -0.1225).name)
        assertEquals("Barcelona", TranziApi.nearestZone(41.3596, 2.1000).name)
        // Sagunto, al norte de Valencia, sigue siendo zona Valencia.
        assertEquals("Valencia", TranziApi.nearestZone(39.6797, -0.2786).name)
    }
}
