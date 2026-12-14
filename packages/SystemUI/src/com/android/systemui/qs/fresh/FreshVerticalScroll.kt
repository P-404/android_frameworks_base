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

package com.android.systemui.qs.fresh

import android.graphics.RectF

/** P404: QS areas that scroll vertically by themselves (the smart tile's cards). */
object FreshVerticalScroll {

    /** Whether an area can scroll: [forward] towards its end (a drag upwards), else back. */
    fun interface CanScroll {
        fun canScroll(forward: Boolean): Boolean
    }

    private class Area(val bounds: RectF, var canScroll: CanScroll)

    private val areas = HashMap<Any, Area>()

    /** Sets [key]'s area, in its window, or removes it ([bounds] null). */
    @JvmStatic
    fun update(key: Any, bounds: RectF?, canScroll: CanScroll) {
        if (bounds == null || bounds.isEmpty) {
            areas.remove(key)
            return
        }
        val area = areas[key]
        if (area == null) {
            areas[key] = Area(RectF(bounds), canScroll)
        } else {
            area.bounds.set(bounds)
            area.canScroll = canScroll
        }
    }

    @JvmStatic
    fun remove(key: Any) {
        areas.remove(key)
    }

    /** Whether [x], [y] is on an area. */
    @JvmStatic
    fun contains(x: Float, y: Float): Boolean = areas.values.any { it.bounds.contains(x, y) }

    /**
     * Whether a vertical drag that started at [x], [y] and has moved by [dy] (down positive)
     * scrolls an area there.
     */
    @JvmStatic
    fun canScroll(x: Float, y: Float, dy: Float): Boolean =
        areas.values.any { it.bounds.contains(x, y) && it.canScroll.canScroll(dy < 0f) }
}
