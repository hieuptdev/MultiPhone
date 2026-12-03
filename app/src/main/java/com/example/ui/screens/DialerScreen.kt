package com.example.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.CallRecord
import com.example.data.T9MatchResult
import com.example.data.T9Matcher
import com.example.ui.components.CallHistoryItem
import com.example.ui.components.T9Keypad
import com.example.ui.components.avatarColorFor
import com.example.ui.theme.EmeraldCall
import com.example.ui.theme.SpaceGroteskFontFamily

@Composable
fun DialerScreen(
    dialedDigits: String,
    t9Matches: List<T9MatchResult>,
    recentCalls: List<CallRecord>,
    dtmfEnabled: Boolean,
    onToggleDtmf: () -> Unit,
    onKeyPress: (String) -> Unit,
    onBackspace: () -> Unit,
    onClearAll: () -> Unit,
    onCallNumber: (String, String?) -> Unit,
    onSelectMatch: (String) -> Unit,
    onOpenCallDetail: (CallRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val isLandscape = maxWidth > maxHeight && maxWidth >= 500.dp
        val isCompactHeight = maxHeight < 520.dp

        val digitsDisplayBar: @Composable () -> Unit = {
            val digitsScrollState = rememberScrollState()
            LaunchedEffect(dialedDigits) {
                digitsScrollState.animateScrollTo(digitsScrollState.maxValue)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(animationSpec = tween(160))
                    .padding(horizontal = 20.dp, vertical = if (isLandscape) 6.dp else 10.dp)
                    .testTag("t9_display_bar"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (dialedDigits.isNotEmpty()) {
                    Spacer(modifier = Modifier.width(48.dp))
                    val formatted = T9Matcher.formatPhoneNumber(dialedDigits)
                    val (fontSize, lineHeight) = when {
                        formatted.length > 26 -> (if (isLandscape) 18.sp else 20.sp) to (if (isLandscape) 22.sp else 25.sp)
                        formatted.length > 16 -> (if (isLandscape) 20.sp else 23.sp) to (if (isLandscape) 24.sp else 28.sp)
                        formatted.length > 12 -> (if (isLandscape) 24.sp else 28.sp) to (if (isLandscape) 28.sp else 32.sp)
                        else -> (if (isLandscape) 28.sp else 34.sp) to (if (isLandscape) 32.sp else 38.sp)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(max = if (isLandscape) 88.dp else 140.dp)
                            .verticalScroll(digitsScrollState),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = formatted,
                            fontFamily = SpaceGroteskFontFamily,
                            fontSize = fontSize,
                            lineHeight = lineHeight,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            softWrap = true,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("t9_digits_text")
                        )
                    }
                    IconButton(
                        onClick = onClearAll,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("t9_clear_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.clear_all),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    Text(
                        text = "Nhập số bằng bàn phím T9",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            }
        }

        val keypadBlock: @Composable (Boolean) -> Unit = { compact ->
            T9Keypad(
                canCall = dialedDigits.isNotEmpty(),
                hasDigits = dialedDigits.isNotEmpty(),
                onKeyPress = onKeyPress,
                onBackspace = onBackspace,
                onClearAll = onClearAll,
                onCallClick = {
                    if (dialedDigits.isNotEmpty()) {
                        val matchedName = t9Matches.firstOrNull {
                            T9Matcher.normalizePhoneNumber(it.phoneNumber) ==
                                T9Matcher.normalizePhoneNumber(dialedDigits)
                        }?.displayName
                        onCallNumber(dialedDigits, matchedName)
                    }
                },
                compact = compact,
                reserveLeftFabSlot = false
            )
        }

        val headerAndResults: @Composable (Modifier) -> Unit = { contentModifier ->
            Column(modifier = contentModifier) {
                // Top Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = 20.dp,
                            vertical = if (isLandscape) 6.dp else 12.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(EmeraldCall.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Dialpad,
                                contentDescription = null,
                                tint = EmeraldCall,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "Chỉ nhập bằng bàn phím T9",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    IconButton(
                        onClick = onToggleDtmf,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("toggle_dtmf_button")
                    ) {
                        Icon(
                            imageVector = if (dtmfEnabled) {
                                Icons.AutoMirrored.Filled.VolumeUp
                            } else {
                                Icons.AutoMirrored.Filled.VolumeOff
                            },
                            contentDescription = stringResource(
                                if (dtmfEnabled) R.string.dtmf_on else R.string.dtmf_off
                            ),
                            tint = if (dtmfEnabled) {
                                EmeraldCall
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }

                if (isLandscape) {
                    digitsDisplayBar()
                }

                // Dynamic upper area: T9 search matches when typing, or recent calls preview when empty
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    if (dialedDigits.isNotEmpty()) {
                        if (t9Matches.isNotEmpty()) {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("t9_matches_list"),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(
                                    items = t9Matches,
                                    key = { "${it.phoneNumber}_${it.displayName}" }
                                ) { match ->
                                    T9MatchRow(
                                        match = match,
                                        onSelect = { onSelectMatch(match.phoneNumber) },
                                        onCall = { onCallNumber(match.phoneNumber, match.displayName) }
                                    )
                                }
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "Không tìm thấy danh bạ khớp T9",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "Nhấn nút Gọi bên dưới để gọi trực tiếp số này",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    } else if (recentCalls.isNotEmpty()) {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("dialer_recent_list"),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            item {
                                Text(
                                    text = "Gần đây",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                            }
                            items(
                                items = recentCalls.take(8),
                                key = { it.id }
                            ) { record ->
                                CallHistoryItem(
                                    record = record,
                                    onItemClick = { onOpenCallDetail(record) },
                                    onCallClick = { onCallNumber(record.phoneNumber, record.contactName) }
                                )
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Dialpad,
                                    contentDescription = null,
                                    tint = EmeraldCall.copy(alpha = 0.45f),
                                    modifier = Modifier.size(44.dp)
                                )
                                Text(
                                    text = stringResource(R.string.t9_hint),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }
        }

        if (isLandscape) {
            Row(modifier = Modifier.fillMaxSize()) {
                headerAndResults(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
                Box(
                    modifier = Modifier
                        .widthIn(min = 264.dp, max = 336.dp)
                        .fillMaxHeight()
                        .padding(top = 8.dp, bottom = 8.dp, end = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    keypadBlock(true)
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                headerAndResults(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
                digitsDisplayBar()
                keypadBlock(isCompactHeight)
            }
        }
    }
}

@Composable
private fun T9MatchRow(
    match: T9MatchResult,
    onSelect: () -> Unit,
    onCall: () -> Unit
) {
    val title = match.displayName ?: T9Matcher.formatPhoneNumber(match.phoneNumber)
    val avatarColor = avatarColorFor(title)
    val initial = title.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "#"

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onSelect),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(avatarColor.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                if (match.displayName != null) {
                    Text(
                        text = initial,
                        fontFamily = SpaceGroteskFontFamily,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = avatarColor
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.Person,
                        contentDescription = null,
                        tint = avatarColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${T9Matcher.formatPhoneNumber(match.phoneNumber)} • ${match.matchReason}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onCall,
                modifier = Modifier.size(48.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(EmeraldCall.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Call,
                        contentDescription = stringResource(R.string.call_action),
                        tint = EmeraldCall,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
