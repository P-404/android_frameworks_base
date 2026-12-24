/* P404: spring scroller, the physics behind OverScroller's spring flings and edge bounce. */

package android.widget;

import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;

/** @hide */
final class SpringOverScroller {
    static final int MODE_SCROLL = 0;
    static final int MODE_FLING = 1;
    static final int MODE_IDLE = 2;

    // P404: per instance, so parallel scrollers don't fight.
    float mRefreshTime = 0.016f;
    float mSpringBackFriction = 12.19f;

    int mMode = MODE_IDLE;
    boolean mCancelCallback;
    boolean mEnableFlingSpeedIncrease = true;
    int mContinuousFlingCount;
    float mLastFlingSpeedIncreaseRate = 1.0f;
    long mLastFlingTime;

    final Rebound mScrollerX = new Rebound();
    final Rebound mScrollerY = new Rebound();

    private final Choreographer.FrameCallback mCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            mScrollerX.onVsync(frameTimeNanos);
            mScrollerY.onVsync(frameTimeNanos);
            if (!mCancelCallback) {
                Choreographer.getInstance().postFrameCallback(this);
            }
        }
    };

    // ---- origami conversions (Rebound) ----
    static double frictionFromOrigami(double v) {
        return ((float) v) == 0.0f ? 0.0 : (((float) v) - 8.0f) * 3.0f + 25.0f;
    }

    static double tensionFromOrigami(double v) {
        return ((float) v) == 0.0f ? 0.0 : (((float) v) - 30.0f) * 3.62f + 194.0f;
    }

    static final class Config {
        double mFriction;
        double mTension;

        Config(double friction, double tension) {
            setFriction(friction);
            setTension(tension);
        }

        void setFriction(double f) {
            mFriction = frictionFromOrigami(f);
        }

        void setTension(double t) {
            mTension = tensionFromOrigami(t);
        }
    }

    static final class PhysicsState {
        double mPosition;
        double mVelocity;
    }

    /** One RK4-ish step. out = {tPos, tVel, pos, vel}. */
    static void step(double pos, double vel, double tPos, double tVel, double end,
            double k, double c, double h, double[] out) {
        final double a1 = ((end - tPos) * k) - (tVel * c);
        final double v2 = ((a1 * h) / 2.0) + vel;
        final double a2 = ((end - (((vel * h) / 2.0) + pos)) * k) - (c * v2);
        final double v3 = ((a2 * h) / 2.0) + vel;
        final double a3 = ((end - (((v2 * h) / 2.0) + pos)) * k) - (c * v3);
        final double p4 = (v3 * h) + pos;
        final double v4 = (a3 * h) + vel;
        final double a4 = ((end - p4) * k) - (c * v4);
        out[0] = p4;
        out[1] = v4;
        out[2] = ((((v2 + v3) * 2.0) + vel + v4) * 0.16699999570846558 * h) + pos;
        out[3] = ((((a2 + a3) * 2.0) + a1 + a4) * 0.16699999570846558 * h) + vel;
    }

    final class Rebound {
        boolean mCancelCallback;
        boolean mComputeTimeFromCallbackUpdated;
        Config mConfig;
        long mCurrentComputeTime;
        long mCurrentComputeTimeFromCallback;
        long mLastComputeTimeFromCallback;
        long mLastComputeTime;
        double mEndValue;
        double mStartValue;
        final Config mFlingConfig = new Config(0.32f, 0.0);
        final Config mSpringBackConfig = new Config(12.1899995803833, 16.0);
        long mFlingStartTime;
        boolean mIsSpringBack;
        int mScrollDuration;
        int mScrollFinal;
        int mScrollStart;
        long mScrollStartTime;
        boolean mTensionAdjusted;
        final PhysicsState mCurrentState = new PhysicsState();
        final PhysicsState mPreviousState = new PhysicsState();
        final PhysicsState mTempState = new PhysicsState();
        float mFlingFriction = 0.32f;
        int mFlingCount = 1;
        boolean mIsScrollView = false;
        float mSpringBackTensionMultiple = 0.83f;

        // P404: AOSP fling bounds, so plain framework callers keep working.
        boolean mBounded;
        int mMin;
        int mMax;
        int mOver;
        private final double[] mOut = new double[4];

        Rebound() {
            mConfig = mFlingConfig;
        }

        void onVsync(long frameTimeNanos) {
            mLastComputeTimeFromCallback = mCurrentComputeTimeFromCallback;
            mCurrentComputeTimeFromCallback = frameTimeNanos;
            mComputeTimeFromCallbackUpdated = true;
        }

        double getCurrentValue() {
            return mCurrentState.mPosition;
        }

        double getVelocity() {
            return mCurrentState.mVelocity;
        }

        boolean isAtRest() {
            if (Math.abs(mCurrentState.mVelocity) <= 20.0) {
                return Math.abs(mEndValue - mCurrentState.mPosition) <= 0.05
                        || mConfig.mTension == 0.0;
            }
            return false;
        }

        void setAtRest() {
            final double pos = mCurrentState.mPosition;
            mEndValue = pos;
            mTempState.mPosition = pos;
            mCurrentState.mVelocity = 0.0;
            mIsSpringBack = false;
            mCancelCallback = true;
        }

        void setEndValue(double end) {
            if (mEndValue == end) return;
            mStartValue = getCurrentValue();
            mEndValue = end;
        }

        void setVelocity(double v) {
            if (Math.abs(v - mCurrentState.mVelocity) < 1.0000000116860974E-7) return;
            mCurrentState.mVelocity = v;
        }

        private void resetComputeTime() {
            final long now = SystemClock.elapsedRealtime();
            mLastComputeTime = now;
            mCurrentComputeTime = now;
        }

        void fling(int start, int velocity) {
            mBounded = false;
            mFlingStartTime = AnimationUtils.currentAnimationTimeMillis();
            mFlingCount = 1;
            mFlingConfig.setFriction(mFlingFriction);
            mFlingConfig.setTension(0.0);
            mConfig = mFlingConfig;
            mStartValue = start;
            if (!mIsScrollView) {
                mPreviousState.mPosition = 0.0;
                mTempState.mPosition = 0.0;
            }
            mCurrentState.mPosition = start;
            setAtRest();
            setVelocity(velocity);
            resetComputeTime();
        }

        /** P404: AOSP-style bounded fling. */
        void fling(int start, int velocity, int min, int max, int over) {
            if (start < min || start > max) {
                springBack(start, min, max);
                return;
            }
            fling(start, velocity);
            mBounded = true;
            mMin = min;
            mMax = max;
            mOver = over;
        }

        boolean springBack(int start, int min, int max) {
            mBounded = false;
            mStartValue = start;
            if (!mIsScrollView) {
                mPreviousState.mPosition = 0.0;
                mTempState.mPosition = 0.0;
            }
            mCurrentState.mPosition = start;
            resetComputeTime();
            if (start <= max && start >= min) {
                mConfig = new Config(mFlingFriction, 0.0);
                return false;
            }
            if (start > max) {
                setEndValue(max);
            } else {
                setEndValue(min);
            }
            // P404: seed the integrator with the real state, or the first frame jumps.
            mTempState.mPosition = start;
            mTempState.mVelocity = mCurrentState.mVelocity;
            mIsSpringBack = true;
            mSpringBackConfig.setFriction(mSpringBackFriction);
            mSpringBackConfig.setTension(mSpringBackTensionMultiple * 16.0f);
            mConfig = mSpringBackConfig;
            return true;
        }

        /** P404: retarget a running fling (setFinalX/Y) onto a spring that settles quickly. */
        void retarget(int end) {
            mBounded = false;
            mStartValue = mCurrentState.mPosition;
            mEndValue = end;
            mTempState.mPosition = mCurrentState.mPosition;
            mTempState.mVelocity = mCurrentState.mVelocity;
            mTensionAdjusted = false;
            mIsSpringBack = true;
            // P404: critically damped; stiffer when a fast fling would run past the target.
            final double dist = Math.max(1.0, Math.abs(end - mCurrentState.mPosition));
            final double w = Math.max(14.0, Math.min(30.0,
                    Math.abs(mCurrentState.mVelocity) / dist));
            mSpringBackConfig.mFriction = 2.0 * w;
            mSpringBackConfig.mTension = w * w;
            mConfig = mSpringBackConfig;
            resetComputeTime();
        }

        void notifyEdgeReached(int start, int end) {
            mCurrentState.mPosition = start;
            mPreviousState.mPosition = 0.0;
            mPreviousState.mVelocity = 0.0;
            mTempState.mPosition = end;
            mTempState.mVelocity = mCurrentState.mVelocity;
        }

        void updateScroll(float q) {
            mCurrentState.mPosition = Math.round(q * (mScrollFinal - mScrollStart)) + mScrollStart;
        }

        void startScroll(int start, int delta, int duration, long now) {
            mBounded = false;
            mScrollStart = start;
            mStartValue = start;
            mCurrentState.mPosition = start; // P404: AOSP reports start until first compute
            mScrollFinal = start + delta;
            mEndValue = mScrollFinal;
            mScrollDuration = duration;
            mScrollStartTime = now;
            mConfig = mFlingConfig;
            resetComputeTime();
        }

        boolean update() {
            if (isAtRest()) {
                return false;
            }
            mCurrentComputeTime = SystemClock.elapsedRealtime();
            if (mComputeTimeFromCallbackUpdated) {
                mComputeTimeFromCallbackUpdated = false;
                mRefreshTime = Math.max(0.008f,
                        (mCurrentComputeTimeFromCallback - mLastComputeTimeFromCallback) / 1.0E9f);
            } else {
                mRefreshTime = Math.max(0.008f,
                        (mCurrentComputeTime - mLastComputeTime) / 1000.0f);
            }
            if (mRefreshTime > 0.025f) {
                mRefreshTime = 0.008f;
            }
            mLastComputeTime = mCurrentComputeTime;

            final PhysicsState cur = mCurrentState;
            final PhysicsState tmp = mTempState;
            double pos = cur.mPosition;
            double vel = cur.mVelocity;
            double tPos = tmp.mPosition;
            double tVel = tmp.mVelocity;
            final double startPos = pos;

            if (!mIsSpringBack) {
                final long t = AnimationUtils.currentAnimationTimeMillis() - mFlingStartTime;
                final double av = Math.abs(cur.mVelocity);
                if (mFlingCount == 1) {
                    if (av > 4000.0 && av < 10000.0) {
                        mConfig.mFriction = (av / 10000.0) + 2.6;
                    } else if (av <= 4000.0) {
                        mConfig.mFriction = (av / 10000.0) + 4.5;
                    }
                }
                if (mFlingCount > 1 && t > 480) {
                    if (av > 2000.0) {
                        mConfig.mFriction += mRefreshTime * 0.00125;
                    } else if (mConfig.mFriction > 2.0) {
                        mConfig.mFriction -= mRefreshTime * 0.00125;
                    }
                }
                if (isAtRest()) {
                    mCancelCallback = true;
                }
            } else {
                final double dist = Math.abs(mEndValue - pos);
                if (!mTensionAdjusted && dist < 180.0) {
                    mTensionAdjusted = true;
                } else if (dist < 0.25) {
                    cur.mPosition = mEndValue;
                    mTensionAdjusted = false;
                    mIsSpringBack = false;
                    mCancelCallback = true;
                    return false;
                }
            }

            final double[] o = mOut;
            while (true) {
                step(pos, vel, tPos, tVel, mEndValue, mConfig.mTension, mConfig.mFriction,
                        mRefreshTime, o);
                tmp.mPosition = o[0];
                tmp.mVelocity = o[1];
                cur.mPosition = o[2];
                cur.mVelocity = o[3];
                if (Math.abs(startPos - o[2]) > 0.20000000298023224 || !mIsSpringBack
                        || isAtRest()) {
                    break;
                }
                tPos = o[0];
                tVel = o[1];
                pos = o[2];
                vel = o[3];
            }
            mFlingCount++;
            applyBounds();
            return true;
        }

        /** P404: honour AOSP fling bounds (clamp or hand over to spring-back). */
        private void applyBounds() {
            if (!mBounded || mIsSpringBack) return;
            final double pos = mCurrentState.mPosition;
            if (pos >= mMin && pos <= mMax) return;
            final int edge = pos < mMin ? mMin : mMax;
            if (mOver <= 0) {
                mCurrentState.mPosition = edge;
                setAtRest();
            } else {
                final double v = mCurrentState.mVelocity;
                springBack((int) Math.round(pos), mMin, mMax);
                mCurrentState.mVelocity = v;
                mTempState.mVelocity = v;
            }
            mBounded = false;
        }

        /** P404: predict getFinalX/Y after fling() by running the same physics; {final, ms}. */
        double[] estimateFling(float h) {
            double pos = mCurrentState.mPosition;
            double vel = mCurrentState.mVelocity;
            double tPos = mTempState.mPosition;
            double tVel = mTempState.mVelocity;
            double c = mConfig.mFriction;
            final double[] o = new double[4];
            int count = 1;
            int steps = 0;
            while (Math.abs(vel) > 20.0 && steps < 2000) {
                final double av = Math.abs(vel);
                if (count == 1) {
                    if (av > 4000.0 && av < 10000.0) c = (av / 10000.0) + 2.6;
                    else if (av <= 4000.0) c = (av / 10000.0) + 4.5;
                }
                if (count > 1 && steps * h * 1000.0 > 480) {
                    if (av > 2000.0) c += h * 0.00125;
                    else if (c > 2.0) c -= h * 0.00125;
                }
                step(pos, vel, tPos, tVel, pos, 0.0, c, h, o);
                tPos = o[0];
                tVel = o[1];
                pos = o[2];
                vel = o[3];
                count++;
                steps++;
                if (mBounded && (pos < mMin || pos > mMax)) {
                    pos = pos < mMin ? mMin : mMax;
                    break;
                }
            }
            return new double[] { pos, steps * h * 1000.0 };
        }
    }

    // ---------------------------------------------------------------------------------

    int increaseVelocityIfNeed(int v) {
        if (mEnableFlingSpeedIncrease) {
            final long now = System.currentTimeMillis();
            final int count = mContinuousFlingCount;
            if (count > 0) {
                if (now - mLastFlingTime > 500 || v < 8000) {
                    mLastFlingTime = 0L;
                    mContinuousFlingCount = 0;
                    mLastFlingSpeedIncreaseRate = 1.0f;
                    return v;
                }
                mLastFlingTime = now;
                mContinuousFlingCount = count + 1;
                if (mContinuousFlingCount > 4) {
                    mLastFlingSpeedIncreaseRate *= 1.4f;
                    return Math.max(-70000,
                            Math.min((int) (v * mLastFlingSpeedIncreaseRate), 70000));
                }
            } else if (count == 0) {
                mContinuousFlingCount = 1;
                mLastFlingTime = now;
            }
        }
        return v;
    }

    boolean isFinished() {
        return mScrollerX.isAtRest() && mScrollerY.isAtRest() && mMode != MODE_SCROLL;
    }

    void abortAnimation() {
        mMode = MODE_IDLE;
        mScrollerX.setAtRest();
        mScrollerY.setAtRest();
        mCancelCallback = true;
    }

    boolean computeScrollOffset(Interpolator interpolator) {
        if (isFinished()) {
            mCancelCallback = mScrollerX.mCancelCallback && mScrollerY.mCancelCallback;
            return false;
        }
        if (mMode == MODE_SCROLL) {
            final long elapsed = AnimationUtils.currentAnimationTimeMillis()
                    - mScrollerX.mScrollStartTime;
            final int duration = mScrollerX.mScrollDuration;
            if (elapsed < duration) {
                final float q = interpolator.getInterpolation(elapsed / (float) duration);
                mScrollerX.updateScroll(q);
                mScrollerY.updateScroll(q);
                return true;
            }
            mScrollerX.updateScroll(1.0f);
            mScrollerY.updateScroll(1.0f);
            abortAnimation();
            return true;
        }
        if (mMode == MODE_FLING) {
            // P404: step both axes every frame, or Y freezes while X moves on diagonal flings.
            final boolean x = mScrollerX.update();
            final boolean y = mScrollerY.update();
            if (!x && !y) {
                abortAnimation();
            }
        }
        return true;
    }

    void startScroll(int startX, int startY, int dx, int dy, int duration) {
        mMode = MODE_SCROLL;
        final long now = AnimationUtils.currentAnimationTimeMillis();
        mScrollerX.startScroll(startX, dx, duration, now);
        mScrollerY.startScroll(startY, dy, duration, now);
    }

    void fling(int startX, int startY, int velocityX, int velocityY,
            int minX, int maxX, int minY, int maxY, int overX, int overY) {
        mMode = MODE_FLING;
        mScrollerX.fling(startX, increaseVelocityIfNeed(velocityX), minX, maxX, overX);
        mScrollerY.fling(startY, increaseVelocityIfNeed(velocityY), minY, maxY, overY);
        triggerCallback();
    }

    boolean springBack(int startX, int startY, int minX, int maxX, int minY, int maxY) {
        final boolean x = mScrollerX.springBack(startX, minX, maxX);
        final boolean y = mScrollerY.springBack(startY, minY, maxY);
        if (x || y) {
            mMode = MODE_FLING;
            triggerCallback();
        }
        return x || y;
    }

    // P404: only touch the axis that hit the edge; the other one keeps its position.
    void notifyHorizontalEdgeReached(int start, int end) {
        mScrollerX.notifyEdgeReached(start, end);
        if (mScrollerX.springBack(start, 0, end)) {
            mMode = MODE_FLING;
            triggerCallback();
        }
    }

    void notifyVerticalEdgeReached(int start, int end) {
        mScrollerY.notifyEdgeReached(start, end);
        if (mScrollerY.springBack(start, 0, end)) {
            mMode = MODE_FLING;
            triggerCallback();
        }
    }

    float getCurrVelocity() {
        final double vx = mScrollerX.getVelocity();
        final double vy = mScrollerY.getVelocity();
        return (int) Math.sqrt((vy * vy) + (vx * vx));
    }

    boolean isOverScrolled() {
        return !isFinished() && (mScrollerX.mIsSpringBack || mScrollerY.mIsSpringBack);
    }

    private void triggerCallback() {
        if (Looper.myLooper() == null) return; // P404: Choreographer needs a looper
        final Choreographer c = Choreographer.getInstance();
        c.removeFrameCallback(mCallback);
        c.postFrameCallback(mCallback);
        mCancelCallback = false;
        mScrollerX.mCancelCallback = false;
        mScrollerY.mCancelCallback = false;
    }

    float frameIntervalSeconds() {
        if (Looper.myLooper() != null) {
            final long ns = Choreographer.getInstance().getFrameIntervalNanos();
            if (ns > 0) return Math.max(0.008f, Math.min(0.025f, ns / 1.0E9f));
        }
        return 0.016f;
    }
}
