package eu.ofab.tranzi.widget

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import eu.ofab.tranzi.data.FavoritesStore
import eu.ofab.tranzi.data.Stop
import eu.ofab.tranzi.data.TranziApi
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Refresco de llegadas del widget, compartido por WorkManager y por el
 * provider (toque en ↻ / actualización del sistema).
 *
 * Diagnóstico v1.6 (capturas 2026-12-16 18:58): el widget pintaba la
 * caché de la 01:19 —Benimàmet «sin llegadas» de madrugada y una parada
 * que ya no estaba en el widget— porque el único refresco era
 * WorkManager (periódico 15 min + expedited) y en MIUI/HyperOS ese
 * trabajo se difiere/mata sin ejecutarse. La API de metro respondía
 * bien; simplemente nadie la llamaba.
 *
 * Corrección: el provider pinta desde caché al instante y además lanza
 * el refresco en un hilo con goAsync() (el broadcast da ~10 s; timeouts
 * cortos y paradas en paralelo caben), y WorkManager queda de respaldo
 * periódico. Al abrir la app también se pide refresco.
 */
object WidgetRefresh {

    /**
     * Pide las llegadas de las paradas del widget en paralelo y repinta.
     * Devuelve true si alguna parada falló. Si las paradas cambian
     * mientras se refresca, repite una vez con las nuevas.
     */
    private val lock = Object()
    private var running = false
    private var pendingSource: String? = null

    /** ¿Alguna parada del widget sin caché o con caché >4 min? */
    fun cacheStale(context: Context): Boolean {
        val stops = FavoritesStore(context).widgetStops()
        if (stops.isEmpty()) return false
        val now = System.currentTimeMillis()
        return stops.any { stop ->
            val e = WidgetCache.get(context, stop)
            e == null || now - e.updatedAt > 4L * 60L * 1000L
        }
    }

    /** Refresca solo si la caché está vieja (resume/onUpdate/worker). */
    fun refreshIfStale(context: Context, source: String): Boolean =
        if (cacheStale(context)) refreshBlocking(context, source) else false

    /**
     * Un solo refresco a la vez. v1.11: si el toque manual llega
     * mientras el servicio está refrescando, NO se descarta (antes
     * devolvía false y el ↻ parecía muerto): queda encolado y se
     * ejecuta justo después, con datos pedidos tras el toque.
     */
    fun refreshBlocking(
        context: Context, source: String = "worker",
        forceQueue: Boolean = false
    ): Boolean {
        synchronized(lock) {
            if (running) {
                if (forceQueue) pendingSource = source
                return false
            }
            running = true
        }
        var current = source
        try {
            while (true) {
                val result = refreshLocked(context, current)
                synchronized(lock) {
                    val next = pendingSource
                    pendingSource = null
                    if (next == null) {
                        running = false
                        return result
                    }
                    current = next
                }
            }
        } catch (e: Exception) {
            synchronized(lock) {
                running = false; pendingSource = null
            }
            throw e
        }
    }

    private fun refreshLocked(context: Context, source: String): Boolean {
        WidgetCache.recordAttempt(context, source)
        var anyError = false
        var lastError: String? = null
        repeat(2) {
            val stops = FavoritesStore(context).widgetStops()
            if (stops.isEmpty()) {
                WidgetRenderer.renderAll(context, force = true)
                WidgetCache.recordResult(context, true, null)
                return anyError
            }
            anyError = refreshStops(context, stops)
            // v1.13: registrar el éxito ANTES del render final. Antes
            // se renderizaba primero y el renderer veía tapAt >
            // lastSuccessAt, pintaba «actualizando…» con los datos
            // nuevos y nadie volvía a pintar la hora hasta el ciclo
            // siguiente: widget «clavado» pese a refresco OK.
            WidgetCache.recordResult(
                context, !anyError,
                if (anyError) "Alguna parada no respondió" else null
            )
            // v1.18 (bug señalado por Gemini): force=true SIEMPRE en
            // el render tras la red. Antes iba con force=false salvo
            // toque manual, y el throttle de 45 s de WidgetSendPolicy
            // lo descartaba: requestUpdate()/onEnabled() acababan de
            // pintar la caché vieja (lastSentAt=ahora) y 1-3 s después
            // este render con los datos recién descargados caía en el
            // throttle y se perdía en silencio. No genera tormenta:
            // refreshLocked solo corre tras una petición de red real
            // (alarma 5 min, worker 15 min, toque, app con caché vieja).
            WidgetRenderer.renderAll(context, force = true)
            val now = FavoritesStore(context).widgetStops()
            if (now.map { "${it.type}-${it.id}" } ==
                stops.map { "${it.type}-${it.id}" }
            ) {
                return anyError
            }
        }
        WidgetCache.recordResult(
            context, !anyError,
            if (anyError) "Alguna parada no respondió" else null
        )
        return anyError
    }

    private fun refreshStops(context: Context, stops: List<Stop>): Boolean {
        val anyError = AtomicBoolean(false)
        val latch = CountDownLatch(stops.size)
        stops.forEach { stop ->
            Thread {
                try {
                    val arrivals = TranziApi.arrivalsBlocking(
                        stop, connectTimeoutMs = 3_000, readTimeoutMs = 4_000
                    )
                    WidgetCache.put(context, stop, arrivals)
                } catch (e: Exception) {
                    anyError.set(true)
                    // Conserva las llegadas anteriores si las hay; marca error.
                    val previous = WidgetCache.get(context, stop)
                    WidgetCache.put(
                        context, stop,
                        previous?.arrivals ?: emptyList(), error = true
                    )
                } finally {
                    latch.countDown()
                }
            }.start()
        }
        // Presupuesto del broadcast (~10 s) con margen.
        latch.await(8, TimeUnit.SECONDS)
        return anyError.get()
    }
}

class TranziWidgetWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        // v1.15: si el worker llega a correr, revive la cadena de
        // alarmas (si un disparo se pierde en HyperOS, la cadena
        // moría y el widget solo actualizaba la primera vez).
        TranziWidgetProvider.scheduleAlarm(applicationContext)
        val anyError = WidgetRefresh.refreshIfStale(applicationContext, "worker")
        return if (anyError && runAttemptCount < 2) {
            Result.retry()
        } else {
            Result.success()
        }
    }

    companion object {
            private const val UNIQUE_PERIODIC = "tranzi-widget-periodic"

        private val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        /** Refresco periódico cada 15 min (mínimo de WorkManager). */
        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<TranziWidgetWorker>(
                15, TimeUnit.MINUTES
            ).setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
                .build()
            // KEEP, no UPDATE: reprogramar en cada onUpdate (cada 30 min
            // por updatePeriodMillis) podía empujar el siguiente ciclo.
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request
            )
        }

        fun cancelPeriodic(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_PERIODIC)
        }
    }
}
