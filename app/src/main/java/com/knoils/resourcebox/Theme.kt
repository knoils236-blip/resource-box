package com.knoils.resourcebox

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Light = lightColorScheme(
    primary = Color(0xFF1B1C1E), onPrimary = Color.White,
    secondaryContainer = Color(0xFFD6D9DD), onSecondaryContainer = Color(0xFF040506),
    tertiary = Color(0xFFFF6363), onTertiary = Color(0xFF040506), tertiaryContainer = Color(0xFFFFE4E1), onTertiaryContainer = Color(0xFF040506),
    error = Color(0xFFB3261E), onError = Color.White,
    background = Color(0xFFF6F7F8), onBackground = Color(0xFF040506), surface = Color(0xFFF6F7F8), onSurface = Color(0xFF040506),
    surfaceVariant = Color(0xFFE6E6E6), onSurfaceVariant = Color(0xFF43464C),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color(0xFFEDEEF0),
    surfaceContainerHigh = Color(0xFFE6E6E6), surfaceContainerHighest = Color(0xFFD6D9DD),
    outline = Color(0xFF7C7D80), outlineVariant = Color(0xFFCFD1D5),
    inverseSurface = Color(0xFF1B1C1E), inverseOnSurface = Color.White, inversePrimary = Color.White, scrim = Color.Black
)

private val Dark = darkColorScheme(
    primary = Color(0xFFE6E6E6), onPrimary = Color(0xFF1B1C1E),
    secondaryContainer = Color(0xFF2F3031), onSecondaryContainer = Color.White,
    tertiary = Color(0xFFFF6363), onTertiary = Color(0xFF040506), tertiaryContainer = Color(0xFF452324), onTertiaryContainer = Color.White,
    error = Color(0xFFF2B8B5), onError = Color(0xFF601410),
    background = Color(0xFF040506), onBackground = Color.White, surface = Color(0xFF040506), onSurface = Color.White,
    surfaceVariant = Color(0xFF1B1C1E), onSurfaceVariant = Color(0xFFB2B4BA),
    surfaceContainerLowest = Color(0xFF040506), surfaceContainerLow = Color(0xFF07080A), surfaceContainer = Color(0xFF111214),
    surfaceContainerHigh = Color(0xFF1B1C1E), surfaceContainerHighest = Color(0xFF2F3031),
    outline = Color(0xFF6A6B6C), outlineVariant = Color(0xFF363739),
    inverseSurface = Color(0xFFE6E6E6), inverseOnSurface = Color(0xFF1B1C1E), inversePrimary = Color(0xFF1B1C1E), scrim = Color.Black
)

/** Material 角色之外的颜色，主要是玻璃 */
class Extra(
    val dark: Boolean, val keyText: Color, val ring: Color, val sheet: Color, val bodyText: Color, val scrim: Color,
    /** 背景褶皱的暗处、本色和亮边。字会直接压在上面，暗处不能太深（深色模式亮边不能太亮） */
    val cloth: Hues,
    /** 玻璃染色：页面里的卡片、浮层、弹层（字多，最实） */
    val glass: Color, val lens: Color, val thick: Color,
    /** 分段选择的凹槽和滑块 */
    val track: Color, val thumb: Color,
    /** 导航条的玻璃和里面的霓虹绿液体；浅色下绿色更浓，才能和白玻璃分开 */
    val bar: Color, val neon: Liquid,
    /** 顶部反光、边缘高光、边缘暗部、投影 */
    val shine: Color, val rim: Color, val edge: Color, val shade: Color
)

private val LightExtra = Extra(
    false, Color(0xFF1B1C1E), Color(0x1F040506), Color.White, Color(0xFF1B1C1E), Color(0x40000000),
    Hues(Color(0xFF9C9FA6), Color(0xFFCBCDD2), Color(0xFFF3F4F7)),
    Color(0x5CFFFFFF), Color(0x80FFFFFF), Color(0xD6F7F9FD), Color(0x1A20242C), Color(0xE6FFFFFF),
    Color(0xC7F9FBFF), Liquid(Color(0xFFD0EE62), Color(0xFFA2EC2B), Color(0xFFADF05A), 30.dp),
    Color(0x59FFFFFF), Color.White, Color(0x24303640), Color(0x3D2A2E38)
)
private val DarkExtra = Extra(
    true, Color(0xFFE6E6E6), Color(0x40FFFFFF), Color(0xFF1B1D25), Color(0xFFE6E6E6), Color(0x80000000),
    Hues(Color(0xFF030406), Color(0xFF14161B), Color(0xFF3E424B)),
    Color(0x14FFFFFF), Color(0x94141722), Color(0xDB14161F), Color(0x12FFFFFF), Color(0x38FFFFFF),
    Color(0xD90C0D10), Liquid(Color(0xFFE2F59E), Color(0xFFBEFB5C), Color(0xFFC8FC90), 30.dp),
    Color(0x14FFFFFF), Color(0x73FFFFFF), Color(0x1AFFFFFF), Color(0x80000000)
)
val LocalExtra = staticCompositionLocalOf { LightExtra }

private val Inter = FontFamily(Font(R.font.inter_regular), Font(R.font.inter_medium, FontWeight.Medium), Font(R.font.inter_semibold, FontWeight.SemiBold))
private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Inter, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

private val Type = Typography(
    displayMedium = style(45, 52), displaySmall = style(36, 44), headlineLarge = style(32, 40), headlineSmall = style(24, 32),
    titleLarge = style(22, 28), titleMedium = style(16, 24, FontWeight.Medium), titleSmall = style(14, 20, FontWeight.Medium),
    bodyLarge = style(16, 24), bodyMedium = style(14, 20), bodySmall = style(12, 16),
    labelLarge = style(14, 20, FontWeight.Medium), labelMedium = style(12, 16, FontWeight.Medium), labelSmall = style(12, 16, FontWeight.Medium)
)
val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp)

/** 外观偏好：follow / light / dark */
object ThemePref {
    var value by mutableStateOf("follow")
        private set
    fun load() { value = Store["theme_mode"] ?: "follow" }
    fun set(pref: String) { value = pref; Store["theme_mode"] = pref }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = when (ThemePref.value) { "light" -> false; "dark" -> true; else -> isSystemInDarkTheme() }
    CompositionLocalProvider(LocalExtra provides if (dark) DarkExtra else LightExtra) {
        MaterialTheme(
            colorScheme = if (dark) Dark else Light, typography = Type,
            shapes = Shapes(small = RoundedCornerShape(16.dp), medium = RoundedCornerShape(24.dp), large = RoundedCornerShape(28.dp), extraLarge = RoundedCornerShape(36.dp)),
            content = content
        )
    }
}
