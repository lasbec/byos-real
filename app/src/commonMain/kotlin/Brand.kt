package byosreal

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class Brand(
    val heading: FontFamily,
    val body: FontFamily,
    val logo: (String) -> ImageBitmap,
)

internal val localBrand = staticCompositionLocalOf<Brand?> { null }
private val espresso = Color(0xff1b1412)
private val cocoa = Color(0xff2b201c)
private val apricot = Color(0xffffa45f)
private val rust = Color(0xff923515)
private val cream = Color(0xffffedd7)
private val oat = Color(0xffcdb9aa)
private val gold = Color(0xffffb63e)

internal fun brandColors(dark: Boolean): ColorScheme {
    val canvas = if (dark) espresso else cream
    val raised = if (dark) cocoa else Color.White
    val text = if (dark) cream else Color(0xff2a1b13)
    val caption = if (dark) oat else cocoa
    val action = if (dark) apricot else rust
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = action, onPrimary = canvas, primaryContainer = gold, onPrimaryContainer = espresso,
        secondary = action, onSecondary = canvas, secondaryContainer = raised, onSecondaryContainer = text,
        background = canvas, onBackground = text, surface = canvas, onSurface = text, surfaceTint = action,
        surfaceContainer = raised, surfaceContainerLow = raised, surfaceContainerHigh = raised,
        surfaceContainerHighest = raised, surfaceVariant = raised, onSurfaceVariant = caption, outline = caption,
        outlineVariant = if (dark) Color(0xff785d51) else Color(0xffa77e68), inversePrimary = if (dark) rust else apricot,
    )
}

internal fun brandTypography(brand: Brand?): Typography {
    val base = Typography()
    fun TextStyle.face(heading: Boolean = false) = copy(
        fontFamily = (if (heading) brand?.heading else brand?.body) ?: FontFamily.Serif,
        fontWeight = if (heading) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (heading) FontStyle.Italic else FontStyle.Normal,
        fontSynthesis = FontSynthesis.None,
        letterSpacing = 0.sp,
    )
    return Typography(
        headlineLarge = base.headlineLarge.face(true), headlineMedium = base.headlineMedium.face(true),
        headlineSmall = base.headlineSmall.face(true), titleLarge = base.titleLarge.face(true),
        titleMedium = base.titleMedium.face(true), titleSmall = base.titleSmall.face(true),
        bodyLarge = base.bodyLarge.face(), bodyMedium = base.bodyMedium.face(), bodySmall = base.bodySmall.face(),
        labelLarge = base.labelLarge.face(), labelMedium = base.labelMedium.face(), labelSmall = base.labelSmall.face(),
    )
}

@Composable
internal fun Logo(compact: Boolean = false) {
    val brand = localBrand.current
    if (brand == null) {
        if (!compact) Text("Hunlov", style = MaterialTheme.typography.headlineLarge)
        return
    }
    val tone = if (MaterialTheme.colorScheme.background == espresso) "dark" else "light"
    val name = if (compact) "icon.png" else "extended-$tone.png"
    val image = remember(brand, name) { brand.logo(name) }
    val layout = if (compact) Modifier.padding(8.dp).size(32.dp)
        else Modifier.padding(vertical = 8.dp).width(148.dp).aspectRatio(196f / 176)
    Image(image, "Hunlov", layout)
}
