package com.greeac.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs

/**
 * Samsung-clock style wheel: scroll vertically, snaps to an item, center item is the value.
 * No keyboard involved.
 */
@Composable
fun WheelPicker(
    count: Int,
    selected: Int,
    label: (Int) -> String,
    onSelect: (Int) -> Unit,
    width: Dp = 84.dp,
    itemHeight: Dp = 48.dp,
) {
    val haptics = LocalHapticFeedback.current
    // Long virtual list so the wheel loops; start in the middle at the selected value.
    val loops = 200
    val total = count * loops
    val start = (loops / 2) * count + selected
    val state = rememberLazyListState(initialFirstVisibleItemIndex = start - 1)
    val center by remember { derivedStateOf { state.firstVisibleItemIndex + 1 } }

    LaunchedEffect(state) {
        snapshotFlow { state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset > 0) 1 else 0 }
            .distinctUntilChanged()
            .collect {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                onSelect((it + 1) % count)
            }
    }

    Box(Modifier.width(width).height(itemHeight * 3), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(itemHeight)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
        )
        LazyColumn(
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state),
            modifier = Modifier.fillMaxWidth().height(itemHeight * 3),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items(total) { index ->
                val distance = abs(index - center)
                Box(Modifier.height(itemHeight).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        label(index % count),
                        fontSize = if (distance == 0) 34.sp else 26.sp,
                        fontWeight = if (distance == 0) FontWeight.Medium else FontWeight.Light,
                        modifier = Modifier.graphicsLayer { alpha = if (distance == 0) 1f else 0.35f },
                    )
                }
            }
        }
    }
}
