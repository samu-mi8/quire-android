package app.quire.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import app.quire.core.model.NoteColor

private val Light = lightColorScheme(
    primary = Color(0xFF1F5C66),
    secondary = Color(0xFFB5672A),
    tertiary = Color(0xFF6B5E2E),
    background = Color(0xFFFBF8F3),
    surface = Color(0xFFFBF8F3),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8ACFD9),
    secondary = Color(0xFFF0B27A),
    tertiary = Color(0xFFD8C88E),
    background = Color(0xFF151516),
    surface = Color(0xFF151516),
)

@Composable
fun QuireTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Note background for a color, in light or dark mode. DEFAULT means "use the surface color". */
fun NoteColor.background(dark: Boolean): Color? = when (this) {
    NoteColor.DEFAULT -> null
    NoteColor.RED -> if (dark) Color(0xFF5C2B29) else Color(0xFFFAAFA8)
    NoteColor.ORANGE -> if (dark) Color(0xFF614A19) else Color(0xFFF39F76)
    NoteColor.YELLOW -> if (dark) Color(0xFF635D19) else Color(0xFFFFF8B8)
    NoteColor.GREEN -> if (dark) Color(0xFF345920) else Color(0xFFE2F6D3)
    NoteColor.TEAL -> if (dark) Color(0xFF16504B) else Color(0xFFB4DDD3)
    NoteColor.BLUE -> if (dark) Color(0xFF2D555E) else Color(0xFFD4E4ED)
    NoteColor.PURPLE -> if (dark) Color(0xFF42275E) else Color(0xFFD3BFDB)
    NoteColor.PINK -> if (dark) Color(0xFF5B2245) else Color(0xFFF6E2DD)
    NoteColor.BROWN -> if (dark) Color(0xFF442F19) else Color(0xFFE9E3D4)
    NoteColor.GRAY -> if (dark) Color(0xFF3C3F43) else Color(0xFFEFEFF1)
}

/** Swatch shown in the color picker (DEFAULT shows the surface color with an outline). */
@Composable
fun NoteColor.swatch(): Color =
    background(isSystemInDarkTheme()) ?: MaterialTheme.colorScheme.surface
