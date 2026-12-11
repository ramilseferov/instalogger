package com.instalogger.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.instalogger.app.R
import com.instalogger.app.engine.gateway.GatewayKeySlot
import com.instalogger.app.engine.gateway.GatewayProviderId
import com.instalogger.app.engine.gateway.GatewayQuotaPlan
import com.instalogger.app.ui.components.AppModalBottomSheet
import com.instalogger.app.ui.components.SheetCloseButton
import com.instalogger.app.ui.components.UniformSheetShape
import com.instalogger.app.ui.components.rememberUniformSheetMaxHeight
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.ui.theme.StatusRed
import com.instalogger.app.util.LanguageManager
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.util.Locale

internal fun formatCompactLimit(limit: Int): String = when {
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

internal fun formatCreditsValue(value: Int, creditsUnit: String, numFmt: NumberFormat): String =
    if (creditsUnit == "usd_cents") {
        String.format(Locale.US, "$%.2f", value / 100.0)
    } else {
        numFmt.format(value)
    }

internal fun resolvePlanForLimit(limit: Int, provider: GatewayProviderId): GatewayQuotaPlan = when (limit) {
    provider.defaultFreeLimit -> GatewayQuotaPlan.FREE
    GatewayQuotaPlan.PRO.monthlyLimit -> GatewayQuotaPlan.PRO
    GatewayQuotaPlan.ULTRA.monthlyLimit -> GatewayQuotaPlan.ULTRA
    GatewayQuotaPlan.MEGA.monthlyLimit -> GatewayQuotaPlan.MEGA
    else -> GatewayQuotaPlan.CUSTOM
}

internal val DAILY_LIMIT_PRESETS = listOf(0, 25, 50, 100, 250, 500, 1_000)

private data class CapabilitySpec(
    val key: String,
    val labelRes: Int,
    val icon: ImageVector
)

private val CAPABILITY_SPECS = listOf(
    CapabilitySpec("profiles", R.string.gateway_cap_profiles, Icons.Default.Person),
    CapabilitySpec("posts", R.string.gateway_cap_posts, Icons.Default.GridOn),
    CapabilitySpec("reels", R.string.gateway_cap_reels, Icons.Default.Movie),
    CapabilitySpec("stories", R.string.gateway_cap_stories, Icons.Default.PlayCircleOutline),
    CapabilitySpec("highlights", R.string.gateway_cap_highlights, Icons.Default.CollectionsBookmark),
    CapabilitySpec("comments", R.string.gateway_cap_comments, Icons.Default.Forum),
    CapabilitySpec("tagged_posts", R.string.gateway_cap_tagged, Icons.Default.LocalOffer),
    CapabilitySpec("audience", R.string.gateway_cap_audience, Icons.Default.Groups)
)

private fun providerDescriptionRes(provider: GatewayProviderId): Int = when (provider) {
    GatewayProviderId.APISH -> R.string.gateway_provider_desc_apish
    GatewayProviderId.EXTRACTO -> R.string.gateway_provider_desc_extracto
    GatewayProviderId.HASDATA -> R.string.gateway_provider_desc_hasdata
    GatewayProviderId.APIFY -> R.string.gateway_provider_desc_apify
    GatewayProviderId.SCRAPERAPI -> R.string.gateway_provider_desc_scraperapi
    GatewayProviderId.CUSTOM -> R.string.gateway_endpoint_custom_desc
}

private fun providerAccent(provider: GatewayProviderId): Color = when (provider) {
    GatewayProviderId.APISH -> Color(0xFF3B82F6)
    GatewayProviderId.EXTRACTO -> Color(0xFF10B981)
    GatewayProviderId.HASDATA -> Color(0xFF8B5CF6)
    GatewayProviderId.APIFY -> Color(0xFFF59E0B)
    GatewayProviderId.SCRAPERAPI -> Color(0xFF06B6D4)
    GatewayProviderId.CUSTOM -> AccentBlue
}

@Composable
internal fun GetApiKeyBottomSheet(
    onDismiss: () -> Unit,
    onLinkCopied: (String) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val maxSheetHeight = rememberUniformSheetMaxHeight()
    var copiedProviderKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(copiedProviderKey) {
        if (copiedProviderKey != null) {
            delay(2_200L)
            copiedProviderKey = null
        }
    }

    val publicProviders = remember {
        listOf(
            GatewayProviderId.APISH,
            GatewayProviderId.EXTRACTO,
            GatewayProviderId.HASDATA,
            GatewayProviderId.APIFY,
            GatewayProviderId.SCRAPERAPI
        )
    }

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = UniformSheetShape
    ) { dismiss ->
        LanguageManager.ProvideLocalizedContext {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(AccentBlue.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Key,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.gateway_get_key_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.gateway_get_key_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SheetCloseButton(
                        onClick = dismiss,
                        contentDescription = stringResource(R.string.action_close),
                        modifier = Modifier.testTag("gateway_get_key_close")
                    )
                }

                Spacer(Modifier.height(14.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                publicProviders.forEach { provider ->
                    val accent = providerAccent(provider)
                    val isCopied = copiedProviderKey == provider.key
                    val supportedCaps = remember(provider) {
                        CAPABILITY_SPECS.filter { provider.capabilities.contains(it.key) }
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            ),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            0.85.dp,
                            if (isCopied) StatusGreen.copy(alpha = 0.45f)
                            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // Top Identity Row
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(accent)
                                    )
                                    Text(
                                        text = provider.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (provider.supportsZeroCreditSync) {
                                        StatusGreen.copy(alpha = 0.12f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    }
                                ) {
                                    Text(
                                        text = stringResource(
                                            if (provider.supportsZeroCreditSync) {
                                                R.string.gateway_provider_zero_sync_badge
                                            } else {
                                                R.string.gateway_provider_local_counter_badge
                                            }
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        color = if (provider.supportsZeroCreditSync) StatusGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            // Calm Summary Description
                            Text(
                                text = stringResource(providerDescriptionRes(provider)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 18.sp
                            )

                            // Spacious Supported Data Grid (2 items per row with icons)
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = stringResource(R.string.gateway_provider_where_used),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                supportedCaps.chunked(2).forEach { pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        pair.forEach { cap ->
                                            Surface(
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(12.dp),
                                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                                border = BorderStroke(
                                                    0.6.dp,
                                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                                )
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = cap.icon,
                                                        contentDescription = null,
                                                        tint = accent,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Text(
                                                        text = stringResource(cap.labelRes),
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                        if (pair.size == 1) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }

                            // Copyable Signup URL Pill + Open Action
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = provider.signupUrl,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )

                                    val copyBg by animateColorAsState(
                                        targetValue = if (isCopied) StatusGreen.copy(alpha = 0.16f) else accent.copy(alpha = 0.14f),
                                        animationSpec = tween(220),
                                        label = "copy_btn_bg_${provider.key}"
                                    )
                                    val copyFg by animateColorAsState(
                                        targetValue = if (isCopied) StatusGreen else accent,
                                        animationSpec = tween(220),
                                        label = "copy_btn_fg_${provider.key}"
                                    )

                                    FilledTonalButton(
                                        onClick = {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            cm?.setPrimaryClip(ClipData.newPlainText(provider.displayName, provider.signupUrl))
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            copiedProviderKey = provider.key
                                            onLinkCopied(provider.displayName)
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = copyBg,
                                            contentColor = copyFg
                                        ),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("gateway_copy_provider_${provider.key}")
                                    ) {
                                        AnimatedContent(
                                            targetState = isCopied,
                                            transitionSpec = {
                                                (fadeIn(tween(180)) + scaleIn(initialScale = 0.88f, animationSpec = tween(180))) togetherWith
                                                    (fadeOut(tween(120)) + scaleOut(targetScale = 0.9f, animationSpec = tween(120)))
                                            },
                                            label = "copy_icon_anim_${provider.key}"
                                        ) { copied ->
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Text(
                                                    text = stringResource(
                                                        if (copied) R.string.gateway_provider_link_copied
                                                        else R.string.gateway_provider_copy_link
                                                    ),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }

                                    IconButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            runCatching {
                                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(provider.signupUrl))
                                                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                context.startActivity(intent)
                                            }
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("gateway_open_provider_${provider.key}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                            contentDescription = stringResource(R.string.gateway_provider_open_site),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            }
        }
    }
}

@Composable
internal fun AddGatewayKeyBottomSheet(
    onDismiss: () -> Unit,
    onAddKey: (
        rawKey: String,
        label: String,
        provider: GatewayProviderId,
        customBaseUrl: String?,
        monthlyLimit: Int,
        dailyLimit: Int,
        automation: GatewayKeyAutomationDraft
    ) -> String?
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val maxSheetHeight = rememberUniformSheetMaxHeight()

    var keyDraft by remember { mutableStateOf("") }
    var labelDraft by remember { mutableStateOf("") }
    var selectedProvider by remember { mutableStateOf(GatewayProviderId.APISH) }
    var customBaseUrlDraft by remember { mutableStateOf("") }
    var monthlyLimitDraft by remember { mutableStateOf(GatewayProviderId.APISH.defaultFreeLimit.toString()) }
    var dailyLimitDraft by remember { mutableStateOf("0") }
    var limitEditedManually by remember { mutableStateOf(false) }
    var showKeyText by remember { mutableStateOf(false) }
    var addKeyError by remember { mutableStateOf<String?>(null) }
    var automation by remember { mutableStateOf(GatewayKeyAutomationDraft()) }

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

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = UniformSheetShape
    ) { dismiss ->
        LanguageManager.ProvideLocalizedContext {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(AccentBlue.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.gateway_pool_add_btn),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.gateway_add_key_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    SheetCloseButton(
                        onClick = dismiss,
                        contentDescription = stringResource(R.string.action_close),
                        modifier = Modifier.testTag("gateway_add_close_button")
                    )
                }

                Spacer(Modifier.height(14.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                                FilterChip(
                                    selected = selectedProvider == provider,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        selectedProvider = provider
                                        if (!limitEditedManually) {
                                            monthlyLimitDraft = provider.defaultFreeLimit.toString()
                                        }
                                        addKeyError = null
                                    },
                                    label = { Text(provider.displayName, fontSize = 12.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = AccentBlue.copy(alpha = 0.16f),
                                        selectedLabelColor = AccentBlue
                                    ),
                                    modifier = Modifier.testTag("gateway_provider_${provider.key}")
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = labelDraft,
                        onValueChange = { labelDraft = it.take(32) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text(stringResource(R.string.gateway_pool_label_hint)) }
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
                        shape = RoundedCornerShape(14.dp),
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

                    AnimatedVisibility(
                        visible = selectedProvider == GatewayProviderId.CUSTOM,
                        enter = fadeIn(tween(180)) + expandVertically(),
                        exit = fadeOut(tween(120)) + shrinkVertically()
                    ) {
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
                            shape = RoundedCornerShape(14.dp),
                            label = { Text(stringResource(R.string.gateway_custom_base_url_hint)) },
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.gateway_endpoint_placeholder),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp
                                )
                            }
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.gateway_monthly_limit_label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val currentLimitNum = monthlyLimitDraft.trim().toIntOrNull()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            limitPresets.forEach { preset ->
                                FilterChip(
                                    selected = currentLimitNum == preset,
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
                                monthlyLimitDraft = raw.filter { it.isDigit() }.take(8)
                                limitEditedManually = true
                                addKeyError = null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("gateway_monthly_limit_input"),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            placeholder = { Text(stringResource(R.string.gateway_monthly_limit_hint)) }
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.gateway_key_daily_limit_label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val currentDailyNum = dailyLimitDraft.trim().toIntOrNull() ?: 0
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            DAILY_LIMIT_PRESETS.forEach { preset ->
                                val chipLabel = if (preset == 0) {
                                    stringResource(R.string.gateway_daily_cap_unlimited)
                                } else {
                                    "${formatCompactLimit(preset)}/d"
                                }
                                FilterChip(
                                    selected = currentDailyNum == preset,
                                    onClick = {
                                        dailyLimitDraft = preset.toString()
                                        addKeyError = null
                                    },
                                    label = { Text(chipLabel, fontSize = 11.5.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = AccentBlue.copy(alpha = 0.16f),
                                        selectedLabelColor = AccentBlue
                                    ),
                                    modifier = Modifier.testTag("gateway_add_daily_preset_$preset")
                                )
                            }
                        }
                        OutlinedTextField(
                            value = dailyLimitDraft,
                            onValueChange = { raw ->
                                dailyLimitDraft = raw.filter { it.isDigit() }.take(7)
                                addKeyError = null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("gateway_add_daily_limit_input"),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            placeholder = { Text(stringResource(R.string.gateway_key_daily_limit_hint)) }
                        )
                    }

                    // Per-Key Capability Scopes
                    GatewayKeyScopeSelectorSection(
                        provider = selectedProvider,
                        enabledCapabilities = automation.enabledCapabilities,
                        onEnabledCapabilitiesChange = { nextCaps ->
                            automation = automation.copy(enabledCapabilities = nextCaps)
                        }
                    )

                    // Renewal Period & Auto-Reactivation Schedule
                    GatewayKeyRenewalScheduleSection(
                        draft = automation,
                        onChange = { automation = it }
                    )

                    // Waiting / Archive Queue & Auto-Unarchive Triggers
                    GatewayKeyArchiveAutomationSection(
                        isAddMode = true,
                        draft = automation,
                        onChange = { automation = it }
                    )
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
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
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("gateway_paste_button")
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
                            val parsedDaily = if (dailyLimitDraft.isBlank()) 0 else dailyLimitDraft.trim().toIntOrNull()
                            if (parsedDaily == null || parsedDaily !in 0..1_000_000) {
                                addKeyError = context.getString(R.string.gateway_key_daily_limit_error)
                                return@Button
                            }
                            val err = onAddKey(
                                keyDraft,
                                labelDraft,
                                selectedProvider,
                                if (selectedProvider == GatewayProviderId.CUSTOM) customBaseUrlDraft.trim().ifBlank { null } else null,
                                parsedLimit,
                                parsedDaily,
                                automation
                            )
                            if (err != null) {
                                addKeyError = err
                            } else {
                                dismiss()
                            }
                        },
                        enabled = keyDraft.trim().isNotEmpty(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("gateway_save_key_button")
                    ) {
                        Text(stringResource(R.string.gateway_pool_add_confirm), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
internal fun EditGatewayKeyBottomSheet(
    slot: GatewayKeySlot,
    isSyncingBalance: Boolean,
    syncFeedbackText: String?,
    onDismiss: () -> Unit,
    onSyncBalance: () -> Unit,
    onResetUsage: () -> Unit,
    onToggleArchive: () -> Unit,
    onDelete: () -> Unit,
    onSave: (
        label: String,
        provider: GatewayProviderId,
        customBaseUrl: String?,
        monthlyLimit: Int,
        dailyLimit: Int,
        priority: Int,
        automation: GatewayKeyAutomationDraft
    ) -> String?
) {
    val haptic = LocalHapticFeedback.current
    val maxSheetHeight = rememberUniformSheetMaxHeight()

    var label by remember(slot.id) { mutableStateOf(slot.label) }
    var provider by remember(slot.id) { mutableStateOf(slot.provider) }
    var customBaseUrl by remember(slot.id) { mutableStateOf(slot.baseUrl.orEmpty()) }
    var monthlyLimitText by remember(slot.id) { mutableStateOf(slot.monthlyLimit.toString()) }
    var dailyLimitText by remember(slot.id) { mutableStateOf(slot.dailyLimit.toString()) }
    var priorityText by remember(slot.id) { mutableStateOf(slot.priority.toString()) }
    var automation by remember(slot.id) { mutableStateOf(GatewayKeyAutomationDraft.fromSlot(slot)) }
    var monthlyError by remember { mutableStateOf(false) }
    var dailyError by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }

    val monthlyPresets = remember(provider) {
        linkedSetOf(
            provider.defaultFreeLimit,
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

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = UniformSheetShape
    ) { dismiss ->
        LanguageManager.ProvideLocalizedContext {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(AccentBlue.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.gateway_edit_key_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${slot.provider.displayName} · ${slot.maskedKey}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SheetCloseButton(
                        onClick = dismiss,
                        contentDescription = stringResource(R.string.action_close)
                    )
                }

            Spacer(Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = stringResource(R.string.gateway_edit_key_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Key Label
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.take(32) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gateway_edit_label_input"),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    label = { Text(stringResource(R.string.gateway_pool_label_hint)) }
                )

                // Provider Selection
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GatewayProviderId.entries.forEach { p ->
                            FilterChip(
                                selected = provider == p,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    provider = p
                                    saveError = null
                                },
                                label = { Text(p.displayName, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AccentBlue.copy(alpha = 0.16f),
                                    selectedLabelColor = AccentBlue
                                ),
                                modifier = Modifier.testTag("gateway_edit_provider_${p.key}")
                            )
                        }
                    }
                }

                // Custom Base URL (only for CUSTOM provider)
                AnimatedVisibility(
                    visible = provider == GatewayProviderId.CUSTOM,
                    enter = fadeIn(tween(180)) + expandVertically(),
                    exit = fadeOut(tween(120)) + shrinkVertically()
                ) {
                    OutlinedTextField(
                        value = customBaseUrl,
                        onValueChange = {
                            customBaseUrl = it
                            saveError = null
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("gateway_edit_custom_url_input"),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text(stringResource(R.string.gateway_custom_base_url_hint)) },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.gateway_endpoint_placeholder),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp
                            )
                        }
                    )
                }

                // Monthly Limit
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.gateway_monthly_limit_label),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val parsedMonthly = monthlyLimitText.trim().toIntOrNull()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        monthlyPresets.forEach { preset ->
                            FilterChip(
                                selected = parsedMonthly == preset,
                                onClick = {
                                    monthlyLimitText = preset.toString()
                                    monthlyError = false
                                },
                                label = { Text(formatCompactLimit(preset), fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AccentBlue.copy(alpha = 0.16f),
                                    selectedLabelColor = AccentBlue
                                )
                            )
                        }
                    }
                    OutlinedTextField(
                        value = monthlyLimitText,
                        onValueChange = { raw ->
                            monthlyLimitText = raw.filter { it.isDigit() }.take(8)
                            monthlyError = false
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("gateway_edit_limit_input"),
                        singleLine = true,
                        isError = monthlyError,
                        supportingText = if (monthlyError) {
                            { Text(stringResource(R.string.gateway_monthly_limit_error)) }
                        } else null,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        placeholder = { Text(stringResource(R.string.gateway_monthly_limit_hint)) }
                    )
                }

                // Per-Key Daily Request Limit
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.gateway_key_daily_limit_label),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val parsedDaily = dailyLimitText.trim().toIntOrNull() ?: 0
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DAILY_LIMIT_PRESETS.forEach { preset ->
                            val chipLabel = if (preset == 0) {
                                stringResource(R.string.gateway_daily_cap_unlimited)
                            } else {
                                "${formatCompactLimit(preset)}/d"
                            }
                            FilterChip(
                                selected = parsedDaily == preset,
                                onClick = {
                                    dailyLimitText = preset.toString()
                                    dailyError = false
                                },
                                label = { Text(chipLabel, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AccentBlue.copy(alpha = 0.16f),
                                    selectedLabelColor = AccentBlue
                                ),
                                modifier = Modifier.testTag("gateway_edit_daily_preset_$preset")
                            )
                        }
                    }
                    OutlinedTextField(
                        value = dailyLimitText,
                        onValueChange = { raw ->
                            dailyLimitText = raw.filter { it.isDigit() }.take(7)
                            dailyError = false
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("gateway_edit_daily_limit_input"),
                        singleLine = true,
                        isError = dailyError,
                        supportingText = if (dailyError) {
                            { Text(stringResource(R.string.gateway_key_daily_limit_error)) }
                        } else null,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        placeholder = { Text(stringResource(R.string.gateway_key_daily_limit_hint)) }
                    )
                }

                // Priority
                OutlinedTextField(
                    value = priorityText,
                    onValueChange = { raw ->
                        priorityText = raw.filter { it.isDigit() }.take(3)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gateway_edit_priority_input"),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text(stringResource(R.string.gateway_priority_label)) }
                )

                // Per-Key Capability Scopes
                GatewayKeyScopeSelectorSection(
                    provider = provider,
                    enabledCapabilities = automation.enabledCapabilities,
                    onEnabledCapabilitiesChange = { nextCaps ->
                        automation = automation.copy(enabledCapabilities = nextCaps)
                    }
                )

                // Renewal Period & Auto-Reactivation Schedule
                GatewayKeyRenewalScheduleSection(
                    draft = automation,
                    onChange = { automation = it }
                )

                // Waiting / Archive Queue & Auto-Unarchive Triggers
                GatewayKeyArchiveAutomationSection(
                    isAddMode = false,
                    draft = automation,
                    onChange = { automation = it }
                )

                saveError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusAmber
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                // Quick Actions inside Edit Sheet (keeps main cards airy & uncluttered)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.gateway_edit_quick_actions),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    AnimatedVisibility(visible = !syncFeedbackText.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = StatusGreen.copy(alpha = 0.10f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = syncFeedbackText.orEmpty(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (slot.provider.supportsZeroCreditSync) {
                            OutlinedButton(
                                onClick = onSyncBalance,
                                enabled = !isSyncingBalance,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("gateway_edit_sync_btn")
                            ) {
                                if (isSyncingBalance) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(17.dp))
                                }
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.gateway_sync_quotas_btn),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = onResetUsage,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("gateway_edit_reset_btn")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.gateway_key_action_reset),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            onToggleArchive()
                            dismiss()
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("gateway_edit_archive_btn")
                    ) {
                        Icon(
                            imageVector = if (slot.isArchived) Icons.Default.Unarchive else Icons.Default.Archive,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                if (slot.isArchived) R.string.gateway_key_action_unarchive
                                else R.string.gateway_key_action_archive
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    TextButton(
                        onClick = onDelete,
                        colors = ButtonDefaults.textButtonColors(contentColor = StatusRed),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("gateway_edit_delete_btn")
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.gateway_key_cd_delete), fontWeight = FontWeight.Medium)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = dismiss,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text(stringResource(R.string.gateway_action_cancel))
                }
                Button(
                    onClick = {
                        val lim = monthlyLimitText.trim().toIntOrNull()
                        if (lim == null || lim !in 1..10_000_000) {
                            monthlyError = true
                            return@Button
                        }
                        val daily = if (dailyLimitText.isBlank()) 0 else dailyLimitText.trim().toIntOrNull()
                        if (daily == null || daily !in 0..1_000_000) {
                            dailyError = true
                            return@Button
                        }
                        val prio = (priorityText.trim().toIntOrNull() ?: 0).coerceIn(0, 100)
                        val err = onSave(
                            label.trim().ifBlank { slot.label },
                            provider,
                            if (provider == GatewayProviderId.CUSTOM) customBaseUrl.trim().ifBlank { null } else null,
                            lim,
                            daily,
                            prio,
                            automation
                        )
                        if (err != null) {
                            saveError = err
                        } else {
                            dismiss()
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                    modifier = Modifier
                        .weight(1.4f)
                        .height(48.dp)
                        .testTag("gateway_edit_save_button")
                ) {
                    Text(stringResource(R.string.gateway_action_save), fontWeight = FontWeight.SemiBold)
                }
            }
            }
        }
    }
}
