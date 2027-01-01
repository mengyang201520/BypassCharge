package com.bypasscharge.core;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import com.bypasscharge.service.GameWatchService;

/**
 * 供游戏助手面板里的"旁路"磁贴 / 其它应用调用：收到广播后写节点，并通过有序广播把结果回传。
 *
 * 有序广播的 resultData: "on" / "off" / "fail"，resultCode: 1 成功 / 0 失败。
 * 动作异步执行（goAsync），避免在主线程执行 su 导致阻塞/ANR。
 */
public class ToggleReceiver extends BroadcastReceiver {

    public static final String ACTION = "com.bypasscharge.action.TOGGLE";
    private static final String TAG = "ToggleReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        final PendingResult pr = goAsync();
        final Context app = context.getApplicationContext();
        final String st = intent == null ? null : intent.getStringExtra("state");
        final boolean quiet = intent != null && intent.getBooleanExtra("quiet", false);
        final Handler main = new Handler(Looper.getMainLooper());

        // 只接受游戏助手 / adb shell / 本应用的广播，避免任意第三方应用拨动开关
        boolean trusted = true;
        int senderUid = -1;
        // getSentFromUid() 仅 Android 14+ 提供，反射调用避免低版本编译/运行兼容问题
        try {
            java.lang.reflect.Method m = BroadcastReceiver.class.getMethod("getSentFromUid");
            Object v = m.invoke(this);
            if (v instanceof Integer) senderUid = (Integer) v;
        } catch (Throwable ignored) {
        }
        if (senderUid >= 0 && senderUid != android.os.Process.myUid()) {
            trusted = false;
            try {
                String[] pkgs = app.getPackageManager().getPackagesForUid(senderUid);
                if (pkgs != null) {
                    for (String p : pkgs) {
                        if ("com.oplus.games".equals(p) || "com.android.shell".equals(p)) trusted = true;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (!trusted) {
            Log.w(TAG, "reject broadcast from uid=" + senderUid);
            try {
                pr.setResultCode(0);
                pr.setResultData("fail");
                pr.finish();
            } catch (Throwable ignored) {
            }
            return;
        }

        Thread t = new Thread(() -> {
            int target;
            boolean ok;
            try {
                int s = BypassController.state();
                if ("on".equals(st)) {
                    target = BypassController.BYPASS;
                } else if ("off".equals(st)) {
                    target = BypassController.NORMAL;
                } else {
                    target = (s == BypassController.BYPASS)
                            ? BypassController.NORMAL
                            : BypassController.BYPASS;
                }
                if (s == target) {
                    ok = true; // 已经是目标状态，不重复写节点，但补一次 Settings 同步
                    BypassController.ensureSettingsSynced(app, s);
                } else {
                    ok = BypassController.setState(target);
                }
                Log.i(TAG, "toggle state=" + st + " from=" + s + " target=" + target + " ok=" + ok);
            } catch (Throwable e) {
                Log.e(TAG, "toggle failed", e);
                target = "off".equals(st) ? BypassController.NORMAL : BypassController.BYPASS;
                ok = false;
            }
            try {
                pr.setResultCode(ok ? 1 : 0);
                pr.setResultData(!ok ? "fail" : (target == BypassController.BYPASS ? "on" : "off"));
            } catch (Throwable ignored) {
            }

            // 保证守护服务活着，否则拔线/熄屏就没人恢复节点了
            try {
                if (!GameWatchService.alive) GameWatchService.start(app);
            } catch (Throwable ignored) {
            }

            if (!quiet) {
                final boolean okf = ok;
                final int targetf = target;
                main.post(() -> {
                    try {
                        String msg = !okf ? "切换失败：确认已授予 root"
                                : (targetf == BypassController.BYPASS ? "旁路供电：已开启" : "旁路供电：已关闭");
                        Toast.makeText(app, msg, Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignored) {
                    }
                });
            }
            try {
                if (pr != null) pr.finish();
            } catch (Throwable ignored) {
            }
        }, "toggle-recv");
        t.start();
    }
}
