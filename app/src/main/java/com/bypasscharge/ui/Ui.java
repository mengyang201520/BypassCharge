package com.bypasscharge.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 小型控件工厂：所有 View 都用代码创建（工程不使用 XML 布局 / AndroidX），
 * 这里收口常用的构造细节，让 MainActivity 保持可读。
 */
public final class Ui {

    private Ui() {
    }

    /** 紧凑行高的正文（关闭 includeFontPadding，更接近 iOS / HarmonyOS 的排版观感）。 */
    public static TextView text(Context c, CharSequence s, float spSize, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, spSize);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setLineSpacing(Theme.dpf(c, 3f), 1f);
        return t;
    }

    public static TextView medium(Context c, CharSequence s, float spSize, int color) {
        TextView t = text(c, s, spSize, color);
        t.setTypeface(Theme.MEDIUM);
        return t;
    }

    public static GradientDrawable round(int fill, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(radiusPx);
        return g;
    }

    public static GradientDrawable roundStroke(int fill, int stroke, float strokePx, float radiusPx) {
        GradientDrawable g = round(fill, radiusPx);
        g.setStroke(Math.max(1, Math.round(strokePx)), stroke);
        return g;
    }

    /** 圆角裁剪的水波纹（API 23+ 的 View#setForeground / setBackground 都可用）。 */
    public static RippleDrawable ripple(int color, float radiusPx) {
        GradientDrawable mask = round(0xFFFFFFFF, radiusPx);
        return new RippleDrawable(ColorStateList.valueOf(color), null, mask);
    }

    /** 顶层容器用的淡出遮罩（自上而下由不透明渐变到透明）。 */
    public static Drawable verticalFade(int color) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{color, Theme.alpha(color, 0f)});
        g.setShape(GradientDrawable.RECTANGLE);
        return g;
    }

    public static View space(Context c, float dp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(Theme.dpf(c, dp))));
        return v;
    }

    public static View divider(Context c, int color) {
        View v = new View(c);
        v.setBackgroundColor(color);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Theme.dp(c, 1f)));
        v.setLayoutParams(lp);
        return v;
    }

    public static LinearLayout linear(Context c, int orientation) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(orientation);
        return l;
    }

    public static Typeface typeface(int style) {
        if (style == 1) return Theme.MEDIUM;
        if (style == 2) return Theme.MONO;
        return Theme.REGULAR;
    }

    public static ColorDrawable transparent() {
        return new ColorDrawable(0x00000000);
    }
}
