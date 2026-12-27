package eu.ofab.tranzi.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay

/**
 * Anel pulsante do marcador selecionado (v1.26): expande e desvanece
 * na(s) cor(es) do(s) operador(es), segmentado num grupo misto como
 * o anel estático. Só o selecionado anima — o resto dos marcadores
 * continua bitmap estático por performance (osmdroid). Com reduced
 * motion desenha apenas um anel fixo, sem ciclo de repintura.
 */
class SelectionPulseOverlay(context: Context) : Overlay() {

    private val density = context.resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density

    /** Ponto selecionado; null esconde o anel. */
    @Volatile
    var point: GeoPoint? = null

    /** Cores ARGB dos segmentos (1 = paragem, várias = grupo misto). */
    @Volatile
    var colors: List<Int> = listOf(0xFF3B82F6.toInt())

    /** Raio base em dp (16 paragem, 19 grupo misto). */
    @Volatile
    var baseRadiusDp: Float = 16f

    @Volatile
    var reducedMotion: Boolean = false

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        val target = point ?: return
        val pixel = Point()
        mapView.projection.toPixels(target, pixel)
        val cx = pixel.x.toFloat()
        val cy = pixel.y.toFloat()

        if (reducedMotion) {
            drawRing(canvas, cx, cy, dp(baseRadiusDp + 5f), alpha = 140)
            return
        }
        // Dois anéis desfasados, ciclo de 1,6 s.
        val now = System.currentTimeMillis()
        for (offset in listOf(0L, 800L)) {
            val phase = ((now + offset) % 1_600L) / 1_600f
            val radius = dp(baseRadiusDp + 4f + 20f * phase)
            val alpha = ((1f - phase) * 170).toInt()
            drawRing(canvas, cx, cy, radius, alpha)
        }
        mapView.postInvalidateDelayed(50)
    }

    private fun drawRing(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        alpha: Int
    ) {
        val oval = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
        val segmentColors = colors.ifEmpty { listOf(0xFF3B82F6.toInt()) }
        if (segmentColors.size == 1) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = segmentColors.first()
                this.alpha = alpha
                style = Paint.Style.STROKE
                strokeWidth = dp(2.5f)
            }
            canvas.drawCircle(cx, cy, radius, paint)
        } else {
            val sweep = 360f / segmentColors.size
            segmentColors.forEachIndexed { index, color ->
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    this.alpha = alpha
                    style = Paint.Style.STROKE
                    strokeWidth = dp(2.5f)
                }
                canvas.drawArc(oval, -90f + index * sweep, sweep, false, paint)
            }
        }
    }
}
