package eu.ofab.tranzi.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Favoritos y paradas del widget, guardados en SharedPreferences como JSON.
 * El widget admite VARIAS paradas (v1.2); se migra la parada única de
 * versiones anteriores (KEY_WIDGET_STOP) a la lista nueva.
 */
class FavoritesStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun favorites(): List<Stop> {
        val raw = prefs.getString(KEY_FAVORITES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { Stop.fromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun isFavorite(stop: Stop): Boolean =
        favorites().any { it.id == stop.id && it.type == stop.type }

    /** Añade o quita el favorito. Devuelve true si queda como favorito. */
    fun toggleFavorite(stop: Stop): Boolean {
        val current = favorites().toMutableList()
        val existing = current.indexOfFirst { it.id == stop.id && it.type == stop.type }
        val nowFavorite: Boolean
        if (existing >= 0) {
            current.removeAt(existing)
            nowFavorite = false
            // Si estaba en el widget, sale también de ahí.
            setWidgetStops(widgetStops().filterNot { it.id == stop.id && it.type == stop.type })
        } else {
            current.add(stop)
            nowFavorite = true
            // La primera favorita entra sola en el widget para que no nazca vacío.
            if (widgetStops().isEmpty()) setWidgetStops(listOf(stop))
        }
        saveFavorites(current)
        return nowFavorite
    }

    /** Marca favorita sin tocar el widget (para «añadir al widget» directo). */
    fun ensureFavorite(stop: Stop) {
        if (!isFavorite(stop)) saveFavorites(favorites() + stop)
    }

    /** Paradas mostradas en el widget, en orden de elección (máx. [MAX_WIDGET_STOPS]). */
    fun widgetStops(): List<Stop> {
        val raw = prefs.getString(KEY_WIDGET_STOPS, null)
        if (raw != null) {
            val stored = runCatching {
                val arr = JSONArray(raw)
                List(arr.length()) { Stop.fromJson(arr.getJSONObject(it)) }
            }.getOrDefault(emptyList())
            val favs = favorites()
            val reconciled = reconcileWidgetStops(stored, favs, MAX_WIDGET_STOPS)
            if (reconciled.isNotEmpty()) return reconciled
            // v1.9: selección vacía (o que ya no casa con ninguna favorita)
            // habiendo favoritas = selección perdida en una migración/
            // reconciliación anterior, no una elección del usuario.
            // Se repuebla con las favoritas y se persiste. Un vaciado
            // explícito posterior marca KEY_WIDGET_INITIALIZED y se respeta.
            if (favs.isNotEmpty() && !prefs.getBoolean(KEY_WIDGET_INITIALIZED, false)) {
                val recovered = favs.take(MAX_WIDGET_STOPS)
                setWidgetStops(recovered)
                return recovered
            }
            return reconciled
        }
        // Migración desde la parada única de v1.0/v1.1.
        val legacy = prefs.getString(KEY_WIDGET_STOP, null)
        if (legacy != null) {
            val stop = runCatching { Stop.fromJson(JSONObject(legacy)) }.getOrNull()
            if (stop != null) return listOf(stop)
        }
        return favorites().take(1)
    }

    /** Diagnóstico legible de la selección del widget (Favoritos). */
    fun widgetDiagnostic(): String {
        val raw = prefs.getString(KEY_WIDGET_STOPS, null)
        val storedCount = if (raw == null) 0 else runCatching {
            JSONArray(raw).length()
        }.getOrDefault(0)
        val favs = favorites()
        val shown = widgetStops()
        val names = shown.joinToString(", ") { it.name }
        return "Selección widget: $storedCount guardada(s) · " +
            "${favs.size} favorita(s) · mostrando ${shown.size}" +
            if (names.isNotEmpty()) ": $names" else ""
    }

    fun isInWidget(stop: Stop): Boolean =
        widgetStops().any { it.id == stop.id && it.type == stop.type }

    /**
     * Añade o quita la parada del widget. Devuelve true si queda dentro.
     * Si ya hay [MAX_WIDGET_STOPS], no añade y devuelve false.
     */
    fun toggleWidgetStop(stop: Stop): Boolean {
        val (next, inside) = toggleInList(widgetStops(), stop, MAX_WIDGET_STOPS)
        if (next != widgetStops()) setWidgetStops(next)
        return inside
    }

    fun setWidgetStops(stops: List<Stop>) {
        val arr = JSONArray()
        stops.distinctBy { "${it.type}-${it.id}" }
            .take(MAX_WIDGET_STOPS).forEach { arr.put(it.toJson()) }
        prefs.edit()
            .putString(KEY_WIDGET_STOPS, arr.toString())
            .putBoolean(KEY_WIDGET_INITIALIZED, true)
            .remove(KEY_WIDGET_STOP)
            .commit()
    }

    private fun saveFavorites(stops: List<Stop>) {
        val arr = JSONArray()
        stops.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_FAVORITES, arr.toString()).commit()
    }

    companion object {
        const val MAX_WIDGET_STOPS = 4

        /**
         * Paradas del widget reconciliadas con las favoritas actuales:
         * sin duplicados, solo favoritas y máximo [max] (testeable).
         */
        fun reconcileWidgetStops(
            widget: List<Stop>, favorites: List<Stop>, max: Int
        ): List<Stop> {
            // Casa por clave normalizada (tipo alias + id sin espacios) y
            // devuelve el objeto favorito canónico; si el tipo guardado
            // difiere (p. ej. «metrovalencia» vs «metro») no se pierde.
            val byKey = favorites.associateBy { stopKey(it) }
            val byIdName = favorites.associateBy {
                "${it.id.trim()}|${it.name.trim().lowercase()}"
            }
            return widget
                .mapNotNull { w ->
                    byKey[stopKey(w)]
                        ?: byIdName["${w.id.trim()}|${w.name.trim().lowercase()}"]
                }
                .distinctBy { stopKey(it) }
                .take(max)
        }

        /** Lógica pura del toggle multi-parada (testeable sin Android). */
        fun toggleInList(
            current: List<Stop>, stop: Stop, max: Int
        ): Pair<List<Stop>, Boolean> {
            val existing = current.indexOfFirst { it.id == stop.id && it.type == stop.type }
            return when {
                existing >= 0 -> current.filterIndexed { i, _ -> i != existing } to false
                current.size >= max -> current to false
                else -> (current + stop) to true
            }
        }
        /** Clave normalizada de parada, con alias de tipo conocidos. */
        fun stopKey(stop: Stop): String {
            val type = when (stop.type.trim().lowercase()) {
                "metrovalencia", "fgv" -> "metro"
                "emt", "emt_bus" -> "bus"
                else -> stop.type.trim().lowercase()
            }
            return "$type-${stop.id.trim()}"
        }

        private const val PREFS = "tranzi"
        private const val KEY_FAVORITES = "favorites"
        private const val KEY_WIDGET_STOP = "widget_stop"   // legado v1.0/v1.1
        private const val KEY_WIDGET_STOPS = "widget_stops"
        private const val KEY_WIDGET_INITIALIZED = "widget_selection_initialized"
    }
}
