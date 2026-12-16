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
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.util.MathUtils.lerp
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import com.android.systemui.res.R
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The sliders of the Volume Dialog. Collapsed it shows only the main slider. Expanded, the other
 * sliders of the page grow from their own centres towards the middle of the screen while the glass
 * panel fades in around them.
 *
 * The view always has its expanded size, so the window never resizes during an animation.
 */
class VolumeSlidersPanel(context: Context, attrs: AttributeSet?) : ViewGroup(context, attrs) {

    private val padding = resources.getDimensionPixelSize(R.dimen.volume_dialog_panel_padding)
    private val sliderWidth =
        resources.getDimensionPixelSize(R.dimen.volume_dialog_panel_slider_width)
    private val sliderHeight =
        resources.getDimensionPixelSize(R.dimen.volume_dialog_panel_slider_height)
    private val sliderSpacing =
        resources.getDimensionPixelSize(R.dimen.volume_dialog_floating_sliders_spacing)
    private val dotsHeight = resources.getDimensionPixelSize(R.dimen.volume_dialog_panel_dots_height)

    /** The glass around the sliders. Its bounds are the panel's visible bounds. */
    val glass =
        View(context).apply {
            isClickable = true // A touch between the sliders must not dismiss the dialog
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    /** Starts with the main slider, next to the screen edge. */
    val sliders: List<View>
    private val dots = PageDots(context)

    /** 0 collapsed, 1 expanded. */
    private val expansion = SpringValue(0f, ::place)
    /** How many sliders the page has. */
    private val count = SpringValue(1f, ::place)
    /** 0 without page dots, 1 with them. */
    private val dotsVisibility = SpringValue(0f, ::place)

    /** Gets the expansion and how far the visible part ends above the bottom of this view. */
    var onPlaced: ((expansion: Float, bottomGap: Int) -> Unit)? = null

    /** Gets the page the user tapped or swiped to. */
    var onPageSelected: ((Int) -> Unit)? = null
    private var page = 0
    private var pageCount = 1

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var touchDownX = 0f
    private var touchDownY = 0f

    init {
        clipChildren = false
        addView(glass)
        val inflater = LayoutInflater.from(context)
        repeat(MAX_SLIDERS) { inflater.inflate(R.layout.volume_dialog_slider, this, true) }
        sliders = List(MAX_SLIDERS) { getChildAt(it + 1) }
        addView(dots)
        dots.setOnClickListener { onPageSelected?.invoke((page + 1) % pageCount) }
    }

    /** Takes horizontal swipes from the sliders, which keep the vertical ones for themselves. */
    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = event.x
                touchDownY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                val swipe = event.x - touchDownX
                if (
                    pageCount > 1 &&
                        abs(swipe) > touchSlop &&
                        abs(swipe) > abs(event.y - touchDownY)
                ) {
                    val isForward = (swipe < 0) != isLayoutRtl
                    val target = if (isForward) page + 1 else page - 1
                    if (target in 0 until pageCount) onPageSelected?.invoke(target)
                    return true
                }
            }
        }
        return false
    }

    // Only gets the rest of a swipe that has already changed the page
    override fun onTouchEvent(event: MotionEvent): Boolean = true

    fun update(isExpanded: Boolean, sliderCount: Int, page: Int, pageCount: Int) {
        this.page = page
        this.pageCount = pageCount
        val animate = isLaidOut
        val isOpen = isExpanded || sliderCount > 1
        if (isOpen) {
            // Keep the old count while collapsing, so that the sliders leave the way they came
            count.moveTo(sliderCount.toFloat(), animate && expansion.value > 0.01f)
        }
        expansion.moveTo(if (isOpen) 1f else 0f, animate)
        if (isOpen) dotsVisibility.moveTo(if (pageCount > 1) 1f else 0f, animate)
        if (pageCount > 1) dots.setPage(page, pageCount, animate)
    }

    private fun SpringValue.moveTo(target: Float, animate: Boolean) =
        if (animate) animateTo(target) else snapTo(target)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = 2 * padding + MAX_SLIDERS * (sliderWidth + sliderSpacing) - sliderSpacing
        val height = resolveSize(2 * padding + sliderHeight + dotsHeight, heightMeasureSpec)
        setMeasuredDimension(width, height)
        val sliderWidthSpec = MeasureSpec.makeMeasureSpec(sliderWidth, MeasureSpec.EXACTLY)
        val sliderHeightSpec =
            MeasureSpec.makeMeasureSpec(
                (height - 2 * padding - dotsHeight).coerceAtLeast(0),
                MeasureSpec.EXACTLY,
            )
        for (slider in sliders) slider.measure(sliderWidthSpec, sliderHeightSpec)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (slider in sliders) {
            slider.layout(0, padding, sliderWidth, padding + slider.measuredHeight)
            slider.pivotX = sliderWidth / 2f
            slider.pivotY = slider.measuredHeight / 2f
        }
        place()
    }

    private fun place() {
        if (width == 0) return
        val expanded = expansion.value.coerceIn(0f, 1f)
        var extent = padding + sliderWidth.toFloat()
        sliders.forEachIndexed { index, slider ->
            // The main slider is always there, the others follow one after another
            val growth =
                if (index == 0) {
                    1f
                } else {
                    min((expansion.value - (index - 1) * 0.12f) / 0.64f, count.value - index)
                        .coerceIn(0f, 1f)
                }
            if (index > 0) extent += (sliderWidth + sliderSpacing) * growth
            val centre = extent - sliderWidth * growth / 2
            slider.translationX = (if (isLayoutRtl) centre else width - centre) - sliderWidth / 2f
            slider.scaleX = growth
            slider.scaleY = growth
            slider.alpha = ((growth - 0.15f) * 1.9f).coerceIn(0f, 1f)
            slider.visibility = if (growth > 0f) VISIBLE else INVISIBLE
            slider.syncGlassAlpha()
        }

        val slidersBottom = sliders[0].bottom
        val glassWidth = (extent + padding).roundToInt()
        val glassBottom =
            slidersBottom + padding + (dotsHeight * expanded * dotsVisibility.value).roundToInt()
        val glassLeft = if (isLayoutRtl) 0 else width - glassWidth
        glass.setLeftTopRightBottom(glassLeft, 0, glassLeft + glassWidth, glassBottom)
        glass.alpha = expanded
        glass.syncGlassAlpha()

        dots.setLeftTopRightBottom(glassLeft, slidersBottom, glassLeft + glassWidth, glassBottom)
        dots.alpha = ((expanded - 0.5f) * 2).coerceIn(0f, 1f) * dotsVisibility.value.coerceIn(0f, 1f)
        dots.visibility = if (dots.alpha > 0f) VISIBLE else INVISIBLE

        // Collapsed there is no glass, what is below follows the slider itself
        val visibleBottom = glassBottom - (padding * (1 - expanded)).roundToInt()
        onPlaced?.invoke(expansion.value, height - visibleBottom)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        expansion.cancel()
        count.cancel()
        dotsVisibility.cancel()
    }

    /** One dot for each page, the current one is stretched. Clicks go to the next page. */
    private class PageDots(context: Context) : View(context) {
        private val dotSize = resources.getDimension(R.dimen.volume_dialog_panel_dot_size)
        private val selectedDotWidth =
            resources.getDimension(R.dimen.volume_dialog_panel_selected_dot_width)
        private val bottomPadding = resources.getDimension(R.dimen.volume_dialog_panel_padding)
        private val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = context.getColor(R.color.volume_dialog_on_glass)
            }
        private val page = SpringValue(0f) { invalidate() }
        private var pageCount = 0

        fun setPage(page: Int, pageCount: Int, animate: Boolean) {
            this.pageCount = pageCount
            if (animate) this.page.animateTo(page.toFloat()) else this.page.snapTo(page.toFloat())
            contentDescription =
                context.getString(R.string.accessibility_quick_settings_page, page + 1, pageCount)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val gap = dotSize
            val rowWidth = pageCount * (dotSize + gap) - gap + selectedDotWidth - dotSize
            val bottom = height - bottomPadding
            var start = (width - rowWidth) / 2
            for (index in 0 until pageCount) {
                val selected =
                    (1 - abs(page.value - (if (isLayoutRtl) pageCount - 1 - index else index)))
                        .coerceIn(0f, 1f)
                val dotWidth = lerp(dotSize, selectedDotWidth, selected)
                paint.alpha = (lerp(0.35f, 1f, selected) * 255).toInt()
                canvas.drawRoundRect(
                    start,
                    bottom - dotSize,
                    start + dotWidth,
                    bottom,
                    dotSize / 2,
                    dotSize / 2,
                    paint,
                )
                start += dotWidth + gap
            }
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            page.cancel()
        }
    }

    companion object {
        const val MAX_SLIDERS = 4
    }
}
