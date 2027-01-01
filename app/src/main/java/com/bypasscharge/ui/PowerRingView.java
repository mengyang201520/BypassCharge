package com.bypasscharge.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;

import com.bypasscharge.core.BypassController;

/**
 * 圆形电量 / 状态环。
 *
 * <ul>
 *   <li>底环：低对比度的轨道弧</li>
 *   <li>进度弧：蓝→青→薄荷的扫描渐变，圆头，随电量平滑推进</li>
 *   <li>激活态（旁路中）：外圈柔光做呼吸动画（1.9s 一循环，反向）</li>
 *   <li>中心：小标签 + 大号百分比 + 状态文案</li>
 * </ul>
 *
 * <p>性能：Shader 只在尺寸 / 主题 / 状态变化时重建，onDraw 内不分配对象；
 * 呼吸动画在视图不可见 / detach 时立刻取消，避免后台空转。
 */
public class PowerRingView extends View {

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint numPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pctPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint statusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();
    private final Matrix shaderMatrix = new Matrix();

    private Theme theme;
    private int state = BypassController.STATE_UNKNOWN;

    private float cx, cy;
    private float glowRadius;
    private float labelBase, numBase, statusBase;
    private float pctGap;

    private static final String LABEL = "电量";
    private String numStr = "--";
    private String statusStr = "读取中";
    private boolean showPercent = false;
    private float numW, pctW;

    /** 弧长进度：0..1。 */
    private float shownLevel = 0f;
    private int shownPercent = -1;
    private int targetPercent = -100;
    private ValueAnimator levelAnim;
    private ValueAnimator pulseAnim;
    private ValueAnimator arcFade;
    private float pulse = 0f;
    private float arcAlpha = 1f;
    private int glowMax = 0;
    /** 宿主（Activity）是否处于 onResume 状态；pause 时停掉呼吸动画。 */
    private boolean hostResumed = true;

    public PowerRingView(Context c) {
        super(c);
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);

        glowPaint.setStyle(Paint.Style.FILL);

        labelPaint.setTextSize(Theme.sp(c, 10f));
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setLetterSpacing(0.14f);

        numPaint.setTextSize(Theme.sp(c, 41f));
        numPaint.setTextAlign(Paint.Align.LEFT);
        numPaint.setTypeface(Theme.MEDIUM);

        pctPaint.setTextSize(Theme.sp(c, 17f));
        pctPaint.setTextAlign(Paint.Align.LEFT);
        pctPaint.setTypeface(Theme.MEDIUM);

        statusPaint.setTextSize(Theme.sp(c, 11.5f));
        statusPaint.setTextAlign(Paint.Align.CENTER);
        statusPaint.setTypeface(Theme.MEDIUM);
        statusPaint.setLetterSpacing(0.02f);
    }

    // ------------------------------------------------------------ 对外 API

    public void setTheme(Theme t) {
        this.theme = t;
        trackPaint.setColor(t.ringTrack);
        numPaint.setColor(t.textPrimary);
        pctPaint.setColor(t.textSecondary);
        labelPaint.setColor(t.textTertiary);
        statusPaint.setColor(t.textSecondary);
        rebuildShaders();
        updateNumber();
        invalidate();
    }

    public void setState(int st) {
        if (st == state) return;
        state = st;
        glowMax = st == BypassController.BYPASS ? 170 : (st == BypassController.NORMAL ? 40 : 0);
        rebuildShaders();
        startArcFade();
        syncPulse();
        invalidate();
    }

    /** 电量百分比：-1 表示未知（显示 --）。 */
    public void setLevel(int level) {
        if (level == targetPercent) return;
        targetPercent = level;

        if (levelAnim != null) {
            levelAnim.cancel();
            levelAnim = null;
        }
        if (level < 0) {
            shownLevel = 0f;
            shownPercent = -1;
            updateNumber();
            invalidate();
            return;
        }
        float target = Math.max(0f, Math.min(1f, level / 100f));
        if (shownPercent < 0) {
            // 之前是未知态：直接从 0 起跳，做一个"点亮"的入场
            shownLevel = 0f;
            shownPercent = 0;
            updateNumber();
        }
        levelAnim = ValueAnimator.ofFloat(shownLevel, target);
        levelAnim.setDuration(700);
        levelAnim.setInterpolator(new DecelerateInterpolator(1.6f));
        levelAnim.addUpdateListener(a -> {
            shownLevel = (Float) a.getAnimatedValue();
            int p = Math.round(shownLevel * 100f);
            if (p != shownPercent) {
                shownPercent = p;
                updateNumber();
            }
            invalidate();
        });
        levelAnim.start();
    }

    public void setStatus(String text, int color) {
        if (text == null) return;
        boolean changed = false;
        if (!text.equals(statusStr)) {
            statusStr = text;
            changed = true;
        }
        if (statusPaint.getColor() != color) {
            statusPaint.setColor(color);
            changed = true;
        }
        if (changed) invalidate();
    }

    // ------------------------------------------------------------ 生命周期

    /** 宿主 onResume：恢复呼吸动画。 */
    public void onHostResume() {
        if (hostResumed) return;
        hostResumed = true;
        syncPulse();
    }

    /** 宿主 onPause：停掉呼吸动画，后台不空转。 */
    public void onHostPause() {
        hostResumed = false;
        stopPulse();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncPulse();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopPulse();
        if (levelAnim != null) {
            levelAnim.cancel();
            levelAnim = null;
        }
        if (arcFade != null) {
            arcFade.cancel();
            arcFade = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) syncPulse();
        else stopPulse();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) syncPulse();
        else stopPulse();
    }

    private void syncPulse() {
        boolean want = hostResumed && state == BypassController.BYPASS
                && isAttachedToWindow() && getVisibility() == VISIBLE && isShown();
        if (want) {
            if (pulseAnim == null) {
                pulseAnim = ValueAnimator.ofFloat(0.28f, 1f);
                pulseAnim.setDuration(1900);
                pulseAnim.setRepeatCount(ValueAnimator.INFINITE);
                pulseAnim.setRepeatMode(ValueAnimator.REVERSE);
                pulseAnim.setInterpolator(new AccelerateDecelerateInterpolator());
                pulseAnim.addUpdateListener(a -> {
                    pulse = (Float) a.getAnimatedValue();
                    invalidate();
                });
            }
            if (!pulseAnim.isStarted()) pulseAnim.start();
        } else {
            stopPulse();
        }
    }

    private void stopPulse() {
        if (pulseAnim != null) {
            pulseAnim.cancel();
            pulseAnim = null;
        }
        if (pulse != 0f) {
            pulse = 0f;
            invalidate();
        }
    }

    private void startArcFade() {
        if (arcFade != null) {
            arcFade.cancel();
            arcFade = null;
        }
        arcAlpha = 0.35f;
        arcFade = ValueAnimator.ofFloat(0.35f, 1f);
        arcFade.setDuration(340);
        arcFade.setInterpolator(new DecelerateInterpolator());
        arcFade.addUpdateListener(a -> {
            arcAlpha = (Float) a.getAnimatedValue();
            invalidate();
        });
        arcFade.start();
    }

    // ------------------------------------------------------------ 绘制

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        final int min = Math.min(w, h);
        cx = w * 0.5f;
        cy = h * 0.5f;

        final float glowPad = min * 0.052f;
        final float stroke = min * 0.08f;
        final float radius = min * 0.5f - glowPad - stroke * 0.5f;
        glowRadius = min * 0.5f;

        trackPaint.setStrokeWidth(stroke);
        arcPaint.setStrokeWidth(stroke);
        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius);
        pctGap = Theme.dpf(getContext(), 2.5f);

        // 中心三行文字：用字形的视觉高度来排版，避免 FontMetrics 上下留白导致偏下
        final float labelH = -labelPaint.ascent() * 0.74f;
        final float numH = -numPaint.ascent() * 0.72f;
        final float statusH = -statusPaint.ascent() * 0.74f;
        final float gapA = Theme.dpf(getContext(), 5f);
        final float gapB = Theme.dpf(getContext(), 7f);
        final float total = labelH + numH + statusH + gapA + gapB;
        final float top = cy - total * 0.5f;

        labelBase = top + labelH;
        numBase = labelBase + gapA + numH;
        statusBase = numBase + gapB + statusH;

        rebuildShaders();
    }

    private void rebuildShaders() {
        final Theme t = theme;
        if (t == null || cx == 0f) return;

        final int c0, c1, c2, glowColor;
        if (state == BypassController.BYPASS) {
            c0 = 0xFF0A84FF;
            c1 = 0xFF22D3EE;
            c2 = 0xFF3EE6B0;
            glowColor = 0xFF22D3EE;
        } else if (state == BypassController.NORMAL) {
            c0 = t.accent;
            c1 = t.accent2;
            c2 = t.accent3;
            glowColor = t.accent;
        } else {
            c0 = t.dark ? 0xFF39465A : 0xFFC2CEDD;
            c1 = t.dark ? 0xFF4B5A72 : 0xFFD6DFEA;
            c2 = c1;
            glowColor = 0;
        }

        SweepGradient sg = new SweepGradient(cx, cy,
                new int[]{c0, c1, c2, c1, c0},
                new float[]{0f, 0.28f, 0.55f, 0.80f, 1f});
        shaderMatrix.setRotate(-90f, cx, cy);
        sg.setLocalMatrix(shaderMatrix);
        arcPaint.setShader(sg);

        if (glowColor != 0) {
            glowPaint.setShader(new RadialGradient(cx, cy, glowRadius,
                    new int[]{0x00000000, 0x00000000, glowColor, 0x00000000},
                    new float[]{0f, 0.70f, 0.87f, 1f},
                    Shader.TileMode.CLAMP));
        } else {
            glowPaint.setShader(null);
        }
    }

    private void updateNumber() {
        if (shownPercent < 0) {
            numStr = "--";
            showPercent = false;
            pctW = 0f;
        } else {
            numStr = String.valueOf(shownPercent);
            showPercent = true;
            pctW = pctPaint.measureText("%");
        }
        numW = numPaint.measureText(numStr);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        if (w == 0 || h == 0) return;

        // 1) 外发光
        if (glowPaint.getShader() != null && glowMax > 0) {
            float p;
            if (pulseAnim != null) p = pulse;
            else p = state == BypassController.BYPASS ? 0.52f : 0.75f;
            glowPaint.setAlpha((int) (glowMax * p));
            canvas.drawCircle(cx, cy, glowRadius, glowPaint);
        }

        // 2) 轨道
        canvas.drawArc(arcRect, -90f, 360f, false, trackPaint);

        // 3) 进度弧
        final float sweep = shownLevel * 360f;
        if (sweep > 0.6f) {
            arcPaint.setAlpha(Math.max(0, Math.min(255, Math.round(255f * arcAlpha))));
            canvas.drawArc(arcRect, -90f, sweep, false, arcPaint);
        }

        // 4) 文字
        canvas.drawText(LABEL, cx, labelBase, labelPaint);

        final float totalW = numW + (showPercent ? pctGap + pctW : 0f);
        final float startX = cx - totalW * 0.5f;
        canvas.drawText(numStr, startX, numBase, numPaint);
        if (showPercent) canvas.drawText("%", startX + numW + pctGap, numBase, pctPaint);

        canvas.drawText(statusStr, cx, statusBase, statusPaint);
    }
}
