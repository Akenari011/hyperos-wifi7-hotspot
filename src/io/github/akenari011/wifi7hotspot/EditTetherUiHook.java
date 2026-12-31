package io.github.akenari011.wifi7hotspot;

import android.content.Context;
import android.content.res.Resources;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Adapter;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.WeakHashMap;

import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedModule;

/**
 * Modern libxposed API 101/102 UI hook for HyperOS com.android.settings.wifi.EditTetherFragment.
 * Clones the native channel_fields HyperCellLayout + miuix.appcompat.widget.Spinner rows directly
 * into wifi_ap_advanced_card right below "选择 AP 频段", preserving HyperCellLayout internal IDs
 * so MIUIX Spinner displays identically to stock rows.
 */
public final class EditTetherUiHook {
    private static final String CLS_EDIT_TETHER = "com.android.settings.wifi.EditTetherFragment";
    private static final String TAG_WIFI7_ROW = "hyper_wifi7_row_11be";
    private static final String TAG_CH5G_ROW = "hyper_wifi7_row_ch5g";
    private static final String TAG_BW5G_ROW = "hyper_wifi7_row_bw5g";

    private static final ThreadLocal<Boolean> sCapturingInflate = new ThreadLocal<>();
    private static volatile int sEditLayoutResId = 0;

    private static final WeakHashMap<Object, UiHolder> sHolders = new WeakHashMap<>();

    private static final class UiHolder {
        AdapterView<?> origBandSpinner;
        View rowWifi7;
        View rowCh5g;
        View rowBw5g;
        AdapterView<?> spWifi7;
        AdapterView<?> spCh5g;
        AdapterView<?> spBw5g;
        boolean origWifi7;
        int origCh5g;
        int origBw5g;
    }

    private EditTetherUiHook() {}

    public static void init(XposedModule module, ClassLoader cl) {
        Class<?> fragCls;
        try {
            fragCls = cl.loadClass(CLS_EDIT_TETHER);
        } catch (Throwable t) {
            module.log(Log.WARN, Config.TAG, "EditTetherFragment not found", t);
            return;
        }

        hookLayoutInflaterCapture(module);
        hookEditTetherFragment(module, fragCls);
        module.log(Log.INFO, Config.TAG, "EditTetherFragment UI hooks installed");
    }

    private static void hookLayoutInflaterCapture(XposedModule module) {
        try {
            Method inflate3 = LayoutInflater.class.getDeclaredMethod(
                    "inflate", int.class, ViewGroup.class, boolean.class);
            module.hook(inflate3)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (sEditLayoutResId == 0 && Boolean.TRUE.equals(sCapturingInflate.get())) {
                            int resId = (Integer) chain.getArg(0);
                            if (resId != 0) {
                                sEditLayoutResId = resId;
                                module.log(Log.INFO, Config.TAG,
                                        "Captured EditTether layout resId=0x"
                                                + Integer.toHexString(resId));
                            }
                        }
                        return chain.proceed();
                    });
        } catch (Throwable t) {
            module.log(Log.WARN, Config.TAG, "Hook LayoutInflater.inflate(3) failed", t);
        }

        try {
            Method inflate2 = LayoutInflater.class.getDeclaredMethod(
                    "inflate", int.class, ViewGroup.class);
            module.hook(inflate2)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (sEditLayoutResId == 0 && Boolean.TRUE.equals(sCapturingInflate.get())) {
                            int resId = (Integer) chain.getArg(0);
                            if (resId != 0) {
                                sEditLayoutResId = resId;
                                module.log(Log.INFO, Config.TAG,
                                        "Captured EditTether layout resId=0x"
                                                + Integer.toHexString(resId));
                            }
                        }
                        return chain.proceed();
                    });
        } catch (Throwable ignored) {
        }
    }

    private static void hookEditTetherFragment(XposedModule module, Class<?> fragCls) {
        try {
            Method onInflate = fragCls.getDeclaredMethod(
                    "onInflateView", LayoutInflater.class, ViewGroup.class, Bundle.class);
            module.hook(onInflate)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (sEditLayoutResId == 0) sCapturingInflate.set(Boolean.TRUE);
                        try {
                            return chain.proceed();
                        } finally {
                            sCapturingInflate.set(Boolean.FALSE);
                        }
                    });
        } catch (Throwable t) {
            module.log(Log.WARN, Config.TAG, "Hook onInflateView failed", t);
        }

        try {
            Method onViewCreated = fragCls.getDeclaredMethod(
                    "onViewCreated", View.class, Bundle.class);
            module.hook(onViewCreated)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object res = chain.proceed();
                        Object frag = chain.getThisObject();
                        View root = (View) chain.getArg(0);
                        if (frag != null && root != null) {
                            try {
                                injectNativeRows(module, frag, root);
                            } catch (Throwable t) {
                                module.log(Log.ERROR, Config.TAG, "injectNativeRows failed", t);
                            }
                        }
                        return res;
                    });
        } catch (Throwable t) {
            module.log(Log.ERROR, Config.TAG, "Hook onViewCreated failed", t);
        }

        try {
            Method onItemSelected = fragCls.getDeclaredMethod(
                    "onItemSelected", AdapterView.class, View.class, int.class, long.class);
            module.hook(onItemSelected)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object res = chain.proceed();
                        Object frag = chain.getThisObject();
                        UiHolder h;
                        synchronized (sHolders) {
                            h = sHolders.get(frag);
                        }
                        if (h != null && h.origBandSpinner != null
                                && chain.getArg(0) == h.origBandSpinner) {
                            update5gRowsVisibility(frag, h);
                        }
                        return res;
                    });
        } catch (Throwable t) {
            module.log(Log.WARN, Config.TAG, "Hook onItemSelected failed", t);
        }

        try {
            Method onSave = fragCls.getDeclaredMethod("onSave");
            module.hook(onSave)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object frag = chain.getThisObject();
                        UiHolder h;
                        synchronized (sHolders) {
                            h = sHolders.get(frag);
                        }
                        Context ctx = getFragmentContext(frag);
                        boolean changed = false;
                        if (h != null && ctx != null) {
                            boolean newWifi7 = h.spWifi7 != null
                                    && h.spWifi7.getSelectedItemPosition() == 1;
                            int chIdx = h.spCh5g != null ? h.spCh5g.getSelectedItemPosition() : 0;
                            int bwIdx = h.spBw5g != null ? h.spBw5g.getSelectedItemPosition() : 0;
                            if (chIdx < 0 || chIdx >= Config.CHANNEL_5G_VALUES.length) chIdx = 0;
                            if (bwIdx < 0 || bwIdx >= Config.BANDWIDTH_5G_VALUES.length) bwIdx = 0;
                            int newCh = Config.CHANNEL_5G_VALUES[chIdx];
                            int newBw = Config.BANDWIDTH_5G_VALUES[bwIdx];

                            changed = (newWifi7 != h.origWifi7)
                                    || (newCh != h.origCh5g)
                                    || (newBw != h.origBw5g);

                            Config.setWifi7Enabled(ctx, newWifi7);
                            Config.set5gChannel(ctx, newCh);
                            Config.set5gBandwidth(ctx, newBw);

                            h.origWifi7 = newWifi7;
                            h.origCh5g = newCh;
                            h.origBw5g = newBw;

                            if (changed) {
                                module.log(Log.INFO, Config.TAG,
                                        "Saved settings wifi7=" + newWifi7
                                                + " ch5g=" + newCh
                                                + " bw5g=" + newBw);
                            }
                        }
                        Object res = chain.proceed();
                        if (changed && ctx != null && isWifiApEnabled(ctx)) {
                            Toast.makeText(ctx, "Wi-Fi 7 / 信道设置已保存，重开热点后生效",
                                    Toast.LENGTH_SHORT).show();
                        }
                        return res;
                    });
        } catch (Throwable t) {
            module.log(Log.ERROR, Config.TAG, "Hook onSave failed", t);
        }

        try {
            Method buildCfg = fragCls.getDeclaredMethod("buildNewSoftApConfig");
            module.hook(buildCfg)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object cfg = chain.proceed();
                        if (cfg != null) {
                            Context ctx = getFragmentContext(chain.getThisObject());
                            if (ctx != null) {
                                setBooleanFieldQuiet(cfg, "mIeee80211beEnabled",
                                        Config.isWifi7Enabled(ctx));
                            }
                        }
                        return cfg;
                    });
        } catch (Throwable t) {
            module.log(Log.WARN, Config.TAG, "Hook buildNewSoftApConfig failed", t);
        }

        try {
            Method onDestroyView = fragCls.getDeclaredMethod("onDestroyView");
            module.hook(onDestroyView)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        synchronized (sHolders) {
                            sHolders.remove(chain.getThisObject());
                        }
                        return chain.proceed();
                    });
        } catch (Throwable ignored) {
        }
    }

    private static void injectNativeRows(XposedModule module, Object frag, View root) {
        Context ctx = root.getContext();
        Resources res = ctx.getResources();
        String pkg = ctx.getPackageName();

        int channelFieldsId = res.getIdentifier("channel_fields", "id", pkg);
        int chooseChannelId = res.getIdentifier("choose_channel", "id", pkg);
        if (channelFieldsId == 0 || chooseChannelId == 0) {
            module.log(Log.WARN, Config.TAG, "channel_fields or choose_channel id not found");
            return;
        }

        View origChannelRow = root.findViewById(channelFieldsId);
        View origSpinnerView = root.findViewById(chooseChannelId);
        if (origChannelRow == null || !(origSpinnerView instanceof AdapterView<?>)) {
            module.log(Log.WARN, Config.TAG, "origChannelRow or origBandSpinner missing");
            return;
        }
        if (!(origChannelRow.getParent() instanceof ViewGroup)) {
            return;
        }
        ViewGroup cardContainer = (ViewGroup) origChannelRow.getParent();

        if (cardContainer.findViewWithTag(TAG_WIFI7_ROW) != null) {
            return;
        }

        int layoutId = sEditLayoutResId;
        if (layoutId == 0) {
            String[] candidates = {"wifi_ap_dialog", "miui_wifi_ap_dialog", "edit_tether_fragment"};
            for (String name : candidates) {
                int id = res.getIdentifier(name, "layout", pkg);
                if (id != 0) {
                    layoutId = id;
                    break;
                }
            }
        }
        if (layoutId == 0) {
            module.log(Log.WARN, Config.TAG, "EditTether layout resId unavailable");
            return;
        }

        AdapterView<?> origBandSpinner = (AdapterView<?>) origSpinnerView;
        SpinnerStyle style = extractSpinnerStyle(module, ctx, origBandSpinner);

        int insertBase = cardContainer.indexOfChild(origChannelRow) + 1;
        if (insertBase <= 0) insertBase = cardContainer.getChildCount();

        boolean curWifi7 = Config.isWifi7Enabled(ctx);
        int curCh5g = Config.get5gChannel(ctx);
        int curBw5g = Config.get5gBandwidth(ctx);

        ClonedRow rWifi7 = cloneNativeRow(module, frag, ctx, cardContainer, layoutId, channelFieldsId,
                TAG_WIFI7_ROW, "Wi-Fi 7 热点", Config.WIFI7_LABELS, curWifi7 ? 1 : 0, style);
        ClonedRow rCh5g = cloneNativeRow(module, frag, ctx, cardContainer, layoutId, channelFieldsId,
                TAG_CH5G_ROW, "5 GHz 信道", Config.CHANNEL_5G_LABELS,
                Config.indexOfChannel(curCh5g), style);
        ClonedRow rBw5g = cloneNativeRow(module, frag, ctx, cardContainer, layoutId, channelFieldsId,
                TAG_BW5G_ROW, "5 GHz 频宽", Config.BANDWIDTH_5G_LABELS,
                Config.indexOfBandwidth(curBw5g), style);

        if (rWifi7 == null || rCh5g == null || rBw5g == null) {
            module.log(Log.ERROR, Config.TAG, "Failed to clone native HyperCellLayout rows");
            return;
        }

        cardContainer.addView(rWifi7.row, insertBase);
        cardContainer.addView(rCh5g.row, insertBase + 1);
        cardContainer.addView(rBw5g.row, insertBase + 2);

        UiHolder holder = new UiHolder();
        holder.origBandSpinner = origBandSpinner;
        holder.rowWifi7 = rWifi7.row;
        holder.rowCh5g = rCh5g.row;
        holder.rowBw5g = rBw5g.row;
        holder.spWifi7 = rWifi7.spinner;
        holder.spCh5g = rCh5g.spinner;
        holder.spBw5g = rBw5g.spinner;
        holder.origWifi7 = curWifi7;
        holder.origCh5g = curCh5g;
        holder.origBw5g = curBw5g;

        synchronized (sHolders) {
            sHolders.put(frag, holder);
        }

        update5gRowsVisibility(frag, holder);
        origBandSpinner.post(() -> update5gRowsVisibility(frag, holder));
    }

    private static final class ClonedRow {
        final View row;
        final AdapterView<?> spinner;

        ClonedRow(View row, AdapterView<?> spinner) {
            this.row = row;
            this.spinner = spinner;
        }
    }

    private static final class SpinnerStyle {
        int itemLayoutRes;
        int dropDownLayoutRes;
        int fieldId;
        String origAdapterCls;
    }

    private static SpinnerStyle extractSpinnerStyle(
            XposedModule module, Context ctx, AdapterView<?> origSpinner) {
        SpinnerStyle style = new SpinnerStyle();
        Adapter adapter = origSpinner.getAdapter();
        style.origAdapterCls = adapter != null ? adapter.getClass().getName() : "null";

        if (adapter != null) {
            style.itemLayoutRes = readIntFieldDeep(adapter, "mResource", 0);
            style.dropDownLayoutRes = readIntFieldDeep(adapter, "mDropDownResource", 0);
            style.fieldId = readIntFieldDeep(adapter, "mFieldId", 0);
            // Some MIUIX adapters wrap an inner ArrayAdapter in a field
            if (style.itemLayoutRes == 0) {
                Object inner = findAdapterField(adapter);
                if (inner != null) {
                    style.itemLayoutRes = readIntFieldDeep(inner, "mResource", 0);
                    style.dropDownLayoutRes = readIntFieldDeep(inner, "mDropDownResource", 0);
                    style.fieldId = readIntFieldDeep(inner, "mFieldId", 0);
                }
            }
        }
        Resources res = ctx.getResources();
        String pkg = ctx.getPackageName();
        if (style.itemLayoutRes == 0) {
            style.itemLayoutRes = res.getIdentifier(
                    "miuix_appcompat_simple_spinner_layout_integrated", "layout", pkg);
        }
        if (style.itemLayoutRes == 0) {
            style.itemLayoutRes = android.R.layout.simple_spinner_item;
        }
        if (style.dropDownLayoutRes == 0) {
            style.dropDownLayoutRes = res.getIdentifier(
                    "miuix_appcompat_simple_spinner_dropdown_item", "layout", pkg);
        }
        if (style.dropDownLayoutRes == 0) {
            style.dropDownLayoutRes = android.R.layout.simple_spinner_dropdown_item;
        }
        module.log(Log.INFO, Config.TAG, "Orig spinner adapter=" + style.origAdapterCls
                + " itemRes=0x" + Integer.toHexString(style.itemLayoutRes)
                + " dropRes=0x" + Integer.toHexString(style.dropDownLayoutRes)
                + " fieldId=0x" + Integer.toHexString(style.fieldId));
        return style;
    }

    private static Object findAdapterField(Object wrapper) {
        Class<?> c = wrapper.getClass();
        while (c != null && c != Object.class) {
            for (Field f : c.getDeclaredFields()) {
                if (Adapter.class.isAssignableFrom(f.getType())) {
                    try {
                        f.setAccessible(true);
                        Object inner = f.get(wrapper);
                        if (inner != null && inner != wrapper) return inner;
                    } catch (Throwable ignored) {
                    }
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ClonedRow cloneNativeRow(
            XposedModule module,
            Object frag,
            Context ctx,
            ViewGroup cardContainer,
            int layoutId,
            int channelFieldsId,
            String tag,
            String title,
            String[] entries,
            int selectedIndex,
            SpinnerStyle style) {
        View tempRoot = LayoutInflater.from(ctx).inflate(layoutId, cardContainer, false);
        View row = tempRoot.findViewById(channelFieldsId);
        if (row == null) return null;
        if (row.getParent() instanceof ViewGroup) {
            ((ViewGroup) row.getParent()).removeView(row);
        }

        // Only replace row's own ID and disable instance-state saving on cloned children.
        // Do NOT rewrite internal child IDs inside HyperCellLayout, because HyperCellLayout
        // templates bind child slot positions to their XML resource IDs!
        row.setId(View.generateViewId());
        row.setTag(tag);
        row.setVisibility(View.VISIBLE);
        row.setSaveFromParentEnabled(false);

        TextView titleTv = null;
        AdapterView<?> spinner = null;
        if (row instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) row;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View child = vg.getChildAt(i);
                child.setSaveEnabled(false);
                if (child instanceof AdapterView<?>) {
                    spinner = (AdapterView<?>) child;
                } else if (child instanceof TextView) {
                    if (titleTv == null && child.getVisibility() == View.VISIBLE) {
                        titleTv = (TextView) child;
                    } else {
                        child.setVisibility(View.GONE);
                    }
                }
            }
        }
        if (spinner == null) return null;

        if (titleTv != null) {
            titleTv.setText(title);
        }

        // Build ArrayAdapter with verified MIUIX item layout & dropdown layout independently
        int itemRes = style.itemLayoutRes;
        int fieldId = (style.fieldId != 0) ? style.fieldId : android.R.id.text1;
        ArrayAdapter<String> adapter;
        try {
            ArrayAdapter<String> candidate = new ArrayAdapter<>(ctx, itemRes, fieldId, entries);
            candidate.getView(0, null, spinner);
            adapter = candidate;
        } catch (Throwable t1) {
            module.log(Log.WARN, Config.TAG, "MIUIX itemRes failed, using fallback: " + t1);
            adapter = new ArrayAdapter<>(ctx, android.R.layout.simple_spinner_item, entries);
        }

        try {
            adapter.setDropDownViewResource(style.dropDownLayoutRes);
            adapter.getDropDownView(0, null, spinner);
        } catch (Throwable t2) {
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        }

        spinner.setVisibility(View.VISIBLE);
        ((AdapterView) spinner).setAdapter(adapter);

        int safeIdx = (selectedIndex >= 0 && selectedIndex < entries.length) ? selectedIndex : 0;
        spinner.setSelection(safeIdx);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                invokeValidate(frag);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        final View spView = spinner;
        row.setClickable(true);
        row.setOnClickListener(v -> spView.performClick());

        return new ClonedRow(row, spinner);
    }

    private static void invokeValidate(Object frag) {
        if (frag == null) return;
        try {
            Method m = frag.getClass().getDeclaredMethod("validate");
            m.setAccessible(true);
            m.invoke(frag);
        } catch (Throwable ignored) {
        }
    }

    private static void update5gRowsVisibility(Object frag, UiHolder h) {
        if (h == null || h.origBandSpinner == null) return;
        boolean is5g = is5gBandSelected(h.origBandSpinner);
        int vis = is5g ? View.VISIBLE : View.GONE;
        if (h.rowCh5g != null && h.rowCh5g.getVisibility() != vis) {
            h.rowCh5g.setVisibility(vis);
        }
        if (h.rowBw5g != null && h.rowBw5g.getVisibility() != vis) {
            h.rowBw5g.setVisibility(vis);
        }
        invokeUpdateCardRadius(frag);
    }

    private static boolean is5gBandSelected(AdapterView<?> bandSpinner) {
        try {
            Object item = bandSpinner.getSelectedItem();
            if (item != null) {
                String text = item.toString();
                if (text.contains("5")) return true;
                if (text.contains("2.4")) return false;
            }
            return bandSpinner.getSelectedItemPosition() > 0;
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static void invokeUpdateCardRadius(Object frag) {
        if (frag == null) return;
        try {
            Method m = frag.getClass().getDeclaredMethod("updateWifiApAdvancedCardRadiusModes");
            m.setAccessible(true);
            m.invoke(frag);
        } catch (Throwable ignored) {
        }
    }

    private static Context getFragmentContext(Object frag) {
        if (frag == null) return null;
        try {
            Method m = frag.getClass().getMethod("getContext");
            return (Context) m.invoke(frag);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isWifiApEnabled(Context ctx) {
        try {
            Object wm = ctx.getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                Method m = wm.getClass().getMethod("isWifiApEnabled");
                return Boolean.TRUE.equals(m.invoke(wm));
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void setBooleanFieldQuiet(Object obj, String fieldName, boolean val) {
        Class<?> c = obj.getClass();
        while (c != null && c != Object.class) {
            try {
                Field f = c.getDeclaredField(fieldName);
                f.setAccessible(true);
                f.setBoolean(obj, val);
                return;
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            } catch (Throwable ignored) {
                return;
            }
        }
    }

    private static int readIntFieldDeep(Object obj, String fieldName, int fallback) {
        Class<?> c = obj.getClass();
        while (c != null && c != Object.class) {
            try {
                Field f = c.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f.getInt(obj);
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            } catch (Throwable t) {
                return fallback;
            }
        }
        return fallback;
    }
}
