package com.bypasscharge.core;

import android.content.Context;
import android.os.SystemClock;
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
 * 1.6.6 起：
 *  - 探测失败不再永久缓存（每 4 秒重试），用户刚在 KernelSU/Magisk 授权 root 后无需重启 App 即可自动恢复；
 *  - 候选路径不存在时用 root 枚举 oplus_chg 目录下 *charging_enable* 兜底（兼容小版本内核差异）；
 *  - su 先走 PATH，再尝试常见绝对路径（/system/bin/su 等），兼容部分 root 管理器；
 *  - root 不可用时只发一次日志，避免轮询刷屏。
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

    /** PATH 里没有 su 时再尝试的常见绝对路径（必须先被 root 管理器授权，否则会直接失败） */
    private static final String[] SU_FALLBACK = {
            "/system/bin/su", "/system/xbin/su", "/debug_ramdisk/su", "/data/adb/ksu/bin/su"
    };

    private static final long PROBE_RETRY_MS = 4000L;

    private static volatile String sNode;
    private static volatile boolean sProbed;
    private static volatile long sProbeAt;
    private static volatile long sLastSyncAt;
    private static volatile int sLastSyncValue = -2;
    private static volatile boolean sNoRootLogged;

    private BypassController() {
    }

    /**
     * 探测可用节点；找不到或 root 尚不可用时返回 null（4 秒后会重新探测，不会永久缓存失败结果）。
     */
    public static synchronized String node() {
        if (sNode != null) return sNode;
        long now = SystemClock.elapsedRealtime();
        if (sProbed && now - sProbeAt < PROBE_RETRY_MS) return null;
        sProbed = true;
        sProbeAt = now;

        // 1) 应用进程可直接访问（部分内核允许）
        for (String p : CANDIDATE_NODES) {
            if (new File(p).exists()) {
                sNode = p;
                Log.i(TAG, "node=" + sNode + " (direct)");
                return sNode;
            }
        }

        // 2) 需要 root：先确认 su 真的可用，避免未授权时反复 spawn
        if (!hasRoot()) {
            if (!sNoRootLogged) {
                sNoRootLogged = true;
                Log.w(TAG, "node=null (未获得 root：请在 KernelSU/Magisk 中授权 com.bypasscharge；隐藏/越狱模式不会弹窗，需手动开启)");
            }
            return null;
        }

        for (String p : CANDIDATE_NODES) {
            if (rootExists(p)) {
                sNode = p;
                Log.i(TAG, "node=" + sNode);
                return sNode;
            }
        }

        // 3) 兜底：枚举 oplus_chg 目录下包含 charging_enable 的节点
        String found = discoverNode();
        if (found != null) {
            sNode = found;
            Log.i(TAG, "node=" + sNode + " (discovered)");
            return sNode;
        }
        Log.w(TAG, "node=null (已 root，但未找到 mmi_charging_enable/charging_enable，请确认机型支持)");
        return null;
    }

    public static synchronized void resetProbe() {
        sProbed = false;
        sNode = null;
        sProbeAt = 0;
    }

    public static boolean hasRoot() {
        String id = exec("id");
        return id != null && id.contains("uid=0");
    }

    private static boolean rootExists(String p) {
        String r = exec("test -e " + p + " && echo YES; exit 0");
        return r != null && r.contains("YES");
    }

    private static String discoverNode() {
        String out = exec("for d in /sys/devices/virtual/oplus_chg/battery /sys/class/oplus_chg/battery; "
                + "do for f in \"$d\"/*charging_enable*; do [ -e \"$f\" ] && echo \"$f\"; done; done; exit 0");
        if (out == null) return null;
        for (String line : out.split("\n")) {
            String s = line.trim();
            if (s.startsWith("/sys/") && s.contains("charging_enable")) return s;
        }
        return null;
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

    // ------------------------------------------------------------------ su 执行

    private static final class ExecResult {
        boolean started;
        int exit = -1;
        String out = "";

        boolean ok() {
            return started && exit == 0;
        }
    }

    /** 以 root 执行一条 shell 命令，返回 stdout；失败/超时/未授权返回 null。 */
    public static String exec(String cmd) {
        ExecResult e = runCmd(new String[]{"su", "-c", cmd});
        if (e.ok()) {
            sNoRootLogged = false;
            return e.out;
        }
        // KernelSU 另一种支持的语法
        ExecResult e2 = runCmd(new String[]{"su", "0", "sh", "-c", cmd});
        if (e2.ok()) {
            sNoRootLogged = false;
            return e2.out;
        }
        // PATH 里没有 su 时，尝试常见绝对路径（授权后 root 管理器才会放行）
        if (!e.started && !e2.started) {
            for (String su : SU_FALLBACK) {
                ExecResult x = runCmd(new String[]{su, "-c", cmd});
                if (x.ok()) {
                    sNoRootLogged = false;
                    return x.out;
                }
                ExecResult x2 = runCmd(new String[]{su, "0", "sh", "-c", cmd});
                if (x2.ok()) {
                    sNoRootLogged = false;
                    return x2.out;
                }
            }
        }
        if (!sNoRootLogged) {
            sNoRootLogged = true;
            Log.w(TAG, "exec failed (su 不可用或未授权): cmd=" + (cmd.length() > 80 ? cmd.substring(0, 80) + "…" : cmd));
        }
        return null;
    }

    private static ExecResult runCmd(String[] argv) {
        ExecResult r = new ExecResult();
        Process p = null;
        try {
            p = new ProcessBuilder(argv).redirectErrorStream(true).start();
            r.started = true;
            final Process proc = p;
            final StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line).append('\n');
                    }
                } catch (Throwable ignored) {
                }
            }, "su-reader");
            reader.setDaemon(true);
            reader.start();
            if (!p.waitFor(6, TimeUnit.SECONDS)) {
                p.destroy();
                r.exit = -2;
                r.out = sb.toString();
                Log.w(TAG, "exec timeout: " + String.join(" ", argv));
                return r;
            }
            reader.join(1000);
            r.exit = p.exitValue();
            r.out = sb.toString().trim();
            return r;
        } catch (Throwable t) {
            r.started = false;
            r.exit = -1;
            return r;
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
