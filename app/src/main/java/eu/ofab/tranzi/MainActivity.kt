package eu.ofab.tranzi

import eu.ofab.tranzi.routing.RoutingUpdateStore
import eu.ofab.tranzi.ui.RoutingHolder

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.ofab.tranzi.data.Arrival
import eu.ofab.tranzi.data.FavoritesStore
import eu.ofab.tranzi.data.Stop
import eu.ofab.tranzi.data.TranziApi
import eu.ofab.tranzi.ui.ArrivalRow
import eu.ofab.tranzi.ui.GlassButton
import eu.ofab.tranzi.ui.GlassPanel
import eu.ofab.tranzi.ui.GlassSearchField
import eu.ofab.tranzi.ui.LineBadges
import eu.ofab.tranzi.ui.MapScreen
import eu.ofab.tranzi.ui.PrimaryButton
import eu.ofab.tranzi.ui.StarButton
import eu.ofab.tranzi.ui.StopTypeLabel
import eu.ofab.tranzi.ui.TranziColors
import eu.ofab.tranzi.ui.TranziTheme
import eu.ofab.tranzi.widget.TranziWidgetProvider
import eu.ofab.tranzi.widget.WidgetCache
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import eu.ofab.tranzi.widget.TranziWidgetProvider as WProv
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.osmdroid.util.GeoPoint

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TranziTheme {
                TranziApp()
            }
        }
    }
}

@Composable
private fun TranziApp() {
    val context = LocalContext.current
    val store = remember { FavoritesStore(context) }
    // Sin menú inferior: mapa a pantalla completa y Favoritos como capa
    // que se abre desde la ★ de la barra superior de búsqueda.
    var showFavorites by remember { mutableStateOf(false) }
    var mapCenter by remember { mutableStateOf<GeoPoint?>(null) }
    var mapZoom by remember { mutableStateOf(15.0) }
    var selected by remember { mutableStateOf<Stop?>(null) }
    var mapDestination by remember { mutableStateOf<Stop?>(null) }
    var favoritesVersion by remember { mutableIntStateOf(0) }

    BackHandler(enabled = selected != null) { selected = null }
    BackHandler(enabled = selected == null && showFavorites) {
        showFavorites = false
    }

    // Al volver a la app, refrescar el widget: WorkManager solo no
    // bastaba en MIUI/HyperOS y quedaba con datos de madrugada.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                TranziWidgetProvider.requestUpdate(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        MapScreen(
            store = store,
            favoritesVersion = favoritesVersion,
            onFavoritesChanged = { favoritesVersion++ },
            onOpenDetail = { selected = it },
            initialCenter = mapCenter,
            initialZoom = mapZoom,
            onCameraChanged = { center, zoom ->
                mapCenter = center
                mapZoom = zoom
            },
            pendingDestination = mapDestination,
            onPendingDestinationConsumed = { mapDestination = null },
            onOpenFavorites = { showFavorites = true }
        )
        if (showFavorites) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                FavoritesScreen(
                    store = store,
                    favoritesVersion = favoritesVersion,
                    onStopClick = { selected = it },
                    onGoSearch = { showFavorites = false },
                    onFavoritesChanged = { favoritesVersion++ },
                    onClose = { showFavorites = false }
                )
            }
        }
        val stop = selected
        if (stop != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                StopDetailScreen(
                    stop = stop,
                    store = store,
                    onBack = { selected = null },
                    onDirections = {
                        mapDestination = stop
                        selected = null
                        showFavorites = false
                    },
                    onFavoritesChanged = { favoritesVersion++ }
                )
            }
        }
    }
}

@Composable
private fun ScreenHeader(title: String, subtitle: String? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(R.drawable.ic_tranzi_logo),
            contentDescription = null,
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(9.dp))
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Aviso de proyecto independiente/no oficial, con el mismo texto ya
 * publicado en https://tranzi.of-ab.eu/sobre-los-datos
 */
@Composable
private fun DisclaimerPanel() {
    val context = LocalContext.current
    GlassPanel(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        cornerRadius = 16
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                "Aviso importante: Tranzi es una aplicación independiente. " +
                    "No es una aplicación oficial y no representa a FGV, " +
                    "Metrovalencia, EMT València, TMB, TRAM d'Alacant, la " +
                    "Generalitat Valenciana ni el Ayuntamiento de València, " +
                    "ni está asociada o avalada por ninguna de estas " +
                    "organizaciones. Para información oficial, consulta " +
                    "siempre al operador correspondiente.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Sobre los datos · tranzi.of-ab.eu/sobre-los-datos",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = TranziColors.Blue,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://tranzi.of-ab.eu/sobre-los-datos")
                                )
                            )
                        }
                    }
                    .padding(vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun FavoritesScreen(
    store: FavoritesStore,
    favoritesVersion: Int,
    onStopClick: (Stop) -> Unit,
    onGoSearch: () -> Unit,
    onFavoritesChanged: () -> Unit,
    onClose: () -> Unit = {}
) {
    val context = LocalContext.current
    val favorites = remember(favoritesVersion) { store.favorites() }
    val widgetStops = remember(favoritesVersion) { store.widgetStops() }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                ScreenHeader("Favoritos", "Tus paradas y las del widget")
            }
            Text(
                "✕",
                modifier = Modifier
                    .clickable { onClose() }
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                fontSize = 20.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        DisclaimerPanel()
        if (favorites.isEmpty()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("★", fontSize = 42.sp, color = TranziColors.StarAmber)
                Spacer(Modifier.height(12.dp))
                Text(
                    "Aún no tienes paradas favoritas",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Busca una parada de EMT o Metrovalencia en el mapa y márcala con ★. " +
                        "Podrás poner varias en el widget de inicio.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(20.dp))
                PrimaryButton("Buscar en el mapa", onGoSearch)
            }
            return@Column
        }

        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                GlassPanel(Modifier.fillMaxWidth(), cornerRadius = 16) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            "Widget de inicio · ${widgetStops.size}/${FavoritesStore.MAX_WIDGET_STOPS} paradas",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Toca «En widget» en cada parada para añadirla o quitarla. " +
                                "El widget muestra las próximas llegadas de todas a la vez.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        WidgetDiagPanel(store)
                    }
                }
            }
            items(favorites, key = { "${it.type}-${it.id}" }) { stop ->
                val inWidget = widgetStops.any { it.id == stop.id && it.type == stop.type }
                StopCard(
                    stop = stop,
                    isFavorite = true,
                    inWidget = inWidget,
                    onClick = { onStopClick(stop) },
                    onToggleFavorite = {
                        store.toggleFavorite(stop)
                        onFavoritesChanged()
                        TranziWidgetProvider.requestUpdate(context)
                    },
                    onToggleWidget = {
                        store.toggleWidgetStop(stop)
                        onFavoritesChanged()
                        TranziWidgetProvider.requestUpdate(context)
                    }
                )
            }
        }
    }
}

@Composable
private fun StopDetailScreen(
    stop: Stop,
    store: FavoritesStore,
    onBack: () -> Unit,
    onDirections: () -> Unit,
    onFavoritesChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var arrivals by remember(stop.id, stop.type) { mutableStateOf<List<Arrival>>(emptyList()) }
    var loading by remember(stop.id, stop.type) { mutableStateOf(true) }
    var error by remember(stop.id, stop.type) { mutableStateOf<String?>(null) }
    var isFavorite by remember(stop.id, stop.type) { mutableStateOf(store.isFavorite(stop)) }
    var inWidget by remember(stop.id, stop.type) { mutableStateOf(store.isInWidget(stop)) }
    var widgetFull by remember { mutableStateOf(false) }

    suspend fun load() {
        try {
            arrivals = TranziApi.arrivals(stop)
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Error obteniendo tiempos"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(stop.id, stop.type) {
        while (true) {
            load()
            delay(30_000)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 20.dp, top = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "←",
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onBack() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                fontSize = 22.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
            Column(Modifier.weight(1f)) {
                Text(
                    stop.name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                StopTypeLabel(stop)
            }
            StarButton(isFavorite, onClick = {
                isFavorite = store.toggleFavorite(stop)
                inWidget = store.isInWidget(stop)
                onFavoritesChanged()
                TranziWidgetProvider.requestUpdate(context)
            })
        }

        GlassPanel(
            Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Column(Modifier.padding(16.dp)) {
                if (stop.lines.isNotEmpty()) {
                    LineBadges(stop.lines, stop.type)
                    Spacer(Modifier.height(14.dp))
                }
                PrimaryButton(
                    text = "➔ Cómo llegar",
                    onClick = onDirections,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton(
                        text = if (isFavorite) "★ Favorita" else "☆ Favorita",
                        active = isFavorite,
                        onClick = {
                            isFavorite = store.toggleFavorite(stop)
                            inWidget = store.isInWidget(stop)
                            onFavoritesChanged()
                            TranziWidgetProvider.requestUpdate(context)
                        },
                        modifier = Modifier.weight(1f)
                    )
                    GlassButton(
                        text = if (inWidget) "▦ En el widget" else "▦ Añadir al widget",
                        active = inWidget,
                        onClick = {
                            if (!isFavorite) {
                                store.ensureFavorite(stop)
                                isFavorite = true
                            }
                            val wasIn = inWidget
                            inWidget = store.toggleWidgetStop(stop)
                            widgetFull = !wasIn && !inWidget
                            onFavoritesChanged()
                            TranziWidgetProvider.requestUpdate(context)
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (widgetFull) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "El widget ya tiene ${FavoritesStore.MAX_WIDGET_STOPS} paradas. " +
                            "Quita una en Favoritos para añadir esta.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(TranziColors.EtaGreen)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "Próximas llegadas",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Text(
                "↻ Actualizar",
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        loading = true
                        scope.launch { load() }
                    }
                    .padding(8.dp),
                style = MaterialTheme.typography.labelLarge,
                color = TranziColors.Blue
            )
        }
        Spacer(Modifier.height(6.dp))

        when {
            loading && arrivals.isEmpty() -> Box(
                Modifier.fillMaxSize(), contentAlignment = Alignment.Center
            ) { CircularProgressIndicator(color = TranziColors.Blue) }

            error != null && arrivals.isEmpty() -> Column(
                Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    error!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.height(14.dp))
                PrimaryButton("Reintentar", onClick = {
                    loading = true
                    scope.launch { load() }
                })
            }

            arrivals.isEmpty() -> MessageText("Sin llegadas previstas ahora mismo.")

            else -> LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (error != null) {
                    item {
                        Text(
                            "No se pudo actualizar; mostrando los últimos tiempos.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                items(arrivals) { arrival -> ArrivalRow(arrival, stop.type) }
            }
        }
    }
}

@Composable
private fun StopCard(
    stop: Stop,
    isFavorite: Boolean,
    inWidget: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: (() -> Unit)?,
    onToggleWidget: (() -> Unit)?
) {
    GlassPanel(Modifier.fillMaxWidth(), cornerRadius = 16, onClick = onClick) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(11.dp)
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
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                StopTypeLabel(stop)
                if (stop.lines.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    LineBadges(stop.lines, stop.type)
                }
                if (onToggleWidget != null) {
                    Spacer(Modifier.height(10.dp))
                    GlassButton(
                        text = if (inWidget) "▦ En widget" else "▦ Añadir al widget",
                        active = inWidget,
                        onClick = onToggleWidget
                    )
                }
            }
            if (onToggleFavorite != null) {
                StarButton(isFavorite, onToggleFavorite, sizeSp = 24)
            } else if (isFavorite) {
                Text("★", fontSize = 20.sp, color = TranziColors.StarAmber)
            }
        }
    }
}

@Composable
private fun MessageText(text: String) {
    Box(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Diagnóstico del widget visible en la app: cuándo se intentó/consiguió
 * el último refresco, por qué vía y con qué error. Si en HyperOS el
 * refresco en segundo plano no llega, aquí se ve y se puede forzar.
 */
@Composable
private fun WidgetDiagPanel(store: FavoritesStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    val diag = remember(tick) { WidgetCache.diag(context) }
    fun hhmm(ms: Long) = if (ms <= 0) "nunca" else
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
    val stale = diag.lastSuccessAt <= 0 ||
        System.currentTimeMillis() - diag.lastSuccessAt > 60L * 60L * 1000L
    Spacer(Modifier.height(10.dp))
    Text(
        store.widgetDiagnostic(),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(4.dp))
    Text(
        RoutingUpdateStore.infoLine(context, RoutingHolder.data?.generated),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(4.dp))
    Text(
        "Render widget · ${hhmm(diag.renderAt)} · ids ${diag.renderIds}" +
            " · paradas ${diag.renderStops} · #${diag.renderSeq}" +
            (diag.renderLabel?.let { " · enviado «$it»" } ?: "") +
            (diag.renderError?.let { " · error: $it" } ?: ""),
        style = MaterialTheme.typography.bodySmall,
        color = if (diag.renderError != null) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(4.dp))
    Text(
        "Widget · último refresco ${hhmm(diag.lastSuccessAt)}" +
            " · intento ${hhmm(diag.lastAttemptAt)}" +
            (diag.source?.let { " ($it)" } ?: "") +
            (diag.lastError?.let { " · error: $it" } ?: ""),
        style = MaterialTheme.typography.bodySmall,
        color = if (stale) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(4.dp))
    Text(
        "Último toque ↻ en el widget · ${hhmm(diag.tapAt)}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(4.dp))
    val exact = WProv.canExact(context)
    val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as PowerManager
    val batteryFree = pm.isIgnoringBatteryOptimizations(context.packageName)
    Text(
        "Sin servicio en primer plano (v1.15)" +
            (diag.serviceError?.let { " · error: $it" } ?: "") +
            " · próxima alarma ${hhmm(diag.nextAlarmAt)}" +
            " (${if (exact) "exacta" else "sin permiso exacto"})" +
            (diag.alarmError?.let { " · error alarma: $it" } ?: "") +
            " · batería ${if (batteryFree) "sin restricciones" else "restringida"}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (!batteryFree || !exact) {
        Spacer(Modifier.height(6.dp))
        Text(
            "HyperOS ha revocado permisos al actualizar la app " +
                "(batería ${if (batteryFree) "ok" else "restringida"}, " +
                "alarmas exactas ${if (exact) "ok" else "sin permiso"}): " +
                "vuelve a concederlos con los botones de abajo.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }
    if (stale) {
        Spacer(Modifier.height(6.dp))
        Text(
            "Si no se actualiza solo, en HyperOS suele ser el ahorro de " +
                "batería: Ajustes de la app → Batería → Sin restricciones, " +
                "y activa «Inicio automático».",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    Spacer(Modifier.height(6.dp))
    Text(
        "Si en inicio sigue vacío pese a este diagnóstico, quita el " +
            "widget y vuelve a añadirlo: HyperOS puede quedarse con el " +
            "layout antiguo del widget ya colocado.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassButton("↻ Actualizar widget ahora", onClick = {
            TranziWidgetProvider.requestUpdate(context)
            scope.launch { delay(3_000); tick++ }
        })
        GlassButton("Alarmas exactas", onClick = {
            runCatching {
                if (Build.VERSION.SDK_INT >= 31) context.startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:" + context.packageName))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        })
        GlassButton("Batería sin restricciones", onClick = {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + context.packageName))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        })
        if (stale) {
            GlassButton("Ajustes de la app", onClick = {
                runCatching {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + context.packageName)
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            })
        }
    }
}
