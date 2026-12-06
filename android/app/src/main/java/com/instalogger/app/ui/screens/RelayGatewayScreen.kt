package com.instalogger.app.ui.screens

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
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalClipboardManager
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.engine.gateway.GatewayQuotaPlan
import com.instalogger.app.engine.gateway.GatewayRoutingMode
import com.instalogger.app.engine.gateway.GatewayTestReport
import com.instalogger.app.engine.gateway.RelayGatewayManager
import com.instalogger.app.engine.gateway.RelayGatewayState
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.ui.theme.StatusRed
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
    val clipboard = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }

    val state by app.relayGatewayManager.state.collectAsStateWithLifecycle()

    var keyDraft by remember { mutableStateOf("") }
    var showKeyText by remember { mutableStateOf(false) }
    var advancedExpanded by remember { mutableStateOf(false) }
    var endpointDraft by remember(state.baseUrl) { mutableStateOf(state.baseUrl) }
    var endpointError by remember { mutableStateOf<String?>(null) }
    var isTesting by remember { mutableStateOf(false) }
    var testReport by remember { mutableStateOf<GatewayTestReport?>(null) }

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
                // 1. Calm Hero Status & Quota Ring Card
                GatewayHeroCard(
                    state = state,
                    statusLabel = stringResource(statusInfo.labelRes),
                    statusColor = animatedAccent,
                    quotaProgress = animatedQuota
                )

                // 2. Encrypted API Key Vault Card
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
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Key,
                                    contentDescription = null,
                                    tint = AccentBlue,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(R.string.gateway_vault_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = StatusGreen.copy(alpha = 0.12f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = StatusGreen,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.gateway_vault_badge),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = StatusGreen,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }

                        if (state.hasKey) {
                            Text(
                                text = stringResource(R.string.gateway_key_saved_hint, state.maskedKey),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        OutlinedTextField(
                            value = keyDraft,
                            onValueChange = { keyDraft = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("gateway_api_key_input"),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            placeholder = {
                                Text(
                                    text = if (state.hasKey) state.maskedKey else stringResource(R.string.gateway_key_placeholder),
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

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val pasted = clipboard.getText()?.text?.trim().orEmpty()
                                    if (pasted.isNotEmpty()) {
                                        keyDraft = pasted
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.testTag("gateway_paste_button")
                            ) {
                                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.gateway_btn_paste))
                            }

                            Button(
                                onClick = {
                                    val cleaned = keyDraft.trim()
                                    if (cleaned.isNotEmpty()) {
                                        val ok = app.relayGatewayManager.saveApiKey(cleaned)
                                        if (ok) {
                                            keyDraft = ""
                                            showKeyText = false
                                            testReport = null
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            scope.launch {
                                                snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_key_saved))
                                            }
                                        }
                                    }
                                },
                                enabled = keyDraft.trim().isNotEmpty(),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("gateway_save_key_button")
                            ) {
                                Text(stringResource(R.string.gateway_btn_save), fontWeight = FontWeight.SemiBold)
                            }

                            if (state.hasKey) {
                                IconButton(
                                    onClick = {
                                        app.relayGatewayManager.clearApiKey()
                                        keyDraft = ""
                                        testReport = null
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        scope.launch {
                                            snackbarHostState.showSnackbar(context.getString(R.string.gateway_toast_key_cleared))
                                        }
                                    },
                                    modifier = Modifier.testTag("gateway_clear_key_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = stringResource(R.string.gateway_btn_clear),
                                        tint = StatusRed
                                    )
                                }
                            }
                        }

                        // Live Connection Test Action + Animated Result Strip
                        OutlinedButton(
                            onClick = {
                                if (!isTesting) {
                                    isTesting = true
                                    testReport = null
                                    scope.launch {
                                        val report = withContext(Dispatchers.IO) {
                                            app.relayGatewayClient.testConnection()
                                        }
                                        testReport = report
                                        isTesting = false
                                    }
                                }
                            },
                            enabled = state.hasKey && !isTesting,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("gateway_test_button"),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 11.dp)
                        ) {
                            if (isTesting) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.gateway_testing))
                            } else {
                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.gateway_btn_test), fontWeight = FontWeight.Medium)
                            }
                        }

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

                // 3. Routing Mode Card (3 smooth pills)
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

                // 4. Quota & Pacing Plan Card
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
                            text = stringResource(R.string.gateway_plan_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.gateway_plan_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GatewayQuotaPlan.entries.forEach { plan ->
                                val selected = state.plan == plan
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        app.relayGatewayManager.setPlan(plan)
                                    },
                                    label = {
                                        Text(
                                            text = plan.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = AccentBlue.copy(alpha = 0.16f),
                                        selectedLabelColor = AccentBlue
                                    ),
                                    modifier = Modifier.testTag("gateway_plan_${plan.key}")
                                )
                            }
                        }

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
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                0 to stringResource(R.string.gateway_daily_cap_unlimited),
                                25 to "25 / d",
                                50 to "50 / d",
                                100 to "100 / d",
                                250 to "250 / d",
                                500 to "500 / d"
                            ).forEach { (cap, label) ->
                                val selected = state.dailyLimit == cap
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        app.relayGatewayManager.setDailyLimit(cap)
                                    },
                                    label = {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = AccentBlue.copy(alpha = 0.16f),
                                        selectedLabelColor = AccentBlue
                                    )
                                )
                            }
                        }
                    }
                }

                // 4.5. Granular API Scope Card (always visible so users control EXACTLY what may spend API credits)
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

                // 5. Collapsed-by-default Advanced Controls Drawer (keeps main screen calm & uncluttered)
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
                                                onFailure = { err ->
                                                    endpointError = err.message
                                                }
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
}

private data class GatewayStatusVisual(
    val labelRes: Int,
    val color: Color,
    val active: Boolean
)

private fun resolveGatewayStatusVisual(state: RelayGatewayState): GatewayStatusVisual {
    return when {
        !state.hasKey -> GatewayStatusVisual(R.string.gateway_status_not_configured, Color(0xFF7B808A), false)
        state.mode == GatewayRoutingMode.OFF -> GatewayStatusVisual(R.string.gateway_status_off, Color(0xFF7B808A), false)
        state.isQuotaExceeded -> GatewayStatusVisual(R.string.gateway_status_quota_full, StatusAmber, false)
        state.lastStatus == "auth_error" -> GatewayStatusVisual(R.string.gateway_status_auth_error, StatusRed, false)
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

                Text(
                    text = stringResource(R.string.gateway_hero_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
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
            onCheckedChange = onCheckedChange
        )
    }
}
