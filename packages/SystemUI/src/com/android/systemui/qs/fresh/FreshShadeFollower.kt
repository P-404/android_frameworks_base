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

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.view.Choreographer
import android.view.View
import android.view.animation.AnimationUtils
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.mutableFloatStateOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** P404: the shade's motion, one reveal shared by QS, header, stack, scrims and backdrop. */
object FreshShadeFollower {

    // The design's follower (rememberShadeFollower).
    private val TrackOmega = sqrt(700f)
    private val CatchUpOmega = sqrt(160f)

    // The design's settle spring (ShadeSettleSpec).
    private const val SettleDamping = .86f
    private const val SettleStiffness = 380f

    // The content's arrival: how far above its place it starts, and at what size.
    private const val SlideDp = 56f
    private const val StartScale = .94f
    // The blur each element comes out of.
    private const val EntryBlurDp = 6f

    // The reveal's speed is taken as 0 once it hasn't moved for this long.
    private const val VelocityTimeoutMs = 50L

    /** A follower: chases its target, critically damped, integrated analytically per frame. */
    private class Follower {
        val state = mutableFloatStateOf(0f)
        var target = 0f
        var velocity = 0f
        var catchUp = false

        val value: Float
            get() = state.floatValue

        val settled: Boolean
            get() = value == target && velocity == 0f

        fun snap(to: Float) {
            target = to
            velocity = 0f
            catchUp = false
            state.floatValue = to
        }

        fun step(dt: Float) {
            if (settled) return
            val d = value - target
            if (abs(d) > .12f) catchUp = true else if (abs(d) < .02f) catchUp = false
            val w = if (catchUp) CatchUpOmega else TrackOmega
            val b = velocity + w * d
            val e = exp(-w * dt)
            var next = target + (d + b * dt) * e
            velocity = (b - w * (d + b * dt)) * e
            if (abs(next - target) < 5e-4f && abs(velocity) < 5e-3f) {
                next = target
                velocity = 0f
                catchUp = false
            }
            state.floatValue = next
        }
    }

    private val reveal = mutableFloatStateOf(0f)
    // Its speed (1/s), for the settle spring to carry on from.
    private var revealVelocity = 0f
    private var revealMovedAt = 0L
    // The backdrop's own follower of the QS expansion (the design's backdropExpansion).
    private val backdropExpansion = Follower()
    // The QS expansion, raw: QS's own layout follows it.
    private val expansion = mutableFloatStateOf(0f)
    // The panel's own expansion fraction (heads-ups show as stock while it is 0).
    private var panel = 0f
    // Unlocked straight from the lockscreen: the panel still stands for the lockscreen while that
    // goes away, so the shade's content stays closed until the panel has collapsed.
    private var held = false

    @Volatile private var active = false

    // The StatusBarState the motion runs in (StatusBarState.SHADE, KEYGUARD or SHADE_LOCKED).
    private var barState = 0

    // Back on the lockscreen from the locked shade: the lockscreen's content comes back as if the
    // reveal still left it, from 30% (where it had gone) to 0.
    private val keyguardReturn = Follower()

    // The reveal, settling with the design's spring (released into the locked shade).
    private var settle: ValueAnimator? = null
    private var settleTo = 0f
    private var settleValue = 0f

    // The default display's status bar window, faded out as the shade opens.
    private var statusBarView: View? = null

    private val keyguardAlphaFlow = MutableStateFlow(Float.NaN)

    // The design's pivot for the whole content column (shadeFocus: 30% down the column), in the
    // shade window's coordinates; QS sets it, the notification stack shares it.
    private var pivotY = Float.NaN

    private val listeners = ArrayList<Runnable>()
    private var lastFrameNanos = -1L
    private var scheduled = false

    private val frameCallback =
        Choreographer.FrameCallback { frame ->
            scheduled = false
            val dt =
                if (lastFrameNanos < 0) 1 / 60f
                else ((frame - lastFrameNanos) / 1e9f).coerceIn(0f, 1 / 30f)
            lastFrameNanos = frame
            backdropExpansion.step(dt)
            keyguardReturn.step(dt)
            dispatch()
            if (!backdropExpansion.settled || !keyguardReturn.settled) {
                schedule()
            } else {
                lastFrameNanos = -1L
            }
        }

    /** The reveal (0 closed, 1 open). */
    @JvmStatic fun getReveal(): Float = reveal.floatValue

    /** The QS expansion (0 QQS, 1 QS), raw. */
    @JvmStatic fun getExpansion(): Float = expansion.floatValue

    /** The panel's own expansion fraction (0 closed; 0 while [holdClosed] holds). */
    @JvmStatic fun getPanel(): Float = if (held) 0f else panel

    /**
     * Whether the motion applies: the phone shade, unlocked or over the lockscreen. On the
     * lockscreen itself only while it is pulled down or its content still comes back.
     */
    @JvmStatic
    fun isActive(): Boolean =
        active &&
            (barState != KEYGUARD ||
                reveal.floatValue > 0f ||
                keyguardReturn.value > 0f)

    /** Whether the phone shade uses the motion at all (see [setActive]), in any of its states. */
    @JvmStatic fun isEnabled(): Boolean = active

    /** Whether the motion is active on the unlocked shade (StatusBarState.SHADE). */
    @JvmStatic fun isUnlockedShade(): Boolean = active && barState == SHADE

    /** Whether the motion runs on the lockscreen being pulled down (StatusBarState.KEYGUARD). */
    @JvmStatic fun isKeyguard(): Boolean = barState == KEYGUARD

    /**
     * Set by the stack: whether the phone shade uses the motion, and the StatusBarState it is in
     * ([barState]: StatusBarState.SHADE, KEYGUARD or SHADE_LOCKED).
     */
    @JvmStatic
    fun setActive(value: Boolean, barState: Int) {
        if (active == value && this.barState == barState) return
        active = value
        this.barState = barState
        dispatch()
    }

    /** Set by the panel when a finger starts to drag it. */
    @JvmStatic
    fun onTrackingStarted() {
        held = false
    }

    /** The panel's expansion fraction. */
    @JvmStatic
    fun setRevealTarget(value: Float) {
        if (value.isNaN()) return
        val v = value.coerceIn(0f, 1f)
        if (held) {
            panel = v
            if (v > 0f) return
            held = false
        }
        panel = v
        if (v == 0f) cancelSettle()
        followPanel()
    }

    /** The reveal is the panel's fraction, or while settling, moves along with it. */
    private fun followPanel() {
        val to =
            if (settle == null) panel
            else (settleValue + panel - settleTo).coerceIn(0f, 1f)
        val from = reveal.floatValue
        if (from == to) return
        val now = AnimationUtils.currentAnimationTimeMillis()
        val dt = now - revealMovedAt
        if (dt > VelocityTimeoutMs) revealVelocity = 0f
        else if (dt > 0) revealVelocity = (to - from) * 1000f / dt
        revealMovedAt = now
        reveal.floatValue = to
        dispatch()
    }

    private fun snapReveal(to: Float) {
        revealVelocity = 0f
        reveal.floatValue = to
    }

    /** Set by the status bar window controller once the default display's window is added. */
    @JvmStatic
    fun setStatusBarView(view: View) {
        statusBarView = view
        applyStatusBarAlpha()
    }

    /** The status bar blurs with what's behind the unlocked shade, and fades out in the blur. */
    private fun applyStatusBarAlpha() {
        val view = statusBarView ?: return
        val alpha = if (isUnlockedShade()) 1f - shadeProgress(getReveal(), 0f, .3f) else 1f
        if (view.transitionAlpha != alpha) view.transitionAlpha = alpha
    }

    /**
     * Set by the stack when the shade turns into the unlocked shade straight from the lockscreen
     * (unlocking): the reveal still holds the lockscreen's expansion and the unlock swipe may still
     * be tracking; the content closes at once (no QS showing through the unlock) and stays closed
     * until the panel has collapsed or a new drag takes it.
     */
    @JvmStatic
    fun holdClosed(panelFraction: Float) {
        cancelSettle()
        panel = panelFraction.coerceIn(0f, 1f)
        held = panel > 0f
        snapReveal(0f)
        dispatch()
    }

    /**
     * Set by the stack when the shade is let go of into the locked shade (released from the
     * lockscreen's pull, or opened by a tap there): the reveal settles from where it is to
     * [target] with the design's settle spring, carrying the reveal's speed.
     */
    @JvmStatic
    fun settleReveal(target: Float) {
        cancelSettle()
        val to = target.coerceIn(0f, 1f)
        panel = to
        val from = reveal.floatValue
        if (from == to) return
        val still =
            AnimationUtils.currentAnimationTimeMillis() - revealMovedAt > VelocityTimeoutMs
        val velocity = if (still) 0f else revealVelocity
        // In thousandths, for the spring's half-unit rest threshold.
        val animator = ValueAnimator.ofFloat(from, to)
        applySettleSpring(animator, from * 1000f, to * 1000f, velocity * 1000f)
        animator.addUpdateListener {
            settleValue = it.animatedValue as Float
            followPanel()
        }
        animator.addListener(
            object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (settle === animation) {
                        settle = null
                        followPanel()
                    }
                }
            }
        )
        settle = animator
        settleTo = to
        settleValue = from
        animator.start()
    }

    private fun cancelSettle() {
        val animator = settle ?: return
        settle = null
        animator.cancel()
    }

    /**
     * Set by the stack when the shade turns back into the lockscreen: the reveal is closed, and the
     * lockscreen's content comes back as it left ([returning] from the locked shade), or at once.
     */
    @JvmStatic
    fun returnToKeyguard(returning: Boolean) {
        cancelSettle()
        panel = 0f
        snapReveal(0f)
        if (returning) {
            keyguardReturn.snap(KeyguardContentEnd)
            keyguardReturn.target = 0f
            schedule()
        } else {
            keyguardReturn.snap(0f)
        }
        dispatch()
    }

    /** The QS expansion fraction. */
    @JvmStatic
    fun setExpansionTarget(value: Float) {
        // P404: QS's expansion fraction is 0/0 while its min and max heights match (relaid out).
        if (value.isNaN()) return
        val v = value.coerceIn(0f, 1f)
        if (v == expansion.floatValue) return
        expansion.floatValue = v
        backdropExpansion.target = v
        schedule()
        dispatch()
    }

    // ---- The design's curves --------------------------------------------------------------

    /** The design's shadeProgress: fast-out-slow-in over [start]..[end]. */
    @JvmStatic
    fun shadeProgress(value: Float, start: Float, end: Float): Float =
        FastOutSlowInEasing.transform(((value - start) / (end - start)).coerceIn(0f, 1f))

    /**
     * A row's fade, with a slight top-down stagger by [order] (the header and tile row 0: 0, tile
     * row 1: 1, the handle 2, the media 3, the notifications 4). Pulled down from the lockscreen,
     * the notifications must still be gone at [KeyguardContentEnd].
     */
    @JvmStatic
    fun entryAlpha(order: Int): Float {
        if (!isActive()) return 1f
        val start = entryStart(order)
        return shadeProgress(reveal.floatValue, start, start + .55f)
    }

    private fun entryStart(order: Int): Float = .05f + order * .0625f

    /**
     * The blur, in dp, an element comes out of as it fades in ([entryAlpha]'s [order]). It sharpens
     * last, so closing, elements blur first and then fade. None while they don't show.
     */
    @JvmStatic
    fun entryBlurDp(order: Int): Float {
        if (!isActive()) return 0f
        val start = entryStart(order)
        val value = reveal.floatValue
        return if (value <= start) 0f else EntryBlurDp * (1f - value) / (1f - start)
    }

    /**
     * The whole column's arrival: moves with the finger from the start and eases into place, so
     * the end of a drag doesn't stop it short.
     */
    private fun arrival(): Float {
        if (!isActive()) return 1f
        val left = 1f - reveal.floatValue
        return 1f - left * left
    }

    /** The column grows into its size with [arrival]. */
    @JvmStatic fun focusScale(): Float = StartScale + (1f - StartScale) * arrival()

    /** How far the column is from its place, in dp: it slides down into it with [arrival]. */
    @JvmStatic fun slideDp(): Float = -SlideDp * (1f - arrival())

    // ---- The lockscreen ------------------------------------------------------------------

    // The reveal by which the lockscreen's own content has gone, and the stack takes the shade's
    // layout.
    private const val KeyguardContentEnd = .3f

    /**
     * The lockscreen's own content (clock, its notifications) while pulled down: the backdrop, gone
     * by 30% of the reveal; coming back, the same way. 1 when the motion doesn't run there.
     */
    @JvmStatic
    fun keyguardContentAlpha(): Float {
        if (!isActive() || barState != KEYGUARD) return 1f
        return 1f -
            shadeProgress(maxOf(reveal.floatValue, keyguardReturn.value), 0f, KeyguardContentEnd)
    }

    /**
     * Whether the stack, pulled down from the lockscreen, takes the shade's layout: once the
     * lockscreen's content has gone (both are invisible at the switch).
     */
    @JvmStatic
    fun isKeyguardShadeLayout(): Boolean =
        isActive() && barState == KEYGUARD && reveal.floatValue >= KeyguardContentEnd

    /** [keyguardContentAlpha] while the motion runs on the lockscreen, NaN otherwise. */
    @JvmStatic
    fun keyguardAlpha(): StateFlow<Float> = keyguardAlphaFlow.asStateFlow()

    /** The column's pivot, in the shade window's coordinates (NaN until QS is placed). */
    @JvmStatic fun getPivotY(): Float = pivotY

    @JvmStatic
    fun setPivotY(value: Float) {
        if (pivotY == value) return
        pivotY = value
        dispatch()
    }

    /** The shade's scrim: the design's backdrop tint, full at 85% of the reveal. */
    @JvmStatic
    fun scrimFraction(): Float = if (isActive()) shadeProgress(reveal.floatValue, 0f, .85f) else 1f

    /** The backdrop's depth: blur and zoom, in step with its tint. */
    @JvmStatic
    fun backdropDepth(): Float = shadeProgress(reveal.floatValue, 0f, .85f)

    /** The backdrop blur radius in dp: 48dp, 60dp with QS expanded, times [backdropDepth]. */
    @JvmStatic
    fun backdropBlurDp(): Float = (48f + 12f * backdropExpansion.value) * backdropDepth()

    /**
     * The backdrop's scale: the design's backdrop goes from 1.04 at rest to 1 at full depth, so
     * relative to rest it recedes to 1/1.04.
     */
    @JvmStatic fun backdropScale(): Float = (1.04f - .04f * backdropDepth()) / 1.04f

    // ---- The settle spring ----------------------------------------------------------------

    /**
     * Sets [animator] (from [from] to [to], in px) to the design's settle spring, starting at
     * [velocity] (px/s, in the direction of the values). Its duration lasts until the spring
     * rests within half a pixel; with [clampedAtTarget] (the value can't go past [to]), until it
     * first reaches [to], as the overshoot wouldn't show but would keep catching touches.
     */
    @JvmStatic
    @JvmOverloads
    fun applySettleSpring(
        animator: ValueAnimator,
        from: Float,
        to: Float,
        velocity: Float,
        clampedAtTarget: Boolean = false,
    ) {
        val d = from - to
        if (d == 0f) return
        val w0 = sqrt(SettleStiffness)
        val zeta = SettleDamping
        val wd = w0 * sqrt(1f - zeta * zeta)
        val c = (velocity + zeta * w0 * d) / wd
        var duration = 0f
        while (duration < 2f) {
            duration += .001f
            if (clampedAtTarget && springX(d, c, w0, zeta, wd, duration) / d <= 0f) break
            if (abs(springX(d, c, w0, zeta, wd, duration)) < .5f &&
                abs(springV(d, c, w0, zeta, wd, duration)) < 10f
            ) {
                break
            }
        }
        val total = duration
        animator.duration = (total * 1000).toLong().coerceAtLeast(1L)
        animator.interpolator = TimeInterpolator { f ->
            if (f >= 1f) 1f
            else (1f - springX(d, c, w0, zeta, wd, f * total) / d).coerceIn(-.5f, 1f)
        }
    }

    // Underdamped spring from displacement [d] (to the target) with initial velocity
    // [c] * [wd] - [zeta] * [w0] * [d]: displacement and velocity at [t] seconds.
    private fun springX(d: Float, c: Float, w0: Float, zeta: Float, wd: Float, t: Float) =
        exp(-zeta * w0 * t) * (d * cos(wd * t) + c * sin(wd * t))

    private fun springV(d: Float, c: Float, w0: Float, zeta: Float, wd: Float, t: Float) =
        exp(-zeta * w0 * t) *
            ((c * wd - zeta * w0 * d) * cos(wd * t) - (d * wd + zeta * w0 * c) * sin(wd * t))

    // ---- Listeners ------------------------------------------------------------------------

    /** [listener] runs on every frame the motion moves. */
    @JvmStatic
    fun addListener(listener: Runnable) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    @JvmStatic
    fun removeListener(listener: Runnable) {
        listeners.remove(listener)
    }

    private fun schedule() {
        if (scheduled) return
        scheduled = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun dispatch() {
        applyStatusBarAlpha()
        keyguardAlphaFlow.value =
            if (isActive() && barState == KEYGUARD) keyguardContentAlpha() else Float.NaN
        for (i in listeners.indices) listeners[i].run()
    }

    // StatusBarState values.
    private const val SHADE = 0
    private const val KEYGUARD = 1
}
