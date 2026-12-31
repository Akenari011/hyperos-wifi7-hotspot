package io.github.akenari011.wifi7hotspot;

import android.content.Context;
import android.content.res.Resources;
import android.util.Log;
import android.util.SparseIntArray;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedInterface.HookHandle;
import io.github.libxposed.api.XposedModule;

/**
 * Modern libxposed API 101/102 system_server & APEX service-wifi.jar hooks:
 * 1. Live toggle of com.android.wifi.resources:bool/config_wifiSoftapIeee80211beSupported
 *    inside WifiResourceCache (zero global Resources.getBoolean overhead).
 * 2. Allow 802.11be SoftAP in ApConfigUtil (including WPA2/WPA3 per peach_v2 INI support).
 * 3. Apply enable80211BE, 5 GHz channel locking, and 80/160 MHz channel bandwidth directly
 *    in HostapdHalAidlImp before submitting IfaceParams to hostapd AIDL.
 */
public final class WifiServerHook {
    private static final String WIFI_RES_PKG = "com.android.wifi.resources";
    private static final String RES_SOFTAP_11BE = "config_wifiSoftapIeee80211beSupported";
    private static final String CLS_WIFI_RES_CACHE = "android.net.wifi.util.WifiResourceCache";
    private static final String CLS_HOSTAPD_HAL = "com.android.server.wifi.HostapdHalAidlImp";
    private static final String CLS_AP_CONFIG_UTIL = "com.android.server.wifi.util.ApConfigUtil";
    private static final String CLS_HW_MODE_PARAMS =
            "com.android.wifi.x.android.hardware.wifi.hostapd.HwModeParams";
    private static final String CLS_CHANNEL_PARAMS =
            "com.android.wifi.x.android.hardware.wifi.hostapd.ChannelParams";
    private static final String CLS_IFACE_PARAMS =
            "com.android.wifi.x.android.hardware.wifi.hostapd.IfaceParams";
    private static final String CLS_FREQ_RANGE =
            "com.android.wifi.x.android.hardware.wifi.hostapd.FrequencyRange";
    private static final String CLS_BAND_MASK =
            "com.android.wifi.x.android.hardware.wifi.hostapd.BandMask";
    private static final String CLS_CH_BANDWIDTH =
            "com.android.wifi.x.android.hardware.wifi.hostapd.ChannelBandwidth";

    private static final int SOFTAP_BAND_5GHZ = 1 << 1; // 2
    private static final int FALLBACK_HAL_BAND_5GHZ = 1 << 1; // 2
    private static final int FALLBACK_HAL_BW_80 = 4;
    private static final int FALLBACK_HAL_BW_160 = 6;

    private static volatile Context sSystemContext;
    private static volatile int s11beResId = 0;

    private static final AtomicBoolean sResCacheHooked = new AtomicBoolean(false);
    private static final AtomicBoolean sWifiServiceHooked = new AtomicBoolean(false);
    private static final AtomicReference<HookHandle> sLoadClassHandle = new AtomicReference<>();

    private WifiServerHook() {}

    public static void init(XposedModule module, ClassLoader systemClassLoader) {
        tryHookWifiResourceCache(module, systemClassLoader);
        if (!tryHookWifiService(module, systemClassLoader)) {
            watchApexServiceLoading(module, systemClassLoader);
        }
    }

    private static Context getSystemContext() {
        Context ctx = sSystemContext;
        if (ctx != null) return ctx;
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method current = at.getMethod("currentActivityThread");
            Object thread = current.invoke(null);
            if (thread != null) {
                Method getSys = at.getMethod("getSystemContext");
                ctx = (Context) getSys.invoke(thread);
                if (ctx != null) sSystemContext = ctx;
            }
        } catch (Throwable ignored) {
        }
        return ctx;
    }

    private static void resolveResIdFromCacheObj(XposedModule module, Object cacheObj) {
        if (s11beResId != 0 || cacheObj == null) return;
        for (Field f : cacheObj.getClass().getDeclaredFields()) {
            if (Resources.class.isAssignableFrom(f.getType())) {
                try {
                    f.setAccessible(true);
                    Resources res = (Resources) f.get(cacheObj);
                    if (res != null) {
                        int id = res.getIdentifier(RES_SOFTAP_11BE, "bool", WIFI_RES_PKG);
                        if (id != 0) {
                            s11beResId = id;
                            module.log(Log.INFO, Config.TAG, "Resolved " + RES_SOFTAP_11BE
                                    + " = 0x" + Integer.toHexString(id));
                            return;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void tryHookWifiResourceCache(XposedModule module, ClassLoader cl) {
        if (sResCacheHooked.get() || cl == null) return;
        Class<?> cacheCls = loadClassOrNull(cl, CLS_WIFI_RES_CACHE);
        if (cacheCls == null) return;
        if (!sResCacheHooked.compareAndSet(false, true)) return;

        int hooked = 0;
        for (Constructor<?> ctor : cacheCls.getDeclaredConstructors()) {
            try {
                module.hook(ctor)
                        .setExceptionMode(ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            Object result = chain.proceed();
                            resolveResIdFromCacheObj(module, chain.getThisObject());
                            return result;
                        });
                hooked++;
            } catch (Throwable t) {
                module.log(Log.WARN, Config.TAG, "Hook WifiResourceCache ctor failed", t);
            }
        }

        for (Method m : cacheCls.getDeclaredMethods()) {
            if (!"getBoolean".equals(m.getName())) continue;
            Class<?>[] params = m.getParameterTypes();
            if (params.length < 1 || params[0] != int.class) continue;
            try {
                module.hook(m)
                        .setExceptionMode(ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            if (s11beResId == 0) {
                                resolveResIdFromCacheObj(module, chain.getThisObject());
                            }
                            int id = (Integer) chain.getArg(0);
                            if (s11beResId != 0 && id == s11beResId) {
                                return Config.isWifi7Enabled(getSystemContext());
                            }
                            return chain.proceed();
                        });
                hooked++;
            } catch (Throwable t) {
                module.log(Log.WARN, Config.TAG, "Hook WifiResourceCache.getBoolean failed", t);
            }
        }
        module.log(Log.INFO, Config.TAG, "WifiResourceCache hooks installed (" + hooked + ")");
    }

    /**
     * In Android 12-17, service-wifi.jar is loaded lazily from the Wi-Fi APEX by
     * SystemServiceManager.startServiceFromJar into a dedicated ClassLoader.
     */
    private static void watchApexServiceLoading(XposedModule module, ClassLoader systemClassLoader) {
        Class<?> ssm = loadClassOrNull(systemClassLoader, "com.android.server.SystemServiceManager");
        if (ssm != null) {
            for (Method m : ssm.getDeclaredMethods()) {
                if (!"startServiceFromJar".equals(m.getName())) continue;
                try {
                    module.hook(m)
                            .setExceptionMode(ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                Object service = chain.proceed();
                                if (!sWifiServiceHooked.get() && service != null
                                        && chain.getArgs().size() >= 2
                                        && String.valueOf(chain.getArg(1)).contains("service-wifi")) {
                                    ClassLoader cl = service.getClass().getClassLoader();
                                    tryHookWifiResourceCache(module, cl);
                                    tryHookWifiService(module, cl);
                                }
                                return service;
                            });
                } catch (Throwable t) {
                    module.log(Log.WARN, Config.TAG, "Hook startServiceFromJar failed", t);
                }
            }
        }

        // Self-unhooking fallback watcher on ClassLoader.loadClass(String, boolean)
        try {
            Method loadClass = ClassLoader.class.getDeclaredMethod("loadClass",
                    String.class, boolean.class);
            HookHandle handle = module.hook(loadClass)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object res = chain.proceed();
                        if (!sWifiServiceHooked.get() && res instanceof Class<?>) {
                            String name = (String) chain.getArg(0);
                            if (CLS_HOSTAPD_HAL.equals(name) || CLS_AP_CONFIG_UTIL.equals(name)) {
                                ClassLoader cl = ((Class<?>) res).getClassLoader();
                                tryHookWifiResourceCache(module, cl);
                                tryHookWifiService(module, cl);
                            }
                        }
                        return res;
                    });
            sLoadClassHandle.set(handle);
        } catch (Throwable t) {
            module.log(Log.WARN, Config.TAG, "Hook ClassLoader.loadClass fallback failed", t);
        }
    }

    private static boolean tryHookWifiService(XposedModule module, ClassLoader cl) {
        if (cl == null) return false;
        Class<?> halCls = loadClassOrNull(cl, CLS_HOSTAPD_HAL);
        if (halCls == null) return false;
        if (!sWifiServiceHooked.compareAndSet(false, true)) return true;

        // Immediately unhook ClassLoader.loadClass watcher to keep zero runtime overhead
        HookHandle h = sLoadClassHandle.getAndSet(null);
        if (h != null) {
            try {
                h.unhook();
            } catch (Throwable ignored) {
            }
        }

        hookApConfigUtil(module, cl);
        hookHostapdHal(module, cl, halCls);
        module.log(Log.INFO, Config.TAG, "APEX service-wifi.jar hooks installed");
        return true;
    }

    private static void hookApConfigUtil(XposedModule module, ClassLoader cl) {
        Class<?> utilCls = loadClassOrNull(cl, CLS_AP_CONFIG_UTIL);
        if (utilCls == null) {
            module.log(Log.WARN, Config.TAG, "ApConfigUtil not found");
            return;
        }
        int hooked = 0;
        for (Method m : utilCls.getDeclaredMethods()) {
            String name = m.getName();
            if ("is11beAllowedForThisConfiguration".equals(name)) {
                try {
                    module.hook(m)
                            .setExceptionMode(ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                chain.proceed();
                                return Config.isWifi7Enabled(getSystemContext());
                            });
                    hooked++;
                } catch (Throwable t) {
                    module.log(Log.WARN, Config.TAG, "Hook is11beAllowed failed", t);
                }
            } else if ("is11beDisabledForSecurityType".equals(name)) {
                try {
                    module.hook(m)
                            .setExceptionMode(ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                if (Config.isWifi7Enabled(getSystemContext())) {
                                    return false;
                                }
                                return chain.proceed();
                            });
                    hooked++;
                } catch (Throwable t) {
                    module.log(Log.WARN, Config.TAG, "Hook is11beDisabledForSecurityType failed", t);
                }
            }
        }
        module.log(Log.INFO, Config.TAG, "ApConfigUtil 11be hooks installed (" + hooked + ")");
    }

    private static void hookHostapdHal(XposedModule module, ClassLoader cl, Class<?> halCls) {
        final int halBand5g = readStaticInt(cl, CLS_BAND_MASK, "BAND_5_GHZ", FALLBACK_HAL_BAND_5GHZ);
        final int halBw80 = readStaticInt(cl, CLS_CH_BANDWIDTH, "BANDWIDTH_80", FALLBACK_HAL_BW_80);
        final int halBw160 = readStaticInt(cl, CLS_CH_BANDWIDTH, "BANDWIDTH_160", FALLBACK_HAL_BW_160);

        int hwHooked = 0;
        int chHooked = 0;
        int ifaceHooked = 0;

        for (Method m : halCls.getDeclaredMethods()) {
            Class<?> ret = m.getReturnType();
            Class<?>[] params = m.getParameterTypes();

            // Unique method in HostapdHalAidlImp: (SoftApConfiguration) -> HwModeParams
            if (CLS_HW_MODE_PARAMS.equals(ret.getName())
                    && params.length == 1
                    && "android.net.wifi.SoftApConfiguration".equals(params[0].getName())) {
                try {
                    module.hook(m)
                            .setExceptionMode(ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                Object hwMode = chain.proceed();
                                Object softApCfg = chain.getArg(0);
                                if (hwMode != null) {
                                    patchHwModeParams(module, hwMode, softApCfg, halBw80, halBw160);
                                }
                                return hwMode;
                            });
                    hwHooked++;
                } catch (Throwable t) {
                    module.log(Log.WARN, Config.TAG, "Hook HwModeParams builder failed", t);
                }
            }

            // Unique method in HostapdHalAidlImp: (SoftApConfiguration) -> ChannelParams[]
            if (ret.isArray()
                    && ret.getComponentType() != null
                    && CLS_CHANNEL_PARAMS.equals(ret.getComponentType().getName())
                    && params.length == 1
                    && "android.net.wifi.SoftApConfiguration".equals(params[0].getName())) {
                try {
                    module.hook(m)
                            .setExceptionMode(ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                Object cpArray = chain.proceed();
                                Object softApCfg = chain.getArg(0);
                                if (cpArray != null && has5gBand(softApCfg)) {
                                    patchChannelParams(module, cl, cpArray, halBand5g);
                                }
                                return cpArray;
                            });
                    chHooked++;
                } catch (Throwable t) {
                    module.log(Log.WARN, Config.TAG, "Hook ChannelParams builder failed", t);
                }
            }

            // Redundant safety net on (..., SoftApConfiguration, ...) -> IfaceParams in case
            // ART inlined the private HwModeParams / ChannelParams helper methods.
            if (CLS_IFACE_PARAMS.equals(ret.getName())) {
                int cfgIdx = -1;
                for (int i = 0; i < params.length; i++) {
                    if ("android.net.wifi.SoftApConfiguration".equals(params[i].getName())) {
                        cfgIdx = i;
                        break;
                    }
                }
                if (cfgIdx >= 0) {
                    final int softApArgIdx = cfgIdx;
                    try {
                        module.deoptimize(m);
                        module.hook(m)
                                .setExceptionMode(ExceptionMode.PROTECTIVE)
                                .intercept(chain -> {
                                    Object ifaceParams = chain.proceed();
                                    Object softApCfg = chain.getArg(softApArgIdx);
                                    if (ifaceParams != null) {
                                        Object hw = getObjectField(ifaceParams, "hwModeParams");
                                        if (hw != null) {
                                            patchHwModeParams(module, hw, softApCfg, halBw80, halBw160);
                                        }
                                        Object cp = getObjectField(ifaceParams, "channelParams");
                                        if (cp != null && has5gBand(softApCfg)) {
                                            patchChannelParams(module, cl, cp, halBand5g);
                                        }
                                    }
                                    return ifaceParams;
                                });
                        ifaceHooked++;
                    } catch (Throwable t) {
                        module.log(Log.WARN, Config.TAG, "Hook IfaceParams builder failed", t);
                    }
                }
            }

            if ("addAccessPoint".equals(m.getName()) && params.length >= 2) {
                try {
                    module.deoptimize(m);
                    module.hook(m)
                            .setExceptionMode(ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                Context ctx = getSystemContext();
                                boolean is5g = has5gBand(chain.getArg(1));
                                int ch = Config.get5gChannel(ctx);
                                int reqBw = Config.get5gBandwidth(ctx);
                                int effBw = Config.resolveEffective5gBandwidthMhz(ch, reqBw);
                                module.log(Log.INFO, Config.TAG,
                                        "addAccessPoint iface=" + chain.getArg(0)
                                                + " has5g=" + is5g
                                                + " wifi7=" + Config.isWifi7Enabled(ctx)
                                                + " ch5g=" + ch
                                                + " bw5g=" + effBw + "MHz");
                                return chain.proceed();
                            });
                } catch (Throwable ignored) {
                }
            }
        }

        module.log(Log.INFO, Config.TAG, "HostapdHalAidlImp hooked (hwMode=" + hwHooked
                + ", channelParams=" + chHooked + ", ifaceParams=" + ifaceHooked + ")");
    }

    private static void patchHwModeParams(
            XposedModule module, Object hwMode, Object softApCfg, int halBw80, int halBw160) {
        try {
            Context ctx = getSystemContext();
            boolean wifi7 = Config.isWifi7Enabled(ctx);
            setBooleanField(hwMode, "enable80211BE", wifi7);
            if (wifi7) {
                setBooleanField(hwMode, "enable80211AX", true);
                setBooleanField(hwMode, "enable80211AC", true);
                setBooleanField(hwMode, "enable80211N", true);
            }
            if (has5gBand(softApCfg)) {
                int ch = Config.get5gChannel(ctx);
                int reqBw = Config.get5gBandwidth(ctx);
                int effBw = Config.resolveEffective5gBandwidthMhz(ch, reqBw);
                if (effBw == 80) {
                    setIntField(hwMode, "maximumChannelBandwidth", halBw80);
                } else if (effBw == 160) {
                    setIntField(hwMode, "maximumChannelBandwidth", halBw160);
                }
            }
        } catch (Throwable t) {
            module.log(Log.ERROR, Config.TAG, "patchHwModeParams failed", t);
        }
    }

    private static void patchChannelParams(
            XposedModule module, ClassLoader cl, Object cpArray, int halBand5g) {
        try {
            Context ctx = getSystemContext();
            int ch = Config.get5gChannel(ctx);
            int reqBw = Config.get5gBandwidth(ctx);
            if (ch == 0 && reqBw != 160) return;

            int startMhz;
            int endMhz;
            if (ch > 0) {
                int freq = Config.channel5gToFreq(ch);
                startMhz = freq;
                endMhz = freq;
            } else {
                // Auto channel + 160 MHz: restrict ACS to ch 36-64 (5180-5320 MHz),
                // the only contiguous 160 MHz 5 GHz block permitted in CN regdomain.
                startMhz = 5180;
                endMhz = 5320;
            }

            int len = Array.getLength(cpArray);
            for (int i = 0; i < len; i++) {
                Object cp = Array.get(cpArray, i);
                if (cp == null) continue;
                int mask = getIntField(cp, "bandMask", 0);
                if (len == 1 || (mask & halBand5g) != 0) {
                    setIntField(cp, "bandMask", halBand5g);
                    setBooleanField(cp, "enableAcs", true);
                    setIntField(cp, "channel", 0);
                    setBooleanField(cp, "acsShouldExcludeDfs", false);
                    Object freqArr = buildFrequencyRangeArray(module, cl, startMhz, endMhz);
                    if (freqArr != null) {
                        setObjectField(cp, "acsChannelFreqRangesMhz", freqArr);
                    }
                }
            }
        } catch (Throwable t) {
            module.log(Log.ERROR, Config.TAG, "patchChannelParams failed", t);
        }
    }

    private static boolean has5gBand(Object softApConfig) {
        if (softApConfig == null) return false;
        try {
            Field f = findField(softApConfig.getClass(), "mChannels");
            if (f != null) {
                SparseIntArray channels = (SparseIntArray) f.get(softApConfig);
                if (channels != null) {
                    for (int i = 0; i < channels.size(); i++) {
                        if ((channels.keyAt(i) & SOFTAP_BAND_5GHZ) != 0) {
                            return true;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static Object buildFrequencyRangeArray(
            XposedModule module, ClassLoader cl, int startMhz, int endMhz) {
        try {
            Class<?> rangeCls = cl.loadClass(CLS_FREQ_RANGE);
            Object range = rangeCls.getDeclaredConstructor().newInstance();
            if (!setIntFieldQuiet(range, "startMhz", startMhz)
                    || !setIntFieldQuiet(range, "endMhz", endMhz)) {
                int idx = 0;
                for (Field f : rangeCls.getDeclaredFields()) {
                    if (f.getType() == int.class) {
                        f.setAccessible(true);
                        f.setInt(range, idx == 0 ? startMhz : endMhz);
                        if (++idx >= 2) break;
                    }
                }
            }
            Object arr = Array.newInstance(rangeCls, 1);
            Array.set(arr, 0, range);
            return arr;
        } catch (Throwable t) {
            module.log(Log.ERROR, Config.TAG, "buildFrequencyRangeArray failed", t);
            return null;
        }
    }

    private static Class<?> loadClassOrNull(ClassLoader cl, String name) {
        if (cl == null) return null;
        try {
            return cl.loadClass(name);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field findField(Class<?> cls, String name) {
        Class<?> c = cls;
        while (c != null && c != Object.class) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            }
        }
        return null;
    }

    private static int readStaticInt(ClassLoader cl, String clsName, String field, int fallback) {
        try {
            Class<?> c = loadClassOrNull(cl, clsName);
            if (c != null) {
                Field f = findField(c, field);
                if (f != null) return f.getInt(null);
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    private static int getIntField(Object obj, String name, int fallback) {
        try {
            Field f = findField(obj.getClass(), name);
            if (f != null) return f.getInt(obj);
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    private static void setIntField(Object obj, String name, int val) throws IllegalAccessException {
        Field f = findField(obj.getClass(), name);
        if (f != null) f.setInt(obj, val);
    }

    private static boolean setIntFieldQuiet(Object obj, String name, int val) {
        try {
            Field f = findField(obj.getClass(), name);
            if (f != null) {
                f.setInt(obj, val);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void setBooleanField(Object obj, String name, boolean val) throws IllegalAccessException {
        Field f = findField(obj.getClass(), name);
        if (f != null) f.setBoolean(obj, val);
    }

    private static Object getObjectField(Object obj, String name) {
        try {
            Field f = findField(obj.getClass(), name);
            if (f != null) return f.get(obj);
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void setObjectField(Object obj, String name, Object val) throws IllegalAccessException {
        Field f = findField(obj.getClass(), name);
        if (f != null) f.set(obj, val);
    }
}
