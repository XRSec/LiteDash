package com.example.zashcontainer;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Reusable Obsidian Glass UI primitives: BottomSheet dialogs, segmented controls,
 * glass cards, pill badges, switches, inputs, and offline snapshot capsule banner.
 */
public final class UiKit {

    public interface OnSegmentSelectedListener {
        void onSelected(int index);
    }

    private UiKit() {}

    public static GradientDrawable box(Context ctx, int fillColor, float radiusDp, int strokeColor, float strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(LiteDashTheme.dpf(ctx, radiusDp));
        if (strokeDp > 0 && strokeColor != Color.TRANSPARENT) {
            gd.setStroke(Math.max(1, LiteDashTheme.dp(ctx, strokeDp)), strokeColor);
        }
        return gd;
    }

    public static GradientDrawable topRoundedBox(Context ctx, int fillColor, float radiusDp, int strokeColor, float strokeDp) {
        float r = LiteDashTheme.dpf(ctx, radiusDp);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadii(new float[]{ r, r, r, r, 0f, 0f, 0f, 0f });
        if (strokeDp > 0 && strokeColor != Color.TRANSPARENT) {
            gd.setStroke(Math.max(1, LiteDashTheme.dp(ctx, strokeDp)), strokeColor);
        }
        return gd;
    }

    public static GradientDrawable gradientBox(Context ctx, int[] colors, float radiusDp, int strokeColor, float strokeDp) {
        GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors);
        gd.setCornerRadius(LiteDashTheme.dpf(ctx, radiusDp));
        if (strokeDp > 0 && strokeColor != Color.TRANSPARENT) {
            gd.setStroke(Math.max(1, LiteDashTheme.dp(ctx, strokeDp)), strokeColor);
        }
        return gd;
    }

    public static RippleDrawable rippleBox(Context ctx, int fillColor, int rippleColor, float radiusDp, int strokeColor, float strokeDp) {
        GradientDrawable bg = box(ctx, fillColor, radiusDp, strokeColor, strokeDp);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), bg, null);
    }

    public static Dialog createBottomSheetDialog(@NonNull Activity activity, float maxHeightRatio) {
        Dialog dialog = new Dialog(activity) {
            @Override
            protected void onStart() {
                super.onStart();
                Window w = getWindow();
                if (w != null) {
                    w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                    w.getDecorView().setPadding(0, 0, 0, 0);
                    w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                    w.setDimAmount(0.64f);
                    w.setGravity(Gravity.BOTTOM);
                    int screenHeight = activity.getResources().getDisplayMetrics().heightPixels;
                    int height = maxHeightRatio > 0f
                            ? Math.round(screenHeight * maxHeightRatio)
                            : ViewGroup.LayoutParams.WRAP_CONTENT;
                    WindowManager.LayoutParams lp = w.getAttributes();
                    lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                    lp.height = height;
                    lp.gravity = Gravity.BOTTOM;
                    w.setAttributes(lp);
                    w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, height);
                    w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                    w.setWindowAnimations(android.R.style.Animation_InputMethod);
                }
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        return dialog;
    }

    public static Dialog createCompactDialog(@NonNull Activity activity) {
        Dialog dialog = new Dialog(activity) {
            @Override
            protected void onStart() {
                super.onStart();
                Window w = getWindow();
                if (w != null) {
                    w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                    w.getDecorView().setPadding(0, 0, 0, 0);
                    w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                    w.setDimAmount(0.66f);
                    w.setGravity(Gravity.CENTER);
                    int screenWidth = activity.getResources().getDisplayMetrics().widthPixels;
                    int targetWidth = Math.round(screenWidth * 0.90f);
                    WindowManager.LayoutParams lp = w.getAttributes();
                    lp.width = targetWidth;
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    lp.gravity = Gravity.CENTER;
                    w.setAttributes(lp);
                    w.setLayout(targetWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
                    w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                    w.setWindowAnimations(android.R.style.Animation_Dialog);
                }
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        return dialog;
    }

    public static LinearLayout createSheetRoot(@NonNull Context ctx, String title, @Nullable String subtitle, @NonNull Dialog dialog, int bottomInsetPx) {
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setBackground(topRoundedBox(ctx, LiteDashTheme.SURFACE_SHEET, 24f, LiteDashTheme.BORDER_GLASS, 1f));
        int hPad = LiteDashTheme.dp(ctx, 18);
        int topPad = LiteDashTheme.dp(ctx, 10);
        int bPad = LiteDashTheme.dp(ctx, 18) + Math.max(0, bottomInsetPx);
        root.setPadding(hPad, topPad, hPad, bPad);

        // Sleek drag handle pill
        View handle = new View(ctx);
        handle.setBackground(box(ctx, Color.parseColor("#3B4A66"), 3f, Color.TRANSPARENT, 0f));
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(LiteDashTheme.dp(ctx, 38), LiteDashTheme.dp(ctx, 4));
        hLp.gravity = Gravity.CENTER_HORIZONTAL;
        hLp.setMargins(0, 0, 0, LiteDashTheme.dp(ctx, 12));
        handle.setLayoutParams(hLp);
        root.addView(handle);

        root.addView(createDialogHeader(ctx, title, subtitle, dialog));
        root.addView(createHairlineDivider(ctx));
        return root;
    }

    public static LinearLayout createModalRoot(@NonNull Context ctx, String title, @Nullable String subtitle, @NonNull Dialog dialog) {
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.setBackground(box(ctx, LiteDashTheme.SURFACE_SHEET, 22f, LiteDashTheme.BORDER_GLASS, 1f));
        int pad = LiteDashTheme.dp(ctx, 20);
        root.setPadding(pad, pad, pad, pad);
        root.addView(createDialogHeader(ctx, title, subtitle, dialog));
        root.addView(createHairlineDivider(ctx));
        return root;
    }

    private static LinearLayout createDialogHeader(Context ctx, String title, @Nullable String subtitle, Dialog dialog) {
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, LiteDashTheme.dp(ctx, 12));

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(title);
        tvTitle.setTextColor(LiteDashTheme.TEXT_PRIMARY);
        tvTitle.setTextSize(18f);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        textCol.addView(tvTitle);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView tvSub = new TextView(ctx);
            tvSub.setText(subtitle);
            tvSub.setTextColor(LiteDashTheme.TEXT_MUTED);
            tvSub.setTextSize(11.5f);
            tvSub.setPadding(0, LiteDashTheme.dp(ctx, 2), 0, 0);
            textCol.addView(tvSub);
        }

        ImageView btnClose = new ImageView(ctx);
        int btnSize = LiteDashTheme.dp(ctx, 34);
        btnClose.setLayoutParams(new LinearLayout.LayoutParams(btnSize, btnSize));
        btnClose.setScaleType(ImageView.ScaleType.CENTER);
        btnClose.setImageDrawable(LiteDashTheme.createIcon(ctx, LiteDashTheme.IconType.CLOSE, LiteDashTheme.TEXT_SECONDARY, 16f));
        btnClose.setBackground(rippleBox(ctx, LiteDashTheme.SURFACE_ELEVATED, Color.parseColor("#334155"), 17f, LiteDashTheme.BORDER_SUBTLE, 1f));
        btnClose.setOnClickListener(v -> dialog.dismiss());

        header.addView(textCol);
        header.addView(btnClose);
        return header;
    }

    public static View createHairlineDivider(Context ctx) {
        View line = new View(ctx);
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{
                        Color.TRANSPARENT,
                        Color.parseColor("#334766"),
                        Color.TRANSPARENT
                }
        );
        line.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, LiteDashTheme.dp(ctx, 1)));
        lp.setMargins(0, 0, 0, LiteDashTheme.dp(ctx, 12));
        line.setLayoutParams(lp);
        return line;
    }

    public static TextView createSectionHeader(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(LiteDashTheme.TEXT_SECONDARY);
        tv.setTextSize(12f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setLetterSpacing(0.04f);
        tv.setPadding(LiteDashTheme.dp(ctx, 4), LiteDashTheme.dp(ctx, 12), LiteDashTheme.dp(ctx, 4), LiteDashTheme.dp(ctx, 6));
        return tv;
    }

    public static LinearLayout createSectionCard(Context ctx) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(box(ctx, LiteDashTheme.SURFACE_CARD, 16f, LiteDashTheme.BORDER_SUBTLE, 1f));
        int pad = LiteDashTheme.dp(ctx, 14);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, LiteDashTheme.dp(ctx, 12));
        card.setLayoutParams(lp);
        return card;
    }

    public static EditText createInput(Context ctx, String hint, boolean isUri) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setTextColor(LiteDashTheme.TEXT_PRIMARY);
        et.setHintTextColor(LiteDashTheme.TEXT_MUTED);
        et.setTextSize(14f);
        et.setSingleLine(true);
        et.setBackground(box(ctx, LiteDashTheme.SURFACE_INPUT, 12f, LiteDashTheme.BORDER_SUBTLE, 1f));
        int hp = LiteDashTheme.dp(ctx, 14);
        int vp = LiteDashTheme.dp(ctx, 11);
        et.setPadding(hp, vp, hp, vp);
        if (isUri) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        }
        et.setOnFocusChangeListener((v, hasFocus) -> et.setBackground(box(
                ctx,
                LiteDashTheme.SURFACE_INPUT,
                12f,
                hasFocus ? LiteDashTheme.ACCENT_EMERALD : LiteDashTheme.BORDER_SUBTLE,
                1f
        )));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, LiteDashTheme.dp(ctx, 10));
        et.setLayoutParams(lp);
        return et;
    }

    public static LinearLayout createSwitchRow(Context ctx, String title, @Nullable String desc, boolean checked, Switch.OnCheckedChangeListener listener) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, LiteDashTheme.dp(ctx, 4), 0, LiteDashTheme.dp(ctx, 4));

        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(title);
        tvTitle.setTextColor(LiteDashTheme.TEXT_PRIMARY);
        tvTitle.setTextSize(14f);
        left.addView(tvTitle);

        if (desc != null && !desc.isEmpty()) {
            TextView tvDesc = new TextView(ctx);
            tvDesc.setText(desc);
            tvDesc.setTextColor(LiteDashTheme.TEXT_MUTED);
            tvDesc.setTextSize(11.5f);
            tvDesc.setPadding(0, LiteDashTheme.dp(ctx, 2), LiteDashTheme.dp(ctx, 8), 0);
            left.addView(tvDesc);
        }

        Switch sw = new Switch(ctx);
        sw.setChecked(checked);
        sw.setThumbTintList(ColorStateList.valueOf(checked ? LiteDashTheme.ACCENT_EMERALD : Color.parseColor("#CBD5E1")));
        sw.setTrackTintList(ColorStateList.valueOf(checked ? LiteDashTheme.ACCENT_EMERALD_SOFT : Color.parseColor("#2A3548")));
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            sw.setThumbTintList(ColorStateList.valueOf(isChecked ? LiteDashTheme.ACCENT_EMERALD : Color.parseColor("#CBD5E1")));
            sw.setTrackTintList(ColorStateList.valueOf(isChecked ? LiteDashTheme.ACCENT_EMERALD_SOFT : Color.parseColor("#2A3548")));
            if (listener != null) listener.onCheckedChanged(buttonView, isChecked);
        });

        row.addView(left);
        row.addView(sw);
        row.setTag(sw);
        return row;
    }

    public static LinearLayout createSegmentedControl(Context ctx, String[] labels, int initialIndex, OnSegmentSelectedListener listener) {
        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.HORIZONTAL);
        container.setBackground(box(ctx, LiteDashTheme.SURFACE_INPUT, 12f, LiteDashTheme.BORDER_SUBTLE, 1f));
        int pad = LiteDashTheme.dp(ctx, 3);
        container.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.setMargins(0, LiteDashTheme.dp(ctx, 4), 0, LiteDashTheme.dp(ctx, 8));
        container.setLayoutParams(cLp);

        final List<TextView> items = new ArrayList<>();
        final int[] selected = { Math.max(0, Math.min(initialIndex, labels.length - 1)) };

        Runnable refresh = () -> {
            for (int i = 0; i < items.size(); i++) {
                TextView tv = items.get(i);
                boolean active = (i == selected[0]);
                tv.setTextColor(active ? Color.WHITE : LiteDashTheme.TEXT_SECONDARY);
                tv.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                tv.setBackground(active
                        ? box(ctx, LiteDashTheme.ACCENT_EMERALD_SOFT, 9f, LiteDashTheme.ACCENT_EMERALD, 1f)
                        : null);
            }
        };

        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView tv = new TextView(ctx);
            tv.setText(labels[i]);
            tv.setTextSize(12f);
            tv.setGravity(Gravity.CENTER);
            tv.setSingleLine(true);
            tv.setPadding(LiteDashTheme.dp(ctx, 6), LiteDashTheme.dp(ctx, 8), LiteDashTheme.dp(ctx, 6), LiteDashTheme.dp(ctx, 8));
            tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            tv.setOnClickListener(v -> {
                selected[0] = idx;
                refresh.run();
                if (listener != null) listener.onSelected(idx);
            });
            items.add(tv);
            container.addView(tv);
        }
        refresh.run();
        return container;
    }

    public static TextView createPill(Context ctx, String text, int bgColor, int textColor, int borderColor) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(10.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setTextColor(textColor);
        tv.setSingleLine(true);
        tv.setPadding(LiteDashTheme.dp(ctx, 7), LiteDashTheme.dp(ctx, 2.5f), LiteDashTheme.dp(ctx, 7), LiteDashTheme.dp(ctx, 2.5f));
        tv.setBackground(box(ctx, bgColor, 8f, borderColor, 0.8f));
        return tv;
    }

    public static Button createPrimaryButton(Context ctx, String text) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(14f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(LiteDashTheme.dp(ctx, 14), LiteDashTheme.dp(ctx, 11), LiteDashTheme.dp(ctx, 14), LiteDashTheme.dp(ctx, 11));
        b.setBackground(rippleBox(ctx, LiteDashTheme.ACCENT_EMERALD, LiteDashTheme.ACCENT_EMERALD_DARK, 12f, Color.TRANSPARENT, 0f));
        return b;
    }

    public static Button createSecondaryButton(Context ctx, String text, int textColor) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setTextColor(textColor);
        b.setTextSize(13.5f);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setAllCaps(false);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(LiteDashTheme.dp(ctx, 12), LiteDashTheme.dp(ctx, 10), LiteDashTheme.dp(ctx, 12), LiteDashTheme.dp(ctx, 10));
        b.setBackground(rippleBox(ctx, LiteDashTheme.SURFACE_ELEVATED, Color.parseColor("#2A364F"), 12f, LiteDashTheme.BORDER_SUBTLE, 1f));
        return b;
    }

    public static Button createDangerButton(Context ctx, String text) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setTextColor(LiteDashTheme.ACCENT_DANGER);
        b.setTextSize(13.5f);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setAllCaps(false);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(LiteDashTheme.dp(ctx, 12), LiteDashTheme.dp(ctx, 10), LiteDashTheme.dp(ctx, 12), LiteDashTheme.dp(ctx, 10));
        b.setBackground(rippleBox(ctx, LiteDashTheme.ACCENT_DANGER_SOFT, Color.parseColor("#471E24"), 12f, LiteDashTheme.BORDER_DANGER, 1f));
        return b;
    }

    /**
     * Sleek non-blocking floating pill banner shown when an offline cache snapshot is served.
     */
    public static final class OfflineBannerView extends LinearLayout {
        private final TextView tvMessage;
        private final TextView btnRetry;

        public OfflineBannerView(Context ctx, Runnable onRetry) {
            super(ctx);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setBackground(box(ctx, LiteDashTheme.SURFACE_GLASS_HUD, 20f, LiteDashTheme.ACCENT_AMBER, 1f));
            setElevation(LiteDashTheme.dpf(ctx, 8));
            setPadding(LiteDashTheme.dp(ctx, 12), LiteDashTheme.dp(ctx, 7), LiteDashTheme.dp(ctx, 8), LiteDashTheme.dp(ctx, 7));

            View dot = new View(ctx);
            dot.setBackground(box(ctx, LiteDashTheme.ACCENT_AMBER, 4f, Color.TRANSPARENT, 0f));
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(LiteDashTheme.dp(ctx, 7), LiteDashTheme.dp(ctx, 7));
            dLp.setMargins(0, 0, LiteDashTheme.dp(ctx, 8), 0);
            dot.setLayoutParams(dLp);
            addView(dot);

            tvMessage = new TextView(ctx);
            tvMessage.setTextColor(LiteDashTheme.TEXT_PRIMARY);
            tvMessage.setTextSize(12f);
            tvMessage.setSingleLine(true);
            addView(tvMessage);

            btnRetry = new TextView(ctx);
            btnRetry.setText("重试");
            btnRetry.setTextColor(LiteDashTheme.ACCENT_EMERALD);
            btnRetry.setTextSize(12f);
            btnRetry.setTypeface(Typeface.DEFAULT_BOLD);
            btnRetry.setPadding(LiteDashTheme.dp(ctx, 10), LiteDashTheme.dp(ctx, 3), LiteDashTheme.dp(ctx, 10), LiteDashTheme.dp(ctx, 3));
            btnRetry.setBackground(rippleBox(ctx, LiteDashTheme.ACCENT_EMERALD_SOFT, LiteDashTheme.ACCENT_EMERALD_DARK, 12f, LiteDashTheme.ACCENT_EMERALD, 0.8f));
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.setMargins(LiteDashTheme.dp(ctx, 10), 0, LiteDashTheme.dp(ctx, 4), 0);
            btnRetry.setLayoutParams(rLp);
            btnRetry.setOnClickListener(v -> {
                hideAnimated();
                if (onRetry != null) onRetry.run();
            });
            addView(btnRetry);

            ImageView btnDismiss = new ImageView(ctx);
            int ds = LiteDashTheme.dp(ctx, 22);
            btnDismiss.setLayoutParams(new LinearLayout.LayoutParams(ds, ds));
            btnDismiss.setScaleType(ImageView.ScaleType.CENTER);
            btnDismiss.setImageDrawable(LiteDashTheme.createIcon(ctx, LiteDashTheme.IconType.CLOSE, LiteDashTheme.TEXT_MUTED, 12f));
            btnDismiss.setOnClickListener(v -> hideAnimated());
            addView(btnDismiss);

            setVisibility(GONE);
        }

        public void showSnapshotNotice(long savedAtMs) {
            String timeHint = "";
            if (savedAtMs > 0) {
                timeHint = " (" + new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(savedAtMs)) + ")";
            }
            tvMessage.setText("当前离线 · 已展示缓存快照" + timeHint);
            if (getVisibility() != VISIBLE) {
                setAlpha(0f);
                setScaleX(0.92f);
                setScaleY(0.92f);
                setVisibility(VISIBLE);
                animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start();
            }
        }

        public void hideAnimated() {
            if (getVisibility() != VISIBLE) return;
            animate().alpha(0f).setDuration(180).withEndAction(() -> setVisibility(GONE)).start();
        }
    }
}
