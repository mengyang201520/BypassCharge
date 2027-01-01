package com.bypasscharge.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;

/**
 * 大圆角卡片容器（垂直排列）。
 *
 * <p>浅色：白→微灰的纵向渐变 + 1dp 细描边 + 柔和 elevation 投影；
 * 深色：深灰蓝渐变 + 带冷蓝微光的描边，不投射阴影。
 */
public class GlassCardView extends LinearLayout {

    private final float radiusDp;
    private final float strokeDp;
    private boolean entered;

    public GlassCardView(Context c) {
        this(c, 26f);
    }

    public GlassCardView(Context c, float radiusDp) {
        super(c);
        this.radiusDp = radiusDp;
        this.strokeDp = 1f;
        setOrientation(VERTICAL);
        setClipToPadding(false);
        setClipChildren(true);
    }

    public void applyTheme(Theme t) {
        float r = Theme.dpf(getContext(), radiusDp);
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{t.cardTop, t.cardBottom});
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(r);
        d.setStroke(Math.max(1, Theme.dp(getContext(), strokeDp)), t.cardStroke);
        setBackground(d);
        setElevation(Theme.dpf(getContext(), t.cardElevationDp));
    }

    /** 入场动画：淡入 + 轻微上移（stagger 由调用方通过 delayMs 控制）。 */
    public void playEnter(int delayMs, float fromYdp) {
        if (entered) return;
        entered = true;
        setAlpha(0f);
        setTranslationY(Theme.dpf(getContext(), fromYdp));
        animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(delayMs)
                .setDuration(480)
                .setInterpolator(new PathInterpolator(0.2f, 0.85f, 0.15f, 1f))
                .start();
    }

    /** 给卡片内部的标题 / 说明文字做"延迟跟进"的入场。 */
    public static void fadeUp(View v, int delayMs) {
        v.setAlpha(0f);
        v.setTranslationY(Theme.dpf(v.getContext(), 8f));
        v.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(delayMs)
                .setDuration(420)
                .setInterpolator(new PathInterpolator(0.2f, 0.85f, 0.15f, 1f))
                .start();
    }
}
