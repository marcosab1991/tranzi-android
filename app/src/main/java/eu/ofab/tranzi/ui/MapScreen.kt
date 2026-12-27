package eu.ofab.tranzi.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.location.LocationManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import eu.ofab.tranzi.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import eu.ofab.tranzi.data.Arrival
import eu.ofab.tranzi.data.FavoritesStore
import eu.ofab.tranzi.data.Stop
import eu.ofab.tranzi.data.RecentStopsStore
import eu.ofab.tranzi.data.TranziApi
import eu.ofab.tranzi.routing.LiveAdjust
import eu.ofab.tranzi.routing.RouteGeometry
import eu.ofab.tranzi.routing.RoutingData
import eu.ofab.tranzi.widget.TranziWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.events.MapEventsReceiver
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow

private val VALENCIA = GeoPoint(39.4699, -0.3763)
private const val MIN_ZOOM_FOR_STOPS = 14.0
/** Zoom calle al centrar en mi ubicación o en el destino.
 * v1.16: 18, no 17 (z17 abarcaba ~430 m, barrio entero).
 * v1.19: 19. widget OK pero zoom aún lejos frente a
 * Google Maps, que centra mucho más cerca; z19 abarca ~107 m.
 * z20 no: los tiles OSM llegan a 19 y se pixelaría. */
internal const val CLOSE_ZOOM = 19.0

/** ¿El zoom aplicado quedó lejos del objetivo y hay que reintentar? */
internal fun zoomNeedsRetry(actual: Double, target: Double): Boolean =
    actual < target - 0.1
private const val MAX_MARKERS = 350

/**
 * Vista principal, flujo tipo Google Maps: todo pasa en este mapa.
 * Buscar parada o lugar OSM arriba, el mapa centra en el destino con un
 * pin para confirmarlo visualmente, «Cómo llegar» sugiere rutas (RAPTOR
 * local + ajuste en vivo) dibujadas en este mismo mapa, con hoja inferior
 * de tarjetas seleccionables que redibujan la ruta elegida. Sin destino,
 * paradas del rectángulo visible vía /api/stops y tarjeta de llegadas al
 * tocar una.
 */
@Composable
fun MapScreen(
    store: FavoritesStore,
    favoritesVersion: Int,
    onFavoritesChanged: () -> Unit,
    onOpenDetail: (Stop) -> Unit,
    initialCenter: GeoPoint?,
    initialZoom: Double,
    onCameraChanged: (GeoPoint, Double) -> Unit,
    pendingDestination: Stop? = null,
    onPendingDestinationConsumed: () -> Unit = {},
    onOpenFavorites: () -> Unit = {}
) {
    var currentZoom by remember { mutableStateOf(initialZoom) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    fun hideKeyboard() {
        keyboard?.hide()
        focusManager.clearFocus()
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var stops by remember { mutableStateOf<List<Stop>>(emptyList()) }
    var loadingStops by remember { mutableStateOf(false) }
    var mapError by remember { mutableStateOf<String?>(null) }
    var zoomHint by remember { mutableStateOf(false) }
    var selectedStop by remember { mutableStateOf<Stop?>(null) }
    // Grupo de paragens sobrepostas (círculo misto) selecionado.
    // Invariante: selectedStop XOR selectedCluster (nunca os dois),
    // para a folha inferior mostrar sempre a seleção atual.
    var selectedCluster by remember { mutableStateOf<List<Stop>?>(null) }
    var loadJob by remember { mutableStateOf<Job?>(null) }
    // Folha inferior (v1.26): altura estável atual e pedido de fecho
    // animado (botão voltar fecha com animação, não de repente).
    var sheetAnchor by remember { mutableStateOf(SheetAnchor.Half) }
    var sheetDismissRequest by remember { mutableStateOf(0) }
    var sheetCollapseRequest by remember { mutableStateOf(0) }
    val reducedMotion = LocalReducedMotion.current

    // Destino elegido (parada o lugar OSM) y modo ruta sobre este mapa.
    var routingData by remember { mutableStateOf<RoutingData?>(null) }
    var raptor by remember { mutableStateOf<eu.ofab.tranzi.routing.Raptor?>(null) }
    var destination by remember { mutableStateOf<PlaceChoice?>(null) }
    var destinationLabel by remember { mutableStateOf<String?>(null) }
    var routeMode by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf<PlaceChoice?>(null) }
    var journeys by remember {
        mutableStateOf<List<LiveAdjust.AdjustedJourney>>(emptyList())
    }
    var selectedJourney by remember { mutableStateOf(0) }
    var searchingRoute by remember { mutableStateOf(false) }
    var routeMessage by remember { mutableStateOf<String?>(null) }
    // Panel origen/destino plegado por defecto (resumen compacto) y hoja
    // de rutas colapsable: el mapa con la ruta debe verse.
    var routePanelExpanded by remember { mutableStateOf(false) }
    var routeSheetExpanded by remember { mutableStateOf(true) }
    var legGeometries by remember {
        mutableStateOf<Map<Int, List<RouteGeometry.LatLng>>>(emptyMap())
    }
    var routeJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(Unit) {
        try {
            val (d, r) = RoutingHolder.load(context)
            routingData = d
            raptor = r
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            routeMessage = "No se pudieron cargar los horarios locales: ${e.message}"
        }
    }

    val mapView = remember {
        Configuration.getInstance().apply {
            load(context, context.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
            userAgentValue = context.packageName
        }
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            // Mapa oscuro como la PWA: filter invert+hue-rotate sobre los tiles.
            overlayManager.tilesOverlay.setColorFilter(
                ColorMatrixColorFilter(
                    ColorMatrix(
                        floatArrayOf(
                            0.491f, -1.223f, -0.123f, 0f, 230.8f,
                            -0.364f, -0.368f, -0.123f, 0f, 230.8f,
                            -0.364f, -1.223f, 0.732f, 0f, 230.8f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            )
            setMultiTouchControls(true)
            setBuiltInZoomControls(false)
            minZoomLevel = 10.0
            maxZoomLevel = 19.0
            controller.setZoom(initialZoom)
            controller.setCenter(initialCenter ?: VALENCIA)
        }
    }
    // Punto azul con pulso y cono de orientación, como la web/Google Maps
    // (sustituye la flecha gigante por defecto de osmdroid).
    val myLocation = remember { UserLocationOverlay(context) }
    // Anel pulsante do marcador selecionado (só ele anima).
    val selectionPulse = remember { SelectionPulseOverlay(context) }
    selectionPulse.reducedMotion = reducedMotion
    val copyright = remember { CopyrightOverlay(context) }
    // Tocar no mapa (fora de marcadores/folha) recolhe a folha para
    // «espreitar» e esconde o teclado da pesquisa.
    val mapEvents = remember {
        MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
                hideKeyboard()
                if (!routeMode &&
                    (destination != null || selectedCluster != null) &&
                    sheetAnchor != SheetAnchor.Peek
                ) {
                    sheetCollapseRequest++
                }
                return false
            }

            override fun longPressHelper(p: GeoPoint?): Boolean = false
        })
    }
    val markerIcons = remember { mutableMapOf<String, Drawable>() }

    /**
     * Centrar cerca (zoom 17) de forma determinista, sin animador:
     * animateTo() de osmdroid encola la llamada si aún no hay layout
     * (ReplayController) y su ValueAnimator se cancela con cualquier
     * otra animación/toque, dejando el mapa lejos (capturas v1.6/v1.7:
     * barrio entero al buscar destino). post{} espera al layout y
     * setCenter+setZoom síncronos garantizan el zoom al instante.
     */
    /**
     * Centro do mapa deslocado para sul, para a paragem ficar visível
     * acima da folha (padrão Wolt: folha e câmara movem-se juntas).
     * Cálculo determinístico por metros/pixel, sem depender da
     * projeção ainda por desenhar.
     */
    fun centerAboveSheet(point: GeoPoint, anchor: SheetAnchor, zoom: Double): GeoPoint {
        val heightPx = mapView.height
        if (heightPx <= 0 || anchor == SheetAnchor.Peek) return point
        val density = context.resources.displayMetrics.density
        val sheetFraction = when (anchor) {
            SheetAnchor.Peek -> 0f
            SheetAnchor.Half -> 0.54f
            SheetAnchor.Expanded -> 0.92f
        }
        val visiblePx = heightPx * (1f - sheetFraction)
        // Alvo: meio da zona visível, mas nunca debaixo da barra de
        // pesquisa (~120 dp do topo) quando a folha está expandida.
        val targetY = maxOf(visiblePx / 2f, 120f * density)
        val dyPx = heightPx / 2f - targetY
        if (dyPx <= 0f) return point
        val metersPerPixel = 156543.03392 *
            cos(Math.toRadians(point.latitude)) / 2.0.pow(zoom)
        val dLat = dyPx * metersPerPixel / 111_320.0
        return GeoPoint(point.latitude - dLat, point.longitude)
    }

    /** Reenquadra a seleção quando a folha muda de altura estável. */
    fun offsetMapForSheet(anchor: SheetAnchor) {
        val point = when {
            selectedCluster != null -> selectedCluster!!.first()
                .let { GeoPoint(it.lat, it.lng) }
            selectedStop != null -> selectedStop!!
                .let { GeoPoint(it.lat, it.lng) }
            destination != null -> destination!!
                .let { GeoPoint(it.lat, it.lng) }
            else -> return
        }
        val target = centerAboveSheet(point, anchor, mapView.zoomLevelDouble)
        mapView.post {
            if (reducedMotion) {
                mapView.controller.setCenter(target)
            } else {
                mapView.controller.animateTo(
                    target, mapView.zoomLevelDouble, 350L
                )
            }
            mapView.invalidate()
        }
    }

    fun centerClose(
        point: GeoPoint,
        zoom: Double = CLOSE_ZOOM,
        sheetAnchor: SheetAnchor? = SheetAnchor.Half
    ) {
        // v1.16: zoom ANTES que centro. setZoomLevel() de osmdroid
        // preserva el centro actual de la proyección y reescribe el
        // centro esperado: con setCenter+setZoom el zoom se aplicaba
        // sobre el centro anterior. Y verificación con reintento:
        // si tras el post el zoom real no es el objetivo (layout aún
        // sin hacer, animación rival), se re-aplica una vez.
        fun apply() {
            mapView.controller.stopAnimation(false)
            mapView.controller.setZoom(zoom)
            mapView.controller.setCenter(
                if (sheetAnchor != null) centerAboveSheet(point, sheetAnchor, zoom)
                else point
            )
            currentZoom = mapView.zoomLevelDouble
            mapView.invalidate()
        }
        mapView.post {
            apply()
            if (zoomNeedsRetry(mapView.zoomLevelDouble, zoom)) {
                mapView.postDelayed({ apply() }, 350)
            }
        }
    }

    fun iconFor(type: String): Drawable = markerIcons.getOrPut(type) {
        // Puntos como la PWA (.bus-dot/.metro-dot: 16px, borde blanco y
        // glow), un poco más grandes y en dp para que se vean en pantallas
        // de alta densidad. Metro como createMetroIcon(): blanco con
        // borde rojo grueso.
        val density = context.resources.displayMetrics.density
        fun dp(v: Float) = v * density
        val size = dp(48f).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val center = size / 2f
        val modeColor = when (type) {
            "bus" -> 0xFFEF4444.toInt()
            "metro", "tmb_metro" -> 0xFFEF4444.toInt()
            "tmb_bus" -> 0xFFE2001A.toInt()
            "tram", "tram_alicante" -> 0xFFF97316.toInt()
            "metrobus" -> 0xFFFFB81C.toInt()
            else -> 0xFF3B82F6.toInt()
        }
        val isMetro = type == "metro" || type == "tmb_metro"
        // Glow suave en capas, como el box-shadow de la web.
        for ((radiusDp, alpha) in listOf(20f to 26, 16f to 42, 12.5f to 64)) {
            val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = modeColor
                this.alpha = alpha
                style = Paint.Style.FILL
            }
            canvas.drawCircle(center, center, dp(radiusDp), glow)
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isMetro) 0xFFFFFFFF.toInt() else modeColor
            style = Paint.Style.FILL
        }
        canvas.drawCircle(center, center, dp(9f), fill)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isMetro) modeColor else 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = dp(if (isMetro) 3f else 2.5f)
        }
        canvas.drawCircle(center, center, dp(9f), border)
        if (isMetro) {
            // Núcleo rojo para que se lea como estación, no como hueco.
            val core = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = modeColor
                style = Paint.Style.FILL
            }
            canvas.drawCircle(center, center, dp(3.5f), core)
        }
        BitmapDrawable(context.resources, bmp)
    }

    /**
     * Círculo misto de paragens agrupadas, como a PWA: dividido pelas
     * cores dos operadores (2 cores = metades diagonais a 135°, como o
     * linear-gradient da web; mais operadores = mais segmentos).
     * Um pouco maior que o ponto normal (20 vs 16 na PWA) e com borde
     * vermelho se houver metro (segmento branco), igual à web.
     */
    fun iconForCluster(colors: List<Int>): Drawable =
        markerIcons.getOrPut("cluster-" + colors.joinToString("-")) {
            val density = context.resources.displayMetrics.density
            fun dp(v: Float) = v * density
            val size = dp(52f).toInt()
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val center = size / 2f
            val radius = dp(11f)
            // Glow suave com a primeira cor, como o box-shadow da web.
            for ((radiusDp, alpha) in listOf(22f to 26, 18f to 42, 14.5f to 64)) {
                val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = colors.first()
                    this.alpha = alpha
                    style = Paint.Style.FILL
                }
                canvas.drawCircle(center, center, dp(radiusDp), glow)
            }
            val oval = android.graphics.RectF(
                center - radius, center - radius, center + radius, center + radius
            )
            if (colors.size == 2) {
                // Metades diagonais: 1ª cor em cima à esquerda, 2ª em
                // baixo à direita (linear-gradient(135deg, c1 50%, c2 50%)).
                val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = colors[0]; style = Paint.Style.FILL
                }
                val p2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = colors[1]; style = Paint.Style.FILL
                }
                canvas.drawArc(oval, 135f, 180f, true, p1)
                canvas.drawArc(oval, -45f, 180f, true, p2)
            } else {
                val sweep = 360f / colors.size
                colors.forEachIndexed { index, color ->
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = color; style = Paint.Style.FILL
                    }
                    canvas.drawArc(oval, -90f + index * sweep, sweep, true, paint)
                }
            }
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                // Borde vermelho se houver metro (segmento branco), como a PWA.
                color = if (0xFFFFFFFF.toInt() in colors) {
                    0xFFEF4444.toInt()
                } else {
                    0xFFFFFFFF.toInt()
                }
                style = Paint.Style.STROKE
                strokeWidth = dp(2.5f)
            }
            canvas.drawCircle(center, center, radius, border)
            BitmapDrawable(context.resources, bmp)
        }

    /** Selecionar uma paragem individual (toque, seletor, pesquisa). */
    fun selectSingleStop(stop: Stop) {
        selectedCluster = null
        selectedStop = stop
        destination = resolveStopChoice(routingData, stop)
        destinationLabel = stop.typeLabel
        routeMode = false
        journeys = emptyList()
        centerClose(GeoPoint(stop.lat, stop.lng))
    }

    /**
     * Selecionar um grupo misto: limpa a paragem/destino anterior para
     * a folha passar a mostrar o grupo (antes, com destino ativo, a
     * folha do grupo nem aparecia e ficava a paragem anterior).
     */
    fun selectCluster(members: List<Stop>) {
        selectedStop = null
        destination = null
        destinationLabel = null
        selectedCluster = members
        routeMode = false
        journeys = emptyList()
        centerClose(GeoPoint(members.first().lat, members.first().lng))
    }

    /**
     * Anel/aro de seleção: círculo oco à volta do marcador. Num grupo
     * misto, segmentado pelas cores dos operadores e maior, para se
     * ler à volta do círculo misto.
     */
    fun iconForSelectionRing(colors: List<Int>, radiusDp: Float): Drawable =
        markerIcons.getOrPut("selection-ring-${colors.joinToString("-")}-$radiusDp") {
            val density = context.resources.displayMetrics.density
            fun dp(v: Float) = v * density
            val size = dp((radiusDp + 8f) * 2f).toInt()
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val center = size / 2f
            val radius = dp(radiusDp)
            // Halo branco sob o anel, para se ler sobre qualquer tile.
            val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                style = Paint.Style.STROKE
                strokeWidth = dp(5.5f)
            }
            canvas.drawCircle(center, center, radius, halo)
            val oval = android.graphics.RectF(
                center - radius, center - radius, center + radius, center + radius
            )
            if (colors.size == 1) {
                val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = colors.first()
                    style = Paint.Style.STROKE
                    strokeWidth = dp(3f)
                }
                canvas.drawCircle(center, center, radius, stroke)
            } else {
                val sweep = 360f / colors.size
                colors.forEachIndexed { index, color ->
                    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = color
                        style = Paint.Style.STROKE
                        strokeWidth = dp(3f)
                    }
                    canvas.drawArc(oval, -90f + index * sweep, sweep, false, stroke)
                }
            }
            BitmapDrawable(context.resources, bmp)
        }

    fun redrawMarkers() {
        if (routeMode) return // en modo ruta manda drawRouteOnMap
        mapView.overlays.clear()
        mapView.overlays.add(copyright)
        mapView.overlays.add(mapEvents)
        // Anel pulsante por baixo dos marcadores (v1.26).
        selectionPulse.point = null
        mapView.overlays.add(selectionPulse)
        // Paragens muito próximas agrupadas num círculo misto com as
        // cores dos operadores, como a PWA, em vez de marcadores
        // individuais sobrepostos.
        val clusters = clusterStops(stops)
        for (cluster in clusters) {
            val marker = Marker(mapView).apply {
                position = GeoPoint(cluster.lat, cluster.lng)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                icon = if (cluster.colors.size > 1) {
                    iconForCluster(cluster.colors)
                } else {
                    iconFor(cluster.members.first().type)
                }
                title = cluster.members.joinToString(" · ") { it.name }
                setOnMarkerClickListener { _, _ ->
                    if (cluster.isSingle) {
                        // Tocar una parada la convierte en destino a confirmar
                        // y acerca a calle (v1.16: antes no centraba ni
                        // acercaba, quedaba el zoom de barrio).
                        selectSingleStop(cluster.members.first())
                    } else {
                        // Grupo misto: selecionar o grupo inteiro; a folha
                        // mostra as chegadas agregadas de todas as paragens.
                        selectCluster(cluster.members)
                    }
                    true
                }
            }
            mapView.overlays.add(marker)
        }
        // Indicación de selección: anillo hueco alrededor del marcador
        // (antes un punto rojo macizo encima duplicaba/tapaba el marcador
        // en todos los operadores). En un grupo mixto el anillo va
        // alrededor del círculo mixto, segmentado por colores de
        // operador; también cuando la parada elegida por búsqueda,
        // favoritos o selector forma parte de un grupo visible.
        fun stopKey(stop: Stop) = "${stop.type}-${stop.id}"
        val group = selectedCluster
        val sel = selectedStop
        val ringCluster: StopCluster? = when {
            group != null -> clusters.firstOrNull { cluster ->
                cluster.members.any { member ->
                    group.any { stopKey(it) == stopKey(member) }
                }
            } ?: StopCluster(group)
            sel != null && destination != null -> clusters.firstOrNull { cluster ->
                !cluster.isSingle &&
                    cluster.members.any { stopKey(it) == stopKey(sel) }
            }
            else -> null
        }
        if (ringCluster != null) {
            // Metro: su color de segmento es blanco; en el anillo, rojo,
            // como el borde de su icono.
            val ringColors = ringCluster.colors.map { color ->
                if (color == 0xFFFFFFFF.toInt()) 0xFFEF4444.toInt() else color
            }.distinct()
            selectionPulse.point = GeoPoint(ringCluster.lat, ringCluster.lng)
            selectionPulse.colors = ringColors
            selectionPulse.baseRadiusDp = 19f
            val ring = Marker(mapView).apply {
                position = GeoPoint(ringCluster.lat, ringCluster.lng)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                icon = iconForSelectionRing(ringColors, 19f)
                title = ringCluster.members.joinToString(" · ") { it.name }
                setOnMarkerClickListener { _, _ ->
                    // Tocar el anillo de un grupo lo selecciona como grupo
                    // (p. ej. tras elegir una parada del grupo por búsqueda).
                    if (selectedCluster == null) {
                        selectCluster(ringCluster.members)
                    }
                    true
                }
            }
            mapView.overlays.add(ring)
        } else if (sel != null && destination != null) {
            val ringColor = when (sel.type) {
                "metro", "tmb_metro" -> 0xFFEF4444.toInt()
                else -> operatorColorArgb(sel.type)
            }
            selectionPulse.point = GeoPoint(sel.lat, sel.lng)
            selectionPulse.colors = listOf(ringColor)
            selectionPulse.baseRadiusDp = 16f
            val ring = Marker(mapView).apply {
                position = GeoPoint(sel.lat, sel.lng)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                icon = iconForSelectionRing(listOf(ringColor), 16f)
                title = sel.name
                setOnMarkerClickListener { _, _ -> true }
            }
            mapView.overlays.add(ring)
        } else {
            destination?.let { dest ->
                val pin = Marker(mapView).apply {
                    position = GeoPoint(dest.lat, dest.lng)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    icon = routeDotIcon(context, 0xFFEF4444.toInt(), 11f)
                    title = dest.label
                    setOnMarkerClickListener { _, _ -> true }
                }
                mapView.overlays.add(pin)
            }
        }
        // La posición (cono + punto) por encima de las paradas.
        mapView.overlays.add(myLocation)
        mapView.invalidate()
    }

    fun loadVisibleStops() {
        loadJob?.cancel()
        loadJob = scope.launch {
            delay(500) // debounce tras mover/zoom
            val zoom = mapView.zoomLevelDouble
            onCameraChanged(mapView.mapCenter as GeoPoint, zoom)
            if (routeMode) return@launch
            if (zoom < MIN_ZOOM_FOR_STOPS) {
                zoomHint = true
                stops = emptyList()
                return@launch
            }
            zoomHint = false
            val box = mapView.boundingBox ?: return@launch
            loadingStops = true
            try {
                val center = mapView.mapCenter
                val result = TranziApi.stopsInBounds(
                    minLat = box.latSouth, maxLat = box.latNorth,
                    minLng = box.lonWest, maxLng = box.lonEast
                )
                // En zonas densas la API devuelve miles: quédate con las
                // más cercanas al centro de la pantalla.
                stops = result
                    .sortedBy {
                        abs(it.lat - center.latitude) + abs(it.lng - center.longitude)
                    }
                    .take(MAX_MARKERS)
                mapError = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mapError = e.message ?: "Error cargando paradas"
            } finally {
                loadingStops = false
            }
        }
    }

    // Listener de cámara + ciclo de vida del MapView.
    DisposableEffect(mapView) {
        val listener = object : MapListener {
            override fun onScroll(event: ScrollEvent?): Boolean {
                loadVisibleStops(); return true
            }
            override fun onZoom(event: ZoomEvent?): Boolean {
                val z = mapView.zoomLevelDouble
                if (abs(z - currentZoom) > 0.05) currentZoom = z
                loadVisibleStops(); return true
            }
        }
        mapView.addMapListener(listener)
        onDispose {
            mapView.removeMapListener(listener)
            loadJob?.cancel()
            myLocation.disable()
            mapView.onDetach()
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    mapView.onResume()
                    // Reanuda ubicación/brújula si ya había permiso.
                    if (ContextCompat.checkSelfPermission(
                            context, Manifest.permission.ACCESS_FINE_LOCATION
                        ) == PackageManager.PERMISSION_GRANTED
                    ) {
                        myLocation.enable(mapView)
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    // Para sensores y GPS en segundo plano (batería).
                    myLocation.disable()
                    mapView.onPause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(stops, destination, selectedStop, selectedCluster, routeMode) {
        if (!routeMode) redrawMarkers()
    }
    LaunchedEffect(Unit) {
        delay(600) // espera a que el mapa tenga tamaño y boundingBox
        loadVisibleStops()
    }

    // Ubicación: permiso + centrar donde estés (Valencia, Alicante, Barcelona…).
    var locationGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    // v1.16: si al pulsar ◎ no hay última ubicación conocida, centrar
    // en cuanto llegue el primer fix. Antes centerOnMe no hacía nada
    // en ese caso y el botón parecía roto / el zoom no cambiaba.
    var pendingCenterOnFix by remember { mutableStateOf(false) }
    myLocation.onLocation = { loc ->
        if (pendingCenterOnFix) {
            pendingCenterOnFix = false
            centerClose(GeoPoint(loc.latitude, loc.longitude), sheetAnchor = null)
        }
    }
    fun centerOnMe() {
        if (!locationGranted) return
        myLocation.enable(mapView)
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val loc = myLocation.lastLocation() ?: try {
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        } catch (e: SecurityException) {
            null
        }
        if (loc != null) {
            centerClose(GeoPoint(loc.latitude, loc.longitude), sheetAnchor = null)
        } else {
            pendingCenterOnFix = true
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        locationGranted = granted
        if (granted) centerOnMe()
    }
    LaunchedEffect(Unit) {
        if (locationGranted) centerOnMe()
    }

    // --- Flujo destino -> rutas sobre este mismo mapa ---

    fun chooseDestination(choice: PlaceChoice, label: String?, stop: Stop?) {
        // Cerrar el teclado: si no, la tarjeta con «Cómo llegar» queda
        // escondida detrás de él.
        hideKeyboard()
        destination = choice
        destinationLabel = label
        selectedStop = stop
        selectedCluster = null
        routeMode = false
        journeys = emptyList()
        if (choice.lat != 0.0 || choice.lng != 0.0) {
            centerClose(GeoPoint(choice.lat, choice.lng))
        }
    }

    fun clearDestination() {
        destination = null
        destinationLabel = null
        selectedStop = null
        selectedCluster = null
        routeMode = false
        journeys = emptyList()
        routeMessage = null
        redrawMarkers()
        loadVisibleStops()
    }

    fun computeRoutes() {
        val d = routingData ?: run {
            routeMessage = "Cargando horarios locales…"
            return
        }
        val r = raptor ?: return
        val o = origin ?: run {
            routeMessage = "Elige el origen o usa tu ubicación."
            return
        }
        val dest = destination ?: return
        routeJob?.cancel()
        searchingRoute = true
        routeMessage = null
        selectedJourney = 0
        legGeometries = emptyMap()
        routeJob = scope.launch {
            try {
                val result = computeJourneys(d, r, o, dest) { gtfs ->
                    journeys = gtfs
                    searchingRoute = false
                }
                journeys = result
                if (result.isEmpty()) {
                    routeMessage = "Sin ruta con estos horarios. Prueba con otra parada cercana."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                routeMessage = e.message ?: "Error calculando la ruta"
            } finally {
                searchingRoute = false
            }
        }
    }

    fun startRouting() {
        if (destination == null) return
        hideKeyboard()
        routePanelExpanded = false
        routeSheetExpanded = true
        routeMode = true
        if (origin == null) {
            origin = if (locationGranted) lastKnownLocation(context) else null
        }
        if (origin != null) {
            computeRoutes()
        } else if (!locationGranted) {
            permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            routeMessage = "Elige el origen o concede la ubicación."
        } else {
            routeMessage = "Elige el origen o usa tu ubicación."
        }
    }

    fun exitRouting() {
        routeMode = false
        journeys = emptyList()
        routeMessage = null
        redrawMarkers()
        loadVisibleStops()
        destination?.let {
            centerClose(GeoPoint(it.lat, it.lng))
        }
    }

    // Dibujar la ruta seleccionada en el mapa principal y encuadrarla.
    // Primero con la geometría del patrón GTFS y, al llegar, con la real.
    LaunchedEffect(routeMode, journeys, selectedJourney) {
        val d = routingData ?: return@LaunchedEffect
        val journey = journeys.getOrNull(selectedJourney) ?: return@LaunchedEffect
        if (!routeMode) return@LaunchedEffect
        legGeometries = emptyMap()
        val points = drawRouteOnMap(
            context, mapView, d, journey, emptyMap(),
            origin?.latLng(), destination?.latLng()
        )
        mapView.overlays.add(myLocation)
        mapView.invalidate()
        fitMapToPoints(mapView, points)
        legGeometries = fetchLegGeometries(d, journey)
    }
    LaunchedEffect(legGeometries) {
        val d = routingData ?: return@LaunchedEffect
        val journey = journeys.getOrNull(selectedJourney) ?: return@LaunchedEffect
        if (!routeMode || legGeometries.isEmpty()) return@LaunchedEffect
        drawRouteOnMap(
            context, mapView, d, journey, legGeometries,
            origin?.latLng(), destination?.latLng()
        )
        mapView.overlays.add(myLocation)
        mapView.invalidate()
    }

    BackHandler(
        enabled = routeMode || destination != null || selectedCluster != null
    ) {
        when {
            routeMode -> exitRouting()
            // A folha desliza para fora e só então limpa a seleção.
            else -> sheetDismissRequest++
        }
    }

    // Destino pedido desde el detalle de una parada (favoritos).
    LaunchedEffect(pendingDestination, routingData) {
        val stop = pendingDestination ?: return@LaunchedEffect
        chooseDestination(resolveStopChoice(routingData, stop), stop.typeLabel, stop)
        startRouting()
        onPendingDestinationConsumed()
    }

    // Si los horarios locales cargan ya en modo ruta, calcular entonces.
    LaunchedEffect(routingData, routeMode) {
        if (routeMode && routingData != null && journeys.isEmpty() &&
            origin != null && destination != null && !searchingRoute
        ) {
            computeRoutes()
        }
    }

    // Si el permiso de ubicación llega ya en modo ruta, origen = yo.
    LaunchedEffect(locationGranted, routeMode) {
        if (routeMode && origin == null && locationGranted) {
            origin = lastKnownLocation(context)
            if (origin != null) computeRoutes()
        }
    }


    // Punto de referencia para sesgar el buscador a la zona cubierta más
    // próxima: tu ubicación si la hay; si no, el centro del mapa.
    fun nearPointForSearch(): Pair<Double, Double> {
        myLocation.lastLocation()?.let { return it.latitude to it.longitude }
        lastKnownLocation(context)?.let { return it.lat to it.lng }
        val center = mapView.mapCenter
        return center.latitude to center.longitude
    }

    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val screenHeight = maxHeight
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        if (!routeMode) {
            // Buscador flotante: parada o lugar OSM, como Google Maps.
            MapSearchOverlay(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(12.dp),
                onStopChosen = { stop ->
                    chooseDestination(
                        resolveStopChoice(routingData, stop), stop.typeLabel, stop
                    )
                },
                onPlaceChosen = { place ->
                    chooseDestination(
                        PlaceChoice.Point(place.name, place.lat, place.lng),
                        place.displayName, null
                    )
                },
                onOpenFavorites = onOpenFavorites,
                store = store,
                favoritesVersion = favoritesVersion,
                nearPoint = { nearPointForSearch() }
            )
        } else {
            // Panel origen/destino: plegado por defecto en un resumen
            // compacto (el mapa con la ruta debe verse); al tocarlo se
            // despliegan los buscadores editables con intercambio.
            GlassPanel(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(12.dp)
                    .fillMaxWidth(),
                cornerRadius = 20
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(
                            Modifier
                                .weight(1f)
                                .clickable { routePanelExpanded = !routePanelExpanded }
                                .padding(vertical = 4.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    TranziIcons.MyLocation,
                                    contentDescription = "Origen",
                                    tint = TranziColors.Blue,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.size(7.dp))
                                Text(
                                    origin?.label ?: "Elige origen",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    TranziIcons.Place,
                                    contentDescription = "Destino",
                                    tint = TranziColors.BusRed,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.size(7.dp))
                                Text(
                                    destination?.label ?: "Destino",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        TranziIconButton(
                            icon = if (routePanelExpanded) {
                                TranziIcons.ExpandLess
                            } else {
                                TranziIcons.ExpandMore
                            },
                            contentDescription = if (routePanelExpanded) {
                                "Plegar origen y destino"
                            } else {
                                "Editar origen y destino"
                            },
                            onClick = { routePanelExpanded = !routePanelExpanded },
                            tint = TranziColors.Blue
                        )
                        TranziIconButton(
                            icon = TranziIcons.Close,
                            contentDescription = "Salir de la ruta",
                            onClick = { exitRouting() },
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    AnimatedVisibility(
                        visible = routePanelExpanded,
                        enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { -it / 4 },
                        exit = fadeOut(tween(140)) + slideOutVertically(tween(180)) { -it / 4 }
                    ) {
                        val d = routingData
                        if (d == null) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Cargando horarios locales…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Spacer(Modifier.height(8.dp))
                            PlacePicker(
                                data = d,
                                label = "Origen",
                                placeholder = "Parada, lugar o dirección de origen…",
                                choice = origin,
                                onChoice = { choice ->
                                    origin = choice
                                    if (choice != null) {
                                        hideKeyboard()
                                        routePanelExpanded = false
                                        computeRoutes()
                                    }
                                },
                                nearPoint = { nearPointForSearch() },
                                extraAction = "Mi ubicación" to {
                                    if (locationGranted) {
                                        origin = lastKnownLocation(context)
                                        if (origin != null) {
                                            routePanelExpanded = false
                                            computeRoutes()
                                        }
                                    } else {
                                        permissionLauncher.launch(
                                            Manifest.permission.ACCESS_FINE_LOCATION
                                        )
                                    }
                                }
                            )
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                GlassButton(
                                    "Intercambiar",
                                    icon = TranziIcons.SwapVert,
                                    onClick = {
                                    val tmp = origin
                                    origin = destination
                                    destination = tmp
                                    selectedStop = null
                                    selectedCluster = null
                                    if (origin != null && destination != null) {
                                        routePanelExpanded = false
                                        computeRoutes()
                                    }
                                    }
                                )
                            }
                            PlacePicker(
                                data = d,
                                label = "Destino",
                                placeholder = "Parada, lugar o dirección de destino…",
                                choice = destination,
                                onChoice = { choice ->
                                    destination = choice
                                    selectedStop = null
                                    selectedCluster = null
                                    if (choice != null) {
                                        hideKeyboard()
                                        routePanelExpanded = false
                                        computeRoutes()
                                    }
                                },
                                nearPoint = { nearPointForSearch() }
                            )
                        }
                    }
                }
            }
        }


        // Botón circular de ubicación, como .locate-btn de la PWA.
        // Acompanha a altura da folha e some quando ela está expandida.
        val sheetOpen = destination != null || selectedCluster != null
        val locateBottom by animateDpAsState(
            targetValue = when {
                !sheetOpen -> 28.dp
                sheetAnchor == SheetAnchor.Peek -> 184.dp
                sheetAnchor == SheetAnchor.Half -> screenHeight * 0.54f + 16.dp
                else -> screenHeight * 0.92f + 16.dp
            },
            animationSpec = if (reducedMotion) tween(140) else sheetSpring(false),
            label = "locateBottom"
        )
        AnimatedVisibility(
            visible = !routeMode &&
                !(sheetOpen && sheetAnchor == SheetAnchor.Expanded),
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.BottomEnd)
        ) {
            GlassPanel(
                modifier = Modifier
                    .padding(end = 16.dp, bottom = locateBottom)
                    .size(50.dp)
                    .semantics { contentDescription = "Mi ubicación" },
                cornerRadius = 25,
                onClick = {
                    if (locationGranted) centerOnMe()
                    else permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                }
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        TranziIcons.MyLocation,
                        contentDescription = null,
                        tint = TranziColors.Blue,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }

        RiseVisibility(
            visible = loadingStops && !routeMode,
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            GlassPanel(
                modifier = Modifier.padding(top = 92.dp),
                cornerRadius = 24
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        Modifier.size(16.dp), strokeWidth = 2.dp, color = TranziColors.Blue
                    )
                    Text("Cargando paradas…", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        RiseVisibility(
            visible = zoomHint && destination == null &&
                selectedCluster == null && !routeMode,
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            GlassPanel(
                modifier = Modifier.padding(bottom = 28.dp),
                cornerRadius = 24
            ) {
                Text(
                    "Acércate para ver las paradas",
                    Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        RiseVisibility(
            visible = mapError != null && destination == null &&
                selectedCluster == null && !routeMode,
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            GlassPanel(
                modifier = Modifier.padding(bottom = 28.dp),
                cornerRadius = 16
            ) {
                Text(
                    mapError ?: "",
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }

        // Hoja inferior de rutas colapsable: tarjetas seleccionables
        // que redibujan; plegada deja el mapa con la ruta a la vista.
        if (routeMode) {
            GlassPanel(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .imePadding()
                    .padding(12.dp)
                    .fillMaxWidth(),
                cornerRadius = 20
            ) {
                Column(
                    Modifier
                        .animateContentSize(
                            if (reducedMotion) tween(140) else sheetSpring(false)
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    // Cabeçalho ancorado da rota (tempo total + chegada):
                    // tocar ou arrastar pliega/despliega os passos.
                    var routeDragTotal by remember { mutableStateOf(0f) }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onDragStart = { routeDragTotal = 0f },
                                    onDragEnd = {
                                        when {
                                            routeDragTotal > 60f ->
                                                routeSheetExpanded = false
                                            routeDragTotal < -60f ->
                                                routeSheetExpanded = true
                                        }
                                    }
                                ) { change, dragAmount ->
                                    change.consume()
                                    routeDragTotal += dragAmount
                                }
                            }
                            .clickable { routeSheetExpanded = !routeSheetExpanded }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val sel = journeys.getOrNull(selectedJourney)
                        Text(
                            when {
                                searchingRoute && journeys.isEmpty() ->
                                    "Buscando rutas…"
                                sel != null ->
                                    "${hhmm(sel.departSec)} → ${hhmm(sel.arriveSec)}" +
                                        " · ${(sel.arriveSec - sel.departSec + 59) / 60} min" +
                                        if (journeys.size > 1) {
                                            " · ${journeys.size} rutas"
                                        } else ""
                                else -> "Rutas"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        TranziIconButton(
                            icon = if (routeSheetExpanded) {
                                TranziIcons.ExpandMore
                            } else {
                                TranziIcons.ExpandLess
                            },
                            contentDescription = if (routeSheetExpanded) {
                                "Plegar rutas"
                            } else {
                                "Desplegar rutas"
                            },
                            onClick = { routeSheetExpanded = !routeSheetExpanded },
                            tint = TranziColors.Blue
                        )
                    }
                    Box(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(width = 44.dp, height = 5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(
                                MaterialTheme.colorScheme.onSurfaceVariant
                                    .copy(alpha = 0.45f)
                            )
                    )
                    AnimatedVisibility(
                        visible = routeSheetExpanded,
                        enter = fadeIn(tween(180)) +
                            slideInVertically(tween(220)) { it / 4 },
                        exit = fadeOut(tween(140)) +
                            slideOutVertically(tween(180)) { it / 4 }
                    ) {
                        Column {
                        Spacer(Modifier.height(10.dp))
                        when {
                            searchingRoute && journeys.isEmpty() ->
                                ArrivalSkeleton(rows = 2)
                            routeMessage != null && journeys.isEmpty() -> Text(
                                routeMessage!!,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            else -> {
                                val d = routingData
                                if (d != null) {
                                    LazyColumn(
                                        Modifier.heightIn(max = 300.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        items(journeys.indices.toList()) { index ->
                                            Box(Modifier.staggerIn(index)) {
                                            JourneyCard(
                                                data = d,
                                                adjusted = journeys[index],
                                                selected = index == selectedJourney,
                                                onSelect = { selectedJourney = index }
                                            )
                                            }
                                        }
                                        item {
                                            Text(
                                                "Rutas en el móvil · GTFS EMT + Metrovalencia" +
                                                    " · ajuste en vivo · lugares © OpenStreetMap",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme
                                                    .onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        }
                    }
                }
            }
        }

        // Grupo misto selecionado: folha com chegadas agregadas de
        // todas as paragens do grupo. Sem condição sobre destination:
        // selecionar o grupo já limpa o destino anterior, e a folha
        // tem de mostrar sempre a seleção atual.
        if (!routeMode) {
            selectedCluster?.let { members ->
                SelectedClusterSheet(
                    members = members,
                    onSelectStop = { stop -> selectSingleStop(stop) },
                    onDismiss = { clearDestination() },
                    dismissRequest = sheetDismissRequest,
                    collapseRequest = sheetCollapseRequest,
                    onAnchorChange = { anchor ->
                        sheetAnchor = anchor
                        offsetMapForSheet(anchor)
                    }
                )
            }
        }

        // Destino confirmado visualmente: tarjeta con «Cómo llegar».
        if (!routeMode && selectedCluster == null) {
            val stop = selectedStop
            val dest = destination
            when {
                stop != null -> SelectedStopSheet(
                    stop = stop,
                    store = store,
                    favoritesVersion = favoritesVersion,
                    onFavoritesChanged = onFavoritesChanged,
                    onOpenDetail = { onOpenDetail(stop) },
                    onDirections = { startRouting() },
                    onDismiss = { clearDestination() },
                    dismissRequest = sheetDismissRequest,
                    collapseRequest = sheetCollapseRequest,
                    onAnchorChange = { anchor ->
                        sheetAnchor = anchor
                        offsetMapForSheet(anchor)
                    }
                )
                dest != null -> DestinationSheet(
                    title = dest.label,
                    subtitle = destinationLabel,
                    onDirections = { startRouting() },
                    onDismiss = { clearDestination() },
                    dismissRequest = sheetDismissRequest,
                    collapseRequest = sheetCollapseRequest,
                    onAnchorChange = { anchor ->
                        sheetAnchor = anchor
                        offsetMapForSheet(anchor)
                    }
                )
            }
        }
    }
}
@Composable
private fun MapSearchOverlay(
    modifier: Modifier = Modifier,
    onStopChosen: (Stop) -> Unit,
    onPlaceChosen: (TranziApi.PlaceResult) -> Unit,
    onOpenFavorites: () -> Unit = {},
    store: FavoritesStore,
    favoritesVersion: Int,
    nearPoint: () -> Pair<Double, Double>? = { null }
) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val recentsStore = remember { RecentStopsStore(context) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Stop>>(emptyList()) }
    var places by remember { mutableStateOf<List<TranziApi.PlaceResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    // Última consulta concluída em cada fonte, para o estado vazio
    // só aparecer quando ambas terminaram (sem piscar a meio).
    var stopsDoneFor by remember { mutableStateOf("") }
    var placesDoneFor by remember { mutableStateOf("") }
    var recentsVersion by remember { mutableStateOf(0) }
    val favorites = remember(favoritesVersion) { store.favorites() }
    val recents = remember(recentsVersion) {
        recentsStore.recents().filterNot { recent ->
            favorites.any { it.id == recent.id && it.type == recent.type }
        }
    }

    fun chooseStop(stop: Stop) {
        recentsStore.add(stop)
        recentsVersion++
        keyboard?.hide()
        focusManager.clearFocus()
        query = ""
        results = emptyList()
        places = emptyList()
        onStopChosen(stop)
    }

    LaunchedEffect(query) {
        if (query.trim().length < 2) {
            results = emptyList()
            places = emptyList()
            return@LaunchedEffect
        }
        delay(350)
        searching = true
        try {
            results = TranziApi.searchStops(query).take(6)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            results = emptyList()
        } finally {
            searching = false
            stopsDoneFor = query
        }
    }
    // Lugares/direcciones de OpenStreetMap (Nominatim), como la web.
    LaunchedEffect(query) {
        places = emptyList()
        if (query.trim().length < 3) {
            placesDoneFor = query
            return@LaunchedEffect
        }
        TranziApi.parseCoordinates(query)?.let {
            places = listOf(it)
            placesDoneFor = query
            return@LaunchedEffect
        }
        delay(450) // debounce: Nominatim pide máximo 1 petición/segundo
        try {
            val near = nearPoint()
            places = TranziApi.searchPlaces(query, near?.first, near?.second)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            places = emptyList()
        } finally {
            placesDoneFor = query
        }
    }

    val showSuggestions = focused && query.isBlank() &&
        (favorites.isNotEmpty() || recents.isNotEmpty())
    val showResults = query.trim().length >= 2 &&
        (results.isNotEmpty() || places.isNotEmpty() || searching ||
            (stopsDoneFor == query && placesDoneFor == query))

    Column(modifier.fillMaxWidth()) {
        GlassSearchField(
            query = query,
            onQueryChange = { query = it },
            placeholder = "Buscar destino (parada, lugar, dirección…)",
            searching = searching,
            onFocusChange = { focused = it },
            leading = {
                Image(
                    painter = painterResource(R.drawable.ic_tranzi_logo),
                    contentDescription = null,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                )
            },
            // Favoritos en la barra superior (sin menú inferior);
            // com o campo focado, «Cancelar» fecha sugestões/teclado.
            trailing = {
                if (focused) {
                    Text(
                        "Cancelar",
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                query = ""
                                results = emptyList()
                                places = emptyList()
                                keyboard?.hide()
                                focusManager.clearFocus()
                            }
                            .padding(horizontal = 10.dp, vertical = 14.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = TranziColors.Blue
                    )
                } else {
                    TranziIconButton(
                        icon = TranziIcons.Star,
                        contentDescription = "Favoritos",
                        onClick = {
                            keyboard?.hide()
                            focusManager.clearFocus()
                            onOpenFavorites()
                        },
                        tint = TranziColors.StarAmber,
                        iconSize = 24.dp
                    )
                }
            }
        )

        // Sugestões ao focar, antes de escrever: favoritos em chips
        // e recentes em lista (v1.26).
        AnimatedVisibility(
            visible = showSuggestions,
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { -it / 4 },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(180)) { -it / 4 }
        ) {
            Column {
                Spacer(Modifier.height(8.dp))
                GlassPanel(Modifier.fillMaxWidth(), cornerRadius = 16) {
                    Column(Modifier.padding(vertical = 10.dp)) {
                        if (favorites.isNotEmpty()) {
                            SearchSectionHeader("FAVORITOS")
                            Row(
                                Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                favorites.forEach { stop ->
                                    Row(
                                        Modifier
                                            .heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(24.dp))
                                            .background(
                                                TranziColors.StarAmber
                                                    .copy(alpha = 0.16f)
                                            )
                                            .clickable { chooseStop(stop) }
                                            .padding(
                                                horizontal = 14.dp,
                                                vertical = 10.dp
                                            ),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            TranziIcons.Star,
                                            contentDescription = null,
                                            tint = TranziColors.StarAmber,
                                            modifier = Modifier.size(17.dp)
                                        )
                                        Spacer(Modifier.size(7.dp))
                                        Text(
                                            stop.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                        if (recents.isNotEmpty()) {
                            SearchSectionHeader("RECIENTES")
                            recents.forEachIndexed { index, stop ->
                                SearchStopRow(
                                    stop = stop,
                                    index = index,
                                    leadingIcon = TranziIcons.History,
                                    onClick = { chooseStop(stop) }
                                )
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showResults,
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { -it / 4 },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(180)) { -it / 4 }
        ) {
            Column {
                Spacer(Modifier.height(8.dp))
                GlassPanel(Modifier.fillMaxWidth(), cornerRadius = 16) {
                    if (searching && results.isEmpty() && places.isEmpty()) {
                        ArrivalSkeleton(
                            rows = 2,
                            modifier = Modifier.padding(16.dp)
                        )
                    } else if (results.isEmpty() && places.isEmpty()) {
                        EmptyState(
                            icon = TranziIcons.Search,
                            title = "Sin resultados para «${query.trim()}»",
                            subtitle = "Prueba con otra parada, lugar o dirección"
                        )
                    } else {
                        LazyColumn(Modifier.heightIn(max = 420.dp)) {
                            if (results.isNotEmpty()) {
                                item { SearchSectionHeader("PARADAS") }
                                items(
                                    results,
                                    key = { "stop-${it.type}-${it.id}" }
                                ) { stop ->
                                    SearchStopRow(
                                        stop = stop,
                                        index = results.indexOf(stop),
                                        onClick = { chooseStop(stop) }
                                    )
                                }
                            }
                            if (places.isNotEmpty()) {
                                item { SearchSectionHeader("LUGARES · OPENSTREETMAP") }
                                items(
                                    places,
                                    key = { "place-${it.lat}-${it.lng}-${it.name}" }
                                ) { place ->
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 56.dp)
                                            .staggerIn(places.indexOf(place))
                                            .clickable {
                                                keyboard?.hide()
                                                focusManager.clearFocus()
                                                query = ""
                                                results = emptyList()
                                                places = emptyList()
                                                onPlaceChosen(place)
                                            }
                                            .padding(
                                                horizontal = 16.dp,
                                                vertical = 11.dp
                                            ),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            TranziIcons.Place,
                                            contentDescription = null,
                                            tint = TranziColors.BusRed,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Column(
                                            Modifier
                                                .weight(1f)
                                                .padding(start = 12.dp)
                                        ) {
                                            Text(
                                                place.name,
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                place.displayName,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme
                                                    .onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchSectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
    )
}

/** Linha de paragem na pesquisa: ponto do modo, nome, tipo e chips de linha. */
@Composable
private fun SearchStopRow(
    stop: Stop,
    index: Int,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .staggerIn(index)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leadingIcon != null) {
            Icon(
                leadingIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp)
            )
        } else {
            Box(
                Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(TranziColors.modeColor(stop.type))
            )
        }
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp)
        ) {
            Text(
                stop.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                stop.typeLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (stop.lines.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                LineBadges(stop.lines, stop.type, max = 6)
            }
        }
        Icon(
            TranziIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}

/** Folha do destino (lugar OSM) centrado no mapa, a confirmar. */
@Composable
private fun DestinationSheet(
    title: String,
    subtitle: String?,
    onDirections: () -> Unit,
    onDismiss: () -> Unit,
    dismissRequest: Int,
    collapseRequest: Int,
    onAnchorChange: (SheetAnchor) -> Unit
) {
    DraggableSheet(
        resetKey = "dest-$title",
        dismissRequest = dismissRequest,
        collapseRequest = collapseRequest,
        onAnchorChange = onAnchorChange,
        onDismiss = onDismiss,
        header = { _, dismiss ->
            Row(
                Modifier.padding(start = 18.dp, end = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    TranziIcons.Place,
                    contentDescription = null,
                    tint = TranziColors.BusRed,
                    modifier = Modifier.size(26.dp)
                )
                Spacer(Modifier.size(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank() && subtitle != title) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                TranziIconButton(
                    icon = TranziIcons.Close,
                    contentDescription = "Cerrar destino",
                    onClick = dismiss,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        footer = {
            PrimaryButton(
                text = "Cómo llegar",
                icon = TranziIcons.Directions,
                onClick = onDirections,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            )
        }
    ) {
        Text(
            "Destino marcado en el mapa. Toca «Cómo llegar» para ver " +
                "las rutas en transporte público hasta aquí.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
        )
    }
}

/**
 * Folha de paragem arrastável com três alturas (v1.26): espreitar =
 * nome + próxima chegada; média = 4 chegadas + botões fixos no
 * fundo; expandida = todas as chegadas e linhas (substitui a ida ao
 * detalhe no caso comum). Chegadas refrescam a cada 30 s para a ETA
 * rolar ao vivo.
 */
@Composable
private fun SelectedStopSheet(
    stop: Stop,
    store: FavoritesStore,
    favoritesVersion: Int,
    onFavoritesChanged: () -> Unit,
    onOpenDetail: () -> Unit,
    onDirections: () -> Unit,
    onDismiss: () -> Unit,
    dismissRequest: Int,
    collapseRequest: Int,
    onAnchorChange: (SheetAnchor) -> Unit
) {
    val context = LocalContext.current
    var arrivals by remember(stop.id, stop.type) { mutableStateOf<List<Arrival>>(emptyList()) }
    var loading by remember(stop.id, stop.type) { mutableStateOf(true) }
    var error by remember(stop.id, stop.type) { mutableStateOf<String?>(null) }
    var isFavorite by remember(stop.id, stop.type, favoritesVersion) {
        mutableStateOf(store.isFavorite(stop))
    }
    var inWidget by remember(stop.id, stop.type, favoritesVersion) {
        mutableStateOf(store.isInWidget(stop))
    }
    var reloadTick by remember(stop.id, stop.type) { mutableStateOf(0) }

    LaunchedEffect(stop.id, stop.type, reloadTick) {
        // Backoff em erro (30 s sucesso; 60/120 s a falhar) para não
        // martelar a EMT quando ela não responde nesta rede. O delay
        // é cancelável: fechar/trocar de paragem cancela o ciclo.
        var consecutiveErrors = 0
        while (true) {
            try {
                arrivals = TranziApi.arrivals(stop)
                error = null
                consecutiveErrors = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                consecutiveErrors++
                // Em refrescos, mantém as últimas chegadas visíveis.
                if (arrivals.isEmpty()) error = e.message
            } finally {
                loading = false
            }
            delay(TranziApi.refreshDelayMs(consecutiveErrors))
        }
    }

    DraggableSheet(
        resetKey = "stop-${stop.type}-${stop.id}",
        dismissRequest = dismissRequest,
        collapseRequest = collapseRequest,
        onAnchorChange = onAnchorChange,
        onDismiss = onDismiss,
        header = { _, dismiss ->
            Row(
                Modifier.padding(start = 18.dp, end = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stop.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    StopTypeLabel(stop)
                }
                StarButton(isFavorite, onClick = {
                    isFavorite = store.toggleFavorite(stop)
                    inWidget = store.isInWidget(stop)
                    onFavoritesChanged()
                    TranziWidgetProvider.requestUpdate(context)
                }, sizeSp = 28)
                TranziIconButton(
                    icon = TranziIcons.Close,
                    contentDescription = "Cerrar parada",
                    onClick = dismiss,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        footer = {
            Row(
                Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PrimaryButton(
                    text = "Cómo llegar",
                    icon = TranziIcons.Directions,
                    onClick = onDirections,
                    modifier = Modifier.weight(1f)
                )
                GlassButton(
                    text = "Ver llegadas",
                    onClick = onOpenDetail
                )
                GlassButton(
                    text = if (inWidget) "En widget" else "Widget",
                    icon = TranziIcons.Widgets,
                    active = inWidget,
                    onClick = {
                        if (!isFavorite) { store.ensureFavorite(stop); isFavorite = true }
                        inWidget = store.toggleWidgetStop(stop)
                        onFavoritesChanged()
                        TranziWidgetProvider.requestUpdate(context)
                    }
                )
            }
        }
    ) { anchor ->
        val maxRows = when (anchor) {
            SheetAnchor.Peek -> 1
            SheetAnchor.Half -> 4
            SheetAnchor.Expanded -> arrivals.size
        }
        when {
            loading && arrivals.isEmpty() -> ArrivalSkeleton(
                rows = if (anchor == SheetAnchor.Peek) 1 else 3,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
            )
            error != null && arrivals.isEmpty() -> Column(
                Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
            ) {
                Text(
                    error!!,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error
                )
                if (stop.type == "bus") {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "No se han podido cargar los tiempos de EMT. " +
                            "Si estás con WiFi fuera de España, prueba " +
                            "con datos móviles.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(10.dp))
                GlassButton(
                    text = "Reintentar",
                    icon = TranziIcons.Refresh,
                    onClick = {
                        loading = true
                        error = null
                        reloadTick++
                    }
                )
            }
            arrivals.isEmpty() -> EmptyState(
                icon = TranziIcons.Schedule,
                title = "Sin llegadas previstas ahora mismo",
                subtitle = if (stop.lines.isNotEmpty()) {
                    "Líneas ${stop.lines.take(6).joinToString(", ")} · " +
                        "vuelve a intentarlo en unos minutos"
                } else {
                    "Vuelve a intentarlo en unos minutos"
                }
            )
            else -> LazyColumn(
                Modifier.padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    vertical = 8.dp
                )
            ) {
                if (anchor == SheetAnchor.Expanded && stop.lines.isNotEmpty()) {
                    item {
                        Column {
                            LineBadges(stop.lines, stop.type, max = 12)
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                }
                items(
                    arrivals.take(maxRows).withIndex().toList(),
                    key = { (index, arrival) ->
                        "${arrival.line}|${arrival.destination}|$index"
                    }
                ) { (index, arrival) ->
                    ArrivalRow(arrival, stop.type, Modifier.staggerIn(index))
                }
            }
        }
    }
}

/**
 * Folha de um grupo misto selecionado, na mesma folha arrastável:
 * pede as chegadas a CADA paragem do grupo (cada uma ao seu
 * operador, em paralelo) e mostra-as agregadas e etiquetadas por
 * operador, com cabeçalho ancorado. Falha de um operador não esconde
 * as chegadas dos outros. Tocar numa paragem da lista seleciona-a
 * individualmente (Cómo llegar / favoritos / detalle). Refresca a
 * cada 45 s mantendo os dados anteriores visíveis.
 */
@Composable
private fun SelectedClusterSheet(
    members: List<Stop>,
    onSelectStop: (Stop) -> Unit,
    onDismiss: () -> Unit,
    dismissRequest: Int,
    collapseRequest: Int,
    onAnchorChange: (SheetAnchor) -> Unit
) {
    val membersKey = members.joinToString(",") { "${it.type}-${it.id}" }
    var results by remember(membersKey) {
        mutableStateOf<List<Pair<Stop, Result<List<Arrival>>>>?>(null)
    }

    LaunchedEffect(membersKey) {
        while (true) {
            results = coroutineScope {
                members.map { stop ->
                    async {
                        stop to try {
                            Result.success(TranziApi.arrivals(stop))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                    }
                }.awaitAll()
            }
            delay(45_000)
        }
    }

    val title = members.map { it.name }.distinct()
        .singleOrNull() ?: "Paradas en este punto"
    val operators = members.map { it.typeLabel }.distinct().joinToString(" · ")
    val aggregated = results?.let { res ->
        aggregateArrivals(
            res.mapNotNull { (stop, result) ->
                result.getOrNull()?.let { stop to it }
            }
        )
    }
    val failures = results?.filter { it.second.isFailure } ?: emptyList()

    DraggableSheet(
        resetKey = "cluster-$membersKey",
        dismissRequest = dismissRequest,
        collapseRequest = collapseRequest,
        onAnchorChange = onAnchorChange,
        onDismiss = onDismiss,
        header = { _, dismiss ->
            Row(
                Modifier.padding(start = 18.dp, end = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        operators.uppercase(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TranziIconButton(
                    icon = TranziIcons.Close,
                    contentDescription = "Cerrar grupo de paradas",
                    onClick = dismiss,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    ) { anchor ->
        val maxRows = when (anchor) {
            SheetAnchor.Peek -> 1
            SheetAnchor.Half -> 8
            SheetAnchor.Expanded -> aggregated?.size ?: 0
        }
        when {
            results == null -> ArrivalSkeleton(
                rows = if (anchor == SheetAnchor.Peek) 1 else 3,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
            )
            aggregated.isNullOrEmpty() && failures.isEmpty() -> EmptyState(
                icon = TranziIcons.Schedule,
                title = "Sin llegadas previstas ahora mismo",
                subtitle = "Vuelve a intentarlo en unos minutos"
            )
            else -> LazyColumn(
                Modifier.padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    vertical = 8.dp
                )
            ) {
                items(
                    aggregated.orEmpty().take(maxRows).withIndex().toList(),
                    key = { (index, stopArrival) ->
                        "${stopArrival.stop.type}-${stopArrival.stop.id}|" +
                            "${stopArrival.arrival.line}|" +
                            "${stopArrival.arrival.destination}|$index"
                    }
                ) { (index, stopArrival) ->
                    Column(Modifier.staggerIn(index)) {
                        Text(
                            buildString {
                                append(stopArrival.stop.typeLabel)
                                if (stopArrival.stop.name != title) {
                                    append(" · ")
                                    append(stopArrival.stop.name)
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        ArrivalRow(
                            stopArrival.arrival, stopArrival.stop.type
                        )
                    }
                }
                items(failures, key = { "fail-${it.first.type}-${it.first.id}" }) {
                    (stop, result) ->
                    Text(
                        "${stop.typeLabel}: " +
                            (result.exceptionOrNull()?.message
                                ?: "sin respuesta ahora mismo"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (anchor != SheetAnchor.Peek) {
                    item {
                        Text(
                            "ELEGIR PARADA",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)
                        )
                    }
                    items(
                        members,
                        key = { "member-${it.type}-${it.id}" }
                    ) { stop ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelectStop(stop) }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(TranziColors.modeColor(stop.type))
                            )
                            Column(
                                Modifier
                                    .weight(1f)
                                    .padding(start = 12.dp)
                            ) {
                                Text(
                                    stop.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    stop.typeLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (stop.lines.isNotEmpty()) {
                                    Spacer(Modifier.height(6.dp))
                                    LineBadges(stop.lines, stop.type, max = 6)
                                }
                            }
                            Icon(
                                TranziIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
