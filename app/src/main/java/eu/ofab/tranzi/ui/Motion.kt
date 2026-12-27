package eu.ofab.tranzi.ui

import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay

/**
 * Linguagem de movimento da v1.26 (padrões Open UI, sem assets):
 * springs curtos com overshoot mínimo, entradas em cascata de
 * 20–30 ms e escala 0.97 ao tocar. Se o sistema tiver as animações
 * desligadas (escala de duração do animador = 0, a definição de
 * acessibilidade «remover animações»/reduced motion), tudo degrada
 * para fades curtos sem deslocamento nem overshoot.
 */
val LocalReducedMotion = staticCompositionLocalOf { false }

/** Lê a definição do sistema uma vez por composição raiz. */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
}

/** Spring de superfície (folhas, cartões): rápido, overshoot mínimo. */
fun <T> sheetSpring(reducedMotion: Boolean): FiniteAnimationSpec<T> =
    if (reducedMotion) tween(140)
    else spring(
        dampingRatio = 0.86f,
        stiffness = Spring.StiffnessMediumLow
    )

/** Spring de micro-interação (estrela, ícones): um pouco mais vivo. */
fun <T> popSpring(reducedMotion: Boolean): FiniteAnimationSpec<T> =
    if (reducedMotion) tween(120)
    else spring(
        dampingRatio = 0.62f,
        stiffness = Spring.StiffnessMedium
    )

/**
 * Entrada/saída padrão de superfícies sobre o mapa: sobe com spring
 * e fade; com reduced motion, só fade.
 */
@Composable
fun RiseVisibility(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val reduced = LocalReducedMotion.current
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (reduced) {
            fadeIn(tween(140))
        } else {
            slideInVertically(sheetSpring(false)) { it / 3 } + fadeIn(tween(180))
        },
        exit = if (reduced) {
            fadeOut(tween(120))
        } else {
            slideOutVertically(tween(200)) { it / 3 } + fadeOut(tween(160))
        },
        content = { content() }
    )
}

/**
 * Entrada em cascata de linhas de lista (resultados, chegadas,
 * favoritos): fade + subida curta, [index] * 25 ms de atraso.
 * Em listas recicladas só anima na primeira composição do item.
 */
fun Modifier.staggerIn(index: Int): Modifier = composed {
    val reduced = LocalReducedMotion.current
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!reduced && index > 0) delay((index.coerceAtMost(8) * 25).toLong())
        shown = true
    }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = if (reduced) tween(140) else tween(240),
        label = "staggerIn"
    )
    graphicsLayer {
        alpha = progress
        if (!reduced) translationY = (1f - progress) * 14f
    }
}

/** Escala 0.97 enquanto pressionado (botões e cartões tocáveis). */
fun Modifier.pressScale(interactionSource: MutableInteractionSource): Modifier =
    composed {
        val reduced = LocalReducedMotion.current
        val pressed by interactionSource.collectIsPressedAsState()
        val scale by animateFloatAsState(
            targetValue = if (pressed && !reduced) 0.97f else 1f,
            animationSpec = spring(
                dampingRatio = 0.7f,
                stiffness = Spring.StiffnessMedium
            ),
            label = "pressScale"
        )
        graphicsLayer { scaleX = scale; scaleY = scale }
    }
