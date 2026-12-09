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

package com.android.server.am;

import android.app.ActivityManagerInternal;
import android.os.Handler;
import android.os.SystemClock;

import com.android.internal.os.BackgroundThread;

import java.util.function.Supplier;

/** Boosts the top app's main and render threads while the user scrolls or flings it. */
final class TopAppGestureBooster {
    private static final long GESTURE_TIMEOUT_MS = 5000L;
    private static final long FLING_TAIL_MS = 100L;
    private static final long END_LINGER_MS = 150L;

    private final UiThreadBooster mBooster =
            new UiThreadBooster("TopAppGestureBoost", "persist.sys.app_touch_boost", false);
    private final Handler mHandler = BackgroundThread.getHandler();
    private final Supplier<int[]> mTopAppThreads;
    private long mFlingUntil;

    TopAppGestureBooster(Supplier<int[]> topAppThreads) {
        mTopAppThreads = topAppThreads;
    }

    void onGesture(int event, int durationMs) {
        mHandler.post(() -> handle(event, durationMs));
    }

    private void handle(int event, int durationMs) {
        final long now = SystemClock.uptimeMillis();
        switch (event) {
            case ActivityManagerInternal.TOP_APP_GESTURE_START:
                mFlingUntil = 0;
                boostTopApp(GESTURE_TIMEOUT_MS);
                break;
            case ActivityManagerInternal.TOP_APP_GESTURE_FLING:
                final long duration = durationMs + FLING_TAIL_MS;
                mFlingUntil = now + duration;
                boostTopApp(duration);
                break;
            case ActivityManagerInternal.TOP_APP_GESTURE_END:
                mBooster.retime(Math.max(END_LINGER_MS, mFlingUntil - now));
                break;
        }
    }

    private void boostTopApp(long timeoutMs) {
        final int[] threads = mTopAppThreads.get();
        if (threads == null) {
            mBooster.release();
            return;
        }
        mBooster.boost(threads[0], threads[1], timeoutMs);
    }
}
