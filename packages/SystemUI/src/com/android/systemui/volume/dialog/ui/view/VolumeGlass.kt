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

import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import androidx.annotation.ColorRes
import androidx.annotation.DimenRes
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.android.internal.graphics.drawable.BackgroundBlurDrawable
import com.android.systemui.res.R

/** The one spring that moves every part of the dialog: settles with a small overshoot. */
const val VOLUME_SPRING_STIFFNESS = 380f
const val VOLUME_SPRING_DAMPING_RATIO = 0.85f

/** Makes the background frosted glass: a tint over a blur of what is behind the window. */
fun View.setGlassBackground(@DimenRes cornerRadiusRes: Int, showBlur: Boolean) {
    val radius = resources.getDimension(cornerRadiusRes)
    val tint = GradientDrawable().apply { cornerRadius = radius }
    background =
        if (showBlur) {
            val blur = viewRootImpl.createBackgroundBlurDrawable()
            blur.setCornerRadius(radius)
            blur.setBlurRadius(0)
            // By default the blur clears the window below itself, which would cut the sliders'
            // glass out of the panel's.
            blur.setXfermode(null)
            LayerDrawable(arrayOf<Drawable>(blur, tint))
        } else {
            tint
        }
    syncGlassAlpha()
}

fun View.setGlassBlurSupported(
    supported: Boolean,
    @ColorRes colorRes: Int = R.color.volume_dialog_view_background_blur,
    @ColorRes fallbackColorRes: Int = R.color.volume_dialog_view_background_blur_fallback,
) {
    val layers = background as? LayerDrawable
    (layers?.getDrawable(0) as? BackgroundBlurDrawable)?.setBlurRadius(
        if (supported) {
            resources.getDimensionPixelSize(R.dimen.volume_dialog_background_surface_blur_radius)
        } else {
            0
        }
    )
    val tint = (layers?.getDrawable(1) ?: background) as GradientDrawable
    tint.setColor(
        context.getColor(
            if (supported && layers != null) colorRes else fallbackColorRes
        )
    )
}

/** Moves the glass background to [bounds] with corners of [radius], blur included. */
fun View.setGlassShape(bounds: Rect, radius: Float) {
    val glass = background ?: return
    val layers = glass as? LayerDrawable
    (layers?.getDrawable(0) as? BackgroundBlurDrawable)?.setCornerRadius(radius)
    ((layers?.getDrawable(1) ?: glass) as? GradientDrawable)?.cornerRadius = radius
    glass.bounds = bounds
}

/** The blur is drawn by SurfaceFlinger, which doesn't know the alpha of the views. */
fun View.syncGlassAlpha() {
    val blur =
        (background as? LayerDrawable)?.getDrawable(0) as? BackgroundBlurDrawable ?: return
    var alpha = 1f
    var view: View? = this
    while (view != null) {
        alpha *= view.alpha
        view = view.parent as? View
    }
    blur.alpha = (alpha * 255).toInt()
}

/** A value that springs to its target, and keeps its velocity when the target changes. */
class SpringValue(initial: Float, private val onUpdate: () -> Unit) {
    private val holder = FloatValueHolder(initial)
    private val animation =
        SpringAnimation(holder)
            .setSpring(
                SpringForce()
                    .setStiffness(VOLUME_SPRING_STIFFNESS)
                    .setDampingRatio(VOLUME_SPRING_DAMPING_RATIO)
            )
            .setMinimumVisibleChange(0.002f)
            .addUpdateListener { _, _, _ -> onUpdate() }

    val value: Float
        get() = holder.value

    fun animateTo(
        target: Float,
        stiffness: Float = VOLUME_SPRING_STIFFNESS,
        dampingRatio: Float = VOLUME_SPRING_DAMPING_RATIO,
    ) {
        animation.spring.setStiffness(stiffness).setDampingRatio(dampingRatio)
        if (animation.isRunning || value != target) animation.animateToFinalPosition(target)
    }

    fun snapTo(target: Float) {
        animation.cancel()
        holder.value = target
        onUpdate()
    }

    fun cancel() = animation.cancel()
}
