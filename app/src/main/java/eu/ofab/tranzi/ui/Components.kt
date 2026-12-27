package eu.ofab.tranzi.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
    val dark = isTranziDarkTheme() // tema único escuro, ver Theme.kt
    val shape = RoundedCornerShape(cornerRadius.dp)
    val interaction = remember { MutableInteractionSource() }
    var m = modifier
        .shadow(12.dp, shape, clip = false)
        .clip(shape)
        .background(if (dark) TranziColors.GlassDark else TranziColors.GlassLight)
        .border(
            1.dp,
            if (dark) TranziColors.GlassBorderDark else TranziColors.GlassBorderLight,
            shape
        )
    if (onClick != null) {
        m = m
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null) { onClick() }
    }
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

/** Chips de línea con salto de fila (antes texto corrido en búsqueda). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LineBadges(lines: List<String>, type: String, max: Int = 8) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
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

/** Ponto «ao vivo» a respirar; estático com reduced motion. */
@Composable
fun LiveDot(modifier: Modifier = Modifier, sizeDp: Int = 7) {
    val reduced = LocalReducedMotion.current
    val alpha = if (reduced) {
        1f
    } else {
        val transition = rememberInfiniteTransition(label = "liveDot")
        val value by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(900),
                repeatMode = RepeatMode.Reverse
            ),
            label = "liveDotAlpha"
        )
        value
    }
    Box(
        modifier
            .size(sizeDp.dp)
            .graphicsLayer { this.alpha = alpha }
            .clip(CircleShape)
            .background(TranziColors.EtaGreen)
            .semantics { contentDescription = "Tiempo real" }
    )
}

/**
 * Fila de llegada como .arrival-item: fondo blanco 5 %, badge,
 * destino, ETA verde. v1.26: ponto tempo-real pulsante, ETA com
 * transição numérica ao mudar e destaque quando chega «ahora».
 */
@Composable
fun ArrivalRow(arrival: Arrival, type: String, modifier: Modifier = Modifier) {
    val dark = isTranziDarkTheme() // tema único escuro, ver Theme.kt
    val reduced = LocalReducedMotion.current
    val arrivingNow = arrival.etaMinutes == 0
    val rowColor by animateColorAsState(
        targetValue = if (arrivingNow) {
            TranziColors.EtaGreen.copy(alpha = if (dark) 0.22f else 0.16f)
        } else if (dark) {
            TranziColors.RowDark
        } else {
            TranziColors.RowLight
        },
        animationSpec = tween(350),
        label = "arrivalRowColor"
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(rowColor)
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
            LiveDot()
            Spacer(Modifier.width(6.dp))
        }
        // ETA a rolar quando o valor muda (4 → 3 min); fade simples
        // com reduced motion.
        AnimatedContent(
            targetState = arrival.eta,
            transitionSpec = {
                if (reduced) {
                    fadeIn(tween(140)) togetherWith fadeOut(tween(140))
                } else {
                    (slideInVertically(tween(220)) { it } + fadeIn(tween(220)))
                        .togetherWith(
                            slideOutVertically(tween(220)) { -it } +
                                fadeOut(tween(160))
                        )
                }
            },
            label = "eta"
        ) { eta ->
            Text(
                eta,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (arrivingNow) FontWeight.Bold else FontWeight.SemiBold,
                color = TranziColors.EtaGreen,
                maxLines = 1
            )
        }
    }
}

/** Skeleton de linhas de chegada (shimmer discreto) em vez de spinner. */
@Composable
fun ArrivalSkeleton(rows: Int = 3, modifier: Modifier = Modifier) {
    val dark = isTranziDarkTheme() // tema único escuro, ver Theme.kt
    val reduced = LocalReducedMotion.current
    val base = if (dark) TranziColors.RowDark else TranziColors.RowLight
    val shimmer = if (reduced) {
        0f
    } else {
        val transition = rememberInfiniteTransition(label = "skeleton")
        val value by transition.animateFloat(
            initialValue = -1f,
            targetValue = 2f,
            animationSpec = infiniteRepeatable(tween(1200)),
            label = "skeletonShimmer"
        )
        value
    }
    Column(
        modifier.semantics { contentDescription = "Cargando tiempos" },
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        repeat(rows) { index ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(base)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SkeletonBar(Modifier.size(width = 34.dp, height = 18.dp), shimmer)
                Spacer(Modifier.width(10.dp))
                SkeletonBar(
                    Modifier
                        .weight(1f)
                        .height(14.dp)
                        .padding(end = (index * 36).dp),
                    shimmer
                )
                Spacer(Modifier.width(10.dp))
                SkeletonBar(Modifier.size(width = 44.dp, height = 14.dp), shimmer)
            }
        }
    }
}

@Composable
private fun SkeletonBar(modifier: Modifier, shimmer: Float) {
    val dark = isTranziDarkTheme() // tema único escuro, ver Theme.kt
    val highlight = if (dark) Color.White.copy(alpha = 0.14f)
    else Color.Black.copy(alpha = 0.08f)
    val plain = if (dark) Color.White.copy(alpha = 0.07f)
    else Color.Black.copy(alpha = 0.05f)
    Box(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(
                if (shimmer == 0f) {
                    Brush.linearGradient(listOf(plain, plain))
                } else {
                    Brush.linearGradient(
                        colors = listOf(plain, highlight, plain),
                        start = Offset(shimmer * 320f, 0f),
                        end = Offset(shimmer * 320f + 320f, 0f)
                    )
                }
            )
    )
}

/** Estado vazio desenhado: ícone + texto, sem spinner nem beco sem saída. */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(34.dp)
        )
        Spacer(Modifier.height(10.dp))
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (subtitle != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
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

/**
 * Buscador de cristal con logo, como la cabecera flotante de la PWA.
 * v1.26: borda de foco animada, botão limpar vetorial ≥48 dp e
 * aviso de foco para mostrar sugestões (favoritos/recentes).
 */
@Composable
fun GlassSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    searching: Boolean = false,
    modifier: Modifier = Modifier,
    onFocusChange: (Boolean) -> Unit = {},
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    val dark = isTranziDarkTheme() // tema único escuro, ver Theme.kt
    var focused by remember { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        targetValue = if (focused) TranziColors.Blue.copy(alpha = 0.75f)
        else if (dark) TranziColors.GlassBorderDark
        else TranziColors.GlassBorderLight,
        animationSpec = tween(200),
        label = "searchBorder"
    )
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
                        if (focused) 1.5.dp else 1.dp,
                        borderColor,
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged {
                            focused = it.isFocused
                            onFocusChange(it.isFocused)
                        }
                        .semantics { contentDescription = placeholder }
                )
            }
            if (searching) {
                Spacer(Modifier.width(10.dp))
                CircularProgressIndicator(
                    Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = TranziColors.Blue
                )
                Spacer(Modifier.width(4.dp))
            } else if (query.isNotEmpty()) {
                TranziIconButton(
                    icon = TranziIcons.Close,
                    contentDescription = "Borrar búsqueda",
                    onClick = { onQueryChange("") },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    iconSize = 19.dp
                )
            }
            if (trailing != null) {
                Spacer(Modifier.width(2.dp))
                trailing()
            }
        }
    }
}

/** Botón principal azul de la PWA («Cómo llegar» / «Ver llegadas»). */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .pressScale(interaction)
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button
            ) { onClick() },
        color = TranziColors.BlueStrong,
        contentColor = Color.White,
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 6.dp
    ) {
        Row(
            Modifier.padding(horizontal = 18.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Botón secundario de cristal con borde, p. ej. «Favorita». */
@Composable
fun GlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    icon: ImageVector? = null
) {
    val dark = isTranziDarkTheme() // tema único escuro, ver Theme.kt
    val interaction = remember { MutableInteractionSource() }
    val bgColor by animateColorAsState(
        targetValue = if (active) TranziColors.Blue.copy(alpha = 0.18f)
        else if (dark) TranziColors.RowDark else TranziColors.RowLight,
        animationSpec = tween(200),
        label = "glassButtonBg"
    )
    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .pressScale(interaction)
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button
            ) { onClick() },
        color = bgColor,
        contentColor = if (active) TranziColors.modeTextColor("metro")
        else MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            1.dp,
            if (active) TranziColors.Blue.copy(alpha = 0.45f)
            else if (dark) TranziColors.GlassBorderDark else TranziColors.GlassBorderLight
        )
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(7.dp))
            }
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

/**
 * Estrela de favorito vetorial (preenchida/contorno) com pop ao
 * alternar e alvo de 48 dp.
 */
@Composable
fun StarButton(isFavorite: Boolean, onClick: () -> Unit, sizeSp: Int = 26) {
    val reduced = LocalReducedMotion.current
    var pop by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pop && !reduced) 1.35f else 1f,
        animationSpec = popSpring(reduced),
        finishedListener = { pop = false },
        label = "starPop"
    )
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = if (isFavorite) {
                    "Quitar de favoritos"
                } else {
                    "Añadir a favoritos"
                }
            ) {
                pop = true
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (isFavorite) TranziIcons.Star else TranziIcons.StarBorder,
            contentDescription = if (isFavorite) {
                "Favorita. Toca para quitarla"
            } else {
                "No favorita. Toca para añadirla"
            },
            tint = if (isFavorite) TranziColors.StarAmber
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(sizeSp.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
        )
    }
}

@Composable
fun SectionSpacer() = Spacer(Modifier.height(10.dp))
