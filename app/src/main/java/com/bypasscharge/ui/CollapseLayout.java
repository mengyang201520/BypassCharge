package com.bypasscharge.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.View.MeasureSpec;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;

/**
 * 可折叠容器（默认收起）。
 *
 * <p>展开 / 收起通过逐帧修改自身 layout height 实现高度动画，
 * 内含的子视图必须是 "单子 View + wrap_content" 的形态（这里只放诊断用的 TextView）。
 */
public class CollapseLayout extends LinearLayout {

    private boolean expanded;
    private ValueAnimator anim;

    public CollapseLayout(Context c) {
        super(c);
        setOrientation(VERTICAL);
        setVisibility(GONE);
        setClipChildren(true);
    }

    public boolean isExpanded() {
        return expanded;
    }

    public void setExpanded(boolean expand, boolean animate) {
        if (expanded == expand && anim == null) {
            if (!expand) collapseInstant();
            return;
        }
        expanded = expand;
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        if (!animate) {
            if (expand) {
                setVisibility(VISIBLE);
                resetHeight();
            } else {
                collapseInstant();
            }
            return;
        }

        final ValueAnimator va;
        if (expand) {
            setVisibility(VISIBLE);
            setFixedHeight(0);
            int target = targetHeight();
            if (target <= 0) {
                resetHeight();
                return;
            }
            va = ValueAnimator.ofInt(0, target);
            va.setDuration(330);
        } else {
            int start = getHeight();
            if (start <= 0) {
                collapseInstant();
                return;
            }
            va = ValueAnimator.ofInt(start, 0);
            va.setDuration(260);
        }
        va.setInterpolator(new PathInterpolator(0.2f, 0.88f, 0.1f, 1f));
        va.addUpdateListener(a -> setFixedHeight((Integer) a.getAnimatedValue()));
        va.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator a) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator a) {
                if (anim == va) anim = null;
                if (cancelled) return;
                if (expanded) {
                    resetHeight();
                } else {
                    collapseInstant();
                }
            }
        });
        anim = va;
        va.start();
    }

    private void collapseInstant() {
        setVisibility(GONE);
        resetHeight();
    }

    private void setFixedHeight(int h) {
        ViewGroup.LayoutParams lp = getLayoutParams();
        if (lp == null) return;
        if (lp.height == h) return;
        lp.height = h;
        setLayoutParams(lp);
    }

    private void resetHeight() {
        ViewGroup.LayoutParams lp = getLayoutParams();
        if (lp != null && lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            setLayoutParams(lp);
        }
    }

    /** 收起状态下自身宽度为 0，这里退回到父容器（卡片）的内容宽度来测量目标高度。 */
    private int targetHeight() {
        int w = getWidth();
        if (w <= 0) {
            ViewParent p = getParent();
            if (p instanceof View) {
                View pv = (View) p;
                w = pv.getWidth() - pv.getPaddingLeft() - pv.getPaddingRight();
            }
        }
        w -= getPaddingLeft() + getPaddingRight();
        if (w <= 0) return 0;
        View child = getChildAt(0);
        if (child == null) return 0;
        child.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int h = child.getMeasuredHeight();
        ViewGroup.LayoutParams clp = child.getLayoutParams();
        if (clp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) clp;
            h += mlp.topMargin + mlp.bottomMargin;
        }
        return h + getPaddingTop() + getPaddingBottom();
    }
}
