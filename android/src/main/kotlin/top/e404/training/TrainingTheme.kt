package top.e404.training

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val lightScheme = lightColorScheme(primary = Color(0xFF00674F), onPrimary = Color.White,
    primaryContainer = Color(0xFFCAF2E3), onPrimaryContainer = Color(0xFF00392C),
    secondary = Color(0xFF49695E), secondaryContainer = Color(0xFFDCEEE6),
    surface = Color(0xFFF6F7F6), background = Color(0xFFF6F7F6), onSurface = Color(0xFF17201C),
    surfaceContainerLow = Color.White, surfaceContainer = Color(0xFFF1F3F2),
    surfaceContainerHigh = Color(0xFFE7EDE9), surfaceContainerHighest = Color(0xFFE1E8E4),
    outlineVariant = Color(0xFFCAD5CF))
private val darkScheme = darkColorScheme(primary = Color(0xFF8ADDC0), onPrimary = Color(0xFF003829),
    primaryContainer = Color(0xFF164E3F), onPrimaryContainer = Color(0xFFBFF3DC),
    secondary = Color(0xFFB0CBBE), secondaryContainer = Color(0xFF30453C),
    surface = Color(0xFF101512), background = Color(0xFF101512), onSurface = Color(0xFFE5EBE7),
    surfaceContainerLow = Color(0xFF181E1A), surfaceContainer = Color(0xFF202722),
    surfaceContainerHigh = Color(0xFF2A332D), surfaceContainerHighest = Color(0xFF323D35),
    outlineVariant = Color(0xFF44554A))
private val groupedShapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(26.dp))

@Composable fun TrainingTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = when (appearance) { Appearance.SYSTEM -> isSystemInDarkTheme(); Appearance.LIGHT -> false; Appearance.DARK -> true }
    val view = LocalView.current
    SideEffect {
        WindowCompat.getInsetsController((view.context as Activity).window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(colorScheme = if (dark) darkScheme else lightScheme, shapes = groupedShapes, content = content)
}
