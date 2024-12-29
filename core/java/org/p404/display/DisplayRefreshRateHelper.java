/*
 * Copyright (C) 2022 The Nameless-AOSP Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.p404.display;

import static android.provider.Settings.System.MIN_REFRESH_RATE;
import static android.provider.Settings.System.PEAK_REFRESH_RATE;

import android.content.Context;
import android.os.UserHandle;
import android.provider.Settings;
import android.view.Display;

import com.android.internal.R;

import java.util.ArrayList;
import java.util.Comparator;

public class DisplayRefreshRateHelper {

    private static final float DEFAULT_MIN_REFRESH_RATE = 0f; // matches fwb. should be 60 though?

    private static DisplayRefreshRateHelper sInstance = null;

    private final ArrayList<Integer> mRefreshRateList = new ArrayList<>();
    private final Context mContext;

    public static DisplayRefreshRateHelper getInstance(Context context) {
        if (sInstance == null) {
            sInstance = new DisplayRefreshRateHelper(context);
        }
        return sInstance;
    }

    private DisplayRefreshRateHelper(Context context) {
        mContext = context;
        initialize();
    }

    private void initialize() {
        Display.Mode mode = mContext.getDisplay().getMode();
        Display.Mode[] modes = mContext.getDisplay().getSupportedModes();
        for (Display.Mode m : modes) {
            if (m.getPhysicalWidth() == mode.getPhysicalWidth() &&
                    m.getPhysicalHeight() == mode.getPhysicalHeight()) {
                mRefreshRateList.add((int) m.getRefreshRate());
            }
        }
        mRefreshRateList.sort(Comparator.naturalOrder());
    }

    public ArrayList<Integer> getSupportedRefreshRateList() {
        return mRefreshRateList;
    }

    public int getMinimumRefreshRate() {
        final int refreshRate = mContext.getResources().getInteger(
                R.integer.config_defaultRefreshRate);
        final float defaultRefreshRate = refreshRate != 0 ? (float) refreshRate : DEFAULT_MIN_REFRESH_RATE;
        return (int) Settings.System.getFloatForUser(mContext.getContentResolver(),
                MIN_REFRESH_RATE, defaultRefreshRate, UserHandle.USER_SYSTEM);
    }

    public int getPeakRefreshRate() {
        final int refreshRate = mContext.getResources().getInteger(
                R.integer.config_defaultPeakRefreshRate);
        final float defaultPeakRefreshRate = refreshRate != 0 ? (float) refreshRate : DEFAULT_MIN_REFRESH_RATE;
        return (int) Settings.System.getFloatForUser(mContext.getContentResolver(),
                PEAK_REFRESH_RATE, defaultPeakRefreshRate, UserHandle.USER_SYSTEM);
    }

    public ArrayList<Integer> getRefreshRate() {
        final ArrayList<Integer> ret = new ArrayList<>();
        ret.add(getMinimumRefreshRate());
        ret.add(getPeakRefreshRate());
        return ret;
    }

    public void setMinimumRefreshRate(int refreshRate) {
        Settings.System.putFloatForUser(mContext.getContentResolver(),
                MIN_REFRESH_RATE, (float) refreshRate, UserHandle.USER_SYSTEM);
    }

    public void setPeakRefreshRate(int refreshRate) {
        Settings.System.putFloatForUser(mContext.getContentResolver(),
                PEAK_REFRESH_RATE, (float) refreshRate, UserHandle.USER_SYSTEM);
    }

    public void setRefreshRate(int minRefreshRate, int peakRefreshRate) {
        setMinimumRefreshRate(minRefreshRate);
        setPeakRefreshRate(peakRefreshRate);
    }

    public boolean isVrrEnabled() {
        return getMinimumRefreshRate() <= DEFAULT_MIN_REFRESH_RATE;
    }
}
