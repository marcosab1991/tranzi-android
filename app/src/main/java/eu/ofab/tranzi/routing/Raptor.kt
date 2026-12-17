package eu.ofab.tranzi.routing

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Planificador de rutas local con RAPTOR (Round-Based Public Transit
 * Routing) sobre los horarios GTFS empaquetados en routing.bin.
 *
 * Sustituye a OpenTripPlanner para la app: Valencia tiene ~1.300 paradas y
 * ~41.000 viajes deduplicados, así que el algoritmo corre en el móvil en
 * milisegundos y sin conexión. Los tramos a pie se estiman con distancia en
 * línea recta × factor de rodeo; el tiempo real se superpone en la UI sobre
 * la primera salida (no entra en el algoritmo).
 *
 * Tiempos: segundos desde medianoche del día consultado. Los viajes del día
 * de servicio anterior que cruzan medianoche se incluyen con offset -86400,
 * así una consulta a las 00:30 encuentra el bus nocturno de la víspera.
 *
 * Desempate por metros andados: junto a la hora de llegada más temprana se
 * lleva el total andado hasta cada parada. Si dos caminos llegan a la misma
 * hora (p. ej. andar hasta la estación anterior para coger el mismo tren
 * que pasa un minuto después por la estación de al lado), gana el que anda
 * menos: al escanear un patrón, si el mismo viaje se puede coger en una
 * parada posterior andando menos, la subida se mueve a esa parada.
 */
class Raptor(private val data: RoutingData) {

    /** Transbordos a pie entre paradas cercanas: destino -> segundos andando. */
    private val footpaths: Array<List<Pair<Int, Int>>>

    init {
        footpaths = buildFootpaths()
    }

    sealed interface Place {
        data class AtStop(val stopIdx: Int) : Place
        data class AtPoint(val lat: Double, val lng: Double, val label: String) : Place
    }

    enum class LegKind { WALK, RIDE }

    data class Leg(
        val kind: LegKind,
        /** Parada de inicio del tramo, o -1 si es el punto de origen. */
        val fromStop: Int,
        /** Parada de fin del tramo, o -1 si es el punto de destino. */
        val toStop: Int,
        val departSec: Int,
        val arriveSec: Int,
        val routeIdx: Int = -1,
        val headsign: String = "",
        val walkMeters: Int = 0,
        /** Patrón del tramo en vehículo (para dibujar su geometría), o -1. */
        val patternIdx: Int = -1
    )

    data class Journey(
        val legs: List<Leg>,
        val departSec: Int,
        val arriveSec: Int
    ) {
        val transfers: Int get() = (legs.count { it.kind == LegKind.RIDE } - 1).coerceAtLeast(0)
        val durationSec: Int get() = arriveSec - departSec
        val walkMeters: Int get() = legs.sumOf { it.walkMeters }
    }

    private data class Parent(
        val kind: LegKind,
        val fromStop: Int,
        val departSec: Int,
        val arriveSec: Int,
        val routeIdx: Int = -1,
        val headsign: String = "",
        val walkMeters: Int = 0,
        val patternIdx: Int = -1
    )

    /** Viaje activo un día concreto; offset -86400 si es del día anterior. */
    private class ActiveTrip(val tripIdx: Int, val offset: Int)

    private var cachedDay: Long = Long.MIN_VALUE
    private var cachedActive: Array<List<ActiveTrip>> = emptyArray()

    private fun activeTrips(epochDay: Long): Array<List<ActiveTrip>> {
        if (epochDay == cachedDay) return cachedActive
        val result = Array(data.patterns.size) { mutableListOf<ActiveTrip>() }
        for ((tidx, trip) in data.trips.withIndex()) {
            var offset: Int? = null
            for (s in trip.services) {
                if (data.serviceActive(s, epochDay)) {
                    offset = 0
                    break
                }
            }
            if (offset == null && trip.times.last() > 86400) {
                for (s in trip.services) {
                    if (data.serviceActive(s, epochDay - 1)) {
                        offset = -86400
                        break
                    }
                }
            }
            if (offset != null) result[trip.patternIdx].add(ActiveTrip(tidx, offset))
        }
        for (list in result) {
            list.sortBy { data.trips[it.tripIdx].times[0] + it.offset }
        }
        cachedDay = epochDay
        cachedActive = Array(result.size) { result[it] }
        return cachedActive
    }

    /**
     * Ruta más temprana saliendo a partir de [departAfterSec] (segundos desde
     * medianoche de [epochDay]). Null si no hay ruta con ≤ [maxTransfers]
     * transbordos.
     */
    fun route(
        origin: Place,
        destination: Place,
        epochDay: Long,
        departAfterSec: Int,
        maxTransfers: Int = 4
    ): Journey? {
        val day = data.clampToWindow(epochDay)
        val active = activeTrips(day)
        val n = data.stops.size
        val rounds = maxTransfers + 1
        val inf = Int.MAX_VALUE / 2
        val tau = Array(rounds + 1) { IntArray(n) { inf } }
        // Metros andados acumulados del camino que da tau en cada ronda:
        // criterio de desempate cuando la llegada es la misma.
        val walkTau = Array(rounds + 1) { IntArray(n) { Int.MAX_VALUE } }
        val parents = Array(rounds + 1) { arrayOfNulls<Parent>(n) }

        // Acceso desde el origen.
        val originWalks = accessStops(origin)
        for ((stopIdx, walkSec, meters) in originWalks) {
            val t = departAfterSec + walkSec
            if (t < tau[0][stopIdx] ||
                (t == tau[0][stopIdx] && meters < walkTau[0][stopIdx])
            ) {
                tau[0][stopIdx] = t
                walkTau[0][stopIdx] = meters
                parents[0][stopIdx] = Parent(
                    LegKind.WALK, -1, departAfterSec, t, walkMeters = meters
                )
            }
        }
        relaxFootpaths(
            tau[0], walkTau[0], parents[0], originWalks.map { it.first to it.third }
        )

        // Salida hacia el destino: parada -> segundos andando hasta el destino.
        val destWalks = accessStops(destination)
            .associate { it.first to (it.second to it.third) }

        var marked = BooleanArray(n) { tau[0][it] < inf }
        for (round in 1..rounds) {
            tau[round] = tau[round - 1].copyOf()
            walkTau[round] = walkTau[round - 1].copyOf()
            val patternsToScan = BooleanArray(data.patterns.size)
            for (s in 0 until n) {
                if (marked[s]) for (p in data.patternsByStop[s]) patternsToScan[p] = true
            }
            val improved = mutableListOf<Int>()
            for (pidx in patternsToScan.indices) {
                if (!patternsToScan[pidx]) continue
                scanPattern(
                    pidx, active[pidx], marked, tau[round - 1], tau[round],
                    walkTau[round - 1], walkTau[round],
                    parents[round], improved, minTransferSec = if (round >= 2) 60 else 0
                )
            }
            if (improved.isEmpty()) break
            relaxFootpaths(
                tau[round], walkTau[round], parents[round],
                improved.map { it to 0 }
            )
            marked = BooleanArray(n)
            for (s in 0 until n) {
                // También marca quien solo mejora en metros andados con la
                // misma llegada: su camino, más corto a pie, debe poder
                // propagarse al siguiente transbordo.
                if (tau[round][s] < tau[round - 1][s] ||
                    (tau[round][s] == tau[round - 1][s] &&
                        walkTau[round][s] < walkTau[round - 1][s])
                ) marked[s] = true
            }
        }

        // Mejor llegada: parada destino + tramo a pie final, o andar directo.
        // Entre llegadas casi iguales (≤ TIE_WINDOW_SEC) gana andar menos:
        // llegar un minuto antes andando 300 m más no compensa.
        var earliestArrival = inf
        for ((stopIdx, walk) in destWalks) {
            for (round in 0..rounds) {
                if (tau[round][stopIdx] < inf) {
                    earliestArrival = min(earliestArrival, tau[round][stopIdx] + walk.first)
                }
            }
        }
        var bestStop = -1
        var bestRound = -1
        var bestArrival = inf
        var bestWalkSec = 0
        var bestWalkMeters = 0
        var bestTotalWalk = Int.MAX_VALUE
        for ((stopIdx, walk) in destWalks) {
            for (round in 0..rounds) {
                if (tau[round][stopIdx] >= inf) continue
                val arrival = tau[round][stopIdx] + walk.first
                if (arrival > earliestArrival + TIE_WINDOW_SEC) continue
                val totalWalk = walkTau[round][stopIdx] + walk.second
                if (totalWalk < bestTotalWalk ||
                    (totalWalk == bestTotalWalk && arrival < bestArrival)
                ) {
                    bestArrival = arrival
                    bestStop = stopIdx
                    bestRound = round
                    bestWalkSec = walk.first
                    bestWalkMeters = walk.second
                    bestTotalWalk = totalWalk
                }
            }
        }

        val directWalk = directWalkJourney(origin, destination, departAfterSec)
        if (bestStop < 0) return directWalk
        if (directWalk != null && directWalk.arriveSec <= bestArrival) return directWalk

        // Reconstrucción hacia atrás siguiendo los padres por ronda.
        val legs = mutableListOf<Leg>()
        if (bestWalkSec > 0) {
            legs.add(
                Leg(
                    LegKind.WALK, bestStop, -1,
                    bestArrival - bestWalkSec, bestArrival,
                    walkMeters = bestWalkMeters
                )
            )
        }
        var stop = bestStop
        var round = bestRound
        while (true) {
            while (round > 0 && parents[round][stop] == null) round--
            val parent = parents[round][stop] ?: break
            legs.add(
                Leg(
                    parent.kind, parent.fromStop, stop,
                    parent.departSec, parent.arriveSec,
                    parent.routeIdx, parent.headsign, parent.walkMeters,
                    parent.patternIdx
                )
            )
            if (parent.fromStop < 0) break
            stop = parent.fromStop
            if (parent.kind == LegKind.RIDE) round--
            // Los tramos a pie dentro de una ronda encadenan en la misma ronda;
            // el bucle de arriba baja de ronda cuando no hay padre.
        }
        legs.reverse()
        val merged = mergeWalks(legs)
        if (merged.none { it.kind == LegKind.RIDE }) return directWalk
        return Journey(merged, merged.first().departSec, bestArrival)
    }

    /** Hasta [count] alternativas re-consultando tras la primera salida. */
    fun routes(
        origin: Place,
        destination: Place,
        epochDay: Long,
        departAfterSec: Int,
        count: Int = 3,
        maxTransfers: Int = 4
    ): List<Journey> {
        val result = mutableListOf<Journey>()
        var after = departAfterSec
        while (result.size < count) {
            val journey = route(origin, destination, epochDay, after, maxTransfers) ?: break
            if (result.any { it.departSec == journey.departSec && it.arriveSec == journey.arriveSec }) {
                after = journey.departSec + 60
                continue
            }
            result.add(journey)
            val firstRide = journey.legs.firstOrNull { it.kind == LegKind.RIDE } ?: break
            after = firstRide.departSec + 60
            if (after > departAfterSec + 6 * 3600) break
        }
        return result
    }

    private fun scanPattern(
        pidx: Int,
        activeTrips: List<ActiveTrip>,
        marked: BooleanArray,
        tauPrev: IntArray,
        tauCurr: IntArray,
        walkPrev: IntArray,
        walkCurr: IntArray,
        parents: Array<Parent?>,
        improved: MutableList<Int>,
        minTransferSec: Int
    ) {
        if (activeTrips.isEmpty()) return
        val pattern = data.patterns[pidx]
        var current: ActiveTrip? = null
        var boardStop = -1
        var boardSec = 0
        var boardWalk = Int.MAX_VALUE
        for ((pos, stopIdx) in pattern.stops.withIndex()) {
            val cur = current
            if (cur != null) {
                val arrival = data.trips[cur.tripIdx].times[pos] + cur.offset
                if (arrival < tauCurr[stopIdx] ||
                    (arrival == tauCurr[stopIdx] && boardWalk < walkCurr[stopIdx])
                ) {
                    tauCurr[stopIdx] = arrival
                    walkCurr[stopIdx] = boardWalk
                    parents[stopIdx] = Parent(
                        LegKind.RIDE, boardStop, boardSec, arrival,
                        routeIdx = pattern.routeIdx, headsign = pattern.headsign,
                        patternIdx = pidx
                    )
                    improved.add(stopIdx)
                }
            }
            if (marked[stopIdx]) {
                val readyAt = tauPrev[stopIdx] + minTransferSec
                val currentDep = cur?.let { data.trips[it.tripIdx].times[pos] + it.offset }
                if (currentDep == null || readyAt <= currentDep) {
                    val next = earliestTrip(activeTrips, pos, readyAt)
                    if (next != null) {
                        val dep = data.trips[next.tripIdx].times[pos] + next.offset
                        // Subir antes solo si adelanta la llegada. Si es el
                        // mismo viaje (o sale a la misma hora) y en esta
                        // parada se ha andado menos para llegar, la subida
                        // se mueve aquí: andar hasta la estación anterior
                        // para coger el tren que pasa luego por la de al
                        // lado no aporta nada.
                        val sameRideLater = currentDep != null && dep == currentDep &&
                            walkPrev[stopIdx] < boardWalk
                        if (currentDep == null || dep < currentDep || sameRideLater) {
                            current = next
                            boardStop = stopIdx
                            boardSec = dep
                            boardWalk = walkPrev[stopIdx]
                        }
                    }
                }
            }
        }
    }

    /** Viaje activo más temprano que sale de la posición [pos] a partir de [readyAt]. */
    private fun earliestTrip(
        activeTrips: List<ActiveTrip>,
        pos: Int,
        readyAt: Int
    ): ActiveTrip? {
        var lo = 0
        var hi = activeTrips.size
        while (lo < hi) {
            val mid = (lo + hi) / 2
            val dep = data.trips[activeTrips[mid].tripIdx].times[pos] + activeTrips[mid].offset
            if (dep < readyAt) lo = mid + 1 else hi = mid
        }
        // Los viajes van ordenados por primera salida; en una parada intermedia
        // el orden puede variar unos minutos entre patrones casi idénticos.
        var best: ActiveTrip? = null
        var bestDep = Int.MAX_VALUE
        for (i in maxOf(0, lo - 4) until min(activeTrips.size, lo + 4)) {
            val dep = data.trips[activeTrips[i].tripIdx].times[pos] + activeTrips[i].offset
            if (dep >= readyAt && dep < bestDep) {
                bestDep = dep
                best = activeTrips[i]
            }
        }
        if (best == null && lo < activeTrips.size) best = activeTrips[lo]
        return best
    }

    /**
     * Relaja transbordos a pie desde las paradas mejoradas. El paseo
     * acumulado por fase se limita a [MAX_WALK_M]: sin límite, encadenar
     * saltos parada→parada permitiría «andar» kilómetros por la ciudad.
     * Las semillas llevan los metros ya andados (acceso desde el origen).
     */
    private fun relaxFootpaths(
        tau: IntArray,
        walkTau: IntArray,
        parents: Array<Parent?>,
        seeds: List<Pair<Int, Int>>
    ) {
        // Metros andados en esta fase de paseo (para el límite MAX_WALK_M);
        // walkTau lleva el total del viaje, para desempatar llegadas.
        val walkDist = IntArray(data.stops.size) { Int.MAX_VALUE }
        val queue = ArrayDeque<Int>()
        val inQueue = BooleanArray(data.stops.size)
        for ((s, meters) in seeds) {
            if (meters < walkDist[s]) walkDist[s] = meters
            if (!inQueue[s]) {
                queue.add(s)
                inQueue[s] = true
            }
        }
        while (queue.isNotEmpty()) {
            val from = queue.removeFirst()
            inQueue[from] = false
            for ((to, walkSec) in footpaths[from]) {
                val meters = walkMetersFor(walkSec)
                val totalMeters = walkDist[from] + meters
                if (totalMeters > MAX_WALK_M) continue
                val arrival = tau[from] + walkSec
                val totalWalk = walkTau[from] + meters
                if (arrival < tau[to] ||
                    (arrival == tau[to] && totalWalk < walkTau[to])
                ) {
                    tau[to] = arrival
                    walkTau[to] = totalWalk
                    walkDist[to] = totalMeters
                    parents[to] = Parent(
                        LegKind.WALK, from, tau[from], arrival,
                        walkMeters = meters
                    )
                    if (!inQueue[to]) {
                        queue.add(to)
                        inQueue[to] = true
                    }
                }
            }
        }
    }

    /**
     * Paradas accesibles desde un lugar: (parada, segundos andando, metros).
     * Las más cercanas y, además, las estaciones de metro cercanas aunque
     * queden fuera del corte: en el centro hay decenas de paradas de bus en
     * 900 m y un corte simple dejaría fuera el metro, que suele ser la
     * mejor opción aunque esté algo más lejos.
     */
    private fun accessStops(place: Place): List<Triple<Int, Int, Int>> = when (place) {
        is Place.AtStop -> listOf(Triple(place.stopIdx, 0, 0))
        is Place.AtPoint -> {
            val near = data.stops.indices
                .map { idx ->
                    val stop = data.stops[idx]
                    idx to haversineMeters(place.lat, place.lng, stop.lat, stop.lng)
                }
                .filter { it.second <= ACCESS_RADIUS_M }
                .sortedBy { it.second }
            val chosen = LinkedHashMap<Int, Double>()
            near.take(24).forEach { chosen[it.first] = it.second }
            near.filter { data.stops[it.first].mode == RoutingData.MODE_METRO }
                .take(10)
                .forEach { chosen.putIfAbsent(it.first, it.second) }
            chosen.entries
                .sortedBy { it.value }
                .map { (idx, meters) -> Triple(idx, walkSeconds(meters), meters.toInt()) }
        }
    }

    private fun directWalkJourney(
        origin: Place,
        destination: Place,
        departAfterSec: Int
    ): Journey? {
        val o = origin as? Place.AtPoint ?: return null
        val d = destination as? Place.AtPoint ?: return null
        val meters = haversineMeters(o.lat, o.lng, d.lat, d.lng)
        if (meters > 2000) return null
        val walkSec = walkSeconds(meters)
        return Journey(
            listOf(
                Leg(
                    LegKind.WALK, -1, -1, departAfterSec, departAfterSec + walkSec,
                    walkMeters = meters.toInt()
                )
            ),
            departAfterSec, departAfterSec + walkSec
        )
    }

    private fun mergeWalks(legs: List<Leg>): List<Leg> {
        val out = mutableListOf<Leg>()
        for (leg in legs) {
            val last = out.lastOrNull()
            if (last != null && last.kind == LegKind.WALK && leg.kind == LegKind.WALK &&
                last.toStop == leg.fromStop
            ) {
                out[out.lastIndex] = last.copy(
                    toStop = leg.toStop,
                    arriveSec = leg.arriveSec,
                    walkMeters = last.walkMeters + leg.walkMeters
                )
            } else {
                out.add(leg)
            }
        }
        return out.filter { it.kind == LegKind.RIDE || it.arriveSec > it.departSec }
    }

    private fun buildFootpaths(): Array<List<Pair<Int, Int>>> {
        val cellDeg = 0.005 // ~550 m
        val grid = HashMap<Pair<Int, Int>, MutableList<Int>>()
        data.stops.forEachIndexed { idx, stop ->
            val key = (stop.lat / cellDeg).toInt() to (stop.lng / cellDeg).toInt()
            grid.getOrPut(key) { mutableListOf() }.add(idx)
        }
        return Array(data.stops.size) { idx ->
            val stop = data.stops[idx]
            val cx = (stop.lat / cellDeg).toInt()
            val cy = (stop.lng / cellDeg).toInt()
            val result = mutableListOf<Pair<Int, Int>>()
            for (dx in -1..1) for (dy in -1..1) {
                for (other in grid[cx + dx to cy + dy].orEmpty()) {
                    if (other == idx) continue
                    val o = data.stops[other]
                    val meters = haversineMeters(stop.lat, stop.lng, o.lat, o.lng)
                    if (meters <= FOOTPATH_RADIUS_M) {
                        result.add(other to walkSeconds(meters))
                    }
                }
            }
            result
        }
    }

    companion object {
        const val FOOTPATH_RADIUS_M = 450.0
        const val ACCESS_RADIUS_M = 900.0
        const val MAX_WALK_M = 700
        /** Llegadas dentro de esta ventana se desempatan por metros andados. */
        const val TIE_WINDOW_SEC = 120
        private const val WALK_SPEED_MPS = 1.2
        private const val DETOUR_FACTOR = 1.3

        fun haversineMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLng = Math.toRadians(lng2 - lng1)
            val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLng / 2) * sin(dLng / 2)
            return 2 * r * asin(sqrt(a))
        }

        fun walkSeconds(meters: Double): Int =
            (meters * DETOUR_FACTOR / WALK_SPEED_MPS).toInt().coerceAtLeast(30)

        private fun walkMetersFor(walkSec: Int): Int =
            (walkSec * WALK_SPEED_MPS / DETOUR_FACTOR).toInt()
    }
}
