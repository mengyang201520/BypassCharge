package com.bypasscharge.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * 自绘开关：胶囊轨道 + 会"被挤压"的滑块。
 *
 * <ul>
 *   <li>轨道颜色随滑块位置实时插值（关=浅灰蓝 / 开=品牌蓝）</li>
 *   <li>滑块行程用 Overshoot 插值，带极轻的落位回弹</li>
 *   <li>按住时滑块横向变宽（iOS 式挤压手感），整控件轻微回弹</li>
 *   <li>滑块自带一层偏移阴影（不依赖 setShadowLayer，硬件加速下也有效）</li>
 * </ul>
 */
public class AnimatedSwitchView extends View {

    public interface OnChangeListener {
        void onCheckedChanged(boolean checked);
    }

    private static final float W_DP = 52f;
    private static final float H_DP = 32f;
    private static final float PAD_DP = 3f;
    private static final float STRETCH_DP = 5f;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private Theme theme;
    private OnChangeListener listener;

    private boolean checked;
    /** 0 = 关到位，1 = 开到位（可被 Overshoot 略微超过 1）。 */
    private float progress;
    private float press;      // 0..1 按压强度
    private ValueAnimator anim;
    private ValueAnimator pressAnim;

    private float w, h, pad, thumbSize, stretchMax, trackRadius, thumbRadius;

    public AnimatedSwitchView(Context c) {
        super(c);
        setClickable(true);
        setFocusable(true);
        thumbShadowPaint.setColor(0x33000000);
        thumbPaint.setColor(0xFFFFFFFF);
    }

    // ------------------------------------------------------------ API

    public void setTheme(Theme t) {
        theme = t;
        invalidate();
    }

    public void setOnChangeListener(OnChangeListener l) {
        listener = l;
    }

    public boolean isChecked() {
        return checked;
    }

    /** 程序设置选中态（不回调 listener）。 */
    public void setChecked(boolean value, boolean animate) {
        if (checked == value && anim == null) {
            progress = value ? 1f : 0f;
            invalidate();
            return;
        }
        checked = value;
        if (!animate) {
            cancelAnim();
            progress = value ? 1f : 0f;
            invalidate();
            return;
        }
        cancelAnim();
        anim = ValueAnimator.ofFloat(progress, value ? 1f : 0f);
        anim.setDuration(280);
        anim.setInterpolator(new OvershootInterpolator(1.6f));
        anim.addUpdateListener(a -> {
            progress = (Float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    private void toggle() {
        checked = !checked;
        cancelAnim();
        anim = ValueAnimator.ofFloat(progress, checked ? 1f : 0f);
        anim.setDuration(280);
        anim.setInterpolator(new OvershootInterpolator(1.6f));
        anim.addUpdateListener(a -> {
            progress = (Float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
        if (listener != null) listener.onCheckedChanged(checked);
    }

    private void cancelAnim() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
    }

    private void animatePress(float target) {
        if (pressAnim != null) pressAnim.cancel();
        pressAnim = ValueAnimator.ofFloat(press, target);
        pressAnim.setDuration(target > press ? 130 : 220);
        pressAnim.setInterpolator(new DecelerateInterpolator());
        pressAnim.addUpdateListener(a -> {
            press = (Float) a.getAnimatedValue();
            invalidate();
        });
        pressAnim.start();
    }

    // ------------------------------------------------------------ 测量

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        w = Theme.dpf(getContext(), W_DP);
        h = Theme.dpf(getContext(), H_DP);
        pad = Theme.dpf(getContext(), PAD_DP);
        setMeasuredDimension(
                resolveSize(Math.round(w), widthMeasureSpec),
                resolveSize(Math.round(h), heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldw, int oldh) {
        super.onSizeChanged(width, height, oldw, oldh);
        w = width;
        h = height;
        pad = Math.max(Theme.dpf(getContext(), PAD_DP), h * 0.09f);
        thumbSize = h - pad * 2f;
        thumbRadius = thumbSize * 0.5f;
        trackRadius = h * 0.5f;
        stretchMax = Theme.dpf(getContext(), STRETCH_DP);
        thumbShadowPaint.setColor(theme != null && theme.dark ? 0x66000000 : 0x2B1B2B45);
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelAnim();
        if (pressAnim != null) {
            pressAnim.cancel();
            pressAnim = null;
        }
        super.onDetachedFromWindow();
    }

    // ------------------------------------------------------------ 触摸

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                animatePress(1f);
                animate().cancel();
                animate().scaleX(0.96f).scaleY(0.96f).setDuration(110)
                        .setInterpolator(new DecelerateInterpolator()).start();
                return true;
            case MotionEvent.ACTION_MOVE:
                return true;
            case MotionEvent.ACTION_UP:
                animatePress(0f);
                animate().cancel();
                animate().scaleX(1f).scaleY(1f).setDuration(260)
                        .setInterpolator(new OvershootInterpolator(1.5f)).start();
                if (e.getX() >= 0 && e.getX() <= getWidth() && e.getY() >= 0 && e.getY() <= getHeight()) {
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                animatePress(0f);
                animate().cancel();
                animate().scaleX(1f).scaleY(1f).setDuration(200)
                        .setInterpolator(new DecelerateInterpolator()).start();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    @Override
    public boolean performClick() {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        toggle();
        return true;
    }

    // ------------------------------------------------------------ 绘制

    @Override
    protected void onDraw(Canvas canvas) {
        final Theme t = theme;
        if (t == null || w <= 0 || h <= 0) return;

        // 轨道
        final float p = Math.max(0f, Math.min(1f, progress));
        int trackColor = Theme.mix(t.trackOff, t.accent, p);
        if (press > 0f) {
            trackColor = Theme.mix(trackColor, 0xFF000000, t.dark ? 0.10f * press : 0.045f * press);
        }
        trackPaint.setColor(trackColor);
        rect.set(0f, 0f, w, h);
        canvas.drawRoundRect(rect, trackRadius, trackRadius, trackPaint);

        // 滑块：从 pad 到 w - pad - thumbSize；按压时横向拉宽
        final float travel = w - pad * 2f - thumbSize;
        final float cx = pad + travel * progress + thumbRadius;
        final float sw = thumbSize + stretchMax * press;
        final float left = cx - sw * 0.5f;
        final float top = pad;

        // 滑块阴影（向下偏移）
        float shadowOff = Math.max(1f, h * 0.045f);
        rect.set(left - shadowOff, top + shadowOff, left + sw + shadowOff, top + sw + shadowOff);
        canvas.drawRoundRect(rect, sw * 0.5f, sw * 0.5f, thumbShadowPaint);

        // 滑块本体
        thumbPaint.setColor(t.thumb);
        rect.set(left, top, left + sw, top + sw);
        canvas.drawRoundRect(rect, sw * 0.5f, sw * 0.5f, thumbPaint);
    }
}
