package eu.ofab.tranzi.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Ícones vetoriais próprios da Tranzi (v1.26), desenhados em código
 * no estilo da app — substituem os glifos de texto (★ ✕ ➔ ▦ 📍 …),
 * que variavam por fonte/ROM e não tinham descrição acessível.
 * Grelha 24×24, traço arredondado; sem assets de terceiros.
 */
object TranziIcons {

    private fun icon(
        name: String,
        block: ImageVector.Builder.() -> Unit
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply(block).build()

    private fun ImageVector.Builder.filled(block: PathBuilder.() -> Unit) {
        path(fill = SolidColor(Color.Black), pathFillType = PathFillType.NonZero) {
            block()
        }
    }

    private fun ImageVector.Builder.stroked(
        width: Float = 2f,
        block: PathBuilder.() -> Unit
    ) {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) { block() }
    }

    private fun PathBuilder.starPoints() {
        moveTo(12f, 2.6f)
        lineTo(14.9f, 8.7f)
        lineTo(21.5f, 9.6f)
        lineTo(16.7f, 14.2f)
        lineTo(18f, 20.7f)
        lineTo(12f, 17.4f)
        lineTo(6f, 20.7f)
        lineTo(7.3f, 14.2f)
        lineTo(2.5f, 9.6f)
        lineTo(9.1f, 8.7f)
        close()
    }

    val Star: ImageVector = icon("Star") { filled { starPoints() } }

    val StarBorder: ImageVector = icon("StarBorder") {
        stroked(1.8f) { starPoints() }
    }

    val Close: ImageVector = icon("Close") {
        stroked(2.2f) {
            moveTo(5.5f, 5.5f); lineTo(18.5f, 18.5f)
            moveTo(18.5f, 5.5f); lineTo(5.5f, 18.5f)
        }
    }

    /** Seta de «Cómo llegar» (rumo/direções). */
    val Directions: ImageVector = icon("Directions") {
        filled {
            moveTo(21.5f, 12f)
            lineTo(4f, 20.5f)
            lineTo(7.2f, 12f)
            lineTo(4f, 3.5f)
            close()
        }
    }

    /** Grelha 2×2 do widget. */
    val Widgets: ImageVector = icon("Widgets") {
        stroked(1.9f) {
            moveTo(4.5f, 4.5f); lineTo(10.5f, 4.5f); lineTo(10.5f, 10.5f)
            lineTo(4.5f, 10.5f); close()
            moveTo(13.5f, 4.5f); lineTo(19.5f, 4.5f); lineTo(19.5f, 10.5f)
            lineTo(13.5f, 10.5f); close()
            moveTo(4.5f, 13.5f); lineTo(10.5f, 13.5f); lineTo(10.5f, 19.5f)
            lineTo(4.5f, 19.5f); close()
            moveTo(13.5f, 13.5f); lineTo(19.5f, 13.5f); lineTo(19.5f, 19.5f)
            lineTo(13.5f, 19.5f); close()
        }
    }

    /** Pin de lugar. */
    val Place: ImageVector = icon("Place") {
        filled {
            moveTo(12f, 21.5f)
            curveTo(12f, 21.5f, 5f, 15.6f, 5f, 10.2f)
            curveTo(5f, 6.2f, 8.1f, 3f, 12f, 3f)
            curveTo(15.9f, 3f, 19f, 6.2f, 19f, 10.2f)
            curveTo(19f, 15.6f, 12f, 21.5f, 12f, 21.5f)
            close()
            moveTo(12f, 7.2f)
            curveTo(10.4f, 7.2f, 9.2f, 8.5f, 9.2f, 10.1f)
            curveTo(9.2f, 11.7f, 10.4f, 13f, 12f, 13f)
            curveTo(13.6f, 13f, 14.8f, 11.7f, 14.8f, 10.1f)
            curveTo(14.8f, 8.5f, 13.6f, 7.2f, 12f, 7.2f)
            close()
        }
    }

    /** Alvo de «mi ubicación». */
    val MyLocation: ImageVector = icon("MyLocation") {
        stroked(2f) {
            moveTo(12f, 5.5f)
            curveTo(15.6f, 5.5f, 18.5f, 8.4f, 18.5f, 12f)
            curveTo(18.5f, 15.6f, 15.6f, 18.5f, 12f, 18.5f)
            curveTo(8.4f, 18.5f, 5.5f, 15.6f, 5.5f, 12f)
            curveTo(5.5f, 8.4f, 8.4f, 5.5f, 12f, 5.5f)
            close()
            moveTo(12f, 2.5f); lineTo(12f, 5f)
            moveTo(12f, 19f); lineTo(12f, 21.5f)
            moveTo(2.5f, 12f); lineTo(5f, 12f)
            moveTo(19f, 12f); lineTo(21.5f, 12f)
        }
        filled {
            moveTo(12f, 9.6f)
            curveTo(13.3f, 9.6f, 14.4f, 10.7f, 14.4f, 12f)
            curveTo(14.4f, 13.3f, 13.3f, 14.4f, 12f, 14.4f)
            curveTo(10.7f, 14.4f, 9.6f, 13.3f, 9.6f, 12f)
            curveTo(9.6f, 10.7f, 10.7f, 9.6f, 12f, 9.6f)
            close()
        }
    }

    val ExpandMore: ImageVector = icon("ExpandMore") {
        stroked(2.2f) {
            moveTo(5.5f, 9f); lineTo(12f, 15.5f); lineTo(18.5f, 9f)
        }
    }

    val ExpandLess: ImageVector = icon("ExpandLess") {
        stroked(2.2f) {
            moveTo(5.5f, 15f); lineTo(12f, 8.5f); lineTo(18.5f, 15f)
        }
    }

    val ChevronRight: ImageVector = icon("ChevronRight") {
        stroked(2.2f) {
            moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f)
        }
    }

    val ArrowBack: ImageVector = icon("ArrowBack") {
        stroked(2.2f) {
            moveTo(20f, 12f); lineTo(5f, 12f)
            moveTo(11f, 5.5f); lineTo(4.5f, 12f); lineTo(11f, 18.5f)
        }
    }

    val Refresh: ImageVector = icon("Refresh") {
        stroked(2.1f) {
            moveTo(19.5f, 12f)
            curveTo(19.5f, 16.1f, 16.1f, 19.5f, 12f, 19.5f)
            curveTo(7.9f, 19.5f, 4.5f, 16.1f, 4.5f, 12f)
            curveTo(4.5f, 7.9f, 7.9f, 4.5f, 12f, 4.5f)
            curveTo(14.6f, 4.5f, 16.9f, 5.9f, 18.3f, 8f)
            moveTo(18.6f, 3.8f); lineTo(18.5f, 8.4f); lineTo(13.9f, 8.2f)
        }
    }

    val SwapVert: ImageVector = icon("SwapVert") {
        stroked(2.1f) {
            moveTo(8f, 4f); lineTo(8f, 20f)
            moveTo(4.8f, 7.2f); lineTo(8f, 4f); lineTo(11.2f, 7.2f)
            moveTo(16f, 20f); lineTo(16f, 4f)
            moveTo(12.8f, 16.8f); lineTo(16f, 20f); lineTo(19.2f, 16.8f)
        }
    }

    val Warning: ImageVector = icon("Warning") {
        stroked(2f) {
            moveTo(12f, 4f); lineTo(21f, 19.5f); lineTo(3f, 19.5f); close()
            moveTo(12f, 10f); lineTo(12f, 14.5f)
        }
        filled {
            moveTo(12f, 16.2f)
            curveTo(12.7f, 16.2f, 13.2f, 16.7f, 13.2f, 17.4f)
            curveTo(13.2f, 18.1f, 12.7f, 18.6f, 12f, 18.6f)
            curveTo(11.3f, 18.6f, 10.8f, 18.1f, 10.8f, 17.4f)
            curveTo(10.8f, 16.7f, 11.3f, 16.2f, 12f, 16.2f)
            close()
        }
    }

    /** Pessoa a andar (troços a pé). */
    val DirectionsWalk: ImageVector = icon("DirectionsWalk") {
        filled {
            moveTo(13.2f, 2.8f)
            curveTo(14.1f, 2.8f, 14.8f, 3.5f, 14.8f, 4.4f)
            curveTo(14.8f, 5.3f, 14.1f, 6f, 13.2f, 6f)
            curveTo(12.3f, 6f, 11.6f, 5.3f, 11.6f, 4.4f)
            curveTo(11.6f, 3.5f, 12.3f, 2.8f, 13.2f, 2.8f)
            close()
        }
        stroked(2.1f) {
            moveTo(12.8f, 7.5f); lineTo(10.8f, 12f); lineTo(13.5f, 15f)
            lineTo(14.8f, 20.5f)
            moveTo(10.8f, 12f); lineTo(8.2f, 15.5f); lineTo(6.8f, 20.5f)
            moveTo(12.8f, 7.5f); lineTo(15.8f, 10f); lineTo(18f, 11f)
            moveTo(12.4f, 8.6f); lineTo(9.2f, 10.6f); lineTo(7f, 10.2f)
        }
    }

    val Search: ImageVector = icon("Search") {
        stroked(2.1f) {
            moveTo(11f, 4.5f)
            curveTo(14.6f, 4.5f, 17.5f, 7.4f, 17.5f, 11f)
            curveTo(17.5f, 14.6f, 14.6f, 17.5f, 11f, 17.5f)
            curveTo(7.4f, 17.5f, 4.5f, 14.6f, 4.5f, 11f)
            curveTo(4.5f, 7.4f, 7.4f, 4.5f, 11f, 4.5f)
            close()
            moveTo(15.8f, 15.8f); lineTo(20.5f, 20.5f)
        }
    }

    /** Relógio (sem chegadas / recentes). */
    val Schedule: ImageVector = icon("Schedule") {
        stroked(2f) {
            moveTo(12f, 3.5f)
            curveTo(16.7f, 3.5f, 20.5f, 7.3f, 20.5f, 12f)
            curveTo(20.5f, 16.7f, 16.7f, 20.5f, 12f, 20.5f)
            curveTo(7.3f, 20.5f, 3.5f, 16.7f, 3.5f, 12f)
            curveTo(3.5f, 7.3f, 7.3f, 3.5f, 12f, 3.5f)
            close()
            moveTo(12f, 7.5f); lineTo(12f, 12f); lineTo(15.5f, 14f)
        }
    }

    val History: ImageVector = icon("History") {
        stroked(2f) {
            moveTo(4.2f, 12f)
            curveTo(4.2f, 7.7f, 7.7f, 4.2f, 12f, 4.2f)
            curveTo(16.3f, 4.2f, 19.8f, 7.7f, 19.8f, 12f)
            curveTo(19.8f, 16.3f, 16.3f, 19.8f, 12f, 19.8f)
            curveTo(9.6f, 19.8f, 7.5f, 18.9f, 6f, 17.4f)
            moveTo(3.6f, 4.6f); lineTo(4.3f, 8.6f); lineTo(8.3f, 7.8f)
            moveTo(12f, 8f); lineTo(12f, 12.2f); lineTo(15f, 14f)
        }
    }

    val Delete: ImageVector = icon("Delete") {
        stroked(2f) {
            moveTo(4f, 6.5f); lineTo(20f, 6.5f)
            moveTo(9.5f, 6.5f); lineTo(9.5f, 4.2f); lineTo(14.5f, 4.2f)
            lineTo(14.5f, 6.5f)
            moveTo(6f, 6.5f); lineTo(7f, 20f); lineTo(17f, 20f)
            lineTo(18f, 6.5f)
            moveTo(10f, 10f); lineTo(10.4f, 16.5f)
            moveTo(14f, 10f); lineTo(13.6f, 16.5f)
        }
    }
}

/**
 * Botão de ícone com alvo ≥48 dp, descrição acessível e escala ao
 * tocar. Substitui os glifos clicáveis soltos (✕ ★ ▾…).
 */
@Composable
fun TranziIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
    iconSize: Dp = 22.dp
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .pressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = contentDescription
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}
