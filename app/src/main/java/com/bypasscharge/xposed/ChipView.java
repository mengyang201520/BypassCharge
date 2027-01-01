package com.bypasscharge.xposed;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

/**
 * 注入到游戏助手窗口里的磁贴视图。
 *
 * 普通 TextView 的 wrap_content 在某些自定义容器里会被父布局按 MATCH_PARENT 摆开，
 * 结果就是整个屏幕被背景铺满（1.1.0 的"全屏变蓝"）。这里在 onMeasure / setFrame 两级
 * 硬性限死尺寸，任何父容器都拉不大。
 */
public class ChipView extends TextView {

    private final int maxW;
    private final int maxH;

    public ChipView(Context context, int maxW, int maxH) {
        super(context);
        this.maxW = maxW;
        this.maxH = maxH;
        setSingleLine(true);
        setGravity(Gravity.CENTER);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(
                MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
        setMeasuredDimension(Math.min(getMeasuredWidth(), maxW),
                Math.min(getMeasuredHeight(), maxH));
    }

    @Override
    protected boolean setFrame(int left, int top, int right, int bottom) {
        if (right - left > maxW) right = left + maxW;
        if (bottom - top > maxH) bottom = top + maxH;
        return super.setFrame(left, top, right, bottom);
    }
}
