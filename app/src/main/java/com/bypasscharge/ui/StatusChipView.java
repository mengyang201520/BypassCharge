package com.bypasscharge.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * 权限状态 Chip：左侧状态点 + 文案。
 *
 * <ul>
 *   <li>已授权：绿色圆点 + 绿色文字 + 绿色微底</li>
 *   <li>未授权：琥珀色圆点 + 琥珀色文字 + 尾部小箭头（暗示可点击去授权）</li>
 * </ul>
 * 宽度按文字实际测量，保证在 360dp 宽的卡片里三个 Chip 能排成一行。
 */
public class StatusChipView extends View {

    private static final float HEIGHT_DP = 34f;
    private static final float HPAD_DP = 11f;
    private static final float DOT_DP = 7f;
    private static final float GAP_DP = 6f;
    private static final float CHEV_DP = 8f;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chevPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path chevPath = new Path();

    private String label = "";
    private boolean ok = true;
    private Theme theme;

    private float hpad, dotD, gap, chevW, chipH, radius, dotCx, textX, textBase, chevX;

    public StatusChipView(Context c) {
        super(c);
        setClickable(false);
        setFocusable(true);
        textPaint.setTextSize(Theme.sp(c, 12.5f));
        textPaint.setTypeface(Theme.MEDIUM);
        textPaint.setTextAlign(Paint.Align.LEFT);

        chevPaint.setStyle(Paint.Style.STROKE);
        chevPaint.setStrokeWidth(Theme.dpf(c, 1.6f));
        chevPaint.setStrokeCap(Paint.Cap.ROUND);
        chevPaint.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setTheme(Theme t) {
        theme = t;
        invalidate();
    }

    /** 设置文案与授权状态，不改变可点击性（由调用方用 setClickable 控制）。 */
    public void setContent(String text, boolean granted) {
        boolean changed = false;
        if (text != null && !text.equals(label)) {
            label = text;
            changed = true;
        }
        if (ok != granted) {
            ok = granted;
            changed = true;
        }
        if (changed) requestLayout();
    }

    public boolean isOk() {
        return ok;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        Context c = getContext();
        hpad = Theme.dpf(c, HPAD_DP);
        dotD = Theme.dpf(c, DOT_DP);
        gap = Theme.dpf(c, GAP_DP);
        chevW = Theme.dpf(c, CHEV_DP);
        chipH = Theme.dpf(c, HEIGHT_DP);

        float textW = textPaint.measureText(label);
        float extra = ok ? 0f : gap * 0.6f + chevW;
        int wantW = (int) Math.ceil(hpad * 2f + dotD + gap + textW + extra);
        int wantH = Math.round(chipH);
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
        chevX = w - hpad - chevW;

        float cy = h * 0.5f;
        chevPath.reset();
        chevPath.moveTo(chevX, cy - chevW * 0.42f);
        chevPath.lineTo(chevX + chevW * 0.72f, cy);
        chevPath.lineTo(chevX, cy + chevW * 0.42f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final Theme t = theme;
        final int w = getWidth();
        final int h = getHeight();
        if (t == null || w == 0 || h == 0) return;

        final int tint = ok ? t.success : t.warning;
        final int fg = ok ? t.successText : t.warningText;

        bgPaint.setColor(Theme.alpha(tint, t.dark ? (ok ? 0.15f : 0.13f) : (ok ? 0.11f : 0.12f)));
        rect.set(0f, 0f, w, h);
        canvas.drawRoundRect(rect, radius, radius, bgPaint);

        if (isPressed()) {
            bgPaint.setColor(Theme.alpha(tint, 0.10f));
            canvas.drawRoundRect(rect, radius, radius, bgPaint);
        }

        dotPaint.setColor(tint);
        canvas.drawCircle(dotCx, h * 0.5f, dotD * 0.5f, dotPaint);

        textPaint.setColor(fg);
        canvas.drawText(label, textX, textBase, textPaint);

        if (!ok) {
            chevPaint.setColor(Theme.alpha(fg, 0.85f));
            canvas.drawPath(chevPath, chevPaint);
        }
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }
}
