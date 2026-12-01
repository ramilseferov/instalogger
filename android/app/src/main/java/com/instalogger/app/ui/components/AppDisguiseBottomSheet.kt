package com.instalogger.app.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pin
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.ui.animation.bouncyClickable
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.util.AppDisguiseManager
import com.instalogger.app.util.AppDisguisePreset
import com.instalogger.app.util.LanguageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AppDisguiseBottomSheet(
    onDismissRequest: () -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as InstaLoggerApp
    val settingsManager = app.settingsManager
    val appLockManager = app.appLockManager
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val savedPreset by settingsManager.activeDisguisePreset.collectAsStateWithLifecycle()
    val savedCustomName by settingsManager.customRecentsName.collectAsStateWithLifecycle()
    val isCalcVaultEnabled by appLockManager.isCalculatorVaultEnabled.collectAsStateWithLifecycle()
    val hasCalcPin by appLockManager.hasCalculatorPin.collectAsStateWithLifecycle()
    val isCalcAutoUnlock by appLockManager.isCalculatorAutoUnlock.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
    var pendingPreset by remember(savedPreset) { mutableStateOf(savedPreset) }
    var customNameInput by remember(savedCustomName) { mutableStateOf(savedCustomName) }
    var pickedPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var showCalcPinDialog by remember { mutableStateOf(false) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            pickedPhotoUri = uri
        }
    }

    val appliedMsg = stringResource(R.string.disguise_applied_toast)
    val shortcutAddedMsg = stringResource(R.string.disguise_shortcut_pinned_toast)
    val shortcutUnsupportedMsg = stringResource(R.string.disguise_shortcut_unsupported_toast)
    val recentsSavedMsg = stringResource(R.string.disguise_recents_saved_toast)
    val calcPinSavedMsg = stringResource(R.string.disguise_calc_pin_saved_toast)

    val maxSheetHeight = rememberUniformSheetMaxHeight()

    AppModalBottomSheet(
        onDismissRequest = onDismissRequest,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = UniformSheetShape
    ) { dismissSheet ->
        LanguageManager.ProvideLocalizedContext {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(ShapeTokens.SmallShape)
                                .background(AccentBlue.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Apps,
                                contentDescription = null,
                                tint = AccentBlue,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column {
                            Text(
                                text = stringResource(R.string.disguise_sheet_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.disguise_sheet_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    SheetCloseButton(
                        onClick = dismissSheet,
                        contentDescription = stringResource(R.string.action_close)
                    )
                }

                SlidingPillTabRow(
                    tabs = listOf(
                        TabItem(
                            title = stringResource(R.string.disguise_tab_presets),
                            icon = Icons.Rounded.Apps
                        ),
                        TabItem(
                            title = stringResource(R.string.disguise_tab_custom),
                            icon = Icons.Rounded.Edit
                        )
                    ),
                    selectedIndex = selectedTab,
                    onTabSelected = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        selectedTab = it
                    }
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 500.dp)
                        .verticalScroll(rememberScrollState())
                        .animateContentSize(spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    AnimatedContent(
                        targetState = selectedTab,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                        label = "disguise_tab_content"
                    ) { tab ->
                        if (tab == 0) {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                // Live Home-Screen Preview Card
                                HomeScreenPreviewStage(
                                    preset = pendingPreset,
                                    customLabel = null,
                                    customPhotoUri = null,
                                    isApplied = pendingPreset == savedPreset
                                )

                                // 3-Column Icon Preset Grid
                                DisguiseSectionBox {
                                    Text(
                                        text = stringResource(R.string.disguise_choose_icon_label),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))

                                    val rows = remember { AppDisguisePreset.entries.chunked(3) }
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        rows.forEach { rowItems ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                rowItems.forEach { preset ->
                                                    DisguisePresetTile(
                                                        preset = preset,
                                                        isSelected = pendingPreset == preset,
                                                        isActive = savedPreset == preset,
                                                        onClick = {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            pendingPreset = preset
                                                        },
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                }
                                                repeat(3 - rowItems.size) {
                                                    Spacer(modifier = Modifier.weight(1f))
                                                }
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(14.dp))

                                    Button(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            val ok = AppDisguiseManager.applyLauncherPreset(context, pendingPreset)
                                            if (ok) {
                                                settingsManager.setActiveDisguisePreset(pendingPreset)
                                                context.findParentActivity()?.let { act ->
                                                    AppDisguiseManager.applyRecentsTaskDescription(
                                                        act,
                                                        pendingPreset,
                                                        savedCustomName.takeIf { it.isNotBlank() }
                                                    )
                                                }
                                                Toast.makeText(context, appliedMsg, Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        enabled = pendingPreset != savedPreset,
                                        shape = ShapeTokens.MediumShape,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("disguise_apply_preset_btn")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = if (pendingPreset == savedPreset) {
                                                stringResource(R.string.disguise_active_btn_label)
                                            } else {
                                                stringResource(R.string.disguise_apply_btn_label)
                                            },
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = stringResource(R.string.disguise_launcher_refresh_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        lineHeight = 16.sp
                                    )
                                }

                                // Calculator Vault Card
                                DisguiseSectionBox {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(ShapeTokens.SmallShape)
                                                .background(StatusAmber.copy(alpha = 0.16f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Calculate,
                                                contentDescription = null,
                                                tint = StatusAmber,
                                                modifier = Modifier.size(21.dp)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = stringResource(R.string.disguise_calc_vault_title),
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = stringResource(R.string.disguise_calc_vault_desc),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Switch(
                                            checked = isCalcVaultEnabled,
                                            onCheckedChange = { enable ->
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                if (enable) {
                                                    if (hasCalcPin) {
                                                        appLockManager.setCalculatorVaultEnabled(true)
                                                    } else {
                                                        showCalcPinDialog = true
                                                    }
                                                } else {
                                                    appLockManager.setCalculatorVaultEnabled(false)
                                                }
                                            },
                                            modifier = Modifier.testTag("disguise_calc_vault_switch")
                                        )
                                    }

                                    AnimatedVisibility(
                                        visible = isCalcVaultEnabled || pendingPreset == AppDisguisePreset.CALCULATOR,
                                        enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(180)),
                                        exit = shrinkVertically(tween(180)) + fadeOut(tween(120))
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(top = 12.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            HorizontalDivider(
                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                            )

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(ShapeTokens.SmallShape)
                                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f))
                                                    .bouncyClickable(pressScale = 0.97f) {
                                                        showCalcPinDialog = true
                                                    }
                                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Pin,
                                                        contentDescription = null,
                                                        tint = AccentBlue,
                                                        modifier = Modifier.size(19.dp)
                                                    )
                                                    Column {
                                                        Text(
                                                            text = if (hasCalcPin) {
                                                                stringResource(R.string.disguise_calc_change_code)
                                                            } else {
                                                                stringResource(R.string.disguise_calc_set_code)
                                                            },
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.onSurface
                                                        )
                                                        Text(
                                                            text = stringResource(R.string.disguise_calc_code_hint),
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                                Icon(
                                                    imageVector = Icons.Rounded.Lock,
                                                    contentDescription = null,
                                                    tint = if (hasCalcPin) StatusGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }

                                            if (isCalcVaultEnabled) {
                                                SettingSwitchRow(
                                                    title = stringResource(R.string.disguise_calc_auto_unlock_title),
                                                    description = stringResource(R.string.disguise_calc_auto_unlock_desc),
                                                    checked = isCalcAutoUnlock,
                                                    onCheckedChange = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        appLockManager.setCalculatorAutoUnlock(it)
                                                    }
                                                )

                                                FilledTonalButton(
                                                    onClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        dismissSheet()
                                                        appLockManager.lockCalculatorVaultNow()
                                                    },
                                                    shape = ShapeTokens.MediumShape,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(min = 46.dp)
                                                        .testTag("disguise_test_calculator_btn")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.PlayArrow,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = stringResource(R.string.disguise_calc_test_btn),
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            // Tab 2: Custom Name & Custom Image Shortcut
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                HomeScreenPreviewStage(
                                    preset = pendingPreset,
                                    customLabel = customNameInput.trim().ifBlank { null },
                                    customPhotoUri = pickedPhotoUri,
                                    isApplied = false
                                )

                                DisguiseSectionBox {
                                    Text(
                                        text = stringResource(R.string.disguise_custom_name_label),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = customNameInput,
                                        onValueChange = { if (it.length <= 28) customNameInput = it },
                                        placeholder = { Text(stringResource(R.string.disguise_custom_name_placeholder)) },
                                        singleLine = true,
                                        shape = ShapeTokens.MediumShape,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("disguise_custom_name_input")
                                    )

                                    Spacer(modifier = Modifier.height(14.dp))

                                    Text(
                                        text = stringResource(R.string.disguise_custom_icon_label),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        FilledTonalButton(
                                            onClick = {
                                                photoPicker.launch(
                                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                                )
                                            },
                                            shape = ShapeTokens.MediumShape,
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("disguise_pick_photo_btn")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Image,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = stringResource(R.string.disguise_pick_from_gallery),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }

                                        if (pickedPhotoUri != null) {
                                            OutlinedButton(
                                                onClick = { pickedPhotoUri = null },
                                                shape = ShapeTokens.MediumShape,
                                                modifier = Modifier.heightIn(min = 48.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = stringResource(R.string.action_close),
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(14.dp))

                                    // Apply custom label to Android Recents screen
                                    OutlinedButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            settingsManager.setCustomRecentsName(customNameInput)
                                            context.findParentActivity()?.let { act ->
                                                AppDisguiseManager.applyRecentsTaskDescription(
                                                    act,
                                                    savedPreset,
                                                    customNameInput.trim().ifBlank { null }
                                                )
                                            }
                                            Toast.makeText(context, recentsSavedMsg, Toast.LENGTH_SHORT).show()
                                        },
                                        shape = ShapeTokens.MediumShape,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.disguise_save_recents_name_btn),
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 2,
                                            textAlign = TextAlign.Center
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))

                                    // Pin custom-named, custom-icon home screen shortcut
                                    Button(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            scope.launch {
                                                val supported = AppDisguiseManager.canPinHomeShortcuts(context)
                                                if (!supported) {
                                                    Toast.makeText(context, shortcutUnsupportedMsg, Toast.LENGTH_SHORT).show()
                                                    return@launch
                                                }
                                                val ok = withContext(Dispatchers.IO) {
                                                    AppDisguiseManager.pinCustomHomeShortcut(
                                                        context = context,
                                                        label = customNameInput,
                                                        customImageUri = pickedPhotoUri,
                                                        fallbackPreset = pendingPreset
                                                    )
                                                }
                                                Toast.makeText(
                                                    context,
                                                    if (ok) shortcutAddedMsg else shortcutUnsupportedMsg,
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        },
                                        shape = ShapeTokens.MediumShape,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("disguise_pin_shortcut_btn")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.AddToHomeScreen,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = stringResource(R.string.disguise_pin_shortcut_btn),
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 2,
                                            textAlign = TextAlign.Center
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = stringResource(R.string.disguise_custom_shortcut_note),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        lineHeight = 16.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCalcPinDialog) {
        CalculatorPinSetupDialog(
            onDismiss = { showCalcPinDialog = false },
            onSavePin = { code ->
                appLockManager.setCalculatorPin(code)
                showCalcPinDialog = false
                Toast.makeText(context, calcPinSavedMsg, Toast.LENGTH_SHORT).show()
            }
        )
    }
}

@Composable
private fun HomeScreenPreviewStage(
    preset: AppDisguisePreset,
    customLabel: String?,
    customPhotoUri: Uri?,
    isApplied: Boolean
) {
    val resolvedName = customLabel ?: stringResource(preset.labelRes)
    Surface(
        shape = ShapeTokens.LargeShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
                            MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.9f)
                        )
                    )
                )
                .padding(vertical = 18.dp, horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            if (isApplied) {
                Surface(
                    shape = ShapeTokens.PillShape,
                    color = StatusGreen.copy(alpha = 0.14f),
                    border = BorderStroke(0.75.dp, StatusGreen.copy(alpha = 0.35f)),
                    modifier = Modifier.align(Alignment.TopEnd)
                ) {
                    Text(
                        text = stringResource(R.string.disguise_active_badge),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = StatusGreen,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }

            AnimatedContent(
                targetState = Triple(preset, resolvedName, customPhotoUri),
                transitionSpec = {
                    (fadeIn(tween(200)) + scaleIn(initialScale = 0.9f, animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)))
                        .togetherWith(fadeOut(tween(120)) + scaleOut(targetScale = 0.94f, animationSpec = tween(120)))
                },
                label = "disguise_preview_anim"
            ) { (p, label, photoUri) ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (photoUri != null) {
                        AsyncImage(
                            model = photoUri,
                            contentDescription = label,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                        )
                    } else {
                        DisguiseIconBadge(preset = p, size = 64.dp)
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun DisguisePresetTile(
    preset: AppDisguisePreset,
    isSelected: Boolean,
    isActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scale by animateFloatAsState(
        targetValue = if (isSelected) 1.0f else 0.96f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "preset_tile_scale"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            isSelected -> AccentBlue
            isActive -> StatusGreen.copy(alpha = 0.6f)
            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        },
        animationSpec = tween(180),
        label = "preset_tile_border"
    )
    val bgColor by animateColorAsState(
        targetValue = if (isSelected) {
            AccentBlue.copy(alpha = 0.11f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(180),
        label = "preset_tile_bg"
    )

    val shape = ShapeTokens.MediumShape
    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .clickable(onClick = onClick)
            .testTag("disguise_preset_${preset.key}"),
        shape = shape,
        color = bgColor,
        border = BorderStroke(if (isSelected) 1.5.dp else 0.75.dp, borderColor)
    ) {
        Box(modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp)) {
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(AccentBlue),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DisguiseIconBadge(preset = preset, size = 48.dp)
                Text(
                    text = stringResource(preset.labelRes),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun DisguiseIconBadge(
    preset: AppDisguisePreset,
    size: Dp,
    modifier: Modifier = Modifier
) {
    val corner = RoundedCornerShape((size.value * 0.24f).dp)
    Box(
        modifier = modifier
            .size(size)
            .clip(corner)
            .background(
                if (preset == AppDisguisePreset.DEFAULT) MaterialTheme.colorScheme.surfaceContainerHighest
                else Color.Transparent
            )
            .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), corner),
        contentAlignment = Alignment.Center
    ) {
        if (preset.bgDrawableRes != null) {
            Image(
                painter = painterResource(preset.bgDrawableRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        if (preset.fgDrawableRes != null) {
            val fgPadding = if (preset == AppDisguisePreset.DEFAULT) (size.value * 0.16f).dp else 0.dp
            Image(
                painter = painterResource(preset.fgDrawableRes),
                contentDescription = stringResource(preset.labelRes),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(fgPadding)
            )
        }
    }
}

@Composable
private fun CalculatorPinSetupDialog(
    onDismiss: () -> Unit,
    onSavePin: (String) -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var errorRes by remember { mutableStateOf<Int?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.disguise_calc_pin_dialog_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.disguise_calc_pin_dialog_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = pin,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(8)
                        pin = digits
                        errorRes = null
                    },
                    label = { Text(stringResource(R.string.disguise_calc_pin_field_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    shape = ShapeTokens.SmallShape,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(8)
                        confirmPin = digits
                        errorRes = null
                    },
                    label = { Text(stringResource(R.string.disguise_calc_pin_confirm_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    shape = ShapeTokens.SmallShape,
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorRes != null) {
                    Text(
                        text = stringResource(errorRes!!),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when {
                        pin.length < 4 -> errorRes = R.string.disguise_calc_pin_err_short
                        pin != confirmPin -> errorRes = R.string.disguise_calc_pin_err_mismatch
                        else -> onSavePin(pin)
                    }
                }
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun DisguiseSectionBox(
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ShapeTokens.LargeShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            content = content
        )
    }
}

private fun Context.findParentActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return ctx as? Activity
}
