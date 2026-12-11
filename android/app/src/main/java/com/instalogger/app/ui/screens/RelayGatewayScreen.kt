package com.instalogger.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.engine.gateway.GatewayKeySlot
import com.instalogger.app.engine.gateway.GatewayKeyStatus
import com.instalogger.app.engine.gateway.GatewayProviderId
import com.instalogger.app.engine.gateway.GatewayResetPeriod
import com.instalogger.app.engine.gateway.GatewayRoutingMode
import com.instalogger.app.engine.gateway.GatewayTestReport
import com.instalogger.app.engine.gateway.RelayGatewayManager
import com.instalogger.app.engine.gateway.RelayGatewayState
import com.instalogger.app.service.InstaLoggerForegroundService
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.AccentViolet
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.ui.theme.StatusRed
import com.instalogger.app.ui.theme.appSwitchColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RelayGatewayScreen(
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val app = context.applicationContext as InstaLoggerApp
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }

    val state by app.relayGatewayManager.state.collectAsStateWithLifecycle()

    var showAddKeySheet by remember { mutableStateOf(false) }
    var showGetApiKeySheet by remember { mutableStateOf(false) }

    var editingKeyId by remember { mutableStateOf<String?>(null) }
    val editingSlot = remember(state.keys, editingKeyId) {
        editingKeyId?.let { id -> state.keys.firstOrNull { it.id == id } }
    }

    var testingKeyId by remember { mutableStateOf<String?>(null) }
    var syncingKeyId by remember { mutableStateOf<String?>(null) }
    var isSyncingAll by remember { mutableStateOf(false) }
    var lastSyncFeedbackByKey by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var testReport by remember { mutableStateOf<GatewayTestReport?>(null) }

    var advancedExpanded by remember { mutableStateOf(false) }
    var endpointDraft by remember(state.baseUrl) { mutableStateOf(state.baseUrl) }
    var endpointError by remember { mutableStateOf<String?>(null) }
    var showArchiveTab by remember { mutableStateOf(false) }

    val statusInfo = remember(state) { resolveGatewayStatusVisual(state) }
    val animatedAccent by animateColorAsState(
        targetValue = statusInfo.color,
        animationSpec = tween(durationMillis = 260),
        label = "gateway_accent_color"
    )
    val animatedQuota by animateFloatAsState(
        targetValue = state.usageFraction,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow),
        label = "gateway_quota_progress"
    )

    fun syncSingleKeyBalance(slot: GatewayKeySlot) {
        if (!slot.provider.supportsZeroCreditSync) {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.gateway_key_sync_unsupported))
            }
            return
        }
        if (syncingKeyId != null || isSyncingAll) return
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        syncingKeyId = slot.id
        scope.launch {
            val items = withContext(Dispatchers.IO) {
                app.relayGatewayClient.syncQuotas(slot.id)
            }
            syncingKeyId = null
            val item = items.firstOrNull { it.keyId == slot.id }
            val updatedSlot = app.relayGatewayManager.state.value.keys.firstOrNull { it.id == slot.id } ?: slot
            if (item != null && item.ok) {
                val usedVal = item.used ?: updatedSlot.monthlyUsed
                val remVal = item.remaining ?: updatedSlot.remainingCredits
                val summary = context.getString(
                    R.string.gateway_key_sync_result,
                    formatCreditsValue(usedVal, updatedSlot.creditsUnit, numFmt),
                    formatCreditsValue(remVal, updatedSlot.creditsUnit, numFmt)
                )
                lastSyncFeedbackByKey = lastSyncFeedbackByKey + (slot.id to summary)
                snackbarHostState.showSnackbar("${updatedSlot.label}: $summary")
            } else {
                val errMsg = item?.message?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.gateway_sync_quotas_failed)
                snackbarHostState.showSnackbar(errMsg)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.gateway_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.gateway_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("gateway_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.gateway_cd_back)
                        )
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 1. Calm Hero Status & Aggregate Quota Ring Card (Single restrained status indicator)
                GatewayHeroCard(
                    state = state,
                    statusLabel = stringResource(statusInfo.labelRes),
                    statusColor = animatedAccent,
                    quotaProgress = animatedQuota
                )

                // 2. Multi-Key Pool Card
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        ),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // Pool Title + Clean Action Header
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
                                    imageVector = Icons.Default.Key,
                                    contentDescription = null,
                                    tint = AccentBlue,
                                    modifier = Modifier.size(19.dp)
                                )
                                Text(
                                    text = stringResource(R.string.gateway_pool_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (state.supportsZeroCreditSyncCount > 0) {
                                IconButton(
                                    onClick = {
                                        if (!isSyncingAll && syncingKeyId == null) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            isSyncingAll = true
                                            scope.launch {
                                                val items = withContext(Dispatchers.IO) {
                                                    app.relayGatewayClient.syncQuotas()
                                                }
                                                isSyncingAll = false
                                                val okCount = items.count { it.ok }
                                                val msg = if (okCount > 0) {
                                                    context.getString(R.string.gateway_sync_quotas_done, okCount)
                                                } else {
                                                    context.getString(R.string.gateway_sync_quotas_failed)
                                                }
                                                snackbarHostState.showSnackbar(msg)
                                            }
                                        }
                                    },
                                    enabled = !isSyncingAll,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("gateway_sync_quotas_button")
                                ) {
                                    if (isSyncingAll) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.Sync,
                                            contentDescription = stringResource(R.string.gateway_key_cd_sync),
                                            tint = AccentBlue,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Spacious 2-Button Quick Action Bar ("API açarı al" + "+ Açar əlavə et")
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showGetApiKeySheet = true
                                },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = AccentBlue.copy(alpha = 0.13f),
                                    contentColor = AccentBlue
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("gateway_get_api_key_btn")
                            ) {
                                Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    text = stringResource(R.string.gateway_get_key_btn),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (state.keys.size < RelayGatewayManager.MAX_KEYS) {
                                OutlinedButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        showAddKeySheet = true
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("gateway_toggle_add_key")
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.gateway_pool_add_btn),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (state.keys.isNotEmpty()) {
                            GatewayCapabilityCoverageStrip(state = state)
                        }

                        // Segmented Pool Tabs: Active Pool vs Waiting / Archive Queue
                        if (state.keys.isNotEmpty()) {
                            val activePool = remember(state.keys) { state.activePoolKeys }
                            val archivedPool = remember(state.keys) { state.archivedPoolKeys }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f))
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                listOf(
                                    Triple(false, stringResource(R.string.gateway_tab_active_pool, activePool.size), "gateway_tab_active"),
                                    Triple(true, stringResource(R.string.gateway_tab_archived_pool, archivedPool.size), "gateway_tab_archived")
                                ).forEach { (isArchTab, tabLabel, tag) ->
                                    val selected = showArchiveTab == isArchTab
                                    val tabBg by animateColorAsState(
                                        targetValue = if (selected) {
                                            if (isArchTab) AccentViolet else AccentBlue
                                        } else Color.Transparent,
                                        animationSpec = tween(200),
                                        label = "pool_tab_bg_$isArchTab"
                                    )
                                    val tabFg by animateColorAsState(
                                        targetValue = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                        animationSpec = tween(200),
                                        label = "pool_tab_fg_$isArchTab"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(tabBg)
                                            .clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                showArchiveTab = isArchTab
                                            }
                                            .testTag(tag),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = tabLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = tabFg,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            AnimatedContent(
                                targetState = showArchiveTab,
                                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                                label = "gateway_pool_tab_content"
                            ) { viewingArchived ->
                                val displayedKeys = if (viewingArchived) archivedPool else activePool
                                if (displayedKeys.isEmpty()) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (viewingArchived) Icons.Default.Inventory2 else Icons.Default.Key,
                                                contentDescription = null,
                                                tint = if (viewingArchived) AccentViolet else AccentBlue,
                                                modifier = Modifier.size(19.dp)
                                            )
                                            Text(
                                                text = stringResource(
                                                    if (viewingArchived) R.string.gateway_archive_pool_empty
                                                    else R.string.gateway_active_pool_empty
                                                ),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                        displayedKeys.forEach { slot ->
                                            GatewayKeySlotRow(
                                                slot = slot,
                                                isTesting = testingKeyId == slot.id,
                                                isSyncing = syncingKeyId == slot.id,
                                                syncFeedback = lastSyncFeedbackByKey[slot.id],
                                                onSyncBalance = { syncSingleKeyBalance(slot) },
                                                onTest = {
                                                    if (testingKeyId == null) {
                                                        testingKeyId = slot.id
                                                        testReport = null
                                                        scope.launch {
                                                            val rep = withContext(Dispatchers.IO) {
                                                                app.relayGatewayClient.testKey(slot.id)
                                                            }
                                                            testReport = rep
                                                            testingKeyId = null
                                                        }
                                                    }
                                                },
                                                onTogglePause = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    if (slot.isArchived) {
                                                        app.relayGatewayManager.unarchiveKey(slot.id)
                                                        InstaLoggerForegroundService.resetAllBackoffs(fullReset = true)
                                                        scope.launch {
                                                            snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_key_unarchived))
                                                        }
                                                    } else {
                                                        val willPause = slot.status != GatewayKeyStatus.PAUSED
                                                        app.relayGatewayManager.toggleKeyPaused(slot.id, willPause)
                                                        if (!willPause) {
                                                            InstaLoggerForegroundService.resetAllBackoffs(fullReset = true)
                                                        }
                                                    }
                                                },
                                                onToggleArchive = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    if (slot.isArchived) {
                                                        app.relayGatewayManager.unarchiveKey(slot.id)
                                                        InstaLoggerForegroundService.resetAllBackoffs(fullReset = true)
                                                        scope.launch {
                                                            snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_key_unarchived))
                                                        }
                                                    } else {
                                                        app.relayGatewayManager.archiveKey(slot.id)
                                                        scope.launch {
                                                            snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_key_archived))
                                                        }
                                                    }
                                                },
                                                onEdit = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    editingKeyId = slot.id
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = stringResource(R.string.gateway_pool_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }

                        // Test Report Banner
                        AnimatedVisibility(
                            visible = testReport != null,
                            enter = fadeIn(tween(200)) + expandVertically(spring(stiffness = Spring.StiffnessMediumLow)),
                            exit = fadeOut(tween(150)) + shrinkVertically()
                        ) {
                            testReport?.let { report ->
                                val tint = if (report.ok) StatusGreen else StatusAmber
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = tint.copy(alpha = 0.10f),
                                    border = BorderStroke(0.7.dp, tint.copy(alpha = 0.3f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (report.ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                            contentDescription = null,
                                            tint = tint,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = report.message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (report.latencyMs > 0L) {
                                            Text(
                                                text = stringResource(R.string.gateway_latency_format, report.latencyMs),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tint,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Routing Mode Card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.gateway_mode_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f))
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(
                                Triple(GatewayRoutingMode.OFF, R.string.gateway_mode_off, "gateway_mode_off"),
                                Triple(GatewayRoutingMode.FALLBACK, R.string.gateway_mode_fallback, "gateway_mode_fallback"),
                                Triple(GatewayRoutingMode.PRIORITY, R.string.gateway_mode_priority, "gateway_mode_priority")
                            ).forEach { (mode, labelRes, tag) ->
                                val selected = state.mode == mode
                                val bgColor by animateColorAsState(
                                    targetValue = if (selected) AccentBlue else Color.Transparent,
                                    animationSpec = tween(220),
                                    label = "mode_pill_bg_${mode.key}"
                                )
                                val textColor by animateColorAsState(
                                    targetValue = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                    animationSpec = tween(220),
                                    label = "mode_pill_text_${mode.key}"
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(bgColor)
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            app.relayGatewayManager.setMode(mode)
                                            if (mode != GatewayRoutingMode.OFF) {
                                                InstaLoggerForegroundService.resetAllBackoffs(fullReset = true)
                                            }
                                        }
                                        .padding(vertical = 12.dp)
                                        .testTag(tag),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = stringResource(labelRes),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = textColor,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        AnimatedContent(
                            targetState = state.mode,
                            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                            label = "gateway_mode_caption"
                        ) { mode ->
                            val descRes = when (mode) {
                                GatewayRoutingMode.OFF -> R.string.gateway_mode_desc_off
                                GatewayRoutingMode.FALLBACK -> R.string.gateway_mode_desc_fallback
                                GatewayRoutingMode.PRIORITY -> R.string.gateway_mode_desc_priority
                            }
                            Text(
                                text = stringResource(descRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // 4. Granular API Scope Card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.gateway_scope_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.gateway_scope_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        GatewayFeatureToggleRow(
                            title = stringResource(R.string.gateway_feat_profiles_only_title),
                            subtitle = stringResource(R.string.gateway_feat_profiles_only_desc),
                            checked = state.features.profiles,
                            onCheckedChange = { enabled ->
                                app.relayGatewayManager.updateFeatures { it.copy(profiles = enabled) }
                            }
                        )
                        GatewayFeatureToggleRow(
                            title = stringResource(R.string.gateway_feat_stories_only_title),
                            subtitle = stringResource(R.string.gateway_feat_stories_only_desc),
                            checked = state.features.stories,
                            onCheckedChange = { enabled ->
                                app.relayGatewayManager.updateFeatures { it.copy(stories = enabled) }
                            }
                        )
                        GatewayFeatureToggleRow(
                            title = stringResource(R.string.gateway_feat_highlights_only_title),
                            subtitle = stringResource(R.string.gateway_feat_highlights_only_desc),
                            checked = state.features.highlights,
                            onCheckedChange = { enabled ->
                                app.relayGatewayManager.updateFeatures { it.copy(highlights = enabled) }
                            }
                        )
                        GatewayFeatureToggleRow(
                            title = stringResource(R.string.gateway_feat_posts_only_title),
                            subtitle = stringResource(R.string.gateway_feat_posts_only_desc),
                            checked = state.features.posts,
                            onCheckedChange = { enabled ->
                                app.relayGatewayManager.updateFeatures { it.copy(posts = enabled) }
                            }
                        )
                        GatewayFeatureToggleRow(
                            title = stringResource(R.string.gateway_feat_comments_title),
                            subtitle = stringResource(R.string.gateway_feat_comments_desc),
                            checked = state.features.comments,
                            onCheckedChange = { enabled ->
                                app.relayGatewayManager.updateFeatures { it.copy(comments = enabled) }
                            }
                        )
                        GatewayFeatureToggleRow(
                            title = stringResource(R.string.gateway_feat_audience_title),
                            subtitle = stringResource(R.string.gateway_feat_audience_desc),
                            checked = state.features.audience,
                            onCheckedChange = { enabled ->
                                app.relayGatewayManager.updateFeatures { it.copy(audience = enabled) }
                            }
                        )
                    }
                }

                // 5. Collapsed-by-default Advanced Controls Drawer (Global Daily Cap, Optional Custom Endpoint, Reset All)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    advancedExpanded = !advancedExpanded
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                                .testTag("gateway_advanced_toggle"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Tune,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(19.dp)
                                )
                                Column {
                                    Text(
                                        text = stringResource(R.string.gateway_advanced_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = stringResource(R.string.gateway_advanced_subtitle),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Icon(
                                imageVector = if (advancedExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        AnimatedVisibility(
                            visible = advancedExpanded,
                            enter = fadeIn(tween(200)) + expandVertically(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)),
                            exit = fadeOut(tween(140)) + shrinkVertically()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                                Text(
                                    text = stringResource(R.string.gateway_daily_cap_title),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = stringResource(R.string.gateway_daily_cap_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    DAILY_LIMIT_PRESETS.forEach { cap ->
                                        val label = if (cap == 0) {
                                            stringResource(R.string.gateway_daily_cap_unlimited)
                                        } else {
                                            "${formatCompactLimit(cap)}/d"
                                        }
                                        FilterChip(
                                            selected = state.dailyLimit == cap,
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                app.relayGatewayManager.setDailyLimit(cap)
                                            },
                                            label = { Text(label, fontSize = 12.sp) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = AccentBlue.copy(alpha = 0.16f),
                                                selectedLabelColor = AccentBlue
                                            )
                                        )
                                    }
                                }

                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                                // Clean Custom Endpoint (Empty by default — NO legacy scraperapi.to link)
                                Text(
                                    text = stringResource(R.string.gateway_endpoint_title),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = stringResource(R.string.gateway_endpoint_custom_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedTextField(
                                    value = endpointDraft,
                                    onValueChange = {
                                        endpointDraft = it
                                        endpointError = null
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("gateway_endpoint_input"),
                                    singleLine = true,
                                    isError = endpointError != null,
                                    supportingText = endpointError?.let { err -> { Text(err) } },
                                    placeholder = {
                                        Text(
                                            text = stringResource(R.string.gateway_endpoint_placeholder),
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.sp
                                        )
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            val result = app.relayGatewayManager.setBaseUrl(endpointDraft)
                                            result.fold(
                                                onSuccess = {
                                                    endpointError = null
                                                    scope.launch {
                                                        val msgRes = if (endpointDraft.isBlank()) {
                                                            R.string.gateway_toast_url_cleared
                                                        } else {
                                                            R.string.gateway_toast_url_saved
                                                        }
                                                        snackbarHostState.showSnackbar(context.getString(msgRes))
                                                    }
                                                },
                                                onFailure = { err -> endpointError = err.message }
                                            )
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                    ) {
                                        Text(stringResource(R.string.gateway_endpoint_apply))
                                    }
                                    if (endpointDraft.isNotBlank() || state.baseUrl.isNotBlank()) {
                                        TextButton(
                                            onClick = {
                                                app.relayGatewayManager.setBaseUrl("")
                                                endpointDraft = ""
                                                endpointError = null
                                                scope.launch {
                                                    snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_url_cleared))
                                                }
                                            },
                                            modifier = Modifier
                                                .height(48.dp)
                                                .testTag("gateway_endpoint_clear_btn")
                                        ) {
                                            Text(stringResource(R.string.gateway_endpoint_clear))
                                        }
                                    }
                                }

                                OutlinedButton(
                                    onClick = {
                                        app.relayGatewayManager.resetMonthlyUsage()
                                        InstaLoggerForegroundService.resetAllBackoffs(fullReset = true)
                                        scope.launch {
                                            snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_usage_reset))
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.gateway_reset_usage_btn))
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showGetApiKeySheet) {
        GetApiKeyBottomSheet(
            onDismiss = { showGetApiKeySheet = false },
            onLinkCopied = { providerName ->
                scope.launch {
                    snackbarHostState.showSnackbar("$providerName — ${context.getString(R.string.gateway_provider_link_copied)}")
                }
            }
        )
    }

    if (showAddKeySheet) {
        AddGatewayKeyBottomSheet(
            onDismiss = { showAddKeySheet = false },
            onAddKey = { rawKey, keyLabel, provider, customBaseUrl, parsedLimit, parsedDaily, automation ->
                val resolvedPlan = resolvePlanForLimit(parsedLimit, provider)
                val res = app.relayGatewayManager.addApiKey(
                    rawKey = rawKey,
                    label = keyLabel,
                    plan = resolvedPlan,
                    provider = provider,
                    baseUrl = customBaseUrl,
                    monthlyLimitOverride = parsedLimit,
                    dailyLimit = parsedDaily,
                    enabledCapabilities = automation.enabledCapabilities,
                    resetPeriod = automation.resetPeriod,
                    resetIntervalDays = automation.resetIntervalDays,
                    resetDayOfMonth = automation.resetDayOfMonth,
                    autoReactivateOnReset = automation.autoReactivateOnReset,
                    autoArchiveOnExhausted = automation.autoArchiveOnExhausted,
                    autoUnarchiveOnReset = automation.autoUnarchiveOnReset,
                    autoUnarchiveAtMs = automation.autoUnarchiveAtMs,
                    autoUnarchiveWhenPoolExhausted = automation.autoUnarchiveWhenPoolExhausted,
                    startArchived = automation.startArchived
                )
                res.fold(
                    onSuccess = {
                        if (!automation.startArchived) {
                            InstaLoggerForegroundService.resetAllBackoffs(fullReset = true)
                        } else {
                            showArchiveTab = true
                        }
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        scope.launch {
                            snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_key_added))
                        }
                        null
                    },
                    onFailure = { err -> err.message ?: "Invalid configuration" }
                )
            }
        )
    }

    editingSlot?.let { targetSlot ->
        EditGatewayKeyBottomSheet(
            slot = targetSlot,
            isSyncingBalance = syncingKeyId == targetSlot.id,
            syncFeedbackText = lastSyncFeedbackByKey[targetSlot.id],
            onDismiss = { editingKeyId = null },
            onSyncBalance = { syncSingleKeyBalance(targetSlot) },
            onResetUsage = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                app.relayGatewayManager.resetKeyUsage(targetSlot.id)
                InstaLoggerForegroundService.resetAllBackoffs(fullReset = true)
                scope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_key_reset))
                }
            },
            onToggleArchive = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                if (targetSlot.isArchived) {
                    app.relayGatewayManager.unarchiveKey(targetSlot.id)
                    InstaLoggerForegroundService.resetAllBackoffs(fullReset = true)
                    scope.launch {
                        snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_key_unarchived))
                    }
                } else {
                    app.relayGatewayManager.archiveKey(targetSlot.id)
                    scope.launch {
                        snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_key_archived))
                    }
                }
            },
            onDelete = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                editingKeyId = null
                app.relayGatewayManager.removeApiKey(targetSlot.id)
                scope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_key_removed))
                }
            },
            onSave = { nextLabel, nextProvider, nextBaseUrl, nextMonthly, nextDaily, nextPriority, automation ->
                val resolvedPlan = resolvePlanForLimit(nextMonthly, nextProvider)
                val res = app.relayGatewayManager.updateKeyMeta(
                    keyId = targetSlot.id,
                    label = nextLabel,
                    plan = resolvedPlan,
                    monthlyLimitOverride = nextMonthly,
                    priority = nextPriority,
                    dailyLimit = nextDaily,
                    provider = nextProvider,
                    baseUrl = nextBaseUrl,
                    clearBaseUrl = nextProvider != GatewayProviderId.CUSTOM,
                    enabledCapabilities = automation.enabledCapabilities,
                    updateEnabledCapabilities = true,
                    resetPeriod = automation.resetPeriod,
                    resetIntervalDays = automation.resetIntervalDays,
                    resetDayOfMonth = automation.resetDayOfMonth,
                    autoReactivateOnReset = automation.autoReactivateOnReset,
                    autoArchiveOnExhausted = automation.autoArchiveOnExhausted,
                    autoUnarchiveOnReset = automation.autoUnarchiveOnReset,
                    autoUnarchiveAtMs = automation.autoUnarchiveAtMs,
                    autoUnarchiveWhenPoolExhausted = automation.autoUnarchiveWhenPoolExhausted
                )
                res.fold(
                    onSuccess = {
                        InstaLoggerForegroundService.resetAllBackoffs(fullReset = true)
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        scope.launch {
                            snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_key_updated))
                        }
                        null
                    },
                    onFailure = { err -> err.message ?: "Invalid configuration" }
                )
            }
        )
    }
}

@Composable
private fun GatewayKeySlotRow(
    slot: GatewayKeySlot,
    isTesting: Boolean,
    isSyncing: Boolean,
    syncFeedback: String?,
    onSyncBalance: () -> Unit,
    onTest: () -> Unit,
    onTogglePause: () -> Unit,
    onToggleArchive: () -> Unit,
    onEdit: () -> Unit
) {
    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }
    val inCooldown = slot.isInCooldown()

    // Calm visual hierarchy: ONLY invalid key uses subtle red; quota/daily limit uses soft amber; archived uses calm violet
    val (statusLabelRes, statusColor) = when {
        slot.status == GatewayKeyStatus.INVALID_KEY -> R.string.gateway_key_status_invalid to StatusRed
        slot.status == GatewayKeyStatus.ARCHIVED -> R.string.gateway_key_status_archived to AccentViolet
        slot.isQuotaReached -> R.string.gateway_key_status_exhausted_calm to StatusAmber
        slot.isDailyLimitReached -> R.string.gateway_key_status_daily_limit to StatusAmber
        slot.status == GatewayKeyStatus.PAUSED -> R.string.gateway_key_status_paused to MaterialTheme.colorScheme.onSurfaceVariant
        inCooldown -> R.string.gateway_key_status_cooldown to StatusAmber
        else -> R.string.gateway_key_status_active to StatusGreen
    }

    val spinTransition = rememberInfiniteTransition(label = "sync_spin_${slot.id}")
    val spinAngle by spinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sync_angle_${slot.id}"
    )

    val cardBorderColor = if (slot.status == GatewayKeyStatus.INVALID_KEY) {
        StatusRed.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.85.dp, cardBorderColor),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = tween(220))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Row 1: Provider + Label + Masked Key + Calm Status Pill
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
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Surface(
                        shape = RoundedCornerShape(7.dp),
                        color = AccentBlue.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = slot.provider.displayName,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AccentBlue,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp),
                            maxLines = 1
                        )
                    }
                    Text(
                        text = slot.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Text(
                        text = slot.maskedKey,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }

                Spacer(Modifier.width(8.dp))

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = statusColor.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = stringResource(statusLabelRes),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.5.dp),
                        maxLines = 1
                    )
                }
            }

            // Row 2: Monthly Usage & Remaining Balance
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val usedFormatted = formatCreditsValue(slot.monthlyUsed, slot.creditsUnit, numFmt)
                    val limitFormatted = formatCreditsValue(slot.monthlyLimit, slot.creditsUnit, numFmt)
                    val remainingFormatted = formatCreditsValue(slot.remainingCredits, slot.creditsUnit, numFmt)
                    val prioBadge = if (slot.priority > 0) " · P${slot.priority}" else ""
                    val remLabel = stringResource(R.string.gateway_remote_remaining_short, remainingFormatted)

                    Text(
                        text = "$usedFormatted / $limitFormatted · $remLabel$prioBadge",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (slot.lastLatencyMs > 0L) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "${slot.lastLatencyMs} ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                LinearProgressIndicator(
                    progress = { slot.usageFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = when {
                        slot.isQuotaReached || slot.usageFraction >= 0.85f -> StatusAmber
                        else -> AccentBlue
                    },
                    trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                )
            }

            // Row 3 (Optional): Per-Key Daily Limit Progress Bar
            if (slot.dailyLimit > 0) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(
                                R.string.gateway_key_daily_progress,
                                numFmt.format(slot.todayUsed),
                                numFmt.format(slot.dailyLimit)
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (slot.isDailyLimitReached) StatusAmber else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    LinearProgressIndicator(
                        progress = { slot.dailyUsageFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = if (slot.isDailyLimitReached || slot.dailyUsageFraction >= 0.85f) StatusAmber else StatusGreen,
                        trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                    )
                }
            }

            // Compact Metadata Strip: Renewal Period, Auto-Unarchive / Hot-Swap & Active Scopes
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Renewal badge
                val nowMs = System.currentTimeMillis()
                val renewalText = when {
                    slot.resetPeriod == GatewayResetPeriod.MANUAL -> stringResource(R.string.gateway_reset_period_manual)
                    slot.nextResetAtMs > nowMs -> "↻ ${formatRelativeTargetTime(slot.nextResetAtMs, nowMs)}"
                    else -> "↻ ${stringResource(resetPeriodLabelRes(slot.resetPeriod))}"
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.75f)
                ) {
                    Text(
                        text = renewalText,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        maxLines = 1
                    )
                }

                // Standby Hot-Swap badge
                if (slot.autoUnarchiveWhenPoolExhausted) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = AccentViolet.copy(alpha = 0.13f)
                    ) {
                        Text(
                            text = stringResource(R.string.gateway_badge_standby_hotswap),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AccentViolet,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            maxLines = 1
                        )
                    }
                }

                // Scheduled Unarchive Countdown badge
                if (slot.isArchived && slot.autoUnarchiveAtMs > nowMs) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = AccentViolet.copy(alpha = 0.13f)
                    ) {
                        Text(
                            text = "⏱ ${formatRelativeTargetTime(slot.autoUnarchiveAtMs, nowMs)}",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AccentViolet,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            maxLines = 1
                        )
                    }
                }

                // Per-Key Custom Scope Badges
                if (slot.hasCustomScopeRestriction) {
                    val caps = slot.effectiveCapabilities.toList()
                    if (caps.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = StatusAmber.copy(alpha = 0.13f)
                        ) {
                            Text(
                                text = stringResource(R.string.gateway_badge_no_scopes),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = StatusAmber,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                maxLines = 1
                            )
                        }
                    } else {
                        caps.forEach { capKey ->
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = AccentBlue.copy(alpha = 0.11f)
                            ) {
                                Text(
                                    text = stringResource(capabilityLabelRes(capKey)),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = AccentBlue,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // Live Balance Sync Feedback Pill (shown after user taps Refresh Balance)
            AnimatedVisibility(visible = !syncFeedback.isNullOrBlank()) {
                Text(
                    text = syncFeedback.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = StatusGreen,
                    fontWeight = FontWeight.Medium
                )
            }

            // Only show error line for genuine auth failures or active cooldown (NOT redundant quota spam)
            if (!slot.lastError.isNullOrBlank() && (slot.status == GatewayKeyStatus.INVALID_KEY || inCooldown)) {
                Text(
                    text = slot.lastError,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (slot.status == GatewayKeyStatus.INVALID_KEY) StatusRed else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Clean, Spacious Icon-Only Action Bar (48dp touch targets, zero text clutter!)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.85f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 1. Refresh Live Balance (0 credits when supported; calm info hint if local-only)
                    IconButton(
                        onClick = onSyncBalance,
                        enabled = !isSyncing,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("gateway_key_sync_${slot.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Sync,
                            contentDescription = stringResource(R.string.gateway_key_cd_sync),
                            tint = if (slot.provider.supportsZeroCreditSync) {
                                AccentBlue
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                            },
                            modifier = Modifier
                                .size(20.dp)
                                .rotate(if (isSyncing) spinAngle else 0f)
                        )
                    }

                    // 2. Quick Test
                    IconButton(
                        onClick = onTest,
                        enabled = !isTesting,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("gateway_key_test_${slot.id}")
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Default.Bolt,
                                contentDescription = stringResource(R.string.gateway_key_cd_test),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    // 3. Pause / Resume (or Activate if Archived)
                    val isPausedOrArchived = slot.status == GatewayKeyStatus.PAUSED || slot.isArchived
                    IconButton(
                        onClick = onTogglePause,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("gateway_key_pause_${slot.id}")
                    ) {
                        Icon(
                            imageVector = if (isPausedOrArchived) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = stringResource(
                                if (isPausedOrArchived) R.string.gateway_key_cd_resume else R.string.gateway_key_cd_pause
                            ),
                            tint = if (isPausedOrArchived) StatusGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(21.dp)
                        )
                    }

                    // 4. Archive / Restore from Waiting Queue
                    IconButton(
                        onClick = onToggleArchive,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("gateway_key_archive_${slot.id}")
                    ) {
                        Icon(
                            imageVector = if (slot.isArchived) Icons.Default.Unarchive else Icons.Default.Archive,
                            contentDescription = stringResource(
                                if (slot.isArchived) R.string.gateway_key_action_unarchive else R.string.gateway_key_action_archive
                            ),
                            tint = if (slot.isArchived) AccentViolet else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    // 5. Individual Key Settings (Scopes, Renewal, Archive Automation, Limits, Priority, Reset, Delete)
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("gateway_key_edit_${slot.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = stringResource(R.string.gateway_key_cd_edit),
                            tint = AccentBlue,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

private data class GatewayStatusVisual(
    val labelRes: Int,
    val color: Color,
    val active: Boolean
)

private fun resolveGatewayStatusVisual(state: RelayGatewayState): GatewayStatusVisual {
    return when {
        state.mode == GatewayRoutingMode.OFF -> GatewayStatusVisual(R.string.gateway_status_off, Color(0xFF7B808A), false)
        !state.hasKey -> GatewayStatusVisual(R.string.gateway_status_not_configured, Color(0xFF7B808A), false)
        // Reserve red strictly for invalid API keys
        state.activeKeyCount == 0 && state.invalidKeyCount > 0 ->
            GatewayStatusVisual(R.string.gateway_status_auth_error, StatusRed, false)
        // Quota exhausted or daily cap reached -> single calm amber state (no red spam!)
        state.activeKeyCount == 0 && state.exhaustedKeyCount > 0 ->
            GatewayStatusVisual(R.string.gateway_status_quota_full, StatusAmber, false)
        state.activeKeyCount == 0 && state.dailyLimitedKeyCount > 0 ->
            GatewayStatusVisual(R.string.gateway_status_daily_cap, StatusAmber, false)
        state.isDailyQuotaExceeded -> GatewayStatusVisual(R.string.gateway_status_daily_cap, StatusAmber, false)
        state.lastStatus == "rate_limited" -> GatewayStatusVisual(R.string.gateway_status_rate_limited, StatusAmber, true)
        state.lastStatus == "error" || state.lastStatus == "network_error" ->
            GatewayStatusVisual(R.string.gateway_status_error, StatusAmber, true)
        else -> GatewayStatusVisual(R.string.gateway_status_active, StatusGreen, true)
    }
}

@Composable
private fun GatewayHeroCard(
    state: RelayGatewayState,
    statusLabel: String,
    statusColor: Color,
    quotaProgress: Float
) {
    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }
    val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    // Calm amber for high/full usage — never alarming red
    val ringColor = when {
        quotaProgress >= 0.85f -> StatusAmber
        else -> statusColor
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                modifier = Modifier.size(68.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val stroke = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(
                        color = trackColor,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = stroke
                    )
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = (quotaProgress * 360f).coerceAtLeast(if (state.isOperational) 10f else 0f),
                        useCenter = false,
                        style = stroke
                    )
                }
                Icon(
                    imageVector = if (state.isOperational) Icons.Default.CloudDone else Icons.Default.CloudOff,
                    contentDescription = null,
                    tint = statusColor,
                    modifier = Modifier.size(26.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AnimatedContent(
                        targetState = statusLabel,
                        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
                        label = "gateway_status_pill"
                    ) { label ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = statusColor.copy(alpha = 0.13f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(statusColor)
                                )
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = statusColor
                                )
                            }
                        }
                    }

                    if (state.lastLatencyMs > 0L) {
                        Text(
                            text = stringResource(R.string.gateway_latency_format, state.lastLatencyMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Text(
                    text = stringResource(
                        R.string.gateway_quota_used_format,
                        numFmt.format(state.monthlyUsed),
                        numFmt.format(state.monthlyLimit)
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                val todayStr = if (state.dailyLimit > 0) {
                    stringResource(R.string.gateway_today_used_capped_format, state.todayUsed, state.dailyLimit)
                } else {
                    stringResource(R.string.gateway_today_used_format, state.todayUsed)
                }
                Text(
                    text = todayStr,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = if (state.isDailyQuotaExceeded) StatusAmber else AccentBlue
                )

                if (state.endpointUsage.isNotEmpty()) {
                    val breakdown = remember(state.endpointUsage) {
                        state.endpointUsage.entries
                            .sortedByDescending { it.value }
                            .take(5)
                            .joinToString(" · ") { "${it.key}: ${it.value}" }
                    }
                    Text(
                        text = breakdown,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun GatewayFeatureToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = appSwitchColors()
        )
    }
}

@Composable
private fun GatewayCapabilityCoverageStrip(state: RelayGatewayState) {
    val coverage = remember(state.keys) { state.capabilityCoverage() }
    val caps = listOf(
        "profiles" to R.string.gateway_cap_profiles,
        "posts" to R.string.gateway_cap_posts,
        "reels" to R.string.gateway_cap_reels,
        "stories" to R.string.gateway_cap_stories,
        "highlights" to R.string.gateway_cap_highlights,
        "comments" to R.string.gateway_cap_comments,
        "tagged_posts" to R.string.gateway_cap_tagged,
        "audience" to R.string.gateway_cap_audience
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.gateway_coverage_title),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            caps.forEach { (capKey, labelRes) ->
                val providers = coverage[capKey].orEmpty()
                val covered = providers.isNotEmpty()
                val tint = if (covered) StatusGreen else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (covered) StatusGreen.copy(alpha = 0.11f) else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                    border = BorderStroke(
                        0.6.dp,
                        if (covered) StatusGreen.copy(alpha = 0.28f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(tint)
                        )
                        Text(
                            text = if (covered) "${stringResource(labelRes)} (${providers.size})" else stringResource(labelRes),
                            fontSize = 11.sp,
                            fontWeight = if (covered) FontWeight.SemiBold else FontWeight.Normal,
                            color = tint,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
