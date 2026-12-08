package com.instalogger.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    snackbarHostState: SnackbarHostState
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        HorizontalDivider(
            thickness = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )

        // Section A: Proxy Pool Management
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.shield_proxy_pool_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                if (state.proxies.isNotEmpty()) {
                    TextButton(
                        onClick = { scope.launch { manager.testAllProxies() } },
                        enabled = !state.isTesting
                    ) {
                        Text(stringResource(R.string.shield_proxy_test_all))
                    }
                }
            }

            OutlinedTextField(
                value = proxyInput,
                onValueChange = { proxyInput = it },
                label = { Text(stringResource(R.string.shield_proxy_input_label)) },
                placeholder = {
                    Text(
                        text = "socks5://user:pass@host:port",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                },
                minLines = 1,
                maxLines = 4,
                shape = ShapeTokens.MediumShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shield_proxy_input")
            )

            Button(
                onClick = {
                    val (added, errors) = manager.addProxiesFromInput(proxyInput)
                    if (added > 0) {
                        proxyInput = ""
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
                Text(stringResource(R.string.shield_proxy_add_action))
            }

            if (state.proxies.isEmpty()) {
                Text(
                    text = stringResource(R.string.shield_proxy_empty_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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

        HorizontalDivider(
            thickness = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )

        // Section B: Tor Bridges (Snowflake / obfs4)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.shield_bridges_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.shield_bridges_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.config.torBridgeMode == TorBridgeMode.NONE,
                    onClick = { manager.setTorBridges(TorBridgeMode.NONE) },
                    label = { Text(stringResource(R.string.shield_bridge_none), maxLines = 1) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = state.config.torBridgeMode == TorBridgeMode.SNOWFLAKE,
                    onClick = { manager.setTorBridges(TorBridgeMode.SNOWFLAKE) },
                    label = { Text("Snowflake", maxLines = 1) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = state.config.torBridgeMode == TorBridgeMode.CUSTOM_OBFS4,
                    onClick = { manager.setTorBridges(TorBridgeMode.CUSTOM_OBFS4) },
                    label = { Text("obfs4", maxLines = 1) },
                    modifier = Modifier.weight(1f)
                )
            }
            if (state.config.torBridgeMode == TorBridgeMode.CUSTOM_OBFS4) {
                OutlinedTextField(
                    value = bridgeLinesInput,
                    onValueChange = { bridgeLinesInput = it },
                    label = { Text(stringResource(R.string.shield_bridge_lines_label)) },
                    placeholder = { Text("obfs4 IP:PORT FINGERPRINT cert=... iat-mode=0", fontSize = 11.sp) },
                    minLines = 2,
                    maxLines = 5,
                    shape = ShapeTokens.MediumShape,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        val lines = bridgeLinesInput.lines().map { it.trim() }.filter { it.isNotBlank() }
                        manager.setTorBridges(TorBridgeMode.CUSTOM_OBFS4, lines)
                        scope.launch {
                            snackbarHostState.showSnackbar(context.getString(R.string.shield_msg_bridges_saved))
                        }
                    },
                    shape = ShapeTokens.MediumShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.action_save))
                }
            }
        }

        HorizontalDivider(
            thickness = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )

        // Section C: Traffic Routing Scope
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.shield_scope_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            ScopeSwitchRow(
                title = stringResource(R.string.shield_scope_api),
                checked = state.config.routingScope.instagramApi,
                onCheckedChange = { v -> manager.setRoutingScope { it.copy(instagramApi = v) } }
            )
            ScopeSwitchRow(
                title = stringResource(R.string.shield_scope_webview),
                checked = state.config.routingScope.webView,
                onCheckedChange = { v -> manager.setRoutingScope { it.copy(webView = v) } }
            )
            ScopeSwitchRow(
                title = stringResource(R.string.shield_scope_media),
                checked = state.config.routingScope.mediaDownloads,
                onCheckedChange = { v -> manager.setRoutingScope { it.copy(mediaDownloads = v) } }
            )
            ScopeSwitchRow(
                title = stringResource(R.string.shield_scope_gateway),
                checked = state.config.routingScope.gatewayAndUpdates,
                onCheckedChange = { v -> manager.setRoutingScope { it.copy(gatewayAndUpdates = v) } }
            )
        }

        HorizontalDivider(
            thickness = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )

        // Section D: Tor Engine Source (Embedded vs External Orbot/Termux)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.shield_tor_source_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.config.torEngineSource == TorEngineSource.EMBEDDED,
                    onClick = { manager.setTorEngineSource(TorEngineSource.EMBEDDED) },
                    label = { Text(stringResource(R.string.shield_tor_source_embedded)) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = state.config.torEngineSource == TorEngineSource.EXTERNAL,
                    onClick = {
                        manager.setTorEngineSource(
                            TorEngineSource.EXTERNAL,
                            externalHostInput,
                            externalPortInput.toIntOrNull() ?: 9050
                        )
                    },
                    label = { Text(stringResource(R.string.shield_tor_source_external)) },
                    modifier = Modifier.weight(1f)
                )
            }
            if (state.config.torEngineSource == TorEngineSource.EXTERNAL) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = externalHostInput,
                        onValueChange = { externalHostInput = it },
                        label = { Text("Host") },
                        singleLine = true,
                        shape = ShapeTokens.MediumShape,
                        modifier = Modifier.weight(1.4f)
                    )
                    OutlinedTextField(
                        value = externalPortInput,
                        onValueChange = { externalPortInput = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = ShapeTokens.MediumShape,
                        modifier = Modifier.weight(0.8f)
                    )
                }
                OutlinedButton(
                    onClick = {
                        manager.setTorEngineSource(
                            TorEngineSource.EXTERNAL,
                            externalHostInput,
                            externalPortInput.toIntOrNull() ?: 9050
                        )
                    },
                    shape = ShapeTokens.MediumShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.shield_tor_apply_external))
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
        color = if (isActive) AccentBlue.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceContainerLow,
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
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = appSwitchColors()
        )
    }
}
