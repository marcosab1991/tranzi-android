package eu.ofab.tranzi.widget

/**
 * v1.16: cuándo merece la pena mandar un updateAppWidget.
 *
 * Auditoría: el widget recibía updates desde 5 vías (onUpdate por id,
 * resume de la app, toque ↻ con render inicial+final, WorkManager
 * one-time REPLACE y alarma), cada una con su render. En HyperOS los
 * updates en ráfaga se coalescen/descartan y el widget quedaba con
 * uno viejo (#28 enviado, #5 aplicado). Regla única y persistente:
 *  - force (toque ↻): siempre, es la respuesta al usuario;
 *  - contenido idéntico al último envío: nunca;
 *  - último envío hace <45 s: no, espera al siguiente ciclo.
 */
object WidgetSendPolicy {
    const val MIN_INTERVAL_MS = 45_000L

    fun shouldSend(
        force: Boolean,
        hash: Int,
        lastHash: Int,
        nowMs: Long,
        lastSentAtMs: Long
    ): Boolean {
        if (force) return true
        if (hash == lastHash) return false
        if (lastSentAtMs > 0 && nowMs - lastSentAtMs < MIN_INTERVAL_MS) return false
        return true
    }
}
