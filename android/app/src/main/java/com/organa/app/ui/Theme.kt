package com.organa.app.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.organa.app.R

// Palette: the cap colours of blood-collection tubes, softened to pastel. Each lab group wears the colour of the
// tube it is actually drawn into (lavender EDTA for blood counts, grey fluoride for sugar, gold serum tubes for
// chemistry, green heparin for salts), so the colour carries information rather than decoration.
object Ink {
    val paper = Color(0xFFF4F5F9)
    val card = Color(0xFFFFFFFF)
    val ink = Color(0xFF20233F)
    val soft = Color(0xFF5D6283)
    val line = Color(0xFFE2E4EE)
    val lavender = Color(0xFFD8D0F5); val lavenderDeep = Color(0xFF5B4BB7)
    val gold = Color(0xFFF5E3A8); val goldDeep = Color(0xFF8C6A0C)
    val mint = Color(0xFFCBEBD8); val mintDeep = Color(0xFF2C7A55)
    val slate = Color(0xFFDCE2EC); val slateDeep = Color(0xFF4A5872)
    val sky = Color(0xFFCDE6F7); val skyDeep = Color(0xFF24689A)
    val rose = Color(0xFFF7CFD5); val roseDeep = Color(0xFFA8344A)
}

/** Tube cap per lab group: (cap, deep). */
fun tubeOf(group: String): Pair<Color, Color> = when (group) {
    "cbc" -> Ink.lavender to Ink.lavenderDeep
    "sugar" -> Ink.slate to Ink.slateDeep
    "lytes" -> Ink.mint to Ink.mintDeep
    else -> Ink.gold to Ink.goldDeep
}

/** Result colour: within range, borderline, outside. */
fun levelColor(level: String): Pair<Color, Color> = when (level) {
    "low" -> Ink.mint to Ink.mintDeep
    "mid" -> Ink.gold to Ink.goldDeep
    "high" -> Ink.rose to Ink.roseDeep
    else -> Ink.slate to Ink.slateDeep
}

fun sevColor(sev: String): Pair<Color, Color> = when (sev) {
    "emergency", "urgent" -> Ink.rose to Ink.roseDeep
    "soon", "routine" -> Ink.gold to Ink.goldDeep
    "none" -> Ink.mint to Ink.mintDeep
    else -> Ink.sky to Ink.skyDeep
}

val Serif = FontFamily(Font(R.font.young_serif))
// Atkinson Hyperlegible: designed by the Braille Institute so similar letters (Il1, 0O) never get confused.
val Sans = FontFamily(Font(R.font.atkinson_regular, FontWeight.Normal), Font(R.font.atkinson_bold, FontWeight.Bold))

private val type = Typography(
    displaySmall = TextStyle(fontFamily = Serif, fontSize = 40.sp, lineHeight = 44.sp, color = Ink.ink),
    headlineMedium = TextStyle(fontFamily = Serif, fontSize = 28.sp, lineHeight = 33.sp, color = Ink.ink),
    headlineSmall = TextStyle(fontFamily = Serif, fontSize = 22.sp, lineHeight = 27.sp, color = Ink.ink),
    titleMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 22.sp, color = Ink.ink),
    titleSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 20.sp, color = Ink.ink),
    bodyLarge = TextStyle(fontFamily = Sans, fontSize = 17.sp, lineHeight = 25.sp, color = Ink.ink),
    bodyMedium = TextStyle(fontFamily = Sans, fontSize = 15.sp, lineHeight = 22.sp, color = Ink.ink),
    bodySmall = TextStyle(fontFamily = Sans, fontSize = 13.sp, lineHeight = 18.sp, color = Ink.soft),
    labelLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Ink.ink),
    labelMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Ink.ink),
)

@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OrganaTheme(content: @Composable () -> Unit) {
    // Material 3 Expressive: springy motion scheme for every component (buttons, chips, dialogs, indicators)
    androidx.compose.material3.MaterialExpressiveTheme(
        motionScheme = androidx.compose.material3.MotionScheme.expressive(),
        colorScheme = lightColorScheme(
            primary = Ink.lavenderDeep, onPrimary = Color.White, primaryContainer = Ink.lavender, onPrimaryContainer = Ink.ink,
            secondary = Ink.skyDeep, secondaryContainer = Ink.sky, background = Ink.paper, onBackground = Ink.ink,
            surface = Ink.card, onSurface = Ink.ink, surfaceVariant = Ink.paper, onSurfaceVariant = Ink.soft, outline = Ink.line,
            error = Ink.roseDeep, errorContainer = Ink.rose,
        ),
        typography = type, content = content,
    )
}

// ---------------------------------------------------------------- liquid glass
// The page content is recorded into a backdrop layer; glass surfaces then refract and blur what lies beneath them
// (Kyant0/AndroidLiquidGlass). Blur needs Android 12, the lens refraction Android 13; older phones get frosted paper.
val LocalBackdrop = compositionLocalOf<LayerBackdrop?> { null }

@Composable
fun Modifier.glass(shape: RoundedCornerShape = RoundedCornerShape(28.dp), tint: Color = Color.White.copy(alpha = 0.55f), refraction: Dp = 14.dp): Modifier {
    val backdrop = LocalBackdrop.current
    if (backdrop == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        return this.background(Color.White.copy(alpha = 0.92f), shape).border(1.dp, Ink.line, shape)
    }
    return this.drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            vibrancy()
            blur(6.dp.toPx())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) lens(refraction.toPx(), refraction.toPx() * 2)
        },
        onDrawSurface = { drawRect(tint) },
    )
}

fun Modifier.card(color: Color = Ink.card, shape: Shape = RoundedCornerShape(22.dp)) = this.background(color, shape).border(1.dp, Ink.line, shape)
