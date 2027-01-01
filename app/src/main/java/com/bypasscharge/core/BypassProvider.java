package com.bypasscharge.core;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;

import com.bypasscharge.service.GameWatchService;

/**
 * 给游戏助手注入模块 / 其它组件调用的 IPC 入口：
 *   content://com.bypasscharge.state  method="set" arg="on|off|toggle"
 *   content://com.bypasscharge.state  method="state"
 *
 * 相比广播，ContentProvider.call 会由系统唤醒被 ColorOS 冻结的后台进程，开关生效更可靠。
 */
public class BypassProvider extends ContentProvider {

    public static final String AUTHORITY = "com.bypasscharge.state";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY);
    private static final String TAG = "BypassProvider";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }

    /** 只信任本应用、游戏助手（注入模块）与 adb shell（调试）；其它第三方应用一律拒绝 */
    private boolean isTrustedCaller() {
        try {
            int uid = Binder.getCallingUid();
            if (uid == Process.myUid()) return true;
            Context ctx = getContext();
            if (ctx == null) return false;
            String[] pkgs = ctx.getPackageManager().getPackagesForUid(uid);
            if (pkgs == null) return false;
            for (String p : pkgs) {
                if ("com.oplus.games".equals(p) || "com.android.shell".equals(p)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle out = new Bundle();
        Context ctx = getContext();
        if (("set".equals(method) || "game_session".equals(method)) && !isTrustedCaller()) {
            Log.w(TAG, "reject untrusted caller uid=" + Binder.getCallingUid() + " method=" + method);
            out.putBoolean("ok", false);
            return out;
        }
        try {
            if ("state".equals(method)) {
                int s = BypassController.state();
                out.putInt("state", s);
                out.putBoolean("bypass", s == BypassController.BYPASS);
                return out;
            }
            if ("game_session".equals(method)) {
                GameDetector.setGameSession(arg);
                out.putBoolean("ok", true);
                Log.i(TAG, "game_session -> " + GameDetector.gameSessionPackage());
                try {
                    if (ctx != null && GameDetector.gameSessionPackage() != null && !GameWatchService.alive) {
                        GameWatchService.start(ctx);
                    }
                } catch (Throwable ignored) {
                }
                return out;
            }
            if ("set".equals(method)) {
                int cur = BypassController.state();
                int target;
                if ("on".equals(arg)) target = BypassController.BYPASS;
                else if ("off".equals(arg)) target = BypassController.NORMAL;
                else target = (cur == BypassController.BYPASS) ? BypassController.NORMAL : BypassController.BYPASS;

                boolean ok;
                if (cur == target) {
                    ok = true;
                    if (ctx != null) BypassController.ensureSettingsSynced(ctx, cur);
                } else {
                    ok = BypassController.setState(target);
                }
                out.putBoolean("ok", ok);
                out.putInt("state", ok ? target : cur);
                Log.i(TAG, "call set arg=" + arg + " cur=" + cur + " target=" + target + " ok=" + ok);
                try {
                    if (ctx != null && !GameWatchService.alive) GameWatchService.start(ctx);
                } catch (Throwable ignored) {
                }
                return out;
            }
        } catch (Throwable t) {
            Log.e(TAG, "call " + method + " failed", t);
            out.putBoolean("ok", false);
        }
        return out;
    }
}
