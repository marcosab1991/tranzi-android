package eu.ofab.tranzi.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Alturas estáveis da folha de paragem (padrão Open UI / Gowalla). */
enum class SheetAnchor { Peek, Half, Expanded }

/**
 * Decide onde a folha assenta ao largar o arrasto. [heightPx] é a
 * altura atual, [velocityPxPerSec] a velocidade da altura (positiva =
 * a crescer/subir). Devolve null para fechar (flick para baixo ou
 * arrasto bem abaixo da posição «espreitar»). Lógica pura, testável.
 */
fun settleAnchor(
    heightPx: Float,
    anchorsPx: Map<SheetAnchor, Float>,
    velocityPxPerSec: Float,
    allowDismiss: Boolean = true
): SheetAnchor? {
    val peek = anchorsPx[SheetAnchor.Peek] ?: return SheetAnchor.Half
    val half = anchorsPx[SheetAnchor.Half] ?: peek
    val expanded = anchorsPx[SheetAnchor.Expanded] ?: half
    // Flick rápido: salta para a posição seguinte na direção do gesto.
    if (velocityPxPerSec > 1100f) {
        return when {
            heightPx < (peek + half) / 2f -> SheetAnchor.Half
            else -> SheetAnchor.Expanded
        }
    }
    if (velocityPxPerSec < -1100f) {
        return when {
            heightPx > (half + expanded) / 2f -> SheetAnchor.Half
            heightPx > (peek + half) / 2f -> SheetAnchor.Peek
            allowDismiss -> null
            else -> SheetAnchor.Peek
        }
    }
    if (allowDismiss && heightPx < peek * 0.55f) return null
    // Sem flick: posição estável mais próxima.
    return anchorsPx.minByOrNull { abs(it.value - heightPx) }?.key
        ?: SheetAnchor.Half
}

/**
 * Folha inferior de vidro arrastável com três alturas (espreitar /
 * média / expandida), tracking 1:1 durante o arrasto e spring ao
 * largar. O cabeçalho fica ancorado e o conteúdo desliza por baixo
 * (padrão Apple Maps); fechar faz a folha deslizar para fora antes
 * de avisar [onDismiss] (padrão Wolt: superfícies coordenadas).
 *
 * O gesto nunca é a única via: há botão expandir/recolher, a pega é
 * tocável (alterna alturas) e o chamador mantém o botão fechar —
 * que deve chamar o `dismiss` recebido no cabeçalho para animar a
 * saída. Com reduced motion, springs viram tweens curtos sem
 * overshoot.
 */
@Composable
fun DraggableSheet(
    modifier: Modifier = Modifier,
    initialAnchor: SheetAnchor = SheetAnchor.Half,
    peekHeight: Dp = 156.dp,
    halfFraction: Float = 0.54f,
    expandedFraction: Float = 0.92f,
    allowDismiss: Boolean = true,
    /** Muda quando a seleção muda: a folha volta à altura inicial. */
    resetKey: Any? = null,
    /** Incrementar pede fecho animado (ex.: botão voltar). */
    dismissRequest: Int = 0,
    /** Incrementar recolhe para «espreitar» (ex.: tocar no mapa). */
    collapseRequest: Int = 0,
    onAnchorChange: (SheetAnchor) -> Unit = {},
    onDismiss: () -> Unit,
    header: @Composable (anchor: SheetAnchor, dismiss: () -> Unit) -> Unit,
    footer: (@Composable (anchor: SheetAnchor) -> Unit)? = null,
    content: @Composable (anchor: SheetAnchor) -> Unit
) {
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dark = isTranziDarkTheme() // tema único escuro, ver Theme.kt

    var anchor by remember { mutableStateOf(initialAnchor) }
    var heightPx by remember { mutableFloatStateOf(0f) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    var entered by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val maxHeightPx = with(density) { maxHeight.toPx() }
        val anchorsPx = remember(maxHeightPx, peekHeight, halfFraction, expandedFraction) {
            val peek = with(density) { peekHeight.toPx() }
                .coerceAtMost(maxHeightPx * 0.6f)
            val half = (maxHeightPx * halfFraction)
                .coerceIn(peek, maxHeightPx * expandedFraction)
            val expanded = maxHeightPx * expandedFraction
            mapOf(
                SheetAnchor.Peek to peek,
                SheetAnchor.Half to half,
                SheetAnchor.Expanded to expanded
            )
        }

        fun animateHeightTo(targetPx: Float, after: (() -> Unit)? = null) {
            settleJob?.cancel()
            settleJob = scope.launch {
                val anim = Animatable(heightPx)
                anim.animateTo(
                    targetPx,
                    if (reduced) tween(160) else sheetSpring(false)
                ) { heightPx = value }
                after?.invoke()
            }
        }

        fun goTo(target: SheetAnchor) {
            anchor = target
            onAnchorChange(target)
            animateHeightTo(anchorsPx.getValue(target))
        }

        fun dismiss() {
            settleJob?.cancel()
            settleJob = scope.launch {
                val anim = Animatable(heightPx)
                anim.animateTo(0f, tween(if (reduced) 140 else 220)) {
                    heightPx = value
                }
                onDismiss()
            }
        }

        // Entrada: sobe da base até à altura inicial com spring.
        LaunchedEffect(anchorsPx) {
            if (!entered) {
                entered = true
                goTo(initialAnchor)
            } else if (settleJob?.isActive != true) {
                // Rotação/teclado: reassenta na mesma posição estável.
                heightPx = anchorsPx.getValue(anchor)
            }
        }
        // Nova seleção com a folha aberta: volta à altura média.
        var firstReset by remember { mutableStateOf(true) }
        LaunchedEffect(resetKey) {
            if (firstReset) {
                firstReset = false
            } else if (entered) {
                goTo(initialAnchor)
            }
        }
        LaunchedEffect(dismissRequest) {
            if (dismissRequest > 0) dismiss()
        }
        LaunchedEffect(collapseRequest) {
            if (collapseRequest > 0 && anchor != SheetAnchor.Peek) {
                goTo(SheetAnchor.Peek)
            }
        }

        val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        CompositionLocalProvider(
            LocalContentColor provides
                if (dark) TranziColors.TextDark else TranziColors.TextLight
        ) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(with(density) { heightPx.toDp() })
                    .shadow(16.dp, shape, clip = false)
                    .clip(shape)
                    .background(
                        if (dark) TranziColors.GlassDark
                        else TranziColors.GlassLight
                    )
                    .border(
                        1.dp,
                        if (dark) TranziColors.GlassBorderDark
                        else TranziColors.GlassBorderLight,
                        shape
                    )
                    // A folha consome os toques na sua superfície: sem
                    // isto, tocar nela atravessava para os marcadores
                    // do mapa por baixo. Filhos (botões, scroll, arrasto
                    // do cabeçalho) recebem primeiro.
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent().changes.forEach {
                                    it.consume()
                                }
                            }
                        }
                    }
            ) {
                // Zona de arrasto: pega + cabeçalho ancorado. O corpo
                // faz scroll por baixo sem competir com o gesto.
                Column(
                    Modifier.pointerInput(anchorsPx, allowDismiss) {
                        var samples = mutableListOf<Pair<Long, Float>>()
                        detectVerticalDragGestures(
                            onDragStart = {
                                settleJob?.cancel()
                                samples = mutableListOf()
                            },
                            onDragEnd = {
                                val velocity = heightVelocity(samples)
                                when (val target = settleAnchor(
                                    heightPx, anchorsPx, velocity, allowDismiss
                                )) {
                                    null -> dismiss()
                                    else -> goTo(target)
                                }
                            },
                            onDragCancel = { goTo(anchor) }
                        ) { change, dragAmount ->
                            change.consume()
                            samples.add(change.uptimeMillis to change.position.y)
                            if (samples.size > 24) samples.removeAt(0)
                            val min = if (allowDismiss) 0f
                            else anchorsPx.getValue(SheetAnchor.Peek)
                            heightPx = (heightPx - dragAmount).coerceIn(
                                min,
                                anchorsPx.getValue(SheetAnchor.Expanded)
                            )
                        }
                    }
                ) {
                    Box(Modifier.fillMaxWidth()) {
                        // Pega tocável: alterna alturas sem gesto.
                        Box(
                            Modifier
                                .align(Alignment.Center)
                                .size(width = 72.dp, height = 28.dp)
                                .semantics {
                                    contentDescription =
                                        "Asa de la hoja. Toca para cambiar su altura"
                                }
                                .clickable(role = Role.Button) {
                                    goTo(
                                        when (anchor) {
                                            SheetAnchor.Peek -> SheetAnchor.Half
                                            SheetAnchor.Half -> SheetAnchor.Expanded
                                            SheetAnchor.Expanded -> SheetAnchor.Half
                                        }
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                Modifier
                                    .size(width = 44.dp, height = 5.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                            .copy(alpha = 0.5f)
                                    )
                            )
                        }
                        TranziIconButton(
                            icon = if (anchor == SheetAnchor.Expanded) {
                                TranziIcons.ExpandMore
                            } else {
                                TranziIcons.ExpandLess
                            },
                            contentDescription = if (anchor == SheetAnchor.Expanded) {
                                "Reducir hoja"
                            } else {
                                "Expandir hoja"
                            },
                            onClick = {
                                goTo(
                                    if (anchor == SheetAnchor.Expanded) {
                                        SheetAnchor.Half
                                    } else {
                                        SheetAnchor.Expanded
                                    }
                                )
                            },
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 4.dp),
                            tint = TranziColors.Blue
                        )
                    }
                    header(anchor) { dismiss() }
                }

                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    content(anchor)
                }

                if (footer != null) {
                    AnimatedVisibility(
                        visible = anchor != SheetAnchor.Peek,
                        enter = fadeIn(tween(160)) + expandVertically(tween(200)),
                        exit = fadeOut(tween(120)) + shrinkVertically(tween(180))
                    ) {
                        footer(anchor)
                    }
                }
            }
        }
    }
}

/** Velocidade da altura (px/s, positiva = a subir) dos últimos ~100 ms. */
private fun heightVelocity(samples: List<Pair<Long, Float>>): Float {
    if (samples.size < 2) return 0f
    val last = samples.last()
    val first = samples.lastOrNull { last.first - it.first >= 60 }
        ?: samples.first()
    val dtMs = (last.first - first.first).coerceAtLeast(1)
    val dyPx = last.second - first.second // positivo = dedo desce
    return -dyPx / dtMs * 1000f
}
