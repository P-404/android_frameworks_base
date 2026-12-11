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

package com.android.systemui.brightness.ui.compose

import android.content.Context
import android.os.Vibrator
import android.view.MotionEvent
import android.widget.ImageView
import androidx.annotation.VisibleForTesting
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Icon as M3Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.app.tracing.coroutines.launchTraced as launch
import com.android.compose.lifecycle.DisposableEffectWithLifecycle
import com.android.compose.modifiers.padding
import com.android.compose.modifiers.sliderPercentage
import com.android.compose.modifiers.thenIf
import com.android.compose.theme.LocalAndroidColorScheme
import com.android.compose.ui.graphics.drawInOverlay
import com.android.systemui.biometrics.Utils.toBitmap
import com.android.systemui.brightness.domain.model.GammaBrightness
import com.android.systemui.brightness.ui.compose.InternalDimensions.SliderTrackRoundedCorner
import com.android.systemui.brightness.ui.viewmodel.BrightnessSliderViewModel
import com.android.systemui.brightness.ui.viewmodel.Drag
import com.android.systemui.common.shared.colors.SystemUISliderColors
import com.android.systemui.common.shared.model.Icon
import com.android.systemui.compose.modifiers.sysuiResTag
import com.android.systemui.haptics.slider.SeekableSliderTrackerConfig
import com.android.systemui.haptics.slider.SliderHapticFeedbackConfig
import com.android.systemui.haptics.slider.compose.ui.SliderHapticsViewModel
import com.android.systemui.lifecycle.rememberViewModel
import com.android.systemui.qs.ui.compose.borderOnFocus
import com.android.systemui.res.R
import com.android.systemui.util.policy.PolicyRestriction
import com.google.android.msdl.data.model.MSDLToken
import com.google.android.msdl.domain.MSDLPlayer

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
@VisibleForTesting
fun BrightnessSlider(
    gammaValue: Int,
    valueRange: IntRange,
    autoMode: Boolean = false,
    iconResProvider: (Float) -> Int,
    imageLoader: suspend (Int, Context) -> Icon.Loaded?,
    restriction: PolicyRestriction,
    onRestrictedClick: (PolicyRestriction.Restricted) -> Unit,
    onDrag: (Int) -> Unit,
    onStop: (Int) -> Unit,
    onIconClick: suspend () -> Unit = {},
    overriddenByAppState: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showToast: () -> Unit = {},
    hapticsViewModelFactory: SliderHapticsViewModel.Factory,
    dimensions: BrightnessSliderDimensions = BrightnessSliderDimensions.Default,
    msdlPlayer: MSDLPlayer? = null,
) {
    var value by remember(gammaValue) { mutableIntStateOf(gammaValue) }
    val animatedValue by
        animateFloatAsState(targetValue = value.toFloat(), label = "BrightnessSliderAnimatedValue")
    val floatValueRange = valueRange.first.toFloat()..valueRange.last.toFloat()
    val isRestricted = restriction is PolicyRestriction.Restricted
    val contentDescription = stringResource(R.string.accessibility_brightness)
    val interactionSource = remember { MutableInteractionSource() }
    val hapticsViewModel: SliderHapticsViewModel =
        rememberViewModel(traceName = "SliderHapticsViewModel") {
            hapticsViewModelFactory.create(
                interactionSource,
                floatValueRange,
                Orientation.Horizontal,
                SliderHapticFeedbackConfig(
                    maxVelocityToScale = 1f /* slider progress(from 0 to 1) per sec */
                ),
                SeekableSliderTrackerConfig(),
            )
        }
    val colors = SystemUISliderColors.Defaults

    // The value state is recreated every time gammaValue changes, so we recreate this derivedState
    // We have to use value as that's the value that changes when the user is dragging (gammaValue
    // is always the starting value: actual (not temporary) brightness).
    val iconRes by
        remember(gammaValue, valueRange) {
            derivedStateOf {
                val percentage =
                    (value - valueRange.first) * 100f / (valueRange.last - valueRange.first)
                iconResProvider(percentage)
            }
        }
    val context = LocalContext.current
    val painter: Painter by
        produceState<Painter>(
            initialValue = ColorPainter(Color.Transparent),
            key1 = iconRes,
            key2 = context,
        ) {
            val icon: Icon.Loaded? = imageLoader(iconRes, context)
            if (icon != null) {
                val bitmap = icon.drawable.toBitmap()?.asImageBitmap()
                if (bitmap != null) {
                    this@produceState.value = BitmapPainter(bitmap)
                }
            }
        }
    val iconColor = colors.activeTickColor
    val iconSize = dimensions.iconSize

    val hasAutoBrightness = context.resources.getBoolean(
        com.android.internal.R.bool.config_automatic_brightness_available)

    // The icon sits at the start of the track, over the active part which never gets
    // narrower than it. With auto brightness available it toggles auto brightness.
    Box(contentAlignment = Alignment.CenterStart, modifier = modifier) {
		Slider(
		    value = animatedValue,
		    valueRange = floatValueRange,
		    enabled = enabled,
		    colors = colors,
		    onValueChange = {
		        if (enabled) {
		            if (!overriddenByAppState) {
		                hapticsViewModel.onValueChange(it)
		                value = it.toInt()
		                onDrag(value)
		            }
		        }
		    },
		    onValueChangeFinished = {
		        if (enabled) {
		            if (!overriddenByAppState) {
		                hapticsViewModel.onValueChangeEnded()
		                onStop(value)
		            }
		        }
		    },
		    modifier =
		        Modifier
                    .fillMaxWidth()
		            .sysuiResTag("slider")
		            .semantics(mergeDescendants = true) {
		                this.text = AnnotatedString(contentDescription)
		            }
		            .sliderPercentage {
		                (value - valueRange.first).toFloat() / (valueRange.last - valueRange.first)
		            }
		            .thenIf(isRestricted) {
		                Modifier.clickable {
		                    if (restriction is PolicyRestriction.Restricted) {
		                        onRestrictedClick(restriction)
		                    }
		                }
		            },
		    interactionSource = interactionSource,
		    thumb = {
		        Box(modifier = Modifier.size(iconSize * 2f)) // Match trackHeight
		    },
		    track = { sliderState ->
		        val activeTrackColor = colors.activeTrackColor
		        val inactiveTrackColor = colors.inactiveTrackColor
		        val density = LocalDensity.current
		    
		        Layout(
		            modifier = Modifier
		                .fillMaxWidth()
		                .height(dimensions.trackHeight)
		                .clip(RoundedCornerShape(SliderTrackRoundedCorner)),
		            content = {
		                Box(Modifier
		                        .clip(RoundedCornerShape(SliderTrackRoundedCorner))
		                        .background(inactiveTrackColor)) // Inactive track
		                Box(Modifier
		                        .clip(RoundedCornerShape(SliderTrackRoundedCorner))
		                        .background(activeTrackColor)) // Active track
		            },
		            measurePolicy = { measurables, constraints ->
		                val thumbWidthPx = with(density) { (iconSize * 2f).width.toPx().toInt() }
		                val trackHeightPx = with(density) { dimensions.trackHeight.toPx().toInt() }
		                val width = constraints.maxWidth + thumbWidthPx

		                val trackWidth = (sliderState.coercedValueAsFraction * constraints.maxWidth).toInt()
						val activeTrackWidth = trackWidth + thumbWidthPx -
								if (trackWidth == 0) trackWidth else 0

		                val inactiveTrackPlaceable = measurables[0].measure(
		                    Constraints.fixed(width, trackHeightPx)
		                )

		                val activeTrackPlaceable = measurables[1].measure(
		                    Constraints.fixed(activeTrackWidth, trackHeightPx)
		                )

		                layout(width, trackHeightPx) {
		                    inactiveTrackPlaceable.placeRelative(0, 0)
		                    activeTrackPlaceable.placeRelative(0, 0)
		                }
		            }
		        )
		    },
		)

        if (hasAutoBrightness) {
            AutoBrightnessIcon(
                autoMode = autoMode,
                enabled = enabled,
                onIconClick = onIconClick,
                tint = iconColor,
                dimensions = dimensions,
                msdlPlayer = msdlPlayer,
            )
        } else {
            Box(
                modifier = Modifier.size(dimensions.trackHeight),
                contentAlignment = Alignment.Center,
            ) {
                M3Icon(
                    painter = painter,
                    contentDescription = null,
                    modifier = Modifier.size(iconSize),
                    tint = iconColor,
                )
            }
        }
    }

    val currentShowToast by rememberUpdatedState(showToast)
    // Showing the warning toast if the current running app window has controlled the
    // brightness value.
    LaunchedEffect(interactionSource, overriddenByAppState) {
        interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start && overriddenByAppState) {
                currentShowToast()
            }
        }
    }
}

private fun Modifier.sliderBackground(
    backgroundFrameSize: DpSize,
    backgroundRoundedCorner: Dp,
    color: Color,
) = drawWithCache {
    val offsetAround = backgroundFrameSize.toSize()
    val newSize = Size(size.width + 2 * offsetAround.width, size.height + 2 * offsetAround.height)
    val offset = Offset(-offsetAround.width, -offsetAround.height)
    val cornerRadius = CornerRadius(backgroundRoundedCorner.toPx())
    onDrawBehind {
        drawRoundRect(color = color, topLeft = offset, size = newSize, cornerRadius = cornerRadius)
    }
}

@Composable
private fun AutoBrightnessIcon(
    autoMode: Boolean,
    enabled: Boolean,
    onIconClick: suspend () -> Unit,
    tint: Color,
    dimensions: BrightnessSliderDimensions = BrightnessSliderDimensions.Default,
    msdlPlayer: MSDLPlayer? = null,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val player =
        msdlPlayer
            ?: remember(context) {
                MSDLPlayer.createPlayer(context.getSystemService(Vibrator::class.java))
            }
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by
        animateFloatAsState(
            targetValue = if (pressed) 0.85f else 1f,
            animationSpec =
                spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
            label = "autoBrightnessPressScale",
        )
    val label = stringResource(R.string.accessibility_adaptive_brightness)
    val iconState =
        intArrayOf(if (autoMode) android.R.attr.state_checked else -android.R.attr.state_checked)

    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier.size(dimensions.trackHeight)
                .clip(CircleShape)
                .toggleable(
                    value = autoMode,
                    enabled = enabled,
                    role = Role.Switch,
                    interactionSource = interactionSource,
                    indication = null,
                    onValueChange = {
                        player.playToken(if (autoMode) MSDLToken.SWITCH_OFF else MSDLToken.SWITCH_ON)
                        coroutineScope.launch { onIconClick() }
                    },
                )
                .semantics { contentDescription = label },
    ) {
        // The drawable crossfades between the plain and the auto brightness icon.
        AndroidView(
            modifier =
                Modifier.size(dimensions.iconSize).graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                },
            factory = { context ->
                ImageView(context).apply {
                    setImageResource(R.drawable.ic_brightness_slider_auto)
                    setImageState(iconState, false)
                    drawable?.jumpToCurrentState() // start in the right state, no animation
                }
            },
            update = { view ->
                view.setImageState(iconState, false)
                view.setColorFilter(tint.toArgb())
            },
        )
    }
}

@Composable
fun BrightnessSliderContainer(
    viewModel: BrightnessSliderViewModel,
    modifier: Modifier = Modifier,
    containerColors: ContainerColors,
    dimensions: BrightnessSliderDimensions = BrightnessSliderDimensions.Default,
) {
    val gamma = viewModel.currentBrightness.value
    if (gamma == BrightnessSliderViewModel.initialValue.value) { // Ignore initial negative value.
        return
    }
    val autoMode = viewModel.autoMode
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val restriction by
        viewModel.policyRestriction.collectAsStateWithLifecycle(
            initialValue = PolicyRestriction.NoRestriction
        )
    val overriddenByAppState by viewModel.brightnessOverriddenByWindow.collectAsStateWithLifecycle()
    var dragging by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(false) }

    DisposableEffectWithLifecycle(Unit) {
        enabled = true
        onDispose {
            dragging = false
            viewModel.setIsDragging(false)
            enabled = false
        }
    }

    // Use dragging instead of viewModel.showMirror so the color starts changing as soon as the
    // dragging state changes. If not, we may be waiting for the background to finish fading in
    // when stopping dragging
    val containerColor by
        animateColorAsState(
            if (dragging && viewModel.supportsMirroring) {
                containerColors.mirrorColor
            } else {
                containerColors.idleColor
            }
        )

    val isRestricted = restriction is PolicyRestriction.Restricted
    Box(
        modifier =
            modifier
                .padding(vertical = { dimensions.verticalPadding.roundToPx() })
                .fillMaxWidth()
                .sysuiResTag("brightness_slider")
    ) {
        BrightnessSlider(
            enabled = enabled && !isRestricted,
            gammaValue = gamma,
            valueRange = viewModel.minBrightness.value..viewModel.maxBrightness.value,
            autoMode = autoMode,
            iconResProvider = BrightnessSliderViewModel::getIconForPercentage,
            imageLoader = viewModel::loadImage,
            restriction = restriction,
            onRestrictedClick = viewModel::showPolicyRestrictionDialog,
            onDrag = {
                viewModel.setIsDragging(true)
                dragging = true
                coroutineScope.launch { viewModel.onDrag(Drag.Dragging(GammaBrightness(it))) }
            },
            onStop = {
                viewModel.setIsDragging(false)
                dragging = false
                coroutineScope.launch { viewModel.onDrag(Drag.Stopped(GammaBrightness(it))) }
            },
            onIconClick = { viewModel.onIconClick() },
            modifier =
                Modifier.borderOnFocus(
                        color = MaterialTheme.colorScheme.secondary,
                        cornerSize = CornerSize(SliderTrackRoundedCorner),
                    )
                    .then(if (viewModel.showMirror) Modifier.drawInOverlay() else Modifier)
                    .sliderBackground(
                        DpSize(dimensions.backgroundFrameWidth, dimensions.backgroundFrameHeight),
                        dimensions.backgroundRoundedCorner,
                        containerColor,
                    )
                    .fillMaxWidth()
                    .pointerInteropFilter {
                        if (
                            it.actionMasked == MotionEvent.ACTION_UP ||
                                it.actionMasked == MotionEvent.ACTION_CANCEL
                        ) {
                            viewModel.emitBrightnessTouchForFalsing()
                        }
                        false
                    },
            hapticsViewModelFactory = viewModel.hapticsViewModelFactory,
            overriddenByAppState = overriddenByAppState,
            showToast = {
                viewModel.showToast(
                    context,
                    com.android.internal.R.string.brightness_unable_adjust_msg,
                )
            },
            dimensions = dimensions,
        )
    }
}

data class ContainerColors(val idleColor: Color, val mirrorColor: Color) {
    companion object {
        fun singleColor(color: Color) = ContainerColors(color, color)

        val defaultContainerColor: Color
            @Composable @ReadOnlyComposable get() = colorResource(R.color.shade_panel_fallback)
    }
}

data class BrightnessSliderDimensions(
    val iconSize: DpSize,
    val thumbHeight: Dp,
    val thumbWidth: Dp,
    val trackHeight: Dp,
    val verticalPadding: Dp,
    val backgroundRoundedCorner: Dp,
    val backgroundFrameWidth: Dp,
    val backgroundFrameHeight: Dp,
) {
    companion object {
        val Default =
            BrightnessSliderDimensions(
                iconSize = DpSize(27.dp, 27.dp),
                thumbHeight = 54.dp,
                thumbWidth = 4.dp,
                trackHeight = 54.dp,
                verticalPadding = 4.dp,
                backgroundRoundedCorner = 74.8.dp,
                backgroundFrameWidth = 8.dp,
                backgroundFrameHeight = 8.dp,
            )
    }
}

private object InternalDimensions {
    val SliderTrackRoundedCorner = 37.4.dp // Match Inactive QS tile
}
