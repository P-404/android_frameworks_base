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

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import androidx.annotation.DimenRes
import com.android.systemui.res.R
import kotlin.math.roundToInt

/**
 * The soft shadows around the glass of the Volume Dialog, for the background of [host]. They are
 * all drawn here, below every piece and only outside of them: elevation would show through the
 * glass, and would darken the neighbours.
 */
class VolumeShadowDrawable(
    private val host: View,
    private val panel: VolumeSlidersPanel,
    private val ringer: View,
    private val expandButton: View,
) : Drawable() {
    private val resources = host.resources
    private val offset = resources.getDimension(R.dimen.volume_dialog_shadow_offset)
    private val color = host.context.getColor(R.color.volume_dialog_shadow)
    private val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = this@VolumeShadowDrawable.color
            maskFilter =
                BlurMaskFilter(
                    resources.getDimension(R.dimen.volume_dialog_shadow_blur),
                    BlurMaskFilter.Blur.NORMAL,
                )
        }

    private val panelShape = Shape(panel.glass, R.dimen.volume_dialog_panel_radius)
    private val sliderShape = Shape(panel.sliders[0], R.dimen.volume_dialog_panel_slider_radius)
    private val controlShapes =
        listOf(
            Shape(ringer, R.dimen.volume_dialog_ringer_pill_radius),
            Shape(expandButton, R.dimen.volume_dialog_expand_button_radius),
        )
    private val path = Path()

    override fun draw(canvas: Canvas) {
        val controls = controlShapes.filter { it.view.isShown }
        (controls + sliderShape + panelShape).forEach { it.update() }
        val panelAlpha = panel.glass.alpha

        canvas.save()
        path.rewind()
        (controls + sliderShape).forEach { it.addTo(path) }
        canvas.clipOutPath(path)
        // The shadow moves from the slider to the panel as that fades in
        sliderShape.drawShadow(canvas, 1f - panelAlpha)
        if (panelAlpha > 0f) {
            path.rewind()
            panelShape.addTo(path)
            canvas.clipOutPath(path)
            panelShape.drawShadow(canvas, panelAlpha)
        }
        controls.forEach { it.drawShadow(canvas, 1f) }
        canvas.restore()
    }

    private inner class Shape(val view: View, @DimenRes radiusRes: Int) {
        private val radius = resources.getDimension(radiusRes)
        private val rect = RectF()

        fun update() {
            rect.set(0f, 0f, view.width.toFloat(), view.height.toFloat())
            var current: View? = view
            while (current != null && current !== host) {
                rect.offset(current.x, current.y)
                current = current.parent as? View
            }
        }

        fun addTo(path: Path) = path.addRoundRect(rect, radius, radius, Path.Direction.CW)

        fun drawShadow(canvas: Canvas, strength: Float) {
            if (strength <= 0f) return
            paint.alpha = (Color.alpha(color) * strength).roundToInt()
            canvas.drawRoundRect(
                rect.left,
                rect.top + offset,
                rect.right,
                rect.bottom + offset,
                radius,
                radius,
                paint,
            )
        }
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
