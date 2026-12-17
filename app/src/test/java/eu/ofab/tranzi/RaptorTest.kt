package eu.ofab.tranzi

import eu.ofab.tranzi.routing.Raptor
import eu.ofab.tranzi.routing.RoutingData
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class RaptorTest {

    private fun loadData(): RoutingData {
        val candidates = listOf(
            File("app/src/main/assets/routing.bin"),
            File("src/main/assets/routing.bin")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("routing.bin no encontrado (ejecuta tools/build_routing_data.py)")
        return RoutingData.load(file.readBytes())
    }

    private fun describe(data: RoutingData, journey: Raptor.Journey): String {
        fun hhmm(sec: Int) = "%02d:%02d".format((sec / 3600) % 24, (sec / 60) % 60)
        return journey.legs.joinToString(" | ") { leg ->
            when (leg.kind) {
                Raptor.LegKind.WALK ->
                    "andar ${leg.walkMeters} m ${hhmm(leg.departSec)}→${hhmm(leg.arriveSec)}"
                Raptor.LegKind.RIDE -> {
                    val route = data.routes[leg.routeIdx]
                    "${route.shortName} (${leg.headsign}) " +
                        "${data.stops[leg.fromStop].name} ${hhmm(leg.departSec)} → " +
                        "${data.stops[leg.toStop].name} ${hhmm(leg.arriveSec)}"
                }
            }
        }
    }

    @Test
    fun loadsRealDataAndRoutesBenimametToColon() {
        val runtime = Runtime.getRuntime()
        System.gc()
        val heapBefore = runtime.totalMemory() - runtime.freeMemory()
        val t0 = System.nanoTime()
        val data = loadData()
        val raptor = Raptor(data)
        val loadMs = (System.nanoTime() - t0) / 1_000_000
        System.gc()
        val heapAfter = runtime.totalMemory() - runtime.freeMemory()
        println(
            "routing.bin: ${data.stops.size} paradas, ${data.patterns.size} patrones, " +
                "${data.trips.size} viajes, generado ${data.generated}; " +
                "carga+footpaths ${loadMs} ms, heap +${(heapAfter - heapBefore) / 1024} KiB"
        )
        assertTrue(data.stops.size > 1200)
        assertTrue(data.trips.size > 20000)

        val benimametBus = data.stops.indexOfFirst {
            it.mode == RoutingData.MODE_BUS && it.gtfsId == "384"
        }
        val colonMetro = data.stops.indexOfFirst {
            it.mode == RoutingData.MODE_METRO && it.name == "Colón"
        }
        assertTrue(benimametBus >= 0 && colonMetro >= 0)

        val wednesday = LocalDate.of(2026, 12, 16).toEpochDay()
        val t1 = System.nanoTime()
        val journey = raptor.route(
            Raptor.Place.AtStop(benimametBus),
            Raptor.Place.AtStop(colonMetro),
            wednesday,
            departAfterSec = 9 * 3600
        )
        val queryMs = (System.nanoTime() - t1) / 1_000_000.0
        println("Benimàmet(384) → Colón mié 09:00 en ${queryMs} ms: " +
            journey?.let { describe(data, it) })
        assertNotNull(journey)
        assertTrue(journey!!.durationSec < 90 * 60)
        assertTrue(journey.legs.any { it.kind == Raptor.LegKind.RIDE })
    }

    @Test
    fun pointToPointWithWalkAccess() {
        val data = loadData()
        val raptor = Raptor(data)
        val wednesday = LocalDate.of(2026, 12, 16).toEpochDay()
        // Benimàmet → Ciutat de les Arts i les Ciències aprox.
        val journey = raptor.route(
            Raptor.Place.AtPoint(39.5000, -0.4215, "Benimàmet"),
            Raptor.Place.AtPoint(39.4545, -0.3507, "CAC"),
            wednesday,
            departAfterSec = 10 * 3600
        )
        println("Punto→punto Benimàmet → CAC: " + journey?.let { describe(data, it) })
        assertNotNull(journey)
        assertTrue(journey!!.durationSec < 2 * 3600)
    }

    @Test
    fun boardsAtNearestStationNotPreviousOneForSameTrain() {
        // Regresión 2026-12-16: desde junto a Benimàmet (165 m) la app
        // mandaba andar 480 m a Les Carolines-Fira para coger el L2 de las
        // 18:46, el mismo tren que pasa por Benimàmet a las 18:47. Misma
        // llegada andando el triple: debe ganar Benimàmet.
        val data = loadData()
        val raptor = Raptor(data)
        val wednesday = LocalDate.of(2026, 12, 16).toEpochDay()
        val origin = Raptor.Place.AtPoint(39.5000, -0.4215, "Benimàmet")
        val port = Raptor.Place.AtPoint(39.4608, -0.3438, "Puerto")
        for (departAfter in listOf(18 * 3600 + 37 * 60, 18 * 3600 + 47 * 60)) {
            val alternatives = raptor.routes(origin, port, wednesday, departAfter, count = 3)
            alternatives.forEach { println("Benimàmet→Puerto: " + describe(data, it)) }
            assertTrue(alternatives.isNotEmpty())
            for (journey in alternatives) {
                val firstRide = journey.legs.first { it.kind == Raptor.LegKind.RIDE }
                assertTrue(
                    "sube en ${data.stops[firstRide.fromStop].name}, no en Benimàmet",
                    data.stops[firstRide.fromStop].name != "Les Carolines - Fira"
                )
            }
            val first = alternatives.first()
            val firstWalk = first.legs.first { it.kind == Raptor.LegKind.WALK }
            assertTrue(
                "primer paseo de ${firstWalk.walkMeters} m",
                firstWalk.walkMeters <= 250
            )
        }
    }

    @Test
    fun alternativesAndNightService() {
        val data = loadData()
        val raptor = Raptor(data)
        val benimametBus = data.stops.indexOfFirst {
            it.mode == RoutingData.MODE_BUS && it.gtfsId == "384"
        }
        val colonMetro = data.stops.indexOfFirst {
            it.mode == RoutingData.MODE_METRO && it.name == "Colón"
        }
        val friday = LocalDate.of(2026, 12, 18).toEpochDay()
        val alternatives = raptor.routes(
            Raptor.Place.AtStop(benimametBus),
            Raptor.Place.AtStop(colonMetro),
            friday,
            departAfterSec = 18 * 3600,
            count = 3
        )
        alternatives.forEach { println("Alt: " + describe(data, it)) }
        assertTrue(alternatives.isNotEmpty())

        // Madrugada del sábado: debe encontrar servicio nocturno o el primero
        // de la mañana sin romperse.
        val saturday = LocalDate.of(2026, 12, 19).toEpochDay()
        val night = raptor.route(
            Raptor.Place.AtStop(colonMetro),
            Raptor.Place.AtStop(benimametBus),
            saturday,
            departAfterSec = 30 * 60
        )
        println("Colón → Benimàmet sáb 00:30: " + night?.let { describe(data, it) })
    }

    @Test
    fun sundayAndHolidayServices() {
        val data = loadData()
        val raptor = Raptor(data)
        val benimametBus = data.stops.indexOfFirst {
            it.mode == RoutingData.MODE_BUS && it.gtfsId == "384"
        }
        val colonMetro = data.stops.indexOfFirst {
            it.mode == RoutingData.MODE_METRO && it.name == "Colón"
        }
        for (date in listOf(
            LocalDate.of(2026, 12, 20), // domingo
            LocalDate.of(2026, 12, 25)  // Navidad
        )) {
            val journey = raptor.route(
                Raptor.Place.AtStop(benimametBus),
                Raptor.Place.AtStop(colonMetro),
                date.toEpochDay(),
                departAfterSec = 11 * 3600
            )
            println("$date 11:00: " + journey?.let { describe(data, it) })
            assertNotNull("$date sin ruta", journey)
        }
    }
}
