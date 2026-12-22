/*
 * Copyright (C) 2024 The Android Open Source Project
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

package com.android.systemui.volume.dialog.sliders.ui

import android.view.View
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.compose.theme.PlatformTheme
import com.android.systemui.common.ui.compose.Icon
import com.android.systemui.haptics.slider.SliderHapticFeedbackFilter
import com.android.systemui.haptics.slider.compose.ui.SliderHapticsViewModel
import com.android.systemui.res.R
import com.android.systemui.volume.dialog.domain.interactor.ExpandedAudioTileDetailsFeatureInteractor
import com.android.systemui.volume.dialog.sliders.dagger.VolumeDialogSliderScope
import com.android.systemui.volume.dialog.sliders.ui.compose.SliderTrack
import com.android.systemui.volume.dialog.sliders.ui.compose.VolumeFillIconSize
import com.android.systemui.volume.dialog.sliders.ui.compose.VolumeFillTrack
import com.android.systemui.volume.dialog.sliders.ui.viewmodel.VolumeDialogOverscrollViewModel
import com.android.systemui.volume.dialog.sliders.ui.viewmodel.VolumeDialogSliderViewModel
import com.android.systemui.volume.haptics.ui.VolumeHapticsConfigsProvider
import com.android.systemui.volume.ui.compose.slider.AccessibilityParams
import com.android.systemui.volume.ui.compose.slider.Haptics
import com.android.systemui.volume.ui.compose.slider.Slider
import com.android.systemui.volume.dialog.ui.view.VolumeSlidersPanel
import javax.inject.Inject
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

@VolumeDialogSliderScope
class VolumeDialogSliderViewBinder
@Inject
constructor(
    private val viewModel: VolumeDialogSliderViewModel,
    private val overscrollViewModel: VolumeDialogOverscrollViewModel,
    private val hapticsViewModelFactory: SliderHapticsViewModel.Factory,
    private val expandedAudioTileDetailsFeatureInteractor: ExpandedAudioTileDetailsFeatureInteractor,
) {
    fun bind(view: View) {
        // Use horizontal volume dialog if the audio tile details view is enabled
        val isVolumeDialogVertical = !expandedAudioTileDetailsFeatureInteractor.isEnabled()
        val sliderComposeViewId =
            if (isVolumeDialogVertical) {
                R.id.volume_dialog_slider
            } else {
                R.id.volume_dialog_slider_horizontal
            }
        val sliderComposeView: ComposeView = view.requireViewById(sliderComposeViewId)
        // P404: The icon of the main slider fades out as it narrows to the compact bar
        val compactness =
            (view.parent as? VolumeSlidersPanel)
                ?.takeIf { it.sliders.firstOrNull() === view }
                ?.mainSliderCompactness
        sliderComposeView.setContent {
            PlatformTheme {
                // Outlives the slider, so that the fill moves on from the slider of the last page
                val shownFraction = remember { ShownFraction() }
                key(viewModel) {
                    VolumeDialogSlider(
                        viewModel = viewModel,
                        overscrollViewModel = overscrollViewModel,
                        hapticsViewModelFactory = hapticsViewModelFactory,
                        isVolumeDialogVertical = isVolumeDialogVertical,
                        shownFraction = shownFraction,
                        iconAlpha = {
                            (1f - 3f * (compactness?.floatValue ?: 0f)).coerceIn(0f, 1f)
                        },
                    )
                }
            }
        }
    }
}

/** The part of the track the fill covered in the last frame. */
private class ShownFraction(var value: Float = Float.NaN)

private val AppIconSize = 28.dp
private val PageEasing = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1f)
private const val LEVEL_CHANGE_MILLIS = 300
private val LevelChangeEasing = CubicBezierEasing(0.17f, 0.17f, 0f, 1f)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun VolumeDialogSlider(
    viewModel: VolumeDialogSliderViewModel,
    overscrollViewModel: VolumeDialogOverscrollViewModel,
    hapticsViewModelFactory: SliderHapticsViewModel.Factory,
    isVolumeDialogVertical: Boolean,
    shownFraction: ShownFraction,
    iconAlpha: () -> Float,
    modifier: Modifier = Modifier,
    dimensions: VolumeSliderDimensions =
        if (isVolumeDialogVertical) {
            VolumeSliderDimensions.Vertical
        } else {
            VolumeSliderDimensions.Horizontal
        },
) {
    val colors =
        if (isVolumeDialogVertical) {
            SliderDefaults.colors(
                activeTickColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                disabledActiveTickColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                disabledInactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            )
        } else {
            SliderDefaults.colors(
                activeTickColor = MaterialTheme.colorScheme.onPrimary,
                inactiveTickColor = MaterialTheme.colorScheme.onSurface,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                disabledActiveTickColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                disabledInactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            )
        }
    val collectedSliderStateModel by viewModel.state.collectAsStateWithLifecycle(null)
    val sliderStateModel = collectedSliderStateModel ?: return
    val interactionSource = remember { MutableInteractionSource() }

    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect {
            when (it) {
                is DragInteraction.Start -> viewModel.onSliderDragStarted()
                is DragInteraction.Cancel -> viewModel.onSliderDragFinished()
                is DragInteraction.Stop -> viewModel.onSliderDragFinished()
            }
        }
    }

    // Set while measuring the slider, before its track is measured
    val sliderHeight = remember { intArrayOf(0) }
    val startFraction = remember { shownFraction.value }
    val pageProgress = remember { Animatable(if (startFraction.isNaN()) 1f else 0f) }
    LaunchedEffect(pageProgress) { pageProgress.animateTo(1f, tween(300, easing = PageEasing)) }

    Slider(
        value = sliderStateModel.value,
        valueRange = sliderStateModel.valueRange,
        onValueChanged = { value ->
            overscrollViewModel.setSlider(
                value = value,
                min = sliderStateModel.valueRange.start,
                max = sliderStateModel.valueRange.endInclusive,
            )
            viewModel.setStreamVolume(value, true)
        },
        onValueChangeFinished = { viewModel.onSliderChangeFinished(it) },
        isEnabled = !sliderStateModel.isDisabled,
        isReverseDirection = isVolumeDialogVertical,
        isVertical = isVolumeDialogVertical,
        // P404: Moves from where it is, also when the compact bar opens under a drag
        isRelativeDrag = isVolumeDialogVertical,
        // P404: Glides to levels set from elsewhere, such as the ringer going to vibrate
        animationSpec = tween(LEVEL_CHANGE_MILLIS, easing = LevelChangeEasing),
        colors = colors,
        interactionSource = interactionSource,
        haptics =
            Haptics.Enabled(
                hapticsViewModelFactory = hapticsViewModelFactory,
                hapticConfigs =
                    VolumeHapticsConfigsProvider.continuousConfigs(SliderHapticFeedbackFilter()),
                orientation =
                    if (isVolumeDialogVertical) {
                        Orientation.Vertical
                    } else {
                        Orientation.Horizontal
                    },
            ),
        stepDistance = 1f,
        track = { sliderState ->
            if (isVolumeDialogVertical) {
                VolumeFillTrack(
                    fraction = {
                        val fraction = sliderState.coercedValueAsFraction
                        val progress = pageProgress.value
                        val shown =
                            if (progress == 1f) fraction
                            else lerp(startFraction, fraction, progress)
                        shownFraction.value = shown
                        shown
                    },
                    sliderHeight = { sliderHeight[0] },
                    isEnabled = !sliderStateModel.isDisabled,
                    iconAlpha = iconAlpha,
                ) { tint ->
                    if (sliderStateModel.isAppVolume) {
                        val sizePx = with(LocalDensity.current) { AppIconSize.roundToPx() }
                        val bitmap =
                            remember(sliderStateModel.icon) {
                                sliderStateModel.icon.drawable
                                    .toBitmap(width = sizePx, height = sizePx)
                                    .asImageBitmap()
                            }
                        Image(bitmap, contentDescription = null, Modifier.size(AppIconSize))
                    } else {
                        Icon(
                            icon = sliderStateModel.icon,
                            tint = tint,
                            modifier = Modifier.size(VolumeFillIconSize),
                        )
                    }
                }
                return@Slider
            }
            SliderTrack(
                sliderState = sliderState,
                colors = colors,
                isEnabled = !sliderStateModel.isDisabled,
                isVertical = isVolumeDialogVertical,
                isReverseDirection = isVolumeDialogVertical,
                trackSize = dimensions.trackSize,
                trackCornerSize = dimensions.trackCornerSize,
                icon = {
                    if (sliderStateModel.isAppVolume) {
                        val density = LocalDensity.current
                        val bitmap =
                            remember(sliderStateModel.icon, dimensions.iconSize) {
                                runCatching {
                                    val sizePx = with(density) { dimensions.iconSize.roundToPx() }
                                    sliderStateModel.icon.drawable
                                        .toBitmap(width = sizePx, height = sizePx)
                                        .asImageBitmap()
                                }
                                    .getOrNull()
                            }
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = null,
                                modifier = Modifier.size(dimensions.iconSize),
                            )
                        } else {
                            Icon(
                                icon = sliderStateModel.icon,
                                tint = null,
                                modifier = Modifier.size(dimensions.iconSize),
                            )
                        }
                    } else {
                        Icon(
                            icon = sliderStateModel.icon,
                            tint = null,
                            modifier = Modifier.size(dimensions.iconSize),
                        )
                    }
                },
            )
        },
        thumb = { _, _ ->
            if (isVolumeDialogVertical) {
                // No height, so that the edge of the fill is right below the finger
                Box(Modifier.fillMaxWidth())
            } else {
                Box(modifier = Modifier.size(dimensions.trackSize))
            }
        },
        accessibilityParams = AccessibilityParams(contentDescription = sliderStateModel.label),
        modifier =
            modifier
                .layout { measurable, constraints ->
                    sliderHeight[0] = constraints.maxHeight
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
                .pointerInput(Unit) {
                    coroutineScope {
                        val currentContext = currentCoroutineContext()
                        awaitPointerEventScope {
                            while (currentContext.isActive) {
                                viewModel.onTouchEvent(awaitPointerEvent())
                            }
                        }
                    }
                },
    )
}

data class VolumeSliderDimensions(
    val iconSize: Dp,
    val thumbHeight: Dp = iconSize * 2f,
    val thumbWidth: Dp = iconSize * 2f,
    val trackSize: Dp = iconSize * 2f,
    val trackCornerSize: Dp = trackSize * (34f / 49f),
) {
    companion object {
        val Vertical =
            VolumeSliderDimensions(
                iconSize = 20.dp,
                thumbWidth = 40.dp,
                thumbHeight = 40.dp,
                trackSize = 40.dp,
            )

        val Horizontal =
            VolumeSliderDimensions(
                iconSize = 24.dp,
                thumbHeight = 48.dp,
                thumbWidth = 48.dp,
                trackSize = 48.dp,
            )
    }
}
