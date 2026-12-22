package com.google.android.systemui.smartspace;

import android.app.smartspace.SmartspaceAction;
import android.app.smartspace.SmartspaceTarget;
import android.app.smartspace.SmartspaceUtils;
import android.app.smartspace.uitemplatedata.BaseTemplateData;
import android.content.Context;
import android.content.res.TypedArray;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Parcelable;
import android.provider.Settings;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.Log;
import android.view.View;
import android.widget.LinearLayout;

import com.android.internal.graphics.ColorUtils;
import com.android.systemui.plugins.BcSmartspaceDataPlugin;
import com.android.systemui.plugins.FalsingManager;
import com.android.systemui.res.R;

import com.google.android.systemui.smartspace.logging.BcSmartspaceCardLogger;
import com.google.android.systemui.smartspace.logging.BcSmartspaceCardLoggerUtil;
import com.google.android.systemui.smartspace.logging.BcSmartspaceCardLoggingInfo;
import com.google.android.systemui.smartspace.utils.ContentDescriptionUtil;

import java.util.List;

public class WeatherSmartspaceView extends LinearLayout
        implements BcSmartspaceDataPlugin.SmartspaceTargetListener,
                BcSmartspaceDataPlugin.SmartspaceView {
    public static final boolean DEBUG = Log.isLoggable("WeatherSmartspaceView", Log.DEBUG);
    public final ContentObserver mAodSettingsObserver;
    public Handler mBgHandler;
    public BcSmartspaceDataPlugin mDataProvider;
    public float mDozeAmount;
    public final DoubleShadowIconDrawable mIconDrawable;
    public final int mIconSize;
    private boolean mStackStyle;
    private int mMinHeightNormal;
    private int mTextHeightNormal = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
    private Drawable mStackIcon;
    private CharSequence mStackCondition;
    private CharSequence mStackBaseText;
    public boolean mIsAodEnabled;
    public BcSmartspaceCardLoggingInfo mLoggingInfo;
    public View.OnClickListener mOnClickListener;
    public int mPrimaryTextColor;
    public final boolean mRemoveTextDescent;
    public final int mTextDescentExtraPadding;
    public String mUiSurface;
    public DoubleShadowTextView mView;

    public WeatherSmartspaceView(Context context) {
        this(context, null);
    }

    @Override
    public final void onAttachedToWindow() {
        super.onAttachedToWindow();

        if (TextUtils.equals(mUiSurface, BcSmartspaceDataPlugin.UI_SURFACE_LOCK_SCREEN_AOD)) {
            try {
                if (mBgHandler == null) {
                    throw new IllegalStateException(
                            "Must set background handler to avoid making binder calls on main"
                                    + " thread");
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
            } catch (Exception e) {
                Log.w(
                        "WeatherSmartspaceView",
                        "Unable to register DOZE_ALWAYS_ON content observer: ",
                        e);
            }

            mIsAodEnabled =
                    Settings.Secure.getIntForUser(
                                    getContext().getContentResolver(),
                                    "doze_always_on",
                                    0,
                                    getContext().getUserId())
                            == 1;
        }

        if (mDataProvider != null) {
            mDataProvider.registerListener(this);
        }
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

        if (mDataProvider != null) {
            mDataProvider.unregisterListener(this);
        }
    }

    @Override
    public final void onFinishInflate() {
        super.onFinishInflate();
        mView = findViewById(R.id.weather_text_view);
    }

    @Override
    public final void onSmartspaceTargetsUpdated(List<? extends Parcelable> targets) {
        List<SmartspaceTarget> smartspaceTargets =
                targets.stream()
                        .filter(t -> t instanceof SmartspaceTarget)
                        .map(t -> (SmartspaceTarget) t)
                        .collect(java.util.stream.Collectors.toList());
        if (smartspaceTargets.size() > 1) {
            return;
        }
        if (smartspaceTargets.isEmpty()
                && TextUtils.equals(mUiSurface, BcSmartspaceDataPlugin.UI_SURFACE_DREAM)) {
            return;
        }
        if (smartspaceTargets.isEmpty()) {
            BcSmartspaceTemplateDataUtils.updateVisibility(mView, View.GONE);
            if (getParent() instanceof DateSmartspaceView date) date.onStackWeatherChanged();
            return;
        }
        BcSmartspaceTemplateDataUtils.updateVisibility(mView, View.VISIBLE);
        SmartspaceTarget target = smartspaceTargets.get(0);
        if (target.getFeatureType() != 1) {
            return;
        }
        boolean hasValidTemplate =
                BcSmartspaceCardLoggerUtil.containsValidTemplateType(target.getTemplateData());
        if (hasValidTemplate || target.getHeaderAction() != null) {
            BcSmartspaceCardLoggingInfo.Builder builder =
                    new BcSmartspaceCardLoggingInfo.Builder()
                            .setInstanceId(InstanceId.create(target))
                            .setFeatureType(target.getFeatureType())
                            .setDisplaySurface(
                                    BcSmartSpaceUtil.getLoggingDisplaySurface(
                                            mUiSurface, mDozeAmount))
                            .setUid(-1)
                            .setDimensionalInfo(
                                    BcSmartspaceCardLoggerUtil.createDimensionalLoggingInfo(
                                            target.getTemplateData()));
            mLoggingInfo = new BcSmartspaceCardLoggingInfo(builder);
            if (!hasValidTemplate) {
                SmartspaceAction headerAction = target.getHeaderAction();
                if (headerAction == null) {
                    Log.d("WeatherSmartspaceView", "Passed-in header action is null");
                } else {
                    mView.setText(headerAction.getTitle().toString());
                    mView.setCompoundDrawablesRelative(null, null, null, null);
                    mStackIcon =
                            BcSmartSpaceUtil.getIconDrawableWithCustomSize(
                                    headerAction.getIcon(), getContext(), mIconSize);
                    mIconDrawable.setIcon(mStackIcon);
                    mView.setCompoundDrawablesRelative(mIconDrawable, null, null, null);
                    mStackCondition = headerAction.getContentDescription();
                    ContentDescriptionUtil.setFormattedContentDescription(
                            "WeatherSmartspaceView",
                            mView,
                            headerAction.getTitle(),
                            headerAction.getContentDescription());
                    if (!TextUtils.equals(mUiSurface, BcSmartspaceDataPlugin.UI_SURFACE_DREAM)) {
                        BcSmartSpaceUtil.setOnClickListener(
                                mView,
                                target,
                                headerAction,
                                mDataProvider != null ? mDataProvider.getEventNotifier() : null,
                                "WeatherSmartspaceView",
                                mLoggingInfo,
                                0);
                    }
                }
            } else if (target.getTemplateData() != null) {
                BaseTemplateData.SubItemInfo subItemInfo =
                        target.getTemplateData().getSubtitleItem();
                if (subItemInfo == null) {
                    Log.d("WeatherSmartspaceView", "Passed-in item info is null");
                } else {
                    BcSmartspaceTemplateDataUtils.setText(mView, subItemInfo.getText());
                    mView.setCompoundDrawablesRelative(null, null, null, null);
                    mStackIcon = null;
                    mStackCondition = null;
                    if (subItemInfo.getIcon() != null) {
                        mStackIcon =
                                BcSmartSpaceUtil.getIconDrawableWithCustomSize(
                                        subItemInfo.getIcon().getIcon(), getContext(), mIconSize);
                        mIconDrawable.setIcon(mStackIcon);
                        mView.setCompoundDrawablesRelative(mIconDrawable, null, null, null);
                        mStackCondition = subItemInfo.getIcon().getContentDescription();
                    }
                    ContentDescriptionUtil.setFormattedContentDescription(
                            "WeatherSmartspaceView",
                            mView,
                            SmartspaceUtils.isEmpty(subItemInfo.getText())
                                    ? ""
                                    : subItemInfo.getText().getText(),
                            subItemInfo.getIcon() != null
                                    ? subItemInfo.getIcon().getContentDescription()
                                    : "");
                    if (subItemInfo.getTapAction() != null
                            && !TextUtils.equals(
                                    mUiSurface, BcSmartspaceDataPlugin.UI_SURFACE_DREAM)) {
                        BcSmartSpaceUtil.setOnClickListener(
                                mView,
                                target,
                                subItemInfo.getTapAction(),
                                mDataProvider != null ? mDataProvider.getEventNotifier() : null,
                                "WeatherSmartspaceView",
                                mLoggingInfo,
                                0);
                    }
                }
            }
            if (mRemoveTextDescent) {
                mView.setPaddingRelative(
                        0,
                        0,
                        0,
                        mTextDescentExtraPadding
                                - ((int) Math.floor(mView.getPaint().getFontMetrics().descent)));
            }
            mStackBaseText = mView.getText();
            applyStackStyle();
        }
    }

    /**
     * Stack clock style: the icon moves out of the line (the date row draws it in a circle) and
     * the condition follows the temperature, "19°C · Partly cloudy".
     */
    public final void setStackStyle(boolean stackStyle) {
        if (mStackStyle == stackStyle) return;
        mStackStyle = stackStyle;
        // The large-clock variant is a 48dp row with the text centred in it; as the second line
        // under the date it wraps the text instead.
        if (stackStyle) {
            mMinHeightNormal = getMinimumHeight();
            setMinimumHeight(0);
        } else {
            setMinimumHeight(mMinHeightNormal);
        }
        if (mView != null) {
            android.view.ViewGroup.LayoutParams lp = mView.getLayoutParams();
            if (stackStyle) {
                mTextHeightNormal = lp.height;
                lp.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            } else {
                lp.height = mTextHeightNormal;
            }
            mView.setLayoutParams(lp);
        }
        applyStackStyle();
    }

    /** The current weather icon for the stack style, or null when there is none. */
    public final Drawable getStackIcon() {
        return mView != null && mView.getVisibility() == View.VISIBLE ? mStackIcon : null;
    }

    private void applyStackStyle() {
        if (mView == null || mStackBaseText == null) return;
        if (mStackStyle) {
            mView.setCompoundDrawablesRelative(null, null, null, null);
            mView.setText(stackLine(mStackBaseText, mStackCondition));
        } else {
            mView.setText(mStackBaseText);
            mView.setCompoundDrawablesRelative(
                    mStackIcon != null ? mIconDrawable : null, null, null, null);
        }
        if (getParent() instanceof DateSmartspaceView date) date.onStackWeatherChanged();
    }

    private static CharSequence stackLine(CharSequence base, CharSequence condition) {
        if (TextUtils.isEmpty(condition)) return base;
        String c = condition.toString();
        String b = base.toString();
        // Some providers describe the whole line ("19°C, Partly cloudy"): keep only the rest.
        if (c.contains(b)) c = c.replace(b, "").replaceAll("^[\\s,·.-]+|[\\s,·.-]+$", "");
        if (c.isEmpty() || c.equalsIgnoreCase(b)) return base;
        return b + " · " + c;
    }

    @Override
    public final void registerDataProvider(BcSmartspaceDataPlugin dataProvider) {
        if (mDataProvider != null) {
            mDataProvider.unregisterListener(this);
        }
        mDataProvider = dataProvider;
        if (isAttachedToWindow()) {
            mDataProvider.registerListener(this);
        }
    }

    @Override
    public final void setBgHandler(Handler handler) {
        mBgHandler = handler;
    }

    @Override
    public final void setDozeAmount(float dozeAmount) {
        mDozeAmount = dozeAmount;
        mView.setTextColor(ColorUtils.blendARGB(mPrimaryTextColor, -1, dozeAmount));
        int loggingSurface = BcSmartSpaceUtil.getLoggingDisplaySurface(mUiSurface, mDozeAmount);
        if (mLoggingInfo == null || loggingSurface == -1) {
            return;
        }
        if (loggingSurface != 3 || mIsAodEnabled) {
            if (DEBUG) {
                Log.d(
                        "WeatherSmartspaceView",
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
        }
    }

    @Override
    public final void setFalsingManager(FalsingManager falsingManager) {
        BcSmartSpaceUtil.sFalsingManager = falsingManager;
    }

    @Override
    public final void setOnClickListener(View.OnClickListener listener) {
        super.setOnClickListener(listener);
        mOnClickListener = listener;
    }

    @Override
    public final void setPrimaryTextColor(int color) {
        mPrimaryTextColor = color;
        mView.setTextColor(ColorUtils.blendARGB(color, -1, mDozeAmount));
    }

    @Override
    public final void setUiSurface(String uiSurface) {
        if (isAttachedToWindow()) {
            throw new IllegalStateException("Must call before attaching view to window.");
        }
        mUiSurface = uiSurface;
    }

    public WeatherSmartspaceView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public WeatherSmartspaceView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mUiSurface = null;
        mDozeAmount = 0.0f;
        mLoggingInfo = null;
        mAodSettingsObserver =
                new ContentObserver(new Handler()) {
                    @Override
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
        TypedArray obtainStyledAttributes =
                context.getTheme()
                        .obtainStyledAttributes(attrs, R.styleable.WeatherSmartspaceView, 0, 0);
        try {
            int iconSize =
                    obtainStyledAttributes.getDimensionPixelSize(
                            1,
                            context.getResources()
                                    .getDimensionPixelSize(R.dimen.enhanced_smartspace_icon_size));
            int iconInset =
                    obtainStyledAttributes.getDimensionPixelSize(
                            0,
                            context.getResources()
                                    .getDimensionPixelSize(R.dimen.enhanced_smartspace_icon_inset));
            mRemoveTextDescent = obtainStyledAttributes.getBoolean(2, false);
            mTextDescentExtraPadding = obtainStyledAttributes.getDimensionPixelSize(3, 0);
            obtainStyledAttributes.recycle();
            mIconSize = iconSize;
            mIconDrawable = new DoubleShadowIconDrawable(iconSize, iconInset, context);
        } catch (Throwable th) {
            obtainStyledAttributes.recycle();
            throw th;
        }
    }
}
