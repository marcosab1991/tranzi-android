package eu.ofab.tranzi.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.ofab.tranzi.data.Arrival
import eu.ofab.tranzi.data.Stop

/** Panel de cristal de la PWA: fondo translúcido, borde 10 %, radio 20, sombra. */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    cornerRadius: Int = 20,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val dark = isSystemInDarkTheme()
    val shape = RoundedCornerShape(cornerRadius.dp)
    var m = modifier
        .shadow(12.dp, shape, clip = false)
        .clip(shape)
        .background(if (dark) TranziColors.GlassDark else TranziColors.GlassLight)
        .border(
            1.dp,
            if (dark) TranziColors.GlassBorderDark else TranziColors.GlassBorderLight,
            shape
        )
    if (onClick != null) m = m.clickable { onClick() }
    // Texto claro sobre cristal oscuro (y oscuro sobre claro), aunque
    // el contenedor no lo fije: nunca negro sobre oscuro.
    CompositionLocalProvider(
        LocalContentColor provides
            if (dark) TranziColors.TextDark else TranziColors.TextLight
    ) {
        Box(m) { content() }
    }
}

/**
 * Badge de línea con el color oficial de la línea (Metrovalencia FGV,
 * EMT rojo), como los badges sólidos de la PWA para metro/tranvía.
 */
@Composable
fun LineBadge(line: String, type: String, modifier: Modifier = Modifier, gtfsRgb: Int = -1) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(LineColors.color(line, type, gtfsRgb))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            line,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = LineColors.onColor(line, type, gtfsRgb),
            maxLines = 1
        )
    }
}

@Composable
fun LineBadges(lines: List<String>, type: String, max: Int = 8) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        lines.take(max).forEach { LineBadge(it, type) }
        if (lines.size > max) {
            Text(
                "+${lines.size - max}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

/** Fila de llegada como .arrival-item: fondo blanco 5 %, badge, destino, ETA verde. */
@Composable
fun ArrivalRow(arrival: Arrival, type: String, modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (dark) TranziColors.RowDark else TranziColors.RowLight)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LineBadge(arrival.line, type)
        Spacer(Modifier.width(10.dp))
        Text(
            arrival.destination.ifBlank { "—" },
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (arrival.realtime) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(TranziColors.EtaGreen)
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            arrival.eta,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = TranziColors.EtaGreen
        )
    }
}

/** Tipo de parada en mayúsculas con tracking, como .popup-type de la PWA. */
@Composable
fun StopTypeLabel(stop: Stop) {
    Text(
        stop.typeLabel.uppercase(),
        style = TextStyle(
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 1.sp
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** Buscador de cristal con logo, como la cabecera flotante de la PWA. */
@Composable
fun GlassSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    searching: Boolean = false,
    modifier: Modifier = Modifier,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    val dark = isSystemInDarkTheme()
    GlassPanel(modifier = modifier.fillMaxWidth(), cornerRadius = 20) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(10.dp))
            }
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (dark) TranziColors.InputDark else TranziColors.InputLight)
                    .border(
                        1.dp,
                        if (dark) TranziColors.GlassBorderDark
                        else TranziColors.GlassBorderLight,
                        RoundedCornerShape(8.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 11.dp)
            ) {
                if (query.isEmpty()) {
                    Text(
                        placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(TranziColors.Blue),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (searching) {
                Spacer(Modifier.width(10.dp))
                CircularProgressIndicator(
                    Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = TranziColors.Blue
                )
            } else if (query.isNotEmpty()) {
                Text(
                    "✕",
                    modifier = Modifier
                        .clickable { onQueryChange("") }
                        .padding(8.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 16.sp
                )
            }
            if (trailing != null) {
                Spacer(Modifier.width(6.dp))
                trailing()
            }
        }
    }
}

/** Botón principal azul de la PWA («Viajar hasta aquí» / «Ver llegadas»). */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() },
        color = TranziColors.BlueStrong,
        contentColor = Color.White,
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 6.dp
    ) {
        Box(
            Modifier.padding(horizontal = 18.dp, vertical = 13.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Botón secundario de cristal con borde, p. ej. «☆ Favorita». */
@Composable
fun GlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false
) {
    val dark = isSystemInDarkTheme()
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() },
        color = if (active) TranziColors.Blue.copy(alpha = 0.18f)
        else if (dark) TranziColors.RowDark else TranziColors.RowLight,
        contentColor = if (active) TranziColors.modeTextColor("metro")
        else MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            1.dp,
            if (active) TranziColors.Blue.copy(alpha = 0.45f)
            else if (dark) TranziColors.GlassBorderDark else TranziColors.GlassBorderLight
        )
    ) {
        Box(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

@Composable
fun StarButton(isFavorite: Boolean, onClick: () -> Unit, sizeSp: Int = 26) {
    Text(
        if (isFavorite) "★" else "☆",
        modifier = Modifier
            .clickable { onClick() }
            .padding(6.dp),
        fontSize = sizeSp.sp,
        color = if (isFavorite) TranziColors.StarAmber
        else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
fun SectionSpacer() = Spacer(Modifier.height(10.dp))
