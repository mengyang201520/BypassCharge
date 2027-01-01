package com.bypasscharge.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;

/**
 * 分段控件（阈值 20% / 40% / 60% / 80%）：胶囊凹槽 + 平滑滑动的选中块。
 *
 * <p>选中块用 PathInterpolator（iOS 风格的 fast-out-slow-in）从旧位置滑到新位置，
 * 同时逐帧插值每个选项的文字颜色：离选中块越近越深。
 */
public class SegmentedControlView extends View {

    public interface OnChangeListener {
        void onChanged(int index);
    }

    private static final float HEIGHT_DP = 44f;
    private static final float PAD_DP = 3f;
    private static final float GAP_DP = 2f;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private String[] options = new String[]{"20%", "40%", "60%", "80%"};
    private int selected = 0;
    private float pos = 0f;
    private boolean pressed;
    private Theme theme;
    private OnChangeListener listener;
    private ValueAnimator anim;

    private float pad, gap, cellW, radius, textBase;

    public SegmentedControlView(Context c) {
        super(c);
        setClickable(true);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(Theme.sp(c, 13f));
        textPaint.setTypeface(Theme.MEDIUM);
        textPaint.setLetterSpacing(0.01f);
    }

    // ------------------------------------------------------------ API

    public void setTheme(Theme t) {
        theme = t;
        invalidate();
    }

    public void setOptions(String[] opts) {
        if (opts == null || opts.length == 0) return;
        options = opts;
        if (selected >= opts.length) selected = opts.length - 1;
        invalidate();
    }

    public int getSelectedIndex() {
        return selected;
    }

    public void setOnChangeListener(OnChangeListener l) {
        listener = l;
    }

    public void setSelectedIndex(int index, boolean animate) {
        if (index < 0 || index >= options.length) return;
        if (index == selected) {
            if (!animate) {
                pos = index;
                invalidate();
            }
            return;
        }
        selected = index;
        if (!animate) {
            if (anim != null) {
                anim.cancel();
                anim = null;
            }
            pos = index;
            invalidate();
            return;
        }
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(pos, index);
        anim.setDuration(280);
        anim.setInterpolator(new PathInterpolator(0.2f, 0.9f, 0.12f, 1f));
        anim.addUpdateListener(a -> {
            pos = (Float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        super.onDetachedFromWindow();
    }

    // ------------------------------------------------------------ 测量

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int wantH = Theme.dp(getContext(), HEIGHT_DP);
        int wantW = Theme.dp(getContext(), 280f);
        setMeasuredDimension(resolveSize(wantW, widthMeasureSpec),
                resolveSize(wantH, heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        pad = Theme.dpf(getContext(), PAD_DP);
        gap = Theme.dpf(getContext(), GAP_DP);
        cellW = (w - pad * 2f) / options.length;
        radius = h * 0.5f;
        textBase = h * 0.5f + (-textPaint.ascent()) * 0.355f;
        thumbShadowPaint.setColor(theme != null && theme.dark ? 0x55000000 : 0x171B2B45);
    }

    // ------------------------------------------------------------ 触摸

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = true;
                invalidate();
                return true;
            case MotionEvent.ACTION_UP: {
                pressed = false;
                invalidate();
                if (e.getX() >= 0 && e.getX() <= getWidth()) {
                    int idx = (int) ((e.getX() - pad) / cellW);
                    if (idx < 0) idx = 0;
                    if (idx >= options.length) idx = options.length - 1;
                    if (idx != selected) {
                        setSelectedIndex(idx, true);
                        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                        if (listener != null) listener.onChanged(idx);
                    } else {
                        performClick();
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                pressed = false;
                invalidate();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    // ------------------------------------------------------------ 绘制

    @Override
    protected void onDraw(Canvas canvas) {
        final Theme t = theme;
        final int w = getWidth();
        final int h = getHeight();
        if (t == null || w == 0 || h == 0) return;

        // 凹槽
        trackPaint.setColor(t.segTrack);
        rect.set(0f, 0f, w, h);
        canvas.drawRoundRect(rect, radius, radius, trackPaint);

        // 选中块
        final float left = pad + cellW * pos + gap;
        final float right = pad + cellW * (pos + 1f) - gap;
        final float top = pad;
        final float bottom = h - pad;
        final float br = (bottom - top) * 0.5f;

        float shadowOff = pressed ? 0f : Math.max(1f, h * 0.03f);
        thumbShadowPaint.setAlpha(pressed ? 0 : 255);
        rect.set(left, top + shadowOff, right, bottom + shadowOff);
        canvas.drawRoundRect(rect, br, br, thumbShadowPaint);

        thumbPaint.setColor(t.segThumb);
        rect.set(left, top, right, bottom);
        canvas.drawRoundRect(rect, br, br, thumbPaint);

        // 文字：离选中块越近颜色越深
        for (int i = 0; i < options.length; i++) {
            float d = Math.abs(i - pos);
            float f = 1f - Math.min(1f, d);
            int color = Theme.mix(t.textSecondary, t.textPrimary, f);
            if (pressed && i == nearestIndex()) {
                color = Theme.mix(color, t.textPrimary, 0.2f);
            }
            textPaint.setColor(color);
            float x = pad + cellW * (i + 0.5f);
            canvas.drawText(options[i], x, textBase, textPaint);
        }
    }

    private int nearestIndex() {
        int i = Math.round(pos);
        return Math.max(0, Math.min(options.length - 1, i));
    }
}
