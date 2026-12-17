package eu.ofab.tranzi.widget

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.WindowManager

/**
 * Trampolín del botón ↻ del widget (v1.12) y corrección v1.15.
 *
 * v1.14: tocar ↻ «cerraba la aplicación» y el widget solo actualizaba
 * la primera vez. Causas:
 *  - launchMode=singleInstance + finishOnTaskLaunch + FLAG_ACTIVITY_
 *    CLEAR_TOP en el PendingIntent: al lanzar el trampolín, Android
 *    limpiaba la tarea de MainActivity (la app desaparecía / se
 *    cerraba). Ahora: singleTop, taskAffinity="" (tarea propia,
 *    separada de la app) y sin CLEAR_TOP.
 *  - finish() inmediato tras lanzar un hilo daemon: sin servicio en
 *    primer plano (eliminado en v1.14) HyperOS mataba el proceso en
 *    cuanto la actividad transparente se cerraba, antes de que la red
 *    respondiera. Ahora la actividad se queda viva (transparente,
 *    fuera de recientes) hasta que el refresco termina y solo entonces
 *    se cierra: el proceso está en primer plano mientras refresca.
 *  - Todo en runCatching: un fallo aquí nunca debe tumbar la app.
 */
class WidgetTapActivity : Activity() {
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // v1.17: barras transparentes y ventana tras ellas. Con solo
        // Theme.Translucent, HyperOS pintaba barras negras arriba y
        // abajo mientras el trampolín esperaba la red (captura 22:57).
        runCatching {
            window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
        if (started) return
        started = true
        val ctx = applicationContext
        runCatching { WidgetCache.recordTap(ctx) }
        runCatching { TranziWidgetProvider.scheduleAlarm(ctx) }
        // v1.17: feedback inmediato «actualizando…» (1 render force)
        // y render final tras la red. v1.16 quitó el inicial por la
        // tormenta, pero sin él el toque parecía muerto durante los
        // segundos de red (widget «igual», captura 22:57 con 22:55).
        // Ahora es el único camino: 2 envíos separados por la red.
        runCatching { WidgetRenderer.renderAll(ctx, force = true) }
        Thread {
            try {
                runCatching {
                    WidgetRefresh.refreshBlocking(
                        ctx, "toque ↻", forceQueue = true
                    )
                }
            } finally {
                runOnUiThread { if (!isFinishing && !isDestroyed) finish() }
            }
        }.apply { isDaemon = true; name = "tranzi-widget-tap"; start() }
    }
}
