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
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.util.MathUtils.lerp
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import androidx.compose.runtime.mutableFloatStateOf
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
 * Compact, the main slider narrows to a bar at the screen edge, the way it settles while the volume
 * keys are pressed again.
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
    private val sliderRadius = resources.getDimension(R.dimen.volume_dialog_panel_slider_radius)
    private val compactWidth = resources.getDimension(R.dimen.volume_dialog_compact_bar_width)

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
    /** 0 full, 1 compact. */
    private val compactness = SpringValue(0f, ::place)
    private var isOpen = false

    /** Whether the main slider is, or is becoming, the compact bar. */
    var isCompact = false
        private set

    /** Gets the compactness and the centre of the bar, in the coordinates of this view. */
    var onCompactPlaced: ((compactness: Float, barCentreX: Float) -> Unit)? = null

    /** Gets a touch on the compact bar. The slider under it still gets the touch, and its drag. */
    var onCompactTouched: (() -> Unit)? = null

    /** Gets whether a finger is on the main slider of the collapsed, full panel. */
    var onTouchingChanged: ((Boolean) -> Unit)? = null
    private var isTouching = false

    /** The visible part of the main slider, in its own coordinates. */
    val mainSliderBounds = RectF()
    var mainSliderRadius = sliderRadius
        private set
    private val glassBounds = Rect()
    /** The compactness, for the content of the main slider. */
    val mainSliderCompactness = mutableFloatStateOf(0f)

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
        sliders[0].outlineProvider =
            object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    mainSliderBounds.round(glassBounds)
                    outline.setRoundRect(glassBounds, mainSliderRadius)
                }
            }
        addView(dots)
        dots.setOnClickListener { onPageSelected?.invoke((page + 1) % pageCount) }
    }

    /** Takes horizontal swipes from the sliders, which keep the vertical ones for themselves. */
    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = event.x
                touchDownY = event.y
                if (isCompact) onCompactTouched?.invoke()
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

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> setTouching(!isOpen)
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> setTouching(false)
        }
        return super.dispatchTouchEvent(event)
    }

    private fun setTouching(touching: Boolean) {
        if (touching == isTouching) return
        isTouching = touching
        onTouchingChanged?.invoke(touching)
    }

    // Only gets the rest of a swipe that has already changed the page
    override fun onTouchEvent(event: MotionEvent): Boolean = true

    fun update(isExpanded: Boolean, sliderCount: Int, page: Int, pageCount: Int) {
        this.page = page
        this.pageCount = pageCount
        val animate = isLaidOut
        val isOpen = isExpanded || sliderCount > 1
        this.isOpen = isOpen
        if (isOpen) setCompact(false)
        if (isOpen) {
            // Keep the old count while collapsing, so that the sliders leave the way they came
            count.moveTo(sliderCount.toFloat(), animate && expansion.value > 0.01f)
        }
        expansion.moveTo(if (isOpen) 1f else 0f, animate)
        if (isOpen) dotsVisibility.moveTo(if (pageCount > 1) 1f else 0f, animate)
        if (pageCount > 1) dots.setPage(page, pageCount, animate)
    }

    /** Narrows the main slider to the compact bar, or brings it back. Only while collapsed. */
    fun setCompact(compact: Boolean) {
        if ((compact && isOpen) || compact == isCompact) return
        isCompact = compact
        when {
            !isLaidOut -> compactness.snapTo(if (compact) 1f else 0f)
            // Springs settling into the bar, and springing back out of it
            compact -> compactness.animateTo(1f, stiffness = 240f, dampingRatio = 0.9f)
            else -> compactness.animateTo(0f, stiffness = 305f, dampingRatio = 0.7f)
        }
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
        placeCompact()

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

    /** Narrows the main slider towards the screen edge, glass and all. */
    private fun placeCompact() {
        val main = sliders[0]
        val compact = compactness.value
        val barWidth = lerp(sliderWidth.toFloat(), compactWidth, compact)
            .coerceIn(compactWidth / 2, sliderWidth.toFloat())
        // The bar is cut from the middle of the track, clear of its round corners, and moves
        // to the screen edge
        val barLeft = (sliderWidth - barWidth) / 2
        main.translationX += if (isLayoutRtl) -barLeft else barLeft
        mainSliderCompactness.floatValue = compact
        mainSliderBounds.set(barLeft, 0f, barLeft + barWidth, main.height.toFloat())
        mainSliderRadius = min(sliderRadius, barWidth / 2)
        val isNarrowed = barWidth < sliderWidth - 0.5f
        if (isNarrowed || main.clipToOutline) {
            main.clipToOutline = isNarrowed
            main.invalidateOutline()
            mainSliderBounds.round(glassBounds)
            main.setGlassShape(glassBounds, mainSliderRadius)
            main.invalidate()
        }
        onCompactPlaced?.invoke(compact, main.x + mainSliderBounds.centerX())
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        compactness.cancel()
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
