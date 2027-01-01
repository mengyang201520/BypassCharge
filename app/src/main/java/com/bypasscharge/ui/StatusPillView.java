package com.bypasscharge.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;

/**
 * 顶部状态胶囊：呼吸光点 + 文案 + 半透明底色。
 *
 * <p>旁路激活时（pulse = true）光点会做一圈扩散的呼吸动画，其它状态是静态点。
 * 动画在不可见 / 脱离窗口时自动停止。
 */
public class StatusPillView extends View {

    private static final float HEIGHT_DP = 30f;
    private static final float HPAD_DP = 12f;
    private static final float DOT_DP = 7.5f;
    private static final float GAP_DP = 7f;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private String text = "读取中";
    private int fg = 0xFF94A2B6;
    private int bg = 0x14000000;
    private boolean wantPulse;
    private float pulseT;
    private ValueAnimator pulseAnim;
    private Theme theme;

    private float hpad, dotD, gap, pillH, radius, dotCx, textX, textBase;
    private boolean hostResumed = true;

    public StatusPillView(Context c) {
        super(c);
        textPaint.setTextSize(Theme.sp(c, 12f));
        textPaint.setTypeface(Theme.MEDIUM);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setLetterSpacing(0.01f);
    }

    public void setTheme(Theme t) {
        theme = t;
        invalidate();
    }

    public void setContent(String label, int fgColor, int bgColor, boolean pulse) {
        boolean changed = false;
        if (label != null && !label.equals(text)) {
            text = label;
            changed = true;
        }
        if (fg != fgColor) {
            fg = fgColor;
            changed = true;
        }
        if (bg != bgColor) {
            bg = bgColor;
            changed = true;
        }
        if (changed) requestLayout(); // 文案宽度变了 → 重新测量
        if (wantPulse != pulse) {
            wantPulse = pulse;
            syncPulse();
        }
        invalidate();
    }

    // ------------------------------------------------------------ 呼吸动画

    /** 宿主 onResume：恢复呼吸动画。 */
    public void onHostResume() {
        if (hostResumed) return;
        hostResumed = true;
        syncPulse();
    }

    /** 宿主 onPause：停掉呼吸动画。 */
    public void onHostPause() {
        hostResumed = false;
        syncPulse();
    }

    private void syncPulse() {
        boolean run = wantPulse && hostResumed
                && isAttachedToWindow() && getVisibility() == VISIBLE && isShown();
        if (run) {
            if (pulseAnim == null) {
                pulseAnim = ValueAnimator.ofFloat(0f, 1f);
                pulseAnim.setDuration(1700);
                pulseAnim.setRepeatCount(ValueAnimator.INFINITE);
                pulseAnim.setRepeatMode(ValueAnimator.REVERSE);
                pulseAnim.setInterpolator(new AccelerateDecelerateInterpolator());
                pulseAnim.addUpdateListener(a -> {
                    pulseT = (Float) a.getAnimatedValue();
                    invalidate();
                });
            }
            if (!pulseAnim.isStarted()) pulseAnim.start();
        } else {
            if (pulseAnim != null) {
                pulseAnim.cancel();
                pulseAnim = null;
            }
            if (pulseT != 0f) {
                pulseT = 0f;
                invalidate();
            }
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncPulse();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (pulseAnim != null) {
            pulseAnim.cancel();
            pulseAnim = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        syncPulse();
    }

    // ------------------------------------------------------------ 测量 / 绘制

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        Context c = getContext();
        hpad = Theme.dpf(c, HPAD_DP);
        dotD = Theme.dpf(c, DOT_DP);
        gap = Theme.dpf(c, GAP_DP);
        pillH = Theme.dpf(c, HEIGHT_DP);

        float textW = textPaint.measureText(text);
        int wantW = (int) Math.ceil(hpad * 2f + dotD + gap + textW);
        int wantH = Math.round(pillH);
        setMeasuredDimension(resolveSize(wantW, widthMeasureSpec),
                resolveSize(wantH, heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        radius = h * 0.5f;
        dotCx = hpad + dotD * 0.5f;
        textX = hpad + dotD + gap;
        textBase = h * 0.5f + (-textPaint.ascent()) * 0.355f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        if (w == 0 || h == 0) return;

        bgPaint.setColor(bg);
        rect.set(0f, 0f, w, h);
        canvas.drawRoundRect(rect, radius, radius, bgPaint);

        final float cy = h * 0.5f;
        final float dotR = dotD * 0.5f;

        // 呼吸光点：一圈向外扩散并淡出的柔光
        if (wantPulse) {
            float p = 0.25f + 0.75f * pulseT;
            dotPaint.setColor(Theme.alpha(fg, (1f - p) * 0.42f + 0.06f));
            canvas.drawCircle(dotCx, cy, dotR * (1f + 1.5f * p), dotPaint);
        }

        dotPaint.setColor(fg);
        canvas.drawCircle(dotCx, cy, dotR, dotPaint);

        textPaint.setColor(fg);
        canvas.drawText(text, textX, textBase, textPaint);
    }
}
