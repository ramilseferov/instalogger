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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.data.local.TargetEntity
import com.instalogger.app.data.local.TargetSessionPolicy
import com.instalogger.app.engine.gateway.GatewayRoutingMode
import com.instalogger.app.engine.gateway.TargetGatewayPolicy
import com.instalogger.app.engine.pool.FollowerPoolEngine
import com.instalogger.app.engine.pool.FollowerPoolMode
import com.instalogger.app.engine.pool.TargetPoolOverride
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.ui.theme.StatusRed
import com.instalogger.app.util.AppLogger
import com.instalogger.app.util.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

private enum class TargetSettingsTab {
    ACCESS,
    MONITORING,
    POOL
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TargetPoolSettingsBottomSheet(
    target: TargetEntity,
    onDismissRequest: () -> Unit,
    onFlushed: (Long) -> Unit = {}
) {
    val context = LocalContext.current
    val app = context.applicationContext as InstaLoggerApp
    val settingsManager = app.settingsManager
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val gatewayState by app.relayGatewayManager.state.collectAsStateWithLifecycle()
    val globalHasSession = remember { app.sessionManager.hasSession() }

    val globalMode by settingsManager.poolMode.collectAsStateWithLifecycle()
    val globalFixed by settingsManager.poolFixedThreshold.collectAsStateWithLifecycle()
    val globalPercent by settingsManager.poolPercentThreshold.collectAsStateWithLifecycle()
    val globalDigest by settingsManager.poolDigestWindowMinutes.collectAsStateWithLifecycle()
    val globalCooldown by settingsManager.poolCooldownMinutes.collectAsStateWithLifecycle()
    val globalFollowing by settingsManager.poolApplyToFollowing.collectAsStateWithLifecycle()

    var activeTab by remember { mutableStateOf(TargetSettingsTab.ACCESS) }
    var poolAdvancedExpanded by remember { mutableStateOf(false) }

    // Per-profile Access & Monitoring state
    var isTargetActive by remember(target.username) { mutableStateOf(target.isActive) }
    var isTargetTurbo by remember(target.username) { mutableStateOf(target.isTurbo) }
    var checkIntervalSec by remember(target.username) { mutableLongStateOf(target.checkIntervalSeconds.coerceAtLeast(15L)) }
    var sessionPolicy by remember(target.username) { mutableStateOf(TargetSessionPolicy.fromKey(target.sessionPolicy)) }
    var apiPolicy by remember(target.username) { mutableStateOf(TargetGatewayPolicy.fromKey(target.apiGatewayPolicy)) }
    var syncStories by remember(target.username) { mutableStateOf(target.syncStories) }
    var syncHighlights by remember(target.username) { mutableStateOf(target.syncHighlights) }
    var syncPosts by remember(target.username) { mutableStateOf(target.syncPosts) }
    var syncReposts by remember(target.username) { mutableStateOf(target.syncReposts) }
    var syncAudience by remember(target.username) { mutableStateOf(target.syncAudience) }
    var storiesIntervalMin by remember(target.username) { mutableIntStateOf(target.storiesCheckIntervalMinutes.coerceIn(3, 720)) }
    var postsIntervalMin by remember(target.username) { mutableIntStateOf(target.postsCheckIntervalMinutes.coerceIn(5, 720)) }

    // Per-profile Follower Pool state
    var selectedOverride by remember(target.username) { mutableStateOf(TargetPoolOverride.fromKey(target.poolOverrideMode)) }
    var customThresholdText by remember(target.username) { mutableStateOf(target.poolCustomThreshold.coerceAtLeast(1L).toString()) }
    var customPercentText by remember(target.username) { mutableStateOf(target.poolCustomPercent.coerceIn(0.01, 100.0).toString()) }
    var customDigest by remember(target.username) { mutableIntStateOf(target.poolCustomDigestMinutes) }
    var customCooldown by remember(target.username) { mutableIntStateOf(target.poolCustomCooldownMinutes) }
    var applyFollowing by remember(target.username) { mutableIntStateOf(target.poolApplyToFollowing) }

    fun persistMonitoringConfig(
        active: Boolean = isTargetActive,
        turbo: Boolean = isTargetTurbo,
        intervalSec: Long = checkIntervalSec,
        sessPolicy: TargetSessionPolicy = sessionPolicy,
        gwPolicy: TargetGatewayPolicy = apiPolicy,
        stories: Boolean = syncStories,
        highlights: Boolean = syncHighlights,
        posts: Boolean = syncPosts,
        reposts: Boolean = syncReposts,
        audience: Boolean = syncAudience,
        storiesMin: Int = storiesIntervalMin,
        postsMin: Int = postsIntervalMin
    ) {
        scope.launch(Dispatchers.IO) {
            app.database.targetDao().updateMonitoringConfig(
                username = target.username,
                isActive = active,
                isTurbo = turbo,
                checkIntervalSeconds = intervalSec.coerceAtLeast(15L),
                sessionPolicy = sessPolicy.key,
                apiGatewayPolicy = gwPolicy.key,
                syncStories = stories,
                syncHighlights = highlights,
                syncPosts = posts,
                syncReposts = reposts,
                syncAudience = audience,
                storiesCheckIntervalMinutes = storiesMin.coerceIn(3, 720),
                postsCheckIntervalMinutes = postsMin.coerceIn(5, 720)
            )
            AppLogger.i(
                "TargetSettings",
                "Updated @${target.username}: active=$active turbo=$turbo int=${intervalSec}s sess=${sessPolicy.key} api=${gwPolicy.key} sync[S=$stories,H=$highlights,P=$posts,R=$reposts,A=$audience]"
            )
        }
    }

    fun persistPoolConfig(
        overrideMode: TargetPoolOverride = selectedOverride,
        threshold: Long = customThresholdText.toLongOrNull()?.coerceIn(1L, 1_000_000L) ?: target.poolCustomThreshold,
        percent: Double = customPercentText.replace(',', '.').toDoubleOrNull()?.coerceIn(0.01, 100.0) ?: target.poolCustomPercent,
        digest: Int = customDigest,
        cooldown: Int = customCooldown,
        following: Int = applyFollowing
    ) {
        scope.launch(Dispatchers.IO) {
            app.database.targetDao().updatePoolConfig(
                username = target.username,
                overrideMode = overrideMode.key,
                customThreshold = threshold,
                customPercent = percent,
                customDigestMinutes = digest,
                customCooldownMinutes = cooldown,
                applyToFollowing = following,
                nowMs = System.currentTimeMillis()
            )
        }
    }

    val effectiveMode = when (selectedOverride) {
        TargetPoolOverride.GLOBAL -> globalMode
        TargetPoolOverride.OFF -> FollowerPoolMode.OFF
        TargetPoolOverride.FIXED_COUNT -> FollowerPoolMode.FIXED_COUNT
        TargetPoolOverride.PERCENTAGE -> FollowerPoolMode.PERCENTAGE
        TargetPoolOverride.AUTO_ADAPTIVE -> FollowerPoolMode.AUTO_ADAPTIVE
    }

    val baseline = if (target.poolFollowerBaseline > 0L) target.poolFollowerBaseline else target.followersCount
    val netDelta = target.followersCount - baseline
    val effectiveFixed = if (selectedOverride == TargetPoolOverride.FIXED_COUNT) {
        customThresholdText.toLongOrNull()?.coerceIn(1L, 1_000_000L) ?: target.poolCustomThreshold
    } else globalFixed
    val effectivePercent = if (selectedOverride == TargetPoolOverride.PERCENTAGE) {
        customPercentText.replace(',', '.').toDoubleOrNull()?.coerceIn(0.01, 100.0) ?: target.poolCustomPercent
    } else globalPercent
    val autoThreshold = FollowerPoolEngine.resolveEffectiveThreshold(
        mode = FollowerPoolMode.AUTO_ADAPTIVE,
        fixedThreshold = effectiveFixed,
        percentThreshold = effectivePercent,
        referenceCount = target.followersCount
    )
    val effectiveThreshold = FollowerPoolEngine.resolveEffectiveThreshold(
        mode = effectiveMode,
        fixedThreshold = effectiveFixed,
        percentThreshold = effectivePercent,
        referenceCount = baseline
    )

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Clean Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = AccentBlue.copy(alpha = 0.14f),
                    modifier = Modifier.size(42.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = stringResource(R.string.target_settings_sheet_title, target.username),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusMiniChip(
                            label = if (isTargetActive) stringResource(R.string.gateway_status_active) else stringResource(R.string.target_badge_paused),
                            color = if (isTargetActive) StatusGreen else StatusAmber
                        )
                        StatusMiniChip(
                            label = when (sessionPolicy) {
                                TargetSessionPolicy.AUTO -> stringResource(R.string.target_session_policy_auto)
                                TargetSessionPolicy.USE_SESSION -> stringResource(R.string.target_session_policy_use)
                                TargetSessionPolicy.NO_SESSION -> stringResource(R.string.target_session_policy_none)
                            },
                            color = when (sessionPolicy) {
                                TargetSessionPolicy.NO_SESSION -> AccentBlue
                                TargetSessionPolicy.USE_SESSION -> if (globalHasSession) StatusGreen else StatusAmber
                                TargetSessionPolicy.AUTO -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        StatusMiniChip(
                            label = "API: ${apiPolicy.key}",
                            color = if (apiPolicy == TargetGatewayPolicy.OFF) MaterialTheme.colorScheme.onSurfaceVariant else AccentBlue
                        )
                    }
                }
                IconButton(
                    onClick = onDismissRequest,
                    modifier = Modifier.testTag("target_settings_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.action_close)
                    )
                }
            }

            // 2. Smooth 3-Tab Segmented Navigation (eliminates vertical wall-of-chips clutter)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(
                    Triple(TargetSettingsTab.ACCESS, R.string.target_tab_access, "target_tab_access"),
                    Triple(TargetSettingsTab.MONITORING, R.string.target_tab_monitoring, "target_tab_monitoring"),
                    Triple(TargetSettingsTab.POOL, R.string.target_tab_pool, "target_tab_pool")
                ).forEach { (tab, labelRes, tag) ->
                    val selected = activeTab == tab
                    val bg by animateColorAsState(
                        targetValue = if (selected) AccentBlue else Color.Transparent,
                        animationSpec = tween(200),
                        label = "tab_bg_${tab.name}"
                    )
                    val txt by animateColorAsState(
                        targetValue = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = tween(200),
                        label = "tab_txt_${tab.name}"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(11.dp))
                            .background(bg)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                activeTab = tab
                            }
                            .padding(vertical = 10.dp)
                            .testTag(tag),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = txt,
                            maxLines = 1
                        )
                    }
                }
            }

            // 3. Animated Tab Content
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AnimatedContent(
                    targetState = activeTab,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                    label = "target_settings_tab_content"
                ) { tab ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        when (tab) {
                            TargetSettingsTab.ACCESS -> {
                                // Card A: Active & Turbo
                                SettingsSectionCard {
                                    SettingsSwitchRow(
                                        icon = Icons.Default.Visibility,
                                        title = stringResource(R.string.target_active_label),
                                        subtitle = stringResource(R.string.target_active_desc),
                                        checked = isTargetActive,
                                        onCheckedChange = { v ->
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            isTargetActive = v
                                            persistMonitoringConfig(active = v)
                                        }
                                    )
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                    SettingsSwitchRow(
                                        icon = Icons.Default.Bolt,
                                        title = stringResource(R.string.dialog_turbo_label),
                                        subtitle = stringResource(R.string.target_turbo_override_desc),
                                        checked = isTargetTurbo,
                                        onCheckedChange = { v ->
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            isTargetTurbo = v
                                            persistMonitoringConfig(turbo = v)
                                        }
                                    )
                                }

                                // Card B: Per-Account Session Policy (AUTO | USE_SESSION | NO_SESSION)
                                SettingsSectionCard {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(Icons.Default.Key, contentDescription = null, tint = AccentBlue, modifier = Modifier.size(18.dp))
                                            Text(
                                                text = stringResource(R.string.target_session_policy_title),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                        StatusMiniChip(
                                            label = if (globalHasSession) stringResource(R.string.target_session_global_on) else stringResource(R.string.target_session_global_off),
                                            color = if (globalHasSession) StatusGreen else StatusAmber
                                        )
                                    }

                                    SegmentedPillRow(
                                        options = listOf(
                                            Triple(TargetSessionPolicy.AUTO, stringResource(R.string.target_session_policy_auto), "target_session_auto"),
                                            Triple(TargetSessionPolicy.USE_SESSION, stringResource(R.string.target_session_policy_use), "target_session_use"),
                                            Triple(TargetSessionPolicy.NO_SESSION, stringResource(R.string.target_session_policy_none), "target_session_none")
                                        ),
                                        selected = sessionPolicy,
                                        onSelect = { next ->
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            sessionPolicy = next
                                            persistMonitoringConfig(sessPolicy = next)
                                        }
                                    )

                                    val sessDescRes = when (sessionPolicy) {
                                        TargetSessionPolicy.AUTO -> R.string.target_session_desc_auto
                                        TargetSessionPolicy.USE_SESSION -> R.string.target_session_desc_use
                                        TargetSessionPolicy.NO_SESSION -> R.string.target_session_desc_none
                                    }
                                    Text(
                                        text = stringResource(sessDescRes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                // Card C: Per-Account Cloud API Policy (GLOBAL | FALLBACK | PRIORITY | OFF)
                                SettingsSectionCard {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(Icons.Default.Cloud, contentDescription = null, tint = AccentBlue, modifier = Modifier.size(18.dp))
                                            Text(
                                                text = stringResource(R.string.target_api_policy_title),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                        val poolBadgeColor = when {
                                            gatewayState.activeKeyCount > 0 -> StatusGreen
                                            gatewayState.hasKey -> StatusRed
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                        StatusMiniChip(
                                            label = stringResource(
                                                R.string.gateway_pool_active_count,
                                                gatewayState.activeKeyCount,
                                                gatewayState.keys.size
                                            ),
                                            color = poolBadgeColor
                                        )
                                    }

                                    SegmentedPillRow(
                                        options = listOf(
                                            Triple(TargetGatewayPolicy.GLOBAL, stringResource(R.string.pool_override_global), "target_api_global"),
                                            Triple(TargetGatewayPolicy.FALLBACK, stringResource(R.string.gateway_mode_fallback), "target_api_fallback"),
                                            Triple(TargetGatewayPolicy.PRIORITY, stringResource(R.string.gateway_mode_priority), "target_api_priority"),
                                            Triple(TargetGatewayPolicy.OFF, stringResource(R.string.gateway_mode_off), "target_api_off")
                                        ),
                                        selected = apiPolicy,
                                        onSelect = { next ->
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            apiPolicy = next
                                            persistMonitoringConfig(gwPolicy = next)
                                        }
                                    )

                                    val globalModeLabel = when (gatewayState.mode) {
                                        GatewayRoutingMode.OFF -> stringResource(R.string.gateway_mode_off)
                                        GatewayRoutingMode.FALLBACK -> stringResource(R.string.gateway_mode_fallback)
                                        GatewayRoutingMode.PRIORITY -> stringResource(R.string.gateway_mode_priority)
                                    }
                                    val apiDesc = when (apiPolicy) {
                                        TargetGatewayPolicy.GLOBAL -> stringResource(R.string.target_api_desc_global, globalModeLabel)
                                        TargetGatewayPolicy.FALLBACK -> stringResource(R.string.target_api_desc_fallback)
                                        TargetGatewayPolicy.PRIORITY -> stringResource(R.string.target_api_desc_priority)
                                        TargetGatewayPolicy.OFF -> stringResource(R.string.target_api_desc_off)
                                    }
                                    Text(
                                        text = apiDesc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            TargetSettingsTab.MONITORING -> {
                                // Card A: Synced Modules
                                SettingsSectionCard {
                                    Text(
                                        text = stringResource(R.string.target_sync_scope_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    SettingsSwitchRow(
                                        icon = Icons.Default.PlayCircleOutline,
                                        title = stringResource(R.string.target_sync_stories),
                                        subtitle = stringResource(R.string.target_sync_stories_desc),
                                        checked = syncStories,
                                        onCheckedChange = { v -> syncStories = v; persistMonitoringConfig(stories = v) }
                                    )
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                    SettingsSwitchRow(
                                        icon = Icons.Default.AutoAwesome,
                                        title = stringResource(R.string.target_sync_highlights),
                                        subtitle = stringResource(R.string.target_sync_highlights_desc),
                                        checked = syncHighlights,
                                        onCheckedChange = { v -> syncHighlights = v; persistMonitoringConfig(highlights = v) }
                                    )
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                    SettingsSwitchRow(
                                        icon = Icons.Default.GridView,
                                        title = stringResource(R.string.target_sync_posts),
                                        subtitle = stringResource(R.string.target_sync_posts_desc),
                                        checked = syncPosts,
                                        onCheckedChange = { v -> syncPosts = v; persistMonitoringConfig(posts = v) }
                                    )
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                    SettingsSwitchRow(
                                        icon = Icons.Default.Repeat,
                                        title = stringResource(R.string.target_sync_reposts),
                                        subtitle = stringResource(R.string.target_sync_reposts_desc),
                                        checked = syncReposts,
                                        onCheckedChange = { v -> syncReposts = v; persistMonitoringConfig(reposts = v) }
                                    )
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                    SettingsSwitchRow(
                                        icon = Icons.Default.Group,
                                        title = stringResource(R.string.target_sync_audience),
                                        subtitle = stringResource(R.string.target_sync_audience_desc),
                                        checked = syncAudience,
                                        onCheckedChange = { v -> syncAudience = v; persistMonitoringConfig(audience = v) }
                                    )
                                }

                                // Card B: Intervals
                                SettingsSectionCard {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Default.Schedule, contentDescription = null, tint = AccentBlue, modifier = Modifier.size(18.dp))
                                        Text(
                                            text = stringResource(R.string.target_speed_section_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }

                                    IntervalSelectorRow(
                                        label = stringResource(R.string.target_check_interval_label),
                                        options = listOf(30L to "30s", 60L to "1m", 180L to "3m", 300L to "5m", 900L to "15m", 1800L to "30m"),
                                        selected = checkIntervalSec,
                                        onSelect = { sec ->
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            checkIntervalSec = sec
                                            persistMonitoringConfig(intervalSec = sec)
                                        }
                                    )

                                    IntervalSelectorRow(
                                        label = stringResource(R.string.target_stories_interval_label),
                                        options = listOf(5 to "5m", 10 to "10m", 15 to "15m", 30 to "30m", 60 to "1h"),
                                        selected = storiesIntervalMin,
                                        onSelect = { m ->
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            storiesIntervalMin = m
                                            persistMonitoringConfig(storiesMin = m)
                                        }
                                    )

                                    IntervalSelectorRow(
                                        label = stringResource(R.string.target_posts_interval_label),
                                        options = listOf(10 to "10m", 15 to "15m", 30 to "30m", 60 to "1h", 180 to "3h"),
                                        selected = postsIntervalMin,
                                        onSelect = { m ->
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            postsIntervalMin = m
                                            persistMonitoringConfig(postsMin = m)
                                        }
                                    )
                                }
                            }

                            TargetSettingsTab.POOL -> {
                                // Card A: Live Pool Status + Flush
                                SettingsSectionCard {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = stringResource(R.string.pool_live_status_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        TextButton(
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                scope.launch(Dispatchers.IO) {
                                                    val now = System.currentTimeMillis()
                                                    app.database.targetDao().resetPoolAccumulators(
                                                        username = target.username,
                                                        followerBaseline = target.followersCount,
                                                        followingBaseline = target.followingCount,
                                                        lastAlertAt = now,
                                                        nowMs = now
                                                    )
                                                }
                                                onFlushed(netDelta)
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(stringResource(R.string.pool_action_flush_reset), style = MaterialTheme.typography.labelMedium)
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        PoolMetricTile(
                                            label = stringResource(R.string.pool_baseline_label),
                                            value = FormatUtils.formatCompactNumber(baseline),
                                            modifier = Modifier.weight(1f)
                                        )
                                        PoolMetricTile(
                                            label = stringResource(R.string.pool_current_label),
                                            value = FormatUtils.formatCompactNumber(target.followersCount),
                                            modifier = Modifier.weight(1f)
                                        )
                                        val deltaColor = when {
                                            netDelta > 0 -> StatusGreen
                                            netDelta < 0 -> StatusRed
                                            else -> MaterialTheme.colorScheme.onSurface
                                        }
                                        PoolMetricTile(
                                            label = "Delta",
                                            value = "${if (netDelta >= 0) "+" else ""}$netDelta / $effectiveThreshold",
                                            valueColor = deltaColor,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }

                                // Card B: Pool Mode
                                SettingsSectionCard {
                                    Text(
                                        text = stringResource(R.string.pool_mode_section_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        listOf(
                                            TargetPoolOverride.GLOBAL to R.string.pool_override_global,
                                            TargetPoolOverride.OFF to R.string.pool_mode_off,
                                            TargetPoolOverride.FIXED_COUNT to R.string.pool_mode_fixed,
                                            TargetPoolOverride.PERCENTAGE to R.string.pool_mode_percent,
                                            TargetPoolOverride.AUTO_ADAPTIVE to R.string.pool_mode_auto
                                        ).forEach { (overrideOpt, labelRes) ->
                                            val sel = selectedOverride == overrideOpt
                                            FilterChip(
                                                selected = sel,
                                                onClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    selectedOverride = overrideOpt
                                                    persistPoolConfig(overrideMode = overrideOpt)
                                                },
                                                label = { Text(stringResource(labelRes), fontSize = 12.sp) },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = AccentBlue.copy(alpha = 0.16f),
                                                    selectedLabelColor = AccentBlue
                                                )
                                            )
                                        }
                                    }

                                    if (selectedOverride == TargetPoolOverride.FIXED_COUNT) {
                                        OutlinedTextField(
                                            value = customThresholdText,
                                            onValueChange = { raw ->
                                                val digits = raw.filter(Char::isDigit).take(7)
                                                customThresholdText = digits
                                                digits.toLongOrNull()?.takeIf { it > 0L }?.let {
                                                    persistPoolConfig(threshold = it)
                                                }
                                            },
                                            label = { Text(stringResource(R.string.pool_threshold_label)) },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    } else if (selectedOverride == TargetPoolOverride.PERCENTAGE) {
                                        OutlinedTextField(
                                            value = customPercentText,
                                            onValueChange = { raw ->
                                                val filtered = raw.filter { it.isDigit() || it == '.' || it == ',' }.take(6)
                                                customPercentText = filtered
                                                filtered.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0.0 }?.let {
                                                    persistPoolConfig(percent = it.coerceIn(0.01, 100.0))
                                                }
                                            },
                                            label = { Text(stringResource(R.string.pool_percent_label)) },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    } else if (effectiveMode == FollowerPoolMode.AUTO_ADAPTIVE) {
                                        Text(
                                            text = stringResource(R.string.pool_auto_resolved_hint, autoThreshold),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = AccentBlue
                                        )
                                    }
                                }

                                // Card C: Collapsible Advanced Pool Timing
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(18.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { poolAdvancedExpanded = !poolAdvancedExpanded }
                                                .padding(horizontal = 16.dp, vertical = 13.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = stringResource(R.string.target_pool_advanced_title),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Icon(
                                                imageVector = if (poolAdvancedExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        AnimatedVisibility(
                                            visible = poolAdvancedExpanded,
                                            enter = fadeIn(tween(180)) + expandVertically(spring(stiffness = Spring.StiffnessMediumLow)),
                                            exit = fadeOut(tween(120)) + shrinkVertically()
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                                IntervalSelectorRow(
                                                    label = "${stringResource(R.string.pool_digest_title)} (${if (globalDigest <= 0) "Off" else "${globalDigest}m"})",
                                                    options = listOf(-1 to stringResource(R.string.pool_override_global), 0 to stringResource(R.string.pool_option_off), 15 to "15m", 60 to "1h", 360 to "6h"),
                                                    selected = customDigest,
                                                    onSelect = { v -> customDigest = v; persistPoolConfig(digest = v) }
                                                )
                                                IntervalSelectorRow(
                                                    label = "${stringResource(R.string.pool_cooldown_title)} (${if (globalCooldown <= 0) "Off" else "${globalCooldown}m"})",
                                                    options = listOf(-1 to stringResource(R.string.pool_override_global), 0 to stringResource(R.string.pool_option_off), 5 to "5m", 15 to "15m", 60 to "1h"),
                                                    selected = customCooldown,
                                                    onSelect = { v -> customCooldown = v; persistPoolConfig(cooldown = v) }
                                                )
                                                IntervalSelectorRow(
                                                    label = "${stringResource(R.string.pool_apply_following_title)} (${if (globalFollowing) "On" else "Off"})",
                                                    options = listOf(-1 to stringResource(R.string.pool_override_global), 0 to stringResource(R.string.pool_option_off), 1 to stringResource(R.string.pool_option_on)),
                                                    selected = applyFollowing,
                                                    onSelect = { v -> applyFollowing = v; persistPoolConfig(following = v) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = if (checked) AccentBlue.copy(alpha = 0.13f) else MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.size(34.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (checked) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun <T> SegmentedPillRow(
    options: List<Triple<T, String, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEach { (value, label, tag) ->
            val isSelected = value == selected
            val bg by animateColorAsState(
                targetValue = if (isSelected) AccentBlue else Color.Transparent,
                animationSpec = tween(180),
                label = "seg_bg_$tag"
            )
            val txt by animateColorAsState(
                targetValue = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                animationSpec = tween(180),
                label = "seg_txt_$tag"
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(bg)
                    .clickable { onSelect(value) }
                    .padding(vertical = 9.dp, horizontal = 4.dp)
                    .testTag(tag),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 11.5.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = txt,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun <T> IntervalSelectorRow(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            options.forEach { (value, text) ->
                val active = value == selected
                FilterChip(
                    selected = active,
                    onClick = { onSelect(value) },
                    label = { Text(text, fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = AccentBlue.copy(alpha = 0.16f),
                        selectedLabelColor = AccentBlue
                    )
                )
            }
        }
    }
}

@Composable
private fun StatusMiniChip(
    label: String,
    color: Color
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.13f),
        border = BorderStroke(0.6.dp, color.copy(alpha = 0.35f))
    ) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = color,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun PoolMetricTile(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = ShapeTokens.MediumShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
