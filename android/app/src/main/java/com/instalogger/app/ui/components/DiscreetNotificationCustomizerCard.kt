package com.instalogger.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.instalogger.app.R
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.util.NotificationIconStyle

@Composable
fun DiscreetNotificationCustomizerCard(
    stealthEnabled: Boolean,
    stealthTitle: String,
    stealthBody: String,
    stealthIconStyle: NotificationIconStyle,
    stealthHideMedia: Boolean,
    stealthForeground: Boolean,
    onToggleStealth: (Boolean) -> Unit,
    onTitleChange: (String) -> Unit,
    onBodyChange: (String) -> Unit,
    onSelectIcon: (NotificationIconStyle) -> Unit,
    onToggleHideMedia: (Boolean) -> Unit,
    onToggleForeground: (Boolean) -> Unit,
    onSendTest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val defaultStealthTitle = stringResource(R.string.stealth_notif_default_title)
    val defaultStealthBody = stringResource(R.string.stealth_notif_default_body)
    val realPreviewTitle = stringResource(R.string.stealth_notif_preview_real_title)
    val realPreviewBody = stringResource(R.string.stealth_notif_preview_real_body)

    val previewTitle = if (stealthEnabled) {
        stealthTitle.trim().ifBlank { defaultStealthTitle }
    } else {
        realPreviewTitle
    }
    val previewBody = if (stealthEnabled) {
        stealthBody.trim().ifBlank { defaultStealthBody }
    } else {
        realPreviewBody
    }
    val previewIconRes = if (stealthEnabled) stealthIconStyle.iconRes else R.drawable.ic_notification

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = ShapeTokens.LargeShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header toggle row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(ShapeTokens.SmallShape)
                        .background(StatusAmber.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VisibilityOff,
                        contentDescription = null,
                        tint = StatusAmber,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.stealth_notif_title),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.stealth_notif_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = stealthEnabled,
                    onCheckedChange = onToggleStealth,
                    modifier = Modifier.testTag("stealth_notif_master_switch")
                )
            }

            // Live Notification Shade Preview Card
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    val iconPodBg by animateColorAsState(
                        targetValue = if (stealthEnabled) Color(0xFF64748B) else Color(0xFFD62976),
                        animationSpec = tween(220),
                        label = "notif_preview_pod"
                    )
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(iconPodBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(previewIconRes),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(Color.White),
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AnimatedContent(
                                targetState = previewTitle,
                                transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(110)) },
                                label = "notif_preview_title",
                                modifier = Modifier.weight(1f)
                            ) { title ->
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = stringResource(R.string.stealth_notif_preview_now),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                        AnimatedContent(
                            targetState = previewBody,
                            transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(110)) },
                            label = "notif_preview_body"
                        ) { body ->
                            Text(
                                text = body,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = stealthEnabled,
                enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(120))
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Quick one-tap discreet message templates
                    val preset1Title = stringResource(R.string.stealth_preset_1_title)
                    val preset1Body = stringResource(R.string.stealth_preset_1_body)
                    val preset2Title = stringResource(R.string.stealth_preset_2_title)
                    val preset2Body = stringResource(R.string.stealth_preset_2_body)
                    val preset3Title = stringResource(R.string.stealth_preset_3_title)
                    val preset3Body = stringResource(R.string.stealth_preset_3_body)
                    val preset4Title = stringResource(R.string.stealth_preset_4_title)
                    val preset4Body = stringResource(R.string.stealth_preset_4_body)

                    val quickPresets = listOf(
                        preset1Title to preset1Body,
                        preset2Title to preset2Body,
                        preset3Title to preset3Body,
                        preset4Title to preset4Body
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.stealth_notif_presets_label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            quickPresets.forEach { (pTitle, pBody) ->
                                val selected = stealthTitle.trim() == pTitle && stealthBody.trim() == pBody
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        onTitleChange(pTitle)
                                        onBodyChange(pBody)
                                    },
                                    label = {
                                        Text(
                                            text = pTitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1
                                        )
                                    }
                                )
                            }
                        }
                    }

                    // Custom Title & Body inputs
                    OutlinedTextField(
                        value = stealthTitle,
                        onValueChange = onTitleChange,
                        label = { Text(stringResource(R.string.stealth_notif_custom_title_label)) },
                        placeholder = { Text(defaultStealthTitle) },
                        singleLine = true,
                        shape = ShapeTokens.SmallShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stealth_notif_title_input")
                    )

                    OutlinedTextField(
                        value = stealthBody,
                        onValueChange = onBodyChange,
                        label = { Text(stringResource(R.string.stealth_notif_custom_body_label)) },
                        placeholder = { Text(defaultStealthBody) },
                        singleLine = true,
                        shape = ShapeTokens.SmallShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stealth_notif_body_input")
                    )

                    // Status Bar Monochrome Icon Picker
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.stealth_notif_icon_label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            NotificationIconStyle.entries.forEach { style ->
                                val isSelected = style == stealthIconStyle
                                val chipBg by animateColorAsState(
                                    targetValue = if (isSelected) AccentBlue.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    animationSpec = tween(160),
                                    label = "notif_icon_chip_bg"
                                )
                                val chipBorder by animateColorAsState(
                                    targetValue = if (isSelected) AccentBlue else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                    animationSpec = tween(160),
                                    label = "notif_icon_chip_border"
                                )
                                Surface(
                                    shape = ShapeTokens.SmallShape,
                                    color = chipBg,
                                    border = BorderStroke(if (isSelected) 1.4.dp else 0.75.dp, chipBorder),
                                    modifier = Modifier
                                        .clip(ShapeTokens.SmallShape)
                                        .clickable { onSelectIcon(style) }
                                        .testTag("stealth_notif_icon_${style.key}")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Image(
                                            painter = painterResource(style.iconRes),
                                            contentDescription = stringResource(style.labelRes),
                                            colorFilter = ColorFilter.tint(
                                                if (isSelected) AccentBlue else MaterialTheme.colorScheme.onSurface
                                            ),
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = stringResource(style.labelRes),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontSize = 10.5.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isSelected) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

                    SettingSwitchRow(
                        title = stringResource(R.string.stealth_notif_hide_media_title),
                        description = stringResource(R.string.stealth_notif_hide_media_desc),
                        checked = stealthHideMedia,
                        onCheckedChange = onToggleHideMedia
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

                    SettingSwitchRow(
                        title = stringResource(R.string.stealth_notif_disguise_fg_title),
                        description = stringResource(R.string.stealth_notif_disguise_fg_desc),
                        checked = stealthForeground,
                        onCheckedChange = onToggleForeground
                    )

                    FilledTonalButton(
                        onClick = onSendTest,
                        shape = ShapeTokens.MediumShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 46.dp)
                            .testTag("stealth_notif_test_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.stealth_notif_test_btn),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
