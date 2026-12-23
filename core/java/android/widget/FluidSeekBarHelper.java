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

package android.widget;

import android.animation.ValueAnimator;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.view.animation.PathInterpolator;

/** P404: draws and drives a stock {@link SeekBar} as a thick, springy, stretchy pill. */
final class FluidSeekBarHelper {

    private static final float BACKGROUND_ENLARGE_SCALE = 1.4f;
    private static final long ENLARGE_MILLIS = 183;
    // Springs of response 0.1s, 0.2s and 0.3s with no bounce: (2π / response)².
    private static final float FOLLOW_STIFFNESS = 3948f;
    private static final float THUMB_STIFFNESS = 987f;
    private static final float SETTLE_STIFFNESS = 439f;
    // The bar moves a fifth of the way the finger goes past an end.
    private static final float RUBBER_BAND = 5f;
    private static final float MIN_FLING_VELOCITY = 100f; // dp/s
    private static final float MAX_FLING_VELOCITY = 8000f; // dp/s
    private static final float FLING_FRICTION = 6f;
    private static final float EDGE_BOUNCE = 0.15f;
    private static final long MIN_TICK_INTERVAL_MILLIS = 20;
    private static final float BACKGROUND_ALPHA = 0.15f;
    private static final int THUMB_COLOR = 0xFFFFFFFF;
    private static final int THUMB_DISABLED_COLOR = 0x8AFFFFFF;
    private static final int THUMB_SHADOW_COLOR = 0x1A000000;

    private final AbsSeekBar mView;
    private final Drawable mStockTrack;
    private final Drawable mStockThumb;
    private boolean mRetired;

    private final float mDensity;
    private final float mBarHeight;
    private final float mMaxBackgroundHeight;
    private final float mSidePadding;
    private final int mMinHeight;
    private final float mThumbRadius;
    private final float mThumbMaxRadius;
    private final float mMaxStretch;
    private final float mMaxThinning;
    private final int mTouchSlop;
    private final int mAccentColor;
    private final int mNormalColor;

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();

    /** The fraction the fill is drawn at. */
    private final Spring mDrawn = new Spring();
    /** How far the bar is stretched past its end (positive) or its start (negative). */
    private final Spring mStretch = new Spring();
    private final Spring mThumb = new Spring();

    private float mBackgroundHeight;
    private final ValueAnimator mEnlarge = new ValueAnimator();

    private VelocityTracker mVelocityTracker;
    private float mDownX;
    private boolean mDragging;
    private boolean mTracking;
    private boolean mFlinging;
    private float mFlingFraction;
    private float mFlingVelocity;
    private long mLastTickTime;
    private long mLastFrameNanos;
    private boolean mFrameScheduled;
    private boolean mSnapNextDraw = true;

    private final Choreographer.FrameCallback mFrameCallback = this::doFrame;

    /** Returns a helper if the seek bar still uses the stock Material track and thumb. */
    static FluidSeekBarHelper maybeCreate(AbsSeekBar view, int trackRes, int thumbRes,
            boolean hasTickMark) {
        if (hasTickMark || view.getProgressDrawable() == null || view.getThumb() == null
                || trackRes != com.android.internal.R.drawable.seekbar_track_material
                || thumbRes != com.android.internal.R.drawable.seekbar_thumb_material_anim) {
            return null;
        }
        return new FluidSeekBarHelper(view);
    }

    private FluidSeekBarHelper(AbsSeekBar view) {
        mView = view;
        mStockTrack = view.getProgressDrawable();
        mStockThumb = view.getThumb();
        mDensity = view.getResources().getDisplayMetrics().density;
        mBarHeight = 20f * mDensity;
        mMaxBackgroundHeight = mBarHeight * BACKGROUND_ENLARGE_SCALE;
        mSidePadding = mMaxBackgroundHeight / 2f;
        mMinHeight = Math.round(36f * mDensity);
        mThumbRadius = 6f * mDensity;
        mThumbMaxRadius = 8f * mDensity;
        mMaxStretch = 10f * mDensity;
        mMaxThinning = 1.5f * mDensity;
        mTouchSlop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        mBackgroundHeight = mBarHeight;
        mPaint.setDither(true);

        final TypedArray a = view.getContext().obtainStyledAttributes(new int[] {
                com.android.internal.R.attr.colorControlActivated,
                com.android.internal.R.attr.colorControlNormal });
        mAccentColor = a.getColor(0, 0xFF808080);
        mNormalColor = a.getColor(1, 0xFF808080);
        a.recycle();

        mEnlarge.setDuration(ENLARGE_MILLIS);
        mEnlarge.setInterpolator(new PathInterpolator(0.33f, 0f, 0.67f, 1f));
        mEnlarge.addUpdateListener(animation -> {
            mBackgroundHeight = (float) animation.getAnimatedValue();
            mView.invalidate();
        });
        mThumb.snap(mThumbRadius);
        mDrawn.snap(progressFraction());
        view.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(android.view.View v) {
                mSnapNextDraw = true;
            }

            @Override
            public void onViewDetachedFromWindow(android.view.View v) {
                reset();
            }
        });
    }

    /** Whether the seek bar still looks stock; once it does not, it never comes back. */
    boolean isActive() {
        if (mRetired) return false;
        if (mView.getProgressDrawable() != mStockTrack || mView.getThumb() != mStockThumb
                || mView.getTickMark() != null) {
            mRetired = true;
            reset();
            return false;
        }
        return true;
    }

    int measureHeight(int heightMeasureSpec) {
        final int wanted = mMinHeight + mView.getPaddingTop() + mView.getPaddingBottom();
        final int size = android.view.View.MeasureSpec.getSize(heightMeasureSpec);
        final int mode = android.view.View.MeasureSpec.getMode(heightMeasureSpec);
        if (mode == android.view.View.MeasureSpec.EXACTLY) return size;
        if (mode == android.view.View.MeasureSpec.AT_MOST) return Math.min(wanted, size);
        return wanted;
    }


    private void reset() {
        mEnlarge.cancel();
        recycleTracker();
        if (mFlinging) stopFling();
        if (mTracking) stopTracking();
        mDragging = false;
        mBackgroundHeight = mBarHeight;
        mStretch.snap(0f);
        mThumb.snap(mThumbRadius);
        mDrawn.snap(progressFraction());
    }

    void draw(Canvas canvas) {
        if (!mDragging && !mFlinging) {
            final float target = progressFraction();
            if (mDrawn.mTarget != target) {
                if (mSnapNextDraw) mDrawn.snap(target);
                else mDrawn.animateTo(target, SETTLE_STIFFNESS);
            }
        }
        mSnapNextDraw = false;

        final AbsSeekBar v = mView;
        final boolean rtl = v.isLayoutRtl();
        final float left = v.getPaddingLeft() + mSidePadding;
        final float right = v.getWidth() - v.getPaddingRight() - mSidePadding;
        final float centerY = v.getPaddingTop()
                + (v.getHeight() - v.getPaddingTop() - v.getPaddingBottom()) / 2f;
        final float seekWidth = right - left;
        final float over = mStretch.mValue;
        final float thin = mMaxThinning * Math.min(Math.abs(over) / mMaxStretch, 1f);
        // Positive stretch pulls the end of the bar outwards, negative the start.
        final float endShift = Math.max(over, 0f);
        final float startShift = Math.min(over, 0f);
        final float stretchLeft = rtl ? -endShift : startShift;
        final float stretchRight = rtl ? -startShift : endShift;
        final boolean enabled = v.isEnabled();
        final float disabledAlpha = enabled ? 1f : 0.38f;

        mPaint.setColor(withAlpha(backgroundColor(), disabledAlpha));
        final float bgHalf = mBackgroundHeight / 2f - thin;
        mRect.set(left - mBackgroundHeight / 2f + stretchLeft, centerY - bgHalf,
                right + mBackgroundHeight / 2f + stretchRight, centerY + bgHalf);
        canvas.drawRoundRect(mRect, bgHalf, bgHalf, mPaint);

        final float fraction = clamp(mDrawn.mValue);
        final float half = mBarHeight / 2f - thin;
        final float thumbX;
        if (rtl) {
            thumbX = right - fraction * seekWidth - endShift;
            mRect.set(thumbX - mBarHeight / 2f, centerY - half,
                    right + mBarHeight / 2f - startShift, centerY + half);
        } else {
            thumbX = left + fraction * seekWidth + endShift;
            mRect.set(left - mBarHeight / 2f + startShift, centerY - half,
                    thumbX + mBarHeight / 2f, centerY + half);
        }
        mPaint.setColor(withAlpha(progressColor(), disabledAlpha));
        canvas.drawRoundRect(mRect, half, half, mPaint);

        mPaint.setColor(enabled ? THUMB_COLOR : THUMB_DISABLED_COLOR);
        if (enabled) mPaint.setShadowLayer(4f * mDensity, 0f, 2f * mDensity, THUMB_SHADOW_COLOR);
        canvas.drawCircle(thumbX, centerY, mThumb.mValue, mPaint);
        mPaint.clearShadowLayer();
    }

    private int progressColor() {
        final android.content.res.ColorStateList tint = mView.getProgressTintList();
        return tint != null ? tint.getColorForState(mView.getDrawableState(), mAccentColor)
                : mAccentColor;
    }

    private int backgroundColor() {
        final android.content.res.ColorStateList tint = mView.getProgressBackgroundTintList();
        return tint != null ? withAlpha(tint.getColorForState(mView.getDrawableState(),
                mNormalColor), BACKGROUND_ALPHA * 2f) : withAlpha(mNormalColor, BACKGROUND_ALPHA);
    }

    boolean onTouchEvent(MotionEvent event) {
        if (mVelocityTracker == null) mVelocityTracker = VelocityTracker.obtain();
        mVelocityTracker.addMovement(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                stopFling();
                mDownX = event.getX();
                mDragging = false;
                if (Math.abs(event.getX() - thumbX()) <= mSidePadding) {
                    mThumb.animateTo(mThumbMaxRadius, THUMB_STIFFNESS);
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (!mDragging && Math.abs(event.getX() - mDownX) > mTouchSlop) {
                    mDragging = true;
                    if (mView.getParent() != null) {
                        mView.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    enlargeTo(mMaxBackgroundHeight);
                    mDrawn.mVelocity = 0f;
                    startTracking();
                }
                if (mDragging) dragTo(fingerFraction(event.getX()));
                break;
            case MotionEvent.ACTION_UP: {
                mVelocityTracker.computeCurrentVelocity(1000, MAX_FLING_VELOCITY * mDensity);
                final float velocity = mVelocityTracker.getXVelocity();
                recycleTracker();
                if (mDragging) {
                    release(velocity);
                } else {
                    mThumb.animateTo(mThumbRadius, THUMB_STIFFNESS);
                    startTracking();
                    setFraction(clamp(fingerFraction(event.getX())));
                    stopTracking();
                }
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                recycleTracker();
                if (mDragging) release(0f);
                else mThumb.animateTo(mThumbRadius, THUMB_STIFFNESS);
                break;
        }
        return true;
    }

    private void dragTo(float raw) {
        final float fraction = clamp(raw);
        final float overPx = (raw - fraction) * seekWidth() / RUBBER_BAND;
        mStretch.snap(overPx == 0f ? 0f : rubberBand(overPx));
        mDrawn.animateTo(fraction, FOLLOW_STIFFNESS);
        setFraction(fraction);
    }

    private void release(float velocityPx) {
        mDragging = false;
        enlargeTo(mBarHeight);
        mThumb.animateTo(mThumbRadius, THUMB_STIFFNESS);
        mStretch.animateTo(0f, SETTLE_STIFFNESS);
        final float width = seekWidth();
        final float velocity = mView.isLayoutRtl() ? -velocityPx : velocityPx;
        if (Math.abs(velocity) >= MIN_FLING_VELOCITY * mDensity && width > 0f) {
            mFlinging = true;
            mFlingFraction = mDrawn.mTarget;
            mFlingVelocity = velocity / width;
            scheduleFrame();
        } else {
            stopTracking();
        }
    }

    private void stopFling() {
        if (!mFlinging) return;
        mFlinging = false;
        stopTracking();
    }

    private void stepFling(float dt) {
        mFlingFraction += mFlingVelocity * dt;
        mFlingVelocity *= (float) Math.exp(-FLING_FRICTION * dt);
        final float clamped = clamp(mFlingFraction);
        final boolean hitEdge = clamped != mFlingFraction;
        if (hitEdge) {
            // Spend what is left of the throw on stretching the bar.
            mStretch.mVelocity = mFlingVelocity * seekWidth() * EDGE_BOUNCE;
            mStretch.animateTo(0f, SETTLE_STIFFNESS);
        }
        mFlingFraction = clamped;
        mDrawn.animateTo(clamped, FOLLOW_STIFFNESS);
        setFraction(clamped);
        if (hitEdge || Math.abs(mFlingVelocity) * seekWidth()
                < MIN_FLING_VELOCITY * mDensity / 4f) {
            mFlinging = false;
            stopTracking();
        }
    }

    private void startTracking() {
        if (mTracking) return;
        mTracking = true;
        mView.onStartTrackingTouch();
    }

    private void stopTracking() {
        if (!mTracking) return;
        mTracking = false;
        mView.onStopTrackingTouch();
        mView.invalidate();
    }

    private void setFraction(float fraction) {
        final int min = mView.getMin();
        final int progress = Math.round(min + fraction * (mView.getMax() - min));
        if (mView.setProgressInternal(progress, true, false)) tick();
    }

    private void tick() {
        final long now = SystemClock.uptimeMillis();
        if (now - mLastTickTime < MIN_TICK_INTERVAL_MILLIS) return;
        mLastTickTime = now;
        mView.performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK);
    }

    // Geometry

    private float seekWidth() {
        return Math.max(mView.getWidth() - mView.getPaddingLeft() - mView.getPaddingRight()
                - 2f * mSidePadding, 0f);
    }

    private float fingerFraction(float x) {
        final float width = seekWidth();
        if (width <= 0f) return 0f;
        final float fromLeft = (x - mView.getPaddingLeft() - mSidePadding) / width;
        return mView.isLayoutRtl() ? 1f - fromLeft : fromLeft;
    }

    private float thumbX() {
        final float offset = clamp(mDrawn.mValue) * seekWidth();
        return mView.isLayoutRtl()
                ? mView.getWidth() - mView.getPaddingRight() - mSidePadding - offset
                : mView.getPaddingLeft() + mSidePadding + offset;
    }

    private float progressFraction() {
        final int range = mView.getMax() - mView.getMin();
        return range > 0 ? clamp((mView.getProgress() - mView.getMin()) / (float) range) : 0f;
    }

    private float rubberBand(float px) {
        final float magnitude = mMaxStretch * (1f - (float) Math.exp(-Math.abs(px) / mMaxStretch));
        return px < 0f ? -magnitude : magnitude;
    }

    private void enlargeTo(float height) {
        mEnlarge.cancel();
        mEnlarge.setFloatValues(mBackgroundHeight, height);
        mEnlarge.start();
    }

    private void recycleTracker() {
        if (mVelocityTracker != null) {
            mVelocityTracker.recycle();
            mVelocityTracker = null;
        }
    }

    private static float clamp(float f) {
        return Math.max(0f, Math.min(f, 1f));
    }

    private static int withAlpha(int color, float alpha) {
        final int a = Math.round(((color >>> 24) & 0xFF) * Math.min(alpha, 1f));
        return (a << 24) | (color & 0x00FFFFFF);
    }

    // Springs, stepped on the display frames

    private void doFrame(long now) {
        mFrameScheduled = false;
        final float dt = mLastFrameNanos == 0L ? 1f / 60f
                : Math.min((now - mLastFrameNanos) / 1e9f, 1f / 30f);
        mLastFrameNanos = now;
        if (mFlinging) stepFling(dt);
        final boolean moving = mDrawn.step(dt) | mStretch.step(dt) | mThumb.step(dt);
        mView.invalidate();
        if (moving || mFlinging) scheduleFrame();
        else mLastFrameNanos = 0L;
    }

    private void scheduleFrame() {
        if (mFrameScheduled) return;
        mFrameScheduled = true;
        Choreographer.getInstance().postFrameCallback(mFrameCallback);
    }

    private final class Spring {
        float mValue;
        float mVelocity;
        float mTarget;
        private float mStiffness = SETTLE_STIFFNESS;

        void snap(float to) {
            mValue = to;
            mTarget = to;
            mVelocity = 0f;
            mView.invalidate();
        }

        void animateTo(float to, float stiffness) {
            mTarget = to;
            mStiffness = stiffness;
            scheduleFrame();
        }

        /** Advances a critically damped spring; returns whether it is still moving. */
        boolean step(float dt) {
            if (mValue == mTarget && mVelocity == 0f) return false;
            final float damping = 2f * (float) Math.sqrt(mStiffness);
            float left = dt;
            while (left > 0f) {
                final float h = Math.min(left, 1f / 240f);
                mVelocity += (mStiffness * (mTarget - mValue) - damping * mVelocity) * h;
                mValue += mVelocity * h;
                left -= h;
            }
            if (Math.abs(mTarget - mValue) < 0.0005f && Math.abs(mVelocity) < 0.01f) {
                mValue = mTarget;
                mVelocity = 0f;
                return false;
            }
            return true;
        }
    }
}
