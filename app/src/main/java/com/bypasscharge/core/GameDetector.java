package com.bypasscharge.core;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Process;
import android.os.SystemClock;

import java.util.List;

/** 判断前台应用与"是否游戏"。 */
public final class GameDetector {

    private GameDetector() {
    }

    /** 最近处于前台（RESUMED）的包名。优先用使用情况访问；拿不到时退回 root dumpsys。 */
    public static String foregroundPackage(Context ctx) {
        long now = System.currentTimeMillis();
        if (sCached != null && now - sCachedAt < 1500) return sCached;
        String pkg = query(ctx, now);
        if (pkg != null) {
            sCached = pkg;
            sCachedAt = now;
            sCachedSrc = "使用情况";
            return pkg;
        }
        pkg = rootTopPackage();
        if (pkg != null) {
            sCached = pkg;
            sCachedAt = now;
            sCachedSrc = "root dumpsys";
            return pkg;
        }
        sCachedSrc = "取不到";
        return null;
    }

    /** 上一次前台包名的来源，用于诊断：使用情况 / root dumpsys / 取不到。 */
    public static String source() {
        return sCachedSrc;
    }

    /** root 兜底：ColorOS 有时不向第三方应用下发使用情况事件，此时用 dumpsys 读栈顶。 */
    private static String rootTopPackage() {
        long t = System.currentTimeMillis();
        if (t - sRootAt < 3000) return sRootPkg;
        sRootAt = t;
        String out = BypassController.exec(
                "dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' | head -2");
        String pkg = null;
        if (out != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)/[A-Za-z0-9_.$]+")
                    .matcher(out);
            if (m.find()) pkg = m.group(1);
        }
        sRootPkg = pkg;
        return pkg;
    }

    private static volatile String sCached;
    private static volatile String sCachedSrc = "";
    private static volatile long sCachedAt;
    private static volatile String sRootPkg;
    private static volatile long sRootAt;

    /** 游戏助手通过 Provider 告知的“当前游戏”（兼容未带游戏标记、靠游戏助手手动标记的 App） */
    private static volatile String sSessionPkg;
    private static volatile long sSessionAt;

    public static void setGameSession(String pkg) {
        if (pkg == null || pkg.isEmpty() || "-".equals(pkg) || "stop".equals(pkg)) {
            sSessionPkg = null;
        } else {
            sSessionPkg = pkg;
            sSessionAt = System.currentTimeMillis();
        }
    }

    public static String gameSessionPackage() {
        return sSessionPkg;
    }

    private static volatile String sProcPkg;
    private static volatile boolean sProcAlive;
    private static volatile long sProcAt;

    /**
     * 游戏进程是否仍存活（root pidof，1.5s 缓存）。
     * 用于“切到别的应用但游戏还在后台运行”时保持旁路；“游戏被杀死/退出”后恢复。
     */
    public static boolean isProcessAlive(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        long now = SystemClock.uptimeMillis();
        if (pkg.equals(sProcPkg) && now - sProcAt < 1500L) return sProcAlive;
        String out = BypassController.exec("pidof " + pkg + " 2>/dev/null; exit 0");
        // exec 失败（root 暂不可用）时按“存活”处理，避免误判游戏结束把旁路关掉
        boolean alive = out == null || !out.trim().isEmpty();
        sProcPkg = pkg;
        sProcAlive = alive;
        sProcAt = now;
        return alive;
    }


    private static String query(Context ctx, long now) {
        try {
            UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return null;

            // 旧实现只查最近 20 秒：只要在同一界面停留超过 20 秒，窗口内就没有
            // ACTIVITY_RESUMED 事件，会被误判成"缺少权限"。这里改为先短窗口、再长窗口。
            long[] windows = {90_000L, 24 * 60 * 60 * 1000L};
            for (long w : windows) {
                UsageEvents events = usm.queryEvents(now - w, now);
                if (events == null) continue;
                String last = null;
                UsageEvents.Event ev = new UsageEvents.Event();
                while (events.hasNextEvent()) {
                    events.getNextEvent(ev);
                    if (ev.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED) {
                        last = ev.getPackageName();
                    }
                }
                if (last != null) return last;
            }

            // 兜底：按"最近使用时间"取最靠前的一个（部分系统不落 RESUMED 事件）
            List<UsageStats> stats = usm.queryUsageStats(
                    UsageStatsManager.INTERVAL_DAILY, now - 24 * 60 * 60 * 1000L, now);
            if (stats != null) {
                UsageStats best = null;
                for (UsageStats s : stats) {
                    if (best == null || s.getLastTimeUsed() > best.getLastTimeUsed()) best = s;
                }
                if (best != null) return best.getPackageName();
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean hasUsageAccess(Context ctx) {
        try {
            AppOpsManager ops = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) return false;
            int mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(), ctx.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isGame(Context ctx, String pkg) {
        if (pkg == null) return false;
        // 0) 游戏助手正在运行的游戏（gameStart 回调告知，12 小时内有效）
        String sp = sSessionPkg;
        if (sp != null && sp.equals(pkg)
                && System.currentTimeMillis() - sSessionAt < 12 * 60 * 60 * 1000L) {
            return true;
        }
        // 1) 用户手动加入的名单
        String manual = Prefs.games(ctx);
        if (manual != null && !manual.isEmpty()) {
            for (String s : manual.split(",")) {
                if (s.trim().equals(pkg)) return true;
            }
        }
        // 2) 系统标记 FLAG_IS_GAME，或应用分类为"游戏"
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            if ((ai.flags & ApplicationInfo.FLAG_IS_GAME) != 0) return true;
            if (ai.category == ApplicationInfo.CATEGORY_GAME) return true;
        } catch (Throwable ignored) {
        }
        return false;
    }
}
