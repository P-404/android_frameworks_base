package com.google.android.systemui.smartspace;

import android.app.smartspace.SmartspaceAction;
import android.app.smartspace.SmartspaceTarget;
import android.content.ComponentName;
import android.content.Context;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.android.internal.graphics.ColorUtils;
import com.android.systemui.plugins.BcSmartspaceDataPlugin;
import com.android.systemui.plugins.FalsingManager;
import com.android.systemui.res.R;

import com.google.android.systemui.smartspace.logging.BcSmartspaceCardLogger;
import com.google.android.systemui.smartspace.logging.BcSmartspaceCardLoggingInfo;

/* compiled from: go/retraceme af8e0b46c0cb0ee2c99e9b6d0c434e5c0b686fd9230eaab7fb9a40e3a9d0cf6f */
/* loaded from: classes2.dex */
public class DateSmartspaceView extends LinearLayout
        implements BcSmartspaceDataPlugin.SmartspaceView {
    public static final boolean DEBUG = Log.isLoggable("DateSmartspaceView", Log.DEBUG);
    public final ContentObserver mAodSettingsObserver;
    public Handler mBgHandler;
    public int mCurrentTextColor;
    public BcSmartspaceDataPlugin mDataProvider;
    public final SmartspaceAction mDateAction;
    public final SmartspaceTarget mDateTarget;
    public IcuDateTextView mDateView;
    public final DoubleShadowIconDrawable mDndIconDrawable;
    public ImageView mDndImageView;
    public float mDozeAmount;
    public boolean mIsAodEnabled;
    public BcSmartspaceCardLoggingInfo mLoggingInfo;
    public final BcNextAlarmData mNextAlarmData;
    public final DoubleShadowIconDrawable mNextAlarmIconDrawable;
    public DoubleShadowTextView mNextAlarmTextView;
    public int mPrimaryTextColor;
    public String mUiSurface;

    // Stack clock style: weather icon in a circle at the start, the date over the weather.
    private static final float STACK_CIRCLE_DP = 48f;
    private static final float STACK_ICON_DP = 26f;
    private static final float STACK_GAP_DP = 14f;
    private static final float STACK_DATE_SP = 20f;
    private static final int STACK_DATE_WEIGHT = 600;
    private static final float STACK_CIRCLE_ALPHA = 0.14f;
    private boolean mStackStyle;
    private boolean mStackHasIcon;
    private Drawable mStackIconSource;
    private Drawable mStackIconCopy;
    private Drawable mStackIconTinted;
    private final Paint mStackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float mDateTextSizePx;
    private Typeface mDateTypeface;
    private int mPaddingStartNormal;
    private int mMinHeightNormal;
    private final java.util.Map<View, Integer> mHeightsNormal = new java.util.HashMap<>();

    /** Switches to the stack clock's date row, or back to the default one. */
    public final void setStackStyle(boolean stackStyle) {
        if (mStackStyle == stackStyle || mDateView == null) return;
        if (stackStyle) {
            mDateTextSizePx = mDateView.getTextSize();
            mDateTypeface = mDateView.getTypeface();
            mPaddingStartNormal = getPaddingStart();
            mMinHeightNormal = getMinimumHeight();
        }
        mStackStyle = stackStyle;
        WeatherSmartspaceView weather = findWeather();
        if (weather != null) weather.setStackStyle(stackStyle);
        if (stackStyle) {
            mDateView.setTextSize(TypedValue.COMPLEX_UNIT_SP, STACK_DATE_SP);
            mDateView.setTypeface(Typeface.create(mDateTypeface, STACK_DATE_WEIGHT, false));
            mHeightsNormal.clear();
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                ViewGroup.LayoutParams lp = child.getLayoutParams();
                mHeightsNormal.put(child, lp.height);
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                child.setLayoutParams(lp);
            }
            super.setOrientation(VERTICAL);
            setMinimumHeight(dp(STACK_CIRCLE_DP));
        } else {
            mDateView.setTextSize(TypedValue.COMPLEX_UNIT_PX, mDateTextSizePx);
            mDateView.setTypeface(mDateTypeface);
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                Integer h = mHeightsNormal.get(child);
                if (h == null) continue;
                ViewGroup.LayoutParams lp = child.getLayoutParams();
                lp.height = h;
                child.setLayoutParams(lp);
            }
            mHeightsNormal.clear();
            super.setOrientation(HORIZONTAL);
            setMinimumHeight(mMinHeightNormal);
            setPaddingRelative(mPaddingStartNormal, getPaddingTop(), getPaddingEnd(),
                    getPaddingBottom());
            mStackHasIcon = false;
            mStackIconCopy = null;
            mStackIconTinted = null;
            mStackIconSource = null;
        }
        setWillNotDraw(!stackStyle);
        onStackWeatherChanged();
    }

    private WeatherSmartspaceView findWeather() {
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildAt(i) instanceof WeatherSmartspaceView w) return w;
        }
        return null;
    }

    /**
     * Called by the weather view when its icon or text changes: makes room for the icon circle
     * only while there is an icon to show.
     */
    final void onStackWeatherChanged() {
        if (!mStackStyle) return;
        WeatherSmartspaceView weather = findWeather();
        boolean hasIcon = weather != null && weather.getVisibility() == View.VISIBLE
                && weather.getStackIcon() != null;
        if (hasIcon != mStackHasIcon) {
            mStackHasIcon = hasIcon;
            setPaddingRelative(
                    mPaddingStartNormal + (hasIcon ? dp(STACK_CIRCLE_DP + STACK_GAP_DP) : 0),
                    getPaddingTop(), getPaddingEnd(), getPaddingBottom());
        }
        invalidate();
    }

    @Override
    public void onViewAdded(View child) {
        super.onViewAdded(child);
        if (mStackStyle && child instanceof WeatherSmartspaceView w) {
            w.setStackStyle(true);
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            mHeightsNormal.put(child, lp.height);
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!mStackStyle || !mStackHasIcon) return;
        WeatherSmartspaceView weather = findWeather();
        Drawable icon = weather != null ? weather.getStackIcon() : null;
        if (icon == null) return;
        float r = dp(STACK_CIRCLE_DP) / 2f;
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        float cx = rtl ? getWidth() - mPaddingStartNormal - r : mPaddingStartNormal + r;
        float cy = getHeight() / 2f;
        // The circle fades out on AOD; the icon follows the text colour.
        int circleAlpha = Math.round(255 * STACK_CIRCLE_ALPHA * (1f - mDozeAmount));
        if (circleAlpha > 0) {
            mStackPaint.setColor(ColorUtils.setAlphaComponent(mCurrentTextColor, circleAlpha));
            canvas.drawCircle(cx, cy, r, mStackPaint);
        }
        if (icon != mStackIconSource) {
            mStackIconSource = icon;
            Drawable.ConstantState state = icon.getConstantState();
            mStackIconCopy = state != null ? state.newDrawable(getResources()).mutate() : null;
            mStackIconTinted = state != null ? state.newDrawable(getResources()).mutate() : null;
        }
        if (mStackIconCopy == null) return;
        // P404: the icon keeps its own colours, turning to the text colour on AOD.
        drawStackIcon(canvas, mStackIconCopy, cx, cy, 1f - mDozeAmount);
        mStackIconTinted.setTint(mCurrentTextColor);
        drawStackIcon(canvas, mStackIconTinted, cx, cy, mDozeAmount);
    }

    private void drawStackIcon(Canvas canvas, Drawable d, float cx, float cy, float alpha) {
        if (alpha <= 0f) return;
        int half = dp(STACK_ICON_DP) / 2;
        d.setAlpha(Math.round(255 * alpha));
        d.setBounds(Math.round(cx) - half, Math.round(cy) - half, Math.round(cx) + half,
                Math.round(cy) + half);
        d.draw(canvas);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    public DateSmartspaceView(Context context) {
        this(context, null);
    }

    @Override
    public final void onAttachedToWindow() {
        Handler handler;
        super.onAttachedToWindow();
        if (TextUtils.equals(mUiSurface, BcSmartspaceDataPlugin.UI_SURFACE_LOCK_SCREEN_AOD)) {
            try {
                handler = mBgHandler;
            } catch (Exception e) {
                Log.w(
                        "DateSmartspaceView",
                        "Unable to register DOZE_ALWAYS_ON content observer: ",
                        e);
            }
            if (mBgHandler == null) {
                throw new IllegalStateException(
                        "Must set background handler to avoid making binder calls on main thread");
            }
            mBgHandler.post(
                    () -> {
                        getContext()
                                .getContentResolver()
                                .registerContentObserver(
                                        Settings.Secure.getUriFor("doze_always_on"),
                                        false,
                                        mAodSettingsObserver,
                                        -1);
                    });
            mIsAodEnabled =
                    Settings.Secure.getIntForUser(
                                    getContext().getContentResolver(),
                                    "doze_always_on",
                                    0,
                                    getContext().getUserId())
                            == 1;
        }
        BcSmartspaceCardLoggingInfo.Builder builder =
                new BcSmartspaceCardLoggingInfo.Builder()
                        .setInstanceId(InstanceId.create(mDateTarget))
                        .setFeatureType(mDateTarget.getFeatureType())
                        .setDisplaySurface(
                                BcSmartSpaceUtil.getLoggingDisplaySurface(mUiSurface, mDozeAmount))
                        .setUid(-1);
        mLoggingInfo = new BcSmartspaceCardLoggingInfo(builder);
        BcSmartSpaceUtil.setOnClickListener(
                mDateView,
                mDateTarget,
                mDateAction,
                mDataProvider != null ? mDataProvider.getEventNotifier() : null,
                "DateSmartspaceView",
                mLoggingInfo,
                0);
    }

    @Override
    public final void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (mBgHandler == null) {
            throw new IllegalStateException(
                    "Must set background handler to avoid making binder calls on main thread");
        }
        mBgHandler.post(
                () -> {
                    getContext()
                            .getContentResolver()
                            .unregisterContentObserver(mAodSettingsObserver);
                });
    }

    @Override
    public final void onFinishInflate() {
        super.onFinishInflate();
        mDateView = findViewById(R.id.date);
        mNextAlarmTextView = findViewById(R.id.alarm_text_view);
        mDndImageView = findViewById(R.id.dnd_icon);
    }

    @Override
    public final void registerDataProvider(BcSmartspaceDataPlugin dataProvider) {
        mDataProvider = dataProvider;
    }

    @Override
    public final void setBgHandler(Handler handler) {
        mBgHandler = handler;
        mDateView.mBgHandler = handler;
    }

    @Override
    public final void setDnd(Drawable image, String description) {
        if (image == null) {
            BcSmartspaceTemplateDataUtils.updateVisibility(mDndImageView, View.GONE);
        } else {
            mDndIconDrawable.setIcon(image.mutate());
            mDndImageView.setImageDrawable(mDndIconDrawable);
            mDndImageView.setContentDescription(description);
            BcSmartspaceTemplateDataUtils.updateVisibility(mDndImageView, View.VISIBLE);
        }
        updateColorForExtras();
    }

    /* JADX DEBUG: Don't trust debug lines info. Lines numbers was adjusted: min line is 1 */
    @Override // com.android.systemui.plugins.BcSmartspaceDataPlugin.SmartspaceView
    public final void setDozeAmount(float dozeAmount) {
        int loggingSurface;
        mDozeAmount = dozeAmount;
        mCurrentTextColor = ColorUtils.blendARGB(mPrimaryTextColor, -1, dozeAmount);
        mDateView.setTextColor(mCurrentTextColor);
        updateColorForExtras();
        if (mStackStyle) invalidate();
        if (mLoggingInfo == null
                || (loggingSurface =
                                BcSmartSpaceUtil.getLoggingDisplaySurface(mUiSurface, mDozeAmount))
                        == -1) {
            return;
        }
        if (loggingSurface != 3 || mIsAodEnabled) {
            if (DEBUG) {
                Log.d(
                        "DateSmartspaceView",
                        "@"
                                + Integer.toHexString(hashCode())
                                + ", setDozeAmount: Logging SMARTSPACE_CARD_SEEN, loggingSurface = "
                                + loggingSurface);
            }
            BcSmartspaceCardLoggingInfo.Builder builder =
                    new BcSmartspaceCardLoggingInfo.Builder()
                            .setInstanceId(mLoggingInfo.mInstanceId)
                            .setFeatureType(mLoggingInfo.mFeatureType)
                            .setDisplaySurface(loggingSurface)
                            .setUid(mLoggingInfo.mUid);
            BcSmartspaceCardLogger.log(
                    BcSmartspaceEvent.SMARTSPACE_CARD_SEEN,
                    new BcSmartspaceCardLoggingInfo(builder));
            if (mNextAlarmData.mImage != null) {
                BcSmartspaceCardLoggingInfo.Builder alarmBuilder =
                        new BcSmartspaceCardLoggingInfo.Builder()
                                .setInstanceId(InstanceId.create("upcoming_alarm_card_94510_12684"))
                                .setFeatureType(23)
                                .setDisplaySurface(loggingSurface)
                                .setUid(mLoggingInfo.mUid);
                BcSmartspaceCardLogger.log(
                        BcSmartspaceEvent.SMARTSPACE_CARD_SEEN,
                        new BcSmartspaceCardLoggingInfo(alarmBuilder));
            }
        }
    }

    @Override
    public final void setFalsingManager(FalsingManager falsingManager) {
        BcSmartSpaceUtil.sFalsingManager = falsingManager;
    }

    @Override
    public final void setNextAlarm(Drawable image, String description) {
        mNextAlarmData.mImage = image;
        if (image != null) {
            image.mutate();
        }
        mNextAlarmData.mDescription = description;
        if (mNextAlarmData.mImage == null) {
            BcSmartspaceTemplateDataUtils.updateVisibility(mNextAlarmTextView, View.GONE);
        } else {
            mNextAlarmTextView.setContentDescription(
                    getContext().getString(R.string.accessibility_next_alarm, description));
            String displayText =
                    TextUtils.isEmpty(null)
                            ? mNextAlarmData.mDescription
                            : mNextAlarmData.mDescription + " · null";
            mNextAlarmTextView.setText(displayText);
            int iconSize =
                    getContext()
                            .getResources()
                            .getDimensionPixelSize(R.dimen.enhanced_smartspace_icon_size);
            mNextAlarmData.mImage.setBounds(0, 0, iconSize, iconSize);
            mNextAlarmIconDrawable.setIcon(mNextAlarmData.mImage);
            mNextAlarmTextView.setCompoundDrawablesRelative(
                    mNextAlarmIconDrawable, null, null, null);
            BcSmartspaceTemplateDataUtils.updateVisibility(mNextAlarmTextView, View.VISIBLE);
            BcSmartspaceDataPlugin.SmartspaceEventNotifier eventNotifier =
                    mDataProvider == null ? null : mDataProvider.getEventNotifier();
            int loggingSurface = BcSmartSpaceUtil.getLoggingDisplaySurface(mUiSurface, mDozeAmount);
            BcSmartspaceCardLoggingInfo loggingInfo =
                    new BcSmartspaceCardLoggingInfo.Builder()
                            .setInstanceId(InstanceId.create("upcoming_alarm_card_94510_12684"))
                            .setFeatureType(23)
                            .setDisplaySurface(loggingSurface)
                            .build();
            BcSmartSpaceUtil.setOnClickListener(
                    mNextAlarmTextView,
                    null,
                    BcNextAlarmData.SHOW_ALARMS_ACTION,
                    eventNotifier,
                    "BcNextAlarmData",
                    loggingInfo,
                    0);
        }
        updateColorForExtras();
    }

    @Override
    public final void setOrientation(int orientation) {
        super.setOrientation(orientation);
        WeatherSmartspaceView weatherSmartspaceView =
                (WeatherSmartspaceView) findViewById(R.id.weather_smartspace_view);
        if (orientation != 0 && weatherSmartspaceView != null) {
            if (orientation == 1) {
                mDateView.setOnClickListener(null);
                mDateView.setClickable(false);
                setClickable(true);
                setFocusable(true);
                setOnClickListener(weatherSmartspaceView.mOnClickListener);
                return;
            }
            return;
        }
        BcSmartSpaceUtil.setOnClickListener(
                mDateView,
                mDateTarget,
                mDateAction,
                mDataProvider == null ? null : mDataProvider.getEventNotifier(),
                "DateSmartspaceView",
                mLoggingInfo,
                0);
        setClickable(false);
        setFocusable(false);
        setOnClickListener(null);
    }

    @Override
    public final void setPrimaryTextColor(int color) {
        mPrimaryTextColor = color;
        mCurrentTextColor = ColorUtils.blendARGB(color, -1, mDozeAmount);
        mDateView.setTextColor(mCurrentTextColor);
        updateColorForExtras();
        if (mStackStyle) invalidate();
    }

    @Override
    public final void setScreenOn(boolean screenOn) {
        if (mDateView != null) {
            mDateView.mIsInteractive = screenOn;
            mDateView.rescheduleTicker();
        }
    }

    @Override
    public final void setTimeChangedDelegate(BcSmartspaceDataPlugin.TimeChangedDelegate delegate) {
        if (mDateView != null) {
            if (mDateView.isAttachedToWindow()) {
                throw new IllegalStateException("Must call before attaching view to window.");
            } else {
                mDateView.mTimeChangedDelegate = delegate;
            }
        }
    }

    @Override
    public final void setUiSurface(String uiSurface) {
        if (isAttachedToWindow()) {
            throw new IllegalStateException("Must call before attaching view to window.");
        }
        mUiSurface = uiSurface;
        if (TextUtils.equals(uiSurface, BcSmartspaceDataPlugin.UI_SURFACE_LOCK_SCREEN_AOD)) {
            if (mDateView.isAttachedToWindow()) {
                throw new IllegalStateException("Must call before attaching view to window.");
            } else {
                mDateView.mUpdatesOnAod = true;
            }
        }
    }

    public final void updateColorForExtras() {
        if (mNextAlarmTextView != null) {
            mNextAlarmTextView.setTextColor(mCurrentTextColor);
            mNextAlarmIconDrawable.setTint(mCurrentTextColor);
        }
        if (mDndImageView == null || mDndImageView.getDrawable() == null) {
            return;
        }
        mDndImageView.getDrawable().setTint(mCurrentTextColor);
        mDndImageView.invalidate();
    }

    public DateSmartspaceView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    /* JADX WARN: Type inference failed for: r4v10, types: [com.google.android.systemui.smartspace.DateSmartspaceView$1] */
    public DateSmartspaceView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mUiSurface = null;
        mDozeAmount = 0.0f;
        mDateTarget =
                new SmartspaceTarget.Builder(
                                "date_card_794317_92634",
                                new ComponentName(getContext(), getClass()),
                                getContext().getUser())
                        .setFeatureType(1)
                        .build();
        mDateAction =
                new SmartspaceAction.Builder("dateId", "Date")
                        .setIntent(BcSmartSpaceUtil.getOpenCalendarIntent())
                        .build();
        mNextAlarmData = new BcNextAlarmData();
        mAodSettingsObserver =
                new ContentObserver(new Handler()) { // from class:
                    // com.google.android.systemui.smartspace.DateSmartspaceView.1
                    /* JADX DEBUG: Don't trust debug lines info. Lines numbers was adjusted: min line is 1 */
                    @Override // android.database.ContentObserver
                    public final void onChange(boolean selfChange) {
                        boolean isAodEnabled =
                                Settings.Secure.getIntForUser(
                                                getContext().getContentResolver(),
                                                "doze_always_on",
                                                0,
                                                getContext().getUserId())
                                        == 1;
                        if (mIsAodEnabled == isAodEnabled) {
                            return;
                        }
                        mIsAodEnabled = isAodEnabled;
                    }
                };
        context.getTheme().applyStyle(R.style.Smartspace, false);
        mNextAlarmIconDrawable = new DoubleShadowIconDrawable(context);
        mDndIconDrawable = new DoubleShadowIconDrawable(context);
    }
}
