package com.bypasscharge.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/**
 * 折叠箭头：绘制一个细线条下箭头，用旋转角度表达展开 / 收起（0° = 向下，180° = 向上）。
 */
public class ChevronView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private float rotation;
    private float size = 1f;

    public ChevronView(Context c, float sizeDp) {
        super(c);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(Theme.dpf(c, 1.8f));
        paint.setColor(0xFF94A2B6);
        this.size = Theme.dpf(c, sizeDp);
    }

    public void setColor(int color) {
        if (paint.getColor() == color) return;
        paint.setColor(color);
        invalidate();
    }

    public float getRotation() {
        return rotation;
    }

    public void setRotation(float deg) {
        rotation = deg;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int s = Math.round(size);
        setMeasuredDimension(resolveSize(s, widthMeasureSpec), resolveSize(s, heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float dx = w * 0.24f;
        float dy = w * 0.14f;
        path.reset();
        path.moveTo(cx - dx, cy - dy);
        path.lineTo(cx, cy + dy);
        path.lineTo(cx + dx, cy - dy);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.save();
        canvas.rotate(rotation, getWidth() * 0.5f, getHeight() * 0.5f);
        canvas.drawPath(path, paint);
        canvas.restore();
    }
}
