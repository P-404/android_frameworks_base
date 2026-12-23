/*
 * Copyright (C) 2026 Project 404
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

package com.android.settingslib.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** P404: a [Slider] drawn as a thick, springy, stretchy pill; [Slider] still makes every change. */
class FluidSlider : Slider {

    constructor(context: Context) : super(context)

    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)

    constructor(
        context: Context,
        attrs: AttributeSet?,
        defStyleAttr: Int,
    ) : super(context, attrs, defStyleAttr)

    private val density = resources.displayMetrics.density
    private val barHeight = 20f * density
    private val maxBackgroundHeight = barHeight * BACKGROUND_ENLARGE_SCALE
    private val sidePadding = maxBackgroundHeight / 2f
    private val minHeight = (36f * density).toInt()
    private val thumbRadius = 6f * density
    private val thumbMaxRadius = 8f * density
    private val maxStretch = 10f * density
    private val maxThinning = 1.5f * density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    private val rect = RectF()

    /** The fraction the fill is drawn at, following [targetFraction]. */
    private val drawn = Spring()
    /** How far the bar is stretched past its end (positive) or its start (negative). */
    private val stretch = Spring()
    private val thumb = Spring()

    private var backgroundHeight = barHeight
    private val enlarge =
        ValueAnimator().apply {
            duration = ENLARGE_MILLIS
            interpolator = PathInterpolator(0.33f, 0f, 0.67f, 1f)
            addUpdateListener {
                backgroundHeight = it.animatedValue as Float
                invalidate()
            }
        }

    private var velocityTracker: VelocityTracker? = null
    private var downX = 0f
    private var dragging = false
    private var tracking = false
    private var flinging = false
    private var flingFraction = 0f
    private var flingVelocity = 0f
    private var downTime = 0L
    private var lastFrameNanos = 0L
    private var frameScheduled = false
    /** Set until the first frame after attaching, so a freshly bound value is not animated to. */
    private var snapNextDraw = true

    init {
        setLabelBehavior(LabelFormatter.LABEL_GONE)
        isTickVisible = false
        thumb.snap(thumbRadius)
        drawn.snap(valueFraction())
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val wanted = max(minHeight + paddingTop + paddingBottom, minimumHeight)
        val size = MeasureSpec.getSize(heightMeasureSpec)
        val height =
            if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY && size >= wanted) {
                size
            } else {
                wanted
            }
        setMeasuredDimension(measuredWidth, height)
    }

    override fun onDraw(canvas: Canvas) {
        // Slider still checks its configuration while drawing; keep that but draw nothing of it.
        canvas.save()
        canvas.clipRect(0, 0, 0, 0)
        super.onDraw(canvas)
        canvas.restore()
        if (!dragging && !flinging) {
            val target = valueFraction()
            if (drawn.target != target) {
                if (snapNextDraw) drawn.snap(target) else drawn.animateTo(target, SETTLE_STIFFNESS)
            }
        }
        snapNextDraw = false
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val left = paddingLeft + sidePadding
        val right = width - paddingRight - sidePadding
        val centerY = paddingTop + (height - paddingTop - paddingBottom) / 2f
        val seekWidth = right - left
        val over = stretch.value
        val thin = maxThinning * min(abs(over) / maxStretch, 1f)
        // Positive stretch pulls the end of the bar outwards, negative the start.
        val endShift = max(over, 0f)
        val startShift = min(over, 0f)
        val stretchLeft = if (rtl) -endShift else startShift
        val stretchRight = if (rtl) -startShift else endShift

        val states = drawableState
        paint.color = trackInactiveTintList.getColorForState(states, trackInactiveTintList.defaultColor)
        val bgHalf = backgroundHeight / 2f - thin
        rect.set(
            left - backgroundHeight / 2f + stretchLeft,
            centerY - bgHalf,
            right + backgroundHeight / 2f + stretchRight,
            centerY + bgHalf,
        )
        canvas.drawRoundRect(rect, bgHalf, bgHalf, paint)

        val fraction = drawn.value.coerceIn(0f, 1f)
        val half = barHeight / 2f - thin
        val thumbX: Float
        if (rtl) {
            thumbX = right - fraction * seekWidth - endShift
            rect.set(thumbX - barHeight / 2f, centerY - half, right + barHeight / 2f - startShift, centerY + half)
        } else {
            thumbX = left + fraction * seekWidth + endShift
            rect.set(left - barHeight / 2f + startShift, centerY - half, thumbX + barHeight / 2f, centerY + half)
        }
        paint.color = trackActiveTintList.getColorForState(states, trackActiveTintList.defaultColor)
        canvas.drawRoundRect(rect, half, half, paint)

        val r = thumb.value
        paint.color = if (isEnabled) THUMB_COLOR else THUMB_DISABLED_COLOR
        if (isEnabled) paint.setShadowLayer(4f * density, 0f, 2f * density, THUMB_SHADOW_COLOR)
        canvas.drawCircle(thumbX, centerY, r, paint)
        paint.clearShadowLayer()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        val tracker = velocityTracker ?: VelocityTracker.obtain().also { velocityTracker = it }
        tracker.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stopFling()
                downX = event.x
                dragging = false
                if (abs(event.x - thumbX()) <= sidePadding) thumb.animateTo(thumbMaxRadius, THUMB_STIFFNESS)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(event.x - downX) > touchSlop) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    isPressed = true
                    enlargeTo(maxBackgroundHeight)
                    drawn.velocity = 0f
                }
                if (dragging) dragTo(fingerFraction(event.x))
            }
            MotionEvent.ACTION_UP -> {
                tracker.computeCurrentVelocity(1000, MAX_FLING_VELOCITY * density)
                val velocity = tracker.xVelocity
                recycleTracker()
                if (dragging) release(velocity) else tap(event.x)
            }
            MotionEvent.ACTION_CANCEL -> {
                recycleTracker()
                if (dragging) release(0f) else thumb.animateTo(thumbRadius, THUMB_STIFFNESS)
            }
        }
        return true
    }

    private fun tap(x: Float) {
        thumb.animateTo(thumbRadius, THUMB_STIFFNESS)
        val fraction = fingerFraction(x).coerceIn(0f, 1f)
        startTracking(fraction)
        stopTracking(fraction)
    }

    private fun dragTo(raw: Float) {
        val fraction = raw.coerceIn(0f, 1f)
        val overPx = (raw - fraction) * seekWidth() / RUBBER_BAND
        stretch.snap(if (overPx == 0f) 0f else rubberBand(overPx))
        drawn.animateTo(fraction, FOLLOW_STIFFNESS)
        moveTracking(fraction)
    }

    private fun release(velocityPx: Float) {
        dragging = false
        isPressed = false
        enlargeTo(barHeight)
        thumb.animateTo(thumbRadius, THUMB_STIFFNESS)
        stretch.animateTo(0f, SETTLE_STIFFNESS)
        val width = seekWidth()
        val velocity = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) -velocityPx else velocityPx
        if (abs(velocity) >= MIN_FLING_VELOCITY * density && width > 0f) {
            flinging = true
            flingFraction = drawn.target
            flingVelocity = velocity / width
            scheduleFrame()
        } else {
            stopTracking(drawn.target)
        }
    }

    private fun stopFling() {
        if (!flinging) return
        flinging = false
        stopTracking(flingFraction)
    }

    private fun stepFling(dt: Float) {
        flingFraction += flingVelocity * dt
        flingVelocity *= exp(-FLING_FRICTION * dt)
        val clamped = flingFraction.coerceIn(0f, 1f)
        val hitEdge = clamped != flingFraction
        if (hitEdge) {
            // Spend what is left of the throw on stretching the bar.
            stretch.velocity = flingVelocity * seekWidth() * EDGE_BOUNCE
            stretch.animateTo(0f, SETTLE_STIFFNESS)
        }
        flingFraction = clamped
        drawn.animateTo(clamped, FOLLOW_STIFFNESS)
        moveTracking(clamped)
        if (hitEdge || abs(flingVelocity) * seekWidth() < MIN_FLING_VELOCITY * density / 4f) {
            flinging = false
            stopTracking(clamped)
        }
    }

    // Value changes go through Slider so listeners see them as made by the user.

    private fun startTracking(fraction: Float) {
        if (tracking) return
        tracking = true
        downTime = SystemClock.uptimeMillis()
        sendToSlider(MotionEvent.ACTION_DOWN, fraction)
    }

    private fun moveTracking(fraction: Float) {
        if (!tracking) startTracking(fraction) else sendToSlider(MotionEvent.ACTION_MOVE, fraction)
    }

    private fun stopTracking(fraction: Float) {
        if (!tracking) startTracking(fraction)
        sendToSlider(MotionEvent.ACTION_UP, fraction)
        tracking = false
        isPressed = false
    }

    private fun sendToSlider(action: Int, fraction: Float) {
        val sliderFraction = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) 1f - fraction else fraction
        val x = trackSidePadding + sliderFraction * trackWidth
        // A mouse pointer, so Slider does not wait to see if a scroll is starting.
        val properties = MotionEvent.PointerProperties().apply { toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val coords = MotionEvent.PointerCoords().apply {
            this.x = x
            y = height / 2f
        }
        val event =
            MotionEvent.obtain(
                downTime, SystemClock.uptimeMillis(), action, 1, arrayOf(properties), arrayOf(coords),
                0, 0, 1f, 1f, 0, 0, 0, 0,
            )
        val before = value
        super.onTouchEvent(event)
        event.recycle()
        if (value != before) tick()
    }

    private fun tick() {
        performHapticFeedback(
            if (Build.VERSION.SDK_INT >= 34) {
                HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
            } else {
                HapticFeedbackConstants.CLOCK_TICK
            }
        )
    }

    // Geometry

    private fun seekWidth() = max(width - paddingLeft - paddingRight - 2f * sidePadding, 0f)

    private fun fingerFraction(x: Float): Float {
        val width = seekWidth()
        if (width <= 0f) return 0f
        val fromLeft = (x - paddingLeft - sidePadding) / width
        return if (layoutDirection == View.LAYOUT_DIRECTION_RTL) 1f - fromLeft else fromLeft
    }

    private fun thumbX(): Float {
        val fraction = drawn.value.coerceIn(0f, 1f) * seekWidth()
        return if (layoutDirection == View.LAYOUT_DIRECTION_RTL) {
            width - paddingRight - sidePadding - fraction
        } else {
            paddingLeft + sidePadding + fraction
        }
    }

    private fun valueFraction(): Float {
        val range = valueTo - valueFrom
        return if (range > 0f) ((value - valueFrom) / range).coerceIn(0f, 1f) else 0f
    }

    private fun rubberBand(px: Float): Float {
        val magnitude = maxStretch * (1f - exp(-abs(px) / maxStretch))
        return if (px < 0f) -magnitude else magnitude
    }

    private fun enlargeTo(height: Float) {
        enlarge.cancel()
        enlarge.setFloatValues(backgroundHeight, height)
        enlarge.start()
    }

    private fun recycleTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        snapNextDraw = true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        enlarge.cancel()
        recycleTracker()
        if (flinging) stopFling()
        if (tracking) stopTracking(drawn.target)
        dragging = false
        backgroundHeight = barHeight
        stretch.snap(0f)
        thumb.snap(thumbRadius)
        drawn.snap(valueFraction())
    }

    // Springs, stepped on the display frames

    private val frameCallback =
        Choreographer.FrameCallback { now ->
            frameScheduled = false
            val dt = if (lastFrameNanos == 0L) 1f / 60f else min((now - lastFrameNanos) / 1e9f, 1f / 30f)
            lastFrameNanos = now
            if (flinging) stepFling(dt)
            val moving = drawn.step(dt) or stretch.step(dt) or thumb.step(dt)
            invalidate()
            if (moving || flinging) scheduleFrame() else lastFrameNanos = 0L
        }

    private fun scheduleFrame() {
        if (frameScheduled) return
        frameScheduled = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private inner class Spring {
        var value = 0f
        var velocity = 0f
        var target = 0f
        private var stiffness = SETTLE_STIFFNESS

        fun snap(to: Float) {
            value = to
            target = to
            velocity = 0f
            invalidate()
        }

        fun animateTo(to: Float, stiffness: Float) {
            target = to
            this.stiffness = stiffness
            scheduleFrame()
        }

        /** Advances a critically damped spring; returns whether it is still moving. */
        fun step(dt: Float): Boolean {
            if (value == target && velocity == 0f) return false
            val damping = 2f * sqrt(stiffness)
            var left = dt
            while (left > 0f) {
                val h = min(left, 1f / 240f)
                velocity += (stiffness * (target - value) - damping * velocity) * h
                value += velocity * h
                left -= h
            }
            if (abs(target - value) < REST_DISTANCE && abs(velocity) < REST_VELOCITY) {
                value = target
                velocity = 0f
                return false
            }
            return true
        }
    }

    private companion object {
        const val BACKGROUND_ENLARGE_SCALE = 1.4f
        const val ENLARGE_MILLIS = 183L
        // Springs of response 0.1s, 0.2s and 0.3s with no bounce: (2π / response)².
        const val FOLLOW_STIFFNESS = 3948f
        const val THUMB_STIFFNESS = 987f
        const val SETTLE_STIFFNESS = 439f
        // The bar moves a fifth of the way the finger goes past an end.
        const val RUBBER_BAND = 5f
        const val MIN_FLING_VELOCITY = 100f // dp/s
        const val MAX_FLING_VELOCITY = 8000f // dp/s
        const val FLING_FRICTION = 6f
        const val EDGE_BOUNCE = 0.15f
        const val REST_DISTANCE = 0.0005f
        const val REST_VELOCITY = 0.01f
        const val THUMB_COLOR = 0xFFFFFFFF.toInt()
        const val THUMB_DISABLED_COLOR = 0x8AFFFFFF.toInt()
        const val THUMB_SHADOW_COLOR = 0x1A000000
    }
}
