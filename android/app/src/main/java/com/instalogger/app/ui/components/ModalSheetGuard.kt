package com.instalogger.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.instalogger.app.ui.theme.StatusRed
import kotlinx.coroutines.launch

val UniformSheetShape: Shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberSmoothSheetState(): SheetState =
    rememberModalBottomSheetState(skipPartiallyExpanded = true)

@Composable
fun rememberUniformSheetMaxHeight(): Dp =
    (LocalConfiguration.current.screenHeightDp * 0.84f).dp

fun Modifier.uniformModalSheetModifier(): Modifier =
    this
        .statusBarsPadding()
        .displayCutoutPadding()
        .padding(top = 12.dp)

/**
 * Isolated bottom sheet container where vertical scroll gestures inside the body
 * can never pull or dismiss the sheet. Dismissal is exclusively triggered by:
 * - Dragging the dedicated top grabber strip downward past the threshold
 * - Tapping the translucent backdrop scrim
 * - Pressing system Back or the sheet close button
 */
@Composable
fun AppModalBottomSheet(
    onDismissRequest: () -> Unit,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    shape: Shape = UniformSheetShape,
    content: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 112.dp.toPx() }
    val dismissVelocityPx = with(density) { 900.dp.toPx() }
    val defaultHeightPx = with(density) { 560.dp.toPx() }

    var sheetHeightPx by remember { mutableFloatStateOf(defaultHeightPx) }
    var isDismissing by remember { mutableStateOf(false) }

    // 0f = fully visible at rest, 1f = fully off-screen below
    val hiddenProgress = remember { Animatable(1f) }
    val dragOffsetPx = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        hiddenProgress.animateTo(
            targetValue = 0f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = 440f
            )
        )
    }

    val animateDismiss: () -> Unit = remember(onDismissRequest) {
        {
            if (!isDismissing) {
                isDismissing = true
                scope.launch {
                    val currentFrac = (dragOffsetPx.value / sheetHeightPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    val startProgress = (hiddenProgress.value + currentFrac).coerceIn(0f, 1f)
                    dragOffsetPx.snapTo(0f)
                    hiddenProgress.snapTo(startProgress)
                    hiddenProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 190)
                    )
                    onDismissRequest()
                }
            }
        }
    }

    Dialog(
        onDismissRequest = animateDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler(enabled = !isDismissing) {
            animateDismiss()
        }

        val combinedFraction = (
            hiddenProgress.value + (dragOffsetPx.value / sheetHeightPx.coerceAtLeast(1f))
            ).coerceIn(0f, 1f)
        val scrimAlpha = (1f - combinedFraction) * 0.52f

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrimAlpha))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = animateDismiss
                ),
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .uniformModalSheetModifier()
                    .onSizeChanged { size ->
                        if (size.height > 0) sheetHeightPx = size.height.toFloat()
                    }
                    .graphicsLayer {
                        val slideOffset = hiddenProgress.value * sheetHeightPx.coerceAtLeast(1f)
                        translationY = (slideOffset + dragOffsetPx.value).coerceAtLeast(0f)
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    ),
                shape = shape,
                color = containerColor,
                tonalElevation = 0.dp,
                shadowElevation = 16.dp,
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f))
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SheetDragHandle(
                        modifier = Modifier.pointerInput(Unit) {
                            val tracker = VelocityTracker()
                            detectVerticalDragGestures(
                                onDragStart = {
                                    tracker.resetTracking()
                                },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    tracker.addPosition(change.uptimeMillis, change.position)
                                    val next = (dragOffsetPx.value + dragAmount).coerceAtLeast(0f)
                                    scope.launch { dragOffsetPx.snapTo(next) }
                                },
                                onDragCancel = {
                                    scope.launch {
                                        dragOffsetPx.animateTo(
                                            targetValue = 0f,
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = 500f
                                            )
                                        )
                                    }
                                },
                                onDragEnd = {
                                    val velocityY = tracker.calculateVelocity().y
                                    if (dragOffsetPx.value >= dismissThresholdPx || velocityY >= dismissVelocityPx) {
                                        animateDismiss()
                                    } else {
                                        scope.launch {
                                            dragOffsetPx.animateTo(
                                                targetValue = 0f,
                                                animationSpec = spring(
                                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                                    stiffness = 500f
                                                )
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    )

                    content(animateDismiss)
                }
            }
        }
    }
}

@Composable
fun SheetDragHandle(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(32.dp)
            .padding(top = 6.dp, bottom = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = 40.dp, height = 4.5.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f))
        )
    }
}

/**
 * Retained as a lightweight pass-through modifier for legacy sheet bodies now hosted
 * inside [AppModalBottomSheet], where body scroll gestures never affect sheet translation.
 */
fun Modifier.blockSheetScrollDismiss(): Modifier = this

@Composable
fun SheetCloseButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    isDarkOverlay: Boolean = false
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.84f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessHigh
        ),
        label = "close_btn_scale"
    )

    val idleBg = if (isDarkOverlay) {
        Color.White.copy(alpha = 0.14f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.82f)
    }
    val idleIcon = if (isDarkOverlay) {
        Color.White.copy(alpha = 0.92f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val idleBorder = if (isDarkOverlay) {
        Color.White.copy(alpha = 0.18f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }

    val containerColor by animateColorAsState(
        targetValue = if (isPressed) StatusRed.copy(alpha = if (isDarkOverlay) 0.34f else 0.18f) else idleBg,
        animationSpec = tween(durationMillis = 120),
        label = "close_btn_bg"
    )
    val iconColor by animateColorAsState(
        targetValue = if (isPressed) StatusRed else idleIcon,
        animationSpec = tween(durationMillis = 120),
        label = "close_btn_icon"
    )
    val borderColor by animateColorAsState(
        targetValue = if (isPressed) StatusRed.copy(alpha = 0.65f) else idleBorder,
        animationSpec = tween(durationMillis = 120),
        label = "close_btn_border"
    )

    Box(
        modifier = modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .size(32.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
            shape = CircleShape,
            color = containerColor,
            border = BorderStroke(0.85.dp, borderColor)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = contentDescription,
                    tint = iconColor,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
