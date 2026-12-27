package eu.ofab.tranzi

import eu.ofab.tranzi.routing.RoutingUpdateStore
import eu.ofab.tranzi.ui.RoutingHolder

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.graphics.graphicsLayer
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
import eu.ofab.tranzi.ui.ArrivalSkeleton
import eu.ofab.tranzi.ui.DraggableSheet
import eu.ofab.tranzi.ui.EmptyState
import eu.ofab.tranzi.ui.GlassButton
import eu.ofab.tranzi.ui.GlassPanel
import eu.ofab.tranzi.ui.LineBadges
import eu.ofab.tranzi.ui.LiveDot
import eu.ofab.tranzi.ui.LocalReducedMotion
import eu.ofab.tranzi.ui.MapScreen
import eu.ofab.tranzi.ui.PrimaryButton
import eu.ofab.tranzi.ui.SheetAnchor
import eu.ofab.tranzi.ui.StarButton
import eu.ofab.tranzi.ui.StopTypeLabel
import eu.ofab.tranzi.ui.TranziColors
import eu.ofab.tranzi.ui.TranziIconButton
import eu.ofab.tranzi.ui.TranziIcons
import eu.ofab.tranzi.ui.TranziTheme
import eu.ofab.tranzi.ui.rememberReducedMotion
import eu.ofab.tranzi.ui.staggerIn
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
                // Reduced motion do sistema para toda a app (v1.26).
                CompositionLocalProvider(
                    LocalReducedMotion provides rememberReducedMotion()
                ) {
                    TranziApp()
                }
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
    var favoritesDismissRequest by remember { mutableIntStateOf(0) }
    var mapCenter by remember { mutableStateOf<GeoPoint?>(null) }
    var mapZoom by remember { mutableStateOf(15.0) }
    var selected by remember { mutableStateOf<Stop?>(null) }
    // Última paragem do detalhe, para a saída animada ter conteúdo.
    var detailStop by remember { mutableStateOf<Stop?>(null) }
    LaunchedEffect(selected) { if (selected != null) detailStop = selected }
    var mapDestination by remember { mutableStateOf<Stop?>(null) }
    var favoritesVersion by remember { mutableIntStateOf(0) }

    BackHandler(enabled = selected != null) { selected = null }
    BackHandler(enabled = selected == null && showFavorites) {
        // A folha desliza para fora antes de fechar.
        favoritesDismissRequest++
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
        // Favoritos como folha expandida sobre o mapa (v1.26): o
        // contexto do mapa mantém-se e arrastar para baixo volta.
        if (showFavorites) {
            FavoritesSheet(
                store = store,
                favoritesVersion = favoritesVersion,
                dismissRequest = favoritesDismissRequest,
                onStopClick = { selected = it },
                onFavoritesChanged = { favoritesVersion++ },
                onDismiss = { showFavorites = false }
            )
        }
        val reduced = LocalReducedMotion.current
        AnimatedVisibility(
            visible = selected != null,
            enter = if (reduced) {
                fadeIn(tween(140))
            } else {
                slideInHorizontally(tween(280)) { it / 3 } + fadeIn(tween(200))
            },
            exit = if (reduced) {
                fadeOut(tween(120))
            } else {
                slideOutHorizontally(tween(240)) { it / 3 } + fadeOut(tween(160))
            }
        ) {
            val stop = detailStop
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
}

/**
 * Aviso de proyecto independiente/no oficial, con el mismo texto ya
 * publicado en https://tranzi.of-ab.eu/sobre-los-datos
 */
@Composable
private fun DisclaimerPanel() {
    val context = LocalContext.current
    GlassPanel(
        Modifier.fillMaxWidth(),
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

/**
 * Favoritos como folha expandida sobre o mapa (v1.26): cada favorito
 * mostra as próximas chegadas ao vivo, swipe para remover com
 * desfazer (a estrela continua como via sem gesto) e arrastar a
 * folha para baixo volta ao mapa onde estava. O detalhe completo
 * continua a existir ao tocar num favorito.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FavoritesSheet(
    store: FavoritesStore,
    favoritesVersion: Int,
    dismissRequest: Int,
    onStopClick: (Stop) -> Unit,
    onFavoritesChanged: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val favorites = remember(favoritesVersion) { store.favorites() }
    val widgetStops = remember(favoritesVersion) { store.widgetStops() }
    val snackbarHost = remember { SnackbarHostState() }

    fun removeWithUndo(stop: Stop) {
        val wasInWidget = store.isInWidget(stop)
        store.toggleFavorite(stop)
        onFavoritesChanged()
        TranziWidgetProvider.requestUpdate(context)
        scope.launch {
            val result = snackbarHost.showSnackbar(
                message = "«${stop.name}» quitada de favoritos",
                actionLabel = "Deshacer",
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                store.ensureFavorite(stop)
                if (wasInWidget && !store.isInWidget(stop)) {
                    store.toggleWidgetStop(stop)
                }
                onFavoritesChanged()
                TranziWidgetProvider.requestUpdate(context)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        DraggableSheet(
            initialAnchor = SheetAnchor.Expanded,
            peekHeight = 200.dp,
            halfFraction = 0.55f,
            dismissRequest = dismissRequest,
            onDismiss = onDismiss,
            header = { _, dismiss ->
                Row(
                    Modifier.padding(start = 20.dp, end = 8.dp, bottom = 2.dp),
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
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Favoritos",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Tus paradas y las del widget",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TranziIconButton(
                        icon = TranziIcons.Close,
                        contentDescription = "Cerrar favoritos",
                        onClick = dismiss,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        ) { _ ->
            if (favorites.isEmpty()) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        TranziIcons.StarBorder,
                        contentDescription = null,
                        tint = TranziColors.StarAmber,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Aún no tienes paradas favoritas",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Busca una parada de EMT o Metrovalencia en el mapa " +
                            "y márcala con la estrella. Podrás poner varias " +
                            "en el widget de inicio.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(20.dp))
                    PrimaryButton("Buscar en el mapa", onDismiss)
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        GlassPanel(Modifier.fillMaxWidth(), cornerRadius = 16) {
                            Column(Modifier.padding(14.dp)) {
                                Text(
                                    "Widget de inicio · ${widgetStops.size}/" +
                                        "${FavoritesStore.MAX_WIDGET_STOPS} paradas",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "Toca «En widget» en cada parada para " +
                                        "añadirla o quitarla. El widget muestra " +
                                        "las próximas llegadas de todas a la vez. " +
                                        "Desliza un favorito para quitarlo.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant
                                )
                                WidgetDiagPanel(store)
                            }
                        }
                    }
                    items(
                        favorites,
                        key = { "${it.type}-${it.id}" }
                    ) { stop ->
                        val inWidget = widgetStops.any {
                            it.id == stop.id && it.type == stop.type
                        }
                        val dismissState = rememberSwipeToDismissBoxState(
                            confirmValueChange = { value ->
                                if (value == SwipeToDismissBoxValue.EndToStart) {
                                    removeWithUndo(stop)
                                    true
                                } else {
                                    false
                                }
                            }
                        )
                        SwipeToDismissBox(
                            state = dismissState,
                            enableDismissFromStartToEnd = false,
                            backgroundContent = {
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(
                                            TranziColors.BusRed
                                                .copy(alpha = 0.85f)
                                        )
                                        .padding(horizontal = 20.dp),
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    Icon(
                                        TranziIcons.Delete,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            }
                        ) {
                            FavoriteStopCard(
                                stop = stop,
                                inWidget = inWidget,
                                index = favorites.indexOf(stop),
                                onClick = { onStopClick(stop) },
                                onToggleFavorite = { removeWithUndo(stop) },
                                onToggleWidget = {
                                    store.toggleWidgetStop(stop)
                                    onFavoritesChanged()
                                    TranziWidgetProvider.requestUpdate(context)
                                }
                            )
                        }
                    }
                    item { DisclaimerPanel() }
                }
            }
        }
        SnackbarHost(
            hostState = snackbarHost,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp)
        )
    }
}

/** Cartão de favorito com próximas chegadas ao vivo (refresca 45 s). */
@Composable
private fun FavoriteStopCard(
    stop: Stop,
    inWidget: Boolean,
    index: Int,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleWidget: () -> Unit
) {
    var arrivals by remember(stop.id, stop.type) {
        mutableStateOf<List<Arrival>?>(null)
    }
    LaunchedEffect(stop.id, stop.type) {
        while (true) {
            arrivals = try {
                TranziApi.arrivals(stop)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                arrivals ?: emptyList()
            }
            delay(45_000)
        }
    }
    GlassPanel(
        Modifier
            .fillMaxWidth()
            .staggerIn(index),
        cornerRadius = 16,
        onClick = onClick
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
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
                }
                StarButton(true, onToggleFavorite, sizeSp = 24)
            }
            Spacer(Modifier.height(10.dp))
            when {
                arrivals == null -> ArrivalSkeleton(rows = 1)
                arrivals!!.isEmpty() -> Text(
                    "Sin llegadas previstas ahora mismo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    arrivals!!.take(2).forEach { arrival ->
                        ArrivalRow(arrival, stop.type)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            GlassButton(
                text = if (inWidget) "En widget" else "Añadir al widget",
                icon = TranziIcons.Widgets,
                active = inWidget,
                onClick = onToggleWidget
            )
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
            TranziIconButton(
                icon = TranziIcons.ArrowBack,
                contentDescription = "Volver",
                onClick = onBack,
                tint = MaterialTheme.colorScheme.onSurface,
                iconSize = 24.dp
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
                    text = "Cómo llegar",
                    icon = TranziIcons.Directions,
                    onClick = onDirections,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton(
                        text = "Favorita",
                        icon = if (isFavorite) TranziIcons.Star
                        else TranziIcons.StarBorder,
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
                        text = if (inWidget) "En el widget" else "Añadir al widget",
                        icon = TranziIcons.Widgets,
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
            LiveDot(sizeDp = 8)
            Spacer(Modifier.width(8.dp))
            Text(
                "Próximas llegadas",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            val reducedMotion = LocalReducedMotion.current
            val refreshSpin by animateFloatAsState(
                targetValue = if (loading) 360f else 0f,
                animationSpec = tween(600),
                label = "refreshSpin"
            )
            Row(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        loading = true
                        scope.launch { load() }
                    }
                    .padding(horizontal = 10.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    TranziIcons.Refresh,
                    contentDescription = null,
                    tint = TranziColors.Blue,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer {
                            rotationZ = if (reducedMotion) 0f else refreshSpin
                        }
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "Actualizar",
                    style = MaterialTheme.typography.labelLarge,
                    color = TranziColors.Blue
                )
            }
        }
        Spacer(Modifier.height(6.dp))

        when {
            loading && arrivals.isEmpty() -> ArrivalSkeleton(
                rows = 4,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )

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

            arrivals.isEmpty() -> EmptyState(
                icon = TranziIcons.Schedule,
                title = "Sin llegadas previstas ahora mismo",
                subtitle = "Vuelve a intentarlo en unos minutos",
                modifier = Modifier.padding(top = 24.dp)
            )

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
                items(arrivals.withIndex().toList(),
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
        "Último toque de refresco en el widget · ${hhmm(diag.tapAt)}",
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
        GlassButton(
            "Actualizar widget ahora",
            icon = TranziIcons.Refresh,
            onClick = {
            TranziWidgetProvider.requestUpdate(context)
            scope.launch { delay(3_000); tick++ }
            }
        )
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
