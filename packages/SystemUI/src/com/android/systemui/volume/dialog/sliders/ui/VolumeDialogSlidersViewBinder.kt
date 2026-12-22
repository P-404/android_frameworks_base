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

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import androidx.annotation.LayoutRes
import androidx.compose.ui.util.fastForEachIndexed
import androidx.core.view.allViews
import com.android.app.tracing.coroutines.launchInTraced
import com.android.app.tracing.coroutines.launchTraced
import com.android.internal.R as internalR
import com.android.systemui.res.R
import com.android.systemui.volume.Events
import com.android.systemui.volume.dialog.dagger.scope.VolumeDialogScope
import com.android.systemui.volume.dialog.domain.interactor.VolumeDialogCallbacksInteractor
import com.android.systemui.volume.dialog.domain.model.VolumeDialogEventModel
import com.android.systemui.volume.dialog.sliders.dagger.VolumeDialogSliderComponent
import com.android.systemui.volume.dialog.sliders.ui.viewmodel.VolumeDialogSlidersViewModel
import com.android.systemui.volume.dialog.ui.binder.ViewBinder
import com.android.systemui.volume.dialog.ui.view.VolumeRingerPill
import com.android.systemui.volume.dialog.ui.view.VolumeShadowDrawable
import com.android.systemui.volume.dialog.ui.view.SpringValue
import com.android.systemui.volume.dialog.ui.view.VolumeSlidersPanel
import com.android.systemui.volume.dialog.ui.view.setGlassBackground
import com.android.systemui.volume.dialog.ui.view.setGlassBlurSupported
import com.android.systemui.volume.dialog.ui.view.syncGlassAlpha
import com.android.systemui.volume.dialog.ui.viewmodel.VolumeDialogViewModel
import com.android.systemui.window.domain.interactor.WindowRootViewBlurInteractor
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

@VolumeDialogScope
class VolumeDialogSlidersViewBinder
@Inject
constructor(
    private val viewModel: VolumeDialogSlidersViewModel,
    private val dialogViewModel: VolumeDialogViewModel,
    private val windowRootViewBlurInteractor: WindowRootViewBlurInteractor,
    private val callbacksInteractor: VolumeDialogCallbacksInteractor,
) : ViewBinder {

    override fun CoroutineScope.bind(view: View) {
        if (viewModel.isVolumeDialogVertical) bindPanel(view) else bindHorizontal(view)
    }

    private fun CoroutineScope.bindPanel(view: View) {
        val content: View = view.requireViewById(R.id.volume_dialog_content)
        val panel: VolumeSlidersPanel = view.requireViewById(R.id.volume_dialog_sliders_panel)
        val pill: VolumeRingerPill = view.requireViewById(R.id.volume_dialog_ringer_pill)
        val controls: View = view.requireViewById(R.id.volume_dialog_controls)
        val expandButton: ImageButton = view.requireViewById(R.id.volume_dialog_expand)

        launchTraced("VDSVB#addTouchableBounds") {
            dialogViewModel.addTouchableBounds(panel.glass, expandButton)
        }

        panel.glass.setGlassBackground(R.dimen.volume_dialog_panel_radius, viewModel.showBlur)
        expandButton.setGlassBackground(
            R.dimen.volume_dialog_expand_button_radius,
            viewModel.showBlur,
        )
        panel.sliders.forEach {
            it.setGlassBackground(R.dimen.volume_dialog_panel_slider_radius, viewModel.showBlur)
        }
        windowRootViewBlurInteractor.isBlurCurrentlySupported
            .onEach { supported ->
                panel.glass.setGlassBlurSupported(supported)
                expandButton.setGlassBlurSupported(supported)
                // Without blur the glass is opaque, the sliders need their own color on the panel
                panel.sliders.forEach {
                    it.setGlassBlurSupported(
                        supported,
                        R.color.volume_dialog_slider_track,
                        internalR.color.materialColorSurfaceContainerHighest,
                    )
                }
            }
            .launchInTraced("VDSVB#isBlurCurrentlySupported", this)

        content.background = VolumeShadowDrawable(content, panel, pill.glass, expandButton)
        pill.onPlaced = content::invalidate
        panel.onPlaced = { expansion, bottomGap ->
            content.invalidate()
            controls.translationY = -bottomGap.toFloat()
            expandButton.setImageLevel((expansion * 10_000).toInt())
        }
        panel.onPageSelected = viewModel::onPageSelected
        bindCompact(view, content, panel, controls)
        expandButton.setOnClickListener { viewModel.onExpandButtonClicked() }
        viewModel.isExpandButtonVisible
            .onEach { expandButton.visibility = if (it) View.VISIBLE else View.GONE }
            .launchInTraced("VDSVB#isExpandButtonVisible", this)

        combine(viewModel.sliders, viewModel.isExpanded, ::Pair)
            .onEach { (uiModel, isExpanded) ->
                val components =
                    (listOf(uiModel.sliderComponent) + uiModel.floatingSliderComponent).take(
                        VolumeSlidersPanel.MAX_SLIDERS
                    )
                components.fastForEachIndexed { index, component ->
                    bindSlider(component, panel.sliders[index], arrayOf(content))
                }
                panel.update(isExpanded, components.size, uiModel.page, uiModel.pageCount)
                expandButton.contentDescription =
                    view.context.getString(
                        if (isExpanded) R.string.volume_panel_expanded_sliders
                        else R.string.volume_panel_collapsed_sliders
                    )
            }
            .launchInTraced("VDSVB#sliders", this)
    }

    /** P404: pressed again, the keys narrow the panel to an edge bar. */
    private fun CoroutineScope.bindCompact(
        root: View,
        content: View,
        panel: VolumeSlidersPanel,
        controls: View,
    ) {
        val nudgeDistance = root.resources.getDimension(R.dimen.volume_dialog_compact_nudge)
        val touchShift = root.resources.getDimension(R.dimen.volume_dialog_touch_shift)
        lateinit var nudge: SpringValue
        lateinit var touch: SpringValue
        fun placeContent() {
            val inwards = if (content.isLayoutRtl) 1f else -1f
            // The slider grows up and the controls down, from where they meet
            content.pivotX = controls.left + controls.width / 2f
            content.pivotY = controls.top + controls.translationY
            content.translationX = inwards * (nudgeDistance * nudge.value + touchShift * touch.value)
            content.scaleX = 1f + (TOUCH_SCALE - 1f) * touch.value
            content.scaleY = content.scaleX
            root.allViews.forEach { it.syncGlassAlpha() }
        }
        nudge = SpringValue(0f, ::placeContent)
        touch = SpringValue(0f, ::placeContent)
        val release = Runnable {
            nudge.animateTo(0f, stiffness = NUDGE_STIFFNESS, dampingRatio = NUDGE_DAMPING_RATIO)
        }
        panel.onTouchingChanged = { touching ->
            if (touching) touch.animateTo(1f, stiffness = 135f, dampingRatio = 0.9f)
            else touch.animateTo(0f, stiffness = 99f, dampingRatio = 0.9f)
        }
        panel.onCompactTouched = {
            panel.setCompact(false)
            dialogViewModel.resetDialogTimeout()
        }
        panel.onCompactPlaced = { compactness, barCentreX ->
            // The controls follow the bar, shrink into it and fade
            val shown = (1f - compactness).coerceIn(0f, 1f)
            controls.pivotX = controls.width / 2f
            controls.pivotY = 0f
            controls.translationX =
                (panel.x + barCentreX - controls.left - controls.width / 2f) * compactness
            controls.scaleX = shown
            controls.scaleY = shown
            controls.alpha = shown
            controls.visibility = if (shown > 0.01f) View.VISIBLE else View.INVISIBLE
            controls.allViews.forEach { it.syncGlassAlpha() }
            content.invalidate()
        }
        callbacksInteractor.event
            .filter {
                it is VolumeDialogEventModel.ShowRequested &&
                    it.reason == Events.SHOW_REASON_VOLUME_CHANGED
            }
            .onEach {
                // The press that brings the dialog up shows it in full
                if (root.alpha < 0.5f) {
                    panel.setCompact(false)
                    return@onEach
                }
                // Only presses on the bar push it, not the one that narrows the panel to it
                val wasCompact = panel.isCompact
                panel.setCompact(true)
                if (!wasCompact || !panel.isCompact) return@onEach
                nudge.animateTo(1f, stiffness = NUDGE_STIFFNESS, dampingRatio = NUDGE_DAMPING_RATIO)
                content.removeCallbacks(release)
                content.postDelayed(release, NUDGE_HOLD_MILLIS)
            }
            .launchInTraced("VDSVB#compact", this)
    }

    private fun CoroutineScope.bindHorizontal(view: View) {
        val floatingSlidersContainer: ViewGroup =
            view.requireViewById(R.id.volume_dialog_floating_sliders_container)
        val mainSliderContainer: View =
            view.requireViewById(R.id.volume_dialog_main_slider_container)
        val background: View = view.requireViewById(R.id.volume_dialog_background)
        val bottomSection: View = view.requireViewById(R.id.volume_dialog_bottom_section_container)
        val topSection: View = view.requireViewById(R.id.volume_dialog_top_section_container)

        launchTraced("VDSVB#addTouchableBounds") {
            dialogViewModel.addTouchableBounds(mainSliderContainer, floatingSlidersContainer)
        }
        viewModel.sliders
            .onEach { uiModel ->
                bindSlider(
                    uiModel.sliderComponent,
                    mainSliderContainer,
                    arrayOf(mainSliderContainer, background, bottomSection, topSection),
                )

                val floatingSliderViewBinders = uiModel.floatingSliderComponent
                floatingSlidersContainer.ensureChildCount(
                    viewLayoutId = R.layout.volume_dialog_slider_floating_horizontal,
                    count = floatingSliderViewBinders.size,
                )
                floatingSliderViewBinders.fastForEachIndexed { index, sliderComponent ->
                    val sliderContainer = floatingSlidersContainer.getChildAt(index)
                    bindSlider(sliderComponent, sliderContainer, arrayOf(sliderContainer))
                }
            }
            .launchInTraced("VDSVB#sliders", this)
    }

    private val boundSliders = mutableMapOf<View, Pair<VolumeDialogSliderComponent, Job>>()

    private fun CoroutineScope.bindSlider(
        component: VolumeDialogSliderComponent,
        sliderContainer: View,
        viewsToAnimate: Array<View>,
    ) {
        val bound = boundSliders[sliderContainer]
        if (bound?.first === component) return
        bound?.second?.cancel()
        with(component.sliderViewBinder()) { bind(sliderContainer) }
        boundSliders[sliderContainer] =
            component to
                launch {
                    with(component.overscrollViewBinder()) { bind(sliderContainer, viewsToAnimate) }
                }
    }
}

private const val TOUCH_SCALE = 1.1f
private const val NUDGE_STIFFNESS = 161f
private const val NUDGE_DAMPING_RATIO = 0.9f
/** How long after the last press the bar goes back. */
private const val NUDGE_HOLD_MILLIS = 300L

private fun ViewGroup.ensureChildCount(@LayoutRes viewLayoutId: Int, count: Int) {
    val childCountDelta = childCount - count
    when {
        childCountDelta > 0 -> {
            removeViews(0, childCountDelta)
        }
        childCountDelta < 0 -> {
            val inflater = LayoutInflater.from(context)
            repeat(-childCountDelta) { inflater.inflate(viewLayoutId, this, true) }
        }
    }
}
