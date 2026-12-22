/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.volume.dialog.sliders.ui.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.android.systemui.qs.fresh.FreshBrightnessFill
import com.android.systemui.qs.fresh.FreshBrightnessIcon
import com.android.systemui.res.R

/** Size of the stream icons. */
val VolumeFillIconSize = 22.dp

/**
 * A vertical fill with a straight edge, clipped by the rounded track. The glass of the track is the
 * background of the hosting view. [fraction] is only read while drawing.
 *
 * Material shortens the track by its minimum thumb height, even for an empty thumb. [sliderHeight]
 * is the height of the whole slider, which the track takes back.
 *
 * [icon] rests near the bottom. Its tint is dark over the fill, and changes to the colour for glass
 * as the fill drops below it. [iconAlpha] is only read while drawing.
 */
@Composable
fun VolumeFillTrack(
    fraction: () -> Float,
    sliderHeight: () -> Int,
    isEnabled: Boolean,
    modifier: Modifier = Modifier,
    iconAlpha: () -> Float = { 1f },
    icon: @Composable (tint: () -> Color) -> Unit,
) {
    val onGlass = colorResource(R.color.volume_dialog_on_glass)
    val fill = if (isEnabled) FreshBrightnessFill else FreshBrightnessFill.copy(alpha = .4f)
    val iconSlotSize = dimensionResource(R.dimen.volume_dialog_panel_slider_width)
    val iconSizePx = with(LocalDensity.current) { VolumeFillIconSize.toPx() }
    val iconBottomPx = with(LocalDensity.current) { (iconSlotSize - VolumeFillIconSize).toPx() / 2 }
    var height by remember { mutableIntStateOf(0) }

    Box(
        modifier
            .layout { measurable, constraints ->
                val fullHeight = sliderHeight()
                val placeable =
                    measurable.measure(Constraints.fixed(constraints.maxWidth, fullHeight))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.place(0, (constraints.maxHeight - fullHeight) / 2)
                }
            }
            .onSizeChanged { height = it.height }
            .clip(RoundedCornerShape(dimensionResource(R.dimen.volume_dialog_panel_slider_radius)))
            .drawBehind {
                val fillHeight = size.height * fraction()
                drawRect(
                    fill,
                    topLeft = Offset(0f, size.height - fillHeight),
                    size = Size(size.width, fillHeight),
                )
            }
    ) {
        Box(
            Modifier.align(Alignment.BottomCenter).size(iconSlotSize).graphicsLayer {
                alpha = iconAlpha()
            },
            contentAlignment = Alignment.Center,
        ) {
            icon {
                val covered = (fraction() * height - iconBottomPx) / iconSizePx
                lerp(onGlass, FreshBrightnessIcon, covered.coerceIn(0f, 1f))
            }
        }
    }
}
