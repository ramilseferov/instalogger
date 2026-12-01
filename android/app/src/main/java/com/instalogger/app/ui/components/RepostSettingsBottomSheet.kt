package com.instalogger.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.util.LanguageManager
import com.instalogger.app.util.StorageCacheManager
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepostSettingsBottomSheet(
    onDismissRequest: () -> Unit,
    onFeedbackMessage: (String) -> Unit = {}
) {
    val sheetState = rememberAppleModalBottomSheetState()
    val maxSheetHeight = rememberUniformSheetMaxHeight()

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        shape = UniformSheetShape,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.uniformModalSheetModifier(),
        dragHandle = { SheetDragHandle() }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight)
                .blockSheetScrollDismiss()
                .navigationBarsPadding()
                .imePadding()
        ) {
            LanguageManager.ProvideLocalizedContext {
                RepostSettingsSheetContent(
                    onDismiss = onDismissRequest,
                    onFeedbackMessage = onFeedbackMessage
                )
            }
        }
    }
}

@Composable
private fun RepostSettingsSheetContent(
    onDismiss: () -> Unit,
    onFeedbackMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as InstaLoggerApp
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val repostsEnabled by app.settingsManager.repostsEnabled.collectAsStateWithLifecycle()
    val bgIndexEnabled by app.settingsManager.repostsBackgroundIndexEnabled.collectAsStateWithLifecycle()
    val bgIntervalMin by app.settingsManager.repostsBackgroundIntervalMin.collectAsStateWithLifecycle()
    val reuseArchives by app.settingsManager.repostsReuseArchives.collectAsStateWithLifecycle()
    val cacheOnOpen by app.settingsManager.repostsCacheOnOpen.collectAsStateWithLifecycle()
    val cacheMaxMb by app.settingsManager.repostsCacheMaxMb.collectAsStateWithLifecycle()
    val retentionDays by app.settingsManager.repostsCacheRetentionDays.collectAsStateWithLifecycle()
    val notifyNew by app.settingsManager.repostsNotifyNew.collectAsStateWithLifecycle()
    val notifyVanished by app.settingsManager.repostsNotifyVanished.collectAsStateWithLifecycle()
    val cacheStats by app.repostCacheManager.cacheStats.collectAsStateWithLifecycle()

    var isClearing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        app.repostCacheManager.refreshStats()
    }

    val animatedFraction by animateFloatAsState(
        targetValue = cacheStats.usageFraction,
        animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
        label = "repost_cache_usage_bar"
    )

    val intervalOptions = remember { listOf(5, 15, 30, 60) }
    val intervalSelectedIdx = intervalOptions.indexOfFirst { it == bgIntervalMin }.takeIf { it >= 0 } ?: 1
    val sizeOptions = remember { listOf(100, 250, 500) }
    val dayOptions = remember { listOf(7, 30, 90) }
    val sizeSelectedIdx = sizeOptions.indexOfFirst { it == cacheMaxMb }.takeIf { it >= 0 } ?: 1
    val daySelectedIdx = dayOptions.indexOfFirst { it == retentionDays }.takeIf { it >= 0 } ?: 1

    val cacheClearedMsgFmt = stringResource(R.string.reposts_cache_cleared_msg)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp)
            .testTag("repost_settings_sheet"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(Color(0xFF9333EA), Color(0xFFEC4899))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Repeat,
                    contentDescription = stringResource(R.string.reposts_settings_title),
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.reposts_settings_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.reposts_settings_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            SheetCloseButton(
                onClick = onDismiss,
                contentDescription = stringResource(R.string.action_close),
                modifier = Modifier.testTag("repost_settings_close")
            )
        }

        // Master Toggle Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = ShapeTokens.LargeShape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                RepostToggleItem(
                    icon = Icons.Default.Repeat,
                    iconTint = Color(0xFF9333EA),
                    title = stringResource(R.string.reposts_master_toggle_title),
                    subtitle = stringResource(R.string.reposts_master_toggle_desc),
                    checked = repostsEnabled,
                    onCheckedChange = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        app.settingsManager.setRepostsEnabled(it)
                    },
                    testTag = "repost_toggle_master"
                )
            }
        }

        // Detailed Friendly Controls (smoothly collapse if master switch is OFF)
        AnimatedVisibility(
            visible = repostsEnabled,
            enter = expandVertically(tween(260)) + fadeIn(tween(220)),
            exit = shrinkVertically(tween(200)) + fadeOut(tween(150))
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // Background Incremental Indexing Card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = ShapeTokens.LargeShape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        RepostToggleItem(
                            icon = Icons.Default.Sync,
                            iconTint = AccentBlue,
                            title = stringResource(R.string.reposts_bg_index_title),
                            subtitle = stringResource(R.string.reposts_bg_index_desc),
                            checked = bgIndexEnabled,
                            onCheckedChange = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                app.settingsManager.setRepostsBackgroundIndexEnabled(it)
                            },
                            testTag = "repost_toggle_bg_index"
                        )

                        AnimatedVisibility(
                            visible = bgIndexEnabled,
                            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                            exit = shrinkVertically(tween(180)) + fadeOut(tween(120))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                HorizontalDivider(
                                    thickness = 0.7.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                )
                                Text(
                                    text = stringResource(R.string.reposts_bg_interval_title),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(R.string.reposts_bg_interval_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                AnimatedSegmentedSelector(
                                    options = intervalOptions.map { mins ->
                                        val label = if (mins >= 60) {
                                            stringResource(R.string.reposts_interval_hour, mins / 60)
                                        } else {
                                            stringResource(R.string.reposts_interval_min, mins)
                                        }
                                        SegmentedOption(label)
                                    },
                                    selectedIndex = intervalSelectedIdx,
                                    onSelected = { idx ->
                                        app.settingsManager.setRepostsBackgroundIntervalMin(intervalOptions[idx])
                                    },
                                    height = 40.dp,
                                    accentColor = AccentBlue
                                )
                            }
                        }
                    }
                }

                // Smart Behavior Card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = ShapeTokens.LargeShape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        RepostToggleItem(
                            icon = Icons.Default.Inventory2,
                            iconTint = StatusGreen,
                            title = stringResource(R.string.reposts_reuse_archives_title),
                            subtitle = stringResource(R.string.reposts_reuse_archives_desc),
                            checked = reuseArchives,
                            onCheckedChange = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                app.settingsManager.setRepostsReuseArchives(it)
                            },
                            testTag = "repost_toggle_reuse_archives"
                        )

                        HorizontalDivider(
                            modifier = Modifier.padding(start = 58.dp, end = 16.dp),
                            thickness = 0.7.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        )

                        RepostToggleItem(
                            icon = Icons.Default.Bolt,
                            iconTint = AccentBlue,
                            title = stringResource(R.string.reposts_cache_on_open_title),
                            subtitle = stringResource(R.string.reposts_cache_on_open_desc),
                            checked = cacheOnOpen,
                            onCheckedChange = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                app.settingsManager.setRepostsCacheOnOpen(it)
                            },
                            testTag = "repost_toggle_cache_on_open"
                        )
                    }
                }

                // Cache Limits Card (friendly preset pills, zero technical jargon)
                AnimatedVisibility(
                    visible = cacheOnOpen,
                    enter = expandVertically(tween(240)) + fadeIn(tween(200)),
                    exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = ShapeTokens.LargeShape,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = stringResource(R.string.reposts_cache_limit_title),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(R.string.reposts_cache_limit_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(2.dp))
                                AnimatedSegmentedSelector(
                                    options = sizeOptions.map { SegmentedOption("$it MB") },
                                    selectedIndex = sizeSelectedIdx,
                                    onSelected = { idx ->
                                        val chosen = sizeOptions[idx]
                                        app.settingsManager.setRepostsCacheMaxMb(chosen)
                                        scope.launch { app.repostCacheManager.enforceLimits() }
                                    },
                                    height = 40.dp,
                                    accentColor = Color(0xFF9333EA)
                                )
                            }

                            HorizontalDivider(
                                thickness = 0.7.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = stringResource(R.string.reposts_cache_age_title),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(R.string.reposts_cache_age_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(2.dp))
                                AnimatedSegmentedSelector(
                                    options = listOf(
                                        SegmentedOption(stringResource(R.string.reposts_days_7)),
                                        SegmentedOption(stringResource(R.string.reposts_days_30)),
                                        SegmentedOption(stringResource(R.string.reposts_days_90))
                                    ),
                                    selectedIndex = daySelectedIdx,
                                    onSelected = { idx ->
                                        val chosenDays = dayOptions[idx]
                                        app.settingsManager.setRepostsCacheRetentionDays(chosenDays)
                                        scope.launch { app.repostCacheManager.enforceLimits() }
                                    },
                                    height = 40.dp,
                                    accentColor = AccentBlue
                                )
                            }
                        }
                    }
                }

                // Repost Notifications Card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = ShapeTokens.LargeShape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        RepostToggleItem(
                            icon = Icons.Default.NotificationsActive,
                            iconTint = StatusAmber,
                            title = stringResource(R.string.reposts_notify_new_title),
                            subtitle = stringResource(R.string.reposts_notify_new_desc),
                            checked = notifyNew,
                            onCheckedChange = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                app.settingsManager.setRepostsNotifyNew(it)
                            },
                            testTag = "repost_toggle_notify_new"
                        )

                        HorizontalDivider(
                            modifier = Modifier.padding(start = 58.dp, end = 16.dp),
                            thickness = 0.7.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        )

                        RepostToggleItem(
                            icon = Icons.Default.DeleteSweep,
                            iconTint = MaterialTheme.colorScheme.error,
                            title = stringResource(R.string.reposts_notify_vanished_title),
                            subtitle = stringResource(R.string.reposts_notify_vanished_desc),
                            checked = notifyVanished,
                            onCheckedChange = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                app.settingsManager.setRepostsNotifyVanished(it)
                            },
                            testTag = "repost_toggle_notify_vanished"
                        )
                    }
                }
            }
        }

        // Live Cache Usage & 1-Tap Clear Card (always accessible so user can inspect/clean anytime)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = ShapeTokens.LargeShape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.reposts_cache_usage_title),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(
                                R.string.reposts_cache_usage_summary,
                                StorageCacheManager.formatBytes(cacheStats.usedBytes),
                                "$cacheMaxMb MB",
                                cacheStats.cachedItemCount
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Animated Gradient Progress Bar
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedFraction.coerceAtLeast(if (cacheStats.usedBytes > 0L) 0.03f else 0f))
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(Color(0xFF9333EA), Color(0xFFEC4899))
                                )
                            )
                    )
                }

                Text(
                    text = stringResource(R.string.reposts_cache_clear_safety_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 16.sp
                )

                FilledTonalButton(
                    onClick = {
                        if (isClearing) return@FilledTonalButton
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        scope.launch {
                            isClearing = true
                            try {
                                val (freed, _) = app.repostCacheManager.clearAllRepostCache()
                                onFeedbackMessage(
                                    String.format(cacheClearedMsgFmt, StorageCacheManager.formatBytes(freed))
                                )
                            } finally {
                                isClearing = false
                            }
                        }
                    },
                    enabled = !isClearing && (cacheStats.usedBytes > 0L || cacheStats.cachedItemCount > 0),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("repost_clear_cache_button"),
                    shape = ShapeTokens.MediumShape,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f),
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                ) {
                    if (isClearing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.CleaningServices,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.reposts_cache_clear_btn),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun RepostToggleItem(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(iconTint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(19.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 16.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
