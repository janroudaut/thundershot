package com.thundershot.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Amber = Color(0xFFFFD54A)
val AmberDim = Color(0xFF8A6D1F)
val StormBlue = Color(0xFF7FB2E5)
val NightInk = Color(0xFF05070C)
val Panel = Color(0xFF0E141F)
val Alert = Color(0xFFE05B4B)

private val scheme = darkColorScheme(
    primary = Amber,
    onPrimary = Color(0xFF1A1206),
    secondary = StormBlue,
    background = NightInk,
    onBackground = Color(0xFFE6EAF2),
    surface = Panel,
    onSurface = Color(0xFFE6EAF2),
    surfaceVariant = Color(0xFF16202E),
    onSurfaceVariant = Color(0xFF9FAABB),
    error = Alert,
)

private val typography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Light,
        fontSize = 34.sp,
        letterSpacing = 1.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        letterSpacing = 1.2.sp,
    ),
)

@Suppress("UNUSED_PARAMETER")
@Composable
fun ThunderShotTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
