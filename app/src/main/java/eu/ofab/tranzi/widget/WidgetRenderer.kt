package eu.ofab.tranzi.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import eu.ofab.tranzi.MainActivity
import eu.ofab.tranzi.R
import eu.ofab.tranzi.data.FavoritesStore
import eu.ofab.tranzi.data.Stop
import eu.ofab.tranzi.ui.LineColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v1.14, mínimo tipo Gmail/Calendario.
 *
 * Auditoría v1.13: el RemoteViews NO era grande por Binder — sin
 * bitmaps en el parcel (el logo se infla desde recursos en el
 * launcher), ~70 acciones de texto/visibilidad/clic ≈ pocos KB, muy
 * lejos del límite ~1 MB. La diferencia con Gmail/Calendario no es
 * Glance ni colecciones: son apps del sistema, en lista blanca de
 * autostart/batería de HyperOS, y actualizan por eventos (push,
 * proveedor de calendario), no sondeando. Tranzi sondea, así que
 * necesita alarma; pero cada update debe ser mínimo y escaso:
 *  - layout v4: 15 vistas (antes 57), sin ImageView con logo
 *    512×512, una TextView multilínea por parada;
 *  - ~15 acciones por update (antes ~70), 2 clics (antes 6);
 *  - sin repintado parcial ni tormentas: si el contenido no cambió
 *    desde el último envío, no se manda update;
 *  - sin servicio en primer plano ni notificación: alarma exacta
 *    cada 5 min + WorkManager periódico + toque ↻ + abrir la app.
 */
object WidgetRenderer {

    private fun id(context: Context, name: String): Int =
        context.resources.getIdentifier(name, "id", context.packageName)

    private val lock = Object()

    fun renderAll(context: Context, force: Boolean = false) {
        val appCtx = context.applicationContext
        val manager = AppWidgetManager.getInstance(appCtx)
        val ids = manager.getAppWidgetIds(
            ComponentName(appCtx, TranziWidgetProvider::class.java)
        )
        val stops = FavoritesStore(appCtx).widgetStops()
        if (ids.isEmpty()) {
            WidgetCache.recordRender(appCtx, 0, stops.size,
                error = "sin widgets colocados (ids=0)",
                seq = WidgetCache.diag(appCtx).renderSeq)
            return
        }
        // v1.16: UN solo envío por contenido. Dedup y secuencia
        // persistentes (WidgetCache): si el contenido no cambió o el
        // último envío fue hace <45 s, no se manda nada salvo force
        // (toque ↻). Antes cada vía (resume, tap x2, worker, alarma,
        // onUpdate por id) mandaba su update y HyperOS descartaba
        // casi todos en ráfaga.
        val (body, labelBase) = content(appCtx, stops)
        // v1.17: la etiqueta (hora/⚠/actualizando) entra en el hash;
        // si no, un cambio solo de hora se deduplicaba y el widget
        // parecía clavado aunque hubiera refresco.
        val hash = (body + "|" + labelBase).hashCode()
        val mySeq: Int
        synchronized(lock) {
            if (!WidgetSendPolicy.shouldSend(
                    force, hash, WidgetCache.lastSentHash(appCtx),
                    System.currentTimeMillis(), WidgetCache.lastSentAt(appCtx)
                )
            ) return
            mySeq = WidgetCache.nextRenderSeq(appCtx)
        }
        // v1.17: sin «#92» en el widget (secuencia heredada de la
        // tormenta pre-v1.16, solo confundía); el # queda en el
        // diagnóstico de Favoritos para comparar envío vs aplicado.
        val label = labelBase
        val diagLabel = "$labelBase #$mySeq"
        try {
            ids.forEach { widgetId ->
                manager.updateAppWidget(
                    widgetId, buildViews(appCtx, widgetId, stops, label)
                )
            }
            synchronized(lock) { WidgetCache.recordSent(appCtx, hash) }
            WidgetCache.recordRender(appCtx, ids.size, stops.size,
                error = null, seq = mySeq, label = diagLabel)
        } catch (e: Exception) {
            synchronized(lock) { WidgetCache.clearSent(appCtx) }
            WidgetCache.recordRender(appCtx, ids.size, stops.size,
                error = "${e.javaClass.simpleName}: ${e.message}",
                seq = mySeq, label = diagLabel)
        }
    }

    fun render(context: Context, manager: AppWidgetManager, widgetId: Int) =
        renderAll(context)

    /** Texto por parada + etiqueta de hora, para deduplicar. */
    private fun content(context: Context, stops: List<Stop>): Pair<String, String> {
        if (stops.isEmpty()) return "vacio" to "v1.18"
        var newest = 0L
        var stale = false
        val sb = StringBuilder()
        for (stop in stops) {
            val entry = WidgetCache.get(context, stop)
            if (entry != null && entry.updatedAt > newest) newest = entry.updatedAt
            if (entry == null || entry.error || WidgetCache.isStale(entry)) stale = true
            val fresh = entry?.let { WidgetCache.freshArrivals(it) }.orEmpty()
            sb.append(stop.name).append('|')
                .append(fresh.joinToString(",") {
                    "${it.line}:${it.destination}:${it.eta}"
                })
                .append(';')
        }
        val diag = WidgetCache.diag(context)
        val refreshing = diag.tapAt > diag.lastSuccessAt &&
            System.currentTimeMillis() - diag.tapAt < 30_000L
        val label = when {
            refreshing -> "actualizando…"
            newest > 0 -> SimpleDateFormat("HH:mm", Locale.getDefault())
                .format(Date(newest)) + if (stale) " ⚠" else ""
            else -> "…"
        }
        return sb.toString() to label
    }

    private fun buildViews(
        context: Context, widgetId: Int, stops: List<Stop>, label: String
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_tranzi_v4)
        val openApp = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.w4_title, openApp)
        val refresh = PendingIntent.getActivity(
            context, 30_000 + widgetId,
            Intent(context, WidgetTapActivity::class.java)
                .setAction(TranziWidgetProvider.ACTION_MANUAL_REFRESH)
                .setData(Uri.parse("tranzi://widget/refresh/$widgetId"))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                // v1.15: sin CLEAR_TOP: con singleInstance limpiaba
                // la tarea de la app y parecía que ↻ la cerraba.
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.w4_refresh, refresh)
        views.setTextViewText(R.id.w4_updated, label)

        if (stops.isEmpty()) {
            views.setViewVisibility(R.id.w4_message, View.VISIBLE)
            views.setTextViewText(
                R.id.w4_message,
                "Abre Tranzi, marca paradas como favoritas ★ y elige " +
                    "cuáles quieres ver aquí."
            )
            for (i in 0..3) views.setViewVisibility(id(context, "w4_slot$i"), View.GONE)
            return views
        }
        views.setViewVisibility(R.id.w4_message, View.GONE)
        val perStop = if (stops.size <= 2) 3 else 2
        for (i in 0..3) {
            val stop = stops.getOrNull(i)
            if (stop == null) {
                views.setViewVisibility(id(context, "w4_slot$i"), View.GONE)
                continue
            }
            views.setViewVisibility(id(context, "w4_slot$i"), View.VISIBLE)
            views.setTextViewText(
                id(context, "w4_s${i}_name"),
                "${stop.name}  ·  ${stop.typeLabel.uppercase()}"
            )
            val entry = WidgetCache.get(context, stop)
            val fresh = entry?.let { WidgetCache.freshArrivals(it) }.orEmpty()
            val body: CharSequence = if (fresh.isEmpty()) {
                when {
                    entry == null -> "Cargando tiempos…"
                    entry.error -> "Sin respuesta ahora · toca ↻"
                    WidgetCache.isStale(entry) -> "Sin datos recientes · toca ↻"
                    else -> "Sin llegadas previstas ahora"
                }
            } else {
                val sb = SpannableStringBuilder()
                fresh.take(perStop).forEachIndexed { j, a ->
                    if (j > 0) sb.append('\n')
                    val start = sb.length
                    sb.append(a.line)
                    sb.setSpan(
                        ForegroundColorSpan(
                            LineColors.argb(a.line, stop.type).toInt()
                        ),
                        start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    sb.append("  ")
                        .append(a.destination.ifBlank { "—" })
                        .append("   ").append(a.eta)
                }
                sb
            }
            views.setTextViewText(id(context, "w4_s${i}_body"), body)
        }
        return views
    }
}
