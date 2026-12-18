package eu.ofab.tranzi.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import eu.ofab.tranzi.data.TranziApi
import kotlinx.coroutines.CancellationException
import eu.ofab.tranzi.routing.LiveAdjust
import eu.ofab.tranzi.routing.Raptor
import eu.ofab.tranzi.routing.RouteGeometry
import eu.ofab.tranzi.routing.RoutingData
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

/** Caché de geometrías de línea por proceso (línea+tipo+destino). */
private object GeometryCache {
    val map = mutableMapOf<String, List<RouteGeometry.LatLng>>()
}

/**
 * Geometría de cada tramo en vehículo de una ruta: /api/line_geometry
 * recortada entre subida y bajada; sin red, secuencia de paradas del
 * patrón GTFS.
 */
suspend fun fetchLegGeometries(
    data: RoutingData,
    adjusted: LiveAdjust.AdjustedJourney
): Map<Int, List<RouteGeometry.LatLng>> {
    val result = mutableMapOf<Int, List<RouteGeometry.LatLng>>()
    adjusted.legs.forEachIndexed { index, adjustedLeg ->
        val leg = adjustedLeg.leg
        if (leg.kind != Raptor.LegKind.RIDE) return@forEachIndexed
        val route = data.routes[leg.routeIdx]
        val from = RouteGeometry.stopLatLng(data, leg.fromStop)
        val to = RouteGeometry.stopLatLng(data, leg.toStop)
        val type = if (route.mode == RoutingData.MODE_BUS) "bus" else "metro"
        val cacheKey = "$type|${route.shortName}|${leg.headsign}"
        val full = GeometryCache.map[cacheKey] ?: try {
            val fetched = TranziApi.lineGeometry(
                line = route.shortName,
                type = type,
                destination = leg.headsign,
                stopId = data.stops[leg.fromStop].gtfsId
            ).map { RouteGeometry.LatLng(it.first, it.second) }
            if (fetched.size >= 2) GeometryCache.map[cacheKey] = fetched
            fetched
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        result[index] = if (full.size >= 2) {
            RouteGeometry.clipLine(full, from, to)
        } else {
            RouteGeometry.patternSegment(data, leg)
        }
    }
    return result
}

/**
 * Dibuja una ruta sobre el mapa principal (sustituye las paradas):
 * polilínea por tramo con el color oficial de la línea, tramos a pie en
 * gris discontinuo y marcadores de origen, transbordos y destino.
 * Devuelve los puntos para encuadrar.
 */
fun drawRouteOnMap(
    context: Context,
    mapView: MapView,
    data: RoutingData,
    adjusted: LiveAdjust.AdjustedJourney,
    legGeometries: Map<Int, List<RouteGeometry.LatLng>>,
    originPoint: RouteGeometry.LatLng?,
    destinationPoint: RouteGeometry.LatLng?
): List<GeoPoint> {
    mapView.overlays.clear()
    mapView.overlays.add(CopyrightOverlay(context))
    val allPoints = mutableListOf<GeoPoint>()

    fun pointOf(stopIdx: Int): GeoPoint? =
        stopIdx.takeIf { it >= 0 }?.let {
            val s = data.stops[it]
            GeoPoint(s.lat, s.lng)
        }

    // Extremos reales (lugar OSM / mi ubicación) si los hay.
    val originGeo = originPoint?.let { GeoPoint(it.lat, it.lng) }
        ?: adjusted.legs.firstOrNull()?.let { pointOf(it.leg.fromStop) }
    val destGeo = destinationPoint?.let { GeoPoint(it.lat, it.lng) }
        ?: adjusted.legs.lastOrNull()?.let { pointOf(it.leg.toStop) }

    adjusted.legs.forEachIndexed { index, adjustedLeg ->
        val leg = adjustedLeg.leg
        when (leg.kind) {
            Raptor.LegKind.WALK -> {
                val from = pointOf(leg.fromStop) ?: originGeo
                val to = pointOf(leg.toStop) ?: destGeo
                if (from != null && to != null) {
                    val line = Polyline(mapView).apply {
                        setPoints(listOf(from, to))
                        outlinePaint.color = 0xFF94A3B8.toInt()
                        outlinePaint.strokeWidth = 6f
                        outlinePaint.isAntiAlias = true
                        outlinePaint.pathEffect =
                            android.graphics.DashPathEffect(floatArrayOf(14f, 12f), 0f)
                    }
                    mapView.overlays.add(line)
                    allPoints.add(from); allPoints.add(to)
                }
            }
            Raptor.LegKind.RIDE -> {
                val route = data.routes[leg.routeIdx]
                val type = if (route.mode == RoutingData.MODE_BUS) "bus" else "metro"
                val points = (legGeometries[index]
                    ?: RouteGeometry.patternSegment(data, leg))
                    .map { GeoPoint(it.lat, it.lng) }
                if (points.size >= 2) {
                    // Halo blanco debajo para que el color oficial se lea
                    // sobre el mapa oscuro, como en la web.
                    val halo = Polyline(mapView).apply {
                        setPoints(points)
                        outlinePaint.color = 0xCCFFFFFF.toInt()
                        outlinePaint.strokeWidth = 13f
                        outlinePaint.isAntiAlias = true
                        outlinePaint.strokeCap = Paint.Cap.ROUND
                        outlinePaint.strokeJoin = Paint.Join.ROUND
                    }
                    val line = Polyline(mapView).apply {
                        setPoints(points)
                        outlinePaint.color =
                            LineColors.argb(route.shortName, type, route.colorRgb).toInt()
                        outlinePaint.strokeWidth = 9f
                        outlinePaint.isAntiAlias = true
                        outlinePaint.strokeCap = Paint.Cap.ROUND
                        outlinePaint.strokeJoin = Paint.Join.ROUND
                    }
                    mapView.overlays.add(halo)
                    mapView.overlays.add(line)
                    allPoints.addAll(points)
                }
            }
        }
    }

    // Marcadores: origen verde, destino rojo, transbordos blancos con borde.
    fun addMarker(point: GeoPoint?, colorArgb: Int, radiusDp: Float, title: String) {
        if (point == null) return
        val marker = Marker(mapView).apply {
            position = point
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            icon = routeDotIcon(context, colorArgb, radiusDp)
            this.title = title
            setOnMarkerClickListener { _, _ -> true }
        }
        mapView.overlays.add(marker)
        allPoints.add(point)
    }
    addMarker(originGeo, 0xFF10B981.toInt(), 9f, "Origen")
    adjusted.legs.drop(1).forEach { adjustedLeg ->
        if (adjustedLeg.leg.kind == Raptor.LegKind.RIDE) {
            addMarker(
                pointOf(adjustedLeg.leg.fromStop), 0xFFFFFFFF.toInt(), 7f,
                data.stops[adjustedLeg.leg.fromStop].name
            )
        }
    }
    addMarker(destGeo, 0xFFEF4444.toInt(), 9f, "Destino")

    mapView.invalidate()
    return allPoints
}

/** Encuadra el mapa principal sobre los puntos de una ruta dibujada. */
fun fitMapToPoints(mapView: MapView, points: List<GeoPoint>) {
    if (points.isEmpty()) return
    val box = BoundingBox.fromGeoPoints(points)
    mapView.post {
        try {
            mapView.zoomToBoundingBox(box.increaseByScale(1.25f), false, 120)
        } catch (e: Exception) {
            mapView.controller.setCenter(box.centerWithDateLine)
            mapView.controller.setZoom(14.0)
        }
    }
}

fun routeDotIcon(context: Context, colorArgb: Int, radiusDp: Float): Drawable {
    val density = context.resources.displayMetrics.density
    val size = (radiusDp * 2 * density + 8 * density).toInt()
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val center = size / 2f
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorArgb
        style = Paint.Style.FILL
    }
    canvas.drawCircle(center, center, radiusDp * density, fill)
    val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (colorArgb == 0xFFFFFFFF.toInt()) 0xFF0F172A.toInt()
        else 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    canvas.drawCircle(center, center, radiusDp * density, border)
    return BitmapDrawable(context.resources, bmp)
}
