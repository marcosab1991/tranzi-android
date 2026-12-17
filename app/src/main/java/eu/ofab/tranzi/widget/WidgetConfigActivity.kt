package eu.ofab.tranzi.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.ofab.tranzi.data.FavoritesStore
import eu.ofab.tranzi.data.Stop
import eu.ofab.tranzi.ui.GlassPanel
import eu.ofab.tranzi.ui.LineBadges
import eu.ofab.tranzi.ui.PrimaryButton
import eu.ofab.tranzi.ui.StopTypeLabel
import eu.ofab.tranzi.ui.TranziColors
import eu.ofab.tranzi.ui.TranziTheme

/**
 * Configuración al añadir (o reconfigurar) el widget: elegir qué paradas
 * favoritas se muestran, hasta [FavoritesStore.MAX_WIDGET_STOPS].
 */
class WidgetConfigActivity : ComponentActivity() {

    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Si el usuario sale sin guardar, el widget no se coloca.
        setResult(Activity.RESULT_CANCELED)
        widgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val store = FavoritesStore(this)
        setContent {
            TranziTheme {
                ConfigScreen(
                    store = store,
                    onSave = { chosen ->
                        store.setWidgetStops(chosen)
                        TranziWidgetProvider.requestUpdate(this)
                        setResult(
                            Activity.RESULT_OK,
                            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                        )
                        finish()
                    }
                )
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun ConfigScreen(store: FavoritesStore, onSave: (List<Stop>) -> Unit) {
    val favorites = remember { store.favorites() }
    var chosen by remember {
        mutableStateOf(store.widgetStops().filter { w ->
            favorites.any { it.id == w.id && it.type == w.type }
        })
    }

    fun key(stop: Stop) = "${stop.type}-${stop.id}"
    fun isChosen(stop: Stop) = chosen.any { key(it) == key(stop) }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(20.dp)
    ) {
        Text(
            "Paradas del widget",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Elige hasta ${FavoritesStore.MAX_WIDGET_STOPS} paradas favoritas. " +
                "El widget mostrará las próximas llegadas de cada una.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))

        if (favorites.isEmpty()) {
            GlassPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp)) {
                    Text(
                        "Aún no tienes favoritas",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Guarda el widget igualmente y marca paradas con ★ en la " +
                            "app; aparecerán aquí y en el widget.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(favorites, key = { key(it) }) { stop ->
                    val selected = isChosen(stop)
                    GlassPanel(
                        Modifier.fillMaxWidth(),
                        cornerRadius = 16,
                        onClick = {
                            chosen = if (selected) {
                                chosen.filterNot { key(it) == key(stop) }
                            } else if (chosen.size < FavoritesStore.MAX_WIDGET_STOPS) {
                                chosen + stop
                            } else {
                                chosen
                            }
                        }
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .size(10.dp)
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
                                    fontWeight = FontWeight.SemiBold
                                )
                                StopTypeLabel(stop)
                                if (stop.lines.isNotEmpty()) {
                                    Spacer(Modifier.height(6.dp))
                                    LineBadges(stop.lines, stop.type, max = 6)
                                }
                            }
                            Checkbox(
                                checked = selected,
                                onCheckedChange = null,
                                colors = CheckboxDefaults.colors(
                                    checkedColor = TranziColors.Blue
                                )
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        PrimaryButton(
            text = if (chosen.isEmpty()) "Guardar sin paradas"
            else "Guardar (${chosen.size} en el widget)",
            onClick = { onSave(chosen) },
            modifier = Modifier.fillMaxWidth()
        )
    }
}
