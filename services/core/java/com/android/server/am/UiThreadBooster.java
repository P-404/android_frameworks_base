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

import android.os.Handler;
import android.os.Process;
import android.os.SystemProperties;
import android.os.Trace;
import android.util.BoostFramework;
import android.util.Slog;

import com.android.internal.annotations.GuardedBy;
import com.android.internal.os.BackgroundThread;

/** Boosts the main and render threads of one process: WALT per task boost, optionally FIFO. */
final class UiThreadBooster {
    private static final int SCHED_TASK_BOOST = 0x40C80000;

    private final String mTag;
    private final String mEnableProp;
    private final boolean mUseFifo;
    private final Object mLock = new Object();
    private final Handler mHandler = BackgroundThread.getHandler();
    private final Runnable mTimeout = this::release;

    @GuardedBy("mLock") private BoostFramework mPerf;
    @GuardedBy("mLock") private boolean mActive;
    @GuardedBy("mLock") private int mPid;
    @GuardedBy("mLock") private int mRenderTid;
    @GuardedBy("mLock") private int mMainNice;
    @GuardedBy("mLock") private int mRenderNice;
    @GuardedBy("mLock") private int mHandle = -1;

    UiThreadBooster(String tag, String enableProp, boolean useFifo) {
        mTag = tag;
        mEnableProp = enableProp;
        mUseFifo = useFifo;
    }

    void boost(int pid, int renderTid, long timeoutMs) {
        if (pid <= 0 || !SystemProperties.getBoolean(mEnableProp, true)) {
            return;
        }
        synchronized (mLock) {
            if (!mActive || mPid != pid || mRenderTid != renderTid) {
                if (mActive) {
                    releaseLocked();
                }
                acquireLocked(pid, renderTid);
            }
            armTimeoutLocked(timeoutMs);
        }
    }

    void retime(long timeoutMs) {
        synchronized (mLock) {
            if (mActive) {
                armTimeoutLocked(timeoutMs);
            }
        }
    }

    void release() {
        synchronized (mLock) {
            if (mActive) {
                releaseLocked();
            }
        }
    }

    @GuardedBy("mLock")
    private void acquireLocked(int pid, int renderTid) {
        mPid = pid;
        mRenderTid = renderTid;
        mActive = true;
        if (mUseFifo) {
            mMainNice = getNice(pid);
            ActivityManagerService.scheduleAsFifoPriority(pid, true);
            if (renderTid > 0) {
                mRenderNice = getNice(renderTid);
                ActivityManagerService.scheduleAsFifoPriority(renderTid, true);
            }
        }
        if (mPerf == null) {
            mPerf = new BoostFramework();
        }
        mHandle = renderTid > 0
                ? mPerf.perfLockAcquire(0, SCHED_TASK_BOOST, pid, SCHED_TASK_BOOST, renderTid)
                : mPerf.perfLockAcquire(0, SCHED_TASK_BOOST, pid);
        Trace.asyncTraceBegin(Trace.TRACE_TAG_ACTIVITY_MANAGER, mTag, pid);
    }

    @GuardedBy("mLock")
    private void releaseLocked() {
        mHandler.removeCallbacks(mTimeout);
        if (mHandle > 0 && mPerf != null) {
            mPerf.perfLockReleaseHandler(mHandle);
        }
        mHandle = -1;
        if (mUseFifo) {
            restore(mPid, mMainNice);
            if (mRenderTid > 0) {
                restore(mRenderTid, mRenderNice);
            }
        }
        Trace.asyncTraceEnd(Trace.TRACE_TAG_ACTIVITY_MANAGER, mTag, mPid);
        mActive = false;
        mPid = 0;
        mRenderTid = 0;
    }

    @GuardedBy("mLock")
    private void armTimeoutLocked(long timeoutMs) {
        mHandler.removeCallbacks(mTimeout);
        mHandler.postDelayed(mTimeout, timeoutMs);
    }

    private static int getNice(int tid) {
        try {
            return Process.getThreadPriority(tid);
        } catch (IllegalArgumentException e) {
            return 0;
        }
    }

    private void restore(int tid, int nice) {
        if (!ActivityManagerService.scheduleAsRegularPriority(tid, true)) {
            return;
        }
        try {
            Process.setThreadPriority(tid, nice);
        } catch (IllegalArgumentException | SecurityException e) {
            Slog.w(mTag, "Failed to restore priority of " + tid);
        }
    }
}
