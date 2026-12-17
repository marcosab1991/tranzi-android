package eu.ofab.tranzi.routing

import java.text.Normalizer

/**
 * Ajuste de una ruta GTFS con llegadas en vivo.
 *
 * La API en vivo (FGV/EMT vía Tranzi) no da el retraso por viaje, solo las
 * próximas llegadas reales en cada parada. Estimamos el retraso de un tramo
 * comparando la salida programada con la llegada en vivo más cercana a esa
 * hora para la misma línea y sentido: si el vehículo real sale más tarde
 * que el programado, la diferencia es el retraso estimado. Se aplica a ese
 * tramo y a todo lo que sigue, y se avisa si un transbordo queda justo o
 * probablemente se pierde. Sin red o sin coincidencia, la ruta queda tal
 * cual (horario GTFS).
 */
object LiveAdjust {

    /** Llegada en vivo ya filtrada por línea: destino y segundos desde ahora. */
    data class LiveArrival(val destination: String, val etaSec: Int)

    data class AdjustedLeg(
        val leg: Raptor.Leg,
        val departSec: Int,
        val arriveSec: Int,
        /** Retraso en vivo estimado aplicado a este tramo, en segundos. */
        val delaySec: Int = 0
    )

    data class AdjustedJourney(
        val journey: Raptor.Journey,
        val legs: List<AdjustedLeg>,
        val warnings: List<String>
    ) {
        val departSec: Int get() = legs.firstOrNull()?.departSec ?: journey.departSec
        val arriveSec: Int get() = legs.lastOrNull()?.arriveSec ?: journey.arriveSec
        val maxDelaySec: Int get() = legs.maxOfOrNull { it.delaySec } ?: 0
    }

    // Por debajo de esto no merece la pena mover la ruta (ruido de la ETA).
    const val MIN_DELAY_SEC = 120
    // Tope de cordura: una ETA lejana suele ser otro viaje, no un retraso.
    const val MAX_DELAY_SEC = 30 * 60
    // Margen mínimo cómodo de transbordo tras aplicar el retraso.
    const val TIGHT_TRANSFER_SEC = 120

    /**
     * Retraso estimado de una salida programada [scheduledDepartSec] según
     * las llegadas en vivo de esa línea/sentido en la parada, consultadas a
     * las [nowSec] (segundos desde medianoche, misma base que la ruta).
     * 0 si no hay evidencia de retraso.
     */
    fun estimateDelaySec(
        scheduledDepartSec: Int,
        nowSec: Int,
        arrivals: List<LiveArrival>,
        headsign: String
    ): Int {
        val matching = arrivals.filter { destinationMatches(it.destination, headsign) }
            .ifEmpty { arrivals }
        if (matching.isEmpty()) return 0
        val predicted = matching.map { nowSec + it.etaSec }.sorted()
        // La llegada real que corresponde a este viaje es la más cercana a
        // la hora programada sin quedarse muy por debajo (eso sería el
        // viaje anterior, que aún no ha pasado).
        val candidate = predicted
            .filter { it >= scheduledDepartSec - 180 }
            .minByOrNull { kotlin.math.abs(it - scheduledDepartSec) }
            ?: return 0
        val delay = candidate - scheduledDepartSec
        return if (delay in MIN_DELAY_SEC..MAX_DELAY_SEC) delay else 0
    }

    /**
     * Aplica los retrasos por tramo (índice de tramo -> segundos) a la ruta:
     * cada tramo se desplaza con el mayor retraso acumulado hasta él, y se
     * generan avisos de retraso y de transbordo justo/perdido.
     *
     * [legLabels] da una etiqueta legible por tramo en vehículo
     * (p. ej. "L3 en Colón") para los avisos.
     */
    fun adjust(
        journey: Raptor.Journey,
        delayByLegIndex: Map<Int, Int>,
        legLabels: Map<Int, String> = emptyMap()
    ): AdjustedJourney {
        val warnings = mutableListOf<String>()
        var cumulative = 0
        val legs = journey.legs.mapIndexed { index, leg ->
            val own = delayByLegIndex[index] ?: 0
            if (own > cumulative) {
                cumulative = own
                val label = legLabels[index]
                if (label != null && own >= MIN_DELAY_SEC) {
                    warnings.add(
                        "$label con ~${(own + 30) / 60} min de retraso en vivo " +
                            "(sale ${hhmm(leg.departSec + own)} en vez de ${hhmm(leg.departSec)})"
                    )
                }
            }
            AdjustedLeg(
                leg = leg,
                departSec = leg.departSec + cumulative,
                arriveSec = leg.arriveSec + cumulative,
                delaySec = cumulative
            )
        }
        // Transbordos: llegada ajustada del tramo anterior vs salida
        // programada del siguiente vehículo (sin su propio retraso, que
        // solo ayudaría). Si no da tiempo, avisar.
        for (i in 1 until legs.size) {
            val prev = legs[i - 1]
            val curr = legs[i]
            if (curr.leg.kind != Raptor.LegKind.RIDE) continue
            // El tramo a pie intermedio ya va dentro de las horas; el hueco
            // útil es entre llegar a la parada de transbordo y que salga
            // el siguiente vehículo según horario.
            val walkBefore = if (prev.leg.kind == Raptor.LegKind.WALK) prev else null
            val arriveAtStop = walkBefore?.arriveSec ?: prev.arriveSec
            val slack = curr.leg.departSec - arriveAtStop
            val label = legLabels[i] ?: "el siguiente vehículo"
            when {
                slack < 0 -> warnings.add(
                    "Transbordo en riesgo: con el retraso llegarías a las " +
                        "${hhmm(arriveAtStop)} y $label sale a las " +
                        "${hhmm(curr.leg.departSec)}; probablemente lo pierdas " +
                        "y toque esperar al siguiente."
                )
                slack < TIGHT_TRANSFER_SEC && curr.delaySec > 0 -> warnings.add(
                    "Transbordo justo: solo ${slack / 60} min de margen para $label."
                )
            }
        }
        return AdjustedJourney(journey, legs, warnings)
    }

    fun destinationMatches(destination: String, headsign: String): Boolean {
        if (destination.isBlank() || headsign.isBlank()) return false
        val d = normalize(destination)
        val h = normalize(headsign)
        return d.contains(h) || h.contains(d) ||
            d.split(' ').any { it.length > 3 && h.contains(it) }
    }

    private fun normalize(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .trim()

    private fun hhmm(sec: Int): String =
        "%02d:%02d".format((sec / 3600) % 24, (sec / 60) % 60)
}
