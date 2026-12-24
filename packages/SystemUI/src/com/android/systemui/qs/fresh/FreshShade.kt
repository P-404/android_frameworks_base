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

/*
 * The Fresh shade design: palette, springs and the progress-driven motion, ported from the Compose
 * preview app (ShadeMotion.kt / FreshShade.kt). Values are the design's; keep them in sync with it.
 */
package com.android.systemui.qs.fresh

import android.content.Context
import android.content.res.Configuration
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Shade colours. The shade draws no panel of its own: these sit over the blurred backdrop. */
@Immutable
data class FreshColors(
    val ink: Color,
    val secondary: Color,
    /** Wide tiles, brightness track and footer buttons. */
    val surface: Color,
    /** Round tiles while off. */
    val off: Color,
    val accent: Color = Color(0xFF4C5CF0),
    val onAccent: Color = Color.White,
)

private val LightColors =
    FreshColors(
        ink = Color(0xFF161829),
        secondary = Color(0xFF4A4F68),
        surface = Color.White.copy(alpha = .55f),
        off = Color.White.copy(alpha = .60f),
    )

private val DarkColors =
    FreshColors(
        ink = Color.White,
        secondary = Color.White.copy(alpha = .72f),
        surface = Color.White.copy(alpha = .14f),
        off = Color.White.copy(alpha = .18f),
    )

/** Brightness fill and icon, the same in light and dark. */
val FreshBrightnessFill = Color.White.copy(alpha = .96f)
val FreshBrightnessIcon = Color(0xFF3D3B4F)

/**
 * The design's accent is the wallpaper hue at mid lightness, legible under white icons in both
 * themes: Monet's accent1 700 tone (600 read too light against the shade), not the theme's
 * primary (which turns pastel in dark mode).
 */
@Composable
@ReadOnlyComposable
fun freshColors(): FreshColors {
    // Tiles, brightness track and footer buttons are the same glass as the notification cards
    // and the "Clear all" button: the theme's surface effect 1, over the shade's blur.
    val glass = colorResource(com.android.internal.R.color.customColorSurfaceEffect1)
    return (if (isSystemInDarkTheme()) DarkColors else LightColors)
        .copy(
            surface = glass,
            off = glass,
            accent = colorResource(android.R.color.system_accent1_700),
        )
}

/** Rows of tiles the collapsed shade shows; the rows below them unfold as QS expands. */
const val FreshCollapsedRows = 2

/**
 * The shade's two gesture fractions, read only in layout/draw: [reveal] 0 (closed) to 1 (collapsed
 * shade shown), [expansion] 0 (collapsed) to 1 (Quick Settings fully expanded).
 */
@Stable
class ShadeFractions(val reveal: () -> Float, val expansion: () -> Float)

/** Hosts that don't animate the shade leave everything fully revealed and expanded. */
val LocalShadeFractions = staticCompositionLocalOf { ShadeFractions({ 1f }, { 1f }) }

// Critically damped: colour lerps must never overshoot.
val ToggleSpec = spring<Float>(dampingRatio = 1f, stiffness = 500f)

// Quick, firm press; soft springy release.
val PressSpec = spring<Float>(dampingRatio = 1f, stiffness = 1400f)
val ReleaseSpec = spring<Float>(dampingRatio = .5f, stiffness = 420f)

fun shadeProgress(value: Float, start: Float = 0f, end: Float = 1f): Float =
    FastOutSlowInEasing.transform(((value - start) / (end - start)).coerceIn(0f, 1f))

/** The grid row of each item, for [spans] laid out in [columns] like a spanned grid does. */
fun spanRows(spans: List<Int>, columns: Int): IntArray {
    var row = 0
    var slot = 0
    return IntArray(spans.size) { i ->
        if (slot + spans[i] > columns) {
            row++
            slot = 0
        }
        slot += spans[i]
        row
    }
}

/** Linear progress of [value] over [start]..1-[endDelay]. */
fun touchProgress(value: Float, start: Float, endDelay: Float = 0f): Float =
    ((value - start) / (1f - start - endDelay)).coerceIn(0f, 1f)

/**
 * The layer's blur as it enters with the reveal (FreshShadeFollower#entryBlurDp). Set per element:
 * its content is drawn once, and only the blurred copy of it again as the reveal moves.
 */
private fun GraphicsLayerScope.entryBlur(order: Int) {
    val radius = FreshShadeFollower.entryBlurDp(order).dp.toPx()
    renderEffect = if (radius > .5f) BlurEffect(radius, radius, TileMode.Decal) else null
}

/**
 * The design's shadeEntry: fades in out of a blur with the reveal, staggered by [order] (tile rows 0 and 1, the
 * handle 2, the media 3, the notifications 4).
 */
fun Modifier.freshEntry(order: Int): Modifier = graphicsLayer {
    alpha = FreshShadeFollower.entryAlpha(order)
    entryBlur(order)
}

/**
 * The design's shadeFocus on the reveal, for the whole content column (QS here; the notification
 * stack applies the same to its rows): slides down into place and grows around a point 30% down
 * the column. [setsPivot]: this column is the one the pivot is measured from (the collapsed QS,
 * top of the column).
 */
fun Modifier.freshFocus(setsPivot: Boolean): Modifier = composed {
    val view = LocalView.current
    // Window top and height of this column.
    val placed = remember { floatArrayOf(Float.NaN, 0f) }
    this.onPlaced { coordinates ->
            val top = coordinates.positionInWindow().y
            placed[0] = top
            placed[1] = coordinates.size.height.toFloat()
            if (setsPivot) {
                val windowHeight = view.rootView.height.toFloat()
                if (windowHeight > top) {
                    FreshShadeFollower.setPivotY(top + .3f * (windowHeight - top))
                }
            }
        }
        .graphicsLayer {
            val scale = FreshShadeFollower.focusScale()
            scaleX = scale
            scaleY = scale
            val pivot = FreshShadeFollower.getPivotY()
            transformOrigin =
                TransformOrigin(
                    .5f,
                    if (pivot.isNaN() || placed[0].isNaN() || placed[1] <= 0f) .3f
                    else (pivot - placed[0]) / placed[1],
                )
            translationY = FreshShadeFollower.slideDp().dp.toPx()
        }
}

private val ExpandEasing = CubicBezierEasing(.2f, 0f, 0f, 1f)
private const val ExpandStartScale = .95f

/** P404: grows from 95% as QS expands, around [pivotX], [pivotY] (px, in this layer). */
fun GraphicsLayerScope.expandScale(expansion: Float, pivotX: Float, pivotY: Float) {
    if (size.width <= 0f || size.height <= 0f) return
    val scale = ExpandStartScale + (1f - ExpandStartScale) * ExpandEasing.transform(expansion)
    scaleX = scale
    scaleY = scale
    transformOrigin = TransformOrigin(pivotX / size.width, pivotY / size.height)
}

/** P404: collapsed QS fades and shrinks as one block under notifications scrolling over it. */
fun Modifier.freshCovered(): Modifier = graphicsLayer {
    val left = 1f - FreshShadeMotion.getCoverFraction()
    alpha = ExpandEasing.transform(left)
    if (size.width > 0f && size.height > 0f) {
        expandScale(left, size.width / 2f, size.height / 2f)
    }
}

/** P404: a tile's part of the shade motion; rows below QQS fade and grow in as one block. */
fun Modifier.freshTileMotion(
    fractions: ShadeFractions,
    row: Int,
    rowCount: Int,
    column: Int,
    columns: Int,
    cell: Dp,
    gap: Dp,
    rtl: Boolean,
    unfoldBelow: Boolean,
): Modifier {
    if (!unfoldBelow || row < FreshCollapsedRows) {
        return graphicsLayer {
            alpha = FreshShadeFollower.entryAlpha(row)
            entryBlur(row)
        }
    }
    // With the reveal too: the shade can open straight into QS, and close straight from it.
    val order = row.coerceAtMost(4)
    return graphicsLayer {
        val expansion = fractions.expansion().coerceIn(0f, 1f)
        alpha = ExpandEasing.transform(expansion) * FreshShadeFollower.entryAlpha(order)
        // The grid's centre, from this tile's start and top.
        val step = (cell + gap).toPx()
        val x = (columns * step - gap.toPx()) / 2f - column * step
        val y = (rowCount * step - gap.toPx()) / 2f - row * step
        expandScale(expansion, if (rtl) size.width - x else x, y)
        entryBlur(order)
    }
}

/** P404: the page dots under the grid fade in with the expansion and grow with the tiles. */
fun Modifier.freshBelowTiles(fractions: ShadeFractions): Modifier = composed {
    val gridHeight = remember { floatArrayOf(0f) }
    onPlaced { gridHeight[0] = it.positionInParent().y }
        .graphicsLayer {
            val expansion = fractions.expansion().coerceIn(0f, 1f)
            alpha = expansion * FreshShadeFollower.entryAlpha(4)
            expandScale(expansion, size.width / 2f, -gridHeight[0] / 2f)
        }
}

/** P404: the footer's buttons fade in from 90%. */
fun Modifier.freshFooter(fractions: ShadeFractions): Modifier =
    graphicsLayer {
        alpha = touchProgress(fractions.expansion(), .9f) * FreshShadeFollower.entryAlpha(4)
    }

/**
 * The design's motion for the View-based parts of the shade (the notification stack), which sit
 * in the same column as QS in the design and so share its timings and pivot.
 */
object FreshShadeMotion {
    private val coverFraction = mutableFloatStateOf(0f)
    private val coverListeners = ArrayList<Runnable>()

    /**
     * How much the notifications cover the collapsed shade as they scroll up over it: 0 at rest,
     * 1 once they reach the header. Snapshot state, so Compose layers redraw as it moves.
     */
    @JvmStatic fun getCoverFraction(): Float = coverFraction.floatValue

    @JvmStatic
    fun setCoverFraction(value: Float) {
        if (coverFraction.floatValue == value) return
        coverFraction.floatValue = value
        for (i in coverListeners.indices) coverListeners[i].run()
    }

    private val handleTop = mutableFloatStateOf(Float.NaN)

    /**
     * Where the handle riding above the notifications sits on them: their top in QS's coordinates,
     * held where they were open while the shade closes in place. Snapshot state.
     */
    @JvmStatic fun getHandleTop(): Float = handleTop.floatValue

    @JvmStatic
    fun setHandleTop(value: Float) {
        handleTop.floatValue = value
    }

    /** P404: the handle drawn by the stack, to move with its cards; NaN without QS. */
    @JvmStatic var ridingHandlePanelTop = Float.NaN

    /** P404: the handle's colour: the shade's secondary ink at half its alpha (freshColors). */
    @JvmStatic
    fun handleColor(context: Context): Int {
        val night =
            context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
        return if (night) android.graphics.Color.argb(.36f, 1f, 1f, 1f)
        else android.graphics.Color.argb(0x80, 0x4A, 0x4F, 0x68)
    }

    @JvmStatic
    fun addCoverListener(listener: Runnable) {
        coverListeners.add(listener)
    }

    /** P404: the alpha of what the notifications cover, on the QS expansion's curve. */
    @JvmStatic fun coverAlpha(): Float = ExpandEasing.transform(1f - getCoverFraction())

    /** P404: the bottom of a camera cutout in the handle's way, in the window; 0 without one. */
    @JvmStatic var cutoutBottom = 0

    /** P404: the collapsed shade's handle row, and its pill's bottom below the row's centre. */
    var handleRow: LayoutCoordinates? = null
    var handlePillBottom = 0f

    /** P404: the resting pill's bottom in the window, where the riding one starts from. */
    @JvmStatic
    fun getHandleRestBottom(): Float {
        val row = handleRow?.takeIf { it.isAttached } ?: return Float.NaN
        return row.positionInWindow().y + row.size.height / 2f + handlePillBottom
    }
}
