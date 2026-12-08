package com.instalogger.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Api
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.instalogger.app.R
import com.instalogger.app.engine.network.NetworkShieldManager
import com.instalogger.app.engine.network.ProxyHealthStatus
import com.instalogger.app.engine.network.ProxyNode
import com.instalogger.app.engine.network.ShieldRuntimeState
import com.instalogger.app.engine.network.TorBridgeMode
import com.instalogger.app.engine.network.TorEngineSource
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.ui.theme.StatusRed
import com.instalogger.app.ui.theme.appSwitchColors
import kotlinx.coroutines.launch

@Composable
internal fun NetworkShieldAdvancedPanel(
    state: ShieldRuntimeState,
    manager: NetworkShieldManager,
    snackbarHostState: SnackbarHostState,
    proxyInput: String,
    onProxyInputChange: (String) -> Unit,
    bridgeLinesInput: String,
    onBridgeLinesChange: (String) -> Unit,
    externalHostInput: String,
    onExternalHostChange: (String) -> Unit,
    externalPortInput: String,
    onExternalPortChange: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        HorizontalDivider(
            thickness = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        )

        // Section A: Proxy Pool Management
        AdvancedSectionCard(
            icon = Icons.Default.Lan,
            accent = AccentBlue,
            title = stringResource(R.string.shield_proxy_pool_title),
            trailingAction = if (state.proxies.isNotEmpty()) {
                {
                    TextButton(
                        onClick = { scope.launch { manager.testAllProxies() } },
                        enabled = !state.isTesting,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.shield_proxy_test_all),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            } else null
        ) {
            OutlinedTextField(
                value = proxyInput,
                onValueChange = onProxyInputChange,
                label = {
                    Text(
                        text = stringResource(R.string.shield_proxy_input_label),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                placeholder = {
                    Text(
                        text = "socks5://user:pass@host:port",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                minLines = 1,
                maxLines = 3,
                shape = ShapeTokens.MediumShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentBlue,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shield_proxy_input")
            )

            FilledTonalButton(
                onClick = {
                    val (added, errors) = manager.addProxiesFromInput(proxyInput)
                    if (added > 0) {
                        onProxyInputChange("")
                    }
                    scope.launch {
                        val msg = if (added > 0) {
                            context.getString(R.string.shield_msg_proxies_added, added)
                        } else {
                            errors.firstOrNull() ?: context.getString(R.string.shield_msg_proxy_invalid)
                        }
                        snackbarHostState.showSnackbar(msg)
                    }
                },
                enabled = proxyInput.isNotBlank(),
                shape = ShapeTokens.MediumShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .testTag("shield_proxy_add_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.shield_proxy_add_action),
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (state.proxies.isEmpty()) {
                Text(
                    text = stringResource(R.string.shield_proxy_empty_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.proxies.forEach { node ->
                        ProxyPoolItemCard(
                            node = node,
                            isActive = node.id == state.activeProxyId,
                            onSelect = { manager.selectProxy(node.id) },
                            onToggle = { manager.toggleProxyEnabled(node.id) },
                            onTest = { scope.launch { manager.testProxy(node.id) } },
                            onDelete = { manager.removeProxy(node.id) }
                        )
                    }
                }
            }
        }

        // Section B: Tor Bridges (Snowflake / obfs4)
        AdvancedSectionCard(
            icon = Icons.Default.Hub,
            accent = StatusGreen,
            title = stringResource(R.string.shield_bridges_title),
            subtitle = stringResource(R.string.shield_bridges_desc)
        ) {
            ShieldSegmentedSelector(
                options = listOf(
                    TorBridgeMode.NONE to stringResource(R.string.shield_bridge_none),
                    TorBridgeMode.SNOWFLAKE to "Snowflake",
                    TorBridgeMode.CUSTOM_OBFS4 to "obfs4"
                ),
                selected = state.config.torBridgeMode,
                accent = StatusGreen,
                onSelect = { manager.setTorBridges(it) }
            )

            if (state.config.torBridgeMode == TorBridgeMode.CUSTOM_OBFS4) {
                OutlinedTextField(
                    value = bridgeLinesInput,
                    onValueChange = onBridgeLinesChange,
                    label = {
                        Text(
                            text = stringResource(R.string.shield_bridge_lines_label),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    placeholder = {
                        Text(
                            text = "obfs4 IP:PORT FINGERPRINT cert=... iat-mode=0",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                    },
                    minLines = 2,
                    maxLines = 4,
                    shape = ShapeTokens.MediumShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = StatusGreen,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                FilledTonalButton(
                    onClick = {
                        val lines = bridgeLinesInput.lines().map { it.trim() }.filter { it.isNotBlank() }
                        manager.setTorBridges(TorBridgeMode.CUSTOM_OBFS4, lines)
                        scope.launch {
                            snackbarHostState.showSnackbar(context.getString(R.string.shield_msg_bridges_saved))
                        }
                    },
                    shape = ShapeTokens.MediumShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                ) {
                    Text(
                        text = stringResource(R.string.action_save),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Section C: Traffic Routing Scope
        AdvancedSectionCard(
            icon = Icons.AutoMirrored.Filled.AltRoute,
            accent = AccentBlue,
            title = stringResource(R.string.shield_scope_title)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ScopeSwitchRow(
                        icon = Icons.Default.Api,
                        accent = AccentBlue,
                        title = stringResource(R.string.shield_scope_api),
                        subtitle = stringResource(R.string.shield_scope_api_desc),
                        checked = state.config.routingScope.instagramApi,
                        onCheckedChange = { v -> manager.setRoutingScope { it.copy(instagramApi = v) } }
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        thickness = 0.6.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )
                    ScopeSwitchRow(
                        icon = Icons.Default.Language,
                        accent = StatusGreen,
                        title = stringResource(R.string.shield_scope_webview),
                        subtitle = stringResource(R.string.shield_scope_webview_desc),
                        checked = state.config.routingScope.webView,
                        onCheckedChange = { v -> manager.setRoutingScope { it.copy(webView = v) } }
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        thickness = 0.6.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )
                    ScopeSwitchRow(
                        icon = Icons.Default.Download,
                        accent = StatusAmber,
                        title = stringResource(R.string.shield_scope_media),
                        subtitle = stringResource(R.string.shield_scope_media_desc),
                        checked = state.config.routingScope.mediaDownloads,
                        onCheckedChange = { v -> manager.setRoutingScope { it.copy(mediaDownloads = v) } }
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        thickness = 0.6.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )
                    ScopeSwitchRow(
                        icon = Icons.Default.CloudSync,
                        accent = AccentBlue,
                        title = stringResource(R.string.shield_scope_gateway),
                        subtitle = stringResource(R.string.shield_scope_gateway_desc),
                        checked = state.config.routingScope.gatewayAndUpdates,
                        onCheckedChange = { v -> manager.setRoutingScope { it.copy(gatewayAndUpdates = v) } }
                    )
                }
            }
        }

        // Section D: Tor Engine Source (Embedded vs External Orbot/Termux)
        AdvancedSectionCard(
            icon = Icons.Default.Memory,
            accent = StatusAmber,
            title = stringResource(R.string.shield_tor_source_title)
        ) {
            ShieldSegmentedSelector(
                options = listOf(
                    TorEngineSource.EMBEDDED to stringResource(R.string.shield_tor_source_embedded),
                    TorEngineSource.EXTERNAL to stringResource(R.string.shield_tor_source_external)
                ),
                selected = state.config.torEngineSource,
                accent = StatusAmber,
                onSelect = { src ->
                    if (src == TorEngineSource.EMBEDDED) {
                        manager.setTorEngineSource(TorEngineSource.EMBEDDED)
                    } else {
                        manager.setTorEngineSource(
                            TorEngineSource.EXTERNAL,
                            externalHostInput,
                            externalPortInput.toIntOrNull() ?: 9050
                        )
                    }
                }
            )

            if (state.config.torEngineSource == TorEngineSource.EXTERNAL) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = externalHostInput,
                        onValueChange = onExternalHostChange,
                        label = { Text("Host") },
                        singleLine = true,
                        shape = ShapeTokens.MediumShape,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = StatusAmber,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface
                        ),
                        modifier = Modifier.weight(1.4f)
                    )
                    OutlinedTextField(
                        value = externalPortInput,
                        onValueChange = { onExternalPortChange(it.filter { ch -> ch.isDigit() }.take(5)) },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = ShapeTokens.MediumShape,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = StatusAmber,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface
                        ),
                        modifier = Modifier.weight(0.8f)
                    )
                }
                FilledTonalButton(
                    onClick = {
                        manager.setTorEngineSource(
                            TorEngineSource.EXTERNAL,
                            externalHostInput,
                            externalPortInput.toIntOrNull() ?: 9050
                        )
                        scope.launch {
                            snackbarHostState.showSnackbar(context.getString(R.string.shield_msg_saved))
                        }
                    },
                    shape = ShapeTokens.MediumShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                ) {
                    Text(
                        text = stringResource(R.string.shield_tor_apply_external),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun AdvancedSectionCard(
    icon: ImageVector,
    accent: Color,
    title: String,
    subtitle: String? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.7.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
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
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(17.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp
                        )
                    }
                }
                if (trailingAction != null) {
                    Spacer(Modifier.width(6.dp))
                    trailingAction()
                }
            }
            content()
        }
    }
}

@Composable
private fun <T> ShieldSegmentedSelector(
    options: List<Pair<T, String>>,
    selected: T,
    accent: Color,
    onSelect: (T) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            options.forEach { (value, label) ->
                val isSelected = value == selected
                val bg by animateColorAsState(
                    targetValue = if (isSelected) accent.copy(alpha = 0.16f) else Color.Transparent,
                    animationSpec = tween(180),
                    label = "seg_bg"
                )
                val border by animateColorAsState(
                    targetValue = if (isSelected) accent.copy(alpha = 0.65f) else Color.Transparent,
                    animationSpec = tween(180),
                    label = "seg_bdr"
                )
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = tween(180),
                    label = "seg_txt"
                )
                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = bg,
                    border = BorderStroke(if (isSelected) 1.dp else 0.dp, border),
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { onSelect(value) }
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = textColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProxyPoolItemCard(
    node: ProxyNode,
    isActive: Boolean,
    onSelect: () -> Unit,
    onToggle: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit
) {
    val dotColor = when (node.status) {
        ProxyHealthStatus.HEALTHY -> StatusGreen
        ProxyHealthStatus.DEGRADED, ProxyHealthStatus.COOLDOWN -> StatusAmber
        ProxyHealthStatus.OFFLINE -> StatusRed
        ProxyHealthStatus.UNTESTED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isActive) AccentBlue.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (isActive) 1.2.dp else 0.7.dp,
            color = if (isActive) AccentBlue else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onSelect)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.toSafeDisplayUri(),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = buildString {
                    append(node.status.key.uppercase())
                    if (node.latencyMs > 0L) append(" · ${node.latencyMs}ms")
                    if (!node.exitCountry.isNullOrBlank()) append(" · ${node.exitCountry}")
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onTest, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.NetworkCheck, contentDescription = "Test proxy", modifier = Modifier.size(18.dp))
            }
            Switch(
                checked = node.enabled,
                onCheckedChange = { onToggle() },
                colors = appSwitchColors()
            )
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = "Delete proxy",
                    tint = StatusRed.copy(alpha = 0.85f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun ScopeSwitchRow(
    icon: ImageVector,
    accent: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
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
                modifier = Modifier.size(17.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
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
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = appSwitchColors()
        )
    }
}
