package com.bypasscharge.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import com.bypasscharge.MainActivity;
import com.bypasscharge.R;
import com.bypasscharge.core.BatteryMonitor;
import com.bypasscharge.core.BypassController;
import com.bypasscharge.core.GameDetector;
import com.bypasscharge.core.Prefs;

/**
 * 常驻守护服务：
 *  1) 轮询前台应用（是否游戏）、充电器、电量、温度；
 *  2) 自动模式：游戏中 + 有线充电 + 电量达到阈值 → 写节点开旁路；条件失效 → 恢复；
 *  3) 在游戏内显示一个可拖动的悬浮开关（旁路中 / 充电中）。
 */
public class GameWatchService extends Service {

    private static final String TAG = "GameWatch";
    private static final String CHANNEL = "watch";
    private static final int NOTIF_ID = 1001;
    private static final long INTERVAL_MS = 2000L;
    private static final int TEMP_LIMIT_C = 47;

    // ---- 诊断信息：给 App 首页显示，方便定位"自动没触发"的原因 ----
    public static volatile boolean alive;
    public static volatile long lastTickAt;
    public static volatile String lastDecision = "尚未判断";
    private static volatile String sLastLogged;

    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler bg;

    private WindowManager wm;
    private TextView pill;
    private WindowManager.LayoutParams pillLp;
    private boolean pillAdded;
    private GradientDrawable bgBypass;
    private GradientDrawable bgNormal;
    private int touchSlop;

    private volatile boolean running;
    /** 自动模式开的旁路：条件失效/游戏进程结束自动恢复 */
    private volatile boolean enabledByAuto;
    /** 游戏期间（磁贴/主按钮/悬浮条）开启的旁路：只要游戏进程还活着就保持，游戏被杀掉才恢复 */
    private volatile boolean enabledByGame;
    private volatile long manualBlockUntil;
    private volatile int lastSeenState = BypassController.STATE_UNKNOWN;
    /** 最近一次在前台识别到的游戏包名（没有游戏助手会话时的兜底） */
    private static volatile String sLastGamePkg;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            try {
                tickOnce();
            } catch (Throwable t) {
                Log.w(TAG, "tick failed", t);
            }
            if (running) bg.postDelayed(this, INTERVAL_MS);
        }
    };

    public static void start(Context c) {
        try {
            c.startForegroundService(new Intent(c, GameWatchService.class));
        } catch (Throwable t) {
            Log.w(TAG, "start failed", t);
        }
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, GameWatchService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        alive = true;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        touchSlop = (int) (8 * getResources().getDisplayMetrics().density);
        bgBypass = new GradientDrawable();
        bgBypass.setColor(0xF00A84FF);
        bgBypass.setCornerRadius(dp(22));
        bgNormal = new GradientDrawable();
        bgNormal.setColor(0xF0333A42);
        bgNormal.setCornerRadius(dp(22));

        startForeground(NOTIF_ID, buildNotification());

        thread = new HandlerThread("bypass-watch");
        thread.start();
        bg = new Handler(thread.getLooper());
        bg.post(tick);
    }

    @Override
    public void onDestroy() {
        running = false;
        alive = false;
        if (bg != null) bg.removeCallbacksAndMessages(null);
        if (thread != null) thread.quitSafely();
        main.removeCallbacksAndMessages(null);
        removePill();
        // 兜底恢复：模块退出时不留旁路状态
        try {
            if (BypassController.state() == BypassController.BYPASS) {
                BypassController.setState(BypassController.NORMAL);
            }
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void tickOnce() {
        final BatteryMonitor.Info b = BatteryMonitor.read(this);
        final String fg = GameDetector.foregroundPackage(this);
        final boolean gameFg = GameDetector.isGame(this, fg);
        final boolean wired = b.wiredCharging();
        final boolean screenOn = b.screenOn;
        int state = BypassController.state();
        // 让 Settings.System 里的 bypass_charge_state 与节点真实状态保持一致（游戏助手磁贴读它）
        try {
            BypassController.ensureSettingsSynced(this, state);
        } catch (Throwable ignored) {
        }

        // 记住正在运行的游戏：优先用游戏助手 gameStart 告知的包名；没有时用最近一次前台游戏
        if (gameFg && fg != null) {
            sLastGamePkg = fg;
        }
        String sess = GameDetector.gameSessionPackage();
        String activePkg = (sess != null && !sess.isEmpty()) ? sess : sLastGamePkg;
        boolean gameAlive;
        if (gameFg) {
            gameAlive = true;
        } else if (activePkg != null) {
            // 切到别的应用时游戏仍在后台运行 → 视为仍处于游戏会话，保持旁路
            gameAlive = GameDetector.isProcessAlive(activePkg);
            if (!gameAlive) {
                // 游戏进程已被杀掉/退出 → 清掉会话，后续自动恢复
                if (sess != null) GameDetector.setGameSession(null);
                if (activePkg.equals(sLastGamePkg)) sLastGamePkg = null;
            }
        } else {
            gameAlive = false;
        }

        // 外部（游戏助手磁贴/悬浮条/App 主按钮）把旁路打开的那一刻：记录是否为“游戏期间开启”
        if (state == BypassController.BYPASS && lastSeenState != BypassController.BYPASS) {
            enabledByAuto = false;
            enabledByGame = gameAlive;
            Log.i(TAG, "bypass turned ON externally, gameAlive=" + gameAlive);
        }
        if (state != BypassController.BYPASS) {
            enabledByAuto = false;
            enabledByGame = false;
        }

        // 外部在游戏前台手动关了旁路（磁贴/悬浮条）→ 60s 内自动模式不要抢着再开
        final long nowUp = SystemClock.uptimeMillis();
        if (state == BypassController.NORMAL && lastSeenState == BypassController.BYPASS && gameFg) {
            manualBlockUntil = nowUp + 60_000L;
            Log.i(TAG, "bypass turned OFF externally, block auto for 60s");
        }

        String action = "不变";

        // 安全兜底：拔掉电源 / 熄屏 → 立即恢复正常充电（即使游戏在后台）
        if (state == BypassController.BYPASS && (!wired || !screenOn)) {
            if (BypassController.setState(BypassController.NORMAL)) {
                state = BypassController.NORMAL;
                enabledByAuto = false;
                enabledByGame = false;
                action = "安全恢复(断电/熄屏)";
            }
        }

        final boolean auto = Prefs.auto(this);
        final boolean levelOk = b.level >= Prefs.threshold(this);
        final boolean tempOk = b.tempC < TEMP_LIMIT_C;
        // 自动开启：要求游戏在前台
        final boolean wantOn = auto && gameFg && wired && screenOn && levelOk && tempOk;
        // 自动保持：只要游戏进程还活着（切到其它应用/游戏在后台也保持）
        final boolean autoHold = auto && gameAlive && wired && screenOn && levelOk && tempOk;

        if (state == BypassController.BYPASS) {
            if (enabledByAuto && !autoHold) {
                if (BypassController.setState(BypassController.NORMAL)) {
                    state = BypassController.NORMAL;
                    enabledByAuto = false;
                    enabledByGame = false;
                    action = "自动恢复";
                    Log.i(TAG, "auto -> NORMAL (gameAlive=" + gameAlive + ")");
                }
            } else if (enabledByGame && !gameAlive) {
                if (BypassController.setState(BypassController.NORMAL)) {
                    state = BypassController.NORMAL;
                    enabledByGame = false;
                    enabledByAuto = false;
                    action = "游戏结束恢复";
                    Log.i(TAG, "game ended -> NORMAL");
                }
            }
        } else if (state != BypassController.BYPASS) {
            if (nowUp > manualBlockUntil && wantOn) {
                if (BypassController.setState(BypassController.BYPASS)) {
                    state = BypassController.BYPASS;
                    enabledByAuto = true;
                    enabledByGame = false;
                    action = "自动开旁路";
                    Log.i(TAG, "auto -> BYPASS (level=" + b.level + ", temp=" + b.tempC + ")");
                }
            }
        }
        lastSeenState = state;

        lastTickAt = System.currentTimeMillis();
        String decision = "前台=" + (fg == null ? "取不到" : fg + "(" + GameDetector.source() + ")")
                + " · 游戏前台=" + (gameFg ? "是" : "否")
                + " · 游戏存活=" + (gameAlive ? "是" : "否")
                + " · 有线=" + (wired ? "是" : "否")
                + " · 亮屏=" + (screenOn ? "是" : "否")
                + " · 电量=" + b.level + "%/阈值" + Prefs.threshold(this) + "%"
                + " · 温度=" + b.tempC + "℃ · 自动=" + (auto ? "开" : "关")
                + (enabledByAuto ? " · 自动保持" : enabledByGame ? " · 游戏保持" : "")
                + " → " + action;
        lastDecision = decision;
        if (!decision.equals(sLastLogged)) {
            sLastLogged = decision;
            Log.i(TAG, decision);
        }

        final int finalState = state;
        final boolean show = Prefs.overlay(this) && gameFg && (wired || state == BypassController.BYPASS);
        final String pillText;
        if (finalState == BypassController.BYPASS) {
            pillText = "旁路供电中  " + b.level + "%  " + b.tempC + "℃";
        } else if (wired) {
            pillText = "充电中  " + b.level + "%  " + b.tempC + "℃  点此开旁路";
        } else {
            pillText = "旁路 " + b.level + "%  " + b.tempC + "℃";
        }
        main.post(() -> render(show, finalState, pillText));
    }

    private void render(boolean show, int state, String text) {
        if (!show) {
            removePill();
            return;
        }
        if (!Settings.canDrawOverlays(this)) return;
        if (!pillAdded) addPill();
        if (pill == null) return;
        pill.setText(text);
        pill.setBackground(state == BypassController.BYPASS ? bgBypass : bgNormal);
    }

    private void addPill() {
        try {
            pill = new TextView(this);
            pill.setTextColor(0xFFFFFFFF);
            pill.setTextSize(13f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setPadding(dp(14), dp(9), dp(14), dp(9));
            pill.setBackground(bgNormal);
            pill.setText("旁路充电");
            pill.setElevation(dp(6));

            pillLp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            pillLp.gravity = Gravity.TOP | Gravity.START;
            pillLp.x = Prefs.ovX(this);
            pillLp.y = Prefs.ovY(this);
            pill.setOnTouchListener(new DragListener());
            wm.addView(pill, pillLp);
            pillAdded = true;
        } catch (Throwable t) {
            Log.w(TAG, "addPill failed", t);
            pill = null;
            pillAdded = false;
        }
    }

    private void removePill() {
        if (pillAdded && pill != null) {
            try {
                wm.removeView(pill);
            } catch (Throwable ignored) {
            }
        }
        pillAdded = false;
        pill = null;
    }

    /** 拖动 / 点击悬浮条。 */
    private final class DragListener implements View.OnTouchListener {
        private float downRawX;
        private float downRawY;
        private int downX;
        private int downY;
        private boolean moved;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = e.getRawX();
                    downRawY = e.getRawY();
                    downX = pillLp.x;
                    downY = pillLp.y;
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int dx = (int) (e.getRawX() - downRawX);
                    int dy = (int) (e.getRawY() - downRawY);
                    if (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop) moved = true;
                    if (moved) {
                        pillLp.x = downX + dx;
                        pillLp.y = downY + dy;
                        try {
                            wm.updateViewLayout(v, pillLp);
                        } catch (Throwable ignored) {
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (moved) {
                        Prefs.setOvPos(GameWatchService.this, pillLp.x, pillLp.y);
                    } else {
                        onPillClick();
                    }
                    return true;
                default:
                    return false;
            }
        }
    }

    /** 用户手动切换。 */
    private void onPillClick() {
        bg.post(() -> {
            int s = BypassController.state();
            if (s == BypassController.STATE_UNKNOWN) {
                toast("未找到旁路节点，请先运行探测脚本");
                return;
            }
            int target = (s == BypassController.BYPASS) ? BypassController.NORMAL : BypassController.BYPASS;
            if (BypassController.setState(target)) {
                if (target == BypassController.BYPASS) {
                    enabledByAuto = false;
                } else {
                    enabledByAuto = false;
                    // 1 分钟内不让自动逻辑把它抢回去
                    manualBlockUntil = SystemClock.uptimeMillis() + 60_000L;
                }
            } else {
                toast("写入节点失败：请确认已授予 root");
            }
            tickOnce();
        });
    }

    private void toast(final String msg) {
        main.post(() -> android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show());
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "旁路守护", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder nb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return nb.setSmallIcon(R.drawable.ic_tile)
                .setContentTitle("旁路充电守护中")
                .setContentText("游戏中充电时显示旁路开关")
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
}
