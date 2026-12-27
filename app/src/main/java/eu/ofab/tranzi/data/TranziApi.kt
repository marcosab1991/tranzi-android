package eu.ofab.tranzi.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Cliente de la API pública de Tranzi (https://tranzi.of-ab.eu).
 *
 * Endpoints usados (verificados contra main.py en el servidor ViaVLC):
 *  - GET /api/search?q=<texto>            -> {success, data:[Stop]}
 *  - GET /api/eta?id=<id>&type=<type>     -> {success, data:[Arrival], cached}
 *  - GET /api/stops?min_lat=..&max_lat=..&min_lng=..&max_lng=.. -> {success, data:[Stop]}
 *
 * Sin Retrofit/OkHttp a propósito: HttpURLConnection + org.json bastan y
 * mantienen la app ligera. Las funciones `*Blocking` las usa el widget,
 * que no tiene un scope de corrutinas propio.
 */
object TranziApi {

    const val BASE_URL = "https://tranzi.of-ab.eu"

    /**
     * EMT (geoportal directo y respaldo del servidor) no ha respondido.
     * Confirmado 2026-12-27: EMT bloquea IPs de fuera de España (p. ej.
     * WiFi en Portugal); con datos móviles españoles sí responde. Se
     * muestra tal cual en la hoja de parada, nunca un vacío silencioso.
     */
    const val EMT_NO_RESPONSE = "EMT no responde en esta red"

    /**
     * Espera entre refrescos de llegadas: 30 s en éxito y backoff en
     * error (60 s, 120 s) para no martillar una fuente caída.
     */
    fun refreshDelayMs(consecutiveErrors: Int): Long = when {
        consecutiveErrors <= 0 -> 30_000L
        consecutiveErrors == 1 -> 60_000L
        else -> 120_000L
    }

    suspend fun searchStops(query: String): List<Stop> =
        withContext(Dispatchers.IO) { searchStopsBlocking(query) }

    suspend fun arrivals(stop: Stop): List<Arrival> =
        withContext(Dispatchers.IO) { arrivalsBlocking(stop) }

    fun searchStopsBlocking(query: String): List<Stop> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val json = getJson("$BASE_URL/api/search?q=$q")
        if (!json.optBoolean("success")) {
            throw TranziApiException(json.optString("error", "Error buscando paradas"))
        }
        val data = json.optJSONArray("data") ?: return emptyList()
        return List(data.length()) { Stop.fromJson(data.getJSONObject(it)) }
    }

    fun arrivalsBlocking(
        stop: Stop,
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 10_000
    ): List<Arrival> {
        // EMT bus: igual que la PWA (static/js/app.js, fetchDirectBusEta),
        // se pide directo al geoportal de EMT desde el dispositivo. El
        // /api/eta del servidor usa otro endpoint de EMT con timeout de
        // 2 s desde la IP del VPS y devuelve {timeout:true} casi siempre,
        // mientras que la PWA —que va directo— sí muestra los tiempos.
        // Si el geoportal responde vacío (sin buses ahora) no es un
        // error; si ni siquiera responde y el servidor tampoco da
        // tiempos, es EMT inalcanzable en esta red: error claro.
        var directFailed = false
        if (stop.type == "bus") {
            try {
                val direct = fetchDirectBusEta(stop.id, connectTimeoutMs, readTimeoutMs)
                if (direct.isNotEmpty()) return direct
            } catch (e: Exception) {
                // Sin respuesta directa: se intenta el servidor como respaldo.
                directFailed = true
            }
        }
        val id = URLEncoder.encode(stop.id, "UTF-8")
        val type = URLEncoder.encode(stop.type, "UTF-8")
        val json = try {
            getJson("$BASE_URL/api/eta?id=$id&type=$type", connectTimeoutMs, readTimeoutMs)
        } catch (e: Exception) {
            if (directFailed) throw TranziApiException(EMT_NO_RESPONSE)
            throw e
        }
        if (!json.optBoolean("success")) {
            if (directFailed) throw TranziApiException(EMT_NO_RESPONSE)
            // El servidor marca timeout=true cuando la fuente en tiempo real
            // (p. ej. EMT) no responde a tiempo; no es un error de la app.
            if (json.optBoolean("timeout")) {
                throw TranziApiException(
                    "La fuente en tiempo real no ha respondido. Prueba de nuevo en unos segundos."
                )
            }
            throw TranziApiException(json.optString("error", "Error obteniendo tiempos"))
        }
        val data = json.optJSONArray("data")
        val arrivals = if (data == null) emptyList() else
            List(data.length()) { Arrival.fromJson(data.getJSONObject(it)) }
                .sortedBy { it.etaMinutes }
        if (arrivals.isEmpty() && directFailed) {
            throw TranziApiException(EMT_NO_RESPONSE)
        }
        return arrivals
    }

    suspend fun stopsInBounds(
        minLat: Double, maxLat: Double, minLng: Double, maxLng: Double
    ): List<Stop> = withContext(Dispatchers.IO) {
        val url = "$BASE_URL/api/stops?min_lat=$minLat&max_lat=$maxLat" +
            "&min_lng=$minLng&max_lng=$maxLng"
        val json = getJson(url)
        if (!json.optBoolean("success")) {
            throw TranziApiException(json.optString("error", "Error cargando paradas"))
        }
        val data = json.optJSONArray("data") ?: return@withContext emptyList()
        List(data.length()) { Stop.fromJson(data.getJSONObject(it)) }
    }

    /** Un lugar de OpenStreetMap (Nominatim) para origen/destino por coordenadas. */
    data class PlaceResult(
        val name: String,
        val displayName: String,
        val lat: Double,
        val lng: Double
    )

    /** Ciudad cubierta por Tranzi, con su caja de búsqueda para Nominatim. */
    data class SearchZone(
        val name: String,
        val lat: Double,
        val lng: Double,
        val viewbox: String
    )

    val SEARCH_ZONES = listOf(
        SearchZone("Valencia", 39.4699, -0.3763, "-0.55,39.65,-0.20,39.30"),
        // TRAM d'Alacant llega hasta Dénia: caja amplia hacia el noreste.
        SearchZone("Alicante", 38.3452, -0.4815, "-0.70,38.90,0.30,38.20"),
        SearchZone("Barcelona", 41.3874, 2.1686, "1.90,41.60,2.40,41.25")
    )

    /** Zona cubierta más próxima a un punto (tu ubicación o el centro del mapa). */
    fun nearestZone(lat: Double, lng: Double): SearchZone =
        SEARCH_ZONES.minByOrNull { zone ->
            val dLat = lat - zone.lat
            val dLng = (lng - zone.lng) * kotlin.math.cos(Math.toRadians(lat))
            dLat * dLat + dLng * dLng
        } ?: SEARCH_ZONES.first()

    /**
     * Buscador de lugares/direcciones de OpenStreetMap, como la web:
     * Nominatim sesgado a la zona cubierta más próxima a donde estás
     * (viewbox + bounded) y, si no hay nada, búsqueda en toda España.
     * Sin punto de referencia, Valencia. Respeta la política de
     * Nominatim: una petición por búsqueda con debounce en la UI y
     * User-Agent propio.
     */
    suspend fun searchPlaces(
        query: String,
        nearLat: Double? = null,
        nearLng: Double? = null
    ): List<PlaceResult> =
        withContext(Dispatchers.IO) { searchPlacesBlocking(query, nearLat, nearLng) }

    fun searchPlacesBlocking(
        query: String,
        nearLat: Double? = null,
        nearLng: Double? = null
    ): List<PlaceResult> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val zone = if (nearLat != null && nearLng != null) {
            nearestZone(nearLat, nearLng)
        } else {
            SEARCH_ZONES.first()
        }
        val local = getJsonArray(
            "https://nominatim.openstreetmap.org/search?q=$q&format=jsonv2" +
                "&viewbox=${zone.viewbox}&bounded=1&limit=5"
        )
        val arr = if (local.length() > 0) local else getJsonArray(
            "https://nominatim.openstreetmap.org/search?q=$q&format=jsonv2" +
                "&countrycodes=es&limit=5"
        )
        return parsePlaces(arr)
    }

    fun parsePlaces(arr: JSONArray): List<PlaceResult> =
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val display = o.optString("display_name")
            PlaceResult(
                name = o.optString("name").ifBlank {
                    display.substringBefore(",").trim()
                },
                displayName = display,
                lat = o.optString("lat").toDoubleOrNull() ?: 0.0,
                lng = o.optString("lon").toDoubleOrNull() ?: 0.0
            )
        }.filter { it.lat != 0.0 || it.lng != 0.0 }

    /** Coordenadas escritas a mano: "39.4699, -0.3763". */
    fun parseCoordinates(query: String): PlaceResult? {
        val m = Regex("""^\s*(-?\d{1,2}[.,]\d+)\s*[,; ]\s*(-?\d{1,3}[.,]\d+)\s*$""")
            .find(query) ?: return null
        val lat = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val lng = m.groupValues[2].replace(',', '.').toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
        return PlaceResult(
            name = "%.5f, %.5f".format(lat, lng),
            displayName = "Coordenadas",
            lat = lat, lng = lng
        )
    }

    /**
     * Geometría completa de una línea (GeoJSON LineString de
     * /api/line_geometry) como lista (lat,lng). Vacía si la API no la tiene.
     */
    suspend fun lineGeometry(
        line: String, type: String, destination: String, stopId: String
    ): List<Pair<Double, Double>> = withContext(Dispatchers.IO) {
        val url = "$BASE_URL/api/line_geometry" +
            "?line=${URLEncoder.encode(line, "UTF-8")}" +
            "&type=${URLEncoder.encode(type, "UTF-8")}" +
            "&destination=${URLEncoder.encode(destination, "UTF-8")}" +
            "&stop_id=${URLEncoder.encode(stopId, "UTF-8")}"
        val json = getJson(url)
        if (!json.optBoolean("success")) return@withContext emptyList()
        val coords = json.optJSONObject("geometry")
            ?.optJSONArray("coordinates") ?: return@withContext emptyList()
        List(coords.length()) { i ->
            val pair = coords.getJSONArray(i)
            // GeoJSON viene [lng, lat].
            pair.optDouble(1) to pair.optDouble(0)
        }
    }

    private fun getJsonArray(url: String): JSONArray {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 10_000
                setRequestProperty("User-Agent", "TranziAndroid/1.15 (tranzi.of-ab.eu)")
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw TranziApiException("El servidor respondió $code")
            return JSONArray(body)
        } catch (e: IOException) {
            throw TranziApiException("Sin conexión (${e.message ?: "error de red"})")
        } finally {
            conn?.disconnect()
        }
    }

    /** ETA de bus EMT directo al geoportal, como hace la PWA. */
    fun fetchDirectBusEta(
        stopId: String,
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 10_000
    ): List<Arrival> {
        val id = URLEncoder.encode(stopId, "UTF-8")
        val xml = getText(
            "https://geoportal.emtvalencia.es/EMT/mapfunctions/" +
                "MapUtilsPetitions.php?sec=getSAE&parada=$id",
            browserLike = true,
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs
        )
        return parseBusEtaXml(xml)
    }

    private fun getText(
        url: String,
        browserLike: Boolean = false,
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 10_000
    ): String {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                if (browserLike) {
                    // Misma pinta que la petición de la PWA en el navegador.
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                            "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
                    )
                    setRequestProperty("Referer", "$BASE_URL/")
                    setRequestProperty("Accept", "text/xml, */*")
                } else {
                    setRequestProperty("User-Agent", "TranziAndroid/1.15")
                    setRequestProperty("Accept", "application/json")
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw TranziApiException("El servidor respondió $code")
            return body
        } catch (e: IOException) {
            throw TranziApiException("Sin conexión (${e.message ?: "error de red"})")
        } finally {
            conn?.disconnect()
        }
    }

    private fun getJson(
        url: String,
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 10_000
    ): JSONObject {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                setRequestProperty("User-Agent", "TranziAndroid/1.15")
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw TranziApiException("El servidor respondió $code")
            }
            return JSONObject(body)
        } catch (e: IOException) {
            throw TranziApiException("Sin conexión con tranzi.of-ab.eu (${e.message ?: "error de red"})")
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Parsea el XML del geoportal EMT:
     * <bus><linea>62</linea><destino>Benimàmet</destino><minutos>Pròxim</minutos></bus>
     * `minutos` puede venir como "Pròxim", "44", "44 min" o "0".
     */
    fun parseBusEtaXml(xml: String): List<Arrival> {
        fun tag(block: String, name: String): String {
            val m = Regex("<$name>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL)
                .find(block) ?: return ""
            return m.groupValues[1]
                .replace("<![CDATA[", "").replace("]]>", "")
                .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'")
                .trim()
        }
        return Regex("<bus>(.*?)</bus>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml)
            .map { match ->
                val block = match.groupValues[1]
                val rawMins = tag(block, "minutos")
                val mins = rawMins.lowercase()
                    .replace("min.", "").replace("min", "").trim()
                val eta = when {
                    mins == "0" -> "Próximo"
                    mins.toIntOrNull() != null -> "$mins min"
                    else -> rawMins
                }
                Arrival(
                    line = tag(block, "linea"),
                    destination = tag(block, "destino"),
                    eta = eta,
                    realtime = true,
                    seconds = mins.toIntOrNull()?.times(60)
                )
            }
            .filter { it.line.isNotBlank() && it.eta.isNotBlank() }
            .sortedBy { it.etaMinutes }
            .toList()
    }
}
