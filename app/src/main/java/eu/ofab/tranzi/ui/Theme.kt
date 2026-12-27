package eu.ofab.tranzi.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.ofab.tranzi.R

/**
 * Lenguaje visual de la PWA (tranzi.of-ab.eu, static/css/style.css):
 * cristal oscuro azulado sobre #0f172a, borde blanco al 10 %, radio 20,
 * acento azul #3b82f6, rojo bus #ef4444, ETA verde #10b981 y fuente Outfit.
 *
 * Tema único oscuro, siempre: los tiles del mapa llevan filtro oscuro
 * fijo (como la PWA) y el widget/barras ya son oscuros; seguir el modo
 * claro del sistema dejaba menús claros sobre mapa oscuro. El esquema
 * claro queda definido por si algún día se hace el tema claro completo
 * (tiles incluidos), pero hoy no se usa.
 */
object TranziColors {
    val BgDark = Color(0xFF0F172A)
    val GlassDark = Color(0xD90F172A)          // rgba(15,23,42,0.85)
    val GlassBorderDark = Color(0x1AFFFFFF)    // rgba(255,255,255,0.1)
    val RowDark = Color(0x0DFFFFFF)            // rgba(255,255,255,0.05)
    val InputDark = Color(0x33000000)          // rgba(0,0,0,0.2)
    val TextDark = Color(0xFFF8FAFC)
    val TextSecondaryDark = Color(0xFF94A3B8)

    val BgLight = Color(0xFFF8FAFC)
    val GlassLight = Color(0xD9FFFFFF)
    val GlassBorderLight = Color(0x1A000000)
    val RowLight = Color(0x0D0F172A)
    val InputLight = Color(0x0D000000)
    val TextLight = Color(0xFF0F172A)
    val TextSecondaryLight = Color(0xFF475569)

    val Blue = Color(0xFF3B82F6)
    val BlueStrong = Color(0xFF2563EB)
    val BusRed = Color(0xFFEF4444)
    val TramOrange = Color(0xFFF97316)
    val MetrobusAmber = Color(0xFFFFB81C)
    val EtaGreen = Color(0xFF10B981)
    val StarAmber = Color(0xFFFFB81C)
    val ErrorRed = Color(0xFFFCA5A5)

    /** Color de modo, como .bus-dot/.metro-dot y los badges de la PWA. */
    fun modeColor(type: String): Color = when (type) {
        "bus", "tmb_bus" -> BusRed
        "metro", "tmb_metro" -> Blue
        "tram", "tram_alicante" -> TramOrange
        "metrobus" -> MetrobusAmber
        else -> Blue
    }

    /** Texto del badge de línea (versión clara del color de modo). */
    fun modeTextColor(type: String): Color = when (type) {
        "bus", "tmb_bus" -> Color(0xFFFCA5A5)
        "metro", "tmb_metro" -> Color(0xFF93C5FD)
        "tram", "tram_alicante" -> Color(0xFFFDBA74)
        "metrobus" -> MetrobusAmber
        else -> Color(0xFF93C5FD)
    }
}

private val Outfit = FontFamily(
    Font(R.font.outfit_regular, FontWeight.Normal),
    Font(R.font.outfit_medium, FontWeight.Medium),
    Font(R.font.outfit_semibold, FontWeight.SemiBold),
    Font(R.font.outfit_bold, FontWeight.Bold)
)

private val DarkColors = darkColorScheme(
    primary = TranziColors.Blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1E3A5F),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = TranziColors.EtaGreen,
    onSecondary = Color.White,
    background = TranziColors.BgDark,
    onBackground = TranziColors.TextDark,
    surface = TranziColors.GlassDark,
    onSurface = TranziColors.TextDark,
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = TranziColors.TextSecondaryDark,
    outline = TranziColors.GlassBorderDark,
    outlineVariant = Color(0x0DFFFFFF),
    error = TranziColors.ErrorRed,
    errorContainer = Color(0xFF450A0A),
    onErrorContainer = TranziColors.ErrorRed
)

private val LightColors = lightColorScheme(
    primary = TranziColors.BlueStrong,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A5F),
    secondary = Color(0xFF059669),
    onSecondary = Color.White,
    background = TranziColors.BgLight,
    onBackground = TranziColors.TextLight,
    surface = TranziColors.GlassLight,
    onSurface = TranziColors.TextLight,
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = TranziColors.TextSecondaryLight,
    outline = TranziColors.GlassBorderLight,
    outlineVariant = Color(0x0D000000),
    error = Color(0xFFDC2626),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val TranziShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

private val TranziTypography = Typography(
    displaySmall = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 38.sp),
    headlineSmall = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 30.sp),
    titleLarge = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Normal, fontSize = 12.5.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp)
)

/**
 * La app es siempre oscura (identidad vidro azul-escuro + mapa oscuro),
 * independientemente del modo claro/oscuro del sistema. Los componentes
 * que elegían cristal claro/oscuro consultan esto en vez del sistema.
 */
fun isTranziDarkTheme(): Boolean = true

@Composable
fun TranziTheme(content: @Composable () -> Unit) {
    val colors = DarkColors
    MaterialTheme(
        colorScheme = colors,
        shapes = TranziShapes,
        typography = TranziTypography
    ) {
        // Sin Surface raíz, LocalContentColor quedaba en negro por
        // defecto: títulos negros sobre el cristal oscuro (captura
        // 19:23, tarjeta Benimàmet). Surface fija el color de texto.
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = colors.background,
            contentColor = colors.onBackground,
            content = content
        )
    }
}

/**
 * Colores oficiales de línea (no los del GTFS, que difieren).
 *
 * Metrovalencia según la señalética FGV y la tabla metroColors de la PWA
 * de la web (static/js/app.js): L1 amarilla, L2 rosa/magenta, L3 roja,
 * L4 azul oscuro (tranvía), L5 verde, L6 morada/lila (tranvía),
 * L7 naranja, L8 celeste (tranvía), L9 marrón. La L10 en la PWA estaba
 * copiada de la L9 (#a47e52); su color real es verde claro/turquesa.
 * EMT: rojo corporativo #E2001A (el que la PWA usa para tramos BUS).
 */
object LineColors {
    private val metrovalencia = mapOf(
        "L1" to 0xFFE4BE36, "L2" to 0xFFB4397F, "L3" to 0xFFB11D2F,
        "L4" to 0xFF2B498B, "L5" to 0xFF4E886D, "L6" to 0xFF817FB3,
        "L7" to 0xFFCE7D28, "L8" to 0xFF96C4DA, "L9" to 0xFFA47E52,
        "L10" to 0xFF00A99D
    )
    private val tramAlicante = mapOf(
        "L1" to 0xFFE12C29, "L2" to 0xFF52A144, "L3" to 0xFFFDC300,
        "L4" to 0xFF8A348E, "L5" to 0xFF0054A4, "L9" to 0xFF7F8084
    )
    private val tmbMetro = mapOf(
        "L1" to 0xFFE2001A, "L2" to 0xFF911082, "L3" to 0xFF009033,
        "L4" to 0xFFFFB81C, "L5" to 0xFF0047BA, "L9N" to 0xFFF58220,
        "L9S" to 0xFFF58220, "L10N" to 0xFF00B1E7, "L10S" to 0xFF00B1E7,
        "L11" to 0xFF8FC640
    )

    const val EMT_RED = 0xFFE2001AL
    const val METROBUS_AMBER = 0xFFFFB81CL

    /** Normaliza "3", "l3" o "L3" a "L3"; deja el resto en mayúsculas. */
    fun normalize(line: String): String {
        val t = line.trim().uppercase()
        return if (t.matches(Regex("\\d{1,2}"))) "L$t" else t
    }

    /**
     * Color ARGB oficial de una línea según el tipo de parada.
     * [gtfsRgb] solo se usa como último recurso si la línea no está en
     * las tablas oficiales.
     */
    fun argb(line: String, type: String, gtfsRgb: Int = -1): Long {
        val key = normalize(line)
        val official = when (type) {
            "metro" -> metrovalencia[key]
            "tram", "tram_alicante" -> tramAlicante[key] ?: metrovalencia[key]
            "tmb_metro" -> tmbMetro[key]
            "bus", "tmb_bus" -> EMT_RED
            "metrobus" -> METROBUS_AMBER
            else -> null
        }
        if (official != null) return official
        if (gtfsRgb >= 0) return 0xFF000000L or gtfsRgb.toLong()
        return 0xFF3B82F6L
    }

    fun color(line: String, type: String, gtfsRgb: Int = -1): Color =
        Color(argb(line, type, gtfsRgb))

    /** Texto legible sobre el color de línea (oscuro en amarillos/celestes). */
    fun onColor(line: String, type: String, gtfsRgb: Int = -1): Color {
        val c = argb(line, type, gtfsRgb)
        val r = ((c shr 16) and 0xFF) / 255.0
        val g = ((c shr 8) and 0xFF) / 255.0
        val b = (c and 0xFF) / 255.0
        val luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b
        return if (luminance > 0.62) Color(0xFF0F172A) else Color.White
    }
}
