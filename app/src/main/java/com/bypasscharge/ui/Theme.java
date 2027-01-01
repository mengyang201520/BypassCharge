package com.bypasscharge.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.TypedValue;

/**
 * 设计令牌（design tokens）集中管理。
 *
 * <p>一套代码同时服务两种外观：
 * <ul>
 *   <li>浅色：柔和冷白渐变底 + 纯白卡片 + 细描边 + 柔和投影</li>
 *   <li>深色：近黑蓝渐变底 + 深灰蓝卡片 + 微光描边</li>
 * </ul>
 * 所有自定义控件只从这里取色，改主题只需要改这一个文件。
 */
public final class Theme {

    public final boolean dark;

    // ---- 背景 ----
    public final int bgTop, bgMid, bgBottom;
    public final int blob1, blob2;

    // ---- 卡片 ----
    public final int cardTop, cardBottom, cardStroke;
    public final float cardElevationDp;

    // ---- 文字 ----
    public final int textPrimary, textSecondary, textTertiary;
    /** 始终画在品牌色上的文字（白）。 */
    public final int onAccent;

    // ---- 品牌色 ----
    public final int accent, accent2, accent3;
    public final int accentSoft, accentText;

    // ---- 语义色 ----
    public final int success, warning, successText, warningText;

    // ---- 控件 ----
    public final int trackOff, thumb, divider, ripple;
    public final int ringTrack;
    public final int fieldBg, fieldStroke;
    public final int segTrack, segThumb;

    // ---- 数据着色 ----
    public final int metricAdapter, metricSystem, metricBatteryCharge, metricBatteryIdle;

    // ---- 主按钮渐变（三个停靠色） ----
    public final int[] btnOn, btnOff, btnDisabled;

    public Theme(boolean dark) {
        this.dark = dark;
        this.onAccent = 0xFFFFFFFF;

        if (!dark) {
            // ---------- 浅色 ----------
            bgTop = 0xFFF6F9FE;
            bgMid = 0xFFEFF4FB;
            bgBottom = 0xFFE8EFF9;
            blob1 = 0x1F3E9BFF;
            blob2 = 0x1822D3EE;

            cardTop = 0xFFFFFFFF;
            cardBottom = 0xFFFBFCFE;
            cardStroke = 0x14203F6B;
            cardElevationDp = 9f;

            textPrimary = 0xFF0D1526;
            textSecondary = 0xFF5C6B82;
            textTertiary = 0xFF94A2B6;

            accent = 0xFF0A59F7;
            accent2 = 0xFF3E9BFF;
            accent3 = 0xFF22D3EE;
            accentSoft = 0x140A59F7;
            accentText = 0xFF0A59F7;

            success = 0xFF10B981;
            warning = 0xFFF59E0B;
            successText = 0xFF0C8A63;
            warningText = 0xFFB45309;

            trackOff = 0xFFE3E9F2;
            thumb = 0xFFFFFFFF;
            divider = 0x121B2B45;
            ripple = 0x1F0A59F7;
            ringTrack = 0xFFE6ECF6;

            fieldBg = 0xFFF3F6FB;
            fieldStroke = 0x1A203F6B;

            segTrack = 0xFFE7EDF6;
            segThumb = 0xFFFFFFFF;

            metricAdapter = 0xFF0A7CFF;
            metricSystem = 0xFF8B5CF6;
            metricBatteryCharge = 0xFFF97316;
            metricBatteryIdle = 0xFF10B981;

            btnOn = new int[]{0xFF0A59F7, 0xFF2E86FF, 0xFF22D3EE};
            btnOff = new int[]{0xFF0D9488, 0xFF10B981, 0xFF34D399};
            btnDisabled = new int[]{0xFFA9B6C8, 0xFFBFC9D8, 0xFFB4C0D0};
        } else {
            // ---------- 深色 ----------
            bgTop = 0xFF06090F;
            bgMid = 0xFF0A111C;
            bgBottom = 0xFF0B1524;
            blob1 = 0x2E1B6BFF;
            blob2 = 0x1F0EA5C4;

            cardTop = 0xFF161E2B;
            cardBottom = 0xFF121A26;
            cardStroke = 0x2693C5FF;
            cardElevationDp = 0f;

            textPrimary = 0xFFF3F7FD;
            textSecondary = 0xFF95A5BC;
            textTertiary = 0xFF63738A;

            accent = 0xFF3E9BFF;
            accent2 = 0xFF5CC2FF;
            accent3 = 0xFF22D3EE;
            accentSoft = 0x263E9BFF;
            accentText = 0xFF6BB8FF;

            success = 0xFF34D399;
            warning = 0xFFFBBF24;
            successText = 0xFF34D399;
            warningText = 0xFFFBBF24;

            trackOff = 0xFF232D3D;
            thumb = 0xFFF3F7FD;
            divider = 0x14FFFFFF;
            ripple = 0x2E3E9BFF;
            ringTrack = 0xFF1C2635;

            fieldBg = 0xFF1B2534;
            fieldStroke = 0x26FFFFFF;

            segTrack = 0xFF19222F;
            segThumb = 0xFF2A3648;

            metricAdapter = 0xFF4DA8FF;
            metricSystem = 0xFFA78BFA;
            metricBatteryCharge = 0xFFFB923C;
            metricBatteryIdle = 0xFF34D399;

            btnOn = new int[]{0xFF1E7BFF, 0xFF3E9BFF, 0xFF22D3EE};
            btnOff = new int[]{0xFF0FA98C, 0xFF14C79B, 0xFF4ADE80};
            btnDisabled = new int[]{0xFF2C3748, 0xFF334155, 0xFF2F3B4D};
        }
    }

    // ---------------------------------------------------------------- 工厂

    public static boolean isNight(Context c) {
        int mode = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    public static Theme of(Context c) {
        return new Theme(isNight(c));
    }

    // ---------------------------------------------------------------- 单位

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static float dpf(Context c, float v) {
        return v * c.getResources().getDisplayMetrics().density;
    }

    public static float sp(Context c, float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v,
                c.getResources().getDisplayMetrics());
    }

    // ---------------------------------------------------------------- 颜色工具

    public static int alpha(int color, float a) {
        int ai = Math.round(Math.max(0f, Math.min(1f, a)) * 255f);
        return (color & 0x00FFFFFF) | (ai << 24);
    }

    /** 手动线性插值：比 ArgbEvaluator 少一次装箱，可以在 onDraw / 动画帧里放心用。 */
    public static int mix(int c1, int c2, float t) {
        if (t <= 0f) return c1;
        if (t >= 1f) return c2;
        int a = (int) (Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * t + 0.5f);
        int r = (int) (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * t + 0.5f);
        int g = (int) (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * t + 0.5f);
        int b = (int) (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * t + 0.5f);
        return Color.argb(a, r, g, b);
    }

    // ---------------------------------------------------------------- 字体

    /** Medium 字重：中文会回退到系统 medium 字重，接近 iOS SF / 鸿蒙 HarmonyOS Sans 的气质。 */
    public static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static final Typeface REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
    public static final Typeface MONO = Typeface.create("monospace", Typeface.NORMAL);
}
