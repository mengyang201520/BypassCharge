package com.bypasscharge.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/**
 * 页面背景：一层纵向底色渐变 + 两块柔光（右上蓝、左下青），
 * 做出类似 iOS 壁纸 / 鸿蒙"晨雾"的层次感，但不干扰前景可读性。
 *
 * <p>所有 Shader 在尺寸/主题变化时一次性构建，onDraw 零分配、零 new。
 */
public class AuroraBackgroundView extends View {

    private final Paint basePaint = new Paint();
    private final Paint blob1Paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blob2Paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Theme theme;
    private boolean built;

    public AuroraBackgroundView(Context c) {
        super(c);
        basePaint.setDither(true);
        blob1Paint.setDither(true);
        blob2Paint.setDither(true);
    }

    public void setTheme(Theme t) {
        if (theme == t) return;
        this.theme = t;
        build();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        built = false;
        build();
    }

    private void build() {
        final int w = getWidth();
        final int h = getHeight();
        final Theme t = theme;
        if (t == null || w <= 0 || h <= 0) return;
        final float big = Math.max(w, h);

        basePaint.setShader(new LinearGradient(0f, 0f, w * 0.18f, h,
                new int[]{t.bgTop, t.bgMid, t.bgBottom},
                new float[]{0f, 0.46f, 1f},
                Shader.TileMode.CLAMP));

        // 右上：冷蓝柔光
        float r1x = w * 0.92f;
        float r1y = -h * 0.01f;
        float r1 = big * 0.62f;
        blob1Paint.setShader(new RadialGradient(r1x, r1y, r1,
                new int[]{t.blob1, Theme.alpha(t.blob1, 0f)},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));

        // 左下：青色柔光，给底部一点空气感
        float r2x = w * 0.04f;
        float r2y = h * 0.86f;
        float r2 = big * 0.6f;
        blob2Paint.setShader(new RadialGradient(r2x, r2y, r2,
                new int[]{t.blob2, Theme.alpha(t.blob2, 0f)},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));

        built = true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        if (w == 0 || h == 0) return;
        if (!built) build();
        canvas.drawRect(0f, 0f, w, h, basePaint);
        if (blob1Paint.getShader() != null) canvas.drawRect(0f, 0f, w, h, blob1Paint);
        if (blob2Paint.getShader() != null) canvas.drawRect(0f, 0f, w, h, blob2Paint);
    }
}
