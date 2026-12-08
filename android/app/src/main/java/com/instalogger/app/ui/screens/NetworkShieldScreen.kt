package com.instalogger.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.instalogger.app.engine.network.NetworkShieldMode
import com.instalogger.app.engine.network.ShieldRuntimeState
import com.instalogger.app.engine.network.TorBridgeMode
import com.instalogger.app.engine.network.TorLifecycleState
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.ui.theme.StatusRed
import com.instalogger.app.ui.theme.appSwitchColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkShieldScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as InstaLoggerApp
    val manager = app.networkShieldManager
    val state by manager.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }

    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    var proxyInput by remember { mutableStateOf("") }
    var bridgeLinesInput by remember(state.config.customBridgeLines) {
        mutableStateOf(state.config.customBridgeLines.joinToString("\n"))
    }
    var externalHostInput by remember(state.config.externalTorHost) {
        mutableStateOf(state.config.externalTorHost)
    }
    var externalPortInput by remember(state.config.externalTorPort) {
        mutableStateOf(state.config.externalTorPort.toString())
    }

    BackHandler(onBack = onBack)

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.shield_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.shield_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("shield_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Live Shield Hero Card
            item(key = "hero") {
                ShieldHeroCard(
                    state = state,
                    onToggleMaskIp = { manager.setMaskExitIp(!state.config.maskExitIp) },
                    onRotateIp = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        scope.launch {
                            val res = manager.rotateIp()
                            val msg = if (res.ok) {
                                context.getString(
                                    R.string.shield_msg_ip_rotated,
                                    res.exitIp ?: "—",
                                    res.latencyMs
                                )
                            } else {
                                res.errorMessage ?: context.getString(R.string.shield_msg_test_failed)
                            }
                            snackbarHostState.showSnackbar(msg)
                        }
                    },
                    onTestRoute = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        scope.launch {
                            val res = manager.testCurrentRoute()
                            val msg = if (res.ok) {
                                context.getString(
                                    R.string.shield_msg_test_ok,
                                    res.exitIp ?: "—",
                                    res.exitCountry ?: "--",
                                    res.latencyMs
                                )
                            } else {
                                res.errorMessage ?: context.getString(R.string.shield_msg_test_failed)
                            }
                            snackbarHostState.showSnackbar(msg)
                        }
                    },
                    onQuickEnableSnowflake = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        manager.setTorBridges(TorBridgeMode.SNOWFLAKE)
                        scope.launch {
                            snackbarHostState.showSnackbar(context.getString(R.string.shield_msg_snowflake_enabled))
                        }
                    }
                )
            }

            // 2. Four Simple Mode Cards
            item(key = "modes") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.shield_section_modes),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ShieldModeCard(
                            title = stringResource(R.string.shield_mode_direct),
                            subtitle = stringResource(R.string.shield_mode_direct_desc),
                            icon = Icons.Default.Public,
                            selected = state.config.mode == NetworkShieldMode.DIRECT,
                            accent = AccentBlue,
                            testTag = "shield_mode_direct",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                manager.setMode(NetworkShieldMode.DIRECT)
                            }
                        )
                        ShieldModeCard(
                            title = stringResource(R.string.shield_mode_tor),
                            subtitle = stringResource(R.string.shield_mode_tor_desc),
                            icon = Icons.Default.Security,
                            selected = state.config.mode == NetworkShieldMode.TOR,
                            accent = StatusGreen,
                            testTag = "shield_mode_tor",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                manager.setMode(NetworkShieldMode.TOR)
                            }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ShieldModeCard(
                            title = stringResource(R.string.shield_mode_proxy),
                            subtitle = stringResource(R.string.shield_mode_proxy_desc),
                            icon = Icons.Default.Lan,
                            selected = state.config.mode == NetworkShieldMode.PROXY,
                            accent = AccentBlue,
                            testTag = "shield_mode_proxy",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                manager.setMode(NetworkShieldMode.PROXY)
                                if (state.proxies.isEmpty()) advancedExpanded = true
                            }
                        )
                        ShieldModeCard(
                            title = stringResource(R.string.shield_mode_smart),
                            subtitle = stringResource(R.string.shield_mode_smart_desc),
                            icon = Icons.Default.Bolt,
                            selected = state.config.mode == NetworkShieldMode.SMART,
                            accent = StatusGreen,
                            testTag = "shield_mode_smart",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                manager.setMode(NetworkShieldMode.SMART)
                            }
                        )
                    }
                }
            }

            // 3. Three Simple Protection Toggles
            item(key = "protections") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.shield_section_protection),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    Surface(
                        shape = ShapeTokens.LargeShape,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            ShieldProtectionToggleRow(
                                icon = Icons.Default.Lock,
                                accent = StatusRed,
                                title = stringResource(R.string.shield_killswitch_title),
                                subtitle = stringResource(R.string.shield_killswitch_desc),
                                checked = state.config.killSwitchEnabled,
                                testTag = "shield_toggle_killswitch",
                                onCheckedChange = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    manager.setKillSwitch(it)
                                }
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                thickness = 0.6.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            )
                            ShieldProtectionToggleRow(
                                icon = Icons.Default.Autorenew,
                                accent = StatusGreen,
                                title = stringResource(R.string.shield_autorotate_title),
                                subtitle = stringResource(R.string.shield_autorotate_desc),
                                checked = state.config.autoRotateOnRateLimit,
                                testTag = "shield_toggle_autorotate",
                                onCheckedChange = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    manager.setAutoRotateOnRateLimit(it)
                                }
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                thickness = 0.6.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            )
                            ShieldProtectionToggleRow(
                                icon = Icons.Default.VpnKey,
                                accent = AccentBlue,
                                title = stringResource(R.string.shield_sticky_title),
                                subtitle = stringResource(R.string.shield_sticky_desc),
                                checked = state.config.stickySessionProtection,
                                testTag = "shield_toggle_sticky",
                                onCheckedChange = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    manager.setStickySessionProtection(it)
                                }
                            )
                        }
                    }
                }
            }

            // 4. Collapsible Advanced Settings Accordion
            item(key = "advanced_accordion") {
                Surface(
                    shape = ShapeTokens.LargeShape,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        width = if (advancedExpanded) 1.dp else 0.8.dp,
                        color = if (advancedExpanded) AccentBlue.copy(alpha = 0.35f)
                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                    )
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
                                .testTag("shield_advanced_toggle"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(AccentBlue.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Tune,
                                    contentDescription = null,
                                    tint = AccentBlue,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.shield_advanced_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = stringResource(R.string.shield_advanced_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (advancedExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = advancedExpanded,
                            enter = expandVertically(spring()) + fadeIn(),
                            exit = shrinkVertically(spring()) + fadeOut()
                        ) {
                            NetworkShieldAdvancedPanel(
                                state = state,
                                manager = manager,
                                snackbarHostState = snackbarHostState,
                                proxyInput = proxyInput,
                                onProxyInputChange = { proxyInput = it },
                                bridgeLinesInput = bridgeLinesInput,
                                onBridgeLinesChange = { bridgeLinesInput = it },
                                externalHostInput = externalHostInput,
                                onExternalHostChange = { externalHostInput = it },
                                externalPortInput = externalPortInput,
                                onExternalPortChange = { externalPortInput = it }
                            )
                        }
                    }
                }
            }

            // 5. Explicit Save & Apply Button
            item(key = "save_settings") {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (proxyInput.isNotBlank()) {
                            val (added, _) = manager.addProxiesFromInput(proxyInput)
                            if (added > 0) proxyInput = ""
                        }
                        val parsedBridges = bridgeLinesInput
                            .lines()
                            .map { it.trim() }
                            .filter { it.isNotBlank() }
                        manager.saveAndApplySettings(
                            customBridgeLines = parsedBridges,
                            externalTorHost = externalHostInput,
                            externalTorPort = externalPortInput.toIntOrNull()
                        )
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                context.getString(R.string.shield_msg_saved)
                            )
                        }
                    },
                    shape = ShapeTokens.MediumShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AccentBlue,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("shield_save_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Save,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.shield_action_save),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun ShieldHeroCard(
    state: ShieldRuntimeState,
    onToggleMaskIp: () -> Unit,
    onRotateIp: () -> Unit,
    onTestRoute: () -> Unit,
    onQuickEnableSnowflake: () -> Unit
) {
    val statusColor = when {
        state.killSwitchBlocking -> StatusRed
        state.config.mode == NetworkShieldMode.DIRECT -> AccentBlue
        state.torStatus.state == TorLifecycleState.BOOTSTRAPPING || state.torStatus.state == TorLifecycleState.STARTING -> StatusAmber
        else -> StatusGreen
    }
    val statusBadgeText = when {
        state.killSwitchBlocking -> stringResource(R.string.shield_status_blocked)
        state.config.mode == NetworkShieldMode.DIRECT -> stringResource(R.string.shield_mode_direct)
        state.config.mode == NetworkShieldMode.TOR -> {
            if (state.torStatus.isReady) stringResource(R.string.shield_status_tor_active)
            else "${stringResource(R.string.shield_status_connecting)} ${state.torStatus.bootstrapPercent}%"
        }
        state.config.mode == NetworkShieldMode.PROXY -> stringResource(R.string.shield_status_proxy_active)
        else -> stringResource(R.string.shield_mode_smart)
    }
    val animatedProgress by animateFloatAsState(
        targetValue = (state.torStatus.bootstrapPercent / 100f).coerceIn(0f, 1f),
        animationSpec = spring(),
        label = "tor_bootstrap_progress"
    )

    Surface(
        shape = ShapeTokens.LargeShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(statusColor.copy(alpha = 0.14f), Color.Transparent),
                            center = Offset(size.width * 0.85f, size.height * 0.15f),
                            radius = size.maxDimension * 0.8f
                        )
                    )
                }
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(statusColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (state.killSwitchBlocking) Icons.Default.GppBad else Icons.Default.Shield,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                        )
                        Text(
                            text = statusBadgeText,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = state.activeRouteLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onToggleMaskIp,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(
                        imageVector = if (state.config.maskExitIp) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = stringResource(R.string.shield_toggle_mask_ip),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Metrics Strip: Exit IP, Country, Latency
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1.4f)) {
                    Text(
                        text = stringResource(R.string.shield_metric_exit_ip),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = state.displayExitIp(),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontFeatureSettings = "tnum"
                        ),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Column(modifier = Modifier.weight(0.7f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(R.string.shield_metric_country),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = state.exitCountry?.takeIf { it.isNotBlank() } ?: "--",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Column(modifier = Modifier.weight(0.8f), horizontalAlignment = Alignment.End) {
                    Text(
                        text = stringResource(R.string.shield_metric_latency),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (state.latencyMs > 0L) "${state.latencyMs} ms" else "—",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontFeatureSettings = "tnum"
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = if (state.latencyMs in 1L..600L) StatusGreen else MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Live Tor Bootstrap Progress Bar
            AnimatedVisibility(
                visible = state.torStatus.state == TorLifecycleState.STARTING ||
                    state.torStatus.state == TorLifecycleState.BOOTSTRAPPING
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = state.torStatus.summary.ifBlank { stringResource(R.string.shield_status_connecting) },
                            style = MaterialTheme.typography.labelSmall,
                            color = StatusAmber,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${state.torStatus.bootstrapPercent}%",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            fontWeight = FontWeight.Bold,
                            color = StatusAmber
                        )
                    }
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = StatusAmber,
                        trackColor = StatusAmber.copy(alpha = 0.2f)
                    )
                }
            }

            // Censorship Quick-Fix Banner when Tor encounters an error
            if (state.torStatus.state == TorLifecycleState.ERROR &&
                state.config.torBridgeMode == TorBridgeMode.NONE &&
                (state.config.mode == NetworkShieldMode.TOR || state.config.mode == NetworkShieldMode.SMART)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = StatusAmber.copy(alpha = 0.14f),
                    border = BorderStroke(0.8.dp, StatusAmber.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.shield_tor_blocked_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = onQuickEnableSnowflake) {
                            Text(
                                text = stringResource(R.string.shield_enable_snowflake),
                                fontWeight = FontWeight.SemiBold,
                                color = StatusAmber
                            )
                        }
                    }
                }
            }

            // Primary Action Row: New IP + Test
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onRotateIp,
                    enabled = !state.isRotating && state.config.mode != NetworkShieldMode.DIRECT,
                    shape = ShapeTokens.MediumShape,
                    modifier = Modifier
                        .weight(1.35f)
                        .height(48.dp)
                        .testTag("shield_rotate_button")
                ) {
                    if (state.isRotating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.shield_action_new_ip),
                        fontWeight = FontWeight.SemiBold
                    )
                }

                OutlinedButton(
                    onClick = onTestRoute,
                    enabled = !state.isTesting,
                    shape = ShapeTokens.MediumShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("shield_test_button")
                ) {
                    if (state.isTesting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.NetworkCheck,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.shield_action_test),
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun ShieldModeCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    accent: Color,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bgColor = if (selected) accent.copy(alpha = 0.13f) else MaterialTheme.colorScheme.surface
    val borderColor = if (selected) accent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)

    Surface(
        shape = ShapeTokens.LargeShape,
        color = bgColor,
        border = BorderStroke(if (selected) 1.5.dp else 0.8.dp, borderColor),
        modifier = modifier
            .clip(ShapeTokens.LargeShape)
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(if (selected) accent.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ShieldProtectionToggleRow(
    icon: ImageVector,
    accent: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(
                    if (checked) accent.copy(alpha = 0.14f)
                    else MaterialTheme.colorScheme.surfaceContainerHigh
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = appSwitchColors(),
            modifier = Modifier.testTag(testTag)
        )
    }
}
