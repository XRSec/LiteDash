package com.example.zashcontainer;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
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
 *   1. Tap: wake from semi-hidden edge dock, or toggle 3+4 concentric kaleidoscope petal rings.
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
        void onOpenMoreActions();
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
    private View menuScrimView;
    private KaleidoscopeOrbitView orbitView;
    private final List<View> innerRingItems = new ArrayList<>();
    private final List<View> outerRingItems = new ArrayList<>();
    private ImageView uaRingIcon;
    private View uaActiveDot;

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

        initMenuScrim();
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
        boolean desktop = actions.isDesktopUaActive();
        if (uaRingIcon != null) {
            uaRingIcon.setImageDrawable(LiteDashTheme.createIcon(
                    activity,
                    desktop ? LiteDashTheme.IconType.MOBILE : LiteDashTheme.IconType.DESKTOP,
                    desktop ? LiteDashTheme.ACCENT_EMERALD : LiteDashTheme.TEXT_PRIMARY,
                    16.5f
            ));
        }
        if (uaActiveDot != null) {
            uaActiveDot.setVisibility(desktop ? View.VISIBLE : View.GONE);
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

    private void initMenuScrim() {
        menuScrimView = new View(activity);
        menuScrimView.setBackgroundColor(Color.parseColor("#30050810"));
        menuScrimView.setAlpha(0f);
        menuScrimView.setVisibility(View.GONE);
        menuScrimView.setClickable(true);
        menuScrimView.setOnClickListener(v -> collapseMenu());
        overlayRoot.addView(menuScrimView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));

        orbitView = new KaleidoscopeOrbitView(activity);
        orbitView.setVisibility(View.GONE);
        orbitView.setAlpha(0f);
        overlayRoot.addView(orbitView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));
    }

    private void initFanMenu() {
        innerRingItems.clear();
        outerRingItems.clear();
        uaRingIcon = null;
        uaActiveDot = null;

        // ============================================================
        // Inner Ring (3 high-frequency navigation petals, 40dp)
        // ============================================================
        // 1. Back
        addRingItem(true, LiteDashTheme.IconType.BACK, "后退", LiteDashTheme.TEXT_PRIMARY, false,
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    toggleMenu(false);
                    actions.onGoBack();
                }, null);

        // 2. Refresh (tap: reload, long-press: hard reload)
        addRingItem(true, LiteDashTheme.IconType.REFRESH, "刷新", LiteDashTheme.ACCENT_EMERALD, false,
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

        // 3. Forward
        addRingItem(true, LiteDashTheme.IconType.FORWARD, "前进", LiteDashTheme.TEXT_PRIMARY, false,
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    toggleMenu(false);
                    actions.onGoForward();
                }, null);

        // ============================================================
        // Outer Ring (4 staggered kaleidoscope petals, 36dp)
        // ============================================================
        // 1. Control Center
        addRingItem(false, LiteDashTheme.IconType.GRID, "控制台", LiteDashTheme.ACCENT_EMERALD, false,
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    toggleMenu(false);
                    actions.onOpenControlCenter();
                }, null);

        // 2. Home
        addRingItem(false, LiteDashTheme.IconType.HOME, "主页", LiteDashTheme.ACCENT_ICE, false,
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    toggleMenu(false);
                    actions.onGoHome();
                }, null);

        // 3. Desktop / Mobile UA toggle
        addRingItem(false, LiteDashTheme.IconType.DESKTOP, "桌面版切换", LiteDashTheme.TEXT_PRIMARY, true,
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    toggleMenu(false);
                    actions.onToggleDesktopUa();
                    refreshUaBadge();
                }, null);

        // 4. Settings (tap: system settings, long-press: quick more tools)
        addRingItem(false, LiteDashTheme.IconType.SLIDERS, "设置", LiteDashTheme.TEXT_PRIMARY, false,
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    toggleMenu(false);
                    actions.onOpenSettings();
                },
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    toggleMenu(false);
                    actions.onOpenMoreActions();
                    return true;
                });
    }

    private FrameLayout addRingItem(
            boolean isInnerRing,
            LiteDashTheme.IconType iconType,
            String contentDesc,
            int iconColor,
            boolean isUaToggle,
            View.OnClickListener clickListener,
            @Nullable View.OnLongClickListener longClickListener
    ) {
        int sizeDp = isInnerRing ? 40 : 36;
        int itemSize = LiteDashTheme.dp(activity, sizeDp);
        int ringStroke = isInnerRing ? Color.parseColor("#476285") : Color.parseColor("#2F5A57");
        int ringFill = isInnerRing ? Color.parseColor("#F0101727") : LiteDashTheme.SURFACE_GLASS_HUD;

        FrameLayout container = new FrameLayout(activity);
        container.setContentDescription(contentDesc);
        container.setBackground(UiKit.rippleBox(
                activity,
                ringFill,
                LiteDashTheme.ACCENT_EMERALD_SOFT,
                sizeDp / 2f,
                ringStroke,
                1.1f
        ));
        container.setElevation(LiteDashTheme.dpf(activity, isInnerRing ? 9 : 7));
        container.setVisibility(View.GONE);
        container.setClickable(true);
        container.setOnClickListener(clickListener);
        if (longClickListener != null) {
            container.setOnLongClickListener(longClickListener);
        }

        ImageView icon = new ImageView(activity);
        icon.setScaleType(ImageView.ScaleType.CENTER);
        icon.setImageDrawable(LiteDashTheme.createIcon(activity, iconType, iconColor, isInnerRing ? 18f : 16.5f));
        container.addView(icon, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));

        if (isUaToggle) {
            uaRingIcon = icon;
            View dot = new View(activity);
            int dSize = LiteDashTheme.dp(activity, 8);
            FrameLayout.LayoutParams dLp = new FrameLayout.LayoutParams(dSize, dSize);
            dLp.gravity = Gravity.TOP | Gravity.END;
            dLp.topMargin = LiteDashTheme.dp(activity, 2.5f);
            dLp.rightMargin = LiteDashTheme.dp(activity, 2.5f);
            dot.setLayoutParams(dLp);
            dot.setBackground(UiKit.box(activity, LiteDashTheme.ACCENT_EMERALD, 4f, ringFill, 1.2f));
            dot.setVisibility(View.GONE);
            container.addView(dot);
            uaActiveDot = dot;
        }

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(itemSize, itemSize);
        params.gravity = Gravity.TOP | Gravity.START;
        overlayRoot.addView(container, params);
        if (isInnerRing) {
            innerRingItems.add(container);
        } else {
            outerRingItems.add(container);
        }
        return container;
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
            hudCenterHost.setText(count == 1 ? "仅 1 个已打开会话" : "当前暂无已打开会话");
            hudAvatarLetter.setText(onlyName.isEmpty() ? "L" : onlyName.substring(0, 1).toUpperCase(Locale.ROOT));
            hudAvatarLetter.setBackground(UiKit.gradientBox(activity, LiteDashTheme.AVATAR_GRADIENTS[0], 15f, Color.TRANSPARENT, 0f));
            hudAvatarLetter.setVisibility(View.VISIBLE);
            hudAvatarIcon.setVisibility(View.GONE);
            hudAliveDot.setVisibility(count == 1 ? View.VISIBLE : View.GONE);
            hudDotsRow.removeAllViews();
            hudHint.setText("在控制台打开更多项目后，长按左右滑动即可秒切");
            return;
        }

        SiteItem selected = switchCandidates.get(switchSelectedIndex);
        SiteItem prev = switchCandidates.get((switchSelectedIndex - 1 + count) % count);
        SiteItem next = switchCandidates.get((switchSelectedIndex + 1) % count);

        boolean prevAlive = actions.isSiteKeepAlive(prev.getId());
        boolean nextAlive = actions.isSiteKeepAlive(next.getId());
        boolean selectedAlive = actions.isSiteKeepAlive(selected.getId());

        hudPrevLabel.setText(buildSideSiteLabel(prev.getName(), prevAlive, true));
        hudNextLabel.setText(buildSideSiteLabel(next.getName(), nextAlive, false));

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
            if (isSame) {
                hudHint.setText((prevAlive || nextAlive)
                        ? "← 左右滑切换已打开会话 (" + count + ")  ·  上滑取消 →"
                        : "← 左滑上一站  ·  右滑下一站 →");
            } else {
                hudHint.setText(selectedAlive
                        ? "松手零重载秒切（保活中）  ·  上滑取消"
                        : "松手立即切换  ·  上滑取消");
            }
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

        // Pagination dots (highlight keep-alive active pages in soft emerald around center)
        hudDotsRow.removeAllViews();
        int maxDots = Math.min(count, 9);
        int dotHeight = LiteDashTheme.dp(activity, 5);
        int dotMargin = LiteDashTheme.dp(activity, 3);
        for (int i = 0; i < maxDots; i++) {
            int mappedIdx = (count <= 9) ? i : Math.min(count - 1, Math.round(i * (count - 1) / 8f));
            boolean isCurrent = (mappedIdx == switchSelectedIndex);
            boolean dotAlive = actions.isSiteKeepAlive(switchCandidates.get(mappedIdx).getId());
            View dot = new View(activity);
            int w = isCurrent ? LiteDashTheme.dp(activity, 16) : (dotAlive ? LiteDashTheme.dp(activity, 6) : dotHeight);
            int h = dotAlive && !isCurrent ? LiteDashTheme.dp(activity, 6) : dotHeight;
            int dotColor = isCurrent
                    ? LiteDashTheme.ACCENT_EMERALD
                    : (dotAlive ? Color.parseColor("#8A10B981") : Color.parseColor("#334155"));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
            lp.gravity = Gravity.CENTER_VERTICAL;
            lp.setMargins(dotMargin, 0, dotMargin, 0);
            dot.setLayoutParams(lp);
            dot.setBackground(UiKit.box(activity, dotColor, 3f, Color.TRANSPARENT, 0f));
            hudDotsRow.addView(dot);
        }
    }

    private CharSequence buildSideSiteLabel(String siteName, boolean isAlive, boolean isLeft) {
        String name = siteName != null ? siteName : "";
        SpannableStringBuilder ssb = new SpannableStringBuilder();
        if (isLeft) {
            ssb.append("← ");
            if (isAlive) {
                int start = ssb.length();
                ssb.append("● ");
                ssb.setSpan(new ForegroundColorSpan(LiteDashTheme.ACCENT_EMERALD), start, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            int nameStart = ssb.length();
            ssb.append(name);
            ssb.setSpan(
                    new ForegroundColorSpan(isAlive ? LiteDashTheme.TEXT_PRIMARY : LiteDashTheme.TEXT_MUTED),
                    nameStart,
                    ssb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            );
        } else {
            if (isAlive) {
                int start = ssb.length();
                ssb.append("● ");
                ssb.setSpan(new ForegroundColorSpan(LiteDashTheme.ACCENT_EMERALD), start, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            int nameStart = ssb.length();
            ssb.append(name);
            ssb.setSpan(
                    new ForegroundColorSpan(isAlive ? LiteDashTheme.TEXT_PRIMARY : LiteDashTheme.TEXT_MUTED),
                    nameStart,
                    ssb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            );
            ssb.append(" →");
        }
        return ssb;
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

    /**
     * Immutable geometry result for the Double-Ring Kaleidoscope petal layout.
     */
    public static final class KaleidoscopeLayout {
        public final float centerX;
        public final float centerY;
        public final float innerRadius;
        public final float outerRadius;
        public final float arcStartDeg;
        public final float arcSweepDeg;
        public final float[][] innerPositions;
        public final float[][] outerPositions;
        public final float[] outerAnglesDeg;

        KaleidoscopeLayout(
                float centerX,
                float centerY,
                float innerRadius,
                float outerRadius,
                float arcStartDeg,
                float arcSweepDeg,
                float[][] innerPositions,
                float[][] outerPositions,
                float[] outerAnglesDeg
        ) {
            this.centerX = centerX;
            this.centerY = centerY;
            this.innerRadius = innerRadius;
            this.outerRadius = outerRadius;
            this.arcStartDeg = arcStartDeg;
            this.arcSweepDeg = arcSweepDeg;
            this.innerPositions = innerPositions;
            this.outerPositions = outerPositions;
            this.outerAnglesDeg = outerAnglesDeg;
        }
    }

    /**
     * Pure-math Double-Ring Kaleidoscope layout solver (JVM unit-testable).
     * Places outer petals along the outer arc and staggers inner petals at exact midpoint angles
     * so petals interleave like a kaleidoscope with zero overlap and zero screen clipping.
     */
    public static KaleidoscopeLayout computeKaleidoscopeLayout(
            float fabCenterX,
            float fabCenterY,
            boolean dockedOnRight,
            int innerCount,
            int outerCount,
            float innerSizePx,
            float outerSizePx,
            float minInnerGapPx,
            float minRadialGapPx,
            float minX,
            float maxX,
            float minY,
            float maxY,
            float baseInnerRadiusPx,
            float baseOuterRadiusPx,
            float maxOuterRadiusPx
    ) {
        float innerHalf = innerSizePx / 2f;
        float outerHalf = outerSizePx / 2f;
        float safeLeft = minX + outerHalf;
        float safeRight = Math.max(safeLeft, maxX - outerHalf);
        float safeTop = minY + outerHalf;
        float safeBottom = Math.max(safeTop, maxY - outerHalf);

        float spaceTop = Math.max(0f, fabCenterY - safeTop);
        float spaceBottom = Math.max(0f, safeBottom - fabCenterY);
        float spaceInward = dockedOnRight
                ? Math.max(0f, fabCenterX - safeLeft)
                : Math.max(0f, safeRight - fabCenterX);

        float radialMinDelta = innerHalf + outerHalf + Math.max(0f, minRadialGapPx);
        float effectiveMaxOuterR = Math.max(baseOuterRadiusPx, Math.min(maxOuterRadiusPx, spaceInward));

        float innerRadius = baseInnerRadiusPx;
        float outerRadius = Math.min(effectiveMaxOuterR, Math.max(baseOuterRadiusPx, innerRadius + radialMinDelta));

        double upDeg = 0;
        double downDeg = 0;

        for (int pass = 0; pass < 4; pass++) {
            double maxUpRad = Math.asin(Math.max(0.0, Math.min(1.0, spaceTop / Math.max(1f, outerRadius))));
            double maxDownRad = Math.asin(Math.max(0.0, Math.min(1.0, spaceBottom / Math.max(1f, outerRadius))));
            upDeg = Math.min(84.0, Math.toDegrees(maxUpRad));
            downDeg = Math.min(84.0, Math.toDegrees(maxDownRad));

            double totalAvail = upDeg + downDeg;
            double desiredSweep = Math.min(totalAvail, 118.0);
            if (totalAvail > desiredSweep) {
                double halfDesired = desiredSweep / 2.0;
                if (upDeg >= halfDesired && downDeg >= halfDesired) {
                    upDeg = halfDesired;
                    downDeg = halfDesired;
                } else if (upDeg < halfDesired) {
                    downDeg = Math.min(downDeg, desiredSweep - upDeg);
                } else {
                    upDeg = Math.min(upDeg, desiredSweep - downDeg);
                }
            }

            double sweep = Math.max(24.0, upDeg + downDeg);
            // Outer petals span [0..outerCount-1] -> step = sweep / (outerCount - 1)
            // Inner petals sit at midpoints -> same angular step!
            int intervals = Math.max(1, Math.max(outerCount - 1, innerCount));
            double stepDeg = sweep / intervals;
            double sinHalf = Math.sin(Math.toRadians(stepDeg / 2.0));

            if (sinHalf > 0.01) {
                float minInnerCenterDist = innerSizePx + Math.max(0f, minInnerGapPx);
                float neededInnerR = (float) (minInnerCenterDist / (2.0 * sinHalf));
                float maxAllowedInnerR = Math.max(baseInnerRadiusPx, effectiveMaxOuterR - radialMinDelta);
                innerRadius = Math.max(baseInnerRadiusPx, Math.min(maxAllowedInnerR, neededInnerR));

                float minOuterCenterDist = outerSizePx + Math.max(0f, minInnerGapPx);
                float neededOuterR = (float) (minOuterCenterDist / (2.0 * sinHalf));
                outerRadius = Math.min(effectiveMaxOuterR, Math.max(baseOuterRadiusPx, Math.max(neededOuterR, innerRadius + radialMinDelta)));
            }
        }

        // Final angle clamp for converged outerRadius
        upDeg = Math.min(upDeg, Math.min(84.0, Math.toDegrees(Math.asin(Math.max(0.0, Math.min(1.0, spaceTop / Math.max(1f, outerRadius)))))));
        downDeg = Math.min(downDeg, Math.min(84.0, Math.toDegrees(Math.asin(Math.max(0.0, Math.min(1.0, spaceBottom / Math.max(1f, outerRadius)))))));

        double totalSweep = upDeg + downDeg;
        double outerStepDeg = outerCount > 1 ? totalSweep / (outerCount - 1) : 0.0;

        float[][] outerPos = new float[outerCount][2];
        float[] outerAngles = new float[outerCount];
        for (int i = 0; i < outerCount; i++) {
            double relDeg = outerCount > 1 ? (-upDeg + i * outerStepDeg) : 0.0;
            double angleDeg = dockedOnRight ? (180.0 - relDeg) : relDeg;
            outerAngles[i] = (float) angleDeg;
            double rad = Math.toRadians(angleDeg);
            float cx = (float) (fabCenterX + outerRadius * Math.cos(rad));
            float cy = (float) (fabCenterY + outerRadius * Math.sin(rad));
            cx = Math.max(safeLeft, Math.min(cx, safeRight));
            cy = Math.max(safeTop, Math.min(cy, safeBottom));
            outerPos[i][0] = cx - outerHalf;
            outerPos[i][1] = cy - outerHalf;
        }

        float[][] innerPos = new float[innerCount][2];
        float innerSafeLeft = minX + innerHalf;
        float innerSafeRight = Math.max(innerSafeLeft, maxX - innerHalf);
        float innerSafeTop = minY + innerHalf;
        float innerSafeBottom = Math.max(innerSafeTop, maxY - innerHalf);

        for (int i = 0; i < innerCount; i++) {
            // Exact midpoint between outer petal i and i+1 (kaleidoscope staggering)
            double relDeg;
            if (outerCount == innerCount + 1 && outerCount > 1) {
                relDeg = -upDeg + (i + 0.5) * outerStepDeg;
            } else if (innerCount > 1) {
                relDeg = -upDeg + i * (totalSweep / (innerCount - 1));
            } else {
                relDeg = 0.0;
            }
            double angleDeg = dockedOnRight ? (180.0 - relDeg) : relDeg;
            double rad = Math.toRadians(angleDeg);
            float cx = (float) (fabCenterX + innerRadius * Math.cos(rad));
            float cy = (float) (fabCenterY + innerRadius * Math.sin(rad));
            cx = Math.max(innerSafeLeft, Math.min(cx, innerSafeRight));
            cy = Math.max(innerSafeTop, Math.min(cy, innerSafeBottom));
            innerPos[i][0] = cx - innerHalf;
            innerPos[i][1] = cy - innerHalf;
        }

        float arcStartDeg = dockedOnRight ? (float) (180.0 - downDeg) : (float) (-upDeg);
        float arcSweepDeg = (float) totalSweep;

        return new KaleidoscopeLayout(
                fabCenterX,
                fabCenterY,
                innerRadius,
                outerRadius,
                arcStartDeg,
                arcSweepDeg,
                innerPos,
                outerPos,
                outerAngles
        );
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

            if (menuScrimView != null) {
                menuScrimView.animate().cancel();
                menuScrimView.setVisibility(View.VISIBLE);
                menuScrimView.animate().alpha(1f).setDuration(180).start();
            }

            float innerSizePx = (!innerRingItems.isEmpty() && innerRingItems.get(0).getWidth() > 0)
                    ? innerRingItems.get(0).getWidth()
                    : LiteDashTheme.dpf(activity, 40);
            float outerSizePx = (!outerRingItems.isEmpty() && outerRingItems.get(0).getWidth() > 0)
                    ? outerRingItems.get(0).getWidth()
                    : LiteDashTheme.dpf(activity, 36);

            float edgePad = LiteDashTheme.dpf(activity, 10);
            float minY = safeTopPx + LiteDashTheme.dpf(activity, 12);
            float maxY = screenH - Math.max(navBottomPx, imeBottomPx) - LiteDashTheme.dpf(activity, 12);

            KaleidoscopeLayout layout = computeKaleidoscopeLayout(
                    fabCenterX,
                    fabCenterY,
                    isDockedOnRight,
                    innerRingItems.size(),
                    outerRingItems.size(),
                    innerSizePx,
                    outerSizePx,
                    LiteDashTheme.dpf(activity, 10),
                    LiteDashTheme.dpf(activity, 16),
                    edgePad,
                    screenW - edgePad,
                    minY,
                    maxY,
                    LiteDashTheme.dpf(activity, 78),
                    LiteDashTheme.dpf(activity, 134),
                    LiteDashTheme.dpf(activity, 168)
            );

            if (orbitView != null) {
                orbitView.setLayout(layout);
                orbitView.animate().cancel();
                orbitView.setPivotX(fabCenterX);
                orbitView.setPivotY(fabCenterY);
                orbitView.setScaleX(0.55f);
                orbitView.setScaleY(0.55f);
                orbitView.setRotation(isDockedOnRight ? 14f : -14f);
                orbitView.setAlpha(0f);
                orbitView.setVisibility(View.VISIBLE);
                orbitView.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .rotation(0f)
                        .alpha(1f)
                        .setInterpolator(new DecelerateInterpolator(1.6f))
                        .setDuration(240)
                        .start();
            }

            // Inner ring blooms first with subtle clockwise/CCW swirl
            float innerInitRot = isDockedOnRight ? 26f : -26f;
            for (int i = 0; i < innerRingItems.size(); i++) {
                View item = innerRingItems.get(i);
                int iw = item.getWidth() > 0 ? item.getWidth() : Math.round(innerSizePx);
                int ih = item.getHeight() > 0 ? item.getHeight() : Math.round(innerSizePx);

                item.animate().cancel();
                item.setX(fabCenterX - iw / 2f);
                item.setY(fabCenterY - ih / 2f);
                item.setScaleX(0.25f);
                item.setScaleY(0.25f);
                item.setRotation(innerInitRot);
                item.setAlpha(0f);
                item.setVisibility(View.VISIBLE);

                item.animate()
                        .x(layout.innerPositions[i][0])
                        .y(layout.innerPositions[i][1])
                        .scaleX(1f)
                        .scaleY(1f)
                        .rotation(0f)
                        .alpha(1f)
                        .setStartDelay(i * 18L)
                        .setInterpolator(new OvershootInterpolator(1.26f))
                        .setDuration(220)
                        .start();
            }

            // Outer ring blooms 45ms later with counter-rotation into staggered petal slots
            float outerInitRot = -innerInitRot;
            for (int i = 0; i < outerRingItems.size(); i++) {
                View item = outerRingItems.get(i);
                int iw = item.getWidth() > 0 ? item.getWidth() : Math.round(outerSizePx);
                int ih = item.getHeight() > 0 ? item.getHeight() : Math.round(outerSizePx);

                item.animate().cancel();
                item.setX(fabCenterX - iw / 2f);
                item.setY(fabCenterY - ih / 2f);
                item.setScaleX(0.2f);
                item.setScaleY(0.2f);
                item.setRotation(outerInitRot);
                item.setAlpha(0f);
                item.setVisibility(View.VISIBLE);

                item.animate()
                        .x(layout.outerPositions[i][0])
                        .y(layout.outerPositions[i][1])
                        .scaleX(1f)
                        .scaleY(1f)
                        .rotation(0f)
                        .alpha(1f)
                        .setStartDelay(45L + i * 22L)
                        .setInterpolator(new OvershootInterpolator(1.18f))
                        .setDuration(245)
                        .start();
            }
        } else {
            fabIcon.setImageDrawable(LiteDashTheme.createIcon(
                    activity, LiteDashTheme.IconType.COMPASS_BOLT, LiteDashTheme.TEXT_PRIMARY, 20f
            ));
            fabView.animate().rotation(0f).setInterpolator(new DecelerateInterpolator()).setDuration(190).start();

            if (menuScrimView != null && menuScrimView.getVisibility() == View.VISIBLE) {
                menuScrimView.animate().cancel();
                menuScrimView.animate()
                        .alpha(0f)
                        .setDuration(160)
                        .withEndAction(() -> menuScrimView.setVisibility(View.GONE))
                        .start();
            }

            if (orbitView != null && orbitView.getVisibility() == View.VISIBLE) {
                orbitView.animate().cancel();
                orbitView.animate()
                        .scaleX(0.6f)
                        .scaleY(0.6f)
                        .rotation(isDockedOnRight ? -12f : 12f)
                        .alpha(0f)
                        .setDuration(160)
                        .withEndAction(() -> orbitView.setVisibility(View.GONE))
                        .start();
            }

            // Outer ring folds first
            for (View item : outerRingItems) {
                int iw = item.getWidth() > 0 ? item.getWidth() : LiteDashTheme.dp(activity, 36);
                int ih = item.getHeight() > 0 ? item.getHeight() : LiteDashTheme.dp(activity, 36);
                item.animate().cancel();
                item.animate()
                        .x(fabCenterX - iw / 2f)
                        .y(fabCenterY - ih / 2f)
                        .scaleX(0.2f)
                        .scaleY(0.2f)
                        .rotation(isDockedOnRight ? -18f : 18f)
                        .alpha(0f)
                        .setStartDelay(0L)
                        .setDuration(145)
                        .withEndAction(() -> item.setVisibility(View.GONE))
                        .start();
            }

            // Inner ring follows 25ms later
            for (View item : innerRingItems) {
                int iw = item.getWidth() > 0 ? item.getWidth() : LiteDashTheme.dp(activity, 40);
                int ih = item.getHeight() > 0 ? item.getHeight() : LiteDashTheme.dp(activity, 40);
                item.animate().cancel();
                item.animate()
                        .x(fabCenterX - iw / 2f)
                        .y(fabCenterY - ih / 2f)
                        .scaleX(0.2f)
                        .scaleY(0.2f)
                        .rotation(isDockedOnRight ? 18f : -18f)
                        .alpha(0f)
                        .setStartDelay(25L)
                        .setDuration(150)
                        .withEndAction(() -> item.setVisibility(View.GONE))
                        .start();
            }
            scheduleAutoHide();
        }
    }

    /**
     * Renders twin glowing concentric kaleidoscope orbital arcs and faint radial spokes.
     */
    private static final class KaleidoscopeOrbitView extends View {
        private final Paint innerArcPaint;
        private final Paint outerArcPaint;
        private final Paint spokePaint;
        private final RectF innerRect = new RectF();
        private final RectF outerRect = new RectF();
        @Nullable private KaleidoscopeLayout layout;

        KaleidoscopeOrbitView(Activity activity) {
            super(activity);
            setClickable(false);
            setFocusable(false);

            innerArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            innerArcPaint.setStyle(Paint.Style.STROKE);
            innerArcPaint.setStrokeWidth(LiteDashTheme.dpf(activity, 1.15f));
            innerArcPaint.setStrokeCap(Paint.Cap.ROUND);
            innerArcPaint.setColor(Color.parseColor("#5C38BDF8"));

            outerArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            outerArcPaint.setStyle(Paint.Style.STROKE);
            outerArcPaint.setStrokeWidth(LiteDashTheme.dpf(activity, 1.15f));
            outerArcPaint.setStrokeCap(Paint.Cap.ROUND);
            outerArcPaint.setColor(Color.parseColor("#5C10B981"));

            spokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            spokePaint.setStyle(Paint.Style.STROKE);
            spokePaint.setStrokeWidth(LiteDashTheme.dpf(activity, 0.8f));
            spokePaint.setColor(Color.parseColor("#2494A3B8"));
        }

        void setLayout(@Nullable KaleidoscopeLayout layout) {
            this.layout = layout;
            invalidate();
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            super.onDraw(canvas);
            if (layout == null) return;

            float cx = layout.centerX;
            float cy = layout.centerY;
            float rIn = layout.innerRadius;
            float rOut = layout.outerRadius;

            // Subtle kaleidoscope radial spokes from FAB edge to outer ring
            float startR = rIn * 0.42f;
            for (float angleDeg : layout.outerAnglesDeg) {
                double rad = Math.toRadians(angleDeg);
                float cos = (float) Math.cos(rad);
                float sin = (float) Math.sin(rad);
                canvas.drawLine(cx + startR * cos, cy + startR * sin, cx + rOut * cos, cy + rOut * sin, spokePaint);
            }

            float padDeg = 5f;
            innerRect.set(cx - rIn, cy - rIn, cx + rIn, cy + rIn);
            canvas.drawArc(innerRect, layout.arcStartDeg - padDeg, layout.arcSweepDeg + padDeg * 2f, false, innerArcPaint);

            outerRect.set(cx - rOut, cy - rOut, cx + rOut, cy + rOut);
            canvas.drawArc(outerRect, layout.arcStartDeg - padDeg, layout.arcSweepDeg + padDeg * 2f, false, outerArcPaint);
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
