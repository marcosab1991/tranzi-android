package eu.ofab.tranzi

import eu.ofab.tranzi.data.TranziApi
import eu.ofab.tranzi.routing.LiveAdjust
import eu.ofab.tranzi.routing.Raptor
import eu.ofab.tranzi.routing.RouteGeometry
import eu.ofab.tranzi.ui.LineColors
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveAdjustTest {

    @Test
    fun estimatesMetroDelayFromLiveArrivals() {
        // Salida programada 13:56, ahora 13:54 y el L3 real llega en 8 min
        // (14:02): retraso estimado de 6 min.
        val scheduled = 13 * 3600 + 56 * 60
        val now = 13 * 3600 + 54 * 60
        val arrivals = listOf(
            LiveAdjust.LiveArrival("Aeroport", 8 * 60),
            LiveAdjust.LiveArrival("Aeroport", 18 * 60),
            LiveAdjust.LiveArrival("Rafelbunyol", 3 * 60)
        )
        assertEquals(360, LiveAdjust.estimateDelaySec(scheduled, now, arrivals, "Aeroport"))
    }

    @Test
    fun noDelayWhenLiveMatchesSchedule() {
        val scheduled = 13 * 3600 + 56 * 60
        val now = 13 * 3600 + 54 * 60
        val arrivals = listOf(LiveAdjust.LiveArrival("Aeroport", 2 * 60))
        assertEquals(0, LiveAdjust.estimateDelaySec(scheduled, now, arrivals, "Aeroport"))
    }

    @Test
    fun adjustShiftsLegsAndWarnsAboutMissedTransfer() {
        val journey = Raptor.Journey(
            legs = listOf(
                Raptor.Leg(Raptor.LegKind.RIDE, 0, 1, 1000, 2000, routeIdx = 0, headsign = "Aeroport"),
                Raptor.Leg(Raptor.LegKind.WALK, 1, 2, 2000, 2120, walkMeters = 150),
                Raptor.Leg(Raptor.LegKind.RIDE, 2, 3, 2200, 3000, routeIdx = 1, headsign = "Benimàmet")
            ),
            departSec = 1000, arriveSec = 3000
        )
        val adjusted = LiveAdjust.adjust(
            journey,
            delayByLegIndex = mapOf(0 to 600),
            legLabels = mapOf(0 to "L3 en Colón", 2 to "62 en Felipe Valls")
        )
        assertEquals(1600, adjusted.legs[0].departSec)
        assertEquals(3600, adjusted.arriveSec)
        assertTrue(adjusted.warnings.any { it.contains("retraso") })
        assertTrue(adjusted.warnings.any { it.contains("Transbordo en riesgo") })
    }

    @Test
    fun officialLineColors() {
        // Metrovalencia FGV / PWA, no GTFS.
        assertEquals(0xFFE4BE36L, LineColors.argb("L1", "metro"))
        assertEquals(0xFFB4397FL, LineColors.argb("2", "metro"))
        assertEquals(0xFFB11D2FL, LineColors.argb("L3", "metro"))
        assertEquals(0xFF2B498BL, LineColors.argb("L4", "metro"))
        assertEquals(0xFF4E886DL, LineColors.argb("L5", "metro"))
        assertEquals(0xFF817FB3L, LineColors.argb("L6", "metro"))
        assertEquals(0xFFCE7D28L, LineColors.argb("L7", "metro"))
        assertEquals(0xFF96C4DAL, LineColors.argb("L8", "metro"))
        assertEquals(0xFFA47E52L, LineColors.argb("L9", "metro"))
        assertEquals(0xFF00A99DL, LineColors.argb("L10", "metro"))
        assertEquals(0xFFE2001AL, LineColors.argb("62", "bus"))
    }

    @Test
    fun clipLineBetweenStopsEitherDirection() {
        val coords = (0..10).map { RouteGeometry.LatLng(39.47 + it * 0.001, -0.37) }
        val from = RouteGeometry.LatLng(39.472, -0.37)
        val to = RouteGeometry.LatLng(39.478, -0.37)
        val forward = RouteGeometry.clipLine(coords, from, to)
        assertEquals(from, forward.first())
        assertEquals(to, forward.last())
        assertTrue(forward.size in 7..9)
        val backward = RouteGeometry.clipLine(coords.reversed(), from, to)
        assertEquals(from, backward.first())
        assertEquals(to, backward.last())
    }

    @Test
    fun parsesNominatimPlacesAndCoordinates() {
        val arr = JSONArray(
            """[{"name":"Carrer de Colom","display_name":"Carrer de Colom, València","lat":"39.4702","lon":"-0.3708"}]"""
        )
        val places = TranziApi.parsePlaces(arr)
        assertEquals(1, places.size)
        assertEquals(39.4702, places[0].lat, 0.0001)
        val coords = TranziApi.parseCoordinates("39.4699, -0.3763")
        assertNotNull(coords)
        assertEquals(-0.3763, coords!!.lng, 0.0001)
    }
}
