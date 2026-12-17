package eu.ofab.tranzi.routing

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Datos de rutas locales (formato TRNZ v1) generados por
 * tools/build_routing_data.py desde los GTFS oficiales de EMT València y
 * Metrovalencia: paradas, rutas, patrones (ruta + secuencia de paradas),
 * viajes deduplicados con horarios y servicios como bitsets de fechas.
 *
 * Sin dependencias de Android: se puede cargar y probar en JVM pura.
 */
class RoutingData private constructor(
    /** Primer día de la ventana de servicios, como epochDay. */
    val dateStartEpochDay: Long,
    val numDays: Int,
    /** Fecha de generación del binario (yyyy-MM-dd). */
    val generated: String,
    val stops: List<RStop>,
    val routes: List<RRoute>,
    /** Bitset de fechas activas por servicio, sobre [dateStartEpochDay, +numDays). */
    val serviceDays: Array<ByteArray>,
    val patterns: List<RPattern>,
    val trips: List<RTrip>
) {
    /** Índices de patrones que pasan por cada parada. */
    val patternsByStop: Array<IntArray>

    /** Índices de viajes por patrón, ordenados por primera salida. */
    val tripsByPattern: Array<IntArray>

    init {
        val byStop = Array(stops.size) { mutableListOf<Int>() }
        patterns.forEachIndexed { pidx, pattern ->
            for (s in pattern.stops) byStop[s].add(pidx)
        }
        patternsByStop = Array(stops.size) { byStop[it].toIntArray() }

        val byPattern = Array(patterns.size) { mutableListOf<Int>() }
        trips.forEachIndexed { tidx, trip -> byPattern[trip.patternIdx].add(tidx) }
        tripsByPattern = Array(patterns.size) { p ->
            byPattern[p].sortedBy { trips[it].times[0] }.toIntArray()
        }
    }

    fun serviceActive(serviceIdx: Int, epochDay: Long): Boolean {
        val day = (epochDay - dateStartEpochDay).toInt()
        if (day < 0 || day >= numDays) return false
        val bits = serviceDays[serviceIdx]
        return (bits[day / 8].toInt() shr (day % 8)) and 1 == 1
    }

    /**
     * Día equivalente dentro de la ventana del feed: si la fecha pedida cae
     * fuera (datos caducados), se desplaza por semanas hasta entrar, para
     * seguir ofreciendo el patrón de ese día de la semana.
     */
    fun clampToWindow(epochDay: Long): Long {
        var day = epochDay
        val end = dateStartEpochDay + numDays - 1
        while (day < dateStartEpochDay) day += 7
        while (day > end) day -= 7
        return day
    }

    fun isDateInWindow(epochDay: Long): Boolean =
        epochDay in dateStartEpochDay until dateStartEpochDay + numDays

    companion object {
        const val MODE_BUS = 0
        const val MODE_METRO = 1

        fun load(input: InputStream): RoutingData = load(input.readBytes())

        fun load(bytes: ByteArray): RoutingData {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4).also { buf.get(it) }
            require(String(magic, Charsets.US_ASCII) == "TRNZ") { "routing.bin no válido" }
            val version = buf.get().toInt()
            require(version == 1) { "Versión de routing.bin no soportada: $version" }
            val dateStart = buf.int.toLong()
            val numDays = buf.short.toInt() and 0xFFFF
            val generated = readString(buf)

            val stops = List(buf.short.toInt() and 0xFFFF) {
                val mode = buf.get().toInt()
                val lat = buf.int / 1e6
                val lng = buf.int / 1e6
                val gtfsId = readString(buf)
                val name = readString(buf)
                RStop(mode, lat, lng, gtfsId, name)
            }
            val routes = List(buf.short.toInt() and 0xFFFF) {
                val mode = buf.get().toInt()
                val color = buf.int
                val shortName = readString(buf)
                val longName = readString(buf)
                RRoute(mode, color, shortName, longName)
            }
            val bitsetLen = (numDays + 7) / 8
            val serviceDays = Array(buf.short.toInt() and 0xFFFF) {
                ByteArray(bitsetLen).also { buf.get(it) }
            }
            val patterns = List(buf.short.toInt() and 0xFFFF) {
                val routeIdx = buf.short.toInt() and 0xFFFF
                val headsign = readString(buf)
                val count = buf.short.toInt() and 0xFFFF
                val seq = IntArray(count) { buf.short.toInt() and 0xFFFF }
                RPattern(routeIdx, headsign, seq)
            }
            val trips = List(buf.int) {
                val patternIdx = buf.short.toInt() and 0xFFFF
                val serviceCount = buf.get().toInt() and 0xFF
                val services = IntArray(serviceCount) { buf.short.toInt() and 0xFFFF }
                val stopCount = patterns[patternIdx].stops.size
                val times = IntArray(stopCount)
                var t = readVarint(buf)
                times[0] = t
                for (i in 1 until stopCount) {
                    t += readVarint(buf)
                    times[i] = t
                }
                RTrip(patternIdx, services, times)
            }
            return RoutingData(
                dateStart, numDays, generated, stops, routes, serviceDays, patterns, trips
            )
        }

        private fun readString(buf: ByteBuffer): String {
            val len = buf.get().toInt() and 0xFF
            val bytes = ByteArray(len)
            buf.get(bytes)
            return String(bytes, Charsets.UTF_8)
        }

        private fun readVarint(buf: ByteBuffer): Int {
            var result = 0
            var shift = 0
            while (true) {
                val b = buf.get().toInt() and 0xFF
                result = result or ((b and 0x7F) shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
        }
    }
}

data class RStop(
    val mode: Int,
    val lat: Double,
    val lng: Double,
    val gtfsId: String,
    val name: String
) {
    val type: String get() = if (mode == RoutingData.MODE_BUS) "bus" else "metro"
    val typeLabel: String get() = if (mode == RoutingData.MODE_BUS) "EMT Bus" else "Metrovalencia"
}

data class RRoute(
    val mode: Int,
    /** Color RGB de la ruta según GTFS, o -1 si no viene. */
    val colorRgb: Int,
    val shortName: String,
    val longName: String
)

class RPattern(
    val routeIdx: Int,
    val headsign: String,
    val stops: IntArray
)

class RTrip(
    val patternIdx: Int,
    val services: IntArray,
    /** Segundos desde medianoche del día de servicio (puede pasar de 86400). */
    val times: IntArray
)
