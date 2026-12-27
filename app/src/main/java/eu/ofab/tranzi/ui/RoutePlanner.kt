package eu.ofab.tranzi.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import eu.ofab.tranzi.R
import eu.ofab.tranzi.data.Stop
import eu.ofab.tranzi.data.TranziApi
import eu.ofab.tranzi.routing.LiveAdjust
import eu.ofab.tranzi.routing.Raptor
import eu.ofab.tranzi.routing.RouteGeometry
import eu.ofab.tranzi.routing.RoutingData
import eu.ofab.tranzi.routing.RoutingUpdateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.roundToInt

/** Caché del planificador local: cargar routing.bin una sola vez por proceso. */
object RoutingHolder {
    @Volatile
    var data: RoutingData? = null
    @Volatile
    var raptor: Raptor? = null

    suspend fun load(context: Context): Pair<RoutingData, Raptor> {
        data?.let { d -> raptor?.let { r -> return d to r } }
        return withContext(Dispatchers.IO) {
            // Primero la caché descargada; si no hay o es inválida, el asset.
            val d = RoutingUpdateStore.cachedData(context)
                ?: context.assets.open("routing.bin").use { RoutingData.load(it) }
            val r = Raptor(d)
            data = d
            raptor = r
            // Actualización en segundo plano: no bloquea el enrutado.
            Thread {
                RoutingUpdateStore.checkAndDownload(context)?.let { fresh ->
                    data = fresh
                    raptor = Raptor(fresh)
                }
            }.start()
            d to r
        }
    }
}

/**
 * Origen o destino elegido en el mapa: una parada del GTFS local o un
 * punto por coordenadas (lugar OSM, coordenadas escritas, mi ubicación).
 * Lleva siempre lat/lng para poder centrar el mapa y poner el pin.
 */
sealed interface PlaceChoice {
    val label: String
    val lat: Double
    val lng: Double
    fun toPlace(): Raptor.Place
    fun latLng() = RouteGeometry.LatLng(lat, lng)

    data class StopChoice(
        val stopIdx: Int,
        override val label: String,
        override val lat: Double,
        override val lng: Double
    ) : PlaceChoice {
        override fun toPlace() = Raptor.Place.AtStop(stopIdx)
    }

    data class Point(
        override val label: String,
        override val lat: Double,
        override val lng: Double
    ) : PlaceChoice {
        override fun toPlace() = Raptor.Place.AtPoint(lat, lng, label)
    }
}

@Composable
fun PlacePicker(
    data: RoutingData,
    label: String,
    placeholder: String,
    choice: PlaceChoice?,
    onChoice: (PlaceChoice?) -> Unit,
    extraAction: Pair<String, () -> Unit>? = null,
    nearPoint: () -> Pair<Double, Double>? = { null }
) {
    var query by remember(choice) { mutableStateOf(choice?.label ?: "") }
    var places by remember { mutableStateOf<List<TranziApi.PlaceResult>>(emptyList()) }
    var searchingPlaces by remember { mutableStateOf(false) }
    val results = remember(query, choice) {
        if (choice != null || query.trim().length < 2) emptyList()
        else searchRoutingStops(data, query)
    }
    // Lugares/direcciones de OpenStreetMap (Nominatim), como la web.
    LaunchedEffect(query, choice) {
        places = emptyList()
        if (choice != null || query.trim().length < 3) return@LaunchedEffect
        TranziApi.parseCoordinates(query)?.let {
            places = listOf(it)
            return@LaunchedEffect
        }
        delay(450) // debounce: Nominatim pide máximo 1 petición/segundo
        searchingPlaces = true
        try {
            val near = nearPoint()
            places = TranziApi.searchPlaces(query, near?.first, near?.second)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            places = emptyList()
        } finally {
            searchingPlaces = false
        }
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label.uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            if (extraAction != null) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { extraAction.second() }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        TranziIcons.MyLocation,
                        contentDescription = null,
                        tint = TranziColors.Blue,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        extraAction.first,
                        style = MaterialTheme.typography.labelLarge,
                        color = TranziColors.Blue
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        GlassSearchField(
            query = query,
            onQueryChange = {
                query = it
                if (choice != null && it != choice.label) onChoice(null)
            },
            placeholder = placeholder,
            searching = searchingPlaces
        )
        if (results.isNotEmpty() || places.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            GlassPanel(Modifier.fillMaxWidth(), cornerRadius = 16) {
                Column(
                    Modifier
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 4.dp)
                ) {
                    results.forEachIndexed { index, stopIdx ->
                        val stop = data.stops[stopIdx]
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .staggerIn(index)
                                .clickable {
                                    val text = stopLabel(data, stopIdx)
                                    query = text
                                    onChoice(PlaceChoice.StopChoice(stopIdx, text, stop.lat, stop.lng))
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(TranziColors.modeColor(stop.type))
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    stop.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    stop.typeLabel +
                                        if (stop.mode == RoutingData.MODE_BUS) " · ${stop.gtfsId}" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    if (places.isNotEmpty()) {
                        Text(
                            "LUGARES · OPENSTREETMAP",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                        places.forEachIndexed { index, place ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .staggerIn(index)
                                    .clickable {
                                        query = place.name
                                        onChoice(
                                            PlaceChoice.Point(place.name, place.lat, place.lng)
                                        )
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    TranziIcons.Place,
                                    contentDescription = null,
                                    tint = TranziColors.BusRed,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        place.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        place.displayName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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

private fun stopLabel(data: RoutingData, stopIdx: Int): String {
    val stop = data.stops[stopIdx]
    return if (stop.mode == RoutingData.MODE_BUS) "${stop.name} (${stop.gtfsId})"
    else "${stop.name} · Metro"
}

private fun normalize(text: String): String =
    Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")

private fun searchRoutingStops(data: RoutingData, query: String): List<Int> {
    val q = normalize(query.trim())
    return data.stops.indices
        .mapNotNull { idx ->
            val stop = data.stops[idx]
            val name = normalize(stop.name)
            val score = when {
                stop.gtfsId == q -> 0
                name.startsWith(q) -> 1
                name.contains(q) -> 2
                else -> return@mapNotNull null
            }
            idx to score
        }
        .sortedWith(compareBy({ it.second }, { data.stops[it.first].mode }, { data.stops[it.first].name }))
        .take(8)
        .map { it.first }
}

fun lastKnownLocation(context: Context): PlaceChoice.Point? {
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val loc = try {
        lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
    } catch (e: SecurityException) {
        null
    }
    return loc?.let { PlaceChoice.Point("Mi ubicación", it.latitude, it.longitude) }
}

/**
 * Ajusta una ruta GTFS con las llegadas en vivo de cada tramo en vehículo
 * que salga en los próximos ~25 min (origen y transbordos cercanos; más
 * lejos, la ETA actual no dice nada del viaje que cogerás). El retraso se
 * estima comparando la salida programada con la llegada real más cercana
 * de la misma línea y sentido (ver LiveAdjust). Sin red, ruta tal cual.
 */
suspend fun adjustWithLive(
    data: RoutingData,
    journey: Raptor.Journey,
    nowSec: Int
): LiveAdjust.AdjustedJourney {
    val delays = mutableMapOf<Int, Int>()
    val labels = mutableMapOf<Int, String>()
    journey.legs.forEachIndexed { index, leg ->
        if (leg.kind != Raptor.LegKind.RIDE) return@forEachIndexed
        val route = data.routes[leg.routeIdx]
        labels[index] = "${if (route.mode == RoutingData.MODE_BUS) route.shortName else LineColors.normalize(route.shortName)} en ${data.stops[leg.fromStop].name}"
        if (leg.departSec - nowSec > 25 * 60) return@forEachIndexed
        val arrivals = liveArrivalsForLeg(data, leg) ?: return@forEachIndexed
        val delay = LiveAdjust.estimateDelaySec(
            scheduledDepartSec = leg.departSec,
            nowSec = nowSec,
            arrivals = arrivals,
            headsign = leg.headsign
        )
        if (delay > 0) delays[index] = delay
    }
    return LiveAdjust.adjust(journey, delays, labels)
}

/**
 * Llegadas en vivo de la línea de un tramo en su parada de subida: bus EMT
 * directo al geoportal y metro vía API de Tranzi, localizando la estación
 * por nombre/coordenadas porque los ids difieren de los del GTFS.
 */
private suspend fun liveArrivalsForLeg(
    data: RoutingData,
    leg: Raptor.Leg
): List<LiveAdjust.LiveArrival>? {
    val route = data.routes[leg.routeIdx]
    val stop = data.stops[leg.fromStop]
    return try {
        val apiStop: Stop = if (stop.mode == RoutingData.MODE_BUS) {
            Stop(stop.gtfsId, "bus", stop.name, stop.lat, stop.lng, listOf(route.shortName))
        } else {
            TranziApi.searchStops(stop.name)
                .filter { it.type == "metro" }
                .minByOrNull {
                    Raptor.haversineMeters(stop.lat, stop.lng, it.lat, it.lng)
                } ?: return null
        }
        TranziApi.arrivals(apiStop)
            .filter {
                it.line.equals(route.shortName, ignoreCase = true) ||
                    it.line.equals("L${route.shortName}", ignoreCase = true) ||
                    LineColors.normalize(it.line) == LineColors.normalize(route.shortName)
            }
            .map { LiveAdjust.LiveArrival(it.destination, it.seconds ?: it.etaMinutes * 60) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}

fun hhmm(sec: Int): String = "%02d:%02d".format((sec / 3600) % 24, (sec / 60) % 60)

/**
 * Parada de la API (buscador/mapa) como destino del planificador local:
 * se resuelve a la parada GTFS equivalente (bus por id, metro por nombre
 * y cercanía) para no inventar un paseo de 0 m; si no está en el GTFS
 * local (MetroBus, TMB…), va como punto por coordenadas.
 */
fun resolveStopChoice(data: RoutingData?, stop: Stop): PlaceChoice {
    if (data != null && (stop.lat != 0.0 || stop.lng != 0.0)) {
        val idx = when (stop.type) {
            "bus" -> data.stops.indexOfFirst {
                it.mode == RoutingData.MODE_BUS && it.gtfsId == stop.id
            }
            "metro", "tram" -> data.stops.indices
                .filter {
                    data.stops[it].mode == RoutingData.MODE_METRO &&
                        data.stops[it].name.equals(stop.name, ignoreCase = true)
                }
                .minByOrNull {
                    Raptor.haversineMeters(
                        stop.lat, stop.lng, data.stops[it].lat, data.stops[it].lng
                    )
                } ?: -1
            else -> -1
        }
        if (idx >= 0) {
            val s = data.stops[idx]
            return PlaceChoice.StopChoice(idx, stop.name, s.lat, s.lng)
        }
    }
    return PlaceChoice.Point(stop.name, stop.lat, stop.lng)
}

/**
 * Calcula las rutas «salir ahora» entre origen y destino con RAPTOR local
 * y las ajusta con el vivo. [onGtfs] recibe primero las rutas GTFS tal
 * cual, para pintarlas ya mientras llega el ajuste en vivo.
 */
suspend fun computeJourneys(
    data: RoutingData,
    raptor: Raptor,
    origin: PlaceChoice,
    destination: PlaceChoice,
    onGtfs: (List<LiveAdjust.AdjustedJourney>) -> Unit
): List<LiveAdjust.AdjustedJourney> {
    val now = LocalTime.now()
    val today = LocalDate.now()
    val result = withContext(Dispatchers.Default) {
        raptor.routes(
            origin.toPlace(), destination.toPlace(), today.toEpochDay(),
            departAfterSec = now.toSecondOfDay(), count = 3
        )
    }
    if (result.isEmpty()) return emptyList()
    onGtfs(result.map { LiveAdjust.adjust(it, emptyMap()) })
    val nowSec = LocalTime.now().toSecondOfDay()
    return result.map { journey -> adjustWithLive(data, journey, nowSec) }
}

/**
 * Tarjeta de una ruta en la hoja inferior del mapa: cabeçalho
 * ancorado sempre visível (horas, duração, chips de linha por troço,
 * metros a pé) que expande para os passos quando selecionada
 * (padrão Apple Maps, v1.26), com progresso da viagem e troço atual
 * destacado. Tocar outra tarjeta la selecciona y el mapa redibuja
 * esa ruta.
 */
@Composable
fun JourneyCard(
    data: RoutingData,
    adjusted: LiveAdjust.AdjustedJourney,
    selected: Boolean,
    onSelect: () -> Unit
) {
    val journey = adjusted.journey
    val reduced = LocalReducedMotion.current
    val nowSec = remember(selected, adjusted.departSec) {
        LocalTime.now().toSecondOfDay()
    }
    // Progresso da viagem selecionada (0 antes de sair, 1 ao chegar).
    val totalSec = (adjusted.arriveSec - adjusted.departSec).coerceAtLeast(1)
    val progressTarget = ((nowSec - adjusted.departSec).toFloat() / totalSec)
        .coerceIn(0f, 1f)
    val progress by animateFloatAsState(
        targetValue = if (selected) progressTarget else 0f,
        animationSpec = tween(if (reduced) 140 else 500),
        label = "journeyProgress"
    )
    GlassPanel(
        Modifier.fillMaxWidth(),
        cornerRadius = 16,
        onClick = onSelect
    ) {
        Column(
            Modifier
                .animateContentSize(
                    if (reduced) tween(140) else sheetSpring(false)
                )
                .padding(14.dp)
        ) {
            // Cabeçalho ancorado: tempo total + chegada.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${hhmm(adjusted.departSec)} → ${hhmm(adjusted.arriveSec)}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (selected) TranziColors.Blue
                    else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "${(adjusted.arriveSec - adjusted.departSec + 59) / 60} min" + when {
                        journey.transfers == 0 -> " · directo"
                        journey.transfers == 1 -> " · 1 transbordo"
                        else -> " · ${journey.transfers} transbordos"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TranziColors.EtaGreen,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.width(6.dp))
                Icon(
                    TranziIcons.DirectionsWalk,
                    contentDescription = "A pie",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp)
                )
                Text(
                    " ${journey.walkMeters} m",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Icon(
                    if (selected) TranziIcons.ExpandLess
                    else TranziIcons.ExpandMore,
                    contentDescription = if (selected) {
                        "Pasos de la ruta visibles"
                    } else {
                        "Toca para ver los pasos"
                    },
                    tint = TranziColors.Blue,
                    modifier = Modifier.size(20.dp)
                )
            }
            // Secuencia de líneas del viaje, como en Google Maps.
            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                var first = true
                adjusted.legs.forEach { adjustedLeg ->
                    val leg = adjustedLeg.leg
                    if (leg.kind != Raptor.LegKind.RIDE) return@forEach
                    if (!first) {
                        Icon(
                            TranziIcons.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    first = false
                    val route = data.routes[leg.routeIdx]
                    LineBadge(
                        if (route.mode == RoutingData.MODE_BUS) route.shortName
                        else LineColors.normalize(route.shortName),
                        if (route.mode == RoutingData.MODE_BUS) "bus" else "metro",
                        gtfsRgb = route.colorRgb
                    )
                }
                if (adjusted.maxDelaySec >= LiveAdjust.MIN_DELAY_SEC) {
                    Icon(
                        TranziIcons.Warning,
                        contentDescription = null,
                        tint = Color(0xFFF59E0B),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        "+${(adjusted.maxDelaySec + 30) / 60} min en vivo",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFF59E0B),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            // Progresso do troço/viagem atual, só na rota selecionada
            // e depois de a viagem começar.
            AnimatedVisibility(
                visible = selected && progressTarget > 0f,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(140))
            ) {
                Column {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(
                                MaterialTheme.colorScheme.onSurfaceVariant
                                    .copy(alpha = 0.25f)
                            )
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(progress)
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(TranziColors.EtaGreen)
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        when {
                            progressTarget >= 1f -> "Llegada prevista " +
                                hhmm(adjusted.arriveSec)
                            else -> "En curso · " +
                                "${(progressTarget * 100).roundToInt()} % · " +
                                "llegada ${hhmm(adjusted.arriveSec)}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            // Passos ancorados sob o cabeçalho, com entrada animada.
            AnimatedVisibility(
                visible = selected,
                enter = fadeIn(tween(200)) +
                    slideInVertically(tween(240)) { -it / 6 },
                exit = fadeOut(tween(140)) +
                    slideOutVertically(tween(180)) { -it / 6 }
            ) {
                Column {
                    adjusted.warnings.forEach { warning ->
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                TranziIcons.Warning,
                                contentDescription = null,
                                tint = Color(0xFFF59E0B),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                warning,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFF59E0B)
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    adjusted.legs.forEachIndexed { index, adjustedLeg ->
                        val leg = adjustedLeg.leg
                        val isCurrent = nowSec in
                            adjustedLeg.departSec until adjustedLeg.arriveSec
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .staggerIn(index)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isCurrent) {
                                        TranziColors.EtaGreen.copy(alpha = 0.16f)
                                    } else {
                                        Color.Transparent
                                    }
                                )
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                hhmm(adjustedLeg.departSec),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (
                                    adjustedLeg.delaySec >=
                                    LiveAdjust.MIN_DELAY_SEC
                                ) {
                                    Color(0xFFF59E0B)
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.width(48.dp)
                            )
                            when (leg.kind) {
                                Raptor.LegKind.WALK -> {
                                    Icon(
                                        TranziIcons.DirectionsWalk,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "Andar ${leg.walkMeters} m" +
                                            (leg.toStop.takeIf { it >= 0 }
                                                ?.let {
                                                    " hasta ${data.stops[it].name}"
                                                }
                                                ?: " hasta destino"),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Raptor.LegKind.RIDE -> {
                                    val route = data.routes[leg.routeIdx]
                                    LineBadge(
                                        if (route.mode == RoutingData.MODE_BUS) {
                                            route.shortName
                                        } else {
                                            LineColors.normalize(route.shortName)
                                        },
                                        if (route.mode == RoutingData.MODE_BUS) {
                                            "bus"
                                        } else {
                                            "metro"
                                        },
                                        gtfsRgb = route.colorRgb
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "${data.stops[leg.fromStop].name} → " +
                                            "${data.stops[leg.toStop].name}" +
                                            if (leg.headsign.isNotBlank()) {
                                                " · dir. ${leg.headsign}"
                                            } else "",
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            if (isCurrent) {
                                LiveDot()
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                hhmm(adjustedLeg.arriveSec),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
