package com.example.zashcontainer;

import android.app.Activity;
import android.content.ComponentCallbacks2;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Handler;
import android.view.autofill.AutofillManager;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.GeolocationPermissions;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewFeature;

import com.getcapacitor.Bridge;
import com.getcapacitor.BridgeWebViewClient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

/**
 * Multi-Site Keep-Alive WebView Pool with LRU eviction, smooth directional animations,
 * and seamless coexistence with Capacitor's primary Bridge WebView.
 */
public class WebTabPoolManager {

    public static final String DESKTOP_UA_STRING =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    public interface HostCallbacks {
        boolean onShouldOverrideUrlLoading(WebView view, String url);
        void onProgressChanged(int progress);
        void onShowCustomView(View view, WebChromeClient.CustomViewCallback callback);
        void onHideCustomView();
        boolean onShowFileChooser(ValueCallback<Uri[]> filePathCallback, WebChromeClient.FileChooserParams params);
        void onPermissionRequest(WebView view, PermissionRequest request);
        void onGeolocationPrompt(WebView view, String origin, GeolocationPermissions.Callback callback);
        boolean onJsAlert(String message, JsResult result);
        boolean onJsConfirm(String message, JsResult result);
        boolean onJsPrompt(String message, String defaultValue, JsPromptResult result);
        void onSslErrorPrompt(String failingUrl, SslErrorHandler handler);
        void onDownloadStart(WebView view, String url, String ua, String contentDisposition, String mimeType, long contentLength);
        void onImageLongClick(String imageUrl);
        void onLinkLongClick(String linkUrl);
        void onApplyEffectiveProxy(@Nullable SiteItem site, @NonNull Runnable onApplied);
        void onActiveTabChanged(@NonNull WebTab tab);
        void onOfflineSnapshotStateChanged(boolean offlineSnapshot, long savedAtMs);
        Object getJsBridgeObject();
    }

    public static final class WebTab {
        public String tabKey;
        @Nullable public SiteItem site;
        public final SafeSwipeRefreshLayout container;
        public final WebView webView;
        public final boolean isPrimaryBridgeWebView;
        public String currentUrl = "";
        public String lastValidUrl = "";
        public String pageTitle = "";
        public String configuredUa = "";
        public boolean isDesktopUa = false;
        public int topPaddingMode = SiteItem.TOP_MODE_SMART_BAR;
        public int cacheMode = SiteItem.CACHE_MODE_SMART;
        public boolean isErrorPageActive = false;
        public boolean isOfflineSnapshot = false;
        public long offlineSnapshotSavedAt = 0L;
        public long lastUsedAt = System.currentTimeMillis();

        WebTab(String tabKey, @Nullable SiteItem site, SafeSwipeRefreshLayout container, WebView webView, boolean isPrimary) {
            this.tabKey = tabKey;
            this.site = site;
            this.container = container;
            this.webView = webView;
            this.isPrimaryBridgeWebView = isPrimary;
        }

        public String getEffectiveUa() {
            if (isDesktopUa) return DESKTOP_UA_STRING;
            return configuredUa != null ? configuredUa : "";
        }
    }

    private final Activity activity;
    private final Bridge capacitorBridge;
    private final FrameLayout stageContainer;
    private final SharedPreferences prefs;
    private final SiteManager siteManager;
    private final PwaManifestManager pwaManager;
    private final OfflineCacheManager cacheManager;
    private final FaviconManager faviconManager;
    private final SafeAreaController safeAreaController;
    private final HostCallbacks host;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final Map<String, WebTab> tabPool = new LinkedHashMap<>();
    private final LinkedList<String> mruOrder = new LinkedList<>();
    private WebTab primaryTab;
    private boolean primaryTabClaimed = false;
    private WebTab activeTab;
    private int maxKeepAlive = 5;

    public WebTabPoolManager(
            @NonNull Activity activity,
            @NonNull Bridge bridge,
            @NonNull FrameLayout stageContainer,
            @NonNull SharedPreferences prefs,
            @NonNull SiteManager siteManager,
            @NonNull PwaManifestManager pwaManager,
            @NonNull OfflineCacheManager cacheManager,
            @NonNull FaviconManager faviconManager,
            @NonNull SafeAreaController safeAreaController,
            @NonNull HostCallbacks host
    ) {
        this.activity = activity;
        this.capacitorBridge = bridge;
        this.stageContainer = stageContainer;
        this.prefs = prefs;
        this.siteManager = siteManager;
        this.pwaManager = pwaManager;
        this.cacheManager = cacheManager;
        this.faviconManager = faviconManager;
        this.safeAreaController = safeAreaController;
        this.host = host;
        this.maxKeepAlive = clampKeepAlive(prefs.getInt("keep_alive_limit", 5));

        setupPrimaryWebView();
    }

    private void setupPrimaryWebView() {
        WebView primaryWv = capacitorBridge.getWebView();
        ViewGroup parent = (ViewGroup) primaryWv.getParent();
        if (parent != null) {
            parent.removeView(primaryWv);
        }
        SafeSwipeRefreshLayout srl = wrapInRefreshLayout(primaryWv);
        stageContainer.addView(srl, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        primaryTab = new WebTab("__primary__", null, srl, primaryWv, true);
        configureTabWebView(primaryTab);

        capacitorBridge.setWebViewClient(new BridgeWebViewClient(capacitorBridge) {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String u = (request != null && request.getUrl() != null) ? request.getUrl().toString() : null;
                if (host.onShouldOverrideUrlLoading(view, u)) return true;
                return super.shouldOverrideUrlLoading(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (host.onShouldOverrideUrlLoading(view, url)) return true;
                return super.shouldOverrideUrlLoading(view, url);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                WebResourceResponse local = super.shouldInterceptRequest(view, request);
                if (local != null) return local;
                return interceptForTab(primaryTab, view, request);
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                handlePageStarted(primaryTab, url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                handlePageFinished(primaryTab, view, url);
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                handleSslError(handler, error);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                handleReceivedError(primaryTab, view, request);
            }
        });

        activeTab = primaryTab;
    }

    public void setMaxKeepAlive(int limit) {
        this.maxKeepAlive = clampKeepAlive(limit);
        evictOverflowTabs();
    }

    public int getMaxKeepAlive() {
        return maxKeepAlive;
    }

    public int getAliveCount() {
        return tabPool.size();
    }

    public boolean isSiteAlive(@Nullable String siteId) {
        return siteId != null && tabPool.containsKey(siteId);
    }

    @Nullable
    public WebTab getActiveTab() {
        return activeTab;
    }

    @Nullable
    public WebView getActiveWebView() {
        return activeTab != null ? activeTab.webView : capacitorBridge.getWebView();
    }

    @Nullable
    public SiteItem getActiveSite() {
        return activeTab != null ? activeTab.site : null;
    }

    public boolean isTabOpen(@Nullable String tabKey) {
        return tabKey != null && tabPool.containsKey(tabKey);
    }

    @Nullable
    public String getActiveTabKey() {
        if (activeTab == null || !tabPool.containsKey(activeTab.tabKey)) {
            return null;
        }
        return activeTab.tabKey;
    }

    @Nullable
    public SiteItem getActiveSiteOrSnapshot() {
        if (activeTab == null || !tabPool.containsKey(activeTab.tabKey)) {
            return null;
        }
        if (activeTab.site != null) {
            return activeTab.site;
        }
        return buildEphemeralSnapshot(activeTab);
    }

    @NonNull
    public List<SiteItem> getEphemeralOpenSiteSnapshots() {
        List<SiteItem> list = new ArrayList<>();
        for (String key : mruOrder) {
            WebTab tab = tabPool.get(key);
            if (tab != null && tab.site == null) {
                SiteItem snap = buildEphemeralSnapshot(tab);
                if (snap != null) {
                    list.add(snap);
                }
            }
        }
        return list;
    }

    @Nullable
    private SiteItem buildEphemeralSnapshot(@NonNull WebTab tab) {
        String url = SiteUrlHelper.isHttpUrl(tab.currentUrl) ? tab.currentUrl : tab.lastValidUrl;
        if (!SiteUrlHelper.isHttpUrl(url)) {
            return null;
        }
        String title = (tab.pageTitle != null && !tab.pageTitle.trim().isEmpty())
                ? tab.pageTitle.trim()
                : SiteUrlHelper.extractDisplayHost(url);
        SiteItem snap = new SiteItem(title, url);
        snap.setId(tab.tabKey);
        return snap;
    }

    public List<String> getMruSiteIds() {
        return new ArrayList<>(mruOrder);
    }

    public void markOfflineFallbackForUrl(String url, long savedAtMs) {
        mainHandler.post(() -> {
            WebTab target = findTabByUrlOrActive(url);
            if (target != null) {
                target.isOfflineSnapshot = true;
                target.offlineSnapshotSavedAt = savedAtMs;
                if (target == activeTab) {
                    host.onOfflineSnapshotStateChanged(true, savedAtMs);
                }
            }
        });
    }

    public void markLiveResponseForUrl(String url) {
        mainHandler.post(() -> {
            WebTab target = findTabByUrlOrActive(url);
            if (target != null && target.isOfflineSnapshot) {
                target.isOfflineSnapshot = false;
                target.offlineSnapshotSavedAt = 0L;
                if (target == activeTab) {
                    host.onOfflineSnapshotStateChanged(false, 0L);
                }
            }
        });
    }

    /**
     * Switches to a saved SiteItem.
     * If the tab is already warm in the pool and forceRootUrl is false, transitions instantaneously
     * with zero reload, preserving scroll, DOM, WebSocket/SSE, and LuCI auth subpaths.
     */
    public void switchToSite(@NonNull SiteItem site, int direction, boolean forceRootUrl) {
        String key = site.getId();
        WebTab existing = tabPool.get(key);
        if (existing != null) {
            if (!key.startsWith("ephemeral:")) {
                existing.site = site.copy();
                existing.configuredUa = site.getUa();
                existing.topPaddingMode = site.getTopPaddingMode();
                existing.cacheMode = site.getCacheMode();
                applyTabRuntimeSettings(existing);
            }
            activateTab(existing, direction);
            if (forceRootUrl && !key.startsWith("ephemeral:")) {
                existing.isErrorPageActive = false;
                host.onApplyEffectiveProxy(site, () -> existing.webView.loadUrl(site.getUrl()));
            }
            return;
        }

        WebTab tab = acquireNewTab(key, site);
        activateTab(tab, direction);

        if (forceRootUrl) {
            loadUrlIntoTab(tab, site.getUrl());
            return;
        }

        String restored = SiteUrlHelper.resolveRestoreUrl(site, true, false);
        if (site.isAutoRoute() && SiteUrlHelper.isHttpUrl(site.getWanUrl())) {
            boolean restoredIsWan = SiteUrlHelper.isSameOrigin(restored, site.getWanUrl())
                    && !SiteUrlHelper.isSameOrigin(restored, site.getUrl());
            if (restoredIsWan) {
                loadUrlIntoTab(tab, restored);
            } else {
                siteManager.probeSiteLatency(site.getUrl(), lanLat -> {
                    if (lanLat >= 0) {
                        loadUrlIntoTab(tab, restored);
                    } else {
                        String wanTarget = SiteUrlHelper.resolveRestoreUrl(site, true, true);
                        Toast.makeText(activity, "内网不可达，已切换至备用公网通道", Toast.LENGTH_SHORT).show();
                        loadUrlIntoTab(tab, wanTarget);
                    }
                });
            }
        } else {
            loadUrlIntoTab(tab, restored);
        }
    }

    /**
     * Loads an arbitrary URL (e.g., from quick jump, deep link, or AppBridge).
     * Automatically binds to a matching saved SiteItem if found, or creates an ephemeral tab.
     */
    public void openUrl(@NonNull String rawUrl, @Nullable String uaOverride, @Nullable Boolean fitStatusBarOverride) {
        String url = SiteUrlHelper.normalizeUrl(rawUrl);
        if (url.isEmpty()) return;

        SiteItem matched = siteManager.findSiteByUrl(url);
        if (matched != null) {
            String key = matched.getId();
            WebTab existing = tabPool.get(key);
            if (existing != null) {
                existing.site = matched.copy();
                if (uaOverride != null && !uaOverride.isEmpty()) {
                    existing.configuredUa = uaOverride;
                }
                applyTabRuntimeSettings(existing);
                activateTab(existing, 0);
                if (!url.equals(existing.currentUrl) || existing.isErrorPageActive) {
                    loadUrlIntoTab(existing, url);
                }
                return;
            }
            WebTab tab = acquireNewTab(key, matched);
            if (uaOverride != null && !uaOverride.isEmpty()) {
                tab.configuredUa = uaOverride;
                applyTabRuntimeSettings(tab);
            }
            activateTab(tab, 0);
            loadUrlIntoTab(tab, url);
            return;
        }

        String origin = SiteUrlHelper.getOrigin(url);
        String ephemeralKey = "ephemeral:" + (origin != null ? origin : Integer.toHexString(url.hashCode()));
        WebTab tab = tabPool.get(ephemeralKey);
        if (tab == null) {
            tab = acquireNewTab(ephemeralKey, null);
            tab.configuredUa = uaOverride != null ? uaOverride : "";
            if (fitStatusBarOverride != null) {
                tab.topPaddingMode = fitStatusBarOverride ? SiteItem.TOP_MODE_SMART_BAR : SiteItem.TOP_MODE_FULLSCREEN;
            } else {
                tab.topPaddingMode = SiteItem.TOP_MODE_SMART_BAR;
            }
            tab.cacheMode = SiteItem.CACHE_MODE_SMART;
            applyTabRuntimeSettings(tab);
        }
        activateTab(tab, 0);
        loadUrlIntoTab(tab, url);
    }

    public void reloadActive(boolean hard) {
        if (activeTab == null) return;
        WebView wv = activeTab.webView;
        activeTab.isErrorPageActive = false;
        activeTab.isOfflineSnapshot = false;
        host.onOfflineSnapshotStateChanged(false, 0L);

        if (hard) {
            cacheManager.setForceReload(true);
            cacheManager.clearCache();
            wv.clearCache(true);
            wv.reload();
            wv.postDelayed(() -> cacheManager.setForceReload(false), 4500);
            Toast.makeText(activity, "已强制重构缓存并刷新页面", Toast.LENGTH_SHORT).show();
        } else {
            wv.reload();
        }
    }

    public boolean goBackActive() {
        WebView wv = getActiveWebView();
        if (wv != null && wv.canGoBack()) {
            wv.goBack();
            return true;
        }
        return false;
    }

    public boolean goForwardActive() {
        WebView wv = getActiveWebView();
        if (wv != null && wv.canGoForward()) {
            wv.goForward();
            return true;
        }
        return false;
    }

    public boolean toggleDesktopUaActive() {
        if (activeTab == null) return false;
        activeTab.isDesktopUa = !activeTab.isDesktopUa;
        applyTabRuntimeSettings(activeTab);
        activeTab.webView.reload();
        Toast.makeText(activity, activeTab.isDesktopUa ? "已切换为桌面版 UA" : "已恢复默认 UA", Toast.LENGTH_SHORT).show();
        return activeTab.isDesktopUa;
    }

    public void clearAllWebViewCaches() {
        for (WebTab tab : tabPool.values()) {
            try {
                tab.webView.clearCache(true);
            } catch (Exception ignored) {}
        }
        if (primaryTab != null) {
            try {
                primaryTab.webView.clearCache(true);
            } catch (Exception ignored) {}
        }
    }

    public void applyGlobalSettingsToAllTabs() {
        boolean pullEnabled = prefs.getBoolean("enable_pull_to_refresh", false);
        int topThreshold = safeAreaController.getSuggestedTopEdgeThresholdPx();
        for (WebTab tab : tabPool.values()) {
            applyTabRuntimeSettings(tab);
            tab.container.setEnabled(pullEnabled);
            tab.container.setTopEdgeThresholdPx(topThreshold);
        }
        if (activeTab != null) {
            safeAreaController.applyMode(activeTab.topPaddingMode, activeTab.webView);
        }
    }

    public void syncSiteConfigIfAlive(@NonNull SiteItem updatedSite) {
        WebTab tab = tabPool.get(updatedSite.getId());
        if (tab == null) return;
        tab.site = updatedSite.copy();
        tab.configuredUa = updatedSite.getUa();
        tab.topPaddingMode = updatedSite.getTopPaddingMode();
        tab.cacheMode = updatedSite.getCacheMode();
        applyTabRuntimeSettings(tab);
        if (tab == activeTab) {
            safeAreaController.applyMode(tab.topPaddingMode, tab.webView);
            host.onApplyEffectiveProxy(updatedSite, () -> {});
        }
    }

    public void removeSiteTab(@NonNull String siteId) {
        closeTab(siteId);
    }

    /**
     * Closes an open/keep-alive tab by key and frees its WebView resources.
     * - Background tab: cleanly destroyed (or primary bridge safely parked without destroy).
     * - Active tab with other open tabs: switches seamlessly to the next most-recently-used tab.
     * - Last open tab: resets primary bridge back to the local LiteDash launcher page.
     */
    public boolean closeTab(@NonNull String tabKey) {
        WebTab target = tabPool.remove(tabKey);
        mruOrder.remove(tabKey);
        if (target == null) {
            return false;
        }

        // Persist last valid URL before closing
        if (target.site != null && SiteUrlHelper.isHttpUrl(target.lastValidUrl)) {
            siteManager.updateSiteLastUrl(target.site.getId(), target.lastValidUrl);
        }
        try {
            CookieManager.getInstance().flush();
        } catch (Exception ignored) {}

        boolean wasActive = (target == activeTab);
        if (!wasActive) {
            releaseTabView(target);
            return true;
        }

        // Active tab is being closed: cancel stale autofill session & release cleanly first
        cancelAutofillSession();
        activeTab = null;
        releaseTabView(target);

        WebTab nextTab = findNextAliveTab();
        if (nextTab != null) {
            activateTab(nextTab, 0);
            persistActiveTabState();
            return true;
        }

        // All open tabs closed -> park on LiteDash local home page
        showLocalLauncherOnPrimaryTab();
        return true;
    }

    /**
     * Closes all keep-alive tabs except the currently active tab.
     */
    public int closeOtherBackgroundTabs() {
        List<String> keysToClose = new ArrayList<>();
        for (String key : new ArrayList<>(tabPool.keySet())) {
            WebTab tab = tabPool.get(key);
            if (tab != null && tab != activeTab) {
                keysToClose.add(key);
            }
        }
        int closed = 0;
        for (String key : keysToClose) {
            if (closeTab(key)) {
                closed++;
            }
        }
        return closed;
    }

    @Nullable
    private WebTab findNextAliveTab() {
        for (String key : mruOrder) {
            WebTab candidate = tabPool.get(key);
            if (candidate != null) {
                return candidate;
            }
        }
        for (WebTab candidate : tabPool.values()) {
            if (candidate != null) {
                return candidate;
            }
        }
        return null;
    }

    private void releaseTabView(@NonNull WebTab tab) {
        if (!tab.isPrimaryBridgeWebView) {
            destroyTabView(tab);
        } else {
            try {
                setTabAutofillActive(tab, false);
                tab.container.animate().cancel();
                tab.container.setVisibility(View.GONE);
                tab.container.setTranslationX(0f);
                tab.container.setAlpha(1f);
                tab.webView.stopLoading();
                tab.webView.loadUrl("about:blank");
            } catch (Exception ignored) {}
            primaryTabClaimed = false;
            tab.tabKey = "__primary__";
            tab.site = null;
            tab.currentUrl = "";
            tab.lastValidUrl = "";
            tab.pageTitle = "";
            tab.isDesktopUa = false;
            tab.isErrorPageActive = false;
            tab.isOfflineSnapshot = false;
            tab.offlineSnapshotSavedAt = 0L;
        }
    }

    private void showLocalLauncherOnPrimaryTab() {
        if (primaryTab == null) return;
        primaryTabClaimed = false;
        primaryTab.tabKey = "__primary__";
        primaryTab.site = null;
        primaryTab.currentUrl = "";
        primaryTab.lastValidUrl = "";
        primaryTab.pageTitle = "轻舟";
        primaryTab.topPaddingMode = SiteItem.TOP_MODE_SMART_BAR;
        primaryTab.isDesktopUa = false;
        primaryTab.isErrorPageActive = false;
        primaryTab.isOfflineSnapshot = false;
        primaryTab.offlineSnapshotSavedAt = 0L;

        cancelAutofillSession();
        activeTab = primaryTab;
        setTabAutofillActive(primaryTab, true);
        primaryTab.container.animate().cancel();
        primaryTab.container.setVisibility(View.VISIBLE);
        primaryTab.container.setAlpha(1f);
        primaryTab.container.setTranslationX(0f);
        primaryTab.container.bringToFront();

        safeAreaController.applyMode(SiteItem.TOP_MODE_SMART_BAR, primaryTab.webView);
        prefs.edit()
                .remove("last_visited_site_id")
                .remove("last_visited_url")
                .apply();

        String localUrl = null;
        try {
            localUrl = capacitorBridge.getLocalUrl();
        } catch (Exception ignored) {}
        if (localUrl == null || localUrl.isEmpty()) {
            localUrl = "http://localhost";
        }
        primaryTab.webView.loadUrl(localUrl);
        host.onOfflineSnapshotStateChanged(false, 0L);
        host.onActiveTabChanged(primaryTab);
    }

    public void onNetworkRestored() {
        if (activeTab != null && (activeTab.isErrorPageActive || activeTab.isOfflineSnapshot)) {
            reloadActive(false);
        }
    }

    public void persistActiveTabState() {
        try {
            if (activeTab != null) {
                String u = activeTab.webView.getUrl();
                if (SiteUrlHelper.isHttpUrl(u) && !activeTab.isErrorPageActive) {
                    activeTab.lastValidUrl = u;
                    SharedPreferences.Editor editor = prefs.edit()
                            .putString("last_visited_url", u)
                            .putString("last_visited_ua", activeTab.getEffectiveUa());
                    if (activeTab.site != null) {
                        editor.putString("last_visited_site_id", activeTab.site.getId());
                        siteManager.updateSiteLastUrl(activeTab.site.getId(), u);
                    }
                    editor.apply();
                }
            }
            CookieManager.getInstance().flush();
        } catch (Exception ignored) {}
    }

    public void onTrimMemory(int level) {
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            return;
        }
        List<WebTab> evictCandidates = new ArrayList<>();
        for (WebTab tab : tabPool.values()) {
            if (tab != activeTab && !tab.isPrimaryBridgeWebView) {
                evictCandidates.add(tab);
            }
        }
        evictCandidates.sort((a, b) -> Long.compare(a.lastUsedAt, b.lastUsedAt));
        int keepRemaining = (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) ? 1 : 2;
        while (evictCandidates.size() > keepRemaining) {
            WebTab victim = evictCandidates.remove(0);
            evictTab(victim);
        }
    }

    public void destroySecondaryTabs() {
        persistActiveTabState();
        List<WebTab> copy = new ArrayList<>(tabPool.values());
        for (WebTab tab : copy) {
            if (!tab.isPrimaryBridgeWebView) {
                destroyTabView(tab);
            }
        }
        tabPool.clear();
        mruOrder.clear();
    }

    private WebTab acquireNewTab(String key, @Nullable SiteItem site) {
        WebTab tab;
        if (!primaryTabClaimed) {
            primaryTabClaimed = true;
            primaryTab.tabKey = key;
            primaryTab.site = site != null ? site.copy() : null;
            primaryTab.configuredUa = site != null ? site.getUa() : "";
            primaryTab.topPaddingMode = site != null ? site.getTopPaddingMode() : SiteItem.TOP_MODE_SMART_BAR;
            primaryTab.cacheMode = site != null ? site.getCacheMode() : SiteItem.CACHE_MODE_SMART;
            tab = primaryTab;
        } else {
            WebView wv = new WebView(activity);
            SafeSwipeRefreshLayout srl = wrapInRefreshLayout(wv);
            srl.setVisibility(View.GONE);
            srl.setAutofillActive(false);
            stageContainer.addView(srl, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            ));
            tab = new WebTab(key, site != null ? site.copy() : null, srl, wv, false);
            tab.configuredUa = site != null ? site.getUa() : "";
            tab.topPaddingMode = site != null ? site.getTopPaddingMode() : SiteItem.TOP_MODE_SMART_BAR;
            tab.cacheMode = site != null ? site.getCacheMode() : SiteItem.CACHE_MODE_SMART;
            configureTabWebView(tab);
            attachSecondaryWebViewClient(tab);
        }
        applyTabRuntimeSettings(tab);
        tabPool.put(key, tab);
        evictOverflowTabs();
        return tab;
    }

    private void evictOverflowTabs() {
        while (tabPool.size() > maxKeepAlive) {
            WebTab oldest = null;
            for (WebTab t : tabPool.values()) {
                if (t == activeTab || t.isPrimaryBridgeWebView) continue;
                if (oldest == null || t.lastUsedAt < oldest.lastUsedAt) {
                    oldest = t;
                }
            }
            if (oldest == null) break;
            evictTab(oldest);
        }
    }

    private void evictTab(WebTab victim) {
        if (victim.site != null && SiteUrlHelper.isHttpUrl(victim.lastValidUrl)) {
            siteManager.updateSiteLastUrl(victim.site.getId(), victim.lastValidUrl);
        }
        tabPool.remove(victim.tabKey);
        mruOrder.remove(victim.tabKey);
        destroyTabView(victim);
    }

    private void destroyTabView(WebTab tab) {
        try {
            tab.webView.stopLoading();
            tab.webView.onPause();
            stageContainer.removeView(tab.container);
            tab.container.removeAllViews();
            tab.webView.destroy();
        } catch (Exception ignored) {}
    }

    private void activateTab(@NonNull WebTab incoming, int direction) {
        WebTab outgoing = activeTab;
        incoming.lastUsedAt = System.currentTimeMillis();
        mruOrder.remove(incoming.tabKey);
        mruOrder.addFirst(incoming.tabKey);

        // Immediately isolate Autofill / Accessibility / Focus BEFORE transition animation starts
        // so background WebViews never leak stale webDomain (e.g. 192.168.5.1) to Bitwarden.
        if (outgoing != null && outgoing != incoming) {
            cancelAutofillSession();
            setTabAutofillActive(outgoing, false);
        }
        for (WebTab t : tabPool.values()) {
            if (t != incoming) {
                setTabAutofillActive(t, false);
            }
        }
        if (primaryTab != null && primaryTab != incoming && !primaryTabClaimed) {
            setTabAutofillActive(primaryTab, false);
            primaryTab.container.setVisibility(View.GONE);
        }

        if (outgoing != null && outgoing != incoming) {
            if (outgoing.site != null && SiteUrlHelper.isHttpUrl(outgoing.lastValidUrl)) {
                siteManager.updateSiteLastUrl(outgoing.site.getId(), outgoing.lastValidUrl);
            }
            animateTabTransition(outgoing.container, incoming.container, direction);
        } else {
            incoming.container.setVisibility(View.VISIBLE);
            incoming.container.setAlpha(1f);
            incoming.container.setTranslationX(0f);
            incoming.container.bringToFront();
        }

        // Ensure all other background containers remain GONE
        for (WebTab t : tabPool.values()) {
            if (t != incoming && t != outgoing) {
                t.container.setVisibility(View.GONE);
            }
        }

        activeTab = incoming;
        setTabAutofillActive(incoming, true);
        safeAreaController.applyMode(incoming.topPaddingMode, incoming.webView);
        host.onApplyEffectiveProxy(incoming.site, () -> {});
        host.onOfflineSnapshotStateChanged(incoming.isOfflineSnapshot, incoming.offlineSnapshotSavedAt);
        host.onActiveTabChanged(incoming);
    }

    private void setTabAutofillActive(@Nullable WebTab tab, boolean active) {
        if (tab == null) return;
        tab.container.setAutofillActive(active);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            tab.webView.setImportantForAutofill(
                    active ? View.IMPORTANT_FOR_AUTOFILL_YES : View.IMPORTANT_FOR_AUTOFILL_NO
            );
        }
        tab.webView.setImportantForAccessibility(
                active ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        );
        if (active) {
            tab.webView.setFocusable(true);
            tab.webView.setFocusableInTouchMode(true);
            tab.webView.requestFocus();
        } else {
            tab.webView.clearFocus();
        }
    }

    private void cancelAutofillSession() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                AutofillManager afm = activity.getSystemService(AutofillManager.class);
                if (afm != null) {
                    afm.cancel();
                }
            } catch (Exception ignored) {}
        }
    }

    private void animateTabTransition(View outgoing, View incoming, int direction) {
        int width = stageContainer.getWidth();
        if (width <= 0) width = activity.getResources().getDisplayMetrics().widthPixels;
        DecelerateInterpolator interp = new DecelerateInterpolator(1.6f);

        incoming.animate().cancel();
        outgoing.animate().cancel();
        incoming.setVisibility(View.VISIBLE);
        incoming.bringToFront();

        if (direction == 0) {
            incoming.setTranslationX(0f);
            incoming.setAlpha(0f);
            incoming.animate().alpha(1f).setDuration(170).setInterpolator(interp).start();
            outgoing.animate().alpha(0f).setDuration(160).withEndAction(() -> {
                outgoing.setVisibility(View.GONE);
                outgoing.setAlpha(1f);
            }).start();
        } else {
            float enterFrom = (direction > 0 ? 1f : -1f) * width * 0.24f;
            float exitTo = (direction > 0 ? -1f : 1f) * width * 0.16f;
            incoming.setTranslationX(enterFrom);
            incoming.setAlpha(0.35f);
            incoming.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(230)
                    .setInterpolator(interp)
                    .start();
            outgoing.animate()
                    .translationX(exitTo)
                    .alpha(0f)
                    .setDuration(210)
                    .setInterpolator(interp)
                    .withEndAction(() -> {
                        outgoing.setVisibility(View.GONE);
                        outgoing.setTranslationX(0f);
                        outgoing.setAlpha(1f);
                    })
                    .start();
        }
    }

    private void loadUrlIntoTab(WebTab tab, String url) {
        if (url == null || url.isEmpty()) return;
        tab.isErrorPageActive = false;
        tab.isOfflineSnapshot = false;
        tab.currentUrl = url;
        host.onApplyEffectiveProxy(tab.site, () -> tab.webView.loadUrl(url));
    }

    private SafeSwipeRefreshLayout wrapInRefreshLayout(WebView wv) {
        SafeSwipeRefreshLayout srl = new SafeSwipeRefreshLayout(activity);
        srl.setColorSchemeColors(LiteDashTheme.ACCENT_EMERALD, LiteDashTheme.ACCENT_ICE, LiteDashTheme.ACCENT_VIOLET);
        srl.setProgressBackgroundColorSchemeColor(LiteDashTheme.SURFACE_ELEVATED);
        srl.setBackgroundColor(Color.TRANSPARENT);
        srl.addView(wv, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        srl.setOnChildScrollUpCallback((layout, child) -> wv.canScrollVertically(-1) || wv.getScrollY() > 0);
        srl.setOnRefreshListener(wv::reload);
        srl.setEnabled(prefs.getBoolean("enable_pull_to_refresh", false));
        srl.setTopEdgeThresholdPx(safeAreaController.getSuggestedTopEdgeThresholdPx());
        return srl;
    }

    private void configureTabWebView(WebTab tab) {
        WebView wv = tab.webView;
        WebSettings settings = wv.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(wv, true);

        wv.addJavascriptInterface(host.getJsBridgeObject(), "LiteDashHost");

        wv.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition, String mimetype, long contentLength) {
                host.onDownloadStart(wv, url, userAgent, contentDisposition, mimetype, contentLength);
            }
        });

        wv.setOnLongClickListener(v -> {
            WebView.HitTestResult result = wv.getHitTestResult();
            if (result == null) return false;
            int type = result.getType();
            String extra = result.getExtra();
            if (extra == null || extra.isEmpty()) return false;
            if (type == WebView.HitTestResult.IMAGE_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                host.onImageLongClick(extra);
                return true;
            } else if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE) {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                host.onLinkLongClick(extra);
                return true;
            }
            return false;
        });

        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                super.onProgressChanged(view, newProgress);
                if (tab == activeTab) {
                    host.onProgressChanged(newProgress);
                }
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                super.onReceivedTitle(view, title);
                if (title != null && !title.isEmpty()) {
                    tab.pageTitle = title;
                }
            }

            @Override
            public void onReceivedIcon(WebView view, Bitmap icon) {
                super.onReceivedIcon(view, icon);
                if (view != null && icon != null && faviconManager != null && view.getUrl() != null) {
                    faviconManager.saveFavicon(view.getUrl(), icon);
                }
            }

            @Override
            public void onReceivedTouchIconUrl(WebView view, String url, boolean precomposed) {
                super.onReceivedTouchIconUrl(view, url, precomposed);
                if (view != null && url != null && faviconManager != null) {
                    faviconManager.loadFavicon(url, icon -> {
                        if (icon != null && view.getUrl() != null) {
                            faviconManager.saveFavicon(view.getUrl(), icon);
                        }
                    });
                }
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                host.onShowCustomView(view, callback);
            }

            @Override
            public void onHideCustomView() {
                host.onHideCustomView();
            }

            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> filePathCallback, FileChooserParams fileChooserParams) {
                return host.onShowFileChooser(filePathCallback, fileChooserParams);
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                host.onPermissionRequest(wv, request);
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                host.onGeolocationPrompt(wv, origin, callback);
            }

            @Override
            public boolean onJsAlert(WebView view, String pageUrl, String message, JsResult result) {
                return host.onJsAlert(message, result);
            }

            @Override
            public boolean onJsConfirm(WebView view, String pageUrl, String message, JsResult result) {
                return host.onJsConfirm(message, result);
            }

            @Override
            public boolean onJsPrompt(WebView view, String pageUrl, String message, String defaultValue, JsPromptResult result) {
                return host.onJsPrompt(message, defaultValue, result);
            }
        });
    }

    private void attachSecondaryWebViewClient(WebTab tab) {
        tab.webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String u = (request != null && request.getUrl() != null) ? request.getUrl().toString() : null;
                return host.onShouldOverrideUrlLoading(view, u);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return host.onShouldOverrideUrlLoading(view, url);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return interceptForTab(tab, view, request);
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                handlePageStarted(tab, url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                handlePageFinished(tab, view, url);
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                handleSslError(handler, error);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                handleReceivedError(tab, view, request);
            }
        });
    }

    private void applyTabRuntimeSettings(WebTab tab) {
        WebSettings settings = tab.webView.getSettings();
        String effectiveUa = tab.getEffectiveUa();
        settings.setUserAgentString(effectiveUa.isEmpty() ? null : effectiveUa);

        int targetZoom = (tab.site != null && tab.site.getTextZoom() > 0)
                ? tab.site.getTextZoom()
                : prefs.getInt("global_text_zoom", 100);
        settings.setTextZoom(targetZoom);

        boolean globalDark = prefs.getBoolean("force_dark_mode", false);
        boolean siteDark = tab.site != null && tab.site.isForceDark();
        boolean forceDark = globalDark || siteDark;
        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            WebSettingsCompat.setForceDark(settings, forceDark ? WebSettingsCompat.FORCE_DARK_ON : WebSettingsCompat.FORCE_DARK_OFF);
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, forceDark);
        }
    }

    @Nullable
    private WebResourceResponse interceptForTab(WebTab tab, WebView view, WebResourceRequest request) {
        return cacheManager.shouldInterceptRequest(view, request, tab.getEffectiveUa(), tab.cacheMode);
    }

    private void handlePageStarted(WebTab tab, String url) {
        if (SiteUrlHelper.isHttpUrl(url)) {
            tab.currentUrl = url;
        }
    }

    private void handlePageFinished(WebTab tab, WebView view, String url) {
        tab.container.setRefreshing(false);
        if (tab == activeTab) {
            host.onProgressChanged(100);
        }

        if (SiteUrlHelper.isHttpUrl(url)) {
            tab.isErrorPageActive = false;
            tab.currentUrl = url;
            tab.lastValidUrl = url;
            tab.pageTitle = view.getTitle() != null ? view.getTitle() : tab.pageTitle;
            if (tab.site != null) {
                siteManager.updateSiteLastUrl(tab.site.getId(), url);
            }
            if (tab == activeTab) {
                SharedPreferences.Editor ed = prefs.edit()
                        .putString("last_visited_url", url)
                        .putString("last_visited_ua", tab.getEffectiveUa());
                if (tab.site != null) {
                    ed.putString("last_visited_site_id", tab.site.getId());
                }
                ed.apply();
            }
        }

        try {
            CookieManager.getInstance().flush();
        } catch (Exception ignored) {}

        // Keep tab's chosen topPaddingMode instead of clobbering unbookmarked URLs back to Mode 1
        safeAreaController.injectSafeAreaCssVariables(view, tab.topPaddingMode);
        if (tab == activeTab && tab.topPaddingMode != SiteItem.TOP_MODE_FULLSCREEN) {
            safeAreaController.samplePageTopColor(view);
        }

        // Detect W3C Web App Manifest for PWA badges
        if (SiteUrlHelper.isHttpUrl(url)) {
            view.evaluateJavascript(
                    "(function(){try{var l=document.querySelector('link[rel=\"manifest\"]');if(l&&l.href)return l.href;}catch(e){}return '';})();",
                    value -> {
                        if (value != null && !value.isEmpty() && !"\"\"".equals(value) && !"null".equals(value)) {
                            String manifestUrl = value.replaceAll("^\"|\"$", "");
                            if (!manifestUrl.isEmpty()) {
                                pwaManager.inspectAndRegisterManifest(url, manifestUrl, tab.getEffectiveUa());
                            }
                        }
                    }
            );
        }

        if (prefs.getBoolean("enable_dev_tools", false)) {
            view.evaluateJavascript(
                    "(function(){if(window.__eruda_injected)return;window.__eruda_injected=true;"
                            + "var s=document.createElement('script');s.src='https://cdn.jsdelivr.net/npm/eruda';"
                            + "s.onload=function(){eruda.init();};document.head.appendChild(s);})();",
                    null
            );
        }
    }

    private void handleSslError(SslErrorHandler handler, SslError error) {
        String failingUrl = error != null ? error.getUrl() : "";
        String hostName = null;
        try {
            hostName = Uri.parse(failingUrl).getHost();
        } catch (Exception ignored) {}
        boolean isLocal = SiteUrlHelper.isLocalAddress(hostName);
        boolean trustSsl = prefs.getBoolean("trust_all_ssl", true);
        if (isLocal || trustSsl) {
            handler.proceed();
        } else {
            activity.runOnUiThread(() -> host.onSslErrorPrompt(failingUrl, handler));
        }
    }

    private void handleReceivedError(WebTab tab, WebView view, WebResourceRequest request) {
        if (request == null || !request.isForMainFrame()) return;
        String failingUrl = request.getUrl() != null ? request.getUrl().toString() : "";
        if (!SiteUrlHelper.isHttpUrl(failingUrl)) return;
        tab.isErrorPageActive = true;
        String html = ErrorPageRenderer.render(failingUrl, tab.site);
        view.loadDataWithBaseURL(failingUrl, html, "text/html", "UTF-8", null);
    }

    @Nullable
    private WebTab findTabByUrlOrActive(String url) {
        if (activeTab != null && (url == null || SiteUrlHelper.isSameOrigin(url, activeTab.currentUrl))) {
            return activeTab;
        }
        for (WebTab t : tabPool.values()) {
            if (url != null && SiteUrlHelper.isSameOrigin(url, t.currentUrl)) {
                return t;
            }
        }
        return activeTab;
    }

    private static int clampKeepAlive(int v) {
        return Math.max(2, Math.min(8, v));
    }
}
