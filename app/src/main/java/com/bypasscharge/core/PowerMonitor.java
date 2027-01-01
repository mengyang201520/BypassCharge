package com.bypasscharge.core;

import android.content.Context;
import android.os.BatteryManager;
import android.os.SystemClock;
import android.util.Log;

/**
 * 实时功率：用一条 su 命令把 power_supply / oplus_chg 下的电流、电压、功率节点读出来，
 * 交给纯 Java 的 {@link PowerSnapshot} 归类换算。
 *
 * 读不到时退回 BatteryManager 的电流值（只有电流，没有电压）。
 */
public final class PowerMonitor {

    private static final String TAG = "BypassPower";
    private static volatile String sLastRaw = "";
    private static volatile double sLastLogBatt = Double.NaN;
    private static volatile double sLastLogAdapter = Double.NaN;
    private static volatile long sLastLogAt;

    public static final class Reading {
        public double battW = Double.NaN;
        public double adapterW = Double.NaN;
        public double systemW = Double.NaN;
        public double battA = Double.NaN;
        public double battV = Double.NaN;
        public double adapterA = Double.NaN;
        public double adapterV = Double.NaN;
        public boolean wired;
        public String battSrc = "";
        public String adapterSrc = "";
        public String note = "";
    }

    private static final String[] EXPLICIT = {
            "/sys/class/power_supply/battery/current_now",
            "/sys/class/power_supply/battery/voltage_now",
            "/sys/class/power_supply/usb/current_now",
            "/sys/class/power_supply/usb/voltage_now",
            "/sys/class/power_supply/charger/current_now",
            "/sys/class/power_supply/charger/voltage_now",
            "/sys/class/power_supply/pc_port/current_now",
            "/sys/class/power_supply/pc_port/voltage_now"
    };

    private static final String[] GLOBS = {
            "/sys/class/power_supply/*/*current*",
            "/sys/class/power_supply/*/*voltage*",
            "/sys/class/power_supply/*/*power*",
            "/sys/class/oplus_chg/*/*current*",
            "/sys/class/oplus_chg/*/*voltage*",
            "/sys/class/oplus_chg/*/*power*",
            "/sys/class/oplus_chg/*/*/*current*",
            "/sys/class/oplus_chg/*/*/*voltage*"
    };

    private PowerMonitor() {
    }

    public static Reading read(Context ctx) {
        Reading r = new Reading();
        try {
            r.wired = BatteryMonitor.read(ctx).wiredCharging();
        } catch (Throwable ignored) {
        }

        String raw = BypassController.exec(buildCmd());
        sLastRaw = raw == null ? "" : raw;
        PowerSnapshot.Reading ps = PowerSnapshot.compute(PowerSnapshot.parse(raw));
        r.battW = ps.battW;
        r.adapterW = ps.adapterW;
        r.systemW = ps.systemW;
        r.battA = ps.battA;
        r.battV = ps.battV;
        r.adapterA = ps.adapterA;
        r.adapterV = ps.adapterV;
        r.battSrc = ps.battSrc;
        r.adapterSrc = ps.adapterSrc;

        if (Double.isNaN(r.battA)) {
            try {
                BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
                if (bm != null) {
                    int ua = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                    if (ua != Integer.MIN_VALUE) {
                        r.battA = ua / 1e6;
                        r.note = "电流来自 BatteryManager";
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (Double.isNaN(r.systemW) && !Double.isNaN(r.battW) && r.battW < 0) {
            r.systemW = -r.battW;
        }
        long now = SystemClock.elapsedRealtime();
        boolean bigChange = Double.isNaN(sLastLogBatt) || Double.isNaN(r.battW)
                || Math.abs(r.battW - sLastLogBatt) > 0.05
                || Math.abs(r.adapterW - sLastLogAdapter) > 0.2
                || now - sLastLogAt > 60_000;
        if (bigChange) {
            sLastLogBatt = r.battW;
            sLastLogAdapter = r.adapterW;
            sLastLogAt = now;
            Log.i(TAG, "reading: " + summary(r) + " battSrc=" + r.battSrc + " adapterSrc=" + r.adapterSrc);
        }
        return r;
    }

    /** 最近一次采集到的原始节点文本，供诊断页/DiagReceiver 输出。 */
    public static String lastRaw() {
        return sLastRaw;
    }

    /** 节点列表拼成一条 shell：先显式路径，再通配扫描兜底，最后 exit 0 保证 su 返回码为 0。 */
    private static String buildCmd() {
        StringBuilder cmd = new StringBuilder("for f in");
        for (String p : EXPLICIT) cmd.append(' ').append(p);
        for (String p : GLOBS) cmd.append(' ').append(p);
        cmd.append("; do if [ -f \"$f\" ]; then v=$(cat \"$f\" 2>/dev/null); [ -n \"$v\" ] && echo \"$f=$v\"; fi; done; exit 0");
        return cmd.toString();
    }

    /** 一行摘要，给悬浮条/日志用。 */
    public static String summary(Reading r) {
        if (Double.isNaN(r.battW) && Double.isNaN(r.battA)) return "功率读取失败";
        StringBuilder sb = new StringBuilder();
        if (!Double.isNaN(r.battW)) sb.append(String.format("电池 %+.3fW", r.battW));
        if (!Double.isNaN(r.battA)) sb.append(String.format("(%.3fA)", r.battA));
        if (!Double.isNaN(r.battV)) sb.append(String.format("@%.3fV", r.battV));
        if (!Double.isNaN(r.adapterW)) sb.append(String.format(" 适配器 %.3fW", r.adapterW));
        if (!Double.isNaN(r.adapterA)) sb.append(String.format("(%.3fA)", r.adapterA));
        if (!Double.isNaN(r.adapterV)) sb.append(String.format("@%.3fV", r.adapterV));
        if (!Double.isNaN(r.systemW)) sb.append(String.format(" 系统≈%.3fW", r.systemW));
        return sb.toString();
    }
}
