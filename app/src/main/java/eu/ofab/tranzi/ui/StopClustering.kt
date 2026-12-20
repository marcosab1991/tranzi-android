package eu.ofab.tranzi.ui

import eu.ofab.tranzi.data.Stop

/**
 * Agrupamento de paragens sobrepostas/muito próximas, como a PWA
 * (clusterStops() em js/app.js): em vez de marcadores individuais
 * sobrepostos, um único marcador circular dividido pelas cores dos
 * operadores presentes (ex.: EMT + MetroBus = vermelho e amarelo).
 *
 * Regras replicadas da PWA:
 * - Raio muito pequeno: distSq < 0.00000004 graus² (~20 m).
 * - Não mistura rede ferroviária (metro/tram) com rede rodoviária
 *   (bus/metrobus/tmb_bus).
 * - A posição do grupo é a da primeira paragem.
 * - Cores por operador iguais às da PWA; metro entra como branco
 *   (o seu ícone é branco com borde vermelho).
 */
data class StopCluster(val members: List<Stop>) {
    val lat: Double get() = members.first().lat
    val lng: Double get() = members.first().lng

    /** Tipos distintos, na ordem em que aparecem. */
    val types: List<String> get() = members.map { it.type }.distinct()

    /** Cores distintas dos operadores, na ordem em que aparecem. */
    val colors: List<Int> get() = types.map { operatorColorArgb(it) }.distinct()

    val isSingle: Boolean get() = members.size == 1
}

private const val CLUSTER_THRESHOLD_SQ = 0.00000004

private fun isRail(type: String): Boolean =
    type == "metro" || type == "tmb_metro" || type == "tram" || type == "tram_alicante"

/** Cor do operador no círculo misto, igual à PWA (getColor). */
fun operatorColorArgb(type: String): Int = when (type) {
    "bus" -> 0xFFEF4444.toInt()
    "tmb_bus" -> 0xFFE2001A.toInt()
    // Metro: branco, como o ícone da PWA (borde vermelho à parte).
    "metro", "tmb_metro" -> 0xFFFFFFFF.toInt()
    "tram", "tram_alicante" -> 0xFFF97316.toInt()
    "metrobus" -> 0xFFFFB81C.toInt()
    else -> 0xFF3B82F6.toInt()
}

fun clusterStops(stops: List<Stop>): List<StopCluster> {
    val clusters = mutableListOf<StopCluster>()
    val used = BooleanArray(stops.size)
    for (i in stops.indices) {
        if (used[i]) continue
        val seed = stops[i]
        if (seed.lat == 0.0 && seed.lng == 0.0) {
            used[i] = true
            continue
        }
        used[i] = true
        val members = mutableListOf(seed)
        for (j in i + 1 until stops.size) {
            if (used[j]) continue
            val other = stops[j]
            if (other.lat == 0.0 && other.lng == 0.0) continue
            // Não agrupar rede rodoviária com rede ferroviária (PWA).
            if (isRail(seed.type) != isRail(other.type)) continue
            val dLat = seed.lat - other.lat
            val dLng = seed.lng - other.lng
            if (dLat * dLat + dLng * dLng < CLUSTER_THRESHOLD_SQ) {
                members.add(other)
                used[j] = true
            }
        }
        clusters.add(StopCluster(members))
    }
    return clusters
}

/** Chegada etiquetada com a paragem/operador de origem, num grupo misto. */
data class StopArrival(val stop: Stop, val arrival: eu.ofab.tranzi.data.Arrival)

/**
 * Agrega as chegadas de todas as paragens de um grupo misto, ordenadas
 * por ETA. Cada paragem é consultada ao seu operador; aqui só se junta
 * e ordena, mantendo a origem de cada chegada.
 */
fun aggregateArrivals(
    results: List<Pair<Stop, List<eu.ofab.tranzi.data.Arrival>>>
): List<StopArrival> = results
    .flatMap { (stop, arrivals) -> arrivals.map { StopArrival(stop, it) } }
    .sortedBy { it.arrival.etaMinutes }
