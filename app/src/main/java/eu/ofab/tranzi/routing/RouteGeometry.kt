package eu.ofab.tranzi.routing

/**
 * Geometría de un tramo para dibujarlo en el mapa.
 *
 * La fuente buena es /api/line_geometry de Tranzi (LineString GeoJSON de la
 * línea completa, en cualquier sentido): se recorta entre el punto más
 * cercano a la parada de subida y el más cercano a la de bajada. Si no hay
 * red o la API no responde, se cae a la secuencia de paradas del patrón
 * GTFS entre subida y bajada (rectas entre paradas, pero sin conexión).
 */
object RouteGeometry {

    data class LatLng(val lat: Double, val lng: Double)

    /** Recorta la polilínea completa de la línea entre [from] y [to]. */
    fun clipLine(coords: List<LatLng>, from: LatLng, to: LatLng): List<LatLng> {
        if (coords.size < 2) return listOf(from, to)
        val iFrom = nearestIndex(coords, from)
        val iTo = nearestIndex(coords, to)
        if (iFrom == iTo) return listOf(from, to)
        val segment = if (iFrom < iTo) {
            coords.subList(iFrom, iTo + 1)
        } else {
            coords.subList(iTo, iFrom + 1).reversed()
        }
        // Anclar los extremos a las paradas exactas.
        return listOf(from) + segment + listOf(to)
    }

    fun nearestIndex(coords: List<LatLng>, point: LatLng): Int {
        var best = 0
        var bestDist = Double.MAX_VALUE
        coords.forEachIndexed { index, c ->
            val d = Raptor.haversineMeters(point.lat, point.lng, c.lat, c.lng)
            if (d < bestDist) {
                bestDist = d
                best = index
            }
        }
        return best
    }

    /**
     * Geometría sin red: paradas del patrón entre subida y bajada
     * (inclusive), en el sentido del viaje.
     */
    fun patternSegment(data: RoutingData, leg: Raptor.Leg): List<LatLng> {
        if (leg.patternIdx < 0 || leg.fromStop < 0 || leg.toStop < 0) {
            return listOfNotNull(
                leg.fromStop.takeIf { it >= 0 }?.let { stopLatLng(data, it) },
                leg.toStop.takeIf { it >= 0 }?.let { stopLatLng(data, it) }
            )
        }
        val stops = data.patterns[leg.patternIdx].stops
        val iFrom = stops.indexOf(leg.fromStop)
        val iTo = stops.indexOf(leg.toStop)
        if (iFrom < 0 || iTo < 0 || iFrom == iTo) {
            return listOf(stopLatLng(data, leg.fromStop), stopLatLng(data, leg.toStop))
        }
        val range = if (iFrom < iTo) iFrom..iTo else iFrom downTo iTo
        return range.map { stopLatLng(data, stops[it]) }
    }

    fun stopLatLng(data: RoutingData, stopIdx: Int): LatLng {
        val stop = data.stops[stopIdx]
        return LatLng(stop.lat, stop.lng)
    }
}
