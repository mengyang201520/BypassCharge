package com.bypasscharge;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.bypasscharge.core.ApkProvider;
import com.bypasscharge.core.BatteryMonitor;
import com.bypasscharge.core.BypassController;
import com.bypasscharge.core.GameDetector;
import com.bypasscharge.core.PowerMonitor;
import com.bypasscharge.core.Prefs;
import com.bypasscharge.core.UpdateManager;
import com.bypasscharge.service.GameWatchService;
import com.bypasscharge.ui.AnimatedSwitchView;
import com.bypasscharge.ui.AuroraBackgroundView;
import com.bypasscharge.ui.ChevronView;
import com.bypasscharge.ui.CollapseLayout;
import com.bypasscharge.ui.GlassCardView;
import com.bypasscharge.ui.PowerRingView;
import com.bypasscharge.ui.PrimaryButtonView;
import com.bypasscharge.ui.SegmentedControlView;
import com.bypasscharge.ui.StatusChipView;
import com.bypasscharge.ui.StatusPillView;
import com.bypasscharge.ui.Theme;
import com.bypasscharge.ui.Ui;

import java.io.File;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 「旁路供电」首页。
 *
 * <p>架构：单 Activity + 后台单线程定时轮询（1.5s）+ 主线程渲染快照。
 * 所有阻塞操作（BatteryMonitor / BypassController / PowerMonitor 的 su 调用）都在后台线程完成，
 * 结果打包成 {@link Snap} 抛回主线程；渲染时只更新真正变化的视图，避免闪烁与重建。
 */
public class MainActivity extends Activity {

    private static final int MP = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WC = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int[] THRESHOLDS = {20, 40, 60, 80};
    private static final long POLL_MS = 1500L;

    // ------------------------------------------------------------------ 快照

    private static final class Snap {
        int level = -1;
        int tempC;
        int state = BypassController.STATE_UNKNOWN;
        int threshold = 60;
        boolean plugged, wireless, wired, screenOn, game, usageOk, overlayOk, rootOk, alive, auto;
        String node, fg, decision, src;
        double battW = Double.NaN, adapterW = Double.NaN, systemW = Double.NaN;
        double battA = Double.NaN, battV = Double.NaN, adapterA = Double.NaN, adapterV = Double.NaN;
        String battSrc = "", adapterSrc = "", note = "";
    }

    private static final class Metric {
        LinearLayout root;
        TextView label;
        TextView value;
        TextView unit;
        int color = -1;
        boolean unitVisible = true;
    }

    // ------------------------------------------------------------------ 视图

    private Theme theme;
    private FrameLayout rootView;
    private AuroraBackgroundView bgView;
    private View topScrim;
    private ScrollView scroll;
    private LinearLayout content;

    private StatusPillView pill;
    private TextView tvSub;
    private PowerRingView ring;
    private Metric mAdapter, mSystem, mBattery;
    private TextView tvVerdict;
    private PrimaryButtonView btnMain;

    private AnimatedSwitchView swAuto, swOverlay;
    private LinearLayout thresholdBlock;
    private TextView tvThresholdValue;
    private SegmentedControlView segThreshold;
    private EditText etGames;
    private GlassCardView gameCard;

    private StatusChipView chipRoot, chipUsage, chipOverlay;

    private GlassCardView diagCard;
    private LinearLayout diagHead;
    private TextView diagSummary;
    private TextView tvDiagDetail;
    private CollapseLayout diagWrap;
    private ChevronView chevron;

    // ---- 更新 / 免责声明 ----
    private static final String UPDATE_SP = "update_state";
    private TextView tvUpdateStatus, tvUpdateNotes, tvUpdateSource, btnUpdateAction, btnUpdateLink;
    private ProgressBar updateProgress;
    private View updateProgressWrap;
    private UpdateManager.UpdateInfo pendingUpdate;
    private File downloadedApk;
    private String downloadedSource = "";
    private boolean updateBusy;
    private int downloadToken;
    private String lastUpdateStatus = "";
    private int lastUpdateStatusColor = -1;

    private static final String DISCLAIMER_TEXT =
            "1. 本应用为个人学习、技术研究与自用工具，与 OPPO / ColorOS / 一加 / 游戏助手官方无任何关联，也未获其授权、认可或背书。\n\n"
            + "2. 旁路供电功能通过 root 权限写入系统充电控制节点（sysfs）实现，属于高风险操作，可能导致设备发热、电池寿命下降、充电异常、死机、数据丢失或硬件损坏；使用前请自行评估并承担全部风险。\n\n"
            + "3. 解锁、root 或修改系统行为可能导致设备失去官方保修、无法接收 OTA 更新或触发安全检测，相关后果由使用者自行承担。\n\n"
            + "4. 本应用按“现状”提供，不附带任何明示或暗示的担保（包括但不限于适销性、特定用途适用性与不侵权）。作者不对因使用或无法使用本应用造成的任何直接、间接、附带或后果性损失负责。\n\n"
            + "5. 请仅在您拥有或获授权管理的设备上使用本应用，并遵守所在地区法律法规、设备厂商条款及开源协议；不得将其用于商业转售、恶意破坏或其他违法用途。\n\n"
            + "6. 使用本应用即表示您已阅读、理解并同意以上全部内容；若不同意，请立即停止使用并卸载本应用。";

    private static final String DISCLAIMER_SUMMARY =
            "本应用为个人学习、技术研究与自用工具，与 OPPO / ColorOS / 一加 / 游戏助手官方无任何关联，也未获其授权或认可。\n\n"
            + "旁路供电通过 root 写入系统充电控制节点（sysfs）实现，属于高风险操作，可能导致设备发热、电池寿命下降、充电异常、数据丢失或硬件损坏；解锁 / root 还可能导致失去官方保修、无法接收 OTA 或触发安全检测，相关后果由使用者自行承担。\n\n"
            + "本应用按“现状”提供，不附带任何明示或暗示的担保，作者不对因使用或无法使用本应用造成的任何直接或间接损失负责。请仅在您拥有或获授权管理的设备上合法使用，不得用于商业转售或违法用途。\n\n"
            + "完整条款见 App 首页底部「免责声明」卡片。点击「我已阅读并同意」即表示您已阅读、理解并接受以上全部内容；若不同意，请退出并卸载本应用。";

    private final ArrayList<View> enterViews = new ArrayList<>();
    private final ArrayList<Integer> enterDelays = new ArrayList<>();

    // ------------------------------------------------------------------ 运行时状态

    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile ScheduledExecutorService exec;
    private boolean writing;
    private boolean expanded;
    private int lastState = BypassController.STATE_UNKNOWN;
    private boolean lastRootOk;

    private String lastVerdict = "";
    private int lastVerdictColor = -1;
    private String lastSub = "";
    private String lastDiagSummary = "";
    private int lastDiagSummaryColor = -1;
    private String lastDetail = "";
    private android.animation.ValueAnimator chevronAnim;

    private static volatile boolean sRootOk;
    private static volatile long sRootAt;

    // ------------------------------------------------------------------ 生命周期

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        theme = Theme.of(this);
        setupWindow(theme);
        setContentView(buildUi());
        applyInsets(rootView);

        askNotificationOnce();
        GameWatchService.start(this);
        checkDisclaimer();
        maybeAutoCheckUpdate();

        content.post(this::playEntrance);
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyBarsAppearance();
        if (ring != null) ring.onHostResume();
        if (pill != null) pill.onHostResume();
        ScheduledExecutorService old = exec;
        if (old != null) old.shutdownNow();
        exec = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "bypass-ui-poll");
            t.setDaemon(true);
            return t;
        });
        exec.scheduleWithFixedDelay(this::pollOnce, 0L, POLL_MS, TimeUnit.MILLISECONDS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (ring != null) ring.onHostPause();
        if (pill != null) pill.onHostPause();
        ScheduledExecutorService old = exec;
        exec = null;
        if (old != null) old.shutdownNow();
    }

    @Override
    protected void onDestroy() {
        if (chevronAnim != null) {
            chevronAnim.cancel();
            chevronAnim = null;
        }
        ScheduledExecutorService old = exec;
        exec = null;
        if (old != null) old.shutdownNow();
        super.onDestroy();
    }


    /** 部分 ROM 在返回前台后会重置状态栏图标明暗，这里每次 resume 重新声明一次。 */
    @SuppressWarnings("deprecation")
    private void applyBarsAppearance() {
        try {
            Window w = getWindow();
            if (Build.VERSION.SDK_INT >= 30) {
                int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                w.getInsetsController().setSystemBarsAppearance(theme.dark ? 0 : mask, mask);
            } else if (!theme.dark) {
                int flags = w.getDecorView().getSystemUiVisibility()
                        | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                        | (Build.VERSION.SDK_INT >= 27 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
                w.getDecorView().setSystemUiVisibility(flags);
            }
        } catch (Throwable ignored) {
        }
    }
    // ------------------------------------------------------------------ 窗口 / 边到边

    @SuppressWarnings("deprecation")
    private void setupWindow(Theme t) {
        Window w = getWindow();
        // 冷启动时窗口底色直接跟随主题，避免深色默认背景在浅色界面里闪一下
        w.setBackgroundDrawable(new ColorDrawable(t.bgTop));
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (Build.VERSION.SDK_INT >= 30) {
            w.setNavigationBarColor(Color.TRANSPARENT);
            w.setDecorFitsSystemWindows(false);
            try {
                int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                w.getInsetsController().setSystemBarsAppearance(t.dark ? 0 : mask, mask);
            } catch (Throwable ignored) {
            }
        } else {
            w.setNavigationBarColor(t.bgBottom);
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
            if (!t.dark) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 27) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            w.getDecorView().setSystemUiVisibility(flags);
        }
    }

    @SuppressWarnings("deprecation")
    private void applyInsets(View root) {
        final int fade = dpad(18);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bottom, left, right;
            if (Build.VERSION.SDK_INT >= 30) {
                int types = android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.ime();
                top = insets.getInsets(types).top;
                bottom = insets.getInsets(types).bottom;
                left = insets.getInsets(types).left;
                right = insets.getInsets(types).right;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft();
                right = insets.getSystemWindowInsetRight();
            }
            content.setPadding(dpad(20) + left, top + dpad(14), dpad(20) + right, bottom + dpad(28));

            final int wantH = top + fade;
            ViewGroup.LayoutParams slp = topScrim.getLayoutParams();
            if (slp != null && slp.height != wantH) {
                slp.height = wantH;
                // 顶部遮罩：状态栏区域完全不透明，再往下 18dp 渐隐，滚动内容不会糊在状态栏文字上
                GradientDrawable solid = new GradientDrawable();
                solid.setShape(GradientDrawable.RECTANGLE);
                solid.setColor(theme.bgTop);
                GradientDrawable fadeDrawable = new GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{theme.bgTop, Theme.alpha(theme.bgTop, 0f)});
                LayerDrawable ld = new LayerDrawable(new Drawable[]{solid, fadeDrawable});
                ld.setLayerInset(0, 0, 0, 0, fade);   // 0..top：纯色
                ld.setLayerInset(1, 0, top, 0, 0);    // top..top+fade：渐隐
                topScrim.setBackground(ld);
                topScrim.setLayoutParams(slp);
            }
            return insets;
        });
        root.requestApplyInsets();
    }

    private void askNotificationOnce() {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            SharedPreferences sp = getSharedPreferences("ui_state", MODE_PRIVATE);
            if (sp.getBoolean("notif_asked", false)) return;
            sp.edit().putBoolean("notif_asked", true).apply();
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 100);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ 轮询（后台线程）

    private void pollOnce() {
        final Snap s = new Snap();
        try {
            BatteryMonitor.Info b = BatteryMonitor.read(this);
            s.level = b.level;
            s.tempC = b.tempC;
            s.plugged = b.plugged;
            s.wireless = b.wireless;
            s.screenOn = b.screenOn;
            s.wired = b.wiredCharging();
        } catch (Throwable ignored) {
        }
        try {
            s.node = BypassController.node();
        } catch (Throwable ignored) {
        }
        try {
            s.state = BypassController.state();
        } catch (Throwable ignored) {
        }
        try {
            s.fg = GameDetector.foregroundPackage(this);
            s.game = GameDetector.isGame(this, s.fg);
            s.src = GameDetector.source();
        } catch (Throwable ignored) {
        }
        try {
            s.usageOk = GameDetector.hasUsageAccess(this);
        } catch (Throwable ignored) {
        }
        try {
            s.overlayOk = Settings.canDrawOverlays(this);
        } catch (Throwable ignored) {
        }
        try {
            s.rootOk = rootAvailable();
        } catch (Throwable ignored) {
        }
        try {
            PowerMonitor.Reading p = PowerMonitor.read(this);
            s.battW = p.battW;
            s.adapterW = p.adapterW;
            s.systemW = p.systemW;
            s.battA = p.battA;
            s.battV = p.battV;
            s.adapterA = p.adapterA;
            s.adapterV = p.adapterV;
            s.battSrc = p.battSrc == null ? "" : p.battSrc;
            s.adapterSrc = p.adapterSrc == null ? "" : p.adapterSrc;
            s.note = p.note == null ? "" : p.note;
        } catch (Throwable ignored) {
        }
        s.alive = GameWatchService.alive;
        s.decision = GameWatchService.lastDecision;
        try {
            s.auto = Prefs.auto(this);
            s.threshold = Prefs.threshold(this);
        } catch (Throwable ignored) {
        }
        ui.post(() -> render(s));
    }

    private boolean rootAvailable() {
        long now = System.currentTimeMillis();
        // 已授权缓存 30s；未授权只缓存 2.5s，用户在 KernelSU/Magisk 授权后无需重启即可自动恢复
        long ttl = sRootOk ? 30_000L : 2_500L;
        if (now - sRootAt < ttl) return sRootOk;
        sRootAt = now;
        String r = null;
        try {
            r = BypassController.exec("id");
        } catch (Throwable ignored) {
        }
        sRootOk = r != null && r.contains("uid=0");
        if (!sRootOk) {
            // 强制节点下一轮重新探测（配合 BypassController.node() 的失败重试）
            BypassController.resetProbe();
        }
        return sRootOk;
    }

    private void requestPoll() {
        ScheduledExecutorService e = exec;
        if (e != null && !e.isShutdown()) {
            try {
                e.execute(this::pollOnce);
            } catch (Throwable ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ 渲染（主线程）

    private void render(Snap s) {
        if (isFinishing()) return;
        lastState = s.state;
        lastRootOk = s.rootOk;

        // 1) 顶部胶囊
        if (s.state == BypassController.BYPASS) {
            pill.setContent("旁路供电中", theme.successText,
                    Theme.alpha(theme.success, theme.dark ? 0.18f : 0.12f), true);
        } else if (s.state == BypassController.NORMAL) {
            if (s.wired) {
                pill.setContent("充电中", theme.accentText, theme.accentSoft, false);
            } else if (s.plugged) {
                pill.setContent("无线充电", theme.warningText,
                        Theme.alpha(theme.warning, 0.14f), false);
            } else {
                pill.setContent("未接电源", theme.textSecondary,
                        Theme.alpha(theme.textSecondary, 0.10f), false);
            }
        } else if (!s.rootOk) {
            pill.setContent("需要 Root", theme.warningText,
                    Theme.alpha(theme.warning, 0.14f), false);
        } else {
            pill.setContent("节点不可用", theme.warningText,
                    Theme.alpha(theme.warning, 0.14f), false);
        }

        // 2) 副标题：温度 / 供电方式
        final String subText = "Find X6 Pro · " + (s.tempC > 0 ? s.tempC + "℃" : "--")
                + " · " + (s.plugged ? (s.wireless ? "无线充电" : "有线充电") : "未接电源");
        if (!subText.equals(lastSub)) {
            lastSub = subText;
            tvSub.setText(subText);
        }

        // 3) 圆环
        ring.setState(s.state);
        ring.setLevel(s.level);
        if (s.state == BypassController.BYPASS) {
            ring.setStatus("旁路供电中", theme.successText);
        } else if (s.state == BypassController.NORMAL) {
            if (s.wired) ring.setStatus("充电中", theme.accentText);
            else if (s.plugged) ring.setStatus("无线充电", theme.warningText);
            else ring.setStatus("未接电源", theme.textTertiary);
        } else if (!s.rootOk) {
            ring.setStatus("未获得 Root", theme.warningText);
        } else {
            ring.setStatus("节点不可用", theme.warningText);
        }

        // 3) 三列功率
        updateMetric(mAdapter, s.adapterW, false, theme.metricAdapter);
        updateMetric(mSystem, s.systemW, false, theme.metricSystem);
        int battColor;
        if (Double.isNaN(s.battW)) {
            battColor = theme.textSecondary;
        } else if (s.state == BypassController.BYPASS) {
            battColor = Math.abs(s.battW) <= 0.35 ? theme.metricBatteryIdle : theme.warningText;
        } else {
            battColor = s.battW >= 0 ? theme.metricBatteryCharge : theme.metricBatteryIdle;
        }
        updateMetric(mBattery, s.battW, true, battColor);

        // 4) 结论
        updateVerdict(s);

        // 5) 主按钮
        if (!writing) updateMainButtonFor(s.state);

        // 6) 权限 chip
        chipRoot.setContent("Root", s.rootOk);
        chipRoot.setClickable(!s.rootOk);
        chipUsage.setContent("使用情况", s.usageOk);
        chipUsage.setClickable(!s.usageOk);
        chipOverlay.setContent("悬浮窗", s.overlayOk);
        chipOverlay.setClickable(!s.overlayOk);

        // 7) 诊断
        updateDiag(s);
    }

    private void updateMetric(Metric m, double watts, boolean signed, int color) {
        final boolean has = !Double.isNaN(watts);
        final String text = has
                ? String.format(Locale.US, signed ? "%+.2f" : "%.2f", watts)
                : "--";
        if (!text.contentEquals(m.value.getText())) m.value.setText(text);
        if (m.unitVisible != has) {
            m.unitVisible = has;
            m.unit.setVisibility(has ? View.VISIBLE : View.INVISIBLE);
        }
        if (m.color != color) {
            m.color = color;
            m.value.setTextColor(color);
        }
    }

    private void updateVerdict(Snap s) {
        final boolean hasW = !Double.isNaN(s.battW);
        final double abs = hasW ? Math.abs(s.battW) : Double.NaN;
        final String text;
        final int color;
        if (s.state == BypassController.BYPASS) {
            if (!hasW) {
                text = "已置旁路 · 功率暂无数据";
                color = theme.textSecondary;
            } else if (abs <= 0.35) {
                text = "旁路生效 · 电池已隔离";
                color = theme.successText;
            } else {
                text = "节点已置 0 · 电池仍有 " + String.format(Locale.US, "%.2f", abs) + " W 进出";
                color = theme.warningText;
            }
        } else if (s.state == BypassController.NORMAL) {
            if (!s.plugged) {
                text = "未接电源 · 当前为正常充电模式";
                color = theme.textTertiary;
            } else if (s.wireless) {
                text = "无线充电 · 暂不支持旁路";
                color = theme.warningText;
            } else if (hasW && abs > 0.2) {
                text = "正常充电中 · 电池 " + String.format(Locale.US, "%+.2f", s.battW) + " W";
                color = theme.accentText;
            } else {
                text = "正常模式 · 电池无明显充电";
                color = theme.textSecondary;
            }
        } else if (!s.rootOk) {
            text = "未获得 Root 权限 · 请在 KernelSU / Magisk 中授权本应用";
            color = theme.warningText;
        } else {
            text = "已 Root，但未找到旁路节点 · 请确认机型 / 系统版本支持";
            color = theme.warningText;
        }
        if (!text.equals(lastVerdict)) {
            lastVerdict = text;
            tvVerdict.setText(text);
        }
        if (color != lastVerdictColor) {
            lastVerdictColor = color;
            tvVerdict.setTextColor(color);
        }
    }

    private void updateMainButtonFor(int state) {
        if (writing) return;
        if (state == BypassController.BYPASS) {
            btnMain.setLabel("关闭旁路供电");
            btnMain.setPalette(theme.btnOff[0], theme.btnOff[1], theme.btnOff[2]);
            btnMain.setTextColor(theme.onAccent);
            btnMain.setEnabled(true);
        } else if (state == BypassController.NORMAL) {
            btnMain.setLabel("开启旁路供电");
            btnMain.setPalette(theme.btnOn[0], theme.btnOn[1], theme.btnOn[2]);
            btnMain.setTextColor(theme.onAccent);
            btnMain.setEnabled(true);
        } else {
            btnMain.setLabel(lastRootOk ? "节点不可用" : "需要 Root 授权");
            btnMain.setPalette(theme.btnDisabled[0], theme.btnDisabled[1], theme.btnDisabled[2]);
            btnMain.setTextColor(Theme.alpha(theme.onAccent, 0.86f));
            btnMain.setEnabled(false);
        }
    }

    private void updateDiag(Snap s) {
        final String summary = (s.alive ? "守护运行中" : "守护未运行")
                + " · " + (s.node != null ? "节点就绪" : (s.rootOk ? "已 Root · 未找到节点" : "未获得 Root 权限"));
        final int summaryColor = (s.alive && s.node != null) ? theme.textSecondary : theme.warningText;
        if (!summary.equals(lastDiagSummary)) {
            lastDiagSummary = summary;
            diagSummary.setText(summary);
        }
        if (summaryColor != lastDiagSummaryColor) {
            lastDiagSummaryColor = summaryColor;
            diagSummary.setTextColor(summaryColor);
        }
        final String detail = buildDetail(s);
        if (!detail.equals(lastDetail)) {
            lastDetail = detail;
            tvDiagDetail.setText(detail);
        }
    }

    private String buildDetail(Snap s) {
        StringBuilder sb = new StringBuilder(640);
        sb.append("节点   ").append(s.node == null ? "未找到" : s.node).append('\n');
        sb.append("状态   ").append(stateText(s.state)).append('\n');
        sb.append("电源   ");
        if (s.plugged) sb.append(s.wireless ? "无线充电（不支持旁路）" : "有线充电");
        else sb.append("未接电源");
        sb.append(" · 电池 ").append(s.level).append("% · ").append(s.tempC).append("℃ · 屏幕")
                .append(s.screenOn ? "亮" : "灭").append('\n');
        sb.append("前台   ");
        if (s.fg == null) {
            sb.append("未知（").append(s.src == null ? "取不到" : s.src).append("）");
        } else {
            sb.append(s.fg).append(s.game ? " [游戏]" : "")
                    .append("（").append(s.src == null ? "未知" : s.src).append("）");
        }
        sb.append('\n');
        sb.append("功率   电池 ").append(wattsText(s.battW, true));
        if (!Double.isNaN(s.battA) && !Double.isNaN(s.battV)) {
            sb.append(String.format(Locale.US, "（%.2fA × %.2fV）", s.battA, s.battV));
        }
        sb.append('\n');
        sb.append("       适配器 ").append(wattsText(s.adapterW, false));
        if (!Double.isNaN(s.adapterA) && !Double.isNaN(s.adapterV)) {
            sb.append(String.format(Locale.US, "（%.2fA × %.2fV）", s.adapterA, s.adapterV));
        }
        sb.append('\n');
        sb.append("       系统 ≈ ").append(wattsText(s.systemW, false)).append('\n');
        if (!s.battSrc.isEmpty() || !s.adapterSrc.isEmpty() || !s.note.isEmpty()) {
            sb.append("       来源 ")
                    .append(s.battSrc.isEmpty() ? "--" : s.battSrc)
                    .append(" / ")
                    .append(s.adapterSrc.isEmpty() ? "--" : s.adapterSrc);
            if (!s.note.isEmpty()) sb.append(" · ").append(s.note);
            sb.append('\n');
        }
        sb.append("守护   ").append(s.alive ? "运行中" : "未运行")
                .append(" · 自动").append(s.auto ? "开" : "关")
                .append(" · 阈值 ").append(s.threshold).append("%\n");
        sb.append("判断   ").append(s.decision == null ? "--" : s.decision).append('\n');
        sb.append("权限   root ").append(s.rootOk ? "可用" : "不可用")
                .append(" · 使用情况 ").append(s.usageOk ? "已授权" : "未授权")
                .append(" · 悬浮窗 ").append(s.overlayOk ? "已授权" : "未授权")
                .append(s.node == null ? (s.rootOk ? "  [已 root 未发现节点]" : "  [请到 KernelSU/Magisk 授权]") : "").append('\n');
        sb.append("授权   adb shell appops set ").append(getPackageName()).append(" GET_USAGE_STATS allow");
        return sb.toString();
    }

    private static String wattsText(double w, boolean signed) {
        if (Double.isNaN(w)) return "--";
        return String.format(Locale.US, signed ? "%+.2fW" : "%.2fW", w);
    }

    private static String stateText(int state) {
        if (state == BypassController.BYPASS) return "旁路供电中（电池被隔离）";
        if (state == BypassController.NORMAL) return "正常充电";
        return "未知";
    }

    // ------------------------------------------------------------------ 交互

    private void onMainButtonClick() {
        if (writing) return;
        if (lastState == BypassController.STATE_UNKNOWN) {
            toast(lastRootOk
                    ? "已 Root，但未找到旁路节点 · 请确认机型/系统版本支持"
                    : "未获得 Root 权限：请到 KernelSU / Magisk 中授权本应用（隐藏/越狱模式不会弹窗）");
            return;
        }
        final int target = lastState == BypassController.BYPASS
                ? BypassController.NORMAL : BypassController.BYPASS;
        if (target == BypassController.BYPASS) {
            boolean wiredNow = false;
            try {
                wiredNow = BatteryMonitor.read(this).wiredCharging();
            } catch (Throwable ignored) {
            }
            if (!wiredNow) {
                toast("请先连接有线充电器，再开启旁路供电");
                return;
            }
        }
        writing = true;
        btnMain.setLabel(target == BypassController.BYPASS ? "正在开启…" : "正在恢复…");
        btnMain.setBusy(true);
        new Thread(() -> {
            boolean ok;
            try {
                ok = BypassController.setState(target);
            } catch (Throwable t) {
                ok = false;
            }
            final boolean okFinal = ok;
            ui.post(() -> {
                if (isFinishing()) return;
                writing = false;
                btnMain.setBusy(false);
                if (okFinal) {
                    lastState = target;
                    updateMainButtonFor(target);
                    toast(target == BypassController.BYPASS ? "已开启旁路供电" : "已恢复正常充电");
                } else {
                    updateMainButtonFor(lastState);
                    toast("写入失败：确认已授予 root，并确认旁路节点存在");
                }
                requestPoll();
            });
        }, "bypass-write").start();
    }

    private void saveGames() {
        String raw = etGames.getText().toString()
                .replace("，", ",").replace("；", ",").replace(";", ",").replace(" ", "");
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (String part : raw.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(p);
            n++;
        }
        final String normalized = sb.toString();
        Prefs.setGames(this, normalized);
        if (!normalized.equals(etGames.getText().toString())) etGames.setText(normalized);
        etGames.clearFocus();
        hideKeyboard();
        toast(n == 0 ? "已清空手动名单" : "已保存 " + n + " 个包名");
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && etGames != null) {
                imm.hideSoftInputFromWindow(etGames.getWindowToken(), 0);
            }
        } catch (Throwable ignored) {
        }
    }

    private void toggleDiag() {
        expanded = !expanded;
        diagWrap.setExpanded(expanded, true);
        animateChevron(expanded);
        if (expanded) {
            content.postDelayed(() -> {
                if (diagCard != null) {
                    int target = diagHead.getTop() + diagCard.getTop() - dpad(60);
                    scroll.smoothScrollTo(0, Math.max(0, target));
                }
            }, 360);
        }
    }

    private void animateChevron(boolean open) {
        if (chevronAnim != null) {
            chevronAnim.cancel();
            chevronAnim = null;
        }
        chevronAnim = android.animation.ValueAnimator.ofFloat(chevron.getRotation(), open ? 180f : 0f);
        chevronAnim.setDuration(320);
        chevronAnim.setInterpolator(new PathInterpolator(0.2f, 0.9f, 0.12f, 1f));
        chevronAnim.addUpdateListener(a -> chevron.setRotation((Float) a.getAnimatedValue()));
        chevronAnim.start();
    }

    private void updateThresholdEnabled(boolean on, boolean animate) {
        if (thresholdBlock == null) return;
        float target = on ? 1f : 0.5f;
        if (animate) {
            thresholdBlock.animate().alpha(target).setDuration(220).start();
        } else {
            thresholdBlock.setAlpha(target);
        }
    }

    /** 有 root 时直接用 appops 授权，失败再跳系统设置页。 */
    private void grantOpOrOpen(String op, Intent fallback, String label) {
        new Thread(() -> {
            String r = null;
            try {
                r = BypassController.exec("appops set " + getPackageName() + " " + op + " allow 2>&1; exit 0");
            } catch (Throwable ignored) {
            }
            final String out = r;
            ui.post(() -> {
                boolean ok = out != null && !out.toLowerCase().contains("exception") && !out.toLowerCase().contains("denied");
                if (ok) {
                    toast("已授予" + label + "权限");
                    requestPoll();
                } else {
                    try {
                        startActivity(fallback);
                    } catch (Throwable t) {
                        toast("无法打开" + label + "设置");
                    }
                }
            });
        }, "grant-op").start();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------------ 界面构建

    private int dpad(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private LinearLayout.LayoutParams llp(int w, int h, float topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        if (topDp != 0f) p.topMargin = dpad(topDp);
        return p;
    }

    private View buildUi() {
        final Context c = this;

        rootView = new FrameLayout(c);
        rootView.setBackgroundColor(theme.bgTop);

        bgView = new AuroraBackgroundView(c);
        bgView.setTheme(theme);
        rootView.addView(bgView, new FrameLayout.LayoutParams(MP, MP));

        scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipToPadding(false);
        rootView.addView(scroll, new FrameLayout.LayoutParams(MP, MP));

        content = new LinearLayout(c);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClipToPadding(false);
        content.setClipChildren(false);
        int side = dpad(20);
        content.setPadding(side, dpad(4), side, dpad(28));
        scroll.addView(content, new ScrollView.LayoutParams(MP, WC));

        buildHeader();
        buildHero();
        buildSmart();
        buildGame();
        buildPerm();
        buildDiag();
        buildUpdate();
        buildDisclaimer();
        buildFooter();

        topScrim = new View(c);
        topScrim.setBackground(Ui.verticalFade(theme.bgTop));
        topScrim.setClickable(false);
        topScrim.setFocusable(false);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(MP, dpad(44));
        slp.gravity = Gravity.TOP;
        rootView.addView(topScrim, slp);

        return rootView;
    }

    private void enter(View v, int delayMs) {
        enterViews.add(v);
        enterDelays.add(delayMs);
    }

    private void playEntrance() {
        for (int i = 0; i < enterViews.size(); i++) {
            View v = enterViews.get(i);
            int d = enterDelays.get(i);
            if (v instanceof GlassCardView) {
                ((GlassCardView) v).playEnter(d, 14f);
            } else {
                GlassCardView.fadeUp(v, d);
            }
        }
    }

    private void buildHeader() {
        final Context c = this;
        LinearLayout header = new LinearLayout(c);
        header.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleRow = new LinearLayout(c);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = Ui.medium(c, "旁路供电", 30f, theme.textPrimary);
        tvTitle.setLetterSpacing(0.004f);
        titleRow.addView(tvTitle, new LinearLayout.LayoutParams(0, WC, 1f));

        pill = new StatusPillView(c);
        pill.setTheme(theme);
        titleRow.addView(pill, new LinearLayout.LayoutParams(WC, WC));
        header.addView(titleRow, new LinearLayout.LayoutParams(MP, WC));

        TextView sub = Ui.text(c, "Find X6 Pro · 正在读取…", 12.5f, theme.textSecondary);
        header.addView(sub, llp(WC, WC, 7f));
        tvSub = sub;

        content.addView(header, llp(MP, WC, 10f));
        enter(header, 0);
    }

    private void buildHero() {
        final Context c = this;
        GlassCardView card = new GlassCardView(c, 28f);
        card.applyTheme(theme);
        card.setPadding(dpad(20), dpad(22), dpad(20), dpad(20));

        ring = new PowerRingView(c);
        ring.setTheme(theme);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(dpad(172), dpad(172));
        rlp.gravity = Gravity.CENTER_HORIZONTAL;
        card.addView(ring, rlp);

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        mAdapter = buildMetric(c, "适配器");
        mSystem = buildMetric(c, "系统");
        mBattery = buildMetric(c, "电池");
        row.addView(mAdapter.root, new LinearLayout.LayoutParams(0, WC, 1f));
        row.addView(mSystem.root, new LinearLayout.LayoutParams(0, WC, 1f));
        row.addView(mBattery.root, new LinearLayout.LayoutParams(0, WC, 1f));
        card.addView(row, llp(MP, WC, 12f));

        tvVerdict = Ui.medium(c, "正在读取状态…", 12.5f, theme.textSecondary);
        tvVerdict.setGravity(Gravity.CENTER);
        tvVerdict.setSingleLine(true);
        tvVerdict.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(tvVerdict, llp(MP, WC, 14f));

        btnMain = new PrimaryButtonView(c);
        btnMain.setTheme(theme);
        btnMain.setTextColor(theme.onAccent);
        btnMain.setPalette(theme.btnDisabled[0], theme.btnDisabled[1], theme.btnDisabled[2]);
        btnMain.setLabel("读取中…");
        btnMain.setEnabled(false);
        btnMain.setOnClickListener(v -> onMainButtonClick());
        card.addView(btnMain, llp(MP, dpad(56), 14f));

        content.addView(card, llp(MP, WC, 18f));
        enter(card, 70);
    }

    private Metric buildMetric(Context c, String label) {
        Metric m = new Metric();
        m.root = new LinearLayout(c);
        m.root.setOrientation(LinearLayout.VERTICAL);
        m.root.setGravity(Gravity.CENTER_HORIZONTAL);

        m.label = Ui.text(c, label, 11.5f, theme.textTertiary);
        m.root.addView(m.label, new LinearLayout.LayoutParams(WC, WC));

        LinearLayout valueRow = new LinearLayout(c);
        valueRow.setOrientation(LinearLayout.HORIZONTAL);
        valueRow.setGravity(Gravity.BOTTOM);

        m.value = Ui.medium(c, "--", 19f, theme.textSecondary);
        m.value.setSingleLine(true);
        valueRow.addView(m.value, new LinearLayout.LayoutParams(WC, WC));

        m.unit = Ui.text(c, "W", 11f, theme.textTertiary);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(WC, WC);
        ulp.leftMargin = dpad(2);
        ulp.bottomMargin = dpad(3);
        valueRow.addView(m.unit, ulp);

        m.root.addView(valueRow, llp(WC, WC, 3f));
        return m;
    }

    private void buildSmart() {
        final Context c = this;

        TextView label = Ui.medium(c, "智能控制", 12f, theme.textTertiary);
        label.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams labelLp = llp(WC, WC, 22f);
        labelLp.leftMargin = dpad(6);
        labelLp.bottomMargin = dpad(10);
        content.addView(label, labelLp);
        enter(label, 130);

        GlassCardView card = new GlassCardView(c);
        card.applyTheme(theme);
        card.setPadding(dpad(18), dpad(4), dpad(18), dpad(8));

        LinearLayout autoRow = settingRow(c, "自动旁路", "游戏中达到阈值自动开启");
        swAuto = new AnimatedSwitchView(c);
        swAuto.setTheme(theme);
        swAuto.setChecked(Prefs.auto(this), false);
        swAuto.setOnChangeListener(on -> {
            Prefs.setAuto(MainActivity.this, on);
            updateThresholdEnabled(on, true);
        });
        autoRow.addView(swAuto, switchLp());
        card.addView(autoRow, llp(MP, WC, 0f));

        card.addView(Ui.divider(c, theme.divider), new LinearLayout.LayoutParams(MP, dpad(1)));

        thresholdBlock = new LinearLayout(c);
        thresholdBlock.setOrientation(LinearLayout.VERTICAL);
        thresholdBlock.setPadding(0, dpad(14), 0, dpad(8));

        LinearLayout thRow = new LinearLayout(c);
        thRow.setOrientation(LinearLayout.HORIZONTAL);
        thRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView thTitle = Ui.medium(c, "生效阈值", 15.5f, theme.textPrimary);
        thRow.addView(thTitle, new LinearLayout.LayoutParams(0, WC, 1f));
        tvThresholdValue = Ui.medium(c, Prefs.threshold(this) + "%", 15f, theme.accentText);
        thRow.addView(tvThresholdValue, new LinearLayout.LayoutParams(WC, WC));
        thresholdBlock.addView(thRow, new LinearLayout.LayoutParams(MP, WC));

        segThreshold = new SegmentedControlView(c);
        segThreshold.setTheme(theme);
        segThreshold.setSelectedIndex(thresholdIndex(Prefs.threshold(this)), false);
        segThreshold.setOnChangeListener(index -> {
            int value = THRESHOLDS[Math.max(0, Math.min(THRESHOLDS.length - 1, index))];
            Prefs.setThreshold(MainActivity.this, value);
            tvThresholdValue.setText(value + "%");
        });
        thresholdBlock.addView(segThreshold, llp(MP, dpad(44), 12f));

        TextView thHint = Ui.text(c, "电量达到该值时自动开启旁路", 11.5f, theme.textTertiary);
        thresholdBlock.addView(thHint, llp(WC, WC, 9f));

        card.addView(thresholdBlock, new LinearLayout.LayoutParams(MP, WC));

        updateThresholdEnabled(Prefs.auto(this), false);

        content.addView(card, llp(MP, WC, 0f));
        enter(card, 160);
    }

    private void buildGame() {
        final Context c = this;

        TextView label = Ui.medium(c, "游戏识别", 12f, theme.textTertiary);
        label.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams labelLp = llp(WC, WC, 22f);
        labelLp.leftMargin = dpad(6);
        labelLp.bottomMargin = dpad(10);
        content.addView(label, labelLp);
        enter(label, 220);

        gameCard = new GlassCardView(c);
        gameCard.applyTheme(theme);
        gameCard.setPadding(dpad(18), dpad(4), dpad(18), dpad(14));

        LinearLayout ovRow = settingRow(c, "悬浮开关", "游戏中显示可拖动的悬浮按钮");
        swOverlay = new AnimatedSwitchView(c);
        swOverlay.setTheme(theme);
        swOverlay.setChecked(Prefs.overlay(this), false);
        swOverlay.setOnChangeListener(on -> Prefs.setOverlay(MainActivity.this, on));
        ovRow.addView(swOverlay, switchLp());
        gameCard.addView(ovRow, llp(MP, WC, 0f));

        gameCard.addView(Ui.divider(c, theme.divider), new LinearLayout.LayoutParams(MP, dpad(1)));

        LinearLayout gamesBlock = new LinearLayout(c);
        gamesBlock.setOrientation(LinearLayout.VERTICAL);
        gamesBlock.setPadding(0, dpad(14), 0, 0);

        TextView gTitle = Ui.medium(c, "额外游戏包名", 15.5f, theme.textPrimary);
        gamesBlock.addView(gTitle, new LinearLayout.LayoutParams(MP, WC));
        TextView gSub = Ui.text(c, "逗号分隔；用于系统未标记为游戏的安装包", 12f, theme.textSecondary);
        gamesBlock.addView(gSub, llp(MP, WC, 4f));

        LinearLayout inputRow = new LinearLayout(c);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);

        etGames = new EditText(c);
        etGames.setBackground(Ui.roundStroke(theme.fieldBg, theme.fieldStroke,
                Theme.dpf(c, 1f), Theme.dpf(c, 14f)));
        etGames.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        etGames.setTypeface(Theme.REGULAR);
        etGames.setTextColor(theme.textPrimary);
        etGames.setHintTextColor(theme.textTertiary);
        etGames.setHint("com.example.game");
        etGames.setIncludeFontPadding(false);
        etGames.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etGames.setSingleLine(true);
        etGames.setImeOptions(EditorInfo.IME_ACTION_DONE);
        etGames.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        etGames.setPadding(dpad(14), 0, dpad(14), 0);
        etGames.setText(Prefs.games(this));
        etGames.setSelectAllOnFocus(false);
        etGames.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveGames();
                return true;
            }
            return false;
        });
        etGames.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) return;
            content.postDelayed(() -> {
                if (etGames == null || !etGames.hasFocus() || gameCard == null) return;
                scroll.smoothScrollTo(0, Math.max(0, gameCard.getTop() - dpad(48)));
            }, 260);
        });
        inputRow.addView(etGames, new LinearLayout.LayoutParams(0, dpad(46), 1f));

        TextView btnSave = new TextView(c);
        btnSave.setText("保存");
        btnSave.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btnSave.setTypeface(Theme.MEDIUM);
        btnSave.setTextColor(theme.onAccent);
        btnSave.setGravity(Gravity.CENTER);
        btnSave.setIncludeFontPadding(false);
        btnSave.setPadding(dpad(18), 0, dpad(18), 0);
        GradientDrawable saveBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{theme.accent, theme.accent2});
        saveBg.setCornerRadius(Theme.dpf(c, 14f));
        GradientDrawable saveMask = new GradientDrawable();
        saveMask.setColor(0xFFFFFFFF);
        saveMask.setCornerRadius(Theme.dpf(c, 14f));
        btnSave.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), saveBg, saveMask));
        btnSave.setOnClickListener(v -> saveGames());
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(WC, dpad(46));
        saveLp.leftMargin = dpad(8);
        inputRow.addView(btnSave, saveLp);

        gamesBlock.addView(inputRow, llp(MP, WC, 12f));

        gameCard.addView(gamesBlock, new LinearLayout.LayoutParams(MP, WC));

        content.addView(gameCard, llp(MP, WC, 0f));
        enter(gameCard, 250);
    }

    private void buildPerm() {
        final Context c = this;

        TextView label = Ui.medium(c, "权限与诊断", 12f, theme.textTertiary);
        label.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams labelLp = llp(WC, WC, 22f);
        labelLp.leftMargin = dpad(6);
        labelLp.bottomMargin = dpad(10);
        content.addView(label, labelLp);
        enter(label, 310);

        GlassCardView card = new GlassCardView(c);
        card.applyTheme(theme);
        card.setPadding(dpad(18), dpad(18), dpad(18), dpad(16));

        LinearLayout chips = new LinearLayout(c);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setGravity(Gravity.CENTER_VERTICAL);

        chipRoot = new StatusChipView(c);
        chipUsage = new StatusChipView(c);
        chipOverlay = new StatusChipView(c);
        chipRoot.setTheme(theme);
        chipUsage.setTheme(theme);
        chipOverlay.setTheme(theme);
        chipRoot.setContent("Root", false);
        chipUsage.setContent("使用情况", false);
        chipOverlay.setContent("悬浮窗", false);

        chipRoot.setOnClickListener(v -> toast("请到 KernelSU 管理器 → 超级用户 → 搜索 com.bypasscharge 打开「超级用户」开关；Magisk 在弹窗中点允许。隐藏/越狱模式不会弹窗，授权后无需重启 App"));
        chipUsage.setOnClickListener(v -> grantOpOrOpen("GET_USAGE_STATS", new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS), "使用情况访问"));
        chipOverlay.setOnClickListener(v -> grantOpOrOpen("SYSTEM_ALERT_WINDOW", new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName())), "悬浮窗"));

        LinearLayout.LayoutParams c1 = new LinearLayout.LayoutParams(WC, dpad(34));
        LinearLayout.LayoutParams c2 = new LinearLayout.LayoutParams(WC, dpad(34));
        c2.leftMargin = dpad(8);
        LinearLayout.LayoutParams c3 = new LinearLayout.LayoutParams(WC, dpad(34));
        c3.leftMargin = dpad(8);
        chips.addView(chipRoot, c1);
        chips.addView(chipUsage, c2);
        chips.addView(chipOverlay, c3);
        card.addView(chips, new LinearLayout.LayoutParams(MP, WC));

        TextView hint = Ui.text(c, "未授权项可点击前往系统设置", 11.5f, theme.textTertiary);
        card.addView(hint, llp(WC, WC, 12f));

        // 自动旁路/拔线熄屏兜底依赖守护服务常驻；ColorOS 默认会冻结后台应用，这里给出一键直达入口
        TextView keepAlive = Ui.medium(c, "后台保活：耗电管理 → 完全允许后台行为  ›", 12f, theme.accentText);
        keepAlive.setPadding(0, dpad(8), 0, 0);
        keepAlive.setBackground(Ui.ripple(theme.ripple, Theme.dpf(c, 8f)));
        keepAlive.setOnClickListener(v -> {
            try {
                Intent it = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()));
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(it);
                toast("进入「耗电管理」→ 选择「完全允许后台行为」");
            } catch (Throwable t) {
                toast("无法打开应用信息页");
            }
        });
        card.addView(keepAlive, llp(WC, WC, 0f));

        content.addView(card, llp(MP, WC, 0f));
        enter(card, 340);
    }

    private void buildDiag() {
        final Context c = this;
        diagCard = new GlassCardView(c);
        diagCard.applyTheme(theme);
        diagCard.setPadding(dpad(18), dpad(4), dpad(18), dpad(4));

        diagHead = new LinearLayout(c);
        diagHead.setOrientation(LinearLayout.HORIZONTAL);
        diagHead.setGravity(Gravity.CENTER_VERTICAL);
        diagHead.setPadding(0, dpad(14), 0, dpad(14));
        diagHead.setBackground(Ui.ripple(theme.ripple, Theme.dpf(c, 14f)));

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = Ui.medium(c, "运行诊断", 15.5f, theme.textPrimary);
        texts.addView(title, new LinearLayout.LayoutParams(WC, WC));
        diagSummary = Ui.text(c, "正在读取…", 12f, theme.textSecondary);
        texts.addView(diagSummary, llp(WC, WC, 3f));

        diagHead.addView(texts, new LinearLayout.LayoutParams(0, WC, 1f));

        chevron = new ChevronView(c, 18f);
        chevron.setColor(theme.textTertiary);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(dpad(18), dpad(18));
        chLp.leftMargin = dpad(8);
        diagHead.addView(chevron, chLp);

        diagHead.setOnClickListener(v -> toggleDiag());
        diagCard.addView(diagHead, new LinearLayout.LayoutParams(MP, WC));

        diagWrap = new CollapseLayout(c);
        tvDiagDetail = new TextView(c);
        tvDiagDetail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tvDiagDetail.setTypeface(Theme.MONO);
        tvDiagDetail.setTextColor(theme.textSecondary);
        tvDiagDetail.setLineSpacing(dpad(4), 1f);
        tvDiagDetail.setIncludeFontPadding(false);
        tvDiagDetail.setPadding(0, dpad(2), 0, dpad(16));
        tvDiagDetail.setText("—");
        diagWrap.addView(tvDiagDetail, new LinearLayout.LayoutParams(MP, WC));
        diagCard.addView(diagWrap, new LinearLayout.LayoutParams(MP, WC));

        content.addView(diagCard, llp(MP, WC, 14f));
        enter(diagCard, 400);
    }

    // ------------------------------------------------------------------ 更新与免责声明

    private int currentVersionCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) return (int) pi.getLongVersionCode();
            return pi.versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    private String currentVersionName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionName == null ? "?" : pi.versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    private Drawable updateBtnBg(boolean enabled) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                enabled ? theme.btnOn : theme.btnDisabled);
        g.setCornerRadius(Theme.dpf(this, 16f));
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), g, null);
    }

    private void setUpdateStatus(String text, int color) {
        if (tvUpdateStatus == null) return;
        if (!text.equals(lastUpdateStatus)) {
            lastUpdateStatus = text;
            tvUpdateStatus.setText(text);
        }
        if (color != lastUpdateStatusColor) {
            lastUpdateStatusColor = color;
            tvUpdateStatus.setTextColor(color);
        }
    }

    private void setUpdateButton(String label, boolean enabled) {
        if (btnUpdateAction == null) return;
        btnUpdateAction.setText(label);
        btnUpdateAction.setEnabled(enabled);
        btnUpdateAction.setAlpha(enabled ? 1f : 0.72f);
        btnUpdateAction.setBackground(updateBtnBg(enabled));
    }

    private void buildUpdate() {
        final Context c = this;

        TextView label = Ui.medium(c, "更新与关于", 12f, theme.textTertiary);
        label.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams labelLp = llp(WC, WC, 22f);
        labelLp.leftMargin = dpad(6);
        labelLp.bottomMargin = dpad(10);
        content.addView(label, labelLp);
        enter(label, 430);

        GlassCardView card = new GlassCardView(c);
        card.applyTheme(theme);
        card.setPadding(dpad(18), dpad(18), dpad(18), dpad(16));

        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.medium(c, "软件更新", 15.5f, theme.textPrimary);
        head.addView(title, new LinearLayout.LayoutParams(0, WC, 1f));
        TextView ver = Ui.text(c, "v" + currentVersionName() + " · " + currentVersionCode(), 12f, theme.textTertiary);
        head.addView(ver, new LinearLayout.LayoutParams(WC, WC));
        card.addView(head, new LinearLayout.LayoutParams(MP, WC));

        tvUpdateStatus = Ui.text(c, "启动时自动检查更新；下载优先使用国内镜像，失败自动切换线路。", 12f, theme.textSecondary);
        card.addView(tvUpdateStatus, llp(MP, WC, 8f));

        tvUpdateNotes = Ui.text(c, "", 11.5f, theme.textSecondary);
        tvUpdateNotes.setPadding(dpad(10), dpad(8), dpad(10), dpad(8));
        tvUpdateNotes.setBackground(Ui.round(theme.fieldBg, Theme.dpf(c, 12f)));
        tvUpdateNotes.setMaxLines(6);
        tvUpdateNotes.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvUpdateNotes.setVisibility(View.GONE);
        card.addView(tvUpdateNotes, llp(MP, WC, 10f));

        LinearLayout progWrap = new LinearLayout(c);
        progWrap.setOrientation(LinearLayout.VERTICAL);
        progWrap.setVisibility(View.GONE);
        updateProgress = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        updateProgress.setMax(100);
        updateProgress.setProgressTintList(ColorStateList.valueOf(theme.accent));
        updateProgress.setProgressBackgroundTintList(ColorStateList.valueOf(theme.trackOff));
        progWrap.addView(updateProgress, new LinearLayout.LayoutParams(MP, dpad(6)));
        tvUpdateSource = Ui.text(c, "", 10.5f, theme.textTertiary);
        progWrap.addView(tvUpdateSource, llp(WC, WC, 4f));
        updateProgressWrap = progWrap;
        card.addView(progWrap, llp(MP, WC, 10f));

        btnUpdateAction = new TextView(c);
        btnUpdateAction.setGravity(Gravity.CENTER);
        btnUpdateAction.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        btnUpdateAction.setTypeface(Theme.MEDIUM);
        btnUpdateAction.setTextColor(theme.onAccent);
        btnUpdateAction.setPadding(dpad(8), dpad(13), dpad(8), dpad(13));
        btnUpdateAction.setText("检查更新");
        btnUpdateAction.setEnabled(true);
        btnUpdateAction.setBackground(updateBtnBg(true));
        btnUpdateAction.setOnClickListener(v -> onUpdateAction());
        card.addView(btnUpdateAction, llp(MP, WC, 14f));

        btnUpdateLink = Ui.medium(c, "GitHub 开源主页  ›", 12.5f, theme.accentText);
        btnUpdateLink.setGravity(Gravity.CENTER);
        btnUpdateLink.setPadding(0, dpad(11), 0, 0);
        btnUpdateLink.setBackground(Ui.ripple(theme.ripple, Theme.dpf(c, 8f)));
        btnUpdateLink.setOnClickListener(v -> openUrl(UpdateManager.REPO_URL));
        card.addView(btnUpdateLink, llp(MP, WC, 2f));

        content.addView(card, llp(MP, WC, 14f));
        enter(card, 440);
    }

    private void buildDisclaimer() {
        final Context c = this;
        GlassCardView card = new GlassCardView(c);
        card.applyTheme(theme);
        card.setPadding(dpad(18), dpad(18), dpad(18), dpad(16));

        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.medium(c, "免责声明", 15.5f, theme.textPrimary);
        head.addView(title, new LinearLayout.LayoutParams(0, WC, 1f));
        TextView tag = Ui.text(c, "请务必阅读", 11.5f, theme.warningText);
        head.addView(tag, new LinearLayout.LayoutParams(WC, WC));
        card.addView(head, new LinearLayout.LayoutParams(MP, WC));

        TextView body = Ui.text(c, DISCLAIMER_TEXT, 11.5f, theme.textSecondary);
        body.setLineSpacing(dpad(3), 1f);
        card.addView(body, llp(MP, WC, 8f));

        TextView lic = Ui.text(c, "开源协议：MIT License · 源码公开，欢迎 Issue / PR（请勿用于商业转售或违法用途）", 11f, theme.textTertiary);
        card.addView(lic, llp(MP, WC, 10f));

        content.addView(card, llp(MP, WC, 14f));
        enter(card, 470);
    }

    private void checkDisclaimer() {
        SharedPreferences sp = getSharedPreferences(UPDATE_SP, MODE_PRIVATE);
        if (sp.getBoolean("disclaimer_ok", false)) return;
        new AlertDialog.Builder(this)
                .setTitle("免责声明")
                .setMessage(DISCLAIMER_SUMMARY)
                .setCancelable(false)
                .setPositiveButton("我已阅读并同意", (d, w) -> sp.edit().putBoolean("disclaimer_ok", true).apply())
                .setNegativeButton("不同意并退出", (d, w) -> finishAffinity())
                .show();
    }

    private void maybeAutoCheckUpdate() {
        try {
            SharedPreferences sp = getSharedPreferences(UPDATE_SP, MODE_PRIVATE);
            long last = sp.getLong("last_check", 0L);
            if (last > 0 && System.currentTimeMillis() - last < 6 * 60 * 60 * 1000L) {
                // 6 小时内已检查过，保留上次状态文案
                if (pendingUpdate == null) {
                    setUpdateStatus("已开启自动检查（每 6 小时检查一次，也可手动点击检查）", theme.textSecondary);
                }
                return;
            }
            checkUpdate(false);
        } catch (Throwable ignored) {
        }
    }

    private void onUpdateAction() {
        if (updateBusy) return;
        if (downloadedApk != null && downloadedApk.exists()) {
            installDownloaded();
            return;
        }
        if (pendingUpdate != null && pendingUpdate.isNewerThan(currentVersionCode())) {
            startDownload(pendingUpdate);
            return;
        }
        checkUpdate(true);
    }

    private void checkUpdate(boolean manual) {
        if (updateBusy) return;
        updateBusy = true;
        setUpdateStatus("正在检查更新…（GitHub Releases / 国内镜像）", theme.textSecondary);
        setUpdateButton("检查中…", false);
        try {
            getSharedPreferences(UPDATE_SP, MODE_PRIVATE).edit()
                    .putLong("last_check", System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {
        }
        UpdateManager.checkAsync((info, error) -> ui.post(() -> {
            if (isFinishing()) return;
            updateBusy = false;
            if (info == null) {
                setUpdateStatus((manual ? "检查更新失败：" : "自动检查失败：")
                        + (error == null ? "网络错误" : error) + " · 点击下方按钮重试", theme.warningText);
                setUpdateButton("重试检查", true);
                if (manual) toast("检查更新失败，请检查网络后重试");
                return;
            }
            if (info.isNewerThan(currentVersionCode())) {
                pendingUpdate = info;
                downloadedApk = null;
                tvUpdateNotes.setVisibility(View.VISIBLE);
                String notes = info.notes == null ? "" : info.notes.trim();
                if (notes.length() > 420) notes = notes.substring(0, 420) + "…";
                String sizeTxt = info.size > 0
                        ? String.format(Locale.US, "  ·  %.2f MB", info.size / 1048576.0) : "";
                tvUpdateNotes.setText("发现新版本 v" + info.versionName + "（当前 v" + currentVersionName() + "）" + sizeTxt
                        + (notes.isEmpty() ? "" : "\n" + notes));
                setUpdateStatus("发现新版本 v" + info.versionName + " · 更新源：" + info.metaSource, theme.accentText);
                setUpdateButton("下载更新 v" + info.versionName, true);
                if (!manual) maybePromptUpdateDialog(info);
                else toast("发现新版本 v" + info.versionName);
            } else {
                pendingUpdate = null;
                downloadedApk = null;
                tvUpdateNotes.setVisibility(View.GONE);
                setUpdateStatus("当前已是最新版本 v" + currentVersionName() + " · 更新源：" + info.metaSource, theme.successText);
                setUpdateButton("重新检查", true);
                if (manual) toast("当前已是最新版本");
            }
        }));
    }

    private void maybePromptUpdateDialog(UpdateManager.UpdateInfo info) {
        try {
            SharedPreferences sp = getSharedPreferences(UPDATE_SP, MODE_PRIVATE);
            if (sp.getInt("prompted_code", 0) >= info.versionCode) return;
            sp.edit().putInt("prompted_code", info.versionCode).apply();
            String notes = info.notes == null ? "" : info.notes.trim();
            new AlertDialog.Builder(this)
                    .setTitle("发现新版本 v" + info.versionName)
                    .setMessage((notes.isEmpty() ? "" : notes + "\n\n") + "是否立即下载并安装更新？\n（优先使用国内镜像，失败自动切换线路）")
                    .setPositiveButton("立即下载", (d, w) -> startDownload(info))
                    .setNegativeButton("稍后", null)
                    .show();
        } catch (Throwable ignored) {
        }
    }

    private void startDownload(final UpdateManager.UpdateInfo info) {
        if (updateBusy) return;
        updateBusy = true;
        downloadedApk = null;
        downloadToken++;
        final int token = downloadToken;
        updateProgressWrap.setVisibility(View.VISIBLE);
        updateProgress.setProgress(0);
        tvUpdateSource.setText("准备下载…（按顺序尝试国内镜像线路）");
        setUpdateStatus("正在下载 v" + info.versionName + "…", theme.accentText);
        setUpdateButton("下载中…", false);

        new Thread(() -> {
            UpdateManager.DownloadResult r = UpdateManager.download(info, this, (progress, done, total, source) -> ui.post(() -> {
                if (token != downloadToken || isFinishing()) return;
                if (progress >= 0) updateProgress.setProgress(progress);
                String size = total > 0
                        ? String.format(Locale.US, "%.2f / %.2f MB", done / 1048576.0, total / 1048576.0)
                        : String.format(Locale.US, "%.2f MB", done / 1048576.0);
                tvUpdateSource.setText(source + "  ·  " + size + (progress >= 0 ? "  ·  " + progress + "%" : ""));
                if (progress >= 0) setUpdateButton("下载中 " + progress + "%", false);
            }));
            ui.post(() -> {
                if (isFinishing() || token != downloadToken) return;
                updateBusy = false;
                updateProgressWrap.setVisibility(View.GONE);
                if (r.ok && r.file != null && r.file.exists()) {
                    downloadedApk = r.file;
                    downloadedSource = r.source;
                    setUpdateStatus("下载完成（" + r.source + "）· SHA-256 校验通过", theme.successText);
                    setUpdateButton("安装更新 v" + info.versionName, true);
                    toast("下载完成，正在打开安装器…");
                    installDownloaded();
                } else {
                    setUpdateStatus("下载失败：" + r.error + "（已自动尝试全部线路）· 点击重试", theme.warningText);
                    setUpdateButton("重试下载 v" + info.versionName, true);
                    toast("下载失败：" + r.error);
                }
            });
        }, "bypass-update-dl").start();
    }

    private void installDownloaded() {
        File f = downloadedApk;
        if (f == null || !f.exists()) {
            downloadedApk = null;
            setUpdateStatus("安装包不存在，请重新下载", theme.warningText);
            setUpdateButton(pendingUpdate != null ? "下载更新 v" + pendingUpdate.versionName : "检查更新", true);
            return;
        }
        if (!UpdateManager.canInstall(this)) {
            toast("请允许「安装未知应用」，授权后返回再点安装");
            setUpdateStatus("需要授予「安装未知应用」权限，授权后返回点击「安装更新」", theme.warningText);
            try {
                Intent it = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(it);
            } catch (Throwable ignored) {
                toast("请到系统设置中允许本应用安装未知应用");
            }
            return;
        }
        try {
            Uri uri = ApkProvider.uriFor(f);
            Intent it = new Intent(Intent.ACTION_VIEW);
            it.setDataAndType(uri, "application/vnd.android.package-archive");
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
            setUpdateStatus("已打开系统安装器，请按提示完成更新", theme.accentText);
            setUpdateButton("安装更新", true);
        } catch (Throwable t) {
            toast("无法打开系统安装器：" + t.getMessage());
        }
    }

    private void openUrl(String url) {
        try {
            Intent it = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
        } catch (Throwable t) {
            toast("无法打开浏览器：" + url);
        }
    }

    private void buildFooter() {
        final Context c = this;
        TextView foot = Ui.text(c,
                "旁路供电时，适配器直接为系统供电，电池脱离充放电回路，边玩边充也不易发热。\n\n"
                        + "仅在有线充电时生效；拔掉电源或熄屏后会自动恢复正常充电。"
                        + "功率为正代表流入电池，是否生效以绝对值判断。",
                11.5f, theme.textTertiary);
        foot.setLineSpacing(dpad(3), 1f);
        LinearLayout.LayoutParams lp = llp(MP, WC, 18f);
        lp.leftMargin = dpad(6);
        lp.rightMargin = dpad(6);
        content.addView(foot, lp);
        enter(foot, 450);

        TextView sign = Ui.text(c, "BypassCharge · 本机直控 · MIT License · 开源", 10.5f,
                Theme.alpha(theme.textTertiary, 0.7f));
        sign.setGravity(Gravity.CENTER);
        content.addView(sign, llp(MP, WC, 16f));
        enter(sign, 480);
    }

    private LinearLayout settingRow(Context c, String title, String subtitle) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dpad(13), 0, dpad(13));

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t1 = Ui.medium(c, title, 15.5f, theme.textPrimary);
        texts.addView(t1, new LinearLayout.LayoutParams(WC, WC));
        TextView t2 = Ui.text(c, subtitle, 12f, theme.textSecondary);
        texts.addView(t2, llp(WC, WC, 3f));

        row.addView(texts, new LinearLayout.LayoutParams(0, WC, 1f));
        return row;
    }

    private LinearLayout.LayoutParams switchLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dpad(52), dpad(32));
        p.leftMargin = dpad(10);
        return p;
    }

    private static int thresholdIndex(int value) {
        for (int i = 0; i < THRESHOLDS.length; i++) {
            if (THRESHOLDS[i] == value) return i;
        }
        return 2; // 默认 60%
    }
}
