package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import com.example.data.AppThemeColorPreset
import com.example.data.AppThemeMode
import kotlin.math.roundToInt

@Composable
fun ThemeAppearanceSettingsCard(
    themeMode: AppThemeMode,
    colorPreset: AppThemeColorPreset,
    customSeedArgb: Int,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onSelectColorPreset: (AppThemeColorPreset) -> Unit,
    onUpdateCustomSeedColor: (Int) -> Unit,
    onResetTheme: () -> Unit
) {
    val isCustomized = themeMode != AppThemeMode.SYSTEM || colorPreset != AppThemeColorPreset.DYNAMIC

    val initialHsl = remember(customSeedArgb) {
        FloatArray(3).also { ColorUtils.colorToHSL(customSeedArgb, it) }
    }
    var hue by remember(customSeedArgb) { mutableFloatStateOf(initialHsl[0]) }
    var saturation by remember(customSeedArgb) {
        mutableFloatStateOf(initialHsl[1].coerceIn(0.25f, 0.95f))
    }

    val liveCustomArgb = remember(hue, saturation) {
        ColorUtils.HSLToColor(floatArrayOf(hue, saturation, 0.45f))
    }
    val liveCustomColor = remember(liveCustomArgb) { Color(liveCustomArgb) }
    val liveHex = remember(liveCustomArgb) {
        String.format("#%06X", 0xFFFFFF and liveCustomArgb)
    }

    val hueSpectrumBrush = remember {
        Brush.horizontalGradient(
            colors = listOf(
                Color(0xFFFF3B30),
                Color(0xFFFF9500),
                Color(0xFFFFCC00),
                Color(0xFF34C759),
                Color(0xFF00C7BE),
                Color(0xFF007AFF),
                Color(0xFF5856D6),
                Color(0xFFAF52DE),
                Color(0xFFFF2D55),
                Color(0xFFFF3B30)
            )
        )
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header + Reset button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Palette,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Màu giao diện",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (isCustomized) {
                    TextButton(
                        onClick = onResetTheme,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("settings_reset_theme_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.RestartAlt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Mặc định", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // Light / Dark / System Mode Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AppThemeMode.entries.forEach { mode ->
                    val selected = themeMode == mode
                    val modeIcon = when (mode) {
                        AppThemeMode.SYSTEM -> Icons.Filled.BrightnessAuto
                        AppThemeMode.LIGHT -> Icons.Filled.LightMode
                        AppThemeMode.DARK -> Icons.Filled.DarkMode
                    }
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectThemeMode(mode) },
                        leadingIcon = {
                            Icon(
                                imageVector = modeIcon,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_theme_mode_${mode.storageValue}")
                    )
                }
            }

            // Color Accent Swatches Row
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 2.dp)
            ) {
                items(
                    items = AppThemeColorPreset.entries,
                    key = { it.storageValue }
                ) { preset ->
                    val isSelected = colorPreset == preset
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelectColorPreset(preset) }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .testTag("settings_theme_color_${preset.storageValue}")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .then(
                                    if (isSelected) {
                                        Modifier.border(
                                            width = 2.5.dp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            shape = CircleShape
                                        )
                                    } else {
                                        Modifier.border(
                                            width = 1.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                            shape = CircleShape
                                        )
                                    }
                                )
                                .padding(4.dp)
                                .clip(CircleShape)
                                .then(
                                    when (preset) {
                                        AppThemeColorPreset.DYNAMIC -> Modifier.background(
                                            Brush.sweepGradient(
                                                colors = listOf(
                                                    Color(0xFF4285F4),
                                                    Color(0xFF34A853),
                                                    Color(0xFFFBBC04),
                                                    Color(0xFFEA4335),
                                                    Color(0xFF4285F4)
                                                )
                                            )
                                        )
                                        AppThemeColorPreset.CUSTOM -> Modifier.background(liveCustomColor)
                                        else -> Modifier.background(
                                            Color(preset.seedArgb ?: 0xFF1E8E3E.toInt())
                                        )
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            when {
                                isSelected -> Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = preset.label,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                                preset == AppThemeColorPreset.DYNAMIC -> Icon(
                                    imageVector = Icons.Filled.AutoAwesome,
                                    contentDescription = preset.label,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                preset == AppThemeColorPreset.CUSTOM -> Icon(
                                    imageVector = Icons.Filled.Colorize,
                                    contentDescription = preset.label,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Text(
                            text = preset.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1
                        )
                    }
                }
            }

            // Custom Hue & Saturation Fine-Tuner when "Tự chọn" is active
            AnimatedVisibility(visible = colorPreset == AppThemeColorPreset.CUSTOM) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Tự pha màu chủ đạo",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = liveCustomColor
                            ) {
                                Text(
                                    text = liveHex,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }

                        // Rainbow Hue strip + Slider
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Tông màu",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(hueSpectrumBrush)
                            )
                            Slider(
                                value = hue,
                                onValueChange = { nextHue ->
                                    hue = nextHue
                                    val nextArgb = ColorUtils.HSLToColor(floatArrayOf(nextHue, saturation, 0.45f))
                                    onUpdateCustomSeedColor(nextArgb)
                                },
                                valueRange = 0f..360f,
                                colors = SliderDefaults.colors(
                                    thumbColor = liveCustomColor,
                                    activeTrackColor = liveCustomColor
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_custom_hue_slider")
                            )
                        }

                        // Saturation slider
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Độ đậm màu",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "${(saturation * 100f).roundToInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Slider(
                                value = saturation,
                                onValueChange = { nextSat ->
                                    saturation = nextSat
                                    val nextArgb = ColorUtils.HSLToColor(floatArrayOf(hue, nextSat, 0.45f))
                                    onUpdateCustomSeedColor(nextArgb)
                                },
                                valueRange = 0.25f..0.95f,
                                colors = SliderDefaults.colors(
                                    thumbColor = liveCustomColor,
                                    activeTrackColor = liveCustomColor
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_custom_saturation_slider")
                            )
                        }
                    }
                }
            }
        }
    }
}
