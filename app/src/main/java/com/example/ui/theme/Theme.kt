package com.example.ui.theme

import android.app.Activity
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AppDisplayPreferences
import com.example.data.AppThemeColorPreset
import com.example.data.AppThemeMode

// Fallback Material 3 Expressive Palette (used only on API < 27 or if wallpaper colors are unavailable)
private val ExpressiveDarkColorScheme = darkColorScheme(
    primary = Color(0xFF34D399),
    onPrimary = Color(0xFF003822),
    primaryContainer = Color(0xFF005233),
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color(0xFF003549),
    secondaryContainer = Color(0xFF004D6B),
    onSecondaryContainer = Color(0xFFBAE6FD),
    tertiary = Color(0xFF4ADE80),
    onTertiary = Color(0xFF052E16),
    tertiaryContainer = Color(0xFF14532D),
    onTertiaryContainer = Color(0xFFBBF7D0),
    error = CoralMissed,
    onError = Color.White,
    background = Color(0xFF0D1117),
    onBackground = Color(0xFFF3F4F6),
    surface = Color(0xFF161B22),
    onSurface = Color(0xFFF9FAFB),
    surfaceVariant = Color(0xFF212834),
    onSurfaceVariant = Color(0xFFCBD5E1),
    outline = Color(0xFF475569),
    outlineVariant = Color(0xFF2D3748)
)

private val ExpressiveLightColorScheme = lightColorScheme(
    primary = Color(0xFF16A34A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCFCE7),
    onPrimaryContainer = Color(0xFF052E16),
    secondary = Color(0xFF0284C7),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF082F49),
    tertiary = Color(0xFF1E8E3E),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD1FAE5),
    onTertiaryContainer = Color(0xFF064E3B),
    error = CoralMissed,
    onError = Color.White,
    background = Color(0xFFF1F5F9),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF334155),
    outline = Color(0xFF64748B),
    outlineVariant = Color(0xFFCBD5E1)
)

@Composable
fun T9DialerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val view = LocalView.current
    var wallpaperRevision by remember { mutableIntStateOf(0) }

    val themeMode by AppDisplayPreferences.observeThemeMode(context).collectAsStateWithLifecycle()
    val colorPreset by AppDisplayPreferences.observeThemeColorPreset(context).collectAsStateWithLifecycle()
    val customSeedArgb by AppDisplayPreferences.observeCustomSeedColor(context).collectAsStateWithLifecycle()

    val effectiveDarkTheme = when (themeMode) {
        AppThemeMode.SYSTEM -> darkTheme
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }

    val useDynamicWallpaper = dynamicColor && colorPreset == AppThemeColorPreset.DYNAMIC

    // Listen to live system wallpaper color changes (Android 8.1+ / API 27+) when Dynamic mode is active.
    if (useDynamicWallpaper && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
        DisposableEffect(context) {
            val wallpaperManager = runCatching { WallpaperManager.getInstance(context) }.getOrNull()
            val listener = WallpaperManager.OnColorsChangedListener { _, which ->
                if ((which and WallpaperManager.FLAG_SYSTEM) != 0) {
                    wallpaperRevision++
                }
            }
            if (wallpaperManager != null) {
                runCatching {
                    wallpaperManager.addOnColorsChangedListener(listener, Handler(Looper.getMainLooper()))
                }
            }
            onDispose {
                if (wallpaperManager != null) {
                    runCatching { wallpaperManager.removeOnColorsChangedListener(listener) }
                }
            }
        }
    }

    val colorScheme = remember(
        effectiveDarkTheme,
        useDynamicWallpaper,
        colorPreset,
        customSeedArgb,
        wallpaperRevision,
        configuration.uiMode
    ) {
        when {
            !useDynamicWallpaper -> {
                val seedArgb = if (colorPreset == AppThemeColorPreset.CUSTOM) {
                    customSeedArgb
                } else {
                    colorPreset.seedArgb ?: AppDisplayPreferences.DEFAULT_CUSTOM_SEED_COLOR
                }
                buildSeedColorScheme(seedArgb = seedArgb, darkTheme = effectiveDarkTheme)
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                // Android 12–17 native Material You / Monet dynamic wallpaper palette
                if (effectiveDarkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 -> {
                // Android 8.1–11 fallback: extract seed colors directly from live wallpaper
                val colors = runCatching {
                    WallpaperManager.getInstance(context)
                        .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                }.getOrNull()
                if (colors != null) {
                    buildWallpaperDerivedColorScheme(colors, effectiveDarkTheme)
                } else {
                    if (effectiveDarkTheme) ExpressiveDarkColorScheme else ExpressiveLightColorScheme
                }
            }
            effectiveDarkTheme -> ExpressiveDarkColorScheme
            else -> ExpressiveLightColorScheme
        }
    }

    // Keep system status/navigation bar icon contrast aligned with manual Light/Dark theme selection
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !effectiveDarkTheme
                controller.isAppearanceLightNavigationBars = !effectiveDarkTheme
            }
        }
    }

    val fontScalePercent by AppDisplayPreferences.observeFontScalePercent(context).collectAsStateWithLifecycle()
    val baseDensity = LocalDensity.current
    val effectiveDensity = remember(baseDensity, fontScalePercent) {
        if (fontScalePercent in AppDisplayPreferences.MIN_FONT_PERCENT..AppDisplayPreferences.MAX_FONT_PERCENT) {
            Density(
                density = baseDensity.density,
                fontScale = fontScalePercent / 100f
            )
        } else {
            baseDensity
        }
    }

    CompositionLocalProvider(LocalDensity provides effectiveDensity) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}

fun buildSeedColorScheme(
    seedArgb: Int,
    darkTheme: Boolean
): ColorScheme {
    val hsl = FloatArray(3).also { ColorUtils.colorToHSL(seedArgb, it) }
    val pHue = hsl[0]
    val isNeutralSlate = hsl[1] < 0.22f
    val pSat = if (isNeutralSlate) hsl[1].coerceIn(0.08f, 0.22f) else hsl[1].coerceIn(0.38f, 0.88f)
    val sHue = (pHue + 24f) % 360f
    val sSat = if (isNeutralSlate) pSat * 0.9f else (pSat * 0.72f).coerceIn(0.24f, 0.65f)
    val tHue = (pHue + 54f) % 360f
    val tSat = if (isNeutralSlate) pSat else (pSat * 0.80f).coerceIn(0.30f, 0.74f)

    fun tone(hue: Float, sat: Float, lightness: Float): Color {
        return Color(ColorUtils.HSLToColor(floatArrayOf(hue, sat, lightness)))
    }

    val surfaceTintSat = if (isNeutralSlate) 0.08f else 0.16f

    return if (darkTheme) {
        darkColorScheme(
            primary = tone(pHue, pSat, 0.72f),
            onPrimary = tone(pHue, pSat, 0.12f),
            primaryContainer = tone(pHue, (pSat * 0.85f).coerceAtMost(0.75f), 0.25f),
            onPrimaryContainer = tone(pHue, pSat, 0.92f),
            secondary = tone(sHue, sSat, 0.72f),
            onSecondary = tone(sHue, sSat, 0.14f),
            secondaryContainer = tone(sHue, (sSat * 0.80f).coerceAtMost(0.65f), 0.25f),
            onSecondaryContainer = tone(sHue, sSat, 0.90f),
            tertiary = tone(tHue, tSat, 0.74f),
            onTertiary = tone(tHue, tSat, 0.14f),
            tertiaryContainer = tone(tHue, (tSat * 0.82f).coerceAtMost(0.70f), 0.27f),
            onTertiaryContainer = tone(tHue, tSat, 0.92f),
            error = Color(0xFFFFB4AB),
            onError = Color(0xFF690005),
            background = tone(pHue, surfaceTintSat * 0.85f, 0.08f),
            onBackground = tone(pHue, 0.06f, 0.93f),
            surface = tone(pHue, surfaceTintSat, 0.12f),
            onSurface = tone(pHue, 0.06f, 0.94f),
            surfaceVariant = tone(pHue, surfaceTintSat * 1.15f, 0.19f),
            onSurfaceVariant = tone(pHue, 0.10f, 0.78f),
            outline = tone(pHue, 0.12f, 0.50f),
            outlineVariant = tone(pHue, 0.14f, 0.26f)
        )
    } else {
        lightColorScheme(
            primary = tone(pHue, pSat, 0.39f),
            onPrimary = Color.White,
            primaryContainer = tone(pHue, (pSat * 0.85f).coerceAtMost(0.82f), 0.89f),
            onPrimaryContainer = tone(pHue, pSat, 0.14f),
            secondary = tone(sHue, sSat, 0.41f),
            onSecondary = Color.White,
            secondaryContainer = tone(sHue, (sSat * 0.78f).coerceAtMost(0.76f), 0.90f),
            onSecondaryContainer = tone(sHue, sSat, 0.15f),
            tertiary = tone(tHue, tSat, 0.40f),
            onTertiary = Color.White,
            tertiaryContainer = tone(tHue, (tSat * 0.82f).coerceAtMost(0.78f), 0.90f),
            onTertiaryContainer = tone(tHue, tSat, 0.14f),
            error = Color(0xFFBA1A1A),
            onError = Color.White,
            background = tone(pHue, surfaceTintSat * 1.25f, 0.96f),
            onBackground = tone(pHue, 0.10f, 0.11f),
            surface = tone(pHue, surfaceTintSat, 0.99f),
            onSurface = tone(pHue, 0.10f, 0.11f),
            surfaceVariant = tone(pHue, surfaceTintSat * 1.3f, 0.91f),
            onSurfaceVariant = tone(pHue, 0.12f, 0.30f),
            outline = tone(pHue, 0.12f, 0.48f),
            outlineVariant = tone(pHue, 0.16f, 0.82f)
        )
    }
}

@RequiresApi(Build.VERSION_CODES.O_MR1)
private fun buildWallpaperDerivedColorScheme(
    wallpaperColors: WallpaperColors,
    darkTheme: Boolean
): ColorScheme {
    val primaryArgb = wallpaperColors.primaryColor.toArgb()
    val secondaryArgb = wallpaperColors.secondaryColor?.toArgb() ?: primaryArgb
    val tertiaryArgb = wallpaperColors.tertiaryColor?.toArgb() ?: secondaryArgb

    val pHsl = FloatArray(3).also { ColorUtils.colorToHSL(primaryArgb, it) }
    val sHsl = FloatArray(3).also { ColorUtils.colorToHSL(secondaryArgb, it) }
    val tHsl = FloatArray(3).also { ColorUtils.colorToHSL(tertiaryArgb, it) }

    val pHue = pHsl[0]
    val pSat = pHsl[1].coerceIn(0.35f, 0.85f)
    val sHue = if (secondaryArgb != primaryArgb) sHsl[0] else (pHue + 28f) % 360f
    val sSat = sHsl[1].coerceIn(0.28f, 0.70f)
    val tHue = if (tertiaryArgb != primaryArgb) tHsl[0] else (pHue + 60f) % 360f
    val tSat = tHsl[1].coerceIn(0.35f, 0.78f)

    fun tone(hue: Float, sat: Float, lightness: Float): Color {
        return Color(ColorUtils.HSLToColor(floatArrayOf(hue, sat, lightness)))
    }

    return if (darkTheme) {
        darkColorScheme(
            primary = tone(pHue, pSat, 0.72f),
            onPrimary = tone(pHue, pSat, 0.14f),
            primaryContainer = tone(pHue, (pSat * 0.85f).coerceAtMost(0.75f), 0.26f),
            onPrimaryContainer = tone(pHue, pSat, 0.90f),
            secondary = tone(sHue, sSat, 0.72f),
            onSecondary = tone(sHue, sSat, 0.15f),
            secondaryContainer = tone(sHue, (sSat * 0.8f).coerceAtMost(0.65f), 0.26f),
            onSecondaryContainer = tone(sHue, sSat, 0.90f),
            tertiary = tone(tHue, tSat, 0.74f),
            onTertiary = tone(tHue, tSat, 0.14f),
            tertiaryContainer = tone(tHue, (tSat * 0.85f).coerceAtMost(0.72f), 0.28f),
            onTertiaryContainer = tone(tHue, tSat, 0.92f),
            error = Color(0xFFFFB4AB),
            onError = Color(0xFF690005),
            background = tone(pHue, 0.14f, 0.08f),
            onBackground = tone(pHue, 0.08f, 0.92f),
            surface = tone(pHue, 0.15f, 0.12f),
            onSurface = tone(pHue, 0.08f, 0.93f),
            surfaceVariant = tone(pHue, 0.18f, 0.19f),
            onSurfaceVariant = tone(pHue, 0.12f, 0.78f),
            outline = tone(pHue, 0.14f, 0.50f),
            outlineVariant = tone(pHue, 0.16f, 0.26f)
        )
    } else {
        lightColorScheme(
            primary = tone(pHue, pSat, 0.38f),
            onPrimary = Color.White,
            primaryContainer = tone(pHue, (pSat * 0.85f).coerceAtMost(0.80f), 0.88f),
            onPrimaryContainer = tone(pHue, pSat, 0.14f),
            secondary = tone(sHue, sSat, 0.40f),
            onSecondary = Color.White,
            secondaryContainer = tone(sHue, (sSat * 0.80f).coerceAtMost(0.75f), 0.89f),
            onSecondaryContainer = tone(sHue, sSat, 0.15f),
            tertiary = tone(tHue, tSat, 0.40f),
            onTertiary = Color.White,
            tertiaryContainer = tone(tHue, (tSat * 0.85f).coerceAtMost(0.78f), 0.89f),
            onTertiaryContainer = tone(tHue, tSat, 0.14f),
            error = Color(0xFFBA1A1A),
            onError = Color.White,
            background = tone(pHue, 0.22f, 0.96f),
            onBackground = tone(pHue, 0.12f, 0.11f),
            surface = tone(pHue, 0.18f, 0.99f),
            onSurface = tone(pHue, 0.12f, 0.11f),
            surfaceVariant = tone(pHue, 0.22f, 0.90f),
            onSurfaceVariant = tone(pHue, 0.14f, 0.30f),
            outline = tone(pHue, 0.14f, 0.48f),
            outlineVariant = tone(pHue, 0.18f, 0.80f)
        )
    }
}
