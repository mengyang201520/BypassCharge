package com.bypasscharge.xposed;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * Vector / libxposed 注入入口（作用域：com.oplus.games 游戏助手，11.3.3）。
 *
 * 设计目标（1.5.0）：
 *   1. 让游戏助手原生的「旁路供电」磁贴、开关页恢复可用（机型能力位屏蔽的入口放开）；
 *   2. 磁贴/开关页显示的状态与真实硬件状态一致：旁路生效（节点=0）→ 磁贴白色，关闭 → 灰色；
 *   3. 开关动作最终由主 App（com.bypasscharge）用 root 写 oplus_chg 节点。
 *
 * 关键坑（1.4.0 的真机日志定位）：
 *   - jadx 里看到的 `defpackage.df1`、`defpackage.sw4` 是反编译器的“默认包”重命名，
 *     dex 里真实类名是默认包的 `df1`、`sw4`，用 `defpackage.df1` 永远 ClassNotFound，
 *     所以 1.4.0 的 df1.a/df1.c hook 从未生效、resolveGameCtx 恒为 null；
 *   - 真实旁路状态通过 Settings.System `bypass_charge_state`（1=旁路，0=正常）由主 App 同步，
 *     磁贴/开关读取它而不是 MMKV 偏好，从根上保证「所见即所得」。
 */
public class BypassModule extends XposedModule {

    private static final String TAG = "BypassCharge";
    private static final String GAMES = "com.oplus.games";
    private static final String APP_PKG = "com.bypasscharge";
    private static final String TOGGLE_ACTION = "com.bypasscharge.action.TOGGLE";
    /** 主 App 每次写节点成功后同步到 Settings.System 的真实状态：1=旁路中，0=正常充电 */
    public static final String KEY_STATE = "bypass_charge_state";

    private static final long PENDING_TTL_MS = 4000L;

    private ClassLoader gameCl;
    private final Handler ui = new Handler(Looper.getMainLooper());

    /** 乐观状态：-1 未知（读 Settings），0 正常，1 旁路。等主 App 的有序广播结果回来校准。 */
    private volatile int pending = -1;
    private volatile long pendingAt;
    private volatile Context cachedCtx;
    private volatile boolean df1cHooked;
    private final AtomicBoolean installed = new AtomicBoolean(false);

    /** f 单例与其 z()/l()，用于主 App 外部改了状态后主动刷新官方磁贴 */
    private volatile Object fInstance;
    private volatile Class<?> fClass;
    private volatile int lastSeenState = -1;
    /** gameStop 期间（切后台/离开游戏时游戏助手会发 gameStop）抑制自动关旁路，由主 App 按进程存活决定 */
    private volatile boolean inGameStop;
    private volatile long suppressOffUntil;

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        Log.i(TAG, "module loaded in " + param.getProcessName());
    }

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        if (!GAMES.equals(param.getPackageName())) return;
        if (!installed.compareAndSet(false, true)) return;
        gameCl = param.getClassLoader();
        Log.i(TAG, "package ready: " + param.getPackageName() + " cl=" + gameCl);
        hookTileSupport();
        startStateWatcher();
        Log.i(TAG, "all hooks installed");
    }

    // ------------------------------------------------------------------ hooks

    private void hookTileSupport() {
        // 1) business.gamedock.tiles.i.isApplicable() -> true（面板按 isApplicable 过滤工具）
        try {
            Class<?> tile = Class.forName("business.gamedock.tiles.i", false, gameCl);
            Method m = tile.getDeclaredMethod("isApplicable");
            hook(m).intercept(chain -> {
                captureCtx(chain.getThisObject());
                return Boolean.TRUE;
            });
            Log.i(TAG, "hook isApplicable OK");
        } catch (Throwable t) {
            Log.e(TAG, "hook isApplicable failed", t);
        }

        // 2) BypassChargeItemState.e()（磁贴可见性）-> true
        try {
            Class<?> item = Class.forName("business.module.bypasscharge.BypassChargeItemState", false, gameCl);
            Method m = item.getDeclaredMethod("e");
            hook(m).intercept(chain -> {
                captureCtx(chain.getThisObject());
                return Boolean.TRUE;
            });
            Log.i(TAG, "hook BypassChargeItemState.e OK");
        } catch (Throwable t) {
            Log.e(TAG, "hook BypassChargeItemState.e failed", t);
        }

        // 3) f 系列
        Class<?> f = null;
        try {
            f = Class.forName("business.module.bypasscharge.f", false, gameCl);
        } catch (Throwable t) {
            Log.e(TAG, "load bypasscharge.f failed", t);
        }
        if (f != null) {
            // 3.1 总开关
            try {
                Method fe = f.getDeclaredMethod("isFeatureEnabled", String.class);
                hook(fe).intercept(chain -> {
                    captureCtx(chain.getThisObject());
                    return Boolean.TRUE;
                });
                Log.i(TAG, "hook isFeatureEnabled OK");
            } catch (Throwable t) {
                Log.e(TAG, "hook isFeatureEnabled failed", t);
            }

            // 3.2 磁贴状态 = getSwitch() && v()：把 v() 固定为 true，把 getSwitch() 接到真实状态
            try {
                Method v = f.getDeclaredMethod("v");
                hook(v).intercept(chain -> {
                    captureCtx(chain.getThisObject());
                    return Boolean.TRUE;
                });
                Log.i(TAG, "hook v() -> true OK");
            } catch (Throwable t) {
                Log.e(TAG, "hook v() failed", t);
            }

            try {
                fClass = f;
                Method gs = f.getDeclaredMethod("getSwitch");
                hook(gs).intercept(chain -> {
                    Object self = chain.getThisObject();
                    if (self != null) fInstance = self;
                    Context ctx = captureCtx(self);
                    if (ctx == null) ctx = resolveCtx();
                    if (ctx != null) {
                        return readActualOn(ctx);
                    }
                    return chain.proceed();
                });
                Log.i(TAG, "hook getSwitch() -> real state OK");
            } catch (Throwable t) {
                Log.e(TAG, "hook getSwitch failed", t);
            }

            // 3.3 打开开关：先放行官方流程（刷新 UI/事件），再让主 App 写节点
            try {
                Method z = f.getDeclaredMethod("z");
                hook(z).intercept(chain -> {
                    Object self = chain.getThisObject();
                    if (self != null) fInstance = self;
                    Context ctx = captureCtx(self);
                    markPending(true);
                    lastSeenState = 1;
                    Object r;
                    try {
                        r = chain.proceed();
                    } finally {
                        sendToggle(ctx != null ? ctx : resolveCtx(), true);
                    }
                    return r;
                });
                Log.i(TAG, "hook z() OK");
            } catch (Throwable t) {
                Log.e(TAG, "hook z() failed", t);
            }

            // 3.4 关闭开关：放行后兜底再发一次 off（官方 m() 也会走 df1.c(false)）
            try {
                Method l = f.getDeclaredMethod("l");
                hook(l).intercept(chain -> {
                    Object self = chain.getThisObject();
                    if (self != null) fInstance = self;
                    Context ctx = captureCtx(self);
                    boolean suppressed = suppressOff();
                    if (!suppressed) {
                        markPending(false);
                        lastSeenState = 0;
                    }
                    Object r;
                    try {
                        r = chain.proceed();
                    } finally {
                        if (!df1cHooked && !suppressed) sendToggle(ctx != null ? ctx : resolveCtx(), false);
                    }
                    return r;
                });
                Log.i(TAG, "hook l() OK");
            } catch (Throwable t) {
                Log.e(TAG, "hook l() failed", t);
            }

            // 3.5 静默关闭（gameStop / onPowerDisconnect）：df1.c 没接上时兜底
            try {
                Method mth = f.getDeclaredMethod("m", boolean.class);
                hook(mth).intercept(chain -> {
                    Context ctx = captureCtx(chain.getThisObject());
                    boolean arg = Boolean.TRUE.equals(chain.getArgs().get(0));
                    boolean suppressed = arg && suppressOff();
                    Object r;
                    try {
                        r = chain.proceed();
                    } finally {
                        if (arg && !df1cHooked && !suppressed) {
                            markPending(false);
                            sendToggle(ctx != null ? ctx : resolveCtx(), false);
                        }
                    }
                    return r;
                });
                Log.i(TAG, "hook m(Z) OK");
            } catch (Throwable t) {
                Log.e(TAG, "hook m(Z) failed", t);
            }

            // 3.55 游戏开始/结束：把“游戏助手标记的游戏”告知主 App，
            //      让自动旁路/悬浮条对没有 FLAG_IS_GAME 的应用（如抖音极速版）同样生效
            try {
                Method gameStart = f.getDeclaredMethod("gameStart", String.class, boolean.class);
                hook(gameStart).intercept(chain -> {
                    String pkg = "";
                    Object a0 = chain.getArgs().get(0);
                    if (a0 instanceof String) pkg = (String) a0;
                    Log.i(TAG, "gameStart pkg=" + pkg);
                    suppressOffUntil = 0L;
                    notifyGameSession(pkg);
                    return chain.proceed();
                });
                Method gameStop = f.getDeclaredMethod("gameStop", String.class, boolean.class);
                hook(gameStop).intercept(chain -> {
                    Log.i(TAG, "gameStop (suppress auto-off; keep bypass while game process alive)");
                    inGameStop = true;
                    suppressOffUntil = SystemClock.elapsedRealtime() + 2000L;
                    try {
                        return chain.proceed();
                    } finally {
                        inGameStop = false;
                    }
                });
                Log.i(TAG, "hook gameStart/gameStop OK");
            } catch (Throwable t) {
                Log.w(TAG, "hook gameStart/gameStop failed: " + t);
            }

            // 3.6 是否已插有线充电器：ColorOS 17 sticky 广播 plugged 恒 0，
            //     改用 BatteryManager 兜底，未插电时让官方页面正确禁用
            try {
                Method w = f.getDeclaredMethod("w");
                hook(w).intercept(chain -> isWiredCharging(resolveCtx()));
                Log.i(TAG, "hook w() -> wired OK");
            } catch (Throwable t) {
                Log.e(TAG, "hook w() failed", t);
            }
        }

        // 4) 官方小页面开关启用态：强制 true（双保险）
        try {
            Class<?> frag = Class.forName("business.module.bypasscharge.BypassChargeFragment", false, gameCl);
            Method sl = frag.getDeclaredMethod("setLayoutEnabled", boolean.class);
            hook(sl).intercept(chain -> {
                captureCtx(chain.getThisObject());
                return chain.proceed(new Object[]{Boolean.TRUE});
            });
            Log.i(TAG, "hook setLayoutEnabled OK");
        } catch (Throwable t) {
            Log.e(TAG, "hook setLayoutEnabled failed", t);
        }

        // 5) df1（默认包，不是 defpackage.df1！）
        //    a() 设备能力：返回 3（支持且已生效），让官方 UI 认为旁路能力可用；
        //    c(z) 真正下发：拦下来把 on/off 转给主 App 写节点。
        try {
            Class<?> df1 = Class.forName("df1", false, gameCl);
            Method a = df1.getDeclaredMethod("a");
            hook(a).intercept(chain -> 3);
            Log.i(TAG, "hook df1.a OK");

            Method c = df1.getDeclaredMethod("c", boolean.class);
            hook(c).intercept(chain -> {
                boolean on = Boolean.TRUE.equals(chain.getArgs().get(0));
                if (!on && suppressOff()) {
                    Log.i(TAG, "df1.c(false) suppressed during gameStop, keep state");
                    return 1;
                }
                Context ctx = resolveCtx();
                Log.i(TAG, "df1.c(" + on + ") intercepted, ctx=" + (ctx != null));
                markPending(on);
                lastSeenState = on ? 1 : 0;
                sendToggle(ctx, on);
                return 1;
            });
            df1cHooked = true;
            Log.i(TAG, "hook df1.c OK");
        } catch (Throwable t) {
            df1cHooked = false;
            Log.e(TAG, "hook df1 failed", t);
        }
    }

    // ------------------------------------------------------------------ context

    private Context resolveCtx() {
        Context c = cachedCtx;
        if (c != null) return c;
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method cur = at.getDeclaredMethod("currentApplication");
            cur.setAccessible(true);
            Object app = cur.invoke(null);
            if (app instanceof Context) {
                cachedCtx = (Context) app;
                return cachedCtx;
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method curThread = at.getDeclaredMethod("currentActivityThread");
            curThread.setAccessible(true);
            Object thread = curThread.invoke(null);
            if (thread != null) {
                Method getApp = at.getDeclaredMethod("getApplication");
                getApp.setAccessible(true);
                Object app = getApp.invoke(thread);
                if (app instanceof Context) {
                    cachedCtx = (Context) app;
                    return cachedCtx;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> sw4 = Class.forName("sw4", false, gameCl);
            Method a = sw4.getDeclaredMethod("a");
            Object app = a.invoke(null);
            if (app instanceof Context) {
                cachedCtx = (Context) app;
                return cachedCtx;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 从任意框架/业务对象身上尽量捞一个 Context（getContext() 或名为 f 的字段）。 */
    private Context captureCtx(Object obj) {
        Context c = cachedCtx;
        if (c != null) return c;
        if (obj instanceof Context) {
            cachedCtx = (Context) obj;
            return cachedCtx;
        }
        if (obj == null) return null;
        try {
            Method m = findMethod(obj.getClass(), "getContext");
            if (m != null) {
                m.setAccessible(true);
                Object v = m.invoke(obj);
                if (v instanceof Context) {
                    cachedCtx = (Context) v;
                    return cachedCtx;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            for (Class<?> cls = obj.getClass(); cls != null && cls != Object.class; cls = cls.getSuperclass()) {
                for (Field fld : cls.getDeclaredFields()) {
                    if (fld.getType() == Context.class
                            || Context.class.isAssignableFrom(fld.getType())) {
                        fld.setAccessible(true);
                        Object v = fld.get(obj);
                        if (v instanceof Context) {
                            cachedCtx = (Context) v;
                            return cachedCtx;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return resolveCtx();
    }

    private static Method findMethod(Class<?> cls, String name) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Method m = c.getDeclaredMethod(name);
                return m;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ state

    /** 处于 gameStop 引发的关闭窗口内？是则抑制这一次自动关旁路。 */
    private boolean suppressOff() {
        return inGameStop || SystemClock.elapsedRealtime() < suppressOffUntil;
    }

    private void markPending(boolean on) {
        pending = on ? 1 : 0;
        pendingAt = SystemClock.elapsedRealtime();
    }

    /** 真实旁路状态：优先乐观值（刚点击、等回执），过期后读 Settings.System。 */
    private boolean readActualOn(Context ctx) {
        int p = pending;
        long at = pendingAt;
        if (p >= 0 && SystemClock.elapsedRealtime() - at < PENDING_TTL_MS) {
            return p == 1;
        }
        if (ctx != null) {
            try {
                int v = Settings.System.getInt(ctx.getContentResolver(), KEY_STATE, 0);
                return v == 1;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private boolean isWiredCharging(Context ctx) {
        if (ctx == null) return true;
        try {
            BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
            if (bm != null) {
                if (bm.isCharging()) return true;
                int st = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS);
                if (st == BatteryManager.BATTERY_STATUS_CHARGING
                        || st == BatteryManager.BATTERY_STATUS_FULL) return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            Intent i = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (i != null) {
                int plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                return plugged != 0;
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    // ------------------------------------------------------------------ toggle

    /**
     * 监听 Settings 里的真实旁路状态：
     * 当主 App 通过自动旁路 / 主按钮 / 悬浮条 / 控制中心改变了状态时，
     * 游戏助手不会收到官方刷新事件，磁贴会停留在旧颜色。
     * 这里在游戏助手进程内轮询，发现外部变化就调用官方 z()/l() 触发一次刷新事件。
     */
    private void startStateWatcher() {
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(1200);
                    Context ctx = resolveCtx();
                    if (ctx == null) continue;
                    int st = Settings.System.getInt(ctx.getContentResolver(), KEY_STATE, 0);
                    int want = st == 1 ? 1 : 0;
                    int p = pending;
                    if (p >= 0 && SystemClock.elapsedRealtime() - pendingAt < PENDING_TTL_MS) {
                        want = p;
                    }
                    if (lastSeenState == -1) {
                        lastSeenState = want;
                        continue;
                    }
                    if (want != lastSeenState) {
                        lastSeenState = want;
                        Log.i(TAG, "external state -> " + (want == 1) + ", refresh tile");
                        refreshOfficial(want == 1);
                    }
                } catch (Throwable ignored) {
                }
            }
        }, "bypass-state-watch");
        t.setDaemon(true);
        t.start();
    }

    private void refreshOfficial(final boolean on) {
        final Object fObj = fInstance;
        final Class<?> fc = fClass;
        if (fObj == null || fc == null) return;
        ui.post(() -> {
            try {
                Method m = fc.getDeclaredMethod(on ? "z" : "l");
                m.setAccessible(true);
                m.invoke(fObj);
                Log.i(TAG, "refreshOfficial(" + on + ") invoked");
            } catch (Throwable t) {
                Log.w(TAG, "refreshOfficial failed: " + t);
            }
        });
    }

    /** 异步告知主 App：当前游戏助手里启动/退出的游戏包名。 */
    private void notifyGameSession(String pkg) {
        final Context ctx = resolveCtx();
        if (ctx == null) return;
        final String arg = pkg == null ? "-" : pkg;
        new Thread(() -> {
            try {
                android.os.Bundle res = ctx.getContentResolver().call(
                        Uri.parse(PROVIDER_URI), "game_session", arg, null);
                Log.i(TAG, "game_session(" + arg + ") -> " + res);
            } catch (Throwable t) {
                Log.w(TAG, "game_session call failed: " + t);
            }
        }, "bypass-session").start();
    }

    /** 主 App 的 ContentProvider（能唤醒被 ColorOS 冻结的后台进程） */
    private static final String PROVIDER_URI = "content://com.bypasscharge.state";

    private void sendToggle(Context ctx0, boolean on) {
        final Context ctx = ctx0 != null ? ctx0 : resolveCtx();
        if (ctx == null) {
            Log.w(TAG, "sendToggle: no context, drop " + on);
            pending = -1;
            return;
        }
        final boolean want = on;
        new Thread(() -> {
            boolean handled = false;
            try {
                Bundle res = ctx.getContentResolver().call(
                        Uri.parse(PROVIDER_URI), "set", want ? "on" : "off", null);
                if (res != null && res.containsKey("ok")) {
                    handled = true;
                    boolean ok = res.getBoolean("ok", false);
                    int st = res.getInt("state", -1);
                    Log.i(TAG, "provider set(" + want + ") -> ok=" + ok + " state=" + st);
                    if (ok) {
                        pending = want ? 1 : 0;
                        pendingAt = SystemClock.elapsedRealtime();
                    } else {
                        pending = -1;
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "provider call failed (fallback to broadcast): " + t);
            }
            if (handled) return;
            try {
                Intent it = new Intent(TOGGLE_ACTION);
                it.setPackage(APP_PKG);
                it.putExtra("state", want ? "on" : "off");
                it.putExtra("quiet", true);
                it.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
                ctx.sendOrderedBroadcast(it, null, new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context c, Intent i) {
                        String res = getResultData();
                        Log.i(TAG, "broadcast toggle(" + want + ") result=" + res);
                        long now = SystemClock.elapsedRealtime();
                        if ("on".equals(res)) {
                            pending = 1;
                            pendingAt = now;
                        } else if ("off".equals(res)) {
                            pending = 0;
                            pendingAt = now;
                        } else {
                            pending = -1;
                        }
                    }
                }, ui, 0, null, null);
                Log.i(TAG, "sendToggle broadcast " + (want ? "on" : "off") + " ctx=" + ctx.getClass().getName());
            } catch (Throwable t) {
                Log.e(TAG, "sendToggle failed", t);
                pending = -1;
            }
        }, "bypass-toggle").start();
    }
}
