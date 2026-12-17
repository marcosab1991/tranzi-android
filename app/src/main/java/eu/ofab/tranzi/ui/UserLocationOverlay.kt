package eu.ofab.tranzi.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.view.Surface
import android.view.WindowManager
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Normaliza un rumbo a [0, 360). */
internal fun normalizeDegrees(degrees: Float): Float {
    var d = degrees % 360f
    if (d < 0f) d += 360f
    return d
}

/**
 * Suaviza el rumbo de la brújula por la vía circular (350° -> 10°
 * pasa por 0°, no da la vuelta larga).
 */
internal fun smoothAzimuth(previous: Float?, next: Float, alpha: Float = 0.18f): Float {
    val target = normalizeDegrees(next)
    if (previous == null) return target
    val prevRad = Math.toRadians(previous.toDouble())
    val nextRad = Math.toRadians(target.toDouble())
    val x = (1 - alpha) * cos(prevRad) + alpha * cos(nextRad)
    val y = (1 - alpha) * sin(prevRad) + alpha * sin(nextRad)
    return normalizeDegrees(Math.toDegrees(atan2(y, x)).toFloat())
}

/**
 * Indicador de posición como la PWA (punto con borde blanco y glow,
 * aquí azul tipo Google Maps) en vez de la flecha gigante de osmdroid,
 * con halo pulsante y cono de orientación translúcido que gira con
 * la brújula del dispositivo.
 */
class UserLocationOverlay(private val context: Context) :
    Overlay(), SensorEventListener, LocationListener {

    private val density = context.resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density

    @Volatile
    private var location: Location? = null

    @Volatile
    private var azimuth: Float? = null

    private var mapView: MapView? = null
    private var enabled = false

    private val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private var gravity: FloatArray? = null
    private var geomagnetic: FloatArray? = null

    fun lastLocation(): Location? = location

    /** Aviso de cada fix (v1.16: centrar al primer fix si se pidió). */
    var onLocation: ((Location) -> Unit)? = null

    fun enable(map: MapView) {
        mapView = map
        if (enabled) return
        enabled = true

        // Semilla con la última posición conocida para pintar al instante.
        try {
            location = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                ?: location
            for (provider in listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER
            )) {
                try {
                    locationManager.requestLocationUpdates(provider, 2_000L, 2f, this)
                } catch (_: IllegalArgumentException) {
                    // Proveedor no disponible en este dispositivo.
                }
            }
        } catch (_: SecurityException) {
            // Sin permiso: no se pinta nada.
        }

        val rotationVector = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (rotationVector != null) {
            sensorManager.registerListener(this, rotationVector, SensorManager.SENSOR_DELAY_UI)
        } else {
            sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
            }
            sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.let {
                sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
            }
        }
        map.invalidate()
    }

    fun disable() {
        if (!enabled) return
        enabled = false
        try {
            locationManager.removeUpdates(this)
        } catch (_: SecurityException) {
        }
        sensorManager.unregisterListener(this)
    }

    override fun onDetach(mapView: MapView?) {
        disable()
        super.onDetach(mapView)
    }

    // --- Ubicación -------------------------------------------------------

    override fun onLocationChanged(loc: Location) {
        location = loc
        onLocation?.invoke(loc)
        mapView?.invalidate()
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit

    // --- Brújula ----------------------------------------------------------

    override fun onSensorChanged(event: SensorEvent) {
        val matrix = FloatArray(9)
        val ok = when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(matrix, event.values)
                true
            }
            Sensor.TYPE_ACCELEROMETER -> {
                gravity = event.values.clone()
                rotationFromGravityAndMagnetic(matrix)
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                geomagnetic = event.values.clone()
                rotationFromGravityAndMagnetic(matrix)
            }
            else -> false
        }
        if (!ok) return

        // Compensa la rotación de la pantalla para que el cono apunte
        // hacia donde mira el borde superior del dispositivo.
        @Suppress("DEPRECATION")
        val displayRotation = try {
            (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
                .defaultDisplay.rotation
        } catch (_: Exception) {
            Surface.ROTATION_0
        }
        val remapped = FloatArray(9)
        val (axisX, axisY) = when (displayRotation) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        SensorManager.remapCoordinateSystem(matrix, axisX, axisY, remapped)
        val orientation = FloatArray(3)
        SensorManager.getOrientation(remapped, orientation)
        val degrees = Math.toDegrees(orientation[0].toDouble()).toFloat()
        val smoothed = smoothAzimuth(azimuth, degrees)
        // Evita repintar por ruido mínimo del sensor.
        val previous = azimuth
        azimuth = smoothed
        if (previous == null || angularDistance(previous, smoothed) > 0.5f) {
            mapView?.invalidate()
        }
    }

    private fun rotationFromGravityAndMagnetic(matrix: FloatArray): Boolean {
        val g = gravity ?: return false
        val m = geomagnetic ?: return false
        return SensorManager.getRotationMatrix(matrix, null, g, m)
    }

    private fun angularDistance(a: Float, b: Float): Float {
        val diff = kotlin.math.abs(normalizeDegrees(a) - normalizeDegrees(b)) % 360f
        return if (diff > 180f) 360f - diff else diff
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    // --- Dibujo -----------------------------------------------------------

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        val loc = location ?: return
        val point = Point()
        mapView.projection.toPixels(GeoPoint(loc.latitude, loc.longitude), point)
        val cx = point.x.toFloat()
        val cy = point.y.toFloat()

        drawOrientationCone(canvas, mapView, cx, cy)
        drawPulseHalo(canvas, cx, cy)
        drawDot(canvas, cx, cy)

        // Mantén vivo el pulso mientras el indicador esté en pantalla.
        if (enabled) mapView.postInvalidateDelayed(60)
    }

    private fun drawOrientationCone(canvas: Canvas, mapView: MapView, cx: Float, cy: Float) {
        val heading = azimuth ?: return
        val radius = dp(78f)
        canvas.save()
        canvas.rotate(heading - mapView.mapOrientation, cx, cy)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(0x663B82F6, 0x2E3B82F6, 0x003B82F6),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        val rect = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
        val path = Path().apply {
            moveTo(cx, cy)
            arcTo(rect, -90f - CONE_HALF_ANGLE, CONE_HALF_ANGLE * 2f)
            close()
        }
        canvas.drawPath(path, paint)
        canvas.restore()
    }

    private fun drawPulseHalo(canvas: Canvas, cx: Float, cy: Float) {
        // Halo fijo suave, como el box-shadow del punto en la PWA.
        val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFF3B82F6.toInt()
            alpha = 36
        }
        canvas.drawCircle(cx, cy, dp(19f), halo)

        // Anillo pulsante de 2 s, como la animación .pulse de la web.
        val phase = (System.currentTimeMillis() % 2_000L) / 2_000f
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(2f)
            color = 0xFF3B82F6.toInt()
            alpha = ((1f - phase) * 110).toInt()
        }
        canvas.drawCircle(cx, cy, dp(13f + 17f * phase), ring)
    }

    private fun drawDot(canvas: Canvas, cx: Float, cy: Float) {
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFF000000.toInt()
            alpha = 70
        }
        canvas.drawCircle(cx, cy + dp(1.5f), dp(10.5f), shadow)

        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFFFFFFFF.toInt()
        }
        canvas.drawCircle(cx, cy, dp(10.5f), border)

        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFF3B82F6.toInt()
        }
        canvas.drawCircle(cx, cy, dp(7.5f), fill)
    }

    private companion object {
        const val CONE_HALF_ANGLE = 32f
    }
}
