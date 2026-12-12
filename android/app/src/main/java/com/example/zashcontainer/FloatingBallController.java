package com.example.zashcontainer;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Refined 44dp Obsidian Glass Floating Ball with:
 * - Conflict-free gesture state machine:
 *   1. Tap: wake from semi-hidden edge dock, or toggle 7-action radial fan menu.
 *   2. Short press + drag: dock freely to left/right edges, auto semi-hide (alpha=0.38) after 3.5s.
 *   3. Long press (~270ms) + slide left/right: frosted glass Quick-Switch HUD capsule for instant
 *      zero-reload site switching via WebTabPoolManager (slide up to cancel).
 * - Automatic IME avoidance so the ball never blocks chat/form inputs when the soft keyboard opens.
 */
public class FloatingBallController {

    public interface Actions {
        List<SiteItem> getOrderedSwitchSites();
        @Nullable SiteItem getActiveSite();
        boolean isSiteKeepAlive(String siteId);
        boolean isDesktopUaActive();
        void onQuickSwitchSite(@NonNull SiteItem targetSite, int direction);
        void onReload(boolean hard);
        void onGoBack();
        void onGoForward();
        void onToggleDesktopUa();
        void onGoHome();
        void onOpenControlCenter();
        void onOpenSettings();
    }

    private enum GestureState {
        IDLE,
        PRESSED,
        DRAGGING,
        QUICK_SWITCH
    }

    private static final long LONG_PRESS_THRESHOLD_MS = 270L;
    private static final long AUTO_HIDE_DELAY_MS = 3500L;

    private final Activity activity;
    private final FrameLayout overlayRoot;
    private final SharedPreferences prefs;
    private final FaviconManager faviconManager;
    private final Actions actions;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int touchSlop;

    private FrameLayout fabView;
    private ImageView fabIcon;
    private final List<View> fanMenuItems = new ArrayList<>();
    private ImageView uaFanIcon;

    // Quick-Switch Frosted Glass HUD
    private LinearLayout hudContainer;
    private TextView hudPrevLabel;
    private TextView hudNextLabel;
    private TextView hudCenterName;
    private TextView hudCenterHost;
    private TextView hudHint;
    private TextView hudAvatarLetter;
    private ImageView hudAvatarIcon;
    private View hudAliveDot;
    private LinearLayout hudDotsRow;
    private LinearLayout hudCenterCard;

    private boolean isMenuExpanded = false;
    private boolean isDockedOnRight = true;
    private boolean isDockedOnBottom = true;
    private boolean isSemiHidden = false;
    private boolean isVisibleAllowed = true;

    private int safeTopPx = 0;
    private int navBottomPx = 0;
    private int imeBottomPx = 0;
    private float savedYRatio = 0.58f;
    private float preImeY = -1f;

    // Gesture state
    private GestureState gestureState = GestureState.IDLE;
    private float downRawX, downRawY;
    private float dragOffsetX, dragOffsetY;
    private float switchAnchorX, switchAnchorY;
    private List<SiteItem> switchCandidates = new ArrayList<>();
    private int switchOriginIndex = 0;
    private int switchSelectedIndex = 0;
    private boolean switchCancelled = false;

    private final Runnable autoHideRunnable = this::enterSemiHiddenState;
    private final Runnable longPressRunnable = this::enterQuickSwitchMode;

    public FloatingBallController(
            @NonNull Activity activity,
            @NonNull FrameLayout overlayRoot,
            @NonNull SharedPreferences prefs,
            @NonNull FaviconManager faviconManager,
            @NonNull Actions actions
    ) {
        this.activity = activity;
        this.overlayRoot = overlayRoot;
        this.prefs = prefs;
        this.faviconManager = faviconManager;
        this.actions = actions;
        this.touchSlop = Math.max(LiteDashTheme.dp(activity, 8), ViewConfiguration.get(activity).getScaledTouchSlop());

        this.isDockedOnRight = prefs.getBoolean("fab_docked_right", true);
        this.savedYRatio = prefs.getFloat("fab_y_ratio", 0.58f);

        initFanMenu();
        initFab();
        initQuickSwitchHud();
    }

    public boolean isMenuExpanded() {
        return isMenuExpanded;
    }

    public void collapseMenu() {
        if (isMenuExpanded) {
            toggleMenu(false);
        }
    }

    public void setVisible(boolean visible) {
        isVisibleAllowed = visible;
        if (fabView != null) {
            fabView.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
        if (!visible) {
            collapseMenu();
            hideQuickSwitchHud();
        }
    }

    public void refreshUaBadge() {
        if (uaFanIcon != null) {
            boolean desktop = actions.isDesktopUaActive();
            uaFanIcon.setImageDrawable(LiteDashTheme.createIcon(
                    activity,
                    desktop ? LiteDashTheme.IconType.MOBILE : LiteDashTheme.IconType.DESKTOP,
                    desktop ? LiteDashTheme.ACCENT_EMERALD : LiteDashTheme.TEXT_PRIMARY,
                    18f
            ));
        }
    }

    public void onInsetsUpdated(int safeTopPx, int navBottomPx, int imeBottomPx, boolean imeVisible) {
        this.safeTopPx = safeTopPx;
        this.navBottomPx = navBottomPx;
        this.imeBottomPx = imeBottomPx;
        updateHudTopPosition();
        adjustFabForIme(imeVisible);
    }

    public void onConfigurationChanged() {
        if (fabView != null) {
            fabView.post(this::repositionFabToSavedDock);
        }
        updateHudTopPosition();
    }

    private void initFab() {
        int sizePx = LiteDashTheme.dp(activity, 44);
        fabView = new FrameLayout(activity);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(LiteDashTheme.SURFACE_FAB);
        bg.setStroke(Math.max(2, LiteDashTheme.dp(activity, 1.4f)), LiteDashTheme.ACCENT_EMERALD);
        fabView.setBackground(bg);
        fabView.setElevation(LiteDashTheme.dpf(activity, 10));
        fabView.setClickable(true);

        fabIcon = new ImageView(activity);
        fabIcon.setScaleType(ImageView.ScaleType.CENTER);
        fabIcon.setImageDrawable(LiteDashTheme.createIcon(
                activity, LiteDashTheme.IconType.COMPASS_BOLT, LiteDashTheme.TEXT_PRIMARY, 20f
        ));
        fabView.addView(fabIcon, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(sizePx, sizePx);
        params.gravity = Gravity.TOP | Gravity.START;
        overlayRoot.addView(fabView, params);

        fabView.post(this::repositionFabToSavedDock);
        fabView.setOnTouchListener(this::handleFabTouch);
    }

    private void initFanMenu() {
        fanMenuItems.clear();

        // 1. Refresh (tap: reload, long-press: hard reload)
        addFanItem(LiteDashTheme.IconType.REFRESH, "刷新", LiteDashTheme.ACCENT_EMERALD,
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    toggleMenu(false);
                    actions.onReload(false);
                },
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    toggleMenu(false);
                    actions.onReload(true);
                    return true;
                });

        // 2. Back
        addFanItem(LiteDashTheme.IconType.BACK, "后退", LiteDashTheme.TEXT_PRIMARY,
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    toggleMenu(false);
                    actions.onGoBack();
                }, null);

        // 3. Forward
        addFanItem(LiteDashTheme.IconType.FORWARD, "前进", LiteDashTheme.TEXT_PRIMARY,
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    toggleMenu(false);
                    actions.onGoForward();
                }, null);

        // 4. Desktop/Mobile UA toggle
        uaFanIcon = addFanItem(LiteDashTheme.IconType.DESKTOP, "UA", LiteDashTheme.TEXT_PRIMARY,
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    toggleMenu(false);
                    actions.onToggleDesktopUa();
                    refreshUaBadge();
                }, null);

        // 5. Home
        addFanItem(LiteDashTheme.IconType.HOME, "主页", LiteDashTheme.ACCENT_ICE,
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    toggleMenu(false);
                    actions.onGoHome();
                }, null);

        // 6. Control Center
        addFanItem(LiteDashTheme.IconType.GRID, "面板", LiteDashTheme.ACCENT_EMERALD,
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    toggleMenu(false);
                    actions.onOpenControlCenter();
                }, null);

        // 7. Settings
        addFanItem(LiteDashTheme.IconType.SLIDERS, "设置", LiteDashTheme.TEXT_PRIMARY,
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    toggleMenu(false);
                    actions.onOpenSettings();
                }, null);
    }

    private ImageView addFanItem(
            LiteDashTheme.IconType iconType,
            String contentDesc,
            int iconColor,
            View.OnClickListener clickListener,
            @Nullable View.OnLongClickListener longClickListener
    ) {
        int itemSize = LiteDashTheme.dp(activity, 40);
        ImageView btn = new ImageView(activity);
        btn.setContentDescription(contentDesc);
        btn.setScaleType(ImageView.ScaleType.CENTER);
        btn.setImageDrawable(LiteDashTheme.createIcon(activity, iconType, iconColor, 18f));
        btn.setBackground(UiKit.rippleBox(
                activity,
                LiteDashTheme.SURFACE_GLASS_HUD,
                LiteDashTheme.ACCENT_EMERALD_SOFT,
                20f,
                LiteDashTheme.BORDER_GLASS,
                1f
        ));
        btn.setElevation(LiteDashTheme.dpf(activity, 8));
        btn.setVisibility(View.GONE);
        btn.setClickable(true);
        btn.setOnClickListener(clickListener);
        if (longClickListener != null) {
            btn.setOnLongClickListener(longClickListener);
        }

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(itemSize, itemSize);
        params.gravity = Gravity.TOP | Gravity.START;
        overlayRoot.addView(btn, params);
        fanMenuItems.add(btn);
        return btn;
    }

    private void initQuickSwitchHud() {
        hudContainer = new LinearLayout(activity);
        hudContainer.setOrientation(LinearLayout.VERTICAL);
        hudContainer.setGravity(Gravity.CENTER_HORIZONTAL);
        hudContainer.setBackground(UiKit.box(
                activity, LiteDashTheme.SURFACE_GLASS_HUD, 20f, LiteDashTheme.BORDER_GLASS, 1f
        ));
        hudContainer.setElevation(LiteDashTheme.dpf(activity, 14));
        int hPad = LiteDashTheme.dp(activity, 14);
        int vPad = LiteDashTheme.dp(activity, 11);
        hudContainer.setPadding(hPad, vPad, hPad, vPad);
        hudContainer.setVisibility(View.GONE);

        // Main row: [ ← Prev ]   ( Center Selected Card )   [ Next → ]
        LinearLayout mainRow = new LinearLayout(activity);
        mainRow.setOrientation(LinearLayout.HORIZONTAL);
        mainRow.setGravity(Gravity.CENTER_VERTICAL);
        mainRow.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        hudPrevLabel = new TextView(activity);
        hudPrevLabel.setTextColor(LiteDashTheme.TEXT_MUTED);
        hudPrevLabel.setTextSize(11.5f);
        hudPrevLabel.setSingleLine(true);
        hudPrevLabel.setEllipsize(TextUtils.TruncateAt.END);
        hudPrevLabel.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f);
        prevLp.setMargins(0, 0, LiteDashTheme.dp(activity, 6), 0);
        hudPrevLabel.setLayoutParams(prevLp);

        // Center highlighted card
        hudCenterCard = new LinearLayout(activity);
        hudCenterCard.setOrientation(LinearLayout.HORIZONTAL);
        hudCenterCard.setGravity(Gravity.CENTER_VERTICAL);
        hudCenterCard.setBackground(UiKit.box(
                activity, LiteDashTheme.SURFACE_CARD_ACTIVE, 14f, LiteDashTheme.ACCENT_EMERALD, 1f
        ));
        hudCenterCard.setPadding(LiteDashTheme.dp(activity, 10), LiteDashTheme.dp(activity, 7),
                LiteDashTheme.dp(activity, 12), LiteDashTheme.dp(activity, 7));
        LinearLayout.LayoutParams centerLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.6f);
        hudCenterCard.setLayoutParams(centerLp);

        FrameLayout avatarWrap = new FrameLayout(activity);
        int avSize = LiteDashTheme.dp(activity, 30);
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(avSize, avSize);
        avLp.setMargins(0, 0, LiteDashTheme.dp(activity, 9), 0);
        avatarWrap.setLayoutParams(avLp);

        hudAvatarLetter = new TextView(activity);
        hudAvatarLetter.setTextColor(Color.WHITE);
        hudAvatarLetter.setTextSize(13f);
        hudAvatarLetter.setTypeface(Typeface.DEFAULT_BOLD);
        hudAvatarLetter.setGravity(Gravity.CENTER);
        hudAvatarLetter.setLayoutParams(new FrameLayout.LayoutParams(avSize, avSize));
        avatarWrap.addView(hudAvatarLetter);

        hudAvatarIcon = new ImageView(activity);
        hudAvatarIcon.setLayoutParams(new FrameLayout.LayoutParams(avSize, avSize));
        hudAvatarIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        hudAvatarIcon.setPadding(LiteDashTheme.dp(activity, 3), LiteDashTheme.dp(activity, 3),
                LiteDashTheme.dp(activity, 3), LiteDashTheme.dp(activity, 3));
        hudAvatarIcon.setBackground(UiKit.box(activity, LiteDashTheme.SURFACE_ELEVATED, 15f, LiteDashTheme.BORDER_SUBTLE, 0.8f));
        hudAvatarIcon.setVisibility(View.GONE);
        avatarWrap.addView(hudAvatarIcon);

        hudAliveDot = new View(activity);
        int dotSize = LiteDashTheme.dp(activity, 8);
        FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(dotSize, dotSize);
        dotLp.gravity = Gravity.BOTTOM | Gravity.END;
        hudAliveDot.setLayoutParams(dotLp);
        hudAliveDot.setBackground(UiKit.box(activity, LiteDashTheme.ACCENT_EMERALD, 4f, LiteDashTheme.SURFACE_CARD_ACTIVE, 1.2f));
        avatarWrap.addView(hudAliveDot);

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        hudCenterName = new TextView(activity);
        hudCenterName.setTextColor(LiteDashTheme.TEXT_PRIMARY);
        hudCenterName.setTextSize(13.5f);
        hudCenterName.setTypeface(Typeface.DEFAULT_BOLD);
        hudCenterName.setSingleLine(true);
        hudCenterName.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(hudCenterName);

        hudCenterHost = new TextView(activity);
        hudCenterHost.setTextColor(LiteDashTheme.ACCENT_ICE);
        hudCenterHost.setTextSize(10.5f);
        hudCenterHost.setTypeface(Typeface.MONOSPACE);
        hudCenterHost.setSingleLine(true);
        hudCenterHost.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(hudCenterHost);

        hudCenterCard.addView(avatarWrap);
        hudCenterCard.addView(textCol);

        hudNextLabel = new TextView(activity);
        hudNextLabel.setTextColor(LiteDashTheme.TEXT_MUTED);
        hudNextLabel.setTextSize(11.5f);
        hudNextLabel.setSingleLine(true);
        hudNextLabel.setEllipsize(TextUtils.TruncateAt.END);
        hudNextLabel.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f);
        nextLp.setMargins(LiteDashTheme.dp(activity, 6), 0, 0, 0);
        hudNextLabel.setLayoutParams(nextLp);

        mainRow.addView(hudPrevLabel);
        mainRow.addView(hudCenterCard);
        mainRow.addView(hudNextLabel);
        hudContainer.addView(mainRow);

        // Dots indicator row
        hudDotsRow = new LinearLayout(activity);
        hudDotsRow.setOrientation(LinearLayout.HORIZONTAL);
        hudDotsRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dotsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        dotsLp.setMargins(0, LiteDashTheme.dp(activity, 8), 0, LiteDashTheme.dp(activity, 4));
        hudDotsRow.setLayoutParams(dotsLp);
        hudContainer.addView(hudDotsRow);

        hudHint = new TextView(activity);
        hudHint.setTextColor(LiteDashTheme.TEXT_MUTED);
        hudHint.setTextSize(10.5f);
        hudHint.setGravity(Gravity.CENTER);
        hudContainer.addView(hudHint);

        int marginH = LiteDashTheme.dp(activity, 14);
        FrameLayout.LayoutParams hudLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        hudLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        hudLp.leftMargin = marginH;
        hudLp.rightMargin = marginH;
        overlayRoot.addView(hudContainer, hudLp);
        updateHudTopPosition();
    }

    private void updateHudTopPosition() {
        if (hudContainer == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) hudContainer.getLayoutParams();
        if (lp != null) {
            lp.topMargin = safeTopPx + LiteDashTheme.dp(activity, 12);
            hudContainer.setLayoutParams(lp);
        }
    }

    private boolean handleFabTouch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelAutoHide();
                gestureState = GestureState.PRESSED;
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                dragOffsetX = view.getX() - downRawX;
                dragOffsetY = view.getY() - downRawY;

                view.animate().scaleX(0.92f).scaleY(0.92f).setDuration(100).start();
                if (!isMenuExpanded) {
                    handler.removeCallbacks(longPressRunnable);
                    handler.postDelayed(longPressRunnable, LONG_PRESS_THRESHOLD_MS);
                }
                return true;

            case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - downRawX;
                float dy = event.getRawY() - downRawY;

                if (gestureState == GestureState.QUICK_SWITCH) {
                    updateQuickSwitchSelection(event.getRawX(), event.getRawY());
                    return true;
                }

                if (gestureState == GestureState.PRESSED && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                    handler.removeCallbacks(longPressRunnable);
                    gestureState = GestureState.DRAGGING;
                    if (isMenuExpanded) {
                        toggleMenu(false);
                    }
                    if (isSemiHidden) {
                        isSemiHidden = false;
                        view.setAlpha(1.0f);
                    }
                }

                if (gestureState == GestureState.DRAGGING) {
                    view.setX(event.getRawX() + dragOffsetX);
                    view.setY(event.getRawY() + dragOffsetY);
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(longPressRunnable);
                view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(140).start();
                boolean isCancel = (event.getActionMasked() == MotionEvent.ACTION_CANCEL);

                if (gestureState == GestureState.QUICK_SWITCH) {
                    finishQuickSwitch(isCancel);
                } else if (gestureState == GestureState.DRAGGING) {
                    snapToEdge();
                } else if (gestureState == GestureState.PRESSED && !isCancel) {
                    if (isSemiHidden) {
                        wakeUpFab();
                    } else {
                        toggleMenu(!isMenuExpanded);
                    }
                }

                gestureState = GestureState.IDLE;
                if (!isMenuExpanded) {
                    scheduleAutoHide();
                }
                return true;
        }
        return false;
    }

    private void enterQuickSwitchMode() {
        if (gestureState != GestureState.PRESSED || isMenuExpanded) return;
        gestureState = GestureState.QUICK_SWITCH;
        if (isSemiHidden) {
            wakeUpFab();
        }
        fabView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        fabView.animate().scaleX(1.12f).scaleY(1.12f).setDuration(140).start();

        switchAnchorX = downRawX;
        switchAnchorY = downRawY;
        switchCancelled = false;

        switchCandidates = actions.getOrderedSwitchSites();
        SiteItem active = actions.getActiveSite();
        switchOriginIndex = 0;
        if (active != null) {
            for (int i = 0; i < switchCandidates.size(); i++) {
                if (active.getId().equals(switchCandidates.get(i).getId())) {
                    switchOriginIndex = i;
                    break;
                }
            }
        }
        switchSelectedIndex = switchOriginIndex;
        renderQuickSwitchHud(0f);
        showQuickSwitchHud();
    }

    private void updateQuickSwitchSelection(float rawX, float rawY) {
        if (switchCandidates.size() <= 1) {
            return;
        }
        float dx = rawX - switchAnchorX;
        float dy = rawY - switchAnchorY;
        float cancelThreshold = LiteDashTheme.dpf(activity, 64);

        boolean nowCancelled = dy < -cancelThreshold;
        if (nowCancelled != switchCancelled) {
            switchCancelled = nowCancelled;
            fabView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            renderQuickSwitchHud(0f);
            return;
        }
        if (switchCancelled) {
            return;
        }

        float stepWidth = LiteDashTheme.dpf(activity, 54);
        int stepDelta = Math.round(dx / stepWidth);
        int count = switchCandidates.size();
        int nextIdx = ((switchOriginIndex + stepDelta) % count + count) % count;

        float rubberShift = Math.max(-18f, Math.min(18f, (dx - stepDelta * stepWidth) * 0.35f));

        if (nextIdx != switchSelectedIndex) {
            switchSelectedIndex = nextIdx;
            fabView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            renderQuickSwitchHud(rubberShift);
        } else {
            hudCenterCard.setTranslationX(rubberShift);
        }
    }

    private void finishQuickSwitch(boolean cancelledBySystem) {
        hideQuickSwitchHud();
        if (cancelledBySystem || switchCancelled || switchCandidates.size() <= 1) {
            return;
        }
        if (switchSelectedIndex == switchOriginIndex) {
            return;
        }
        SiteItem target = switchCandidates.get(switchSelectedIndex);
        int count = switchCandidates.size();
        int forwardSteps = ((switchSelectedIndex - switchOriginIndex) % count + count) % count;
        int direction = (forwardSteps <= count / 2) ? 1 : -1;
        actions.onQuickSwitchSite(target, direction);
    }

    private void renderQuickSwitchHud(float cardShiftPx) {
        int count = switchCandidates.size();
        hudCenterCard.setTranslationX(cardShiftPx);

        if (count <= 1) {
            hudPrevLabel.setText("");
            hudNextLabel.setText("");
            String onlyName = count == 1 ? switchCandidates.get(0).getName() : "轻舟";
            hudCenterName.setText(onlyName);
            hudCenterHost.setText("暂无其他站点可切换");
            hudAvatarLetter.setText(onlyName.isEmpty() ? "L" : onlyName.substring(0, 1).toUpperCase(Locale.ROOT));
            hudAvatarLetter.setBackground(UiKit.gradientBox(activity, LiteDashTheme.AVATAR_GRADIENTS[0], 15f, Color.TRANSPARENT, 0f));
            hudAvatarLetter.setVisibility(View.VISIBLE);
            hudAvatarIcon.setVisibility(View.GONE);
            hudAliveDot.setVisibility(View.GONE);
            hudDotsRow.removeAllViews();
            hudHint.setText("在控制面板添加更多站点后，长按左右滑动即可秒切");
            return;
        }

        SiteItem selected = switchCandidates.get(switchSelectedIndex);
        SiteItem prev = switchCandidates.get((switchSelectedIndex - 1 + count) % count);
        SiteItem next = switchCandidates.get((switchSelectedIndex + 1) % count);

        hudPrevLabel.setText("← " + prev.getName());
        hudNextLabel.setText(next.getName() + " →");

        if (switchCancelled) {
            hudCenterCard.setBackground(UiKit.box(
                    activity, LiteDashTheme.ACCENT_DANGER_SOFT, 14f, LiteDashTheme.ACCENT_DANGER, 1f
            ));
            hudCenterName.setText("松手取消切换");
            hudCenterHost.setText("保持当前页面");
            hudHint.setText("向下移回可重新选择目标站点");
        } else {
            boolean isSame = (switchSelectedIndex == switchOriginIndex);
            hudCenterCard.setBackground(UiKit.box(
                    activity,
                    isSame ? LiteDashTheme.SURFACE_ELEVATED : LiteDashTheme.SURFACE_CARD_ACTIVE,
                    14f,
                    isSame ? LiteDashTheme.BORDER_GLASS : LiteDashTheme.ACCENT_EMERALD,
                    1f
            ));
            hudCenterName.setText(selected.getName());
            hudCenterHost.setText(SiteUrlHelper.extractDisplayHost(selected.getUrl()));
            hudHint.setText(isSame
                    ? "← 左滑上一站  ·  右滑下一站 →"
                    : "松手立即切换  ·  上滑取消");
        }

        // Avatar + keep-alive dot
        boolean alive = actions.isSiteKeepAlive(selected.getId());
        hudAliveDot.setVisibility(alive ? View.VISIBLE : View.GONE);

        String name = selected.getName();
        String initial = (name != null && !name.isEmpty()) ? name.substring(0, 1).toUpperCase(Locale.ROOT) : "W";
        int gradIdx = Math.abs((name != null ? name : "").hashCode()) % LiteDashTheme.AVATAR_GRADIENTS.length;
        hudAvatarLetter.setText(initial);
        hudAvatarLetter.setBackground(UiKit.gradientBox(activity, LiteDashTheme.AVATAR_GRADIENTS[gradIdx], 15f, Color.TRANSPARENT, 0f));

        Bitmap cachedIcon = faviconManager != null ? faviconManager.getCachedFavicon(selected.getUrl()) : null;
        if (cachedIcon != null) {
            hudAvatarIcon.setImageBitmap(cachedIcon);
            hudAvatarIcon.setVisibility(View.VISIBLE);
            hudAvatarLetter.setVisibility(View.GONE);
        } else {
            hudAvatarIcon.setVisibility(View.GONE);
            hudAvatarLetter.setVisibility(View.VISIBLE);
        }

        // Pagination dots (cap to 9 visual dots if list is large)
        hudDotsRow.removeAllViews();
        int maxDots = Math.min(count, 9);
        int dotHeight = LiteDashTheme.dp(activity, 5);
        int dotMargin = LiteDashTheme.dp(activity, 3);
        for (int i = 0; i < maxDots; i++) {
            int mappedIdx = (count <= 9) ? i : Math.min(count - 1, Math.round(i * (count - 1) / 8f));
            boolean isCurrent = (mappedIdx == switchSelectedIndex);
            View dot = new View(activity);
            int w = isCurrent ? LiteDashTheme.dp(activity, 14) : dotHeight;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, dotHeight);
            lp.setMargins(dotMargin, 0, dotMargin, 0);
            dot.setLayoutParams(lp);
            dot.setBackground(UiKit.box(
                    activity,
                    isCurrent ? LiteDashTheme.ACCENT_EMERALD : Color.parseColor("#334155"),
                    3f,
                    Color.TRANSPARENT,
                    0f
            ));
            hudDotsRow.addView(dot);
        }
    }

    private void showQuickSwitchHud() {
        hudContainer.animate().cancel();
        hudContainer.setVisibility(View.VISIBLE);
        hudContainer.setAlpha(0f);
        hudContainer.setTranslationY(-LiteDashTheme.dpf(activity, 18));
        hudContainer.setScaleX(0.94f);
        hudContainer.setScaleY(0.94f);
        hudContainer.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setInterpolator(new OvershootInterpolator(1.1f))
                .setDuration(210)
                .start();
    }

    private void hideQuickSwitchHud() {
        if (hudContainer == null || hudContainer.getVisibility() != View.VISIBLE) return;
        hudContainer.animate()
                .alpha(0f)
                .translationY(-LiteDashTheme.dpf(activity, 14))
                .scaleX(0.95f)
                .scaleY(0.95f)
                .setDuration(150)
                .withEndAction(() -> hudContainer.setVisibility(View.GONE))
                .start();
    }

    private void toggleMenu(boolean expand) {
        isMenuExpanded = expand;
        cancelAutoHide();
        wakeUpFab();
        refreshUaBadge();

        float fabCenterX = fabView.getX() + fabView.getWidth() / 2f;
        float fabCenterY = fabView.getY() + fabView.getHeight() / 2f;
        int screenW = getStageWidth();
        int screenH = getStageHeight();
        isDockedOnBottom = (fabCenterY > screenH / 2f);

        if (expand) {
            fabView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            fabIcon.setImageDrawable(LiteDashTheme.createIcon(
                    activity, LiteDashTheme.IconType.CLOSE, LiteDashTheme.ACCENT_DANGER, 18f
            ));
            fabView.animate().rotation(90f).setInterpolator(new OvershootInterpolator(1.3f)).setDuration(240).start();

            double startAngle;
            double sweepAngle = 112.0;
            float radius = LiteDashTheme.dpf(activity, 114);

            if (isDockedOnRight && isDockedOnBottom) {
                startAngle = 172.0;
            } else if (isDockedOnRight) {
                startAngle = 82.0;
            } else if (isDockedOnBottom) {
                startAngle = 256.0;
            } else {
                startAngle = -14.0;
            }

            int count = fanMenuItems.size();
            double step = count > 1 ? sweepAngle / (count - 1) : 0;
            int minX = LiteDashTheme.dp(activity, 8);
            int minY = safeTopPx + LiteDashTheme.dp(activity, 8);
            int maxBottom = screenH - Math.max(navBottomPx, imeBottomPx) - LiteDashTheme.dp(activity, 8);

            for (int i = 0; i < count; i++) {
                View item = fanMenuItems.get(i);
                int iw = item.getWidth() > 0 ? item.getWidth() : LiteDashTheme.dp(activity, 40);
                int ih = item.getHeight() > 0 ? item.getHeight() : LiteDashTheme.dp(activity, 40);
                double rad = Math.toRadians(startAngle + i * step);

                float tx = (float) (fabCenterX + radius * Math.cos(rad) - iw / 2f);
                float ty = (float) (fabCenterY + radius * Math.sin(rad) - ih / 2f);
                tx = Math.max(minX, Math.min(tx, screenW - iw - minX));
                ty = Math.max(minY, Math.min(ty, maxBottom - ih));

                item.setX(fabCenterX - iw / 2f);
                item.setY(fabCenterY - ih / 2f);
                item.setScaleX(0.2f);
                item.setScaleY(0.2f);
                item.setAlpha(0f);
                item.setVisibility(View.VISIBLE);

                item.animate()
                        .x(tx)
                        .y(ty)
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setInterpolator(new OvershootInterpolator(1.35f))
                        .setDuration(220 + i * 22L)
                        .start();
            }
        } else {
            fabIcon.setImageDrawable(LiteDashTheme.createIcon(
                    activity, LiteDashTheme.IconType.COMPASS_BOLT, LiteDashTheme.TEXT_PRIMARY, 20f
            ));
            fabView.animate().rotation(0f).setInterpolator(new DecelerateInterpolator()).setDuration(190).start();

            for (View item : fanMenuItems) {
                int iw = item.getWidth() > 0 ? item.getWidth() : LiteDashTheme.dp(activity, 40);
                int ih = item.getHeight() > 0 ? item.getHeight() : LiteDashTheme.dp(activity, 40);
                item.animate()
                        .x(fabCenterX - iw / 2f)
                        .y(fabCenterY - ih / 2f)
                        .scaleX(0.2f)
                        .scaleY(0.2f)
                        .alpha(0f)
                        .setDuration(160)
                        .withEndAction(() -> item.setVisibility(View.GONE))
                        .start();
            }
            scheduleAutoHide();
        }
    }

    private void repositionFabToSavedDock() {
        if (fabView == null) return;
        int screenW = getStageWidth();
        int screenH = getStageHeight();
        int size = fabView.getWidth() > 0 ? fabView.getWidth() : LiteDashTheme.dp(activity, 44);
        int edgeMargin = LiteDashTheme.dp(activity, 10);

        float targetX = isDockedOnRight ? (screenW - size - edgeMargin) : edgeMargin;
        float minY = safeTopPx + LiteDashTheme.dp(activity, 16);
        float maxY = screenH - Math.max(navBottomPx, imeBottomPx) - size - LiteDashTheme.dp(activity, 20);
        float targetY = Math.max(minY, Math.min(screenH * savedYRatio, Math.max(minY, maxY)));

        fabView.setX(targetX);
        fabView.setY(targetY);
        isDockedOnBottom = (targetY + size / 2f > screenH / 2f);
        isSemiHidden = false;
        fabView.setAlpha(0.92f);
        scheduleAutoHide();
    }

    private void adjustFabForIme(boolean imeVisible) {
        if (fabView == null || gestureState == GestureState.DRAGGING) return;
        int screenH = getStageHeight();
        int size = fabView.getHeight() > 0 ? fabView.getHeight() : LiteDashTheme.dp(activity, 44);
        if (imeVisible && imeBottomPx > 0) {
            float maxAllowedY = screenH - imeBottomPx - size - LiteDashTheme.dp(activity, 12);
            if (fabView.getY() > maxAllowedY) {
                if (preImeY < 0f) {
                    preImeY = fabView.getY();
                }
                float clampedY = Math.max(safeTopPx + LiteDashTheme.dp(activity, 12), maxAllowedY);
                fabView.animate().y(clampedY).setDuration(200).setInterpolator(new DecelerateInterpolator()).start();
            }
        } else if (preImeY >= 0f) {
            float restoreY = preImeY;
            preImeY = -1f;
            fabView.animate().y(restoreY).setDuration(220).setInterpolator(new DecelerateInterpolator()).start();
        }
    }

    private void snapToEdge() {
        if (fabView == null) return;
        int screenW = getStageWidth();
        int screenH = getStageHeight();
        int w = fabView.getWidth();
        int h = fabView.getHeight();
        int margin = LiteDashTheme.dp(activity, 10);

        float cx = fabView.getX() + w / 2f;
        isDockedOnRight = (cx >= screenW / 2f);
        float targetX = isDockedOnRight ? (screenW - w - margin) : margin;

        float minY = safeTopPx + LiteDashTheme.dp(activity, 14);
        float maxY = screenH - Math.max(navBottomPx, imeBottomPx) - h - LiteDashTheme.dp(activity, 16);
        float targetY = Math.max(minY, Math.min(fabView.getY(), Math.max(minY, maxY)));

        isDockedOnBottom = (targetY + h / 2f > screenH / 2f);
        isSemiHidden = false;
        preImeY = -1f;
        savedYRatio = targetY / (float) Math.max(1, screenH);
        prefs.edit()
                .putFloat("fab_y_ratio", savedYRatio)
                .putBoolean("fab_docked_right", isDockedOnRight)
                .apply();

        fabView.animate()
                .x(targetX)
                .y(targetY)
                .alpha(0.92f)
                .setInterpolator(new DecelerateInterpolator())
                .setDuration(220)
                .start();
    }

    private void wakeUpFab() {
        if (fabView == null) return;
        int screenW = getStageWidth();
        int margin = LiteDashTheme.dp(activity, 10);
        isSemiHidden = false;
        float safeX = isDockedOnRight ? (screenW - fabView.getWidth() - margin) : margin;
        fabView.animate()
                .x(safeX)
                .alpha(0.95f)
                .setDuration(200)
                .start();
    }

    private void enterSemiHiddenState() {
        if (isMenuExpanded || gestureState != GestureState.IDLE || fabView == null || !isVisibleAllowed) return;
        int screenW = getStageWidth();
        isSemiHidden = true;
        float targetX = isDockedOnRight
                ? (screenW - fabView.getWidth() * 0.56f)
                : (-fabView.getWidth() * 0.44f);
        fabView.animate()
                .x(targetX)
                .alpha(0.38f)
                .setDuration(280)
                .start();
    }

    private void scheduleAutoHide() {
        cancelAutoHide();
        handler.postDelayed(autoHideRunnable, AUTO_HIDE_DELAY_MS);
    }

    private void cancelAutoHide() {
        handler.removeCallbacks(autoHideRunnable);
    }

    private int getStageWidth() {
        int w = overlayRoot.getWidth();
        return w > 0 ? w : activity.getResources().getDisplayMetrics().widthPixels;
    }

    private int getStageHeight() {
        int h = overlayRoot.getHeight();
        return h > 0 ? h : activity.getResources().getDisplayMetrics().heightPixels;
    }
}
