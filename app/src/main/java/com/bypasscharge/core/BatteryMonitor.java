package com.bypasscharge.core;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.PowerManager;

/** 电池 / 充电器 / 屏幕状态。 */
public final class BatteryMonitor {

    public static final class Info {
        public int level;
        public boolean plugged;
        public boolean wireless;
        public int tempC;
        public boolean screenOn;

        public boolean wiredCharging() {
            return plugged && !wireless;
        }
    }

    private BatteryMonitor() {
    }

    public static Info read(Context ctx) {
        Info info = new Info();
        try {
            Intent i = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (i != null) {
                int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                info.level = (level >= 0 && scale > 0) ? (int) (level * 100L / scale) : -1;
                int plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                if (plugged != 0) {
                    info.plugged = true;
                    info.wireless = plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS;
                }
                int t = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
                info.tempC = t / 10;
            }
        } catch (Throwable ignored) {
        }

        // 兜底：部分 ColorOS 版本 sticky 广播里的 EXTRA_PLUGGED 恒为 0（明明在充电），
        // 这里再问一次 BatteryManager。isCharging() 为 true 且 sticky 没给无线标记时按有线处理。
        if (!info.plugged) {
            try {
                BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
                if (bm != null) {
                    boolean charging = bm.isCharging();
                    int st = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS);
                    boolean statusCharging = st == BatteryManager.BATTERY_STATUS_CHARGING
                            || st == BatteryManager.BATTERY_STATUS_FULL;
                    if (charging || statusCharging) {
                        info.plugged = true;
                        info.wireless = false;
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            info.screenOn = pm != null && pm.isInteractive();
        } catch (Throwable ignored) {
            info.screenOn = true;
        }
        return info;
    }
}
