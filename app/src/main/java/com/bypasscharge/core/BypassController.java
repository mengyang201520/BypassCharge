package com.bypasscharge.core;

import android.content.Context;
import android.provider.Settings;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/**
 * 旁路充电执行器。
 *
 * Find X6 Pro（PGEM10）的旁路开关落在 Oplus 充电驱动的 sysfs 节点上：
 *   /sys/devices/virtual/oplus_chg/battery/mmi_charging_enable
 * 写入 0 = 旁路（电池被隔离，适配器直接给系统供电），写入 1 = 恢复正常充电。
 *
 * 写节点需要 root，因此统一通过 su 执行；读节点优先直接读（失败再走 su）。
 *
 * 1.5.0 起，每次写节点成功后会把真实状态同步到 Settings.System
 * `bypass_charge_state`（1=旁路，0=正常），游戏助手注入模块读取这个值来渲染磁贴，
 * 保证「App / 控制中心 / 悬浮条 / 游戏助手原生开关」四处状态一致。
 */
public final class BypassController {

    private static final String TAG = "BypassController";

    public static final int STATE_UNKNOWN = -1;
    public static final int BYPASS = 0;
    public static final int NORMAL = 1;

    /** 与游戏助手官方约定的设置项：1=旁路中，0=正常充电 */
    public static final String KEY_SETTINGS_STATE = "bypass_charge_state";

    /** 按优先级尝试的候选节点。 */
    public static final String[] CANDIDATE_NODES = new String[]{
            "/sys/devices/virtual/oplus_chg/battery/mmi_charging_enable",
            "/sys/class/oplus_chg/battery/mmi_charging_enable",
            "/sys/devices/virtual/oplus_chg/battery/charging_enable"
    };

    private static volatile String sNode;
    private static volatile boolean sProbed;
    private static volatile long sLastSyncAt;
    private static volatile int sLastSyncValue = -2;

    private BypassController() {
    }

    /** 探测可用节点；找不到返回 null。 */
    public static synchronized String node() {
        if (sProbed) return sNode;
        sProbed = true;
        for (String p : CANDIDATE_NODES) {
            if (exists(p)) {
                sNode = p;
                break;
            }
        }
        Log.i(TAG, "node=" + sNode);
        return sNode;
    }

    public static synchronized void resetProbe() {
        sProbed = false;
        sNode = null;
    }

    private static boolean exists(String p) {
        if (new File(p).exists()) return true;
        String r = exec("test -e " + p + " && echo YES; exit 0");
        return r != null && r.contains("YES");
    }

    /** 读当前状态；返回 STATE_UNKNOWN / BYPASS / NORMAL。 */
    public static int state() {
        String n = node();
        if (n == null) return STATE_UNKNOWN;
        String v = read(n);
        if (v == null) return STATE_UNKNOWN;
        v = v.trim();
        if (v.startsWith("0")) return BYPASS;
        if (v.startsWith("1")) return NORMAL;
        return STATE_UNKNOWN;
    }

    /** 写状态，写后回读校验；成功后同步 Settings；成功返回 true。 */
    public static boolean setState(int value) {
        String n = node();
        if (n == null) return false;
        // 写入 + 回读放在同一条 root 命令里，带哨兵标记，避免 settings 等其它输出干扰解析
        String cmd = "echo " + value + " > " + n + " 2>/dev/null; "
                + "v=$(cat " + n + " 2>/dev/null); echo \"@@$v\"; exit 0";
        String out = exec(cmd);
        if (out == null) return false;
        int got = parseReadback(out);
        boolean ok = got == value;
        if (ok) {
            syncSettings(value == BYPASS);
            Log.i(TAG, "setState(" + value + ") OK, readback=" + got);
        } else {
            Log.w(TAG, "setState(" + value + ") verify failed, readback=" + got + " raw=" + out);
        }
        return ok;
    }

    private static int parseReadback(String out) {
        for (String line : out.split("\n")) {
            int i = line.indexOf("@@");
            if (i < 0) continue;
            String v = line.substring(i + 2).trim();
            if (v.startsWith("0")) return BYPASS;
            if (v.startsWith("1")) return NORMAL;
        }
        return STATE_UNKNOWN;
    }

    /**
     * 把真实状态写到 Settings.System，供游戏助手进程读取。
     * 该设置项官方在 ColorOS 全场景旁路里同样使用（1=开，0=关）。
     */
    public static void syncSettings(boolean bypassOn) {
        int val = bypassOn ? 1 : 0;
        sLastSyncAt = System.currentTimeMillis();
        sLastSyncValue = val;
        String out = exec("settings put system " + KEY_SETTINGS_STATE + " " + val + " 2>&1; exit 0");
        if (out == null || out.toLowerCase().contains("error") || out.toLowerCase().contains("denied")) {
            Log.w(TAG, "syncSettings(" + val + ") may failed: " + out);
        }
    }

    /**
     * 若 Settings 里的值与节点真实状态不一致则纠正（守护服务每次 tick 调用，开销极小）。
     * 这样重启后节点归 1、或其它进程写节点时，磁贴状态也能自动追平。
     */
    public static void ensureSettingsSynced(Context ctx, int nodeState) {
        if (ctx == null || nodeState == STATE_UNKNOWN) return;
        int want = nodeState == BYPASS ? 1 : 0;
        long now = System.currentTimeMillis();
        if (sLastSyncValue == want && now - sLastSyncAt < 2000) return;
        int cur;
        try {
            cur = Settings.System.getInt(ctx.getContentResolver(), KEY_SETTINGS_STATE, -1);
        } catch (Throwable t) {
            cur = -1;
        }
        if (cur != want) {
            Log.i(TAG, "ensureSettingsSynced: settings=" + cur + " -> " + want);
            syncSettings(nodeState == BYPASS);
        } else {
            sLastSyncValue = want;
            sLastSyncAt = now;
        }
    }

    private static String read(String path) {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            return br.readLine();
        } catch (Throwable ignored) {
            // 应用进程被 SELinux 挡住时退回 root 读
            return exec("cat " + path + " 2>/dev/null; exit 0");
        }
    }

    /** 以 root 执行一条 shell 命令，返回 stdout；失败/超时返回 null。 */
    public static String exec(String cmd) {
        String out = run(new String[]{"su", "-c", cmd});
        if (out == null) {
            out = run(new String[]{"su", "0", "sh", "-c", cmd});
        }
        return out;
    }

    private static String run(String[] argv) {
        Process p = null;
        try {
            p = new ProcessBuilder(argv).redirectErrorStream(true).start();
            final Process proc = p;
            final StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        sb.append(line).append('\n');
                    }
                } catch (Throwable ignored) {
                }
            }, "su-reader");
            reader.setDaemon(true);
            reader.start();
            if (!p.waitFor(6, TimeUnit.SECONDS)) {
                p.destroy();
                Log.w(TAG, "exec timeout: " + String.join(" ", argv));
                return null;
            }
            reader.join(1000);
            if (p.exitValue() != 0) {
                String out = sb.toString().trim();
                Log.w(TAG, "exec failed exit=" + p.exitValue() + " cmd=" + String.join(" ", argv) + " out=" + out);
                return null;
            }
            return sb.toString().trim();
        } catch (Throwable t) {
            Log.w(TAG, "exec exception: " + t + " cmd=" + String.join(" ", argv));
            return null;
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
