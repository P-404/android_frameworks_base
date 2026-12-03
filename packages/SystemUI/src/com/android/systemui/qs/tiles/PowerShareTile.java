/*
 * Copyright (C) 2020 The LineageOS Project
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

package com.android.systemui.qs.tiles;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.PowerShareManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.service.quicksettings.Tile;

import androidx.annotation.Nullable;

import com.android.internal.logging.MetricsLogger;
import com.android.systemui.animation.Expandable;
import com.android.systemui.dagger.qualifiers.Background;
import com.android.systemui.dagger.qualifiers.Main;
import com.android.systemui.plugins.ActivityStarter;
import com.android.systemui.plugins.FalsingManager;
import com.android.systemui.plugins.statusbar.StatusBarStateController;
import com.android.systemui.plugins.qs.QSTile.BooleanState;
import com.android.systemui.qs.QSHost;
import com.android.systemui.qs.QsEventLogger;
import com.android.systemui.qs.logging.QSLogger;
import com.android.systemui.qs.tileimpl.QSTileImpl;
import com.android.systemui.res.R;
import com.android.systemui.statusbar.policy.BatteryController;

import com.android.internal.logging.nano.MetricsProto.MetricsEvent;

import javax.inject.Inject;

public class PowerShareTile extends QSTileImpl<BooleanState>
        implements BatteryController.BatteryStateChangeCallback {

    public static final String TILE_SPEC = "powershare";

    private BatteryController mBatteryController;
    private final BatteryManager mBatteryManager;
    private final PowerShareManager mPowerShareManager;
    private final int mMinBatteryLevel;

    private boolean mListening;
    private boolean mPluggedIn;

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (action != null) {
                if (action.equals(Intent.ACTION_BATTERY_CHANGED) ||
                        action.equals(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)) {
                    refreshState();
                } else if (action.equals(PowerShareManager.ACTION_POWER_SHARE_CHANGED)) {
                    if (intent.hasExtra(PowerShareManager.EXTRA_POWER_SHARE_ENABLED)) {
                        boolean enabled = intent.getBooleanExtra(
                                PowerShareManager.EXTRA_POWER_SHARE_ENABLED, false);
                        refreshState(enabled);
                    } else {
                        refreshState();
                    }
                }
            }
        }
    };

    @Inject
    public PowerShareTile(
            QSHost host,
            QsEventLogger uiEventLogger,
            @Background Looper backgroundLooper,
            @Main Handler mainHandler,
            FalsingManager falsingManager,
            MetricsLogger metricsLogger,
            StatusBarStateController statusBarStateController,
            ActivityStarter activityStarter,
            QSLogger qsLogger,
            BatteryController batteryController
    ) {
        super(host, uiEventLogger, backgroundLooper, mainHandler, falsingManager, metricsLogger,
                statusBarStateController, activityStarter, qsLogger);

        mPowerShareManager = (PowerShareManager) mContext.getSystemService(Context.POWER_SHARE_SERVICE);
        mBatteryManager = mContext.getSystemService(BatteryManager.class);
        if (mPowerShareManager == null) {
            mMinBatteryLevel = 0;
            return;
        }
        mMinBatteryLevel = mPowerShareManager.getMinBattery();
        mBatteryController = batteryController;
        mPluggedIn = batteryController != null && batteryController.isPluggedIn();
        batteryController.observe(getLifecycle(), this);
    }

    @Override
    public void onBatteryLevelChanged(int level, boolean pluggedIn, boolean charging) {
        if (mPluggedIn != pluggedIn) {
            mPluggedIn = pluggedIn;
            refreshState();
        }
    }

    @Override
    public void onPowerSaveChanged(boolean isPowerSave) {
        refreshState();
    }

    @Override
    public void handleSetListening(boolean listening) {
        super.handleSetListening(listening);
        if (mListening == listening) {
            return;
        }
        mListening = listening;
        if (listening) {
            final IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_BATTERY_CHANGED);
            filter.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
            filter.addAction(PowerShareManager.ACTION_POWER_SHARE_CHANGED);
            mContext.registerReceiver(mReceiver, filter, null, mHandler, Context.RECEIVER_EXPORTED);
        } else {
            mContext.unregisterReceiver(mReceiver);
        }
    }

    @Override
    public boolean isAvailable() {
        return mPowerShareManager != null;
    }

    @Override
    public BooleanState newTileState() {
        return new BooleanState();
    }

    private boolean isUnavailable() {
        return mBatteryController != null && (mBatteryController.isPowerSave()
                || mPluggedIn || mBatteryController.isPluggedIn()
                || getBatteryLevel() < getMinBatteryLevel());
    }

    @Override
    public void handleClick(@Nullable Expandable expandable) {
        if (!isAvailable() || isUnavailable()) {
            return;
        }

        boolean powerShareEnabled = mState != null ? mState.value : mPowerShareManager.isEnabled();
        boolean newState = mPowerShareManager.setEnabled(!powerShareEnabled);
        if (mState == null || mState.value != newState) {
            refreshState(newState);
        }
    }

    @Override
    public Intent getLongClickIntent() {
        Intent intent = new Intent();
        intent.setComponent(new ComponentName(
                "com.android.settings",
                "com.android.settings.Settings$BatteryShareSettingsActivity"
        ));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

    @Override
    public CharSequence getTileLabel() {
        if (mBatteryController == null) {
            return mContext.getString(R.string.quick_settings_powershare_label);
        }

        if (mBatteryController.isPowerSave()) {
            return mContext.getString(R.string.quick_settings_powershare_off_powersave_label);
        } else {
            if (getBatteryLevel() < getMinBatteryLevel()) {
                return mContext.getString(R.string.quick_settings_powershare_off_low_battery_label);
            }
        }

        return mContext.getString(R.string.quick_settings_powershare_label);
    }

    @Override
    protected void handleUpdateState(BooleanState state, Object arg) {
        if (!isAvailable()) {
            return;
        }

        boolean powerShareEnabled;
        if (arg instanceof Boolean) {
            powerShareEnabled = (Boolean) arg;
        } else {
            powerShareEnabled = mPowerShareManager.isEnabled();
        }

        state.icon = ResourceIcon.get(com.android.internal.R.drawable.ic_qs_powershare);
        state.label = mContext.getString(R.string.quick_settings_powershare_label);

        if (isUnavailable()) {
            state.value = false;
            state.state = Tile.STATE_UNAVAILABLE;
        } else {
            state.value = powerShareEnabled;
            state.state = powerShareEnabled ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE;
        }
    }

    @Override
    public int getMetricsCategory() {
        return MetricsEvent.P404;
    }

    private int getMinBatteryLevel() {
        return mMinBatteryLevel;
    }

    private int getBatteryLevel() {
        return mBatteryManager != null
                ? mBatteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                : 0;
    }
}
