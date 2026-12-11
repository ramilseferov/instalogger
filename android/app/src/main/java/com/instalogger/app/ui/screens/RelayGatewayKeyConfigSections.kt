package com.instalogger.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.instalogger.app.R
import com.instalogger.app.engine.gateway.GatewayKeySlot
import com.instalogger.app.engine.gateway.GatewayProviderId
import com.instalogger.app.engine.gateway.GatewayResetPeriod
import com.instalogger.app.engine.gateway.RelayGatewayManager
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.AccentViolet
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.ui.theme.appSwitchColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class GatewayKeyAutomationDraft(
    val enabledCapabilities: Set<String>? = null,
    val resetPeriod: GatewayResetPeriod = GatewayResetPeriod.MONTHLY,
    val resetIntervalDays: Int = 30,
    val resetDayOfMonth: Int = 1,
    val autoReactivateOnReset: Boolean = true,
    val autoArchiveOnExhausted: Boolean = false,
    val autoUnarchiveOnReset: Boolean = true,
    val autoUnarchiveAtMs: Long = 0L,
    val autoUnarchiveWhenPoolExhausted: Boolean = false,
    val startArchived: Boolean = false
) {
    companion object {
        fun fromSlot(slot: GatewayKeySlot): GatewayKeyAutomationDraft = GatewayKeyAutomationDraft(
            enabledCapabilities = slot.enabledCapabilities,
            resetPeriod = slot.resetPeriod,
            resetIntervalDays = slot.resetIntervalDays,
            resetDayOfMonth = slot.resetDayOfMonth,
            autoReactivateOnReset = slot.autoReactivateOnReset,
            autoArchiveOnExhausted = slot.autoArchiveOnExhausted,
            autoUnarchiveOnReset = slot.autoUnarchiveOnReset,
            autoUnarchiveAtMs = slot.autoUnarchiveAtMs,
            autoUnarchiveWhenPoolExhausted = slot.autoUnarchiveWhenPoolExhausted,
            startArchived = slot.isArchived
        )
    }
}

private data class ScopeChipMeta(
    val key: String,
    val labelRes: Int,
    val icon: ImageVector
)

private val ALL_SCOPE_CHIPS = listOf(
    ScopeChipMeta("profiles", R.string.gateway_cap_profiles, Icons.Default.Person),
    ScopeChipMeta("posts", R.string.gateway_cap_posts, Icons.Default.GridOn),
    ScopeChipMeta("reels", R.string.gateway_cap_reels, Icons.Default.Movie),
    ScopeChipMeta("stories", R.string.gateway_cap_stories, Icons.Default.PlayCircleOutline),
    ScopeChipMeta("highlights", R.string.gateway_cap_highlights, Icons.Default.CollectionsBookmark),
    ScopeChipMeta("comments", R.string.gateway_cap_comments, Icons.Default.Forum),
    ScopeChipMeta("tagged_posts", R.string.gateway_cap_tagged, Icons.Default.LocalOffer),
    ScopeChipMeta("audience", R.string.gateway_cap_audience, Icons.Default.Groups)
)

internal fun capabilityLabelRes(capKey: String): Int = when (capKey) {
    "profiles" -> R.string.gateway_cap_profiles
    "posts" -> R.string.gateway_cap_posts
    "reels" -> R.string.gateway_cap_reels
    "stories" -> R.string.gateway_cap_stories
    "highlights" -> R.string.gateway_cap_highlights
    "comments" -> R.string.gateway_cap_comments
    "tagged_posts" -> R.string.gateway_cap_tagged
    "audience" -> R.string.gateway_cap_audience
    else -> R.string.gateway_cap_profiles
}

internal fun resetPeriodLabelRes(period: GatewayResetPeriod): Int = when (period) {
    GatewayResetPeriod.MONTHLY -> R.string.gateway_reset_period_monthly
    GatewayResetPeriod.EVERY_N_DAYS -> R.string.gateway_reset_period_custom_days
    GatewayResetPeriod.WEEKLY -> R.string.gateway_reset_period_weekly
    GatewayResetPeriod.DAILY -> R.string.gateway_reset_period_daily
    GatewayResetPeriod.MANUAL -> R.string.gateway_reset_period_manual
}

internal fun formatRelativeTargetTime(targetMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (targetMs <= 0L) return ""
    val diffMs = (targetMs - nowMs).coerceAtLeast(0L)
    val totalHours = diffMs / 3_600_000L
    val days = totalHours / 24L
    return when {
        days >= 2L -> "${days}d"
        days == 1L -> "1d ${(totalHours % 24L)}h"
        totalHours >= 1L -> "${totalHours}h"
        else -> "<1h"
    }
}

internal fun formatShortDate(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    return SimpleDateFormat("dd MMM", Locale.getDefault()).format(Date(epochMs))
}

@Composable
internal fun GatewayKeyScopeSelectorSection(
    provider: GatewayProviderId,
    enabledCapabilities: Set<String>?,
    onEnabledCapabilitiesChange: (Set<String>?) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val supportedSpecs = remember(provider) {
        ALL_SCOPE_CHIPS.filter { provider.capabilities.contains(it.key) }
    }
    val allEnabled = enabledCapabilities == null ||
        supportedSpecs.all { enabledCapabilities.contains(it.key) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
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
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        tint = AccentBlue,
                        modifier = Modifier.size(16.dp)
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.gateway_key_scopes_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.gateway_key_scopes_desc),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (allEnabled) AccentBlue.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onEnabledCapabilitiesChange(null)
                        }
                        .testTag("gateway_scopes_all_btn")
                ) {
                    Text(
                        text = stringResource(R.string.gateway_key_scopes_all),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (allEnabled) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                supportedSpecs.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { spec ->
                            val isSelected = enabledCapabilities == null || enabledCapabilities.contains(spec.key)
                            val chipBg by animateColorAsState(
                                targetValue = if (isSelected) AccentBlue.copy(alpha = 0.13f) else MaterialTheme.colorScheme.surface,
                                animationSpec = tween(180),
                                label = "scope_bg_${spec.key}"
                            )
                            val chipBorder by animateColorAsState(
                                targetValue = if (isSelected) AccentBlue.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                animationSpec = tween(180),
                                label = "scope_border_${spec.key}"
                            )
                            val chipFg by animateColorAsState(
                                targetValue = if (isSelected) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                                animationSpec = tween(180),
                                label = "scope_fg_${spec.key}"
                            )
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = chipBg,
                                border = BorderStroke(0.8.dp, chipBorder),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        val currentSet = (enabledCapabilities ?: provider.capabilities).toMutableSet()
                                        if (isSelected) {
                                            currentSet.remove(spec.key)
                                        } else {
                                            currentSet.add(spec.key)
                                        }
                                        val nextVal = if (supportedSpecs.all { currentSet.contains(it.key) }) {
                                            null
                                        } else {
                                            currentSet.toSet()
                                        }
                                        onEnabledCapabilitiesChange(nextVal)
                                    }
                                    .testTag("gateway_scope_toggle_${spec.key}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Icon(
                                        imageVector = spec.icon,
                                        contentDescription = null,
                                        tint = chipFg,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = stringResource(spec.labelRes),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (isSelected) {
                                        Box(
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clip(CircleShape)
                                                .background(AccentBlue),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(11.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            AnimatedVisibility(visible = enabledCapabilities != null && enabledCapabilities.isEmpty()) {
                Text(
                    text = stringResource(R.string.gateway_key_scopes_empty_warning),
                    style = MaterialTheme.typography.labelSmall,
                    color = StatusAmber
                )
            }
        }
    }
}

@Composable
internal fun GatewayKeyRenewalScheduleSection(
    draft: GatewayKeyAutomationDraft,
    onChange: (GatewayKeyAutomationDraft) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val nextPreviewMs = remember(draft.resetPeriod, draft.resetIntervalDays, draft.resetDayOfMonth) {
        RelayGatewayManager.computeNextResetAtMs(
            period = draft.resetPeriod,
            intervalDays = draft.resetIntervalDays,
            dayOfMonth = draft.resetDayOfMonth
        )
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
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
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = null,
                        tint = StatusGreen,
                        modifier = Modifier.size(16.dp)
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.gateway_renewal_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.gateway_renewal_desc),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (nextPreviewMs > 0L) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = StatusGreen.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = formatShortDate(nextPreviewMs),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = StatusGreen,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // Reset Period Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GatewayResetPeriod.entries.forEach { period ->
                    FilterChip(
                        selected = draft.resetPeriod == period,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onChange(draft.copy(resetPeriod = period))
                        },
                        label = { Text(stringResource(resetPeriodLabelRes(period)), fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = StatusGreen.copy(alpha = 0.15f),
                            selectedLabelColor = StatusGreen
                        ),
                        modifier = Modifier.testTag("gateway_reset_period_${period.key}")
                    )
                }
            }

            // Monthly Billing Day Picker
            AnimatedVisibility(
                visible = draft.resetPeriod == GatewayResetPeriod.MONTHLY,
                enter = fadeIn(tween(180)) + expandVertically(),
                exit = fadeOut(tween(120)) + shrinkVertically()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.gateway_renewal_billing_day_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(1, 5, 10, 15, 20, 25, 28).forEach { day ->
                            FilterChip(
                                selected = draft.resetDayOfMonth == day,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onChange(draft.copy(resetDayOfMonth = day))
                                },
                                label = { Text("$day", fontSize = 11.5.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AccentBlue.copy(alpha = 0.15f),
                                    selectedLabelColor = AccentBlue
                                )
                            )
                        }
                    }
                }
            }

            // Custom N-Days Interval Picker
            AnimatedVisibility(
                visible = draft.resetPeriod == GatewayResetPeriod.EVERY_N_DAYS,
                enter = fadeIn(tween(180)) + expandVertically(),
                exit = fadeOut(tween(120)) + shrinkVertically()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.gateway_renewal_interval_days_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(7, 14, 30, 60, 90).forEach { days ->
                            FilterChip(
                                selected = draft.resetIntervalDays == days,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onChange(draft.copy(resetIntervalDays = days))
                                },
                                label = { Text("${days}d", fontSize = 11.5.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AccentBlue.copy(alpha = 0.15f),
                                    selectedLabelColor = AccentBlue
                                )
                            )
                        }
                    }
                    OutlinedTextField(
                        value = draft.resetIntervalDays.toString(),
                        onValueChange = { raw ->
                            val v = raw.filter { it.isDigit() }.take(3).toIntOrNull()
                            if (v != null && v in 1..365) {
                                onChange(draft.copy(resetIntervalDays = v))
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("gateway_reset_interval_input"),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text(stringResource(R.string.gateway_renewal_interval_days_hint)) }
                    )
                }
            }

            // Auto-Reactivate on Reset Toggle
            CompactAutomationSwitchRow(
                title = stringResource(R.string.gateway_auto_reactivate_title),
                subtitle = stringResource(R.string.gateway_auto_reactivate_desc),
                checked = draft.autoReactivateOnReset,
                onCheckedChange = { onChange(draft.copy(autoReactivateOnReset = it)) },
                testTag = "gateway_switch_auto_reactivate"
            )

            // Auto-Archive on Exhausted Toggle
            CompactAutomationSwitchRow(
                title = stringResource(R.string.gateway_auto_archive_title),
                subtitle = stringResource(R.string.gateway_auto_archive_desc),
                checked = draft.autoArchiveOnExhausted,
                onCheckedChange = { onChange(draft.copy(autoArchiveOnExhausted = it)) },
                testTag = "gateway_switch_auto_archive"
            )
        }
    }
}

@Composable
internal fun GatewayKeyArchiveAutomationSection(
    isAddMode: Boolean,
    draft: GatewayKeyAutomationDraft,
    onChange: (GatewayKeyAutomationDraft) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val nowMs = remember { System.currentTimeMillis() }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Inventory2,
                    contentDescription = null,
                    tint = AccentViolet,
                    modifier = Modifier.size(16.dp)
                )
                Column {
                    Text(
                        text = stringResource(R.string.gateway_archive_queue_title),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(R.string.gateway_archive_queue_desc),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (isAddMode) {
                CompactAutomationSwitchRow(
                    title = stringResource(R.string.gateway_start_archived_title),
                    subtitle = stringResource(R.string.gateway_start_archived_desc),
                    checked = draft.startArchived,
                    onCheckedChange = { onChange(draft.copy(startArchived = it)) },
                    testTag = "gateway_switch_start_archived"
                )
            }

            CompactAutomationSwitchRow(
                title = stringResource(R.string.gateway_auto_unarchive_reset_title),
                subtitle = stringResource(R.string.gateway_auto_unarchive_reset_desc),
                checked = draft.autoUnarchiveOnReset,
                onCheckedChange = { onChange(draft.copy(autoUnarchiveOnReset = it)) },
                testTag = "gateway_switch_auto_unarchive_reset"
            )

            CompactAutomationSwitchRow(
                title = stringResource(R.string.gateway_standby_hotswap_title),
                subtitle = stringResource(R.string.gateway_standby_hotswap_desc),
                checked = draft.autoUnarchiveWhenPoolExhausted,
                onCheckedChange = { onChange(draft.copy(autoUnarchiveWhenPoolExhausted = it)) },
                testTag = "gateway_switch_standby_hotswap"
            )

            // Scheduled Auto-Unarchive Timer Chips
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.gateway_auto_unarchive_schedule_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (draft.autoUnarchiveAtMs > nowMs) {
                        Text(
                            text = "${formatShortDate(draft.autoUnarchiveAtMs)} (${formatRelativeTargetTime(draft.autoUnarchiveAtMs, nowMs)})",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = AccentViolet
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val delayPresets = listOf(0, 1, 3, 7, 14, 30)
                    delayPresets.forEach { days ->
                        val isNone = days == 0 && draft.autoUnarchiveAtMs <= 0L
                        val targetApprox = nowMs + days * 86_400_000L
                        val isMatch = if (days == 0) {
                            isNone
                        } else {
                            draft.autoUnarchiveAtMs > 0L && kotlin.math.abs(draft.autoUnarchiveAtMs - targetApprox) < 43_200_000L
                        }
                        FilterChip(
                            selected = isMatch,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val nextTs = if (days == 0) 0L else System.currentTimeMillis() + days * 86_400_000L
                                onChange(draft.copy(autoUnarchiveAtMs = nextTs))
                            },
                            label = {
                                Text(
                                    text = if (days == 0) stringResource(R.string.gateway_unarchive_delay_none) else "+${days}d",
                                    fontSize = 11.5.sp
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AccentViolet.copy(alpha = 0.16f),
                                selectedLabelColor = AccentViolet
                            ),
                            modifier = Modifier.testTag("gateway_unarchive_delay_$days")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactAutomationSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 15.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = appSwitchColors(),
            modifier = Modifier.testTag(testTag)
        )
    }
}
