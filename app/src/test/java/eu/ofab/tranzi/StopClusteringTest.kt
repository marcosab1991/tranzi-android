package eu.ofab.tranzi

import eu.ofab.tranzi.data.Arrival
import eu.ofab.tranzi.data.Stop
import eu.ofab.tranzi.ui.aggregateArrivals
import eu.ofab.tranzi.ui.clusterStops
import eu.ofab.tranzi.ui.operatorColorArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StopClusteringTest {

    private fun stop(id: String, type: String, lat: Double, lng: Double) =
        Stop(id, type, "Parada $id", lat, lng, emptyList())

    @Test
    fun `EMT e MetroBus sobrepostas agrupam com vermelho e amarelo`() {
        // ~8 m de distância: dentro do raio de ~20 m da PWA.
        val clusters = clusterStops(
            listOf(
                stop("1", "bus", 39.4699, -0.3763),
                stop("2", "metrobus", 39.46997, -0.3763)
            )
        )
        assertEquals(1, clusters.size)
        assertEquals(2, clusters[0].members.size)
        assertEquals(
            listOf(0xFFEF4444.toInt(), 0xFFFFB81C.toInt()),
            clusters[0].colors
        )
    }

    @Test
    fun `paragens afastadas nao agrupam`() {
        // ~110 m: fora do raio.
        val clusters = clusterStops(
            listOf(
                stop("1", "bus", 39.4699, -0.3763),
                stop("2", "metrobus", 39.4709, -0.3763)
            )
        )
        assertEquals(2, clusters.size)
        assertTrue(clusters.all { it.isSingle })
    }

    @Test
    fun `metro nao mistura com bus mas mistura com tram`() {
        val clusters = clusterStops(
            listOf(
                stop("1", "bus", 39.4699, -0.3763),
                stop("2", "metro", 39.46995, -0.3763),
                stop("3", "tram_alicante", 39.46996, -0.3763)
            )
        )
        assertEquals(2, clusters.size)
        val rail = clusters.first { it.members.size == 2 }
        assertEquals(listOf("metro", "tram_alicante"), rail.types)
        // Metro entra como branco, tram laranja (cores da PWA).
        assertEquals(
            listOf(0xFFFFFFFF.toInt(), 0xFFF97316.toInt()),
            rail.colors
        )
    }

    @Test
    fun `tres operadores dao tres cores`() {
        val clusters = clusterStops(
            listOf(
                stop("1", "bus", 39.4699, -0.3763),
                stop("2", "metrobus", 39.46995, -0.3763),
                stop("3", "tmb_bus", 39.46996, -0.3763)
            )
        )
        assertEquals(1, clusters.size)
        assertEquals(3, clusters[0].colors.size)
    }

    @Test
    fun `mesmo operador agrupado fica com uma so cor`() {
        val clusters = clusterStops(
            listOf(
                stop("1", "bus", 39.4699, -0.3763),
                stop("2", "bus", 39.46995, -0.3763)
            )
        )
        assertEquals(1, clusters.size)
        assertEquals(listOf(operatorColorArgb("bus")), clusters[0].colors)
    }

    @Test
    fun `coordenadas zero sao ignoradas`() {
        val clusters = clusterStops(
            listOf(
                stop("1", "bus", 0.0, 0.0),
                stop("2", "bus", 39.4699, -0.3763)
            )
        )
        assertEquals(1, clusters.size)
        assertEquals("2", clusters[0].members.first().id)
    }

    @Test
    fun `chegadas do grupo agregam todas as paragens ordenadas por ETA`() {
        val emt = stop("1", "bus", 39.4699, -0.3763)
        val metrobus = stop("2", "metrobus", 39.46997, -0.3763)
        val aggregated = aggregateArrivals(
            listOf(
                emt to listOf(
                    Arrival("19", "La Malva-rosa", "12 min", true, 720),
                    Arrival("40", "Universitats", "3 min", true, 180)
                ),
                metrobus to listOf(
                    Arrival("L1", "Massamagrell", "7 min", false, 420)
                )
            )
        )
        // Todas as chegadas das duas paragens, ordenadas, com origem.
        assertEquals(listOf("40", "L1", "19"), aggregated.map { it.arrival.line })
        assertEquals(
            listOf("bus", "metrobus", "bus"),
            aggregated.map { it.stop.type }
        )
    }
}
