package eu.ofab.tranzi.data

import android.content.Context
import org.json.JSONArray

/**
 * Paragens recentes da pesquisa (v1.26): sugestões ao focar o
 * buscador, antes de escrever. Guardadas no dispositivo, máx. 6,
 * sem duplicados e com a mais recente primeiro. Nada sai do telemóvel.
 */
class RecentStopsStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun recents(): List<Stop> {
        val raw = prefs.getString(KEY_RECENTS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { Stop.fromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun add(stop: Stop) {
        val next = mergeRecents(recents(), stop, MAX_RECENTS)
        val arr = JSONArray()
        next.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_RECENTS, arr.toString()).apply()
    }

    companion object {
        const val MAX_RECENTS = 6
        private const val PREFS = "tranzi"
        private const val KEY_RECENTS = "recent_stops"

        /** Lógica pura: recente primeiro, sem duplicados, com teto. */
        fun mergeRecents(existing: List<Stop>, stop: Stop, max: Int): List<Stop> =
            (listOf(stop) + existing.filterNot {
                it.id == stop.id && it.type == stop.type
            }).take(max)
    }
}
