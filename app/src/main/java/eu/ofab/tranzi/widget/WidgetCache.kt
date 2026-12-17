package eu.ofab.tranzi.widget

import android.content.Context
import eu.ofab.tranzi.data.Arrival
import eu.ofab.tranzi.data.Stop
import org.json.JSONArray
import org.json.JSONObject

/**
 * Últimas llegadas conocidas por parada, para pintar el widget al instante
 * (también tras reiniciar el móvil) mientras WorkManager refresca en
 * segundo plano. Sin esto, el widget dependía de que el proceso del
 * broadcast sobreviviera a la petición de red, y en MIUI/HyperOS moría
 * antes de pintar: widget clavado en «Actualizando…».
 */
object WidgetCache {

    data class Entry(val arrivals: List<Arrival>, val updatedAt: Long, val error: Boolean)

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(stop: Stop) = "arr_${stop.type}_${stop.id}"

    fun put(context: Context, stop: Stop, arrivals: List<Arrival>, error: Boolean = false) {
        val arr = JSONArray()
        arrivals.forEach { a ->
            arr.put(
                JSONObject()
                    .put("line", a.line)
                    .put("destination", a.destination)
                    .put("eta", a.eta)
                    .put("realtime", a.realtime)
                    .put("seconds", a.seconds ?: JSONObject.NULL)
            )
        }
        val obj = JSONObject()
            .put("arrivals", arr)
            .put("updatedAt", System.currentTimeMillis())
            .put("error", error)
        // commit(), no apply(): si HyperOS mata el proceso del
        // broadcast antes de volcar a disco, la caché nueva se perdía
        // y el widget volvía a pintar la de madrugada.
        prefs(context).edit().putString(key(stop), obj.toString()).commit()
    }

    fun get(context: Context, stop: Stop): Entry? {
        val raw = prefs(context).getString(key(stop), null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("arrivals") ?: JSONArray()
            Entry(
                arrivals = List(arr.length()) { i ->
                    val o = arr.getJSONObject(i)
                    Arrival(
                        line = o.optString("line"),
                        destination = o.optString("destination"),
                        eta = o.optString("eta"),
                        realtime = o.optBoolean("realtime", false),
                        seconds = if (o.isNull("seconds")) null else o.optInt("seconds")
                    )
                },
                updatedAt = obj.optLong("updatedAt", 0L),
                error = obj.optBoolean("error", false)
            )
        }.getOrNull()
    }

    /** Caché demasiado vieja para fiarse (p. ej. de madrugada). */
    fun isStale(entry: Entry, nowMs: Long = System.currentTimeMillis()): Boolean =
        entry.updatedAt <= 0L || nowMs - entry.updatedAt > STALE_MS

    /**
     * Llegadas descontando el tiempo que llevan en caché: una ETA de
     * «3 min» guardada hace horas ya pasó y no debe seguir pintándose.
     * Devuelve las que aún están por venir, con la ETA recalculada.
     */
    fun freshArrivals(
        entry: Entry, nowMs: Long = System.currentTimeMillis()
    ): List<Arrival> {
        val ageSec = ((nowMs - entry.updatedAt) / 1000L).coerceAtLeast(0L)
        return entry.arrivals.mapNotNull { a ->
            val etaSec = a.seconds?.toLong()
                ?: a.etaMinutes.takeIf { it != Int.MAX_VALUE }?.times(60L)
                ?: return@mapNotNull a
            val remaining = etaSec - ageSec
            when {
                remaining < -60 -> null // ya pasó hace más de un minuto
                remaining <= 0 -> a.copy(eta = "Próximo", seconds = 0)
                else -> a.copy(
                    eta = "${(remaining + 59) / 60} min",
                    seconds = remaining.toInt()
                )
            }
        }.sortedBy { it.etaMinutes }
    }

    // --- Diagnóstico visible en la app (Favoritos) ---
    data class Diag(
        val lastAttemptAt: Long, val lastSuccessAt: Long,
        val lastError: String?, val source: String?,
        val renderAt: Long = 0L, val renderIds: Int = -1,
        val renderStops: Int = -1, val renderError: String? = null,
        val nextAlarmAt: Long = 0L, val exactAlarm: Boolean = false,
        val alarmError: String? = null, val serviceAt: Long = 0L,
        val serviceError: String? = null, val tapAt: Long = 0L,
        val renderSeq: Int = 0, val renderLabel: String? = null
    )

    fun recordAlarm(context: Context, nextAt: Long, exact: Boolean) {
        prefs(context).edit().putLong(KEY_NEXT_ALARM, nextAt)
            .putBoolean(KEY_EXACT, exact).remove(KEY_ALARM_ERROR).commit()
    }
    fun recordAlarmError(context: Context, error: String?) {
        prefs(context).edit().putString(KEY_ALARM_ERROR, error).commit()
    }
    fun recordServiceHeartbeat(context: Context) {
        prefs(context).edit().putLong(KEY_SERVICE_AT, System.currentTimeMillis())
            .remove(KEY_SERVICE_ERROR).commit()
    }
    fun recordServiceError(context: Context, error: String?) {
        prefs(context).edit().putString(KEY_SERVICE_ERROR, error).commit()
    }

    /** Último render del widget: ids colocados, paradas y error. */
    fun recordRender(
        context: Context, ids: Int, stops: Int, error: String?,
        seq: Int = 0, label: String? = null
    ) {
        val e = prefs(context).edit()
            .putLong(KEY_RENDER_AT, System.currentTimeMillis())
            .putInt(KEY_RENDER_IDS, ids)
            .putInt(KEY_RENDER_STOPS, stops)
            .putInt(KEY_RENDER_SEQ, seq)
        if (label != null) e.putString(KEY_RENDER_LABEL, label)
        if (error != null) e.putString(KEY_RENDER_ERROR, error)
        else e.remove(KEY_RENDER_ERROR)
        e.commit()
    }

    /** Toque manual en ↻ recibido por el provider (diagnóstico v1.11). */
    fun recordTap(context: Context) {
        prefs(context).edit().putLong(KEY_TAP, System.currentTimeMillis()).commit()
    }

    fun recordAttempt(context: Context, source: String) {
        prefs(context).edit()
            .putLong(KEY_ATTEMPT, System.currentTimeMillis())
            .putString(KEY_SOURCE, source)
            .commit()
    }

    fun recordResult(context: Context, ok: Boolean, error: String?) {
        val e = prefs(context).edit()
        if (ok) e.putLong(KEY_SUCCESS, System.currentTimeMillis())
        if (error != null) e.putString(KEY_ERROR, error) else e.remove(KEY_ERROR)
        e.commit()
    }

    fun diag(context: Context): Diag {
        val p = prefs(context)
        return Diag(
            p.getLong(KEY_ATTEMPT, 0L), p.getLong(KEY_SUCCESS, 0L),
            p.getString(KEY_ERROR, null), p.getString(KEY_SOURCE, null),
            p.getLong(KEY_RENDER_AT, 0L), p.getInt(KEY_RENDER_IDS, -1),
            p.getInt(KEY_RENDER_STOPS, -1), p.getString(KEY_RENDER_ERROR, null),
            p.getLong(KEY_NEXT_ALARM, 0L), p.getBoolean(KEY_EXACT, false),
            p.getString(KEY_ALARM_ERROR, null), p.getLong(KEY_SERVICE_AT, 0L),
            p.getString(KEY_SERVICE_ERROR, null), p.getLong(KEY_TAP, 0L),
            p.getInt(KEY_RENDER_SEQ, 0), p.getString(KEY_RENDER_LABEL, null)
        )
    }

    // --- v1.16: secuencia y dedup PERSISTENTES ---
    // Antes seq/lastContent vivían en memoria del proceso: cada
    // reinicio del proceso (constante en HyperOS) reseteaba el # del
    // diagnóstico (#28 enviado vs #5 en widget no era comparable) y
    // la dedup, así que se reenviaban updates idénticos en ráfaga y
    // el launcher los descartaba. Ahora sobreviven al proceso.
    fun nextRenderSeq(context: Context): Int {
        val next = prefs(context).getInt(KEY_RENDER_SEQ, 0) + 1
        prefs(context).edit().putInt(KEY_RENDER_SEQ, next).commit()
        return next
    }
    fun lastSentHash(context: Context): Int =
        prefs(context).getInt(KEY_SENT_HASH, 0)
    fun lastSentAt(context: Context): Long =
        prefs(context).getLong(KEY_SENT_AT, 0L)
    fun recordSent(context: Context, hash: Int) {
        prefs(context).edit().putInt(KEY_SENT_HASH, hash)
            .putLong(KEY_SENT_AT, System.currentTimeMillis()).commit()
    }
    fun clearSent(context: Context) {
        prefs(context).edit().remove(KEY_SENT_HASH).commit()
    }

    const val STALE_MS = 20L * 60L * 1000L
    private const val PREFS = "tranzi_widget_cache"
    private const val KEY_ATTEMPT = "diag_attempt"
    private const val KEY_SUCCESS = "diag_success"
    private const val KEY_ERROR = "diag_error"
    private const val KEY_SOURCE = "diag_source"
    private const val KEY_RENDER_AT = "diag_render_at"
    private const val KEY_RENDER_IDS = "diag_render_ids"
    private const val KEY_RENDER_STOPS = "diag_render_stops"
    private const val KEY_RENDER_ERROR = "diag_render_error"
    private const val KEY_NEXT_ALARM = "diag_next_alarm"
    private const val KEY_EXACT = "diag_exact_alarm"
    private const val KEY_ALARM_ERROR = "diag_alarm_error"
    private const val KEY_SERVICE_AT = "diag_service_at"
    private const val KEY_SERVICE_ERROR = "diag_service_error"
    private const val KEY_TAP = "diag_tap"
    // v1.17: clave nueva; la anterior arrastraba el #92 de la
    // tormenta de updates pre-v1.16 y no era comparable.
    private const val KEY_RENDER_SEQ = "diag_render_seq_v17"
    private const val KEY_RENDER_LABEL = "diag_render_label"
    private const val KEY_SENT_HASH = "sent_hash"
    private const val KEY_SENT_AT = "sent_at"
}
