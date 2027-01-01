package com.bypasscharge.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * 主操作按钮：宽胶囊 + 三段渐变 + 电源图标 + 按下回弹。
 *
 * <ul>
 *   <li>按压缩放到 96.5%，松手用 Overshoot 回弹</li>
 *   <li>调色板切换用 ValueAnimator 逐帧插值，蓝↔青绿之间平滑过渡</li>
 *   <li>写入中：图标换成旋转弧、一道柔光从左到右扫过（渐变位移）</li>
 *   <li>阴影用 ViewOutlineProvider 的圆角轮廓 + elevation，不需要背景 Drawable</li>
 * </ul>
 */
public class PrimaryButtonView extends View {

    private static final float CORNER_DP = 24f;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF iconRect = new RectF();
    private final Path clipPath = new Path();

    private float radius;
    private float iconSize, iconGap, iconStrokePx;

    private final int[] curColors = new int[]{0, 0, 0};
    private final int[] fromColors = new int[3];
    private final int[] toColors = new int[]{0, 0, 0};
    private boolean hasPalette;
    private ValueAnimator paletteAnim;

    private String text = "开启旁路供电";
    private float textW, contentW, startX, textX, textBaseline, iconCx, iconCy;
    private int textColor = 0xFFFFFFFF;

    private boolean busy;
    private float spinnerAngle;
    private float sheenX = -1f, sheenW;
    private ValueAnimator spinAnim;
    private ValueAnimator sheenAnim;

    public PrimaryButtonView(Context c) {
        super(c);
        setClickable(true);
        setFocusable(true);

        textPaint.setTextSize(Theme.sp(c, 16f));
        textPaint.setTypeface(Theme.MEDIUM);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setColor(textColor);
        textPaint.setLetterSpacing(0.02f);

        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);

        fillPaint.setDither(true);
        sheenPaint.setDither(true);

        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
    }

    // ------------------------------------------------------------ API

    public void setTheme(Theme t) {
        setElevation(t.dark ? 0f : Theme.dpf(getContext(), 10f));
    }

    public void setLabel(String s) {
        if (s == null || s.equals(text)) return;
        text = s;
        computeLayout();
        invalidate();
    }

    public void setTextColor(int color) {
        if (textColor == color) return;
        textColor = color;
        textPaint.setColor(color);
        invalidate();
    }

    /** 切换渐变调色板；首次调用直接生效，之后带动画。 */
    public void setPalette(int c0, int c1, int c2) {
        if (toColors[0] == c0 && toColors[1] == c1 && toColors[2] == c2 && hasPalette) return;
        toColors[0] = c0;
        toColors[1] = c1;
        toColors[2] = c2;
        if (!hasPalette) {
            hasPalette = true;
            curColors[0] = c0;
            curColors[1] = c1;
            curColors[2] = c2;
            rebuildGradient();
            invalidate();
            return;
        }
        System.arraycopy(curColors, 0, fromColors, 0, 3);
        if (paletteAnim != null) {
            paletteAnim.cancel();
            paletteAnim = null;
        }
        paletteAnim = ValueAnimator.ofFloat(0f, 1f);
        paletteAnim.setDuration(380);
        paletteAnim.setInterpolator(new DecelerateInterpolator());
        paletteAnim.addUpdateListener(a -> {
            float f = (Float) a.getAnimatedValue();
            for (int i = 0; i < 3; i++) {
                curColors[i] = Theme.mix(fromColors[i], toColors[i], f);
            }
            rebuildGradient();
            invalidate();
        });
        paletteAnim.start();
    }

    public void setBusy(boolean b) {
        if (busy == b) return;
        busy = b;
        if (b) {
            // 柔光从左侧外面进场，避免第一帧就有一条白带盖在按钮上
            sheenX = -Math.max(1f, sheenW);
            spinAnim = ValueAnimator.ofFloat(0f, 360f);
            spinAnim.setDuration(880);
            spinAnim.setRepeatCount(ValueAnimator.INFINITE);
            spinAnim.setInterpolator(new LinearInterpolator());
            spinAnim.addUpdateListener(a -> {
                spinnerAngle = (Float) a.getAnimatedValue();
                invalidate();
            });
            spinAnim.start();

            if (sheenAnim != null) sheenAnim.cancel();
            sheenAnim = ValueAnimator.ofFloat(0f, 1f);
            sheenAnim.setDuration(1250);
            sheenAnim.setRepeatCount(ValueAnimator.INFINITE);
            sheenAnim.setInterpolator(new LinearInterpolator());
            sheenAnim.addUpdateListener(a -> {
                float f = (Float) a.getAnimatedValue();
                sheenX = -sheenW + f * (getWidth() + sheenW);
                invalidate();
            });
            sheenAnim.start();
        } else {
            if (spinAnim != null) {
                spinAnim.cancel();
                spinAnim = null;
            }
            if (sheenAnim != null) {
                sheenAnim.cancel();
                sheenAnim = null;
            }
            spinnerAngle = 0f;
            sheenX = -1f;
        }
        invalidate();
    }

    // ------------------------------------------------------------ 生命周期

    @Override
    protected void onDetachedFromWindow() {
        if (paletteAnim != null) {
            paletteAnim.cancel();
            paletteAnim = null;
        }
        if (spinAnim != null) {
            spinAnim.cancel();
            spinAnim = null;
        }
        if (sheenAnim != null) {
            sheenAnim.cancel();
            sheenAnim = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    public boolean performClick() {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        return super.performClick();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                animate().cancel();
                animate().scaleX(0.963f).scaleY(0.963f)
                        .setDuration(110).setInterpolator(new DecelerateInterpolator()).start();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                animate().cancel();
                animate().scaleX(1f).scaleY(1f)
                        .setDuration(300).setInterpolator(new OvershootInterpolator(1.7f)).start();
                break;
            default:
                break;
        }
        return super.onTouchEvent(e);
    }

    // ------------------------------------------------------------ 布局 / 绘制

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        radius = Theme.dpf(getContext(), CORNER_DP);
        iconSize = Theme.dpf(getContext(), 19f);
        iconGap = Theme.dpf(getContext(), 8f);
        iconStrokePx = Theme.dpf(getContext(), 2.1f);
        sheenW = Math.max(h * 1.5f, w * 0.3f);
        // 柔光带：局部坐标 0..sheenW，配合 canvas.translate 实现横向扫过
        sheenPaint.setShader(new LinearGradient(0f, 0f, sheenW, 0f,
                new int[]{0x00FFFFFF, 0x3DFFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));

        clipPath.reset();
        clipPath.addRoundRect(0f, 0f, w, h, radius, radius, Path.Direction.CW);
        iconPaint.setStrokeWidth(iconStrokePx);

        rebuildGradient();
        computeLayout();
    }

    private void computeLayout() {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (iconSize == 0f) {
            iconSize = Theme.dpf(getContext(), 19f);
            iconGap = Theme.dpf(getContext(), 8f);
        }
        textW = textPaint.measureText(text);
        contentW = iconSize + iconGap + textW;
        startX = (w - contentW) * 0.5f;
        textX = startX + iconSize + iconGap;
        iconCx = startX + iconSize * 0.5f;
        iconCy = h * 0.5f;
        textBaseline = h * 0.5f + (-textPaint.ascent()) * 0.355f;
    }

    private void rebuildGradient() {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0 || !hasPalette) return;
        fillPaint.setShader(new LinearGradient(0f, 0f, w, h,
                new int[]{curColors[0], curColors[1], curColors[2]},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        if (w == 0 || h == 0) return;
        if (fillPaint.getShader() == null) rebuildGradient();

        // 渐变底
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, fillPaint);

        // 写入中的柔光扫过（渐变位移）
        if (busy && sheenX > -sheenW) {
            canvas.save();
            canvas.clipPath(clipPath);
            canvas.translate(sheenX, 0f);
            canvas.drawRect(0f, 0f, sheenW, h, sheenPaint);
            canvas.restore();
        }

        // 图标：正常态是电源符号，写入中换成旋转弧
        iconPaint.setColor(textColor);
        if (busy) {
            float r = iconSize * 0.42f;
            iconRect.set(iconCx - r, iconCy - r, iconCx + r, iconCy + r);
            canvas.save();
            canvas.rotate(spinnerAngle, iconCx, iconCy);
            canvas.drawArc(iconRect, -90f, 250f, false, iconPaint);
            canvas.restore();
        } else {
            float r = iconSize * 0.40f;
            iconRect.set(iconCx - r, iconCy - r * 0.94f, iconCx + r, iconCy + r * 1.06f);
            canvas.drawArc(iconRect, -48f, 276f, false, iconPaint);
            canvas.drawLine(iconCx, iconCy - r * 1.30f, iconCx, iconCy - r * 0.10f, iconPaint);
        }

        // 文案
        textPaint.setColor(textColor);
        canvas.drawText(text, textX, textBaseline, textPaint);
    }
}
