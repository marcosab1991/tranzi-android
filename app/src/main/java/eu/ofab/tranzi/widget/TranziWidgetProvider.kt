package eu.ofab.tranzi.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.content.BroadcastReceiver

/**
 * Widget multi-parada. Refresco por varias vías, porque en HyperOS
 * ninguna sola es fiable (v1.6/v1.7: caché de madrugada clavada):
 *  1. Broadcast (toque ↻, sistema, alarma): goAsync() PRIMERO y red en
 *     hilo; WorkManager solo de respaldo y en try/catch para que un
 *     fallo suyo nunca bloquee el refresco directo.
 *  2. Al abrir la app / cambiar paradas: refresco directo en hilo con
 *     el proceso en primer plano (requestUpdate), sin depender de
 *     WorkManager ni de que el broadcast sobreviva.
 *  3. Alarma inexacta cada 15 min + WorkManager periódico de respaldo.
 * Caché y diagnóstico se guardan con commit() (ver WidgetCache).
 */
class TranziWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        // v1.18 (bug señalado por Gemini): pintar SIEMPRE desde caché
        // primero. Antes, si la caché tenía <4 min, refreshIfStale no
        // hacía nada y onUpdate no pintaba nunca: tras reiniciar el
        // launcher o añadir otro widget, Android infla el layout v4
        // desde cero (slots gone, ↻ sin PendingIntent) y el widget
        // quedaba en blanco con el botón muerto. Un solo renderAll
        // (no por id, eso era la tormenta pre-v1.16); si luego la red
        // trae datos nuevos, el render final va con force=true y el
        // throttle de 45 s no lo descarta.
        WidgetRenderer.renderAll(context, force = true)
        scheduleAlarm(context)
        refreshInBroadcast(context, "sistema")
        runCatching { TranziWidgetWorker.schedulePeriodic(context) }
    }

    override fun onEnabled(context: Context) {
        WidgetRenderer.renderAll(context, force = true)
        refreshInBroadcast(context, "activado")
        scheduleAlarm(context)
        runCatching { TranziWidgetWorker.schedulePeriodic(context) }
    }

    override fun onDisabled(context: Context) {
        runCatching { TranziWidgetWorker.cancelPeriodic(context) }
        runCatching {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(alarmPendingIntent(context))
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        // v1.11: acción manual DISTINTA de la alarma. Antes compartían
        // ACTION_REFRESH y la fuente era "toque/alarma": ni siquiera se
        // podía saber en el diagnóstico si el toque llegaba.
        val manual = intent.action == ACTION_MANUAL_REFRESH
        if (manual || intent.action == ACTION_REFRESH) {
            // goAsync() lo PRIMERO, antes de renderizar/programar/arrancar
            // el servicio: es lo que mantiene vivo el proceso en HyperOS.
            val pending = goAsync()
            val source = if (manual) "toque ↻" else "alarma"
            // v1.16: reprogramar la cadena ANTES de refrescar: si
            // HyperOS mata el proceso durante la red, la cadena de
            // alarmas sobrevive (antes moría con él y el widget solo
            // actualizaba la primera vez).
            scheduleAlarm(context)
            Thread {
                try {
                    if (manual) WidgetCache.recordTap(context)
                    // Un solo refresco y un solo render al final.
                    // Sin WorkManager one-time: era otro render en
                    // ráfaga que el launcher descartaba.
                    WidgetRefresh.refreshBlocking(
                        context, source, forceQueue = manual
                    )
                } catch (e: Exception) {
                    WidgetCache.recordResult(context, false, e.message)
                } finally {
                    pending.finish()
                }
            }.start()
            return
        }
        super.onReceive(context, intent)
    }

    private fun refreshInBroadcast(context: Context, source: String) {
        val pending = goAsync()
        Thread {
            try {
                WidgetRefresh.refreshIfStale(context, source)
            } catch (e: Exception) {
                WidgetCache.recordResult(context, false, e.message)
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION_REFRESH = "eu.ofab.tranzi.widget.REFRESH"
        const val ACTION_MANUAL_REFRESH = "eu.ofab.tranzi.widget.MANUAL_REFRESH"
        private const val ALARM_REQUEST = 777
        const val ALARM_INTERVAL_MS = 5L * 60L * 1000L

        private fun alarmPendingIntent(context: Context): PendingIntent =
            PendingIntent.getBroadcast(
                context, ALARM_REQUEST,
                Intent(context, TranziWidgetProvider::class.java)
                    .setAction(ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        fun canExact(context: Context): Boolean =
            Build.VERSION.SDK_INT < 31 ||
                (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
                    .canScheduleExactAlarms()

        /**
         * Cadena de alarmas cada 5 min (no repeating inexacta, que
         * HyperOS agrupa/difiere sin limite): exacta si el usuario
         * concedio SCHEDULE_EXACT_ALARM; si no, setAndAllowWhileIdle,
         * que al menos atraviesa Doze. Cada disparo reprograma.
         */
        fun scheduleAlarm(context: Context) {
            runCatching {
                val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val at = SystemClock.elapsedRealtime() + ALARM_INTERVAL_MS
                val exact = canExact(context)
                if (exact) am.setExactAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarmPendingIntent(context))
                else am.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarmPendingIntent(context))
                WidgetCache.recordAlarm(context,
                    System.currentTimeMillis() + ALARM_INTERVAL_MS, exact)
            }.onFailure { WidgetCache.recordAlarmError(context, it.message) }
        }

        /**
         * Repinta y refresca YA en un hilo (proceso en primer plano al
         * abrir la app o cambiar paradas): no esperar a WorkManager,
         * que en HyperOS puede no ejecutarse nunca.
         */
        fun requestUpdate(context: Context) {
            // v1.16: render deduplicado (solo envía si cambió el
            // contenido, p. ej. paradas del widget) y refresco solo
            // si la caché está vieja. Antes cada resume de la app
            // mandaba render+refresco+render: tormenta de updates.
            WidgetRenderer.renderAll(context)
            scheduleAlarm(context)
            Thread {
                runCatching { WidgetRefresh.refreshIfStale(context, "app") }
            }.start()
            runCatching { TranziWidgetWorker.schedulePeriodic(context) }
        }
    }
}

/** Tras reiniciar: reprograma la cadena y trata de revivir el servicio. */
class WidgetBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            TranziWidgetProvider.scheduleAlarm(context)
            runCatching { TranziWidgetWorker.schedulePeriodic(context) }
        }
    }
}
