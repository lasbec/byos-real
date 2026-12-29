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
private val midnight = Color(0xff171b1a)
private val charcoal = Color(0xff242a28)
private val sage = Color(0xff91c6a4)
private val pine = Color(0xff356b4b)
private val cloud = Color(0xfff4f5f0)
private val mist = Color(0xffa6b0aa)
private val butter = Color(0xfff2d58a)

internal fun brandColors(dark: Boolean): ColorScheme {
    val canvas = if (dark) midnight else cloud
    val raised = if (dark) charcoal else Color.White
    val text = if (dark) cloud else midnight
    val caption = if (dark) mist else charcoal
    val action = if (dark) sage else pine
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = action, onPrimary = canvas, primaryContainer = butter, onPrimaryContainer = midnight,
        secondary = action, onSecondary = canvas, secondaryContainer = raised, onSecondaryContainer = text,
        background = canvas, onBackground = text, surface = canvas, onSurface = text, surfaceTint = action,
        surfaceContainer = raised, surfaceContainerLow = raised, surfaceContainerHigh = raised,
        surfaceContainerHighest = raised, surfaceVariant = raised, onSurfaceVariant = caption, outline = caption,
        outlineVariant = if (dark) pine else mist, inversePrimary = if (dark) pine else sage,
    )
}

internal fun brandTypography(brand: Brand?): Typography {
    val base = Typography()
    fun TextStyle.face(heading: Boolean = false) = copy(
        fontFamily = (if (heading) brand?.heading else brand?.body) ?: FontFamily.Serif,
        fontWeight = if (heading) FontWeight.SemiBold else FontWeight.Normal,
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
        if (!compact) Text("Byos-Real", style = MaterialTheme.typography.headlineLarge)
        return
    }
    val shape = if (compact) "icon" else "extended"
    val tone = if (MaterialTheme.colorScheme.background == midnight) "dark" else "light"
    val image = remember(brand, shape, tone) { brand.logo("$shape-$tone.png") }
    val layout = if (compact) Modifier.padding(8.dp).size(32.dp)
        else Modifier.padding(20.dp).width(212.dp).aspectRatio(440f / 264)
    Image(image, if (compact) "Byos-Real" else "Byos-Real • Share in Control", layout)
}
