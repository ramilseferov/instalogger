package com.instalogger.app.ui.components

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity

/**
 * Creates a ModalBottomSheet [SheetState] that opens fully expanded and blocks
 * accidental swipe-down-to-dismiss gestures while scrolling or dragging inside menus.
 * Users can still intentionally close sheets via the Close button, Back key, or scrim tap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberLockedModalBottomSheetState(): SheetState =
    rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue -> targetValue != SheetValue.Hidden }
    )

/**
 * Absorbs unconsumed vertical post-scroll and post-fling deltas inside a ModalBottomSheet
 * so scrolling up to the top of a list/form never pulls or rubber-bands the sheet downward.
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
    this.nestedScroll(absorber)
}
