package com.instalogger.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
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
import com.instalogger.app.ui.animation.bouncyClickable
import com.instalogger.app.ui.components.AppModalBottomSheet
import com.instalogger.app.ui.components.InstaLoggerTopBar
import com.instalogger.app.ui.components.SheetCloseButton
import com.instalogger.app.ui.components.UniformSheetShape
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.ui.theme.StatusRed
import com.instalogger.app.ui.theme.appSwitchColors
import com.instalogger.app.util.AppLogger
import com.instalogger.app.util.DevLogEntry
import com.instalogger.app.util.LogLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DeveloperLogsScreen(
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val app = context.applicationContext as InstaLoggerApp
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val allLogs by AppLogger.logs.collectAsStateWithLifecycle()
    val logMaxEntries by app.settingsManager.logMaxEntries.collectAsStateWithLifecycle()
    val logMinLevel by app.settingsManager.logMinLevel.collectAsStateWithLifecycle()
    val captureStacks by app.settingsManager.logCaptureStackTraces.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    var selectedLevel by remember { mutableStateOf<LogLevel?>(null) }
    var problemsOnly by remember { mutableStateOf(false) }
    var networkProxyOnly by remember { mutableStateOf(false) }
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var selectedTarget by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var autoScroll by remember { mutableStateOf(true) }
    var showConfigPanel by remember { mutableStateOf(false) }
    var showExportMenu by remember { mutableStateOf(false) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val gatewayState by app.relayGatewayManager.state.collectAsStateWithLifecycle()
    val shieldState by app.networkShieldManager.state.collectAsStateWithLifecycle()
    val hasSession = remember(allLogs.size) { app.sessionManager.hasSession() }

    val availableTags = remember(allLogs) {
        allLogs.map { it.tag }.distinct().sorted()
    }
    val availableTargets = remember(allLogs) {
        allLogs.mapNotNull { it.targetUsername }.distinct().sorted()
    }

    val networkProxyCount = remember(allLogs) {
        allLogs.count { isNetworkProxyLog(it) }
    }

    val filteredLogs = remember(allLogs, selectedLevel, problemsOnly, networkProxyOnly, selectedTag, selectedTarget, searchQuery) {
        val q = searchQuery.trim()
        allLogs.filter { entry ->
            val levelOk = when {
                problemsOnly -> entry.level == LogLevel.WARN || entry.level == LogLevel.ERROR
                selectedLevel != null -> entry.level == selectedLevel
                else -> true
            }
            val netOk = !networkProxyOnly || isNetworkProxyLog(entry)
            val tagOk = selectedTag == null || entry.tag == selectedTag
            val targetOk = selectedTarget == null || entry.targetUsername.equals(selectedTarget, ignoreCase = true)
            val queryOk = q.isEmpty() ||
                entry.tag.contains(q, ignoreCase = true) ||
                entry.message.contains(q, ignoreCase = true) ||
                (entry.targetUsername?.contains(q, ignoreCase = true) == true) ||
                (entry.stackTrace?.contains(q, ignoreCase = true) == true)
            levelOk && netOk && tagOk && targetOk && queryOk
        }
    }

    val errorCount = remember(allLogs) { allLogs.count { it.level == LogLevel.ERROR } }
    val warnCount = remember(allLogs) { allLogs.count { it.level == LogLevel.WARN } }
    val problemCount = errorCount + warnCount

    LaunchedEffect(selectedLevel, problemsOnly, networkProxyOnly, selectedTag, selectedTarget, searchQuery) {
        if (filteredLogs.isNotEmpty()) {
            listState.scrollToItem(if (autoScroll) filteredLogs.lastIndex else 0)
        }
    }

    LaunchedEffect(filteredLogs.size, autoScroll) {
        if (autoScroll && filteredLogs.isNotEmpty()) {
            listState.scrollToItem(filteredLogs.lastIndex)
        }
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        scope.launch {
            snackbarHostState.showSnackbar(context.getString(R.string.dev_logs_copied))
        }
    }

    fun shareExport(asJsonl: Boolean) {
        scope.launch {
            val uri = withContext(Dispatchers.IO) {
                AppLogger.exportLogsToShareUri(context, filteredLogs, asJsonl = asJsonl)
            }
            if (uri == null) {
                snackbarHostState.showSnackbar(context.getString(R.string.dev_logs_export_failed))
                return@launch
            }
            val mime = if (asJsonl) "application/x-ndjson" else "text/plain"
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, context.getString(R.string.dev_logs_export_btn)))
        }
    }

    val infoTint = if (isDark) Color(0xFF34D399) else Color(0xFF059669)
    val debugTint = if (isDark) Color(0xFF60A5FA) else AccentBlue
    val warnTint = if (isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    val errorTint = if (isDark) Color(0xFFF87171) else StatusRed

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            InstaLoggerTopBar(
                title = stringResource(R.string.dev_logs_title),
                subtitle = stringResource(R.string.dev_logs_subtitle_stats, filteredLogs.size, errorCount, warnCount),
                navigationIcon = Icons.AutoMirrored.Filled.ArrowBack,
                onNavigationClick = onBack,
                actions = {
                    val btnShape = ShapeTokens.SmallShape
                    val autoScrollBg by animateColorAsState(
                        targetValue = if (autoScroll) AccentBlue.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                        animationSpec = tween(200),
                        label = "autoscroll_bg"
                    )
                    val autoScrollTint by animateColorAsState(
                        targetValue = if (autoScroll) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = tween(200),
                        label = "autoscroll_tint"
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(end = 10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(btnShape)
                                .background(if (showConfigPanel) AccentBlue.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHigh)
                                .border(ShapeTokens.BorderSubtle, MaterialTheme.colorScheme.outlineVariant, btnShape)
                                .bouncyClickable(pressScale = 0.90f) { showConfigPanel = !showConfigPanel },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = stringResource(R.string.dev_logs_config_title),
                                tint = if (showConfigPanel) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(17.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(btnShape)
                                .background(autoScrollBg)
                                .border(ShapeTokens.BorderSubtle, MaterialTheme.colorScheme.outlineVariant, btnShape)
                                .bouncyClickable(pressScale = 0.90f) {
                                    autoScroll = !autoScroll
                                    if (autoScroll && filteredLogs.isNotEmpty()) {
                                        scope.launch { listState.animateScrollToItem(filteredLogs.lastIndex) }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerticalAlignBottom,
                                contentDescription = null,
                                tint = autoScrollTint,
                                modifier = Modifier.size(17.dp)
                            )
                        }

                        Box {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(btnShape)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .border(ShapeTokens.BorderSubtle, MaterialTheme.colorScheme.outlineVariant, btnShape)
                                    .bouncyClickable(pressScale = 0.90f, enabled = filteredLogs.isNotEmpty()) {
                                        showExportMenu = true
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = stringResource(R.string.dev_logs_export_btn),
                                    tint = if (filteredLogs.isNotEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(btnShape)
                                .background(
                                    if (allLogs.isNotEmpty()) errorTint.copy(alpha = 0.12f)
                                    else MaterialTheme.colorScheme.surfaceContainerHigh
                                )
                                .border(
                                    ShapeTokens.BorderSubtle,
                                    if (allLogs.isNotEmpty()) errorTint.copy(alpha = 0.28f) else MaterialTheme.colorScheme.outlineVariant,
                                    btnShape
                                )
                                .bouncyClickable(pressScale = 0.90f, enabled = allLogs.isNotEmpty()) {
                                    showClearConfirmDialog = true
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = stringResource(R.string.dev_logs_clear),
                                tint = if (allLogs.isNotEmpty()) errorTint else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            AnimatedVisibility(visible = showConfigPanel) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = ShapeTokens.LargeShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(ShapeTokens.BorderSubtle, AccentBlue.copy(alpha = 0.30f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.dev_logs_limit_label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AppLogger.LIMIT_PRESETS.forEach { preset ->
                                val selected = logMaxEntries == preset
                                val label = when (preset) {
                                    0 -> stringResource(R.string.dev_logs_limit_unlimited)
                                    1500 -> "1.5K"
                                    else -> "${preset / 1000}K"
                                }
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        app.settingsManager.setLogMaxEntries(preset)
                                    },
                                    label = { Text(label, fontSize = 11.5.sp) }
                                )
                            }
                        }

                        Text(
                            text = stringResource(R.string.dev_logs_min_level_label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            LogLevel.entries.forEach { lvl ->
                                FilterChip(
                                    selected = logMinLevel == lvl,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        app.settingsManager.setLogMinLevel(lvl)
                                    },
                                    label = { Text(lvl.name, fontSize = 11.5.sp) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.dev_logs_stack_traces_title),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(R.string.dev_logs_stack_traces_desc),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = captureStacks,
                                onCheckedChange = { app.settingsManager.setLogCaptureStackTraces(it) },
                                colors = appSwitchColors()
                            )
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                shape = ShapeTokens.LargeShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(ShapeTokens.BorderSubtle, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Compact live diagnostic status bar: Session + Cloud API Pool
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val sessColor = if (hasSession) infoTint else warnTint
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = sessColor.copy(alpha = 0.12f),
                            border = BorderStroke(0.75.dp, sessColor.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = if (hasSession) "Session: ON" else "Session: OFF",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = sessColor,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        val apiColor = when {
                            !gatewayState.hasKey -> MaterialTheme.colorScheme.onSurfaceVariant
                            gatewayState.activeKeyCount == 0 -> errorTint
                            gatewayState.exhaustedKeyCount > 0 -> warnTint
                            else -> infoTint
                        }
                        val apiSummary = when {
                            !gatewayState.hasKey -> "API: 0 keys"
                            gatewayState.activeKeyCount == 0 -> "API: 0/${gatewayState.keys.size} active (paused)"
                            else -> "API: ${gatewayState.activeKeyCount}/${gatewayState.keys.size} keys (${gatewayState.monthlyUsed}/${gatewayState.monthlyLimit})"
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = apiColor.copy(alpha = 0.12f),
                            border = BorderStroke(0.75.dp, apiColor.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = apiSummary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = apiColor,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        val shieldColor = when {
                            shieldState.killSwitchBlocking -> errorTint
                            shieldState.config.mode == NetworkShieldMode.DIRECT -> debugTint
                            else -> infoTint
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = shieldColor.copy(alpha = 0.12f),
                            border = BorderStroke(0.75.dp, shieldColor.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { networkProxyOnly = !networkProxyOnly }
                        ) {
                            Text(
                                text = "Shield: ${shieldState.config.mode.key.uppercase()}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = shieldColor,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.dev_logs_search_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = stringResource(R.string.action_close),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentBlue,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface
                        ),
                        shape = ShapeTokens.MediumShape,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Quick "Problems (W+E)" toggle chip
                        val probBg by animateColorAsState(
                            targetValue = if (problemsOnly) errorTint.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surface,
                            animationSpec = tween(180, easing = FastOutSlowInEasing),
                            label = "log_prob_bg"
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = probBg,
                            border = BorderStroke(
                                if (problemsOnly) 1.5.dp else 0.75.dp,
                                if (problemsOnly) errorTint else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .bouncyClickable(pressScale = 0.94f) {
                                    problemsOnly = !problemsOnly
                                    if (problemsOnly) selectedLevel = null
                                }
                        ) {
                            Text(
                                text = "W+E ($problemCount)",
                                fontSize = 11.5.sp,
                                fontWeight = if (problemsOnly) FontWeight.Bold else FontWeight.Medium,
                                color = if (problemsOnly) errorTint else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                            )
                        }

                        // Dedicated Network / Proxy / Tor category chip
                        val netAccent = Color(0xFF06B6D4)
                        val netBg by animateColorAsState(
                            targetValue = if (networkProxyOnly) netAccent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surface,
                            animationSpec = tween(180, easing = FastOutSlowInEasing),
                            label = "log_net_bg"
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = netBg,
                            border = BorderStroke(
                                if (networkProxyOnly) 1.5.dp else 0.75.dp,
                                if (networkProxyOnly) netAccent else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .bouncyClickable(pressScale = 0.94f) {
                                    networkProxyOnly = !networkProxyOnly
                                }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = if (networkProxyOnly) netAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "${stringResource(R.string.dev_logs_cat_network_proxy)} ($networkProxyCount)",
                                    fontSize = 11.5.sp,
                                    fontWeight = if (networkProxyOnly) FontWeight.Bold else FontWeight.Medium,
                                    color = if (networkProxyOnly) netAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }

                        val chips = listOf(
                            null to "${stringResource(R.string.dev_logs_filter_all)} (${allLogs.size})",
                            LogLevel.ERROR to "${stringResource(R.string.dev_logs_filter_error)} ($errorCount)",
                            LogLevel.WARN to "${stringResource(R.string.dev_logs_filter_warn)} ($warnCount)",
                            LogLevel.INFO to stringResource(R.string.dev_logs_filter_info),
                            LogLevel.DEBUG to stringResource(R.string.dev_logs_filter_debug)
                        )
                        chips.forEach { (lvl, label) ->
                            val active = !problemsOnly && selectedLevel == lvl
                            val accent = when (lvl) {
                                LogLevel.ERROR -> errorTint
                                LogLevel.WARN -> warnTint
                                LogLevel.INFO -> infoTint
                                LogLevel.DEBUG -> debugTint
                                null -> AccentBlue
                            }
                            val chipBg by animateColorAsState(
                                targetValue = if (active) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surface,
                                animationSpec = tween(180, easing = FastOutSlowInEasing),
                                label = "log_chip_bg_${lvl?.code ?: "ALL"}"
                            )
                            val chipBorder by animateColorAsState(
                                targetValue = if (active) accent else MaterialTheme.colorScheme.outlineVariant,
                                animationSpec = tween(180, easing = FastOutSlowInEasing),
                                label = "log_chip_bdr_${lvl?.code ?: "ALL"}"
                            )
                            val chipTxt by animateColorAsState(
                                targetValue = if (active) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                animationSpec = tween(180, easing = FastOutSlowInEasing),
                                label = "log_chip_txt_${lvl?.code ?: "ALL"}"
                            )

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = chipBg,
                                border = BorderStroke(if (active) 1.5.dp else 0.75.dp, chipBorder),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .bouncyClickable(pressScale = 0.94f) {
                                        problemsOnly = false
                                        selectedLevel = lvl
                                    }
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = chipTxt,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    if (availableTags.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val allTagsActive = selectedTag == null
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (allTagsActive) AccentBlue.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    if (allTagsActive) 1.2.dp else 0.75.dp,
                                    if (allTagsActive) AccentBlue else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { selectedTag = null }
                            ) {
                                Text(
                                    text = stringResource(R.string.dev_logs_all_tags),
                                    fontSize = 10.5.sp,
                                    fontWeight = if (allTagsActive) FontWeight.Bold else FontWeight.Medium,
                                    color = if (allTagsActive) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                            availableTags.forEach { tag ->
                                val active = selectedTag == tag
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (active) AccentBlue.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(
                                        if (active) 1.2.dp else 0.75.dp,
                                        if (active) AccentBlue else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { selectedTag = if (active) null else tag }
                                ) {
                                    Text(
                                        text = tag,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.5.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        color = if (active) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (availableTargets.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val allTargetsActive = selectedTarget == null
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (allTargetsActive) infoTint.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    if (allTargetsActive) 1.2.dp else 0.75.dp,
                                    if (allTargetsActive) infoTint else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { selectedTarget = null }
                            ) {
                                Text(
                                    text = stringResource(R.string.dev_logs_all_targets),
                                    fontSize = 10.5.sp,
                                    fontWeight = if (allTargetsActive) FontWeight.Bold else FontWeight.Medium,
                                    color = if (allTargetsActive) infoTint else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                            availableTargets.forEach { targetName ->
                                val active = selectedTarget == targetName
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (active) infoTint.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(
                                        if (active) 1.2.dp else 0.75.dp,
                                        if (active) infoTint else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { selectedTarget = if (active) null else targetName }
                                ) {
                                    Text(
                                        text = "@$targetName",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.5.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        color = if (active) infoTint else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            AnimatedContent(
                targetState = filteredLogs.isEmpty(),
                transitionSpec = {
                    (fadeIn(tween(220)) + scaleIn(initialScale = 0.96f)) togetherWith
                        (fadeOut(tween(160)) + scaleOut(targetScale = 0.96f))
                },
                modifier = Modifier.weight(1f),
                label = "dev_logs_body_state"
            ) { isEmpty ->
                if (isEmpty) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(32.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Terminal,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Text(
                                text = stringResource(R.string.dev_logs_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    key(selectedLevel, problemsOnly, networkProxyOnly, selectedTag, selectedTarget) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filteredLogs, key = { it.id }) { entry ->
                                CleanLogEntryCard(
                                    entry = entry,
                                    levelColor = when (entry.level) {
                                        LogLevel.ERROR -> errorTint
                                        LogLevel.WARN -> warnTint
                                        LogLevel.INFO -> infoTint
                                        LogLevel.DEBUG -> debugTint
                                    },
                                    onTapCopy = {
                                        copyToClipboard("Log Line", entry.formatTerminalLine())
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showExportMenu) {
        AppModalBottomSheet(
            onDismissRequest = { showExportMenu = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = UniformSheetShape
        ) { dismissSheet ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.dev_logs_export_btn),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${filteredLogs.size} / ${allLogs.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SheetCloseButton(
                        onClick = dismissSheet,
                        contentDescription = stringResource(R.string.action_close)
                    )
                }

                DevLogExportOptionRow(
                    icon = Icons.Default.Description,
                    tint = AccentBlue,
                    title = stringResource(R.string.dev_logs_export_txt),
                    subtitle = ".txt",
                    onClick = {
                        dismissSheet()
                        shareExport(asJsonl = false)
                    }
                )
                DevLogExportOptionRow(
                    icon = Icons.Default.DataObject,
                    tint = StatusGreen,
                    title = stringResource(R.string.dev_logs_export_jsonl),
                    subtitle = ".jsonl",
                    onClick = {
                        dismissSheet()
                        shareExport(asJsonl = true)
                    }
                )
                DevLogExportOptionRow(
                    icon = Icons.Default.ContentCopy,
                    tint = StatusAmber,
                    title = stringResource(R.string.dev_logs_copy_all),
                    subtitle = "${filteredLogs.size} lines",
                    onClick = {
                        dismissSheet()
                        copyToClipboard("InstaLogger Logs", AppLogger.formatDump(filteredLogs))
                    }
                )
                DevLogExportOptionRow(
                    icon = Icons.Default.Terminal,
                    tint = MaterialTheme.colorScheme.primary,
                    title = stringResource(R.string.dev_logs_emit_diagnostics),
                    subtitle = "App · Session · Gateway · Targets",
                    onClick = {
                        dismissSheet()
                        scope.launch(Dispatchers.IO) {
                            val header = AppLogger.buildDiagnosticHeader(context)
                            header.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                                AppLogger.i("Diagnostics", line)
                            }
                        }
                    }
                )
                Spacer(Modifier.height(6.dp))
            }
        }
    }

    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.dev_logs_clear_confirm_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.dev_logs_clear_confirm_desc),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearConfirmDialog = false
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        AppLogger.clear()
                        scope.launch {
                            snackbarHostState.showSnackbar(context.getString(R.string.dev_logs_cleared))
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StatusRed),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmDialog = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    }
}

@Composable
private fun DevLogExportOptionRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(19.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Default.Share,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun CleanLogEntryCard(
    entry: DevLogEntry,
    levelColor: Color,
    onTapCopy: () -> Unit,
    modifier: Modifier = Modifier
) {
    val timeStr = remember(entry.timestampMs) {
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(entry.timestampMs))
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onTapCopy),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            0.75.dp,
            if (entry.level == LogLevel.ERROR) levelColor.copy(alpha = 0.30f)
            else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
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
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = levelColor.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = entry.level.code,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = levelColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp)
                        )
                    }
                    Text(
                        text = entry.tag,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (entry.repeatCount > 1) {
                        Surface(
                            shape = RoundedCornerShape(5.dp),
                            color = AccentBlue.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = "x${entry.repeatCount}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = AccentBlue,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Text(
                    text = timeStr,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }

            Text(
                text = entry.message,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
            )

            if (!entry.stackTrace.isNullOrBlank()) {
                Text(
                    text = entry.stackTrace,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = levelColor.copy(alpha = 0.85f),
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun isNetworkProxyLog(entry: DevLogEntry): Boolean {
    val tag = entry.tag.lowercase(Locale.US)
    if (tag.contains("networkshield") ||
        tag.contains("embeddedtor") ||
        tag.contains("nettransport") ||
        tag.contains("networktransport") ||
        tag.contains("webviewproxy") ||
        tag.contains("socks") ||
        tag.contains("proxy") ||
        tag == "tor" ||
        tag.startsWith("tor") ||
        tag.contains("relaygateway")
    ) {
        return true
    }
    val msg = entry.message.lowercase(Locale.US)
    return msg.contains("network shield") ||
        msg.contains("socks5") ||
        msg.contains("proxy ") ||
        msg.contains("tor bootstrap") ||
        msg.contains("tor circuit") ||
        msg.contains("snowflake") ||
        msg.contains("obfs4") ||
        msg.contains("kill-switch")
}

