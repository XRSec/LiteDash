package com.example.zashcontainer;

import android.content.Context;
import android.os.Build;
import android.view.ViewStructure;
import android.view.accessibility.AccessibilityEvent;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

/**
 * 针对复杂 Web 容器 / 单页应用 (SPA) / 路由器控制台量身定制的安全防误触下拉刷新组件。
 *
 * 核心机制：
 * 1. 严格限制触发区域：手势只有从屏幕顶部边缘（如顶部 60-80dp 区域内）发起时才可能激活下拉刷新；
 *    页面中下部、卡片列表、表格、抽屉内的任何下滑手势 100% 留给 WebView 内部原生滚动，绝不拦截！
 * 2. 角度与方向判定：水平滑动（如轮播卡片、标签栏横划）或向上滑动时彻底放弃拦截。
 * 3. 增强滑动阻尼：加大触发距离阈值，防止微小触碰意外触发页面重载。
 */
public class SafeSwipeRefreshLayout extends SwipeRefreshLayout {

    private float initialDownX;
    private float initialDownY;
    private boolean isGestureAllowed = false;
    private boolean autofillActive = true;
    private int topThresholdPx;
    private int touchSlop;

    public SafeSwipeRefreshLayout(@NonNull Context context) {
        this(context, null);
    }

    public SafeSwipeRefreshLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        // 极客级防误触：严格限制手势发起区域在屏幕最顶部边缘 (默认 28dp)
        // 绝不允许在仪表盘、卡片、表格中下部拦截正常的向下滑动！
        setTopEdgeThresholdDp(28);
        // 增加下拉刷新触发所需的滑动行程至 180dp，避免微小触碰导致刷新
        int triggerDistance = (int) TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, 180, getResources().getDisplayMetrics()
        );
        setDistanceToTriggerSync(triggerDistance);
    }

    public void setTopEdgeThresholdDp(float dp) {
        topThresholdPx = (int) TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, dp, getResources().getDisplayMetrics()
        );
    }

    public void setTopEdgeThresholdPx(int px) {
        this.topThresholdPx = px;
    }

    public int getTopEdgeThresholdPx() {
        return topThresholdPx;
    }

    /**
     * Controls whether this tab container and its child WebView participate in Android
     * Autofill AssistStructure and Accessibility traversal.
     * Background keep-alive tabs MUST disable this so hidden WebViews never leak stale
     * webDomain / virtual AutofillIds to password managers like Bitwarden.
     */
    public void setAutofillActive(boolean active) {
        this.autofillActive = active;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            setImportantForAutofill(active ? IMPORTANT_FOR_AUTOFILL_AUTO : IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        }
        setImportantForAccessibility(active ? IMPORTANT_FOR_ACCESSIBILITY_AUTO : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        setDescendantFocusability(active ? FOCUS_AFTER_DESCENDANTS : FOCUS_BLOCK_DESCENDANTS);
    }

    public boolean isAutofillActive() {
        return autofillActive;
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    @Override
    public void dispatchProvideAutofillStructure(ViewStructure structure, int flags) {
        if (!autofillActive || getVisibility() != VISIBLE) {
            return;
        }
        super.dispatchProvideAutofillStructure(structure, flags);
    }

    @Override
    public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent event) {
        if (!autofillActive || getVisibility() != VISIBLE) {
            return false;
        }
        return super.dispatchPopulateAccessibilityEvent(event);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (!isEnabled()) {
            return false;
        }

        final int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                initialDownX = ev.getX();
                initialDownY = ev.getY();
                // 只有当按下位置位于屏幕顶部边缘区域时，才允许后续评估下拉刷新
                // 页面主体中下部的滑动直接放行给 WebView 内部原生滚动
                isGestureAllowed = (initialDownY <= topThresholdPx);
                break;

            case MotionEvent.ACTION_MOVE:
                if (!isGestureAllowed) {
                    // 起点不在顶部边缘：坚决不拦截！WebView 内部的列表、卡片自由滑动
                    return false;
                }
                if (canChildScrollUp()) {
                    isGestureAllowed = false;
                    return false;
                }
                float dx = Math.abs(ev.getX() - initialDownX);
                float dy = ev.getY() - initialDownY;

                // 如果用户是向上滑、或者是横向划屏（dx > dy），绝不拦截
                if (dy <= touchSlop || dx > dy) {
                    return false;
                }
                break;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                isGestureAllowed = false;
                break;
        }

        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean canChildScrollUp() {
        android.view.View child = getChildAt(0);
        if (child != null && (child.canScrollVertically(-1) || child.getScrollY() > 0)) {
            return true;
        }
        return super.canChildScrollUp();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!isEnabled() || !isGestureAllowed) {
            return false;
        }
        return super.onTouchEvent(ev);
    }
}
