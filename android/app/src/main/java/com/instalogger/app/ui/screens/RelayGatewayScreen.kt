package com.instalogger.app.ui.screens

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.engine.gateway.GatewayKeySlot
import com.instalogger.app.engine.gateway.GatewayKeyStatus
import com.instalogger.app.engine.gateway.GatewayProviderId
import com.instalogger.app.engine.gateway.GatewayQuotaPlan
import com.instalogger.app.engine.gateway.GatewayRoutingMode
import com.instalogger.app.engine.gateway.GatewayTestReport
import com.instalogger.app.engine.gateway.RelayGatewayManager
import com.instalogger.app.engine.gateway.RelayGatewayState
import com.instalogger.app.service.InstaLoggerForegroundService
import com.instalogger.app.ui.theme.AccentBlue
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

    val state by app.relayGatewayManager.state.collectAsStateWithLifecycle()

    var showAddKeyForm by remember(state.keys.isEmpty()) { mutableStateOf(state.keys.isEmpty()) }
    var keyDraft by remember { mutableStateOf("") }
    var labelDraft by remember { mutableStateOf("") }
    var selectedProvider by remember { mutableStateOf(GatewayProviderId.APISH) }
    var customBaseUrlDraft by remember { mutableStateOf("") }
    var monthlyLimitDraft by remember { mutableStateOf(GatewayProviderId.APISH.defaultFreeLimit.toString()) }
    var limitEditedManually by remember { mutableStateOf(false) }
    var showKeyText by remember { mutableStateOf(false) }
    var addKeyError by remember { mutableStateOf<String?>(null) }
    var editingSlot by remember { mutableStateOf<GatewayKeySlot?>(null) }

    var testingKeyId by remember { mutableStateOf<String?>(null) }
    var isSyncingQuotas by remember { mutableStateOf(false) }
    var testReport by remember { mutableStateOf<GatewayTestReport?>(null) }
    var advancedExpanded by remember { mutableStateOf(false) }
    var endpointDraft by remember(state.baseUrl) { mutableStateOf(state.baseUrl) }
    var endpointError by remember { mutableStateOf<String?>(null) }

    val statusInfo = remember(state) { resolveGatewayStatusVisual(state) }
    val animatedAccent by animateColorAsState(
        targetValue = statusInfo.color,
        animationSpec = tween(durationMillis = 280),
        label = "gateway_accent_color"
    )
    val animatedQuota by animateFloatAsState(
        targetValue = state.usageFraction,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow),
        label = "gateway_quota_progress"
    )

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
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 1. Calm Hero Status & Aggregate Quota Ring Card
                GatewayHeroCard(
                    state = state,
                    statusLabel = stringResource(statusInfo.labelRes),
                    statusColor = animatedAccent,
                    quotaProgress = animatedQuota
                )

                // 2. Multi-Key Pool Card (Supports 3–4+ keys with auto-deactivation & rotation)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                                    modifier = Modifier.size(18.dp)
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
                                TextButton(
                                    onClick = {
                                        if (!isSyncingQuotas) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            isSyncingQuotas = true
                                            scope.launch {
                                                val items = withContext(Dispatchers.IO) {
                                                    app.relayGatewayClient.syncQuotas()
                                                }
                                                isSyncingQuotas = false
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
                                    enabled = !isSyncingQuotas,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("gateway_sync_quotas_button")
                                ) {
                                    if (isSyncingQuotas) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(15.dp))
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(R.string.gateway_sync_quotas_btn),
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }

                            if (state.keys.size < RelayGatewayManager.MAX_KEYS) {
                                TextButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        showAddKeyForm = !showAddKeyForm
                                        addKeyError = null
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("gateway_toggle_add_key")
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(R.string.gateway_pool_add_btn),
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        Text(
                            text = stringResource(R.string.gateway_pool_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (state.keys.isNotEmpty()) {
                            GatewayCapabilityCoverageStrip(state = state)
                        }

                        // Existing Key Slots
                        if (state.keys.isEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = stringResource(R.string.gateway_pool_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                state.keys.forEach { slot ->
                                    GatewayKeySlotRow(
                                        slot = slot,
                                        isTesting = testingKeyId == slot.id,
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
                                            val willPause = slot.status != GatewayKeyStatus.PAUSED
                                            app.relayGatewayManager.toggleKeyPaused(slot.id, willPause)
                                            if (!willPause) {
                                                InstaLoggerForegroundService.resetAllBackoffs(fullReset = true)
                                            }
                                        },
                                        onResetUsage = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            app.relayGatewayManager.resetKeyUsage(slot.id)
                                            InstaLoggerForegroundService.resetAllBackoffs(fullReset = true)
                                            scope.launch {
                                                snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_key_reset))
                                            }
                                        },
                                        onEdit = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            editingSlot = slot
                                        },
                                        onDelete = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            app.relayGatewayManager.removeApiKey(slot.id)
                                            scope.launch {
                                                snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_key_removed))
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        // Expandable Add Key Form
                        AnimatedVisibility(
                            visible = showAddKeyForm,
                            enter = fadeIn(tween(180)) + expandVertically(spring(stiffness = Spring.StiffnessMediumLow)),
                            exit = fadeOut(tween(120)) + shrinkVertically()
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(0.9.dp, AccentBlue.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.gateway_provider_label),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        GatewayProviderId.entries.forEach { provider ->
                                            val sel = selectedProvider == provider
                                            FilterChip(
                                                selected = sel,
                                                onClick = {
                                                    selectedProvider = provider
                                                    if (!limitEditedManually) {
                                                        monthlyLimitDraft = provider.defaultFreeLimit.toString()
                                                    }
                                                    addKeyError = null
                                                },
                                                label = { Text(provider.displayName, fontSize = 11.5.sp) },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = AccentBlue.copy(alpha = 0.16f),
                                                    selectedLabelColor = AccentBlue
                                                ),
                                                modifier = Modifier.testTag("gateway_provider_${provider.key}")
                                            )
                                        }
                                    }

                                    OutlinedTextField(
                                        value = labelDraft,
                                        onValueChange = { labelDraft = it.take(32) },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        placeholder = { Text(stringResource(R.string.gateway_pool_label_hint)) }
                                    )

                                    OutlinedTextField(
                                        value = keyDraft,
                                        onValueChange = { nextKey ->
                                            keyDraft = nextKey
                                            addKeyError = null
                                            GatewayProviderId.detectFromApiKey(nextKey)?.let { detected ->
                                                selectedProvider = detected
                                                if (!limitEditedManually) {
                                                    monthlyLimitDraft = detected.defaultFreeLimit.toString()
                                                }
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("gateway_api_key_input"),
                                        singleLine = true,
                                        isError = addKeyError != null,
                                        supportingText = addKeyError?.let { err -> { Text(err) } },
                                        shape = RoundedCornerShape(12.dp),
                                        placeholder = {
                                            Text(
                                                text = stringResource(R.string.gateway_key_placeholder),
                                                fontFamily = FontFamily.Monospace
                                            )
                                        },
                                        visualTransformation = if (showKeyText) VisualTransformation.None else PasswordVisualTransformation(),
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Password,
                                            autoCorrectEnabled = false
                                        ),
                                        trailingIcon = {
                                            IconButton(
                                                onClick = { showKeyText = !showKeyText },
                                                modifier = Modifier.testTag("gateway_toggle_key_visibility")
                                            ) {
                                                Icon(
                                                    imageVector = if (showKeyText) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                    contentDescription = stringResource(R.string.gateway_cd_toggle_key)
                                                )
                                            }
                                        }
                                    )

                                    if (selectedProvider == GatewayProviderId.CUSTOM) {
                                        OutlinedTextField(
                                            value = customBaseUrlDraft,
                                            onValueChange = {
                                                customBaseUrlDraft = it
                                                addKeyError = null
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("gateway_custom_base_url_input"),
                                            singleLine = true,
                                            shape = RoundedCornerShape(12.dp),
                                            placeholder = {
                                                Text(
                                                    text = stringResource(R.string.gateway_custom_base_url_hint),
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 12.sp
                                                )
                                            }
                                        )
                                    }

                                    Text(
                                        text = stringResource(R.string.gateway_monthly_limit_label),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )

                                    val currentLimitNum = monthlyLimitDraft.trim().toIntOrNull()
                                    val limitPresets = remember(selectedProvider) {
                                        linkedSetOf(
                                            selectedProvider.defaultFreeLimit,
                                            1_000,
                                            2_500,
                                            5_000,
                                            10_000,
                                            25_000,
                                            50_000,
                                            100_000,
                                            250_000,
                                            500_000,
                                            1_000_000
                                        ).toList().sorted()
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        limitPresets.forEach { preset ->
                                            val sel = currentLimitNum == preset
                                            FilterChip(
                                                selected = sel,
                                                onClick = {
                                                    monthlyLimitDraft = preset.toString()
                                                    limitEditedManually = preset != selectedProvider.defaultFreeLimit
                                                    addKeyError = null
                                                },
                                                label = { Text(formatCompactLimit(preset), fontSize = 11.5.sp) },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = AccentBlue.copy(alpha = 0.16f),
                                                    selectedLabelColor = AccentBlue
                                                ),
                                                modifier = Modifier.testTag("gateway_limit_preset_$preset")
                                            )
                                        }
                                    }

                                    OutlinedTextField(
                                        value = monthlyLimitDraft,
                                        onValueChange = { raw ->
                                            val digits = raw.filter { it.isDigit() }.take(8)
                                            monthlyLimitDraft = digits
                                            limitEditedManually = true
                                            addKeyError = null
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("gateway_monthly_limit_input"),
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        placeholder = { Text(stringResource(R.string.gateway_monthly_limit_hint)) }
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                val pasted = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                                                if (pasted.isNotEmpty()) {
                                                    keyDraft = pasted
                                                    GatewayProviderId.detectFromApiKey(pasted)?.let { detected ->
                                                        selectedProvider = detected
                                                        if (!limitEditedManually) {
                                                            monthlyLimitDraft = detected.defaultFreeLimit.toString()
                                                        }
                                                    }
                                                    addKeyError = null
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.testTag("gateway_paste_button")
                                        ) {
                                            Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(stringResource(R.string.gateway_btn_paste))
                                        }

                                        Button(
                                            onClick = {
                                                val parsedLimit = monthlyLimitDraft.trim().toIntOrNull()
                                                if (parsedLimit == null || parsedLimit !in 1..10_000_000) {
                                                    addKeyError = context.getString(R.string.gateway_monthly_limit_error)
                                                    return@Button
                                                }
                                                val resolvedPlan = resolvePlanForLimit(parsedLimit, selectedProvider)
                                                val res = app.relayGatewayManager.addApiKey(
                                                    rawKey = keyDraft,
                                                    label = labelDraft,
                                                    plan = resolvedPlan,
                                                    provider = selectedProvider,
                                                    baseUrl = if (selectedProvider == GatewayProviderId.CUSTOM) {
                                                        customBaseUrlDraft.trim().ifBlank { null }
                                                    } else {
                                                        null
                                                    },
                                                    monthlyLimitOverride = parsedLimit
                                                )
                                                res.fold(
                                                    onSuccess = {
                                                        keyDraft = ""
                                                        labelDraft = ""
                                                        customBaseUrlDraft = ""
                                                        limitEditedManually = false
                                                        monthlyLimitDraft = selectedProvider.defaultFreeLimit.toString()
                                                        showKeyText = false
                                                        addKeyError = null
                                                        showAddKeyForm = false
                                                        InstaLoggerForegroundService.resetAllBackoffs(fullReset = true)
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        scope.launch {
                                                            snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_key_added))
                                                        }
                                                    },
                                                    onFailure = { err ->
                                                        addKeyError = err.message
                                                    }
                                                )
                                            },
                                            enabled = keyDraft.trim().isNotEmpty(),
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("gateway_save_key_button")
                                        ) {
                                            Text(stringResource(R.string.gateway_pool_add_confirm), fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }

                        // Test Report Banner
                        AnimatedVisibility(
                            visible = testReport != null,
                            enter = fadeIn(tween(200)) + expandVertically(spring(stiffness = Spring.StiffnessMediumLow)),
                            exit = fadeOut(tween(150)) + shrinkVertically()
                        ) {
                            testReport?.let { report ->
                                val tint = if (report.ok) StatusGreen else StatusRed
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = tint.copy(alpha = 0.11f),
                                    border = BorderStroke(0.7.dp, tint.copy(alpha = 0.35f)),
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
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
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
                                        .padding(vertical = 11.dp)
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
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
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

                // 5. Collapsed-by-default Advanced Controls Drawer (Daily Cap, Endpoint URL, Reset All)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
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
                                    listOf(
                                        0 to stringResource(R.string.gateway_daily_cap_unlimited),
                                        25 to "25/d",
                                        50 to "50/d",
                                        100 to "100/d",
                                        250 to "250/d",
                                        500 to "500/d"
                                    ).forEach { (cap, label) ->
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

                                Text(
                                    text = stringResource(R.string.gateway_endpoint_title),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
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
                                    shape = RoundedCornerShape(12.dp),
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
                                                        snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_url_saved))
                                                    }
                                                },
                                                onFailure = { err -> endpointError = err.message }
                                            )
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(stringResource(R.string.gateway_endpoint_apply))
                                    }
                                    TextButton(
                                        onClick = {
                                            app.relayGatewayManager.setBaseUrl(RelayGatewayManager.DEFAULT_BASE_URL)
                                            endpointDraft = RelayGatewayManager.DEFAULT_BASE_URL
                                            endpointError = null
                                        }
                                    ) {
                                        Text(stringResource(R.string.gateway_endpoint_reset))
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
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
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

    editingSlot?.let { targetSlot ->
        GatewayEditKeyDialog(
            slot = targetSlot,
            onDismiss = { editingSlot = null },
            onSave = { nextLabel, nextLimit, nextPriority ->
                val resolvedPlan = resolvePlanForLimit(nextLimit, targetSlot.provider)
                app.relayGatewayManager.updateKeyMeta(
                    keyId = targetSlot.id,
                    label = nextLabel,
                    plan = resolvedPlan,
                    monthlyLimitOverride = nextLimit,
                    priority = nextPriority
                )
                InstaLoggerForegroundService.resetAllBackoffs(fullReset = true)
                editingSlot = null
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                scope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_key_updated))
                }
            }
        )
    }
}

private fun formatCompactLimit(limit: Int): String = when {
    limit >= 1_000_000 -> {
        val m = limit / 1_000_000.0
        if (limit % 1_000_000 == 0) "${limit / 1_000_000}M" else String.format(Locale.US, "%.1fM", m)
    }
    limit >= 1_000 -> {
        val k = limit / 1_000.0
        if (limit % 1_000 == 0) "${limit / 1_000}K" else String.format(Locale.US, "%.1fK", k)
    }
    else -> limit.toString()
}

private fun resolvePlanForLimit(limit: Int, provider: GatewayProviderId): GatewayQuotaPlan = when (limit) {
    provider.defaultFreeLimit -> GatewayQuotaPlan.FREE
    GatewayQuotaPlan.PRO.monthlyLimit -> GatewayQuotaPlan.PRO
    GatewayQuotaPlan.ULTRA.monthlyLimit -> GatewayQuotaPlan.ULTRA
    GatewayQuotaPlan.MEGA.monthlyLimit -> GatewayQuotaPlan.MEGA
    else -> GatewayQuotaPlan.CUSTOM
}

@Composable
private fun GatewayEditKeyDialog(
    slot: GatewayKeySlot,
    onDismiss: () -> Unit,
    onSave: (label: String, monthlyLimit: Int, priority: Int) -> Unit
) {
    var label by remember(slot.id) { mutableStateOf(slot.label) }
    var limitText by remember(slot.id) { mutableStateOf(slot.monthlyLimit.toString()) }
    var priorityText by remember(slot.id) { mutableStateOf(slot.priority.toString()) }
    var limitError by remember { mutableStateOf(false) }

    val presets = remember(slot.provider) {
        linkedSetOf(
            slot.provider.defaultFreeLimit,
            1_000,
            2_500,
            5_000,
            10_000,
            25_000,
            50_000,
            100_000,
            250_000,
            500_000,
            1_000_000
        ).toList().sorted()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(22.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.gateway_edit_key_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${slot.provider.displayName} · ${slot.maskedKey}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.take(32) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gateway_edit_label_input"),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    label = { Text(stringResource(R.string.gateway_pool_label_hint)) }
                )

                Text(
                    text = stringResource(R.string.gateway_monthly_limit_label),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val parsedNum = limitText.trim().toIntOrNull()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = parsedNum == preset,
                            onClick = {
                                limitText = preset.toString()
                                limitError = false
                            },
                            label = { Text(formatCompactLimit(preset), fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AccentBlue.copy(alpha = 0.16f),
                                selectedLabelColor = AccentBlue
                            )
                        )
                    }
                }
                OutlinedTextField(
                    value = limitText,
                    onValueChange = { raw ->
                        limitText = raw.filter { it.isDigit() }.take(8)
                        limitError = false
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gateway_edit_limit_input"),
                    singleLine = true,
                    isError = limitError,
                    supportingText = if (limitError) {
                        { Text(stringResource(R.string.gateway_monthly_limit_error)) }
                    } else null,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    placeholder = { Text(stringResource(R.string.gateway_monthly_limit_hint)) }
                )

                OutlinedTextField(
                    value = priorityText,
                    onValueChange = { raw ->
                        priorityText = raw.filter { it.isDigit() }.take(3)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gateway_edit_priority_input"),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text(stringResource(R.string.gateway_priority_label)) }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val lim = limitText.trim().toIntOrNull()
                    if (lim == null || lim !in 1..10_000_000) {
                        limitError = true
                        return@Button
                    }
                    val prio = (priorityText.trim().toIntOrNull() ?: 0).coerceIn(0, 100)
                    onSave(label.trim().ifBlank { slot.label }, lim, prio)
                },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                modifier = Modifier.testTag("gateway_edit_save_button")
            ) {
                Text(stringResource(R.string.gateway_action_save), fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.gateway_action_cancel))
            }
        }
    )
}

@Composable
private fun GatewayKeySlotRow(
    slot: GatewayKeySlot,
    isTesting: Boolean,
    onTest: () -> Unit,
    onTogglePause: () -> Unit,
    onResetUsage: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }
    val inCooldown = slot.isInCooldown()
    val (statusLabelRes, statusColor) = when {
        slot.status == GatewayKeyStatus.INVALID_KEY -> R.string.gateway_key_status_invalid to StatusRed
        slot.isQuotaReached -> R.string.gateway_key_status_exhausted to StatusRed
        slot.status == GatewayKeyStatus.PAUSED -> R.string.gateway_key_status_paused to StatusAmber
        inCooldown -> R.string.gateway_key_status_cooldown to StatusAmber
        else -> R.string.gateway_key_status_active to StatusGreen
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            0.85.dp,
            if (statusColor == StatusRed) StatusRed.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = AccentBlue.copy(alpha = 0.13f)
                    ) {
                        Text(
                            text = slot.provider.displayName,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AccentBlue,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            maxLines = 1
                        )
                    }
                    Text(
                        text = slot.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = slot.maskedKey,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = statusColor.copy(alpha = 0.13f)
                ) {
                    Text(
                        text = stringResource(statusLabelRes),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            // Per-key usage progress bar
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val unitText = if (slot.creditsUnit == "usd_cents") {
                        String.format(Locale.US, "$%.2f / $%.2f", slot.monthlyUsed / 100.0, slot.monthlyLimit / 100.0)
                    } else {
                        val compactBadge = formatCompactLimit(slot.monthlyLimit)
                        val prioBadge = if (slot.priority > 0) " · P${slot.priority}" else ""
                        "${numFmt.format(slot.monthlyUsed)} / ${numFmt.format(slot.monthlyLimit)} ($compactBadge$prioBadge)"
                    }
                    val remoteSuffix = slot.remoteRemaining?.let { rem ->
                        val remFmt = if (slot.creditsUnit == "usd_cents") {
                            String.format(Locale.US, "$%.2f", rem / 100.0)
                        } else {
                            numFmt.format(rem)
                        }
                        " · ${stringResource(R.string.gateway_remote_remaining_short, remFmt)}"
                    }.orEmpty()
                    Text(
                        text = unitText + remoteSuffix,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (slot.lastLatencyMs > 0L) {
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
                        slot.isQuotaReached -> StatusRed
                        slot.usageFraction >= 0.8f -> StatusAmber
                        else -> AccentBlue
                    },
                    trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                )
            }

            if (!slot.lastError.isNullOrBlank() && statusColor != StatusGreen) {
                Text(
                    text = slot.lastError,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Accessible Action Row (48dp minimum touch targets)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onTest,
                        enabled = !isTesting,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.height(48.dp)
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(15.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.gateway_key_action_test), fontSize = 12.sp)
                    }

                    OutlinedButton(
                        onClick = onTogglePause,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.height(48.dp)
                    ) {
                        val isPaused = slot.status == GatewayKeyStatus.PAUSED
                        Icon(
                            imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(if (isPaused) R.string.gateway_key_action_resume else R.string.gateway_key_action_pause),
                            fontSize = 12.sp
                        )
                    }

                    OutlinedButton(
                        onClick = onEdit,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("gateway_key_edit_${slot.id}")
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.gateway_key_action_edit), fontSize = 12.sp)
                    }

                    if (slot.monthlyUsed > 0 || slot.isQuotaReached || slot.status == GatewayKeyStatus.INVALID_KEY) {
                        OutlinedButton(
                            onClick = onResetUsage,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.gateway_key_action_reset), fontSize = 12.sp)
                        }
                    }
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = stringResource(R.string.gateway_btn_clear),
                        tint = StatusRed,
                        modifier = Modifier.size(20.dp)
                    )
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
        state.activeKeyCount == 0 && state.exhaustedKeyCount > 0 ->
            GatewayStatusVisual(R.string.gateway_status_quota_full, StatusRed, false)
        state.activeKeyCount == 0 && state.invalidKeyCount > 0 ->
            GatewayStatusVisual(R.string.gateway_status_auth_error, StatusRed, false)
        state.isDailyQuotaExceeded -> GatewayStatusVisual(R.string.gateway_status_quota_full, StatusAmber, false)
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
    val ringColor = when {
        quotaProgress >= 0.92f -> StatusRed
        quotaProgress >= 0.75f -> StatusAmber
        else -> statusColor
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.9.dp, statusColor.copy(alpha = 0.28f))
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
                            color = statusColor.copy(alpha = 0.14f)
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
                    color = if (covered) StatusGreen.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                    border = BorderStroke(
                        0.6.dp,
                        if (covered) StatusGreen.copy(alpha = 0.32f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(tint)
                        )
                        Text(
                            text = if (covered) "${stringResource(labelRes)} (${providers.size})" else stringResource(labelRes),
                            fontSize = 10.5.sp,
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

