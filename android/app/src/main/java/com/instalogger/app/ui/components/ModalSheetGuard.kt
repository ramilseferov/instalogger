package com.instalogger.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.instalogger.app.ui.theme.StatusRed

/**
 * Standard top corner shape shared across every ModalBottomSheet in InstaLogger.
 */
val UniformSheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

/**
 * Apple-style ModalBottomSheet [SheetState]:
 * - Opens cleanly to expanded state (no awkward half-height jump).
 * - Allows natural swipe-down dismissal when grabbed from the top drag handle bar.
 * - Combined with [Modifier.blockSheetScrollDismiss] on the body container so scrolling
 *   lists or dragging inside the content area NEVER accidentally dismisses the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberAppleModalBottomSheetState(): SheetState =
    rememberModalBottomSheetState(skipPartiallyExpanded = true)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberLockedModalBottomSheetState(): SheetState =
    rememberAppleModalBottomSheetState()

/**
 * Uniform maximum height across all bottom sheets so menus NEVER cover the full screen
 * and always preserve consistent Apple-style top alignment & backdrop clearance.
 */
@Composable
fun rememberUniformSheetMaxHeight(): Dp =
    (LocalConfiguration.current.screenHeightDp * 0.84f).dp

/**
 * Uniform top-clearance modifier applied to every ModalBottomSheet so none can collide
 * with the status bar or display cutout and all align identically.
 */
fun Modifier.uniformModalSheetModifier(): Modifier =
    this
        .statusBarsPadding()
        .displayCutoutPadding()
        .padding(top = 12.dp)

/**
 * Sleek Apple-style top grabber bar placed outside [blockSheetScrollDismiss].
 * Pulling down on this generous touch strip smoothly drags and dismisses the sheet.
 */
@Composable
fun SheetDragHandle(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = 38.dp, height = 4.5.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
        )
    }
}

/**
 * Guards the sheet body container below [SheetDragHandle]:
 * 1. Absorbs unconsumed vertical post-scroll/post-fling deltas from inner scrollables
 *    so scrolling up to the top of a list/form never tugs or dismisses the sheet.
 * 2. Absorbs vertical drags on static non-scrollable regions inside the body so dragging
 *    the middle of a menu never closes it (while inner scrollables still win child-first,
 *    and dragging the top [SheetDragHandle] still smoothly dismisses the sheet).
 */
fun Modifier.blockSheetScrollDismiss(): Modifier = composed {
    val absorber = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset = Offset(0f, available.y)

            override suspend fun onPostFling(
                consumed: Velocity,
                available: Velocity
            ): Velocity = Velocity(0f, available.y)
        }
    }
    val staticBodyDragState = rememberDraggableState { /* absorb vertical drag on static sheet body */ }
    this
        .nestedScroll(absorber)
        .draggable(
            orientation = Orientation.Vertical,
            state = staticBodyDragState
        )
}

/**
 * Uniform compact circular Close (`×`) button used across all bottom sheets & overlays:
 * - Compact visual size (`32.dp`) inside a clean `40.dp` hit zone (never oversized).
 * - Smooth spring scale-down + vivid red tint & soft red press halo while pressed.
 * - Crisp haptic feedback on activation.
 */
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
