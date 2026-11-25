/**
 * Copyright (C) 2019-2024 crDroid Android Project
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

package com.android.systemui.statusbar;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.TrafficStats;
import android.os.Handler;
import android.os.Message;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Spanned;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.AbsoluteSizeSpan;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.drawable.DrawableCompat;

import com.android.systemui.Dependency;
import com.android.systemui.res.R;

import com.android.systemui.tuner.TunerService;

import java.text.DecimalFormat;
import java.util.HashMap;

/** @hide */
public class NetworkTraffic extends TextView implements TunerService.Tunable {

    private static final String TAG = "NetworkTraffic";

    // This must match the interface prefix in Connectivity's clatd.c.
    private static final String CLAT_PREFIX = "v4-";

    private static final int MODE_UPSTREAM_AND_DOWNSTREAM = 0;
    private static final int MODE_UPSTREAM_ONLY = 1;
    private static final int MODE_DOWNSTREAM_ONLY = 2;

    private static final int MESSAGE_TYPE_PERIODIC_REFRESH = 0;
    private static final int MESSAGE_TYPE_UPDATE_VIEW = 1;
    private static final int MESSAGE_TYPE_ADD_NETWORK = 2;
    private static final int MESSAGE_TYPE_REMOVE_NETWORK = 3;

    private static final int Kilo = 1000;
    private static final int Mega = Kilo * Kilo;
    private static final int Giga = Mega * Kilo;

    private static final String NETWORK_TRAFFIC_ENABLED =
            "system:" + Settings.System.NETWORK_TRAFFIC_ENABLED;
    private static final String NETWORK_TRAFFIC_MODE =
            "system:" + Settings.System.NETWORK_TRAFFIC_MODE;
    private static final String NETWORK_TRAFFIC_AUTOHIDE =
            "system:" + Settings.System.NETWORK_TRAFFIC_AUTOHIDE;
    private static final String NETWORK_TRAFFIC_AUTOHIDE_THRESHOLD =
            "system:" + Settings.System.NETWORK_TRAFFIC_AUTOHIDE_THRESHOLD;
    private static final String NETWORK_TRAFFIC_UNITS =
            "system:" + Settings.System.NETWORK_TRAFFIC_UNITS;
    private static final String NETWORK_TRAFFIC_REFRESH_INTERVAL =
            "system:" + Settings.System.NETWORK_TRAFFIC_REFRESH_INTERVAL;
    private static final String NETWORK_TRAFFIC_HIDEARROW =
            "system:" + Settings.System.NETWORK_TRAFFIC_HIDEARROW;

    private int mMode = MODE_UPSTREAM_AND_DOWNSTREAM;
    private int mSubMode = MODE_UPSTREAM_AND_DOWNSTREAM;
    private boolean mIsActive;
    private boolean mTrafficActive;
    private long mTxBytes;
    private long mRxBytes;
    private long mLastTxBytes;
    private long mLastRxBytes;
    private long mLastUpdateTime;
    private boolean mAutoHide;
    private long mAutoHideThreshold;
    private int mUnits = 1;
    private int mTint = 0;

    private Drawable mDrawable;
    private int mDrawableResId = 0;

    private int mRefreshInterval = 2;

    private boolean mAttached;
    private boolean mHideArrows;
    private boolean mAllowedVisible = true;

    private ConnectivityManager mConnectivityManager;
    private final Handler mTrafficHandler;

    private final AbsoluteSizeSpan mSpeedAbsoluteSizeSpan = new AbsoluteSizeSpan(8, true);
    private final AbsoluteSizeSpan mUnitAbsoluteSizeSpan = new AbsoluteSizeSpan(6, true);

    private final DecimalFormat mFormatZeroDotHashHash = new DecimalFormat("0.##");
    private final DecimalFormat mFormatHashZeroDotHash = new DecimalFormat("#0.#");
    private final DecimalFormat mFormatHashHashZero = new DecimalFormat("##0");

    private String mGigaUnit = "";
    private String mMegaUnit = "";
    private String mKiloUnit = "";

    private boolean mEnabled = false;
    private boolean mConnectionAvailable = true;

    private final HashMap<Network, LinkProperties> mLinkPropertiesMap = new HashMap<>();
    // Used to indicate that the set of sources contributing
    // to current stats have changed.
    private boolean mNetworksChanged = true;

    public NetworkTraffic(Context context) {
        this(context, null);
    }

    public NetworkTraffic(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public NetworkTraffic(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        mContext = context;
        updateUnitStrings();
        setLines(2);
        String txtFont = getResources().getString(com.android.internal.R.string.config_bodyFontFamily);
        setTypeface(Typeface.create(txtFont, Typeface.BOLD));
        setLineSpacing(0.80f, 0.80f);
        mConnectivityManager =
                (ConnectivityManager) mContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        mTrafficHandler = new Handler(mContext.getMainLooper()) {
            @Override
            public void handleMessage(Message msg) {
                switch (msg.what) {
                    case MESSAGE_TYPE_PERIODIC_REFRESH:
                        recalculateStats();
                        displayStatsAndReschedule();
                        break;

                    case MESSAGE_TYPE_UPDATE_VIEW:
                        displayStatsAndReschedule();
                        break;

                    case MESSAGE_TYPE_ADD_NETWORK:
                        final LinkPropertiesHolder lph = (LinkPropertiesHolder) msg.obj;
                        mLinkPropertiesMap.put(lph.getNetwork(), lph.getLinkProperties());
                        mNetworksChanged = true;
                        break;

                    case MESSAGE_TYPE_REMOVE_NETWORK:
                        mLinkPropertiesMap.remove((Network) msg.obj);
                        mNetworksChanged = true;
                        break;
                }
            }

            private void recalculateStats() {
                final long now = SystemClock.elapsedRealtime();
                long timeDelta = now - mLastUpdateTime; /* ms */

                if (timeDelta < mRefreshInterval * 1000 * 0.95f) {
                    return;
                }
                // Sum tx and rx bytes from all sources of interest
                long txBytes = 0;
                long rxBytes = 0;
                // Add interface stats, including stats from Clat's IPv4 interface
                // (for applicable IPv6 networks). Stats are 0 if it doesn't exist.
                for (LinkProperties link : mLinkPropertiesMap.values()) {
                    final String iface = link.getInterfaceName();
                    if (iface == null) {
                        continue;
                    }
                    long bytes = TrafficStats.getTxBytes(iface);
                    if (bytes > 0) {
                        txBytes += bytes;
                    }
                    bytes = TrafficStats.getRxBytes(iface);
                    if (bytes > 0) {
                        rxBytes += bytes;
                    }
                    final String clatIface = CLAT_PREFIX + iface;
                    bytes = TrafficStats.getTxBytes(clatIface);
                    if (bytes > 0) {
                        txBytes += bytes;
                    }
                    bytes = TrafficStats.getRxBytes(clatIface);
                    if (bytes > 0) {
                        rxBytes += bytes;
                    }
                }

                final long txBytesDelta = txBytes - mLastTxBytes;
                final long rxBytesDelta = rxBytes - mLastRxBytes;

                if (!mNetworksChanged && timeDelta > 0 && txBytesDelta >= 0 && rxBytesDelta >= 0) {
                    mTxBytes = (long) (txBytesDelta / (timeDelta / 1000f));
                    mRxBytes = (long) (rxBytesDelta / (timeDelta / 1000f));
                } else if (mNetworksChanged) {
                    mTxBytes = 0;
                    mRxBytes = 0;
                    mNetworksChanged = false;
                }
                mLastTxBytes = txBytes;
                mLastRxBytes = rxBytes;
                mLastUpdateTime = now;
            }

            private void displayStatsAndReschedule() {
                final boolean showUpstream =
                        mMode == MODE_UPSTREAM_ONLY || mMode == MODE_UPSTREAM_AND_DOWNSTREAM;
                final boolean showDownstream =
                        mMode == MODE_DOWNSTREAM_ONLY || mMode == MODE_UPSTREAM_AND_DOWNSTREAM;
                final boolean aboveThreshold = (showUpstream && mTxBytes > mAutoHideThreshold)
                        || (showDownstream && mRxBytes > mAutoHideThreshold);
                mIsActive = mAttached && mConnectionAvailable && (!mAutoHide || aboveThreshold);
                int submode = MODE_UPSTREAM_AND_DOWNSTREAM;
                final boolean trafficactive = (mTxBytes > 0 || mRxBytes > 0);

                clearHandlerCallbacks();

                if (mEnabled && mIsActive) {
                    CharSequence output = "";
                    if (showUpstream && showDownstream) {
                        if (mTxBytes > mRxBytes) {
                            output = formatOutput(mTxBytes);
                            submode = MODE_UPSTREAM_ONLY;
                        } else if (mTxBytes < mRxBytes) {
                            output = formatOutput(mRxBytes);
                            submode = MODE_DOWNSTREAM_ONLY;
                        } else {
                            output = formatOutput(mRxBytes);
                            submode = MODE_UPSTREAM_AND_DOWNSTREAM;
                        }
                    } else if (showDownstream) {
                        output = formatOutput(mRxBytes);
                    } else if (showUpstream) {
                        output = formatOutput(mTxBytes);
                    }

                    // Update view if there's anything new to show
                    if (!TextUtils.equals(output, getText())) {
                        setText(output);
                    }
                } else {
                    setText("");
                }

                updateVisibility();

                mSubMode = submode;
                mTrafficActive = trafficactive;
                setTrafficDrawable();

                // Schedule periodic refresh
                if (mEnabled && mAttached) {
                    mTrafficHandler.sendEmptyMessageDelayed(MESSAGE_TYPE_PERIODIC_REFRESH,
                            mRefreshInterval * 1000);
                }
            }

            private CharSequence formatOutput(long speed) {
                if (mUnits == 0) {
                    // speed is in bytes, convert to bits
                    speed = speed * 8;
                }

                final String formatSpeed;
                final String unit;

                if (speed >= Giga) {
                    unit = mGigaUnit;
                    formatSpeed = mFormatZeroDotHashHash.format(speed / (float) Giga);
                } else if (speed >= 100 * Mega) {
                    unit = mMegaUnit;
                    formatSpeed = mFormatHashHashZero.format(speed / (float) Mega);
                } else if (speed >= 10 * Mega) {
                    unit = mMegaUnit;
                    formatSpeed = mFormatHashZeroDotHash.format(speed / (float) Mega);
                } else if (speed >= Mega) {
                    unit = mMegaUnit;
                    formatSpeed = mFormatZeroDotHashHash.format(speed / (float) Mega);
                } else if (speed >= 100 * Kilo) {
                    unit = mKiloUnit;
                    formatSpeed = mFormatHashHashZero.format(speed / (float) Kilo);
                } else if (speed >= 10 * Kilo) {
                    unit = mKiloUnit;
                    formatSpeed = mFormatHashZeroDotHash.format(speed / (float) Kilo);
                } else {
                    unit = mKiloUnit;
                    formatSpeed = mFormatZeroDotHashHash.format(speed / (float) Kilo);
                }

                final SpannableStringBuilder ssb = new SpannableStringBuilder(formatSpeed);
                ssb.setSpan(mSpeedAbsoluteSizeSpan, 0, formatSpeed.length(),
                        Spanned.SPAN_INCLUSIVE_INCLUSIVE);
                ssb.append("\n");
                final int unitStart = ssb.length();
                ssb.append(unit);
                ssb.setSpan(mUnitAbsoluteSizeSpan, unitStart, ssb.length(),
                        Spanned.SPAN_INCLUSIVE_INCLUSIVE);
                return ssb;
            }
        };
    }

    // Network tracking related variables
    private NetworkRequest mRequest = new NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build();

    private ConnectivityManager.NetworkCallback mNetworkCallback =
            new ConnectivityManager.NetworkCallback() {
                @Override
                public void onLinkPropertiesChanged(Network network,
                        LinkProperties linkProperties) {
                    if (mTrafficHandler != null) {
                        mTrafficHandler.obtainMessage(MESSAGE_TYPE_ADD_NETWORK,
                                new LinkPropertiesHolder(network, linkProperties)).sendToTarget();
                    }
                }

                @Override
                public void onLost(Network network) {
                    if (mTrafficHandler != null) {
                        mTrafficHandler.obtainMessage(MESSAGE_TYPE_REMOVE_NETWORK, network)
                                .sendToTarget();
                    }
                }
            };

    private ConnectivityManager.NetworkCallback mDefaultNetworkCallback =
            new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network network) {
            mConnectionAvailable = true;
            updateViews();
        }

        @Override
        public void onLost(Network network) {
            mConnectionAvailable = mConnectivityManager != null && mConnectivityManager.getActiveNetwork() != null;
            updateViews();
        }
    };

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();

        if (!mAttached) {
            mAttached = true;
            if (mTint != 0) {
                updateColors();
            }
            final TunerService tunerService = Dependency.get(TunerService.class);
            tunerService.addTunable(this, NETWORK_TRAFFIC_ENABLED);
            tunerService.addTunable(this, NETWORK_TRAFFIC_MODE);
            tunerService.addTunable(this, NETWORK_TRAFFIC_AUTOHIDE);
            tunerService.addTunable(this, NETWORK_TRAFFIC_AUTOHIDE_THRESHOLD);
            tunerService.addTunable(this, NETWORK_TRAFFIC_UNITS);
            tunerService.addTunable(this, NETWORK_TRAFFIC_REFRESH_INTERVAL);
            tunerService.addTunable(this, NETWORK_TRAFFIC_HIDEARROW);

            mConnectivityManager.registerNetworkCallback(mRequest, mNetworkCallback);
            mConnectivityManager.registerDefaultNetworkCallback(mDefaultNetworkCallback,
                    mTrafficHandler);

            mConnectionAvailable = mConnectivityManager.getActiveNetwork() != null;

            IntentFilter filter = new IntentFilter();
            filter.addAction(ConnectivityManager.CONNECTIVITY_ACTION);
            mContext.registerReceiver(mIntentReceiver, filter, null, mTrafficHandler);

            updateViews();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (mAttached) {
            mTrafficHandler.removeCallbacksAndMessages(null);
            mContext.unregisterReceiver(mIntentReceiver);
            mConnectivityManager.unregisterNetworkCallback(mDefaultNetworkCallback);
            mConnectivityManager.unregisterNetworkCallback(mNetworkCallback);
            Dependency.get(TunerService.class).removeTunable(this);
            mDrawable = null;
            mDrawableResId = 0;
            setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null);
            mLinkPropertiesMap.clear();
            mNetworksChanged = true;
            mAttached = false;
        }
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateUnitStrings();
        updateViews();
    }

    public void setAllowedVisible(boolean allowed) {
        if (mAllowedVisible == allowed) return;
        mAllowedVisible = allowed;
        updateVisibility();
    }

    private void updateVisibility() {
        boolean visible = mEnabled && mIsActive && mAllowedVisible
                && !TextUtils.isEmpty(getText());

        setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private final BroadcastReceiver mIntentReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (action == null) return;
            if (action.equals(ConnectivityManager.CONNECTIVITY_ACTION)) {
                mConnectionAvailable = mConnectivityManager != null && mConnectivityManager.getActiveNetwork() != null;
                updateViews();
            }
        }
    };

    @Override
    public void onTuningChanged(String key, String newValue) {
        switch (key) {
            case NETWORK_TRAFFIC_ENABLED:
                mEnabled =
                        TunerService.parseIntegerSwitch(newValue, false);
                updateViews();
                break;
            case NETWORK_TRAFFIC_MODE:
                mMode =
                        TunerService.parseInteger(newValue, 0);
                updateViews();
                setTrafficDrawable();
                break;
            case NETWORK_TRAFFIC_AUTOHIDE:
                mAutoHide =
                        TunerService.parseIntegerSwitch(newValue, false);
                updateViews();
                break;
            case NETWORK_TRAFFIC_AUTOHIDE_THRESHOLD:
                int autohidethreshold =
                        TunerService.parseInteger(newValue, 0);
                mAutoHideThreshold = (long) autohidethreshold * Kilo; /* Convert kB to Bytes */
                updateViews();
                break;
            case NETWORK_TRAFFIC_UNITS:
                mUnits =
                        TunerService.parseInteger(newValue, 1);
                updateUnitStrings();
                updateViews();
                break;
            case NETWORK_TRAFFIC_REFRESH_INTERVAL:
                mRefreshInterval =
                        TunerService.parseInteger(newValue, 2);
                updateViews();
                break;
            case NETWORK_TRAFFIC_HIDEARROW:
                mHideArrows =
                        TunerService.parseIntegerSwitch(newValue, false);
                if (!mHideArrows) {
                    setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
                } else {
                    setGravity(Gravity.CENTER);
                }
                setTrafficDrawable();
                break;
            default:
                break;
        }
    }

    private void updateUnitStrings() {
        if (mUnits == 0) {
            mGigaUnit = mContext.getString(R.string.gigabitspersecond_short);
            mMegaUnit = mContext.getString(R.string.megabitspersecond_short);
            mKiloUnit = mContext.getString(R.string.kilobitspersecond_short);
        } else {
            mGigaUnit = mContext.getString(R.string.gigabytespersecond_short);
            mMegaUnit = mContext.getString(R.string.megabytespersecond_short);
            mKiloUnit = mContext.getString(R.string.kilobytespersecond_short);
        }
    }

    private void updateViews() {
        if (mEnabled) {
            updateViewState();
        } else {
            clearHandlerCallbacks();
            mTrafficActive = false;
            mIsActive = false;
            setText("");
            setVisibility(View.GONE);
            mDrawable = null;
            mDrawableResId = 0;
            setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null);
        }
    }

    private void updateViewState() {
        mTrafficHandler.removeMessages(MESSAGE_TYPE_UPDATE_VIEW);
        mTrafficHandler.sendEmptyMessageDelayed(MESSAGE_TYPE_UPDATE_VIEW, 1000);
    }

    private void clearHandlerCallbacks() {
        mTrafficHandler.removeMessages(MESSAGE_TYPE_PERIODIC_REFRESH);
        mTrafficHandler.removeMessages(MESSAGE_TYPE_UPDATE_VIEW);
    }

    private void setTrafficDrawable() {
        final boolean visible = (getVisibility() == View.VISIBLE) && !TextUtils.isEmpty(getText());
        if (!visible || mHideArrows) {
            if (mDrawable != null) {
                mDrawable = null;
                mDrawableResId = 0;
                setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null);
            }
            return;
        }

        final int drawableResId;
        if (!mTrafficActive) {
            drawableResId = R.drawable.stat_sys_network_traffic;
        } else if (mMode == MODE_UPSTREAM_ONLY || mSubMode == MODE_UPSTREAM_ONLY) {
            drawableResId = R.drawable.stat_sys_network_traffic_up;
        } else if (mMode == MODE_DOWNSTREAM_ONLY || mSubMode == MODE_DOWNSTREAM_ONLY) {
            drawableResId = R.drawable.stat_sys_network_traffic_down;
        } else if (mMode == MODE_UPSTREAM_AND_DOWNSTREAM) {
            drawableResId = R.drawable.stat_sys_network_traffic_updown;
        } else {
            drawableResId = 0;
        }

        if (mDrawableResId == drawableResId && mDrawable != null) {
            return;
        }

        mDrawableResId = drawableResId;
        if (drawableResId != 0) {
            mDrawable = ResourcesCompat.getDrawable(getResources(), drawableResId, getContext().getTheme());
            if (mDrawable != null) {
                mDrawable = mDrawable.mutate();
                if (mTint != 0) {
                    DrawableCompat.setTint(mDrawable, mTint);
                }
            }
        } else {
            mDrawable = null;
        }
        setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, mDrawable, null);
    }

    public void setTint(int tint) {
        if (mTint == tint) {
            return;
        }
        mTint = tint;
        updateColors();
    }

    private void updateColors() {
        if (mTint != 0) {
            setCompoundDrawableTintList(ColorStateList.valueOf(mTint));
            if (mDrawable != null) {
                DrawableCompat.setTint(mDrawable, mTint);
            }
            setTextColor(mTint);
        }
    }

    private static class LinkPropertiesHolder {
        private final Network mNetwork;
        private final LinkProperties mLinkProperties;

        public LinkPropertiesHolder(Network network, LinkProperties linkProperties) {
            mNetwork = network;
            mLinkProperties = linkProperties;
        }

        public Network getNetwork() {
            return mNetwork;
        }

        public LinkProperties getLinkProperties() {
            return mLinkProperties;
        }
    }
}
