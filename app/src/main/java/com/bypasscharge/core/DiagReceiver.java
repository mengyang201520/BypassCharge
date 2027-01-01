package com.bypasscharge.core;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import com.bypasscharge.service.GameWatchService;

/**
 * 诊断入口（仅输出到 logcat，不改变任何状态）：
 *   adb shell am broadcast -a com.bypasscharge.action.DIAG
 * 输出 tag `BypassDiag`：节点、Settings、BatteryManager、守护/前台、原始功率快照与换算结果。
 */
public class DiagReceiver extends BroadcastReceiver {

    public static final String ACTION = "com.bypasscharge.action.DIAG";
    private static final String TAG = "BypassDiag";

    @Override
    public void onReceive(Context context, Intent intent) {
        final PendingResult pr = goAsync();
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                StringBuilder sb = new StringBuilder();
                sb.append("=== BYPASS DIAG ===\n");
                sb.append("device=").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                        .append(" android=").append(Build.VERSION.RELEASE).append(" sdk=").append(Build.VERSION.SDK_INT).append('\n');
                sb.append("node=").append(BypassController.node()).append(" state=").append(BypassController.state()).append('\n');
                int st = Settings.System.getInt(app.getContentResolver(), BypassController.KEY_SETTINGS_STATE, -1);
                sb.append("settings.bypass_charge_state=").append(st).append('\n');
                BatteryMonitor.Info b = BatteryMonitor.read(app);
                sb.append("battery level=").append(b.level).append(" plugged=").append(b.plugged)
                        .append(" wireless=").append(b.wireless).append(" wired=").append(b.wiredCharging())
                        .append(" temp=").append(b.tempC).append(" screenOn=").append(b.screenOn).append('\n');
                String fg = GameDetector.foregroundPackage(app);
                sb.append("fg=").append(fg).append(" isGame=").append(GameDetector.isGame(app, fg))
                        .append(" src=").append(GameDetector.source()).append('\n');
                sb.append("service alive=").append(GameWatchService.alive).append(" decision=").append(GameWatchService.lastDecision).append('\n');
                PowerMonitor.Reading r = PowerMonitor.read(app);
                sb.append("power battW=").append(r.battW).append(" battA=").append(r.battA).append(" battV=").append(r.battV)
                        .append(" adapterW=").append(r.adapterW).append(" adapterA=").append(r.adapterA).append(" adapterV=").append(r.adapterV)
                        .append(" systemW=").append(r.systemW).append(" battSrc=").append(r.battSrc).append(" adapterSrc=").append(r.adapterSrc)
                        .append(" note=").append(r.note).append('\n');
                sb.append(PowerMonitor.summary(r)).append('\n');
                sb.append("raw:").append('\n').append(PowerMonitor.lastRaw()).append('\n');
                sb.append("=== END DIAG ===");
                for (String line : sb.toString().split("\n")) {
                    Log.i(TAG, line);
                }
            } catch (Throwable t) {
                Log.e(TAG, "diag failed", t);
            } finally {
                try {
                    if (pr != null) pr.finish();
                } catch (Throwable ignored) {
                }
            }
        }, "bypass-diag").start();
    }
}
