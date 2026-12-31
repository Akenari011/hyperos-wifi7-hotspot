package io.github.akenari011.wifi7hotspot;

import android.content.Context;
import android.provider.Settings;

/**
 * Shared configuration contract stored in Settings.Global.
 * Settings (UID 1000) writes directly; system_server reads live without reboot.
 */
public final class Config {
    public static final String TAG = "HyperWifi7Hotspot";

    public static final String KEY_WIFI7_ENABLED = "hyperos_sap_wifi7_enabled";
    public static final String KEY_5G_CHANNEL = "hyperos_sap_5g_channel";
    public static final String KEY_5G_BANDWIDTH = "hyperos_sap_5g_bandwidth";

    public static final int DEFAULT_WIFI7_ENABLED = 1; // Enabled by default once module is activated
    public static final int DEFAULT_5G_CHANNEL = 0;    // 0 = Auto (ACS)
    public static final int DEFAULT_5G_BANDWIDTH = 0;  // 0 = Auto, 80 = 80 MHz, 160 = 160 MHz

    public static final String[] WIFI7_LABELS = new String[] {
        "关闭 (Wi-Fi 6)",
        "开启 (Wi-Fi 7)"
    };

    // Matches CN regulatory domain 5 GHz channels verified on bixi (SM8750 / peach_v2)
    public static final int[] CHANNEL_5G_VALUES = new int[] {
        0,
        36, 40, 44, 48,
        52, 56, 60, 64,
        149, 153, 157, 161, 165
    };

    public static final String[] CHANNEL_5G_LABELS = new String[] {
        "自动",
        "36 (5180 MHz · 160M)",
        "40 (5200 MHz · 160M)",
        "44 (5220 MHz · 160M)",
        "48 (5240 MHz · 160M)",
        "52 (5260 MHz · DFS)",
        "56 (5280 MHz · DFS)",
        "60 (5300 MHz · DFS)",
        "64 (5320 MHz · DFS)",
        "149 (5745 MHz · 高功率)",
        "153 (5765 MHz · 高功率)",
        "157 (5785 MHz · 高功率)",
        "161 (5805 MHz · 高功率)",
        "165 (5825 MHz · 高功率)"
    };

    public static final int[] BANDWIDTH_5G_VALUES = new int[] {
        0, 80, 160
    };

    public static final String[] BANDWIDTH_5G_LABELS = new String[] {
        "自动",
        "80 MHz",
        "160 MHz"
    };

    private Config() {}

    public static boolean isWifi7Enabled(Context ctx) {
        if (ctx == null) return DEFAULT_WIFI7_ENABLED == 1;
        try {
            return Settings.Global.getInt(ctx.getContentResolver(),
                    KEY_WIFI7_ENABLED, DEFAULT_WIFI7_ENABLED) != 0;
        } catch (Throwable ignored) {
            return DEFAULT_WIFI7_ENABLED == 1;
        }
    }

    public static boolean setWifi7Enabled(Context ctx, boolean enabled) {
        if (ctx == null) return false;
        try {
            return Settings.Global.putInt(ctx.getContentResolver(),
                    KEY_WIFI7_ENABLED, enabled ? 1 : 0);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static int get5gChannel(Context ctx) {
        if (ctx == null) return DEFAULT_5G_CHANNEL;
        try {
            int ch = Settings.Global.getInt(ctx.getContentResolver(),
                    KEY_5G_CHANNEL, DEFAULT_5G_CHANNEL);
            return isValid5gChannel(ch) ? ch : DEFAULT_5G_CHANNEL;
        } catch (Throwable ignored) {
            return DEFAULT_5G_CHANNEL;
        }
    }

    public static boolean set5gChannel(Context ctx, int channel) {
        if (ctx == null) return false;
        if (!isValid5gChannel(channel)) channel = DEFAULT_5G_CHANNEL;
        try {
            return Settings.Global.putInt(ctx.getContentResolver(), KEY_5G_CHANNEL, channel);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static int get5gBandwidth(Context ctx) {
        if (ctx == null) return DEFAULT_5G_BANDWIDTH;
        try {
            int bw = Settings.Global.getInt(ctx.getContentResolver(),
                    KEY_5G_BANDWIDTH, DEFAULT_5G_BANDWIDTH);
            return isValid5gBandwidth(bw) ? bw : DEFAULT_5G_BANDWIDTH;
        } catch (Throwable ignored) {
            return DEFAULT_5G_BANDWIDTH;
        }
    }

    public static boolean set5gBandwidth(Context ctx, int bw) {
        if (ctx == null) return false;
        if (!isValid5gBandwidth(bw)) bw = DEFAULT_5G_BANDWIDTH;
        try {
            return Settings.Global.putInt(ctx.getContentResolver(), KEY_5G_BANDWIDTH, bw);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isValid5gChannel(int ch) {
        for (int v : CHANNEL_5G_VALUES) {
            if (v == ch) return true;
        }
        return false;
    }

    public static boolean isValid5gBandwidth(int bw) {
        for (int v : BANDWIDTH_5G_VALUES) {
            if (v == bw) return true;
        }
        return false;
    }

    public static int indexOfChannel(int ch) {
        for (int i = 0; i < CHANNEL_5G_VALUES.length; i++) {
            if (CHANNEL_5G_VALUES[i] == ch) return i;
        }
        return 0;
    }

    public static int indexOfBandwidth(int bw) {
        for (int i = 0; i < BANDWIDTH_5G_VALUES.length; i++) {
            if (BANDWIDTH_5G_VALUES[i] == bw) return i;
        }
        return 0;
    }

    public static int channel5gToFreq(int channel) {
        return 5000 + channel * 5;
    }

    /**
     * CN regulatory 5 GHz upper band (149-165, 5745-5825 MHz) is only 100 MHz wide and cannot
     * form a contiguous 160 MHz channel. Clamp safely to 80 MHz on channels 149-165 so SoftAP
     * never fails to start if user picks 149-165 with 160 MHz selected.
     */
    public static int resolveEffective5gBandwidthMhz(int channel, int requestedBwMhz) {
        if (requestedBwMhz == 160 && channel >= 149 && channel <= 165) {
            return 80;
        }
        return requestedBwMhz;
    }
}
