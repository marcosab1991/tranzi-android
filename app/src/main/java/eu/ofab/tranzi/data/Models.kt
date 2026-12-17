package eu.ofab.tranzi.data

import org.json.JSONArray
import org.json.JSONObject

/** Una parada/estación tal como la devuelve la API de Tranzi. */
data class Stop(
    val id: String,
    val type: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val lines: List<String>
) {
    /** Etiqueta legible del modo de transporte. */
    val typeLabel: String
        get() = when (type) {
            "bus" -> "EMT Bus"
            "metro" -> "Metrovalencia"
            "tram" -> "Tranvía"
            "tram_alicante" -> "TRAM Alicante"
            "metrobus" -> "MetroBus"
            "tmb_bus" -> "TMB Bus"
            "tmb_metro" -> "TMB Metro"
            else -> type.replaceFirstChar { it.uppercase() }
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", type)
        put("name", name)
        put("lat", lat)
        put("lng", lng)
        put("lines", JSONArray(lines))
    }

    companion object {
        fun fromJson(o: JSONObject): Stop {
            val linesArr = o.optJSONArray("lines") ?: JSONArray()
            val lines = List(linesArr.length()) { linesArr.optString(it) }
            // La API devuelve location{lat,lng}; el almacenamiento local, lat/lng planos.
            val loc = o.optJSONObject("location")
            return Stop(
                id = o.optString("id"),
                type = o.optString("type"),
                name = o.optString("name"),
                lat = loc?.optDouble("lat") ?: o.optDouble("lat"),
                lng = loc?.optDouble("lng") ?: o.optDouble("lng"),
                lines = lines
            )
        }
    }
}

/** Una llegada en tiempo real. [eta] viene ya formateado ("Próximo", "3 min", ...). */
data class Arrival(
    val line: String,
    val destination: String,
    val eta: String,
    val realtime: Boolean,
    val seconds: Int?
) {
    /** Minutos aproximados para ordenar; "Próximo" cuenta como 0. */
    val etaMinutes: Int
        get() {
            seconds?.let { return it / 60 }
            if (eta.contains("próx", ignoreCase = true) || eta.contains("pròx", ignoreCase = true) || eta.contains("prox", ignoreCase = true)) return 0
            return Regex("\\d+").find(eta)?.value?.toIntOrNull() ?: Int.MAX_VALUE
        }

    companion object {
        fun fromJson(o: JSONObject): Arrival = Arrival(
            line = o.optString("line"),
            destination = o.optString("destination"),
            eta = o.optString("eta"),
            realtime = o.optBoolean("realtime", false),
            seconds = if (o.has("_seconds")) o.optInt("_seconds") else null
        )
    }
}

class TranziApiException(message: String) : Exception(message)
