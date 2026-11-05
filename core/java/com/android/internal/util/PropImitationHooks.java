/*
 * Copyright (C) 2022-2024 Paranoid Android
 *           (C) 2023 ArrowOS
 *           (C) 2023 The LibreMobileOS Foundation
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.internal.util;

import android.app.ActivityTaskManager;
import android.app.Application;
import android.app.TaskStackListener;
import android.content.ComponentName;
import android.content.Context;
import android.content.res.Resources;
import android.os.Build;
import android.os.Binder;
import android.os.Environment;
import android.os.Process;
import android.os.SystemProperties;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;

import com.android.internal.R;
import com.android.internal.util.p404.KeyProviderManager;

import org.json.JSONException;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * @hide
 */
public class PropImitationHooks {

    private static final String TAG = "PropImitationHooks";
    private static final boolean DEBUG = Log.isLoggable(TAG, Log.DEBUG);

    private static final String PACKAGE_ARCORE = "com.google.ar.core";
    private static final String PACKAGE_FINSKY = "com.android.vending";
    private static final String PACKAGE_GMS = "com.google.android.gms";
    private static final String PROCESS_GMS_UNSTABLE = PACKAGE_GMS + ".unstable";
    private static final String PACKAGE_NETFLIX = "com.netflix.mediaclient";

    private static final ComponentName GMS_ADD_ACCOUNT_ACTIVITY = ComponentName.unflattenFromString(
            "com.google.android.gms/.auth.uiflows.minutemaid.MinuteMaidActivity");

    private static final Map<String, Object> propsToChangePixelXL;
    private static final Map<String, Object> propsToChangeROG6;
    private static final Map<String, Object> propsToChangeS24U;
    private static final Map<String, Object> propsToChangeLenovoY700;
    private static final Map<String, Object> propsToChangeOP8P;
    private static final Map<String, Object> propsToChangeOP9P;
    private static final Map<String, Object> propsToChangeMI11TP;
    private static final Map<String, Object> propsToChangeMI13P;
    private static final Map<String, Object> propsToChangeF5;
    private static final Map<String, Object> propsToChangeBS4;

    // Packages to Spoof as Pixel XL
    private static final Set<String> packagesToChangePixelXL = Set.of(
            "com.google.android.apps.photos"
    );

    // Packages to Spoof as ROG Phone 6
    private static final Set<String> packagesToChangeROG6 = Set.of(
            "com.ea.gp.fifamobile",
            "com.gameloft.android.ANMP.GloftA9HM",
            "com.madfingergames.legends",
            "com.pearlabyss.blackdesertm",
            "com.pearlabyss.blackdesertm.gl"
    );

    // Packages to Spoof as Samsung Galaxy S24 Ultra
    private static final Set<String> packagesToChangeS24U = Set.of(
            "com.pubg.imobile",
            "com.pubg.krmobile",
            "com.rekoo.pubgm",
            "com.tencent.ig",
            "com.kurogame.wutheringwaves.global",
            "com.vng.pubgmobile",
            "com.proxima.dfm"
    );

    // Packages to Spoof as Lenovo Y700
    private static final Set<String> packagesToChangeLenovoY700 = Set.of(
            "com.activision.callofduty.warzone",
            "com.activision.callofduty.shooter",
            "com.garena.game.codm",
            "com.tencent.tmgp.kr.codm",
            "com.vng.codmvn"
    );

    // Packages to Spoof as OnePlus 8 Pro
    private static final Set<String> packagesToChangeOP8P = Set.of(
            "com.netease.lztgglobal",
            "com.riotgames.league.wildrift",
            "com.riotgames.league.wildrifttw",
            "com.riotgames.league.wildriftvn",
            "com.riotgames.league.teamfighttactics",
            "com.riotgames.league.teamfighttacticstw",
            "com.riotgames.league.teamfighttacticsvn"
    );

    // Packages to Spoof as OnePlus 9 Pro
    private static final Set<String> packagesToChangeOP9P = Set.of(
            "com.epicgames.fortnite",
            "com.epicgames.portal",
            "com.tencent.lolm"
    );

    // Packages to Spoof as Mi 11T Pro
    private static final Set<String> packagesToChangeMI11TP = Set.of(
            "com.ea.gp.apexlegendsmobilefps",
            "com.levelinfinite.hotta.gp",
            "com.supercell.clashofclans",
            "com.vng.mlbbvn"
    );

    // Packages to Spoof as Xiaomi 13 Pro
    private static final Set<String> packagesToChangeMI13P = Set.of(
            "com.levelinfinite.sgameGlobal",
            "com.tencent.tmgp.sgame"
    );

    // Packages to Spoof as POCO F5
    private static final Set<String> packagesToChangeF5 = Set.of(
            "com.dts.freefiremax",
            "com.dts.freefireth",
            "com.mobile.legends"
    );

    // Packages to Spoof as Black Shark 4
    private static final Set<String> packagesToChangeBS4 = Set.of(
            "com.proximabeta.mf.uamo"
    );

    static {
        propsToChangePixelXL = new HashMap<>();
        propsToChangePixelXL.put("BRAND", "google");
        propsToChangePixelXL.put("MANUFACTURER", "Google");
        propsToChangePixelXL.put("DEVICE", "marlin");
        propsToChangePixelXL.put("PRODUCT", "marlin");
        propsToChangePixelXL.put("HARDWARE", "marlin");
        propsToChangePixelXL.put("MODEL", "Pixel XL");
        propsToChangePixelXL.put("ID", "QP1A.191005.007.A3");
        propsToChangePixelXL.put("FINGERPRINT", "google/marlin/marlin:10/QP1A.191005.007.A3/5972272:user/release-keys");
        propsToChangeROG6 = new HashMap<>();
        propsToChangeROG6.put("BRAND", "asus");
        propsToChangeROG6.put("MANUFACTURER", "asus");
        propsToChangeROG6.put("DEVICE", "AI2201");
        propsToChangeROG6.put("MODEL", "ASUS_AI2201");
        propsToChangeS24U = new HashMap<>();
        propsToChangeS24U.put("BRAND", "samsung");
        propsToChangeS24U.put("DEVICE", "e3q");
        propsToChangeS24U.put("MODEL", "SM-S928B");
        propsToChangeS24U.put("MANUFACTURER", "samsung");
        propsToChangeLenovoY700 = new HashMap<>();
        propsToChangeLenovoY700.put("MODEL", "Lenovo TB-9707F");
        propsToChangeLenovoY700.put("MANUFACTURER", "lenovo");
        propsToChangeOP8P = new HashMap<>();
        propsToChangeOP8P.put("MODEL", "IN2020");
        propsToChangeOP8P.put("MANUFACTURER", "OnePlus");
        propsToChangeOP9P = new HashMap<>();
        propsToChangeOP9P.put("MODEL", "LE2123");
        propsToChangeOP9P.put("MANUFACTURER", "OnePlus");
        propsToChangeMI11TP = new HashMap<>();
        propsToChangeMI11TP.put("MODEL", "2107113SI");
        propsToChangeMI11TP.put("MANUFACTURER", "Xiaomi");
        propsToChangeMI13P = new HashMap<>();
        propsToChangeMI13P.put("BRAND", "Xiaomi");
        propsToChangeMI13P.put("MANUFACTURER", "Xiaomi");
        propsToChangeMI13P.put("MODEL", "2210132C");
        propsToChangeF5 = new HashMap<>();
        propsToChangeF5.put("MODEL", "23049PCD8G");
        propsToChangeF5.put("MANUFACTURER", "Xiaomi");
        propsToChangeBS4 = new HashMap<>();
        propsToChangeBS4.put("MODEL", "2SM-X706B");
        propsToChangeBS4.put("MANUFACTURER", "blackshark");
    }

    private static final Set<String> sPixelFeatures = Set.of(
        "PIXEL_2017_PRELOAD",
        "PIXEL_2018_PRELOAD",
        "PIXEL_2019_MIDYEAR_PRELOAD",
        "PIXEL_2019_PRELOAD",
        "PIXEL_2020_EXPERIENCE",
        "PIXEL_2020_MIDYEAR_EXPERIENCE"
    );

    private static final Set<String> sTensorFeatures = Set.of(
        "PIXEL_2021_EXPERIENCE",
        "PIXEL_2022_EXPERIENCE",
        "PIXEL_2022_MIDYEAR_EXPERIENCE",
        "PIXEL_2023_EXPERIENCE",
        "PIXEL_2023_MIDYEAR_EXPERIENCE",
        "PIXEL_2024_EXPERIENCE",
        "PIXEL_2024_MIDYEAR_EXPERIENCE"
    );

    private static volatile Map<String, String> sCertifiedProps = new HashMap<>();
    private static volatile String sStockFp, sNetflixModel;

    private static volatile String sProcessName;
    private static volatile boolean sIsPixelDevice, sIsGms, sIsFinsky;
    private static volatile boolean sNativePropsSpoofed = false;

    public static void setProps(Context context) {
        final String packageName = context.getPackageName();
        final String processName = Application.getProcessName();

        if (TextUtils.isEmpty(packageName) || TextUtils.isEmpty(processName)) {
            Log.e(TAG, "Null package or process name");
            return;
        }

        final Resources res = context.getResources();
        if (res == null) {
            Log.e(TAG, "Null resources");
            return;
        }

        sStockFp = res.getString(R.string.config_stockFingerprint);
        sNetflixModel = res.getString(R.string.config_netflixSpoofModel);

        sProcessName = processName;
        sIsPixelDevice = Build.MANUFACTURER.equals("Google") && Build.MODEL.contains("Pixel");
        sIsGms = packageName.equals(PACKAGE_GMS) && processName.equals(PROCESS_GMS_UNSTABLE);
        sIsFinsky = packageName.equals(PACKAGE_FINSKY);

        /* Set Certified Properties for GMSCore
         * Set Stock Fingerprint for ARCore
         * Set custom model for Netflix
         */
        if (sIsGms || sIsFinsky) {
            if (!android.os.Process.isIsolated()) {
                setPlayIntegrityProps(context);
            } else {
                dlog("Not setting Play Integrity props in isolated process");
            }
        } else if (!sStockFp.isEmpty() && packageName.equals(PACKAGE_ARCORE)) {
            dlog("Setting stock fingerprint for: " + packageName);
            setPropValue("FINGERPRINT", sStockFp);
        } else if (!sNetflixModel.isEmpty() && packageName.equals(PACKAGE_NETFLIX)) {
            dlog("Setting model to " + sNetflixModel + " for Netflix");
            setPropValue("MODEL", sNetflixModel);
        }

        Map<String, Object> propsToChange = new HashMap<>();

        if (packagesToChangePixelXL.contains(packageName)) {
            propsToChange.putAll(propsToChangePixelXL);
        } else if (packagesToChangeROG6.contains(packageName)) {
            propsToChange.putAll(propsToChangeROG6);
        } else if (packagesToChangeS24U.contains(packageName)) {
            propsToChange.putAll(propsToChangeS24U);
        } else if (packagesToChangeLenovoY700.contains(packageName)) {
            propsToChange.putAll(propsToChangeLenovoY700);
        } else if (packagesToChangeOP8P.contains(packageName)) {
            propsToChange.putAll(propsToChangeOP8P);
        } else if (packagesToChangeOP9P.contains(packageName)) {
            propsToChange.putAll(propsToChangeOP9P);
        } else if (packagesToChangeMI11TP.contains(packageName)) {
            propsToChange.putAll(propsToChangeMI11TP);
        } else if (packagesToChangeMI13P.contains(packageName)) {
            propsToChange.putAll(propsToChangeMI13P);
        } else if (packagesToChangeF5.contains(packageName)) {
            propsToChange.putAll(propsToChangeF5);
        } else if (packagesToChangeBS4.contains(packageName)) {
            propsToChange.putAll(propsToChangeBS4);
        }

        dlog("Defining props for: " + packageName);
        for (Map.Entry<String, Object> prop : propsToChange.entrySet()) {
            String key = prop.getKey();
            Object value = prop.getValue();
            dlog("Defining " + key + " prop for: " + packageName);
            setPropValue(key, value);
        }
    }

    private static void setPropValue(String key, Object value) {
        setPropValue(key, value.toString());
    }

    private static void setPropValue(String key, String value) {
        try {
            dlog("Setting prop " + key + " to " + value);
            Class clazz = Build.class;
            if (key.startsWith("VERSION.")) {
                clazz = Build.VERSION.class;
                key = key.substring(8);
            }
            Field field = clazz.getDeclaredField(key);
            field.setAccessible(true);
            // Cast the value to int if it's an integer field, otherwise string.
            field.set(null, field.getType().equals(Integer.TYPE) ? Integer.parseInt(value) : value);
            field.setAccessible(false);
        } catch (Exception e) {
            Log.e(TAG, "Failed to set prop " + key, e);
        }
    }

    private static Map<String, String> parseArrayProps(String[] arr) {
        Map<String, String> map = new HashMap<>();
        for (String entry : arr) {
            String[] kv = entry.split(":", 2);
            if (kv.length == 2 && !kv[0].isEmpty()) {
                map.put(kv[0], kv[1]);
            }
        }
        return map;
    }

    private static void setPlayIntegrityProps(Context context) {
        // Guard: isolated processes cannot access content providers (Settings.*).
        if (android.os.Process.isIsolated()) {
            dlog("Skipping setPlayIntegrityProps in isolated process");
            return;
        }
        String savedProps = Settings.Secure.getString(
                context.getContentResolver(), Settings.Secure.PIF_DATA);
        if (TextUtils.isEmpty(savedProps)) {
            savedProps = Settings.Secure.getString(
                    context.getContentResolver(), Settings.Secure.FETCHED_PIF);
        }

        Map<String, String> props = new HashMap<>();
        if (TextUtils.isEmpty(savedProps)) {
            dlog("Parsing props locally - fetched pif / user provided pif unavailable");
            props = parseArrayProps(context.getResources()
                    .getStringArray(R.array.config_certifiedBuildProperties));
        } else {
            dlog("Parsing props fetched / provided by user");
            try {
                JSONObject parsed = new JSONObject(savedProps);
                Iterator<String> keys = parsed.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    props.put(key, parsed.getString(key));
                }
            } catch (JSONException e) {
                Log.e(TAG, "Error parsing JSON data", e);
                dlog("Parsing props locally as fallback");
                props = parseArrayProps(context.getResources()
                        .getStringArray(R.array.config_certifiedBuildProperties));
            }
        }

        if (props.isEmpty()) {
            dlog("Certified props are not set");
            return;
        }

        sCertifiedProps = props;

        final boolean was = isGmsAddAccountActivityOnTop();
        final TaskStackListener taskStackListener = new TaskStackListener() {
            @Override
            public void onTaskStackChanged() {
                final boolean is = isGmsAddAccountActivityOnTop();
                if (is ^ was) {
                    dlog("GmsAddAccountActivityOnTop is:" + is + " was:" + was +
                            ", killing myself!"); // process will restart automatically later
                    Process.killProcess(Process.myPid());
                }
            }
        };

        if (!was) {
            dlog("Spoofing build for GMS / Finsky");
            for (Map.Entry<String, String> entry : sCertifiedProps.entrySet()) {
                setPropValue(entry.getKey(), entry.getValue());
            }

            if (!sNativePropsSpoofed) {
                spoofNativeProperties(sCertifiedProps);
            }
        } else {
            dlog("Skip spoofing build for GMS / Finsky, because GmsAddAccountActivityOnTop");
        }

        try {
            ActivityTaskManager.getService().registerTaskStackListener(taskStackListener);
        } catch (Exception e) {
            Log.e(TAG, "Failed to register task stack listener!", e);
        }
    }

    public static String getCertifiedSecurityPatch() {
        return sCertifiedProps.get("VERSION.SECURITY_PATCH");
    }

    private static void spoofNativeProperties(Map<String, String> certifiedProps) {
        Map<String, String> sysProps = new HashMap<>();

        sysProps.put("ro.board.first_api_level", "32");

        putPropIfPresent(sysProps, "ro.build.fingerprint", certifiedProps.get("FINGERPRINT"));
        putPropIfPresent(sysProps, "ro.build.id", certifiedProps.get("ID"));
        putPropIfPresent(sysProps, "ro.build.type", certifiedProps.get("TYPE"));
        putPropIfPresent(sysProps, "ro.build.tags", certifiedProps.get("TAGS"));
        putPropIfPresent(sysProps, "ro.build.version.incremental", certifiedProps.get("VERSION.INCREMENTAL"));
        putPropIfPresent(sysProps, "ro.build.version.release", certifiedProps.get("VERSION.RELEASE"));
        putPropIfPresent(sysProps, "ro.build.version.security_patch", certifiedProps.get("VERSION.SECURITY_PATCH"));
        putPropIfPresent(sysProps, "ro.product.device", certifiedProps.get("DEVICE"));
        putPropIfPresent(sysProps, "ro.product.name", certifiedProps.get("PRODUCT"));
        putPropIfPresent(sysProps, "ro.product.brand", certifiedProps.get("BRAND"));
        putPropIfPresent(sysProps, "ro.product.manufacturer", certifiedProps.get("MANUFACTURER"));
        putPropIfPresent(sysProps, "ro.product.model", certifiedProps.get("MODEL"));
        putPropIfPresent(sysProps, "ro.product.first_api_level", certifiedProps.get("VERSION.DEVICE_INITIAL_SDK_INT"));

        for (Map.Entry<String, String> entry : certifiedProps.entrySet()) {
            String key = entry.getKey();
            if (key.contains(".") || key.startsWith("*")) {
                sysProps.put(key, entry.getValue());
            }
        }

        String[] keys = new String[sysProps.size()];
        String[] values = new String[sysProps.size()];
        int idx = 0;
        for (Map.Entry<String, String> entry : sysProps.entrySet()) {
            keys[idx] = entry.getKey();
            values[idx] = entry.getValue();
            idx++;
        }

        try {
            boolean ok = spoofProperties(keys, values, DEBUG);
            if (ok) {
                sNativePropsSpoofed = true;
                dlog("Property area virtualization active (" + keys.length + " rules)");
            } else {
                Log.w(TAG, "Property area virtualization returned false");
            }
        } catch (Throwable t) {
            Log.e(TAG, "Failed to run spoofProperties", t);
        }
    }

    private static boolean spoofProperties(String[] keys, String[] values, boolean debug) {
        try {
            return SystemProperties.spoofProperties(keys, values, debug);
        } catch (Throwable t) {
            try {
                return nativeSpoofProperties(keys, values, debug);
            } catch (Throwable t2) {
                Log.e(TAG, "Failed to spoof native properties", t2);
                return false;
            }
        }
    }

    private static native boolean nativeSpoofProperties(
            String[] keys, String[] values, boolean debug);

    private static void putPropIfPresent(Map<String, String> map, String key, String value) {
        if (!TextUtils.isEmpty(value)) {
            map.putIfAbsent(key, value);
        }
    }

    private static boolean isGmsAddAccountActivityOnTop() {
        try {
            final ActivityTaskManager.RootTaskInfo focusedTask =
                    ActivityTaskManager.getService().getFocusedRootTaskInfo();

            return focusedTask != null && focusedTask.topActivity != null
                    && focusedTask.topActivity.equals(GMS_ADD_ACCOUNT_ACTIVITY);
        } catch (Exception e) {
            Log.e(TAG, "Unable to get top activity!", e);
        }

        return false;
    }

    public static boolean shouldBypassTaskPermission(Context context) {
        // GMS/Finsky don't have MANAGE_ACTIVITY_TASKS permission
        final int callingUid = Binder.getCallingUid();

        try {
            int gmsUid = context.getPackageManager()
                    .getApplicationInfo(PACKAGE_GMS, 0).uid;
            int finskyUid = context.getPackageManager()
                    .getApplicationInfo(PACKAGE_FINSKY, 0).uid;

            dlog("shouldBypassTaskPermission: gmsUid:" + gmsUid +
                    " finskyUid:" + finskyUid +
                    " callingUid:" + callingUid);

            return (callingUid == gmsUid || callingUid == finskyUid);
        } catch (Exception e) {
            Log.e(TAG, "shouldBypassTaskPermission: unable to get gms/finsky uid", e);
            return false;
        }
    }

    private static boolean isCallerSafetyNet() {
        return sIsGms && Arrays.stream(Thread.currentThread().getStackTrace())
                .anyMatch(elem -> elem.getClassName().toLowerCase(Locale.ROOT).contains("droidguard"));
    }

    public static void onEngineGetCertificateChain() {
        // If a keybox is found, don't block key attestation
        if (KeyProviderManager.isKeyboxAvailable()) {
            dlog("Key attestation blocking is disabled because a keybox is defined to spoof");
            return;
        }

        // Check stack for SafetyNet or Play Integrity
        if (isCallerSafetyNet() || sIsFinsky) {
            dlog("Blocked key attestation sIsGms=" + sIsGms + " sIsFinsky=" + sIsFinsky);
            throw new UnsupportedOperationException();
        }
    }

    public static void dlog(String msg) {
        if (DEBUG) Log.d(TAG, "[" + sProcessName + "] " + msg);
    }
}
