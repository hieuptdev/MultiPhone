package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AppDisplayPreferences
import com.example.data.AppThemeColorPreset
import com.example.data.AppThemeMode
import com.example.sync.GoogleSyncUiState
import com.example.sync.MultiDeviceSilentSyncScheduler
import com.example.sync.OdooApiManager
import com.example.sync.OdooApiSettings
import com.example.telecom.IncomingCallFlashController
import com.example.ui.theme.Sim1Green
import com.example.ui.theme.SpaceGroteskFontFamily
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSettingsSheet(
    fontScalePercent: Int,
    highRefreshRateEnabled: Boolean,
    maxRefreshRateHz: Int,
    flashOnIncomingCallEnabled: Boolean = false,
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    themeColorPreset: AppThemeColorPreset = AppThemeColorPreset.DYNAMIC,
    customSeedColorArgb: Int = AppDisplayPreferences.DEFAULT_CUSTOM_SEED_COLOR,
    multiDeviceMissedNotifEnabled: Boolean = true,
    odooSettings: OdooApiSettings,
    googleSyncState: GoogleSyncUiState,
    isDefaultDialer: Boolean,
    recordingsCount: Int,
    onApplyFontScalePercent: (Int) -> Unit,
    onToggleHighRefreshRate: (Boolean) -> Unit,
    onToggleFlashOnIncomingCall: (Boolean) -> Unit = {},
    onSelectThemeMode: (AppThemeMode) -> Unit = {},
    onSelectThemeColorPreset: (AppThemeColorPreset) -> Unit = {},
    onUpdateCustomSeedColor: (Int) -> Unit = {},
    onResetTheme: () -> Unit = {},
    onToggleMultiDeviceMissedNotif: (Boolean) -> Unit = {},
    onToggleOdooEnabled: (Boolean) -> Unit,
    onSaveOdooApiUrl: (String) -> Unit,
    onOpenGoogleSync: () -> Unit,
    onOpenRecordings: () -> Unit,
    onRequestDefaultDialer: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val currentDensity = LocalDensity.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val systemFontPercent = remember(context) {
        (context.resources.configuration.fontScale * 100f)
            .roundToInt()
            .coerceIn(AppDisplayPreferences.MIN_FONT_PERCENT, AppDisplayPreferences.MAX_FONT_PERCENT)
    }
    val isCustomActive = fontScalePercent in AppDisplayPreferences.MIN_FONT_PERCENT..AppDisplayPreferences.MAX_FONT_PERCENT
    val activePercent = if (isCustomActive) fontScalePercent else systemFontPercent

    var sliderPercent by remember { mutableFloatStateOf(activePercent.toFloat()) }

    LaunchedEffect(activePercent) {
        sliderPercent = activePercent.toFloat()
    }

    val previewPercent = sliderPercent
        .roundToInt()
        .coerceIn(AppDisplayPreferences.MIN_FONT_PERCENT, AppDisplayPreferences.MAX_FONT_PERCENT)

    val previewDensity = remember(currentDensity.density, previewPercent) {
        Density(
            density = currentDensity.density,
            fontScale = previewPercent / 100f
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Sheet Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cài đặt",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Tùy chỉnh giao diện, trả lời tự động, flash và đồng bộ",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 0. Theme Mode & Custom UI Color Section
            ThemeAppearanceSettingsCard(
                themeMode = themeMode,
                colorPreset = themeColorPreset,
                customSeedArgb = customSeedColorArgb,
                onSelectThemeMode = onSelectThemeMode,
                onSelectColorPreset = onSelectThemeColorPreset,
                onUpdateCustomSeedColor = onUpdateCustomSeedColor,
                onResetTheme = onResetTheme
            )

            // 1. In-App Font Size Section
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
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
                                imageVector = Icons.Filled.FormatSize,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Kích thước font chữ",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (isCustomActive) {
                            TextButton(
                                onClick = {
                                    onApplyFontScalePercent(AppDisplayPreferences.SYSTEM_DEFAULT_PERCENT)
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("settings_reset_font_size_button")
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

                    // Live Font Size Preview Card (updates live while dragging slider)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (isCustomActive) {
                                        "Xem trước ($previewPercent%)"
                                    } else {
                                        "Xem trước ($previewPercent% • Mặc định máy)"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("settings_current_font_size_text")
                                )
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Text(
                                        text = fontSizeLabel(previewPercent),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }

                            CompositionLocalProvider(LocalDensity provides previewDensity) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "A",
                                            fontFamily = SpaceGroteskFontFamily,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Nguyễn Văn An",
                                            fontFamily = SpaceGroteskFontFamily,
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "0912 345 678 • 09:30",
                                            fontFamily = SpaceGroteskFontFamily,
                                            fontSize = 14.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Slider + -5% / +5% step buttons (commits globally on release so slider stays steady)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalIconButton(
                            onClick = {
                                val next = (activePercent - 5).coerceAtLeast(AppDisplayPreferences.MIN_FONT_PERCENT)
                                onApplyFontScalePercent(next)
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("settings_font_minus_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Remove,
                                contentDescription = "Giảm cỡ chữ"
                            )
                        }

                        Slider(
                            value = sliderPercent,
                            onValueChange = { raw ->
                                val stepped = ((raw / 5f).roundToInt() * 5)
                                    .coerceIn(AppDisplayPreferences.MIN_FONT_PERCENT, AppDisplayPreferences.MAX_FONT_PERCENT)
                                sliderPercent = stepped.toFloat()
                            },
                            onValueChangeFinished = {
                                val finalPercent = sliderPercent
                                    .roundToInt()
                                    .coerceIn(AppDisplayPreferences.MIN_FONT_PERCENT, AppDisplayPreferences.MAX_FONT_PERCENT)
                                onApplyFontScalePercent(finalPercent)
                            },
                            valueRange = AppDisplayPreferences.MIN_FONT_PERCENT.toFloat()..AppDisplayPreferences.MAX_FONT_PERCENT.toFloat(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_font_slider")
                        )

                        FilledTonalIconButton(
                            onClick = {
                                val next = (activePercent + 5).coerceAtMost(AppDisplayPreferences.MAX_FONT_PERCENT)
                                onApplyFontScalePercent(next)
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("settings_font_plus_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = "Tăng cỡ chữ"
                            )
                        }
                    }

                    // Quick Font Size Presets
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item(key = "font_preset_default") {
                            FilterChip(
                                selected = !isCustomActive,
                                onClick = {
                                    onApplyFontScalePercent(AppDisplayPreferences.SYSTEM_DEFAULT_PERCENT)
                                },
                                label = {
                                    Text(
                                        text = "Mặc định",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                modifier = Modifier.testTag("settings_font_preset_default")
                            )
                        }
                        items(
                            items = AppDisplayPreferences.PRESET_FONT_PERCENTS,
                            key = { "font_preset_$it" }
                        ) { preset ->
                            FilterChip(
                                selected = isCustomActive && fontScalePercent == preset,
                                onClick = { onApplyFontScalePercent(preset) },
                                label = {
                                    Text(
                                        text = "$preset%",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                modifier = Modifier.testTag("settings_font_preset_$preset")
                            )
                        }
                    }

                    Text(
                        text = "Chỉ thay đổi kích thước chữ trong ứng dụng (từ 70% đến 150%), không làm ảnh hưởng đến bố cục hay ứng dụng khác trên máy.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 2. High Refresh Rate (120Hz) Section
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Speed,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Tần số quét cao (120Hz)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (highRefreshRateEnabled) {
                                "Đang ưu tiên tốc độ tối đa màn hình (${maxRefreshRateHz}Hz)"
                            } else {
                                "Đang dùng tần số quét mặc định của hệ thống"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = highRefreshRateEnabled,
                        onCheckedChange = onToggleHighRefreshRate,
                        modifier = Modifier.testTag("settings_high_refresh_rate_switch")
                    )
                }
            }

            // 2b. Multi-Device Missed Call Notifications Section
            val isSilentSyncActive by MultiDeviceSilentSyncScheduler.isActiveFlow.collectAsStateWithLifecycle()
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.NotificationsActive,
                        contentDescription = null,
                        tint = if (multiDeviceMissedNotifEnabled && isSilentSyncActive) Sim1Green else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Thông báo gọi nhỡ tức thì đa thiết bị",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = when {
                                !multiDeviceMissedNotifEnabled ->
                                    "Đang tắt thông báo cuộc gọi nhỡ từ các thiết bị khác"
                                isSilentSyncActive ->
                                    "Đang chạy ngầm im lặng (không hiện trên thanh trạng thái)"
                                else ->
                                    "Báo nhanh kèm tên thiết bị khi đã kết nối đồng bộ Google Sheets"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (multiDeviceMissedNotifEnabled && isSilentSyncActive) {
                                Sim1Green
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Switch(
                        checked = multiDeviceMissedNotifEnabled,
                        onCheckedChange = onToggleMultiDeviceMissedNotif,
                        modifier = Modifier.testTag("settings_multi_device_missed_notif_switch")
                    )
                }
            }

            // 2c. Incoming Call Flash Alert Section
            val hasFlashHardware = remember(context) {
                IncomingCallFlashController.hasFlashHardware(context)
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
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = if (flashOnIncomingCallEnabled) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Nhấp nháy flash khi có cuộc gọi đến",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = when {
                                    !hasFlashHardware -> "Thiết bị này không có đèn flash sau"
                                    flashOnIncomingCallEnabled -> "Đèn flash sau sẽ tự nháy nhịp khi đổ chuông và tắt ngay khi nghe máy"
                                    else -> "Đang tắt cảnh báo bằng đèn flash khi có cuộc gọi đến"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = flashOnIncomingCallEnabled && hasFlashHardware,
                            enabled = hasFlashHardware,
                            onCheckedChange = onToggleFlashOnIncomingCall,
                            modifier = Modifier.testTag("settings_flash_incoming_switch")
                        )
                    }

                    if (flashOnIncomingCallEnabled && hasFlashHardware) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            FilledTonalButton(
                                onClick = { IncomingCallFlashController.testFlashOnce(context) },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("settings_flash_test_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.FlashOn,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Thử nháy flash", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }

            // 2d. Auto-Answer with Audio Greeting Section
            AutoAnswerSettingsCard()

            // 3. Odoo API Push Configuration Section
            var odooUrlDraft by remember(odooSettings.apiUrl) { mutableStateOf(odooSettings.apiUrl) }
            var showOdooUrlError by remember { mutableStateOf(false) }
            var odooUrlSavedNotice by remember { mutableStateOf(false) }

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
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CloudUpload,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Nhập lên Odoo (API)",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (odooSettings.enabled) {
                                    "Đang bật nút Nhập lên Odoo"
                                } else {
                                    "Đang ẩn nút Nhập lên Odoo"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = odooSettings.enabled,
                            onCheckedChange = onToggleOdooEnabled,
                            modifier = Modifier.testTag("settings_odoo_enabled_switch")
                        )
                    }

                    OutlinedTextField(
                        value = odooUrlDraft,
                        onValueChange = {
                            odooUrlDraft = it
                            showOdooUrlError = false
                            odooUrlSavedNotice = false
                        },
                        label = { Text("Đường dẫn API Odoo") },
                        placeholder = { Text("https://odoo.example.com/api/contact") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Link,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        singleLine = true,
                        isError = showOdooUrlError,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_odoo_url_input")
                    )

                    if (showOdooUrlError) {
                        Text(
                            text = "Đường dẫn không hợp lệ. Vui lòng nhập URL đầy đủ bắt đầu bằng https:// hoặc http://",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "POST application/json • {name, phone}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                val trimmed = odooUrlDraft.trim()
                                if (trimmed.isEmpty() || OdooApiManager.isValidApiUrl(trimmed)) {
                                    showOdooUrlError = false
                                    onSaveOdooApiUrl(trimmed)
                                    odooUrlSavedNotice = true
                                } else {
                                    showOdooUrlError = true
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier.testTag("settings_odoo_save_url_button")
                        ) {
                            if (odooUrlSavedNotice) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Đã lưu", style = MaterialTheme.typography.labelLarge)
                            } else {
                                Text("Lưu URL", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }

            // 4. Quick App Settings Shortcuts
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsActionRow(
                        icon = if (googleSyncState.isConnectedToSheet) Icons.Filled.CloudDone else Icons.Filled.CloudOff,
                        title = "Đồng bộ Google Sheets",
                        subtitle = if (googleSyncState.isConnectedToSheet) {
                            googleSyncState.spreadsheetTitle.ifBlank { googleSyncState.accountEmail }
                        } else if (googleSyncState.isSignedIn) {
                            "${googleSyncState.accountEmail} • Chưa chọn bảng tính"
                        } else {
                            "Đăng nhập Google để đồng bộ đa thiết bị"
                        },
                        testTag = "settings_google_sync_row",
                        onClick = onOpenGoogleSync
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )

                    SettingsActionRow(
                        icon = Icons.Filled.GraphicEq,
                        title = "Bản ghi âm cuộc gọi",
                        subtitle = if (recordingsCount > 0) {
                            "$recordingsCount bản ghi âm đã lưu trên máy"
                        } else {
                            "Xem và phát lại các cuộc gọi đã ghi âm"
                        },
                        testTag = "settings_recordings_row",
                        onClick = onOpenRecordings
                    )

                    if (!isDefaultDialer) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        )
                        SettingsActionRow(
                            icon = Icons.Filled.PhoneAndroid,
                            title = "Ứng dụng gọi mặc định",
                            subtitle = "Đặt ứng dụng làm trình gọi điện mặc định của máy",
                            testTag = "settings_default_dialer_row",
                            onClick = onRequestDefaultDialer
                        )
                    }
                }
            }
        }
    }
}

private fun fontSizeLabel(percent: Int): String = when {
    percent <= 80 -> "Nhỏ"
    percent <= 95 -> "Hơi nhỏ"
    percent <= 105 -> "Vừa"
    percent <= 120 -> "Lớn"
    percent <= 135 -> "Rất lớn"
    else -> "Cực lớn"
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}
