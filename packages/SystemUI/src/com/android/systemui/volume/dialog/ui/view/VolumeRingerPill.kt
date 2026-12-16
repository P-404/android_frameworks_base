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

package com.android.systemui.volume.dialog.ui.view

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.MathUtils.lerp
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.android.systemui.qs.fresh.FreshBrightnessFill
import com.android.systemui.qs.fresh.FreshBrightnessIcon
import com.android.systemui.res.R
import com.android.systemui.volume.dialog.ringer.ui.viewmodel.RingerButtonViewModel
import com.android.systemui.volume.dialog.ringer.ui.viewmodel.RingerDrawerState
import com.android.systemui.volume.dialog.ringer.ui.viewmodel.RingerViewModel
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The ringer modes of the Volume Dialog in a glass pill. Collapsed it shows the current mode in a
 * white circle. Open, the modes fan out from there and the circle glides to the selected one.
 */
class VolumeRingerPill(context: Context, attrs: AttributeSet?) : ViewGroup(context, attrs) {

    private val padding = resources.getDimensionPixelSize(R.dimen.volume_dialog_ringer_pill_padding)
    private val buttonSize =
        resources.getDimensionPixelSize(R.dimen.volume_dialog_ringer_pill_button_size)
    private val slotSize = buttonSize + padding
    private val onGlassColor = context.getColor(R.color.volume_dialog_on_glass)

    /** The glass behind the modes. Its bounds are the pill's visible bounds. */
    val glass =
        View(context).apply {
            isClickable = true // A touch between the modes must not dismiss the dialog
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    /** Called when the bounds of [glass] may have changed. */
    var onPlaced: (() -> Unit)? = null
    private val circle =
        View(context).apply {
            background =
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(FreshBrightnessFill.toArgb())
                }
        }
    private val buttons = mutableListOf<ImageButton>()

    /** 0 collapsed, 1 open. */
    private val openness = SpringValue(0f, ::place)
    /** Position of the circle, in modes. */
    private val selection = SpringValue(0f, ::place)
    private var selectedIndex = -1
    private var isOpen = false
    private val close = Runnable { openness.animateTo(0f) }

    init {
        clipChildren = false
        addView(glass)
        addView(circle)
    }

    /** [onClick] is null when the modes can't be changed from here. */
    fun update(model: RingerViewModel, onClick: ((RingerButtonViewModel, Boolean) -> Unit)?) {
        val state = model.drawerState
        val shouldOpen = state is RingerDrawerState.Open
        while (buttons.size > model.availableButtons.size) removeView(buttons.removeAt(buttons.lastIndex))
        while (buttons.size < model.availableButtons.size) {
            val button =
                ImageButton(context).apply {
                    background = null
                    // The icons have different intrinsic sizes
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    val iconPadding =
                        resources.getDimensionPixelSize(
                            R.dimen.volume_dialog_ringer_pill_icon_padding
                        )
                    setPadding(iconPadding, iconPadding, iconPadding, iconPadding)
                    isSoundEffectsEnabled = false
                }
            buttons += button
            addView(button)
        }
        model.availableButtons.forEachIndexed { index, mode ->
            val isSelected = index == model.currentButtonIndex
            val shown = if (isSelected && !shouldOpen) model.selectedButton else mode
            val description = context.getString(shown.contentDescriptionResId)
            buttons[index].apply {
                setImageResource(
                    if (isSelected && shown.imageResId == R.drawable.ic_notifications_active) {
                        R.drawable.ic_notifications_active_filled
                    } else {
                        shown.imageResId
                    }
                )
                this.isSelected = isSelected
                contentDescription =
                    if (isSelected && !shouldOpen && onClick != null) {
                        context.getString(
                            R.string.volume_ringer_drawer_closed_content_description,
                            description,
                        )
                    } else {
                        description
                    }
                setOnClickListener { onClick?.invoke(mode, isSelected) }
                isClickable = onClick != null
            }
        }

        val isFirstUpdate = selectedIndex == -1
        selectedIndex = model.currentButtonIndex
        if (isFirstUpdate) {
            selection.snapTo(selectedIndex.toFloat())
        } else {
            selection.animateTo(selectedIndex.toFloat())
        }
        if (shouldOpen) {
            removeCallbacks(close)
            openness.animateTo(1f)
        } else if (isOpen) {
            // Let the circle reach the new mode before the pill folds back
            val isSwitching =
                state is RingerDrawerState.Closed && state.currentMode != state.previousMode
            if (isSwitching) postDelayed(close, CLOSE_DELAY_MS) else close.run()
        }
        isOpen = shouldOpen
        place()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = MeasureSpec.makeMeasureSpec(buttonSize, MeasureSpec.EXACTLY)
        circle.measure(size, size)
        for (button in buttons) button.measure(size, size)
        setMeasuredDimension(
            padding + slotSize * buttons.size.coerceAtLeast(1),
            2 * padding + buttonSize,
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        circle.layout(0, padding, buttonSize, padding + buttonSize)
        for (button in buttons) button.layout(0, padding, buttonSize, padding + buttonSize)
        place()
    }

    private fun place() {
        if (width == 0) return
        val open = openness.value
        glass.let {
            val glassWidth = lerp(height, width, open).roundToInt()
            val left = if (isLayoutRtl) 0 else width - glassWidth
            it.setLeftTopRightBottom(left, 0, left + glassWidth, height)
        }
        onPlaced?.invoke()
        circle.moveToSlot(selection.value * open)
        buttons.forEachIndexed { index, button ->
            val isSelected = index == selectedIndex
            button.moveToSlot(index * open)
            // How much of the circle is below this mode
            val covered =
                if (isSelected && open < 0.5f) 1f
                else (1 - abs(selection.value - index)).coerceIn(0f, 1f)
            button.imageTintList =
                ColorStateList.valueOf(
                    ColorUtils.blendARGB(onGlassColor, FreshBrightnessIcon.toArgb(), covered)
                )
            button.alpha = if (isSelected) 1f else ((open - 0.2f) / 0.6f).coerceIn(0f, 1f)
            button.visibility = if (button.alpha > 0f) VISIBLE else INVISIBLE
        }
    }

    /** [slot] counts from the screen edge. */
    private fun View.moveToSlot(slot: Float) {
        val offset = padding + slot * slotSize
        translationX =
            if (this@VolumeRingerPill.isLayoutRtl) offset
            else this@VolumeRingerPill.width - offset - buttonSize
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(close)
        openness.cancel()
        selection.cancel()
    }

    private companion object {
        const val CLOSE_DELAY_MS = 380L
    }
}
