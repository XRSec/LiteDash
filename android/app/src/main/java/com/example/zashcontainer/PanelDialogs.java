package com.example.zashcontainer;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.SslErrorHandler;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Obsidian Glass native BottomSheet and Modal Dialog suite:
 * Control Center, Site Editor, System Settings, Quick Jump, Context Menus, and System Prompts.
 */
public class PanelDialogs {

    public interface Host {
        SiteManager getSiteManager();
        PwaManifestManager getPwaManager();
        OfflineCacheManager getCacheManager();
        FaviconManager getFaviconManager();
        WebTabPoolManager getTabPool();
        SafeAreaController getSafeAreaController();
        android.content.SharedPreferences getPrefs();
        boolean isNetworkAvailable();
        void onSwitchToSite(@NonNull SiteItem site, boolean forceRootUrl);
        void onOpenRawUrl(@NonNull String url);
        void onSiteSaved(@NonNull SiteItem site);
        void onSiteDeleted(@NonNull String siteId);
        void onApplyKeepScreenOn();
        void onApplyGlobalSettings();
        void onApplyGlobalProxy();
        void onClearAllCaches();
        void onRequestImportConfigFile();
        void onDownloadImage(@NonNull String imageUrl);
        void onToggleEruda(boolean enabled);
    }

    private final Activity activity;
    private final Host host;
    private Dialog currentDialog;

    public PanelDialogs(@NonNull Activity activity, @NonNull Host host) {
        this.activity = activity;
        this.host = host;
    }

    public boolean dismissIfShowing() {
        if (currentDialog != null && currentDialog.isShowing()) {
            currentDialog.dismiss();
            currentDialog = null;
            return true;
        }
        return false;
    }

    private Dialog openBottomSheet(float heightRatio) {
        dismissIfShowing();
        currentDialog = UiKit.createBottomSheetDialog(activity, heightRatio);
        return currentDialog;
    }

    private Dialog openCompactModal() {
        dismissIfShowing();
        currentDialog = UiKit.createCompactDialog(activity);
        return currentDialog;
    }

    // =========================================================================
    // 1. Control Center BottomSheet
    // =========================================================================
    public void showControlCenter() {
        Dialog dialog = openBottomSheet(0.84f);
        int bottomInset = host.getSafeAreaController().getNavBottomPx();
        LinearLayout root = UiKit.createSheetRoot(activity, "轻舟控制台", "长按悬浮球左右滑动可零重载秒切站点", dialog, bottomInset);

        // Compact status pill strip
        LinearLayout statusRow = new LinearLayout(activity);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 12));
        statusRow.setLayoutParams(srLp);

        int aliveCount = host.getTabPool().getAliveCount();
        int maxKeep = host.getTabPool().getMaxKeepAlive();
        String cacheSize = formatBytes(host.getCacheManager().getCacheSizeBytes());
        boolean online = host.isNetworkAvailable();

        statusRow.addView(createStatusChip("保活 " + aliveCount + "/" + maxKeep, LiteDashTheme.ACCENT_EMERALD_SOFT, LiteDashTheme.ACCENT_EMERALD));
        statusRow.addView(createStatusChip("缓存 " + cacheSize, LiteDashTheme.ACCENT_ICE_SOFT, LiteDashTheme.ACCENT_ICE));
        statusRow.addView(createStatusChip(online ? "网络在线" : "离线模式",
                online ? LiteDashTheme.SURFACE_ELEVATED : LiteDashTheme.ACCENT_AMBER_SOFT,
                online ? LiteDashTheme.TEXT_SECONDARY : LiteDashTheme.ACCENT_AMBER));
        root.addView(statusRow);

        // Rounded search input
        EditText searchInput = UiKit.createInput(activity, "搜索站点名称、IP 或直接输入网址...", false);
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            String q = searchInput.getText().toString().trim();
            if (!q.isEmpty()) {
                dialog.dismiss();
                host.onOpenRawUrl(SiteUrlHelper.normalizeUrl(q));
                return true;
            }
            return false;
        });
        root.addView(searchInput);

        // Bookmark current unbookmarked page card
        WebView activeWv = host.getTabPool().getActiveWebView();
        String activeUrl = activeWv != null ? activeWv.getUrl() : null;
        String activeTitle = activeWv != null ? activeWv.getTitle() : null;
        if (SiteUrlHelper.isHttpUrl(activeUrl) && !activeUrl.startsWith("http://localhost")) {
            if (host.getSiteManager().findSiteByUrl(activeUrl) == null) {
                Button btnSaveCur = UiKit.createSecondaryButton(
                        activity,
                        "收藏当前页面：" + (activeTitle != null && !activeTitle.isEmpty() ? activeTitle : SiteUrlHelper.extractDisplayHost(activeUrl)),
                        LiteDashTheme.ACCENT_ICE
                );
                LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                scLp.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 10));
                btnSaveCur.setLayoutParams(scLp);
                btnSaveCur.setOnClickListener(v -> {
                    dialog.dismiss();
                    showSiteEditor(-1, activeTitle != null ? activeTitle : "新站点", activeUrl);
                });
                root.addView(btnSaveCur);
            }
        }

        // Scrollable site list
        ScrollView scrollView = new ScrollView(activity);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setFillViewport(true);
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout listLayout = new LinearLayout(activity);
        listLayout.setOrientation(LinearLayout.VERTICAL);

        // Direct jump hint card (shown when typing URL/IP in search box)
        LinearLayout directCard = new LinearLayout(activity);
        directCard.setOrientation(LinearLayout.HORIZONTAL);
        directCard.setGravity(Gravity.CENTER_VERTICAL);
        directCard.setPadding(LiteDashTheme.dp(activity, 14), LiteDashTheme.dp(activity, 12),
                LiteDashTheme.dp(activity, 14), LiteDashTheme.dp(activity, 12));
        directCard.setBackground(UiKit.rippleBox(activity, LiteDashTheme.ACCENT_ICE_SOFT, Color.parseColor("#1D3C5C"), 14f, LiteDashTheme.BORDER_ICE, 1f));
        LinearLayout.LayoutParams dcLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dcLp.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 10));
        directCard.setLayoutParams(dcLp);
        directCard.setVisibility(View.GONE);

        ImageView directIcon = new ImageView(activity);
        directIcon.setImageDrawable(LiteDashTheme.createIcon(activity, LiteDashTheme.IconType.GLOBE, LiteDashTheme.ACCENT_ICE, 18f));
        LinearLayout.LayoutParams diLp = new LinearLayout.LayoutParams(LiteDashTheme.dp(activity, 22), LiteDashTheme.dp(activity, 22));
        diLp.setMargins(0, 0, LiteDashTheme.dp(activity, 10), 0);
        directIcon.setLayoutParams(diLp);
        directCard.addView(directIcon);

        TextView directText = new TextView(activity);
        directText.setTextColor(LiteDashTheme.ACCENT_ICE);
        directText.setTextSize(13.5f);
        directText.setTypeface(Typeface.DEFAULT_BOLD);
        directCard.addView(directText);

        directCard.setOnClickListener(v -> {
            String q = searchInput.getText().toString().trim();
            if (!q.isEmpty()) {
                dialog.dismiss();
                host.onOpenRawUrl(SiteUrlHelper.normalizeUrl(q));
            }
        });
        listLayout.addView(directCard);

        List<SiteItem> rawSites = host.getSiteManager().getSites();
        SiteItem activeSite = host.getTabPool().getActiveSite();
        String activeTabKey = host.getTabPool().getActiveTabKey();
        String activeSiteId = activeSite != null ? activeSite.getId() : null;
        if (activeSiteId == null && activeUrl != null) {
            SiteItem matchedByUrl = host.getSiteManager().findSiteByUrl(activeUrl);
            if (matchedByUrl != null) {
                activeSiteId = matchedByUrl.getId();
            }
        }
        List<SiteOrderHelper.IndexedSite> sortedSites = SiteOrderHelper.sortForControlCenter(
                rawSites, activeSiteId, host.getTabPool().getMruSiteIds()
        );
        List<SiteItem> ephemeralTabs = host.getTabPool().getEphemeralOpenSiteSnapshots();
        List<View> cardViews = new ArrayList<>();
        List<View> sectionHeaders = new ArrayList<>();

        if (sortedSites.isEmpty() && ephemeralTabs.isEmpty()) {
            TextView empty = new TextView(activity);
            empty.setText("暂无已保存站点\n点击下方「添加站点」开始部署");
            empty.setTextColor(LiteDashTheme.TEXT_MUTED);
            empty.setTextSize(13.5f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, LiteDashTheme.dp(activity, 40), 0, LiteDashTheme.dp(activity, 40));
            listLayout.addView(empty);
        } else {
            int savedActiveCount = 0;
            for (SiteOrderHelper.IndexedSite entry : sortedSites) {
                if (entry.isCurrent || entry.isAlive) {
                    savedActiveCount++;
                }
            }
            int activeSectionCount = savedActiveCount + ephemeralTabs.size();
            int inactiveSectionCount = sortedSites.size() - savedActiveCount;
            boolean showActiveHeader = activeSectionCount > 0;
            boolean showInactiveHeader = activeSectionCount > 0 && inactiveSectionCount > 0;
            boolean addedActiveHeader = false;
            boolean addedInactiveHeader = false;

            if (showActiveHeader) {
                View hdrRow = createActiveGroupHeaderRow(dialog, activeSectionCount);
                sectionHeaders.add(hdrRow);
                listLayout.addView(hdrRow);
                addedActiveHeader = true;
            }

            // Ephemeral (temporary URL) open sessions first if currently active
            for (SiteItem eph : ephemeralTabs) {
                boolean isCurrentEph = eph.getId().equals(activeTabKey);
                if (isCurrentEph) {
                    View card = buildEphemeralTabCard(dialog, eph, true);
                    card.setTag((eph.getName() + " " + eph.getUrl()).toLowerCase(Locale.ROOT));
                    cardViews.add(card);
                    listLayout.addView(card);
                }
            }

            for (SiteOrderHelper.IndexedSite entry : sortedSites) {
                SiteItem site = entry.site;
                boolean isCurrent = entry.isCurrent
                        || (activeSite != null && site.getId().equals(activeSite.getId()))
                        || (activeUrl != null && (SiteUrlHelper.matchesSite(activeUrl, site.getUrl())
                        || (!site.getWanUrl().isEmpty() && SiteUrlHelper.matchesSite(activeUrl, site.getWanUrl()))));
                boolean isGroupActive = isCurrent || entry.isAlive;

                if (!isGroupActive && !addedInactiveHeader) {
                    // Render remaining background ephemeral tabs before inactive sites
                    for (SiteItem eph : ephemeralTabs) {
                        if (!eph.getId().equals(activeTabKey)) {
                            View card = buildEphemeralTabCard(dialog, eph, false);
                            card.setTag((eph.getName() + " " + eph.getUrl()).toLowerCase(Locale.ROOT));
                            cardViews.add(card);
                            listLayout.addView(card);
                        }
                    }
                    if (showInactiveHeader) {
                        TextView hdr = createListGroupLabel("其他站点 (" + inactiveSectionCount + ")", LiteDashTheme.TEXT_MUTED);
                        sectionHeaders.add(hdr);
                        listLayout.addView(hdr);
                    }
                    addedInactiveHeader = true;
                }

                // Always pass entry.originalIndex so Edit / Delete / Reorder / Default target the exact SiteManager slot
                View card = buildSiteCard(dialog, entry.originalIndex, site, isCurrent);
                card.setTag((site.getName() + " " + site.getUrl() + " " + site.getWanUrl()).toLowerCase(Locale.ROOT));
                cardViews.add(card);
                listLayout.addView(card);
            }

            // If all saved sites were active, append background ephemeral tabs at the end of active section
            if (!addedInactiveHeader) {
                for (SiteItem eph : ephemeralTabs) {
                    if (!eph.getId().equals(activeTabKey)) {
                        View card = buildEphemeralTabCard(dialog, eph, false);
                        card.setTag((eph.getName() + " " + eph.getUrl()).toLowerCase(Locale.ROOT));
                        cardViews.add(card);
                        listLayout.addView(card);
                    }
                }
            }
        }

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                String query = s.toString().trim().toLowerCase(Locale.ROOT);
                for (View hdr : sectionHeaders) {
                    hdr.setVisibility(query.isEmpty() ? View.VISIBLE : View.GONE);
                }
                for (View cv : cardViews) {
                    String tag = (String) cv.getTag();
                    cv.setVisibility((tag == null || tag.contains(query)) ? View.VISIBLE : View.GONE);
                }
                if (!query.isEmpty() && (query.contains(".") || query.contains(":") || query.contains("/"))) {
                    directText.setText("直接访问 " + s.toString().trim());
                    directCard.setVisibility(View.VISIBLE);
                } else {
                    directCard.setVisibility(View.GONE);
                }
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        scrollView.addView(listLayout);
        root.addView(scrollView);

        // Bottom primary action bar
        LinearLayout bottomBar = new LinearLayout(activity);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setPadding(0, LiteDashTheme.dp(activity, 12), 0, 0);

        Button btnAdd = UiKit.createPrimaryButton(activity, "+ 添加站点");
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f);
        addLp.setMargins(0, 0, LiteDashTheme.dp(activity, 8), 0);
        btnAdd.setLayoutParams(addLp);
        btnAdd.setOnClickListener(v -> {
            dialog.dismiss();
            showSiteEditor(-1, null, null);
        });

        Button btnQuick = UiKit.createSecondaryButton(activity, "快速直达", LiteDashTheme.ACCENT_ICE);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        qLp.setMargins(0, 0, LiteDashTheme.dp(activity, 8), 0);
        btnQuick.setLayoutParams(qLp);
        btnQuick.setOnClickListener(v -> {
            dialog.dismiss();
            showQuickJumpSheet();
        });

        Button btnSettings = UiKit.createSecondaryButton(activity, "设置", LiteDashTheme.TEXT_PRIMARY);
        btnSettings.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f));
        btnSettings.setOnClickListener(v -> {
            dialog.dismiss();
            showSettingsSheet();
        });

        bottomBar.addView(btnAdd);
        bottomBar.addView(btnQuick);
        bottomBar.addView(btnSettings);
        root.addView(bottomBar);

        dialog.setContentView(root);
        dialog.show();
    }

    private TextView createListGroupLabel(String text, int color) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setLetterSpacing(0.03f);
        tv.setPadding(LiteDashTheme.dp(activity, 4), LiteDashTheme.dp(activity, 6),
                LiteDashTheme.dp(activity, 4), LiteDashTheme.dp(activity, 6));
        return tv;
    }

    private LinearLayout createActiveGroupHeaderRow(Dialog parentDialog, int activeCount) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(LiteDashTheme.dp(activity, 4), LiteDashTheme.dp(activity, 4),
                LiteDashTheme.dp(activity, 2), LiteDashTheme.dp(activity, 6));

        TextView tv = new TextView(activity);
        tv.setText("● 已打开会话 (" + activeCount + ")");
        tv.setTextColor(LiteDashTheme.ACCENT_EMERALD);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setLetterSpacing(0.03f);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tv);

        if (activeCount >= 2) {
            TextView btnCloseOthers = UiKit.createPill(
                    activity,
                    "关闭其他后台",
                    LiteDashTheme.ACCENT_DANGER_SOFT,
                    LiteDashTheme.ACCENT_DANGER,
                    LiteDashTheme.BORDER_DANGER
            );
            btnCloseOthers.setPadding(LiteDashTheme.dp(activity, 9), LiteDashTheme.dp(activity, 4),
                    LiteDashTheme.dp(activity, 9), LiteDashTheme.dp(activity, 4));
            btnCloseOthers.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                int closed = host.getTabPool().closeOtherBackgroundTabs();
                if (closed > 0) {
                    Toast.makeText(activity, "已关闭 " + closed + " 个后台标签页", Toast.LENGTH_SHORT).show();
                }
                parentDialog.dismiss();
                showControlCenter();
            });
            row.addView(btnCloseOthers);
        }
        return row;
    }

    private View buildEphemeralTabCard(Dialog parentDialog, SiteItem eph, boolean isCurrent) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        int hp = LiteDashTheme.dp(activity, 12);
        int vp = LiteDashTheme.dp(activity, 11);
        card.setPadding(hp, vp, hp, vp);
        card.setBackground(UiKit.rippleBox(
                activity,
                isCurrent ? LiteDashTheme.SURFACE_CARD_ACTIVE : LiteDashTheme.SURFACE_CARD,
                Color.parseColor("#24334C"),
                16f,
                isCurrent ? LiteDashTheme.ACCENT_EMERALD : LiteDashTheme.BORDER_SUBTLE,
                isCurrent ? 1.3f : 1f
        ));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 9));
        card.setLayoutParams(lp);

        // Globe badge
        ImageView icon = new ImageView(activity);
        int avSize = LiteDashTheme.dp(activity, 42);
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(avSize, avSize);
        avLp.setMargins(0, 0, LiteDashTheme.dp(activity, 12), 0);
        icon.setLayoutParams(avLp);
        icon.setScaleType(ImageView.ScaleType.CENTER);
        icon.setImageDrawable(LiteDashTheme.createIcon(activity, LiteDashTheme.IconType.GLOBE, LiteDashTheme.ACCENT_ICE, 18f));
        icon.setBackground(UiKit.box(activity, LiteDashTheme.ACCENT_ICE_SOFT, 13f, LiteDashTheme.BORDER_ICE, 1f));
        card.addView(icon);

        LinearLayout info = new LinearLayout(activity);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvName = new TextView(activity);
        tvName.setText(eph.getName());
        tvName.setTextColor(LiteDashTheme.TEXT_PRIMARY);
        tvName.setTextSize(15f);
        tvName.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tvName.setSingleLine(true);
        tvName.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(tvName);

        TextView tvHost = new TextView(activity);
        tvHost.setText(SiteUrlHelper.extractDisplayHost(eph.getUrl()));
        tvHost.setTextColor(LiteDashTheme.ACCENT_ICE);
        tvHost.setTextSize(11.5f);
        tvHost.setTypeface(Typeface.MONOSPACE);
        tvHost.setSingleLine(true);
        tvHost.setEllipsize(TextUtils.TruncateAt.END);
        tvHost.setPadding(0, LiteDashTheme.dp(activity, 2), 0, LiteDashTheme.dp(activity, 4));
        info.addView(tvHost);

        LinearLayout tags = new LinearLayout(activity);
        tags.setOrientation(LinearLayout.HORIZONTAL);
        addCompactTag(tags, isCurrent ? "当前 · 临时会话" : "保活 · 临时会话", LiteDashTheme.ACCENT_ICE_SOFT, LiteDashTheme.ACCENT_ICE);
        info.addView(tags);
        card.addView(info);

        ImageView btnClose = createCardCloseButton(parentDialog, eph.getId(), eph.getName());
        card.addView(btnClose);

        card.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            parentDialog.dismiss();
            host.onSwitchToSite(eph, false);
        });
        return card;
    }

    private ImageView createCardCloseButton(Dialog parentDialog, String tabKey, String displayName) {
        ImageView btnClose = new ImageView(activity);
        int btnSize = LiteDashTheme.dp(activity, 34);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(btnSize, btnSize);
        cLp.setMargins(LiteDashTheme.dp(activity, 6), 0, 0, 0);
        btnClose.setLayoutParams(cLp);
        btnClose.setContentDescription("关闭标签页");
        btnClose.setScaleType(ImageView.ScaleType.CENTER);
        btnClose.setImageDrawable(LiteDashTheme.createIcon(activity, LiteDashTheme.IconType.CLOSE, LiteDashTheme.ACCENT_DANGER, 14f));
        btnClose.setBackground(UiKit.rippleBox(activity, LiteDashTheme.ACCENT_DANGER_SOFT, Color.parseColor("#4D232A"), 10f, LiteDashTheme.BORDER_DANGER, 1f));
        btnClose.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            boolean closed = host.getTabPool().closeTab(tabKey);
            if (closed) {
                Toast.makeText(activity, "已关闭「" + displayName + "」标签页", Toast.LENGTH_SHORT).show();
            }
            parentDialog.dismiss();
            showControlCenter();
        });
        return btnClose;
    }

    private View buildSiteCard(Dialog parentDialog, int index, SiteItem site, boolean isActive) {
        boolean isAlive = host.getTabPool().isSiteAlive(site.getId());

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        int hp = LiteDashTheme.dp(activity, 12);
        int vp = LiteDashTheme.dp(activity, 11);
        card.setPadding(hp, vp, hp, vp);
        card.setBackground(UiKit.rippleBox(
                activity,
                isActive ? LiteDashTheme.SURFACE_CARD_ACTIVE : LiteDashTheme.SURFACE_CARD,
                Color.parseColor("#24334C"),
                16f,
                isActive ? LiteDashTheme.ACCENT_EMERALD : LiteDashTheme.BORDER_SUBTLE,
                isActive ? 1.3f : 1f
        ));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 9));
        card.setLayoutParams(lp);

        // Avatar with Favicon + Keep-Alive green dot
        FrameLayout avatarWrap = new FrameLayout(activity);
        int avSize = LiteDashTheme.dp(activity, 42);
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(avSize, avSize);
        avLp.setMargins(0, 0, LiteDashTheme.dp(activity, 12), 0);
        avatarWrap.setLayoutParams(avLp);

        TextView tvLetter = new TextView(activity);
        String name = site.getName();
        String initial = (name != null && !name.isEmpty()) ? name.substring(0, 1).toUpperCase(Locale.ROOT) : "L";
        int gradIdx = Math.abs((name != null ? name : "").hashCode()) % LiteDashTheme.AVATAR_GRADIENTS.length;
        tvLetter.setText(initial);
        tvLetter.setTextColor(Color.WHITE);
        tvLetter.setTextSize(15.5f);
        tvLetter.setTypeface(Typeface.DEFAULT_BOLD);
        tvLetter.setGravity(Gravity.CENTER);
        tvLetter.setBackground(UiKit.gradientBox(activity, LiteDashTheme.AVATAR_GRADIENTS[gradIdx], 13f, Color.TRANSPARENT, 0f));
        tvLetter.setLayoutParams(new FrameLayout.LayoutParams(avSize, avSize));
        avatarWrap.addView(tvLetter);

        ImageView ivFavicon = new ImageView(activity);
        ivFavicon.setLayoutParams(new FrameLayout.LayoutParams(avSize, avSize));
        ivFavicon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int fPad = LiteDashTheme.dp(activity, 6);
        ivFavicon.setPadding(fPad, fPad, fPad, fPad);
        ivFavicon.setBackground(UiKit.box(activity, LiteDashTheme.SURFACE_ELEVATED, 13f, LiteDashTheme.BORDER_SUBTLE, 1f));
        ivFavicon.setVisibility(View.GONE);
        avatarWrap.addView(ivFavicon);

        FaviconManager fm = host.getFaviconManager();
        if (fm != null) {
            Bitmap cached = fm.getCachedFavicon(site.getUrl());
            if (cached != null) {
                ivFavicon.setImageBitmap(cached);
                ivFavicon.setVisibility(View.VISIBLE);
                tvLetter.setVisibility(View.GONE);
            } else {
                fm.loadFavicon(site.getUrl(), bm -> {
                    if (bm != null) {
                        ivFavicon.setImageBitmap(bm);
                        ivFavicon.setVisibility(View.VISIBLE);
                        tvLetter.setVisibility(View.GONE);
                    }
                });
            }
        }

        if (isAlive) {
            View aliveDot = new View(activity);
            int dSize = LiteDashTheme.dp(activity, 10);
            FrameLayout.LayoutParams dLp = new FrameLayout.LayoutParams(dSize, dSize);
            dLp.gravity = Gravity.BOTTOM | Gravity.END;
            aliveDot.setLayoutParams(dLp);
            aliveDot.setBackground(UiKit.box(activity, LiteDashTheme.ACCENT_EMERALD, 5f,
                    isActive ? LiteDashTheme.SURFACE_CARD_ACTIVE : LiteDashTheme.SURFACE_CARD, 1.5f));
            avatarWrap.addView(aliveDot);
        }

        // Info column
        LinearLayout info = new LinearLayout(activity);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout titleRow = new LinearLayout(activity);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvName = new TextView(activity);
        tvName.setText(site.getName());
        tvName.setTextColor(LiteDashTheme.TEXT_PRIMARY);
        tvName.setTextSize(15f);
        tvName.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tvName.setSingleLine(true);
        tvName.setEllipsize(TextUtils.TruncateAt.END);
        tvName.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleRow.addView(tvName);

        TextView tvLatency = UiKit.createPill(activity, "...", LiteDashTheme.SURFACE_ELEVATED, LiteDashTheme.TEXT_MUTED, LiteDashTheme.BORDER_SUBTLE);
        LinearLayout.LayoutParams latLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        latLp.setMargins(LiteDashTheme.dp(activity, 6), 0, 0, 0);
        tvLatency.setLayoutParams(latLp);
        titleRow.addView(tvLatency);

        probeLatencyBadge(site, tvLatency);
        info.addView(titleRow);

        TextView tvHost = new TextView(activity);
        tvHost.setText(SiteUrlHelper.extractDisplayHost(site.getUrl()));
        tvHost.setTextColor(isActive ? LiteDashTheme.ACCENT_ICE : LiteDashTheme.TEXT_SECONDARY);
        tvHost.setTextSize(11.5f);
        tvHost.setTypeface(Typeface.MONOSPACE);
        tvHost.setSingleLine(true);
        tvHost.setEllipsize(TextUtils.TruncateAt.END);
        tvHost.setPadding(0, LiteDashTheme.dp(activity, 2), 0, LiteDashTheme.dp(activity, 4));
        info.addView(tvHost);

        // Compact metadata tag row
        LinearLayout tagsRow = new LinearLayout(activity);
        tagsRow.setOrientation(LinearLayout.HORIZONTAL);
        tagsRow.setGravity(Gravity.CENTER_VERTICAL);

        if (isActive) {
            addCompactTag(tagsRow, "当前", LiteDashTheme.ACCENT_EMERALD_SOFT, LiteDashTheme.ACCENT_EMERALD);
        } else if (isAlive) {
            addCompactTag(tagsRow, "保活中", LiteDashTheme.ACCENT_EMERALD_SOFT, LiteDashTheme.ACCENT_EMERALD);
        }
        if (site.isDefault()) {
            addCompactTag(tagsRow, "默认", LiteDashTheme.ACCENT_AMBER_SOFT, LiteDashTheme.ACCENT_AMBER);
        }
        if (!site.getWanUrl().isEmpty()) {
            addCompactTag(tagsRow, "双线", LiteDashTheme.ACCENT_ICE_SOFT, LiteDashTheme.ACCENT_ICE);
        }
        if (site.hasCustomProxy()) {
            addCompactTag(tagsRow, "代理", LiteDashTheme.ACCENT_VIOLET_SOFT, LiteDashTheme.ACCENT_VIOLET);
        }
        if (site.getCacheMode() == SiteItem.CACHE_MODE_DIRECT) {
            addCompactTag(tagsRow, "直通", LiteDashTheme.SURFACE_ELEVATED, LiteDashTheme.TEXT_SECONDARY);
        } else if (site.getCacheMode() == SiteItem.CACHE_MODE_OFFLINE_FIRST) {
            addCompactTag(tagsRow, "离线优先", LiteDashTheme.ACCENT_AMBER_SOFT, LiteDashTheme.ACCENT_AMBER);
        }
        if (tagsRow.getChildCount() > 0) {
            info.addView(tagsRow);
        }

        // Single clean edit icon button
        ImageView btnEdit = new ImageView(activity);
        int btnSize = LiteDashTheme.dp(activity, 34);
        LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(btnSize, btnSize);
        editLp.setMargins(LiteDashTheme.dp(activity, 8), 0, 0, 0);
        btnEdit.setLayoutParams(editLp);
        btnEdit.setScaleType(ImageView.ScaleType.CENTER);
        btnEdit.setImageDrawable(LiteDashTheme.createIcon(activity, LiteDashTheme.IconType.EDIT, LiteDashTheme.TEXT_SECONDARY, 15f));
        btnEdit.setBackground(UiKit.rippleBox(activity, LiteDashTheme.SURFACE_ELEVATED, Color.parseColor("#334155"), 10f, LiteDashTheme.BORDER_SUBTLE, 1f));
        btnEdit.setOnClickListener(v -> {
            parentDialog.dismiss();
            showSiteEditor(index, null, null);
        });

        card.addView(avatarWrap);
        card.addView(info);
        if (isAlive) {
            card.addView(createCardCloseButton(parentDialog, site.getId(), site.getName()));
        }
        card.addView(btnEdit);

        card.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            parentDialog.dismiss();
            host.onSwitchToSite(site, false);
        });
        card.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            parentDialog.dismiss();
            showSiteActionSheet(index, site);
            return true;
        });

        return card;
    }

    private void probeLatencyBadge(SiteItem site, TextView badge) {
        if (!site.getWanUrl().isEmpty()) {
            host.getSiteManager().probeSiteDual(site, (lanLat, wanLat) -> {
                if (lanLat >= 0) {
                    int color = lanLat < 80 ? LiteDashTheme.ACCENT_EMERALD : (lanLat < 250 ? LiteDashTheme.ACCENT_AMBER : LiteDashTheme.ACCENT_DANGER);
                    badge.setText(lanLat + "ms");
                    badge.setTextColor(color);
                    badge.setBackground(UiKit.box(activity, LiteDashTheme.SURFACE_ELEVATED, 8f, color, 0.8f));
                } else if (wanLat >= 0) {
                    badge.setText("公网 " + wanLat + "ms");
                    badge.setTextColor(LiteDashTheme.ACCENT_ICE);
                    badge.setBackground(UiKit.box(activity, LiteDashTheme.ACCENT_ICE_SOFT, 8f, LiteDashTheme.ACCENT_ICE, 0.8f));
                } else {
                    badge.setText("离线");
                    badge.setTextColor(LiteDashTheme.TEXT_MUTED);
                    badge.setBackground(UiKit.box(activity, LiteDashTheme.SURFACE_ELEVATED, 8f, LiteDashTheme.BORDER_SUBTLE, 0.8f));
                }
            });
        } else {
            host.getSiteManager().probeSiteLatency(site.getUrl(), lat -> {
                if (lat >= 0) {
                    int color = lat < 80 ? LiteDashTheme.ACCENT_EMERALD : (lat < 250 ? LiteDashTheme.ACCENT_AMBER : LiteDashTheme.ACCENT_DANGER);
                    badge.setText(lat + "ms");
                    badge.setTextColor(color);
                    badge.setBackground(UiKit.box(activity, LiteDashTheme.SURFACE_ELEVATED, 8f, color, 0.8f));
                } else {
                    badge.setText("离线");
                    badge.setTextColor(LiteDashTheme.TEXT_MUTED);
                    badge.setBackground(UiKit.box(activity, LiteDashTheme.SURFACE_ELEVATED, 8f, LiteDashTheme.BORDER_SUBTLE, 0.8f));
                }
            });
        }
    }

    // =========================================================================
    // 2. Site Add / Edit BottomSheet
    // =========================================================================
    public void showSiteEditor(int index, @Nullable String prefillName, @Nullable String prefillUrl) {
        boolean isEdit = index >= 0;
        SiteItem editing = null;
        if (isEdit) {
            List<SiteItem> sites = host.getSiteManager().getSites();
            if (index < sites.size()) {
                editing = sites.get(index);
            }
        }
        final SiteItem existingItem = editing;

        Dialog dialog = openBottomSheet(0.88f);
        int bottomInset = host.getSafeAreaController().getNavBottomPx();
        LinearLayout root = UiKit.createSheetRoot(activity, isEdit ? "编辑站点" : "添加站点", "按模块配置安全区、缓存策略与网络通道", dialog, bottomInset);

        ScrollView sv = new ScrollView(activity);
        sv.setVerticalScrollBarEnabled(false);
        sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);

        // Card 1: Basic Info
        form.addView(UiKit.createSectionHeader(activity, "基础信息与双线路由"));
        LinearLayout basicCard = UiKit.createSectionCard(activity);

        EditText nameInput = UiKit.createInput(activity, "站点名称（如：OpenWrt 路由 / MBot）", false);
        EditText urlInput = UiKit.createInput(activity, "内网主地址（如 http://192.168.5.1）", true);
        EditText wanInput = UiKit.createInput(activity, "备用公网 / Tailscale / DDNS 地址（可选）", true);

        if (existingItem != null) {
            nameInput.setText(existingItem.getName());
            urlInput.setText(existingItem.getUrl());
            wanInput.setText(existingItem.getWanUrl());
        } else {
            if (prefillName != null) nameInput.setText(prefillName);
            if (prefillUrl != null) urlInput.setText(prefillUrl);
        }

        final boolean[] autoRouteVal = { existingItem == null || existingItem.isAutoRoute() };
        LinearLayout autoRouteRow = UiKit.createSwitchRow(activity, "智能内外网选路", "优先探测内网，不可达时自动切换备用公网",
                autoRouteVal[0], (btn, checked) -> autoRouteVal[0] = checked);

        basicCard.addView(nameInput);
        basicCard.addView(urlInput);
        basicCard.addView(wanInput);
        basicCard.addView(autoRouteRow);
        form.addView(basicCard);

        // Card 2: Display & Safe Area
        form.addView(UiKit.createSectionHeader(activity, "显示与安全区适配"));
        LinearLayout displayCard = UiKit.createSectionCard(activity);

        final int[] topModeVal = { existingItem != null ? existingItem.getTopPaddingMode() : SiteItem.TOP_MODE_SMART_BAR };
        int initialTopSegment = topModeToSegment(topModeVal[0]);
        TextView tvTopDesc = new TextView(activity);
        tvTopDesc.setTextColor(LiteDashTheme.TEXT_MUTED);
        tvTopDesc.setTextSize(11.5f);
        tvTopDesc.setPadding(0, 0, 0, LiteDashTheme.dp(activity, 8));
        updateTopModeDescription(tvTopDesc, topModeVal[0]);

        LinearLayout topSeg = UiKit.createSegmentedControl(activity,
                new String[]{ "智能安全顶栏", "纯沉浸透传", "极简全屏" },
                initialTopSegment,
                segIdx -> {
                    topModeVal[0] = segmentToTopMode(segIdx);
                    updateTopModeDescription(tvTopDesc, topModeVal[0]);
                });
        displayCard.addView(topSeg);
        displayCard.addView(tvTopDesc);

        final int[] zoomLevels = new int[]{ 80, 100, 115, 130, 150 };
        final int[] zoomVal = { existingItem != null ? existingItem.getTextZoom() : 100 };
        int initialZoomIdx = 1;
        for (int i = 0; i < zoomLevels.length; i++) {
            if (zoomLevels[i] == zoomVal[0]) initialZoomIdx = i;
        }
        TextView tvZoomLbl = new TextView(activity);
        tvZoomLbl.setText("字体与页面缩放");
        tvZoomLbl.setTextColor(LiteDashTheme.TEXT_SECONDARY);
        tvZoomLbl.setTextSize(12f);
        displayCard.addView(tvZoomLbl);
        displayCard.addView(UiKit.createSegmentedControl(activity,
                new String[]{ "80%", "100%", "115%", "130%", "150%" },
                initialZoomIdx,
                segIdx -> zoomVal[0] = zoomLevels[segIdx]));

        final boolean[] forceDarkVal = { existingItem != null && existingItem.isForceDark() };
        displayCard.addView(UiKit.createSwitchRow(activity, "站点强制暗色", "适合未适配夜间的老旧后台页面",
                forceDarkVal[0], (btn, checked) -> forceDarkVal[0] = checked));
        form.addView(displayCard);

        // Card 3: Cache & Network
        form.addView(UiKit.createSectionHeader(activity, "缓存策略与网络代理"));
        LinearLayout netCard = UiKit.createSectionCard(activity);

        final int[] cacheModeVal = { existingItem != null ? existingItem.getCacheMode() : SiteItem.CACHE_MODE_SMART };
        TextView tvCacheDesc = new TextView(activity);
        tvCacheDesc.setTextColor(LiteDashTheme.TEXT_MUTED);
        tvCacheDesc.setTextSize(11.5f);
        tvCacheDesc.setPadding(0, 0, 0, LiteDashTheme.dp(activity, 8));
        updateCacheModeDescription(tvCacheDesc, cacheModeVal[0]);

        netCard.addView(UiKit.createSegmentedControl(activity,
                new String[]{ "智能跟随+离线回退", "原生直通", "离线优先" },
                cacheModeVal[0],
                segIdx -> {
                    cacheModeVal[0] = segIdx;
                    updateCacheModeDescription(tvCacheDesc, segIdx);
                }));
        netCard.addView(tvCacheDesc);

        LinearLayout proxyRow = new LinearLayout(activity);
        proxyRow.setOrientation(LinearLayout.HORIZONTAL);
        EditText proxyHostInput = UiKit.createInput(activity, "专属代理 IP（可选）", false);
        LinearLayout.LayoutParams phLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2.2f);
        phLp.setMargins(0, 0, LiteDashTheme.dp(activity, 8), LiteDashTheme.dp(activity, 10));
        proxyHostInput.setLayoutParams(phLp);

        EditText proxyPortInput = UiKit.createInput(activity, "端口", false);
        proxyPortInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ppLp.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 10));
        proxyPortInput.setLayoutParams(ppLp);

        EditText uaInput = UiKit.createInput(activity, "自定义 User-Agent（留空使用默认）", false);
        if (existingItem != null) {
            proxyHostInput.setText(existingItem.getProxyHost());
            proxyPortInput.setText(existingItem.getProxyPort());
            uaInput.setText(existingItem.getUa());
        }

        proxyRow.addView(proxyHostInput);
        proxyRow.addView(proxyPortInput);
        netCard.addView(proxyRow);
        netCard.addView(uaInput);
        form.addView(netCard);

        // Card 4: Hardware Permissions
        form.addView(UiKit.createSectionHeader(activity, "站点硬件权限"));
        LinearLayout permCard = UiKit.createSectionCard(activity);
        final String[] permCam = { existingItem != null ? existingItem.getPermCamera() : "ask" };
        final String[] permAud = { existingItem != null ? existingItem.getPermAudio() : "ask" };
        final String[] permGeo = { existingItem != null ? existingItem.getPermGeo() : "ask" };

        permCard.addView(createPermissionRow("相机 / 扫码", permCam));
        permCard.addView(createPermissionRow("麦克风 / 语音", permAud));
        permCard.addView(createPermissionRow("地理位置", permGeo));
        form.addView(permCard);

        sv.addView(form);
        root.addView(sv);

        // Bottom Save / Delete buttons
        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, LiteDashTheme.dp(activity, 12), 0, 0);

        if (isEdit && existingItem != null) {
            Button btnDel = UiKit.createDangerButton(activity, "删除");
            LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            delLp.setMargins(0, 0, LiteDashTheme.dp(activity, 10), 0);
            btnDel.setLayoutParams(delLp);
            btnDel.setOnClickListener(v -> {
                dialog.dismiss();
                showDeleteConfirm(index, existingItem);
            });
            actions.addView(btnDel);
        }

        Button btnSave = UiKit.createPrimaryButton(activity, "保存配置");
        btnSave.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, isEdit ? 2f : 1f));
        btnSave.setOnClickListener(v -> {
            String name = nameInput.getText().toString().trim();
            String url = SiteUrlHelper.normalizeUrl(urlInput.getText().toString());
            String wanUrl = SiteUrlHelper.normalizeUrl(wanInput.getText().toString());
            if (name.isEmpty() || url.isEmpty()) {
                Toast.makeText(activity, "名称与主访问地址不能为空", Toast.LENGTH_SHORT).show();
                return;
            }
            SiteItem item = existingItem != null ? existingItem.copy() : new SiteItem();
            item.setName(name);
            item.setUrl(url);
            item.setWanUrl(wanUrl);
            item.setAutoRoute(autoRouteVal[0]);
            item.setTopPaddingMode(topModeVal[0]);
            item.setTextZoom(zoomVal[0]);
            item.setForceDark(forceDarkVal[0]);
            item.setCacheMode(cacheModeVal[0]);
            item.setProxyHost(proxyHostInput.getText().toString().trim());
            item.setProxyPort(proxyPortInput.getText().toString().trim());
            item.setUa(uaInput.getText().toString().trim());
            item.setPermCamera(permCam[0]);
            item.setPermAudio(permAud[0]);
            item.setPermGeo(permGeo[0]);

            host.getSiteManager().addOrUpdateSite(index, item);
            host.onSiteSaved(item);
            Toast.makeText(activity, "站点配置已保存", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
            showControlCenter();
        });
        actions.addView(btnSave);
        root.addView(actions);

        dialog.setContentView(root);
        dialog.show();
    }

    // =========================================================================
    // 3. System Settings BottomSheet
    // =========================================================================
    public void showSettingsSheet() {
        Dialog dialog = openBottomSheet(0.88f);
        int bottomInset = host.getSafeAreaController().getNavBottomPx();
        LinearLayout root = UiKit.createSheetRoot(activity, "系统设置", "外观、缓存保活、手势交互与网络代理", dialog, bottomInset);

        ScrollView sv = new ScrollView(activity);
        sv.setVerticalScrollBarEnabled(false);
        sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);

        // Group 1: Appearance & Display
        form.addView(UiKit.createSectionHeader(activity, "外观与显示"));
        LinearLayout appearanceCard = UiKit.createSectionCard(activity);
        appearanceCard.addView(UiKit.createSwitchRow(activity, "保持屏幕常亮", "适合 Homelab 仪表盘与展台监控",
                host.getPrefs().getBoolean("keep_screen_on", false), (b, checked) -> {
                    host.getPrefs().edit().putBoolean("keep_screen_on", checked).apply();
                    host.onApplyKeepScreenOn();
                }));
        appearanceCard.addView(UiKit.createSwitchRow(activity, "全局网页强制暗色", "对未支持深色模式的网页启用夜间反色",
                host.getPrefs().getBoolean("force_dark_mode", false), (b, checked) -> {
                    host.getPrefs().edit().putBoolean("force_dark_mode", checked).apply();
                    host.onApplyGlobalSettings();
                }));

        int[] zoomLevels = new int[]{ 80, 100, 115, 130, 150 };
        int curGlobalZoom = host.getPrefs().getInt("global_text_zoom", 100);
        int zoomIdx = 1;
        for (int i = 0; i < zoomLevels.length; i++) {
            if (zoomLevels[i] == curGlobalZoom) zoomIdx = i;
        }
        TextView tvGz = new TextView(activity);
        tvGz.setText("全局默认缩放");
        tvGz.setTextColor(LiteDashTheme.TEXT_SECONDARY);
        tvGz.setTextSize(12f);
        tvGz.setPadding(0, LiteDashTheme.dp(activity, 6), 0, 0);
        appearanceCard.addView(tvGz);
        appearanceCard.addView(UiKit.createSegmentedControl(activity,
                new String[]{ "80%", "100%", "115%", "130%", "150%" },
                zoomIdx,
                idx -> {
                    host.getPrefs().edit().putInt("global_text_zoom", zoomLevels[idx]).apply();
                    host.onApplyGlobalSettings();
                }));
        form.addView(appearanceCard);

        // Group 2: Smart Cache & Keep-Alive Pool
        form.addView(UiKit.createSectionHeader(activity, "智能缓存与多页保活"));
        LinearLayout cacheCard = UiKit.createSectionCard(activity);

        OfflineCacheManager cm = host.getCacheManager();
        TextView tvCacheStats = new TextView(activity);
        tvCacheStats.setText("本地快照：" + cm.getCachedFilesCount() + " 项 (" + formatBytes(cm.getCacheSizeBytes()) + ")\n"
                + "本次会话：新鲜命中 " + cm.getFreshHitCount()
                + " · 304 复用 " + cm.getRevalidatedCount()
                + " · 离线回退 " + cm.getOfflineFallbackCount());
        tvCacheStats.setTextColor(LiteDashTheme.TEXT_SECONDARY);
        tvCacheStats.setTextSize(12f);
        tvCacheStats.setLineSpacing(LiteDashTheme.dpf(activity, 3), 1f);
        tvCacheStats.setPadding(0, 0, 0, LiteDashTheme.dp(activity, 10));
        cacheCard.addView(tvCacheStats);

        int[] keepLimits = new int[]{ 3, 5, 8 };
        int curLimit = host.getTabPool().getMaxKeepAlive();
        int keepIdx = curLimit <= 3 ? 0 : (curLimit <= 5 ? 1 : 2);
        TextView tvKeepLbl = new TextView(activity);
        tvKeepLbl.setText("后台多站点 WebView 保活上限");
        tvKeepLbl.setTextColor(LiteDashTheme.TEXT_SECONDARY);
        tvKeepLbl.setTextSize(12f);
        cacheCard.addView(tvKeepLbl);
        cacheCard.addView(UiKit.createSegmentedControl(activity,
                new String[]{ "3 个站点", "5 个站点 (推荐)", "8 个站点" },
                keepIdx,
                idx -> {
                    int val = keepLimits[idx];
                    host.getPrefs().edit().putInt("keep_alive_limit", val).apply();
                    host.getTabPool().setMaxKeepAlive(val);
                    Toast.makeText(activity, "后台保活上限已设为 " + val + " 个站点", Toast.LENGTH_SHORT).show();
                }));

        Button btnClearCache = UiKit.createDangerButton(activity, "清空本地快照与 WebView 缓存");
        LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clrLp.setMargins(0, LiteDashTheme.dp(activity, 6), 0, 0);
        btnClearCache.setLayoutParams(clrLp);
        btnClearCache.setOnClickListener(v -> {
            host.onClearAllCaches();
            Toast.makeText(activity, "缓存已清空", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        });
        cacheCard.addView(btnClearCache);
        form.addView(cacheCard);

        // Group 3: Gestures & Floating Ball
        form.addView(UiKit.createSectionHeader(activity, "手势与悬浮球"));
        LinearLayout gestureCard = UiKit.createSectionCard(activity);

        int orderMode = host.getPrefs().getInt("switch_order_mode", SiteOrderHelper.SWITCH_ORDER_OPENED_ONLY);
        if (orderMode < 0 || orderMode > 2) orderMode = SiteOrderHelper.SWITCH_ORDER_OPENED_ONLY;
        TextView tvOrderLbl = new TextView(activity);
        tvOrderLbl.setText("长按悬浮球左右快切范围");
        tvOrderLbl.setTextColor(LiteDashTheme.TEXT_SECONDARY);
        tvOrderLbl.setTextSize(12f);
        gestureCard.addView(tvOrderLbl);
        gestureCard.addView(UiKit.createSegmentedControl(activity,
                new String[]{ "仅已打开会话", "全部·活跃优先", "全部·列表序" },
                orderMode,
                idx -> host.getPrefs().edit().putInt("switch_order_mode", idx).apply()));

        gestureCard.addView(UiKit.createSwitchRow(activity, "触顶边缘下拉刷新", "仅在屏幕最顶部触发，避免干扰内容滚动",
                host.getPrefs().getBoolean("enable_pull_to_refresh", false), (b, checked) -> {
                    host.getPrefs().edit().putBoolean("enable_pull_to_refresh", checked).apply();
                    host.onApplyGlobalSettings();
                }));
        form.addView(gestureCard);

        // Group 4: Network & Proxy
        form.addView(UiKit.createSectionHeader(activity, "网络与全局代理"));
        LinearLayout netCard = UiKit.createSectionCard(activity);

        netCard.addView(UiKit.createSwitchRow(activity, "自动信任局域网自签名证书", "解决内网 NAS、路由器 HTTPS 拦截问题",
                host.getPrefs().getBoolean("trust_all_ssl", true), (b, checked) ->
                        host.getPrefs().edit().putBoolean("trust_all_ssl", checked).apply()));

        LinearLayout proxyInputs = new LinearLayout(activity);
        proxyInputs.setOrientation(LinearLayout.HORIZONTAL);
        proxyInputs.setPadding(0, LiteDashTheme.dp(activity, 8), 0, 0);

        EditText hostInput = UiKit.createInput(activity, "全局代理 IP（如 192.168.5.1）", false);
        hostInput.setText(host.getPrefs().getString("proxy_host", ""));
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2.2f);
        hLp.setMargins(0, 0, LiteDashTheme.dp(activity, 8), LiteDashTheme.dp(activity, 8));
        hostInput.setLayoutParams(hLp);

        EditText portInput = UiKit.createInput(activity, "端口", false);
        portInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        portInput.setText(host.getPrefs().getString("proxy_port", ""));
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pLp.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 8));
        portInput.setLayoutParams(pLp);

        proxyInputs.addView(hostInput);
        proxyInputs.addView(portInput);
        netCard.addView(proxyInputs);

        LinearLayout proxyActions = new LinearLayout(activity);
        proxyActions.setOrientation(LinearLayout.HORIZONTAL);

        Button btnClearProxy = UiKit.createSecondaryButton(activity, "断开代理", LiteDashTheme.TEXT_SECONDARY);
        LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cpLp.setMargins(0, 0, LiteDashTheme.dp(activity, 8), 0);
        btnClearProxy.setLayoutParams(cpLp);
        btnClearProxy.setOnClickListener(v -> {
            host.getPrefs().edit().remove("proxy_host").remove("proxy_port").apply();
            hostInput.setText("");
            portInput.setText("");
            host.onApplyGlobalProxy();
            Toast.makeText(activity, "已断开全局代理", Toast.LENGTH_SHORT).show();
        });

        Button btnSaveProxy = UiKit.createPrimaryButton(activity, "应用代理");
        btnSaveProxy.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f));
        btnSaveProxy.setOnClickListener(v -> {
            host.getPrefs().edit()
                    .putString("proxy_host", hostInput.getText().toString().trim())
                    .putString("proxy_port", portInput.getText().toString().trim())
                    .apply();
            host.onApplyGlobalProxy();
            Toast.makeText(activity, "全局代理已更新", Toast.LENGTH_SHORT).show();
        });

        proxyActions.addView(btnClearProxy);
        proxyActions.addView(btnSaveProxy);
        netCard.addView(proxyActions);
        form.addView(netCard);

        // Group 5: Backup & Diagnostics
        form.addView(UiKit.createSectionHeader(activity, "备份与诊断"));
        LinearLayout diagCard = UiKit.createSectionCard(activity);

        LinearLayout clipRow = new LinearLayout(activity);
        clipRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btnExportClip = UiKit.createSecondaryButton(activity, "复制配置 JSON", LiteDashTheme.ACCENT_VIOLET);
        LinearLayout.LayoutParams ecLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ecLp.setMargins(0, 0, LiteDashTheme.dp(activity, 8), LiteDashTheme.dp(activity, 8));
        btnExportClip.setLayoutParams(ecLp);
        btnExportClip.setOnClickListener(v -> {
            ClipboardManager clip = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clip != null) {
                clip.setPrimaryClip(ClipData.newPlainText("LiteDashConfig", host.getSiteManager().exportConfigJson()));
                Toast.makeText(activity, "配置 JSON 已复制到剪贴板", Toast.LENGTH_SHORT).show();
            }
        });

        Button btnImportClip = UiKit.createSecondaryButton(activity, "从剪贴板导入", LiteDashTheme.ACCENT_EMERALD);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        icLp.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 8));
        btnImportClip.setLayoutParams(icLp);
        btnImportClip.setOnClickListener(v -> {
            ClipboardManager clip = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clip != null && clip.hasPrimaryClip() && clip.getPrimaryClip().getItemCount() > 0) {
                CharSequence txt = clip.getPrimaryClip().getItemAt(0).getText();
                if (txt != null && host.getSiteManager().importConfigJson(txt.toString())) {
                    Toast.makeText(activity, "配置导入成功", Toast.LENGTH_SHORT).show();
                    dialog.dismiss();
                    showControlCenter();
                    return;
                }
            }
            Toast.makeText(activity, "剪贴板中未找到有效配置", Toast.LENGTH_SHORT).show();
        });
        clipRow.addView(btnExportClip);
        clipRow.addView(btnImportClip);
        diagCard.addView(clipRow);

        LinearLayout fileRow = new LinearLayout(activity);
        fileRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btnExportFile = UiKit.createSecondaryButton(activity, "导出备份文件", LiteDashTheme.ACCENT_ICE);
        LinearLayout.LayoutParams efLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        efLp.setMargins(0, 0, LiteDashTheme.dp(activity, 8), LiteDashTheme.dp(activity, 10));
        btnExportFile.setLayoutParams(efLp);
        btnExportFile.setOnClickListener(v -> {
            File f = host.getSiteManager().exportConfigFile(activity);
            Toast.makeText(activity, f != null ? "已导出至下载目录：" + f.getName() : "导出文件失败", Toast.LENGTH_LONG).show();
        });

        Button btnImportFile = UiKit.createSecondaryButton(activity, "从文件还原", LiteDashTheme.ACCENT_EMERALD);
        LinearLayout.LayoutParams ifLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ifLp.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 10));
        btnImportFile.setLayoutParams(ifLp);
        btnImportFile.setOnClickListener(v -> {
            dialog.dismiss();
            host.onRequestImportConfigFile();
        });
        fileRow.addView(btnExportFile);
        fileRow.addView(btnImportFile);
        diagCard.addView(fileRow);

        Button btnResetPerms = UiKit.createSecondaryButton(activity, "重置所有站点硬件权限为询问", LiteDashTheme.TEXT_SECONDARY);
        LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rpLp.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 8));
        btnResetPerms.setLayoutParams(rpLp);
        btnResetPerms.setOnClickListener(v -> {
            List<SiteItem> list = host.getSiteManager().getSites();
            for (SiteItem s : list) {
                s.setPermCamera("ask");
                s.setPermAudio("ask");
                s.setPermGeo("ask");
            }
            host.getSiteManager().saveSites(list);
            Toast.makeText(activity, "已重置所有站点硬件权限", Toast.LENGTH_SHORT).show();
        });
        diagCard.addView(btnResetPerms);

        diagCard.addView(UiKit.createSwitchRow(activity, "Eruda 移动调试面板", "注入网页控制台与网络诊断工具",
                host.getPrefs().getBoolean("enable_dev_tools", false), (b, checked) -> {
                    host.getPrefs().edit().putBoolean("enable_dev_tools", checked).apply();
                    host.onToggleEruda(checked);
                }));
        form.addView(diagCard);

        sv.addView(form);
        root.addView(sv);

        dialog.setContentView(root);
        dialog.show();
    }

    // =========================================================================
    // 4. Quick Jump & Site Action Sheets
    // =========================================================================
    public void showQuickJumpSheet() {
        Dialog dialog = openBottomSheet(0f);
        int bottomInset = host.getSafeAreaController().getNavBottomPx();
        LinearLayout root = UiKit.createSheetRoot(activity, "快速直达", "输入局域网 IP、路由地址或公网链接", dialog, bottomInset);

        EditText urlInput = UiKit.createInput(activity, "如 192.168.5.1 或 https://example.com", true);

        // Detect URL/IP in clipboard
        String clipDetected = detectClipboardAddress();
        if (clipDetected != null) {
            Button clipBtn = UiKit.createSecondaryButton(activity, "填入剪贴板：" + clipDetected, LiteDashTheme.ACCENT_ICE);
            LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cbLp.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 10));
            clipBtn.setLayoutParams(cbLp);
            clipBtn.setOnClickListener(v -> {
                urlInput.setText(clipDetected);
                urlInput.setSelection(clipDetected.length());
            });
            root.addView(clipBtn);
        }

        root.addView(urlInput);

        HorizontalScrollView hsv = new HorizontalScrollView(activity);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(activity);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] presets = new String[]{ "192.168.5.1", "192.168.1.1", "10.0.0.1", "127.0.0.1:9090", "localhost:8080" };
        for (String p : presets) {
            TextView chip = UiKit.createPill(activity, p, LiteDashTheme.SURFACE_ELEVATED, LiteDashTheme.ACCENT_ICE, LiteDashTheme.BORDER_SUBTLE);
            chip.setTextSize(12f);
            chip.setTypeface(Typeface.MONOSPACE);
            chip.setPadding(LiteDashTheme.dp(activity, 11), LiteDashTheme.dp(activity, 6),
                    LiteDashTheme.dp(activity, 11), LiteDashTheme.dp(activity, 6));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.setMargins(0, 0, LiteDashTheme.dp(activity, 8), 0);
            chip.setLayoutParams(cLp);
            chip.setOnClickListener(v -> {
                urlInput.setText("http://" + p);
                urlInput.setSelection(urlInput.getText().length());
            });
            chipRow.addView(chip);
        }
        hsv.addView(chipRow);
        LinearLayout.LayoutParams hsvLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hsvLp.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 14));
        hsv.setLayoutParams(hsvLp);
        root.addView(hsv);

        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        Button btnSave = UiKit.createSecondaryButton(activity, "存为站点", LiteDashTheme.ACCENT_ICE);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sLp.setMargins(0, 0, LiteDashTheme.dp(activity, 8), 0);
        btnSave.setLayoutParams(sLp);
        btnSave.setOnClickListener(v -> {
            String u = SiteUrlHelper.normalizeUrl(urlInput.getText().toString());
            if (u.isEmpty()) return;
            dialog.dismiss();
            showSiteEditor(-1, SiteUrlHelper.extractDisplayHost(u), u);
        });

        Button btnGo = UiKit.createPrimaryButton(activity, "立即访问");
        btnGo.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f));
        btnGo.setOnClickListener(v -> {
            String u = SiteUrlHelper.normalizeUrl(urlInput.getText().toString());
            if (u.isEmpty()) return;
            dialog.dismiss();
            host.onOpenRawUrl(u);
        });

        actions.addView(btnSave);
        actions.addView(btnGo);
        root.addView(actions);

        dialog.setContentView(root);
        dialog.show();
    }

    public void showMoreActionsSheet() {
        Dialog dialog = openBottomSheet(0f);
        int bottomInset = host.getSafeAreaController().getNavBottomPx();

        WebTabPoolManager.WebTab activeTab = host.getTabPool().getActiveTab();
        SiteItem activeSite = activeTab != null ? activeTab.site : null;
        WebView activeWv = host.getTabPool().getActiveWebView();
        String currentUrl = activeWv != null && activeWv.getUrl() != null ? activeWv.getUrl() : "";
        boolean isDesktopUa = activeTab != null && activeTab.isDesktopUa;

        String subtitle = activeSite != null
                ? activeSite.getName() + " · " + SiteUrlHelper.extractDisplayHost(activeSite.getUrl())
                : (SiteUrlHelper.isHttpUrl(currentUrl) ? SiteUrlHelper.extractDisplayHost(currentUrl) : "快捷扩展操作");

        LinearLayout root = UiKit.createSheetRoot(activity, "更多工具", subtitle, dialog, bottomInset);

        // 1. Desktop / Mobile UA toggle
        addMoreActionRow(
                root,
                isDesktopUa ? LiteDashTheme.IconType.MOBILE : LiteDashTheme.IconType.DESKTOP,
                isDesktopUa ? LiteDashTheme.ACCENT_EMERALD : LiteDashTheme.ACCENT_ICE,
                isDesktopUa ? "切换回移动版网页" : "切换为桌面版网页",
                "按当前标签页即时切换 User-Agent 并重载",
                isDesktopUa ? "桌面版" : "移动版",
                isDesktopUa ? LiteDashTheme.ACCENT_EMERALD_SOFT : LiteDashTheme.SURFACE_ELEVATED,
                isDesktopUa ? LiteDashTheme.ACCENT_EMERALD : LiteDashTheme.TEXT_SECONDARY,
                v -> {
                    dialog.dismiss();
                    host.getTabPool().toggleDesktopUaActive();
                }
        );

        // 2. Hard reload (clear cache)
        addMoreActionRow(
                root,
                LiteDashTheme.IconType.REFRESH,
                LiteDashTheme.ACCENT_AMBER,
                "强制清缓存并刷新",
                "忽略本地离线快照与缓存头，重新拉取最新资源",
                null, 0, 0,
                v -> {
                    dialog.dismiss();
                    host.getTabPool().reloadActive(true);
                }
        );

        // 3. Edit current site (if matched)
        if (activeSite != null) {
            List<SiteItem> allSites = host.getSiteManager().getSites();
            int siteIndex = -1;
            for (int i = 0; i < allSites.size(); i++) {
                if (activeSite.getId().equals(allSites.get(i).getId())) {
                    siteIndex = i;
                    break;
                }
            }
            if (siteIndex >= 0) {
                final int editIdx = siteIndex;
                addMoreActionRow(
                        root,
                        LiteDashTheme.IconType.EDIT,
                        LiteDashTheme.ACCENT_ICE,
                        "当前站点设置",
                        "调整顶栏安全区模式、缓存策略、双地址与代理",
                        null, 0, 0,
                        v -> {
                            dialog.dismiss();
                            showSiteEditor(editIdx, null, null);
                        }
                );
            }
        }

        // 4. Copy & External open (when HTTP URL is active)
        if (SiteUrlHelper.isHttpUrl(currentUrl)) {
            addMoreActionRow(
                    root,
                    LiteDashTheme.IconType.COPY,
                    LiteDashTheme.TEXT_SECONDARY,
                    "复制当前网址",
                    currentUrl,
                    null, 0, 0,
                    v -> {
                        copyToClipboard("URL", currentUrl);
                        Toast.makeText(activity, "已复制当前网址", Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                    }
            );
            addMoreActionRow(
                    root,
                    LiteDashTheme.IconType.EXTERNAL,
                    LiteDashTheme.ACCENT_VIOLET,
                    "外部浏览器打开",
                    "调用系统默认浏览器访问当前页面",
                    null, 0, 0,
                    v -> {
                        dialog.dismiss();
                        openExternalUrl(currentUrl);
                    }
            );
        }

        // 4.5 Close current tab (when an open session is active)
        if (activeTab != null && host.getTabPool().isTabOpen(activeTab.tabKey)) {
            final String closeKey = activeTab.tabKey;
            final String closeName = activeSite != null ? activeSite.getName() : "当前页面";
            addMoreActionRow(
                    root,
                    LiteDashTheme.IconType.CLOSE,
                    LiteDashTheme.ACCENT_DANGER,
                    "关闭当前标签页",
                    "释放当前页面保活内存并自动切换到上一活跃会话",
                    null, 0, 0,
                    v -> {
                        dialog.dismiss();
                        if (host.getTabPool().closeTab(closeKey)) {
                            Toast.makeText(activity, "已关闭「" + closeName + "」标签页", Toast.LENGTH_SHORT).show();
                        }
                    }
            );
        }

        // 5. System Settings
        addMoreActionRow(
                root,
                LiteDashTheme.IconType.SLIDERS,
                LiteDashTheme.ACCENT_EMERALD,
                "系统设置",
                "外观显示、缓存与保活上限、快切手势、全局代理与备份",
                null, 0, 0,
                v -> {
                    dialog.dismiss();
                    showSettingsSheet();
                }
        );

        dialog.setContentView(root);
        dialog.show();
    }

    private void addMoreActionRow(
            LinearLayout parent,
            LiteDashTheme.IconType iconType,
            int iconColor,
            String title,
            @Nullable String desc,
            @Nullable String badgeText,
            int badgeBg,
            int badgeFg,
            View.OnClickListener onClick
    ) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int hp = LiteDashTheme.dp(activity, 13);
        int vp = LiteDashTheme.dp(activity, 11);
        row.setPadding(hp, vp, hp, vp);
        row.setBackground(UiKit.rippleBox(
                activity,
                LiteDashTheme.SURFACE_CARD,
                Color.parseColor("#24324A"),
                15f,
                LiteDashTheme.BORDER_SUBTLE,
                1f
        ));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 8));
        row.setLayoutParams(lp);
        row.setOnClickListener(onClick);

        ImageView iconView = new ImageView(activity);
        int iconBox = LiteDashTheme.dp(activity, 34);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(iconBox, iconBox);
        icLp.setMargins(0, 0, LiteDashTheme.dp(activity, 12), 0);
        iconView.setLayoutParams(icLp);
        iconView.setScaleType(ImageView.ScaleType.CENTER);
        iconView.setImageDrawable(LiteDashTheme.createIcon(activity, iconType, iconColor, 17f));
        iconView.setBackground(UiKit.box(activity, LiteDashTheme.SURFACE_ELEVATED, 10f, LiteDashTheme.BORDER_SUBTLE, 1f));
        row.addView(iconView);

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTitle = new TextView(activity);
        tvTitle.setText(title);
        tvTitle.setTextColor(LiteDashTheme.TEXT_PRIMARY);
        tvTitle.setTextSize(14.5f);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(tvTitle);

        if (desc != null && !desc.isEmpty()) {
            TextView tvDesc = new TextView(activity);
            tvDesc.setText(desc);
            tvDesc.setTextColor(LiteDashTheme.TEXT_MUTED);
            tvDesc.setTextSize(11.5f);
            tvDesc.setSingleLine(true);
            tvDesc.setEllipsize(TextUtils.TruncateAt.END);
            tvDesc.setPadding(0, LiteDashTheme.dp(activity, 2), 0, 0);
            textCol.addView(tvDesc);
        }
        row.addView(textCol);

        if (badgeText != null && !badgeText.isEmpty()) {
            TextView badge = UiKit.createPill(activity, badgeText, badgeBg, badgeFg, LiteDashTheme.BORDER_SUBTLE);
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            bLp.setMargins(LiteDashTheme.dp(activity, 8), 0, 0, 0);
            badge.setLayoutParams(bLp);
            row.addView(badge);
        } else {
            ImageView chev = new ImageView(activity);
            int cSize = LiteDashTheme.dp(activity, 18);
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(cSize, cSize);
            cLp.setMargins(LiteDashTheme.dp(activity, 6), 0, 0, 0);
            chev.setLayoutParams(cLp);
            chev.setScaleType(ImageView.ScaleType.CENTER);
            chev.setImageDrawable(LiteDashTheme.createIcon(activity, LiteDashTheme.IconType.CHEVRON_RIGHT, LiteDashTheme.TEXT_MUTED, 14f));
            row.addView(chev);
        }

        parent.addView(row);
    }

    public void showSiteActionSheet(int index, SiteItem site) {
        Dialog dialog = openBottomSheet(0f);
        int bottomInset = host.getSafeAreaController().getNavBottomPx();
        LinearLayout root = UiKit.createSheetRoot(activity, site.getName(), SiteUrlHelper.extractDisplayHost(site.getUrl()), dialog, bottomInset);

        addActionSheetButton(root, "回到站点首页", LiteDashTheme.ACCENT_EMERALD, v -> {
            dialog.dismiss();
            host.onSwitchToSite(site, true);
        });
        if (host.getTabPool().isSiteAlive(site.getId())) {
            addActionSheetButton(root, "关闭已打开标签页（释放保活内存）", LiteDashTheme.ACCENT_DANGER, v -> {
                dialog.dismiss();
                if (host.getTabPool().closeTab(site.getId())) {
                    Toast.makeText(activity, "已关闭「" + site.getName() + "」标签页", Toast.LENGTH_SHORT).show();
                }
                showControlCenter();
            });
        }
        addActionSheetButton(root, site.isDefault() ? "已是默认启动站点" : "设为默认启动站点", LiteDashTheme.ACCENT_AMBER, v -> {
            host.getSiteManager().setDefaultSite(index);
            Toast.makeText(activity, "已设为默认启动站点", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
            showControlCenter();
        });
        if (index > 0) {
            addActionSheetButton(root, "向上移动排序", LiteDashTheme.TEXT_PRIMARY, v -> {
                host.getSiteManager().moveSite(index, index - 1);
                dialog.dismiss();
                showControlCenter();
            });
        }
        if (index < host.getSiteManager().getSites().size() - 1) {
            addActionSheetButton(root, "向下移动排序", LiteDashTheme.TEXT_PRIMARY, v -> {
                host.getSiteManager().moveSite(index, index + 1);
                dialog.dismiss();
                showControlCenter();
            });
        }
        addActionSheetButton(root, "复制网址", LiteDashTheme.ACCENT_ICE, v -> {
            copyToClipboard("URL", site.getUrl());
            Toast.makeText(activity, "网址已复制", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        });
        addActionSheetButton(root, "外部浏览器打开", LiteDashTheme.ACCENT_VIOLET, v -> {
            dialog.dismiss();
            openExternalUrl(site.getUrl());
        });
        addActionSheetButton(root, "编辑站点配置", LiteDashTheme.TEXT_PRIMARY, v -> {
            dialog.dismiss();
            showSiteEditor(index, null, null);
        });

        Button btnDel = UiKit.createDangerButton(activity, "删除站点");
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.setMargins(0, LiteDashTheme.dp(activity, 4), 0, 0);
        btnDel.setLayoutParams(dlp);
        btnDel.setOnClickListener(v -> {
            dialog.dismiss();
            showDeleteConfirm(index, site);
        });
        root.addView(btnDel);

        dialog.setContentView(root);
        dialog.show();
    }

    // =========================================================================
    // 5. Context Menus & System Prompts
    // =========================================================================
    public void showImageContextMenu(String imageUrl) {
        Dialog dialog = openCompactModal();
        LinearLayout root = UiKit.createModalRoot(activity, "图片操作", null, dialog);

        TextView tvUrl = new TextView(activity);
        tvUrl.setText(imageUrl);
        tvUrl.setTextColor(LiteDashTheme.TEXT_MUTED);
        tvUrl.setTextSize(11.5f);
        tvUrl.setMaxLines(2);
        tvUrl.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        tvUrl.setPadding(0, 0, 0, LiteDashTheme.dp(activity, 12));
        root.addView(tvUrl);

        Button btnSave = UiKit.createPrimaryButton(activity, "保存图片到下载目录");
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp1.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 8));
        btnSave.setLayoutParams(lp1);
        btnSave.setOnClickListener(v -> {
            dialog.dismiss();
            host.onDownloadImage(imageUrl);
        });
        root.addView(btnSave);

        addActionSheetButton(root, "复制图片链接", LiteDashTheme.ACCENT_ICE, v -> {
            copyToClipboard("ImageUrl", imageUrl);
            Toast.makeText(activity, "图片链接已复制", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        });
        addActionSheetButton(root, "外部浏览器打开", LiteDashTheme.ACCENT_VIOLET, v -> {
            dialog.dismiss();
            openExternalUrl(imageUrl);
        });

        dialog.setContentView(root);
        dialog.show();
    }

    public void showLinkContextMenu(String linkUrl) {
        Dialog dialog = openCompactModal();
        LinearLayout root = UiKit.createModalRoot(activity, "链接操作", null, dialog);

        TextView tvUrl = new TextView(activity);
        tvUrl.setText(linkUrl);
        tvUrl.setTextColor(LiteDashTheme.TEXT_MUTED);
        tvUrl.setTextSize(11.5f);
        tvUrl.setMaxLines(2);
        tvUrl.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        tvUrl.setPadding(0, 0, 0, LiteDashTheme.dp(activity, 12));
        root.addView(tvUrl);

        Button btnAdd = UiKit.createPrimaryButton(activity, "添加为轻舟新站点");
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp1.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 8));
        btnAdd.setLayoutParams(lp1);
        btnAdd.setOnClickListener(v -> {
            dialog.dismiss();
            showSiteEditor(-1, SiteUrlHelper.extractDisplayHost(linkUrl), linkUrl);
        });
        root.addView(btnAdd);

        addActionSheetButton(root, "复制链接地址", LiteDashTheme.ACCENT_ICE, v -> {
            copyToClipboard("LinkUrl", linkUrl);
            Toast.makeText(activity, "链接已复制", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        });
        addActionSheetButton(root, "外部浏览器打开", LiteDashTheme.ACCENT_VIOLET, v -> {
            dialog.dismiss();
            openExternalUrl(linkUrl);
        });

        dialog.setContentView(root);
        dialog.show();
    }

    public void showDeleteConfirm(int index, SiteItem site) {
        Dialog dialog = openCompactModal();
        LinearLayout root = UiKit.createModalRoot(activity, "删除站点", null, dialog);

        TextView msg = new TextView(activity);
        msg.setText("确定删除站点「" + site.getName() + "」吗？删除后将释放对应保活标签页。");
        msg.setTextColor(LiteDashTheme.TEXT_SECONDARY);
        msg.setTextSize(14f);
        msg.setPadding(0, 0, 0, LiteDashTheme.dp(activity, 18));
        root.addView(msg);

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button btnCancel = UiKit.createSecondaryButton(activity, "取消", LiteDashTheme.TEXT_SECONDARY);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cLp.setMargins(0, 0, LiteDashTheme.dp(activity, 8), 0);
        btnCancel.setLayoutParams(cLp);
        btnCancel.setOnClickListener(v -> {
            dialog.dismiss();
            showControlCenter();
        });

        Button btnConfirm = UiKit.createDangerButton(activity, "确认删除");
        btnConfirm.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnConfirm.setOnClickListener(v -> {
            host.getSiteManager().deleteSite(index);
            host.onSiteDeleted(site.getId());
            Toast.makeText(activity, "站点已删除", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
            showControlCenter();
        });

        row.addView(btnCancel);
        row.addView(btnConfirm);
        root.addView(row);

        dialog.setContentView(root);
        dialog.show();
    }

    public void showSslConfirmDialog(String failingUrl, SslErrorHandler handler) {
        Dialog dialog = openCompactModal();
        LinearLayout root = UiKit.createModalRoot(activity, "证书验证提示", null, dialog);

        TextView msg = new TextView(activity);
        msg.setText("目标地址的 SSL 证书非权威机构签发：\n" + failingUrl + "\n\n如确认是您的私有服务，可信任并继续。");
        msg.setTextColor(LiteDashTheme.TEXT_SECONDARY);
        msg.setTextSize(13.5f);
        msg.setPadding(0, 0, 0, LiteDashTheme.dp(activity, 18));
        root.addView(msg);

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button btnCancel = UiKit.createSecondaryButton(activity, "取消", LiteDashTheme.TEXT_SECONDARY);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cLp.setMargins(0, 0, LiteDashTheme.dp(activity, 8), 0);
        btnCancel.setLayoutParams(cLp);
        btnCancel.setOnClickListener(v -> {
            dialog.dismiss();
            handler.cancel();
        });

        Button btnTrust = UiKit.createPrimaryButton(activity, "信任并继续");
        btnTrust.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnTrust.setOnClickListener(v -> {
            dialog.dismiss();
            handler.proceed();
        });

        row.addView(btnCancel);
        row.addView(btnTrust);
        root.addView(row);
        dialog.setOnCancelListener(d -> handler.cancel());

        dialog.setContentView(root);
        dialog.show();
    }

    public void showPermissionDialog(
            String siteName,
            String permTitle,
            @Nullable String permKey,
            @Nullable SiteItem site,
            Runnable onAllow,
            Runnable onDeny
    ) {
        Dialog dialog = openCompactModal();
        LinearLayout root = UiKit.createModalRoot(activity, "权限申请", siteName, dialog);

        TextView msg = new TextView(activity);
        msg.setText("站点「" + siteName + "」正在申请访问【" + permTitle + "】权限。");
        msg.setTextColor(LiteDashTheme.TEXT_SECONDARY);
        msg.setTextSize(14f);
        msg.setPadding(0, 0, 0, LiteDashTheme.dp(activity, 16));
        root.addView(msg);

        Button btnAlways = UiKit.createPrimaryButton(activity, "始终允许此站点");
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 8));
        btnAlways.setLayoutParams(aLp);
        btnAlways.setOnClickListener(v -> {
            dialog.dismiss();
            if (site != null && permKey != null) {
                List<SiteItem> list = host.getSiteManager().getSites();
                for (SiteItem s : list) {
                    if (s.getId().equals(site.getId())) {
                        if ("perm_camera".equals(permKey)) s.setPermCamera("allow");
                        if ("perm_audio".equals(permKey)) s.setPermAudio("allow");
                        if ("perm_geo".equals(permKey)) s.setPermGeo("allow");
                        host.getSiteManager().saveSites(list);
                        break;
                    }
                }
            }
            onAllow.run();
        });
        root.addView(btnAlways);

        LinearLayout subRow = new LinearLayout(activity);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btnOnce = UiKit.createSecondaryButton(activity, "仅本次允许", LiteDashTheme.ACCENT_ICE);
        LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        oLp.setMargins(0, 0, LiteDashTheme.dp(activity, 8), 0);
        btnOnce.setLayoutParams(oLp);
        btnOnce.setOnClickListener(v -> {
            dialog.dismiss();
            onAllow.run();
        });

        Button btnDeny = UiKit.createDangerButton(activity, "拒绝");
        btnDeny.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnDeny.setOnClickListener(v -> {
            dialog.dismiss();
            onDeny.run();
        });
        subRow.addView(btnOnce);
        subRow.addView(btnDeny);
        root.addView(subRow);
        dialog.setOnCancelListener(d -> onDeny.run());

        dialog.setContentView(root);
        dialog.show();
    }

    public boolean showJsAlert(String message, JsResult result) {
        Dialog dialog = openCompactModal();
        LinearLayout root = UiKit.createModalRoot(activity, "网页提示", null, dialog);

        TextView msg = new TextView(activity);
        msg.setText(message);
        msg.setTextColor(LiteDashTheme.TEXT_SECONDARY);
        msg.setTextSize(14f);
        msg.setPadding(0, 0, 0, LiteDashTheme.dp(activity, 16));
        root.addView(msg);

        Button btnOk = UiKit.createPrimaryButton(activity, "确定");
        btnOk.setOnClickListener(v -> {
            dialog.dismiss();
            result.confirm();
        });
        root.addView(btnOk);
        dialog.setOnCancelListener(d -> result.confirm());
        dialog.setContentView(root);
        dialog.show();
        return true;
    }

    public boolean showJsConfirm(String message, JsResult result) {
        Dialog dialog = openCompactModal();
        LinearLayout root = UiKit.createModalRoot(activity, "操作确认", null, dialog);

        TextView msg = new TextView(activity);
        msg.setText(message);
        msg.setTextColor(LiteDashTheme.TEXT_SECONDARY);
        msg.setTextSize(14f);
        msg.setPadding(0, 0, 0, LiteDashTheme.dp(activity, 16));
        root.addView(msg);

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button btnCancel = UiKit.createSecondaryButton(activity, "取消", LiteDashTheme.TEXT_SECONDARY);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cLp.setMargins(0, 0, LiteDashTheme.dp(activity, 8), 0);
        btnCancel.setLayoutParams(cLp);
        btnCancel.setOnClickListener(v -> {
            dialog.dismiss();
            result.cancel();
        });

        Button btnOk = UiKit.createPrimaryButton(activity, "确定");
        btnOk.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnOk.setOnClickListener(v -> {
            dialog.dismiss();
            result.confirm();
        });

        row.addView(btnCancel);
        row.addView(btnOk);
        root.addView(row);
        dialog.setOnCancelListener(d -> result.cancel());
        dialog.setContentView(root);
        dialog.show();
        return true;
    }

    public boolean showJsPrompt(String message, String defaultValue, JsPromptResult result) {
        Dialog dialog = openCompactModal();
        LinearLayout root = UiKit.createModalRoot(activity, "输入内容", null, dialog);

        TextView msg = new TextView(activity);
        msg.setText(message);
        msg.setTextColor(LiteDashTheme.TEXT_SECONDARY);
        msg.setTextSize(13.5f);
        msg.setPadding(0, 0, 0, LiteDashTheme.dp(activity, 10));
        root.addView(msg);

        EditText input = UiKit.createInput(activity, "请输入...", false);
        if (defaultValue != null) input.setText(defaultValue);
        root.addView(input);

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button btnCancel = UiKit.createSecondaryButton(activity, "取消", LiteDashTheme.TEXT_SECONDARY);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cLp.setMargins(0, 0, LiteDashTheme.dp(activity, 8), 0);
        btnCancel.setLayoutParams(cLp);
        btnCancel.setOnClickListener(v -> {
            dialog.dismiss();
            result.cancel();
        });

        Button btnOk = UiKit.createPrimaryButton(activity, "确定");
        btnOk.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnOk.setOnClickListener(v -> {
            dialog.dismiss();
            result.confirm(input.getText().toString());
        });

        row.addView(btnCancel);
        row.addView(btnOk);
        root.addView(row);
        dialog.setOnCancelListener(d -> result.cancel());
        dialog.setContentView(root);
        dialog.show();
        return true;
    }

    // =========================================================================
    // Helpers
    // =========================================================================
    private View createStatusChip(String text, int bg, int fg) {
        TextView tv = UiKit.createPill(activity, text, bg, fg, LiteDashTheme.BORDER_SUBTLE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, LiteDashTheme.dp(activity, 8), 0);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void addCompactTag(LinearLayout row, String text, int bg, int fg) {
        TextView tv = UiKit.createPill(activity, text, bg, fg, Color.TRANSPARENT);
        tv.setTextSize(10f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, LiteDashTheme.dp(activity, 5), 0);
        tv.setLayoutParams(lp);
        row.addView(tv);
    }

    private void addActionSheetButton(LinearLayout parent, String label, int textColor, View.OnClickListener listener) {
        Button btn = UiKit.createSecondaryButton(activity, label, textColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, LiteDashTheme.dp(activity, 8));
        btn.setLayoutParams(lp);
        btn.setOnClickListener(listener);
        parent.addView(btn);
    }

    private LinearLayout createPermissionRow(String title, String[] holder) {
        LinearLayout wrap = new LinearLayout(activity);
        wrap.setOrientation(LinearLayout.VERTICAL);
        TextView tv = new TextView(activity);
        tv.setText(title);
        tv.setTextColor(LiteDashTheme.TEXT_SECONDARY);
        tv.setTextSize(12f);
        wrap.addView(tv);

        int idx = "allow".equals(holder[0]) ? 1 : ("deny".equals(holder[0]) ? 2 : 0);
        wrap.addView(UiKit.createSegmentedControl(activity, new String[]{ "每次询问", "始终允许", "始终拒绝" }, idx, sel -> {
            holder[0] = sel == 1 ? "allow" : (sel == 2 ? "deny" : "ask");
        }));
        return wrap;
    }

    private int topModeToSegment(int mode) {
        if (mode == SiteItem.TOP_MODE_SMART_BAR) return 0;
        if (mode == SiteItem.TOP_MODE_IMMERSIVE_PASSTHROUGH) return 1;
        return 2;
    }

    private int segmentToTopMode(int seg) {
        if (seg == 0) return SiteItem.TOP_MODE_SMART_BAR;
        if (seg == 1) return SiteItem.TOP_MODE_IMMERSIVE_PASSTHROUGH;
        return SiteItem.TOP_MODE_FULLSCREEN;
    }

    private void updateTopModeDescription(TextView tv, int mode) {
        if (mode == SiteItem.TOP_MODE_SMART_BAR) {
            tv.setText("原生保留安全区并自动吸取顶栏背景色，适配挖孔屏、手势条与软键盘（推荐）");
        } else if (mode == SiteItem.TOP_MODE_IMMERSIVE_PASSTHROUGH) {
            tv.setText("0 顶部内边距，仅注入精确换算的 dp 级 CSS 安全区变量，适合现代全屏 Web App");
        } else {
            tv.setText("隐藏状态栏与导航栏，边缘轻扫可临时呼出系统栏");
        }
    }

    private void updateCacheModeDescription(TextView tv, int mode) {
        if (mode == SiteItem.CACHE_MODE_SMART) {
            tv.setText("遵循站点 Cache-Control/ETag 自动更新，断网或网关异常时无缝回退缓存快照");
        } else if (mode == SiteItem.CACHE_MODE_DIRECT) {
            tv.setText("完全由系统 WebView 原生网络栈直连，不拦截任何请求");
        } else {
            tv.setText("优先使用本地已保存快照实现秒开，长按刷新按钮可强制拉取最新");
        }
    }

    private String detectClipboardAddress() {
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip().getItemCount() == 0) return null;
        CharSequence seq = cm.getPrimaryClip().getItemAt(0).getText();
        if (seq == null) return null;
        String text = seq.toString().trim();
        if (text.isEmpty() || text.length() > 255 || text.contains("\n")) return null;
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("192.168.") || lower.startsWith("10.")
                || lower.startsWith("172.") || lower.startsWith("127.0.0.1") || lower.startsWith("localhost")) {
            return text;
        }
        return null;
    }

    private void copyToClipboard(String label, String value) {
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, value));
        }
    }

    private void openExternalUrl(String url) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(activity, "无法打开外部浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    private static String formatBytes(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
    }
}
