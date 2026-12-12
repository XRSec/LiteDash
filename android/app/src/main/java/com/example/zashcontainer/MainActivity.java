package com.example.zashcontainer;

import android.Manifest;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaScannerConnection;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;

import com.getcapacitor.BridgeActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * LiteDash Main Activity — Slim orchestrator wiring together:
 * - SafeAreaController (Edge-to-Edge WindowInsets, status/nav/IME & smart top bar)
 * - OfflineCacheManager (Smart HTTP caching, 304 revalidation, offline fallback, 3xx passthrough)
 * - WebTabPoolManager (Multi-site keep-alive WebView pool with LRU & directional animations)
 * - FloatingBallController (44dp Obsidian Glass FAB, radial fan menu, long-press Quick-Switch HUD)
 * - PanelDialogs (Obsidian Glass Control Center, Site Editor, Settings, Quick Jump & Prompts)
 */
public class MainActivity extends BridgeActivity {

    private static final int REQUEST_CONFIG_IMPORT = 1002;
    private static final int FILE_CHOOSER_REQUEST_CODE = 2001;

    private SharedPreferences prefs;
    private SiteManager siteManager;
    private PwaManifestManager pwaManager;
    private OfflineCacheManager cacheManager;
    private FaviconManager faviconManager;
    private SafeAreaController safeAreaController;
    private WebTabPoolManager tabPoolManager;
    private FloatingBallController floatingBallController;
    private PanelDialogs panelDialogs;

    private FrameLayout webStageContainer;
    private FrameLayout overlayContainer;
    private FrameLayout customViewContainer;
    private View topProgressBar;
    private UiKit.OfflineBannerView offlineBanner;

    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private ValueCallback<Uri[]> fileUploadCallback;
    private long lastBackPressTime = 0L;
    private boolean isNetworkAvailable = true;
    private String lastAppliedProxyKey = "";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LiteDashBridge jsBridge = new LiteDashBridge();

    // =========================================================================
    // Public APIs preserved for AppBridgePlugin & internal hooks
    // =========================================================================
    public SiteManager getSiteManager() {
        return siteManager;
    }

    public OfflineCacheManager getCacheManager() {
        return cacheManager;
    }

    public String getCurrentUa() {
        WebTabPoolManager.WebTab tab = tabPoolManager != null ? tabPoolManager.getActiveTab() : null;
        return tab != null ? tab.getEffectiveUa() : "";
    }

    public WebView getActiveWebView() {
        if (tabPoolManager != null) {
            return tabPoolManager.getActiveWebView();
        }
        return getBridge() != null ? getBridge().getWebView() : null;
    }

    public void showNativeMenu() {
        if (panelDialogs != null) {
            panelDialogs.showControlCenter();
        }
    }

    public void showSettingsDialog() {
        if (panelDialogs != null) {
            panelDialogs.showSettingsSheet();
        }
    }

    public void showQuickJumpDialog() {
        if (panelDialogs != null) {
            panelDialogs.showQuickJumpSheet();
        }
    }

    public void loadWebSite(String url, String ua, boolean fitStatusBar) {
        if (tabPoolManager != null) {
            tabPoolManager.openUrl(url, ua, fitStatusBar);
        }
    }

    public void hardReloadWebSite() {
        if (tabPoolManager != null) {
            tabPoolManager.reloadActive(true);
        }
    }

    public void clearAllCaches() {
        if (tabPoolManager != null) {
            tabPoolManager.clearAllWebViewCaches();
        }
        if (cacheManager != null) {
            cacheManager.clearCache();
        }
        prefs.edit()
                .remove("last_visited_url")
                .remove("last_visited_ua")
                .remove("last_visited_site_id")
                .apply();
    }

    // =========================================================================
    // Lifecycle
    // =========================================================================
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(AppBridgePlugin.class);
        super.onCreate(savedInstanceState);

        prefs = getSharedPreferences("LiteDashPrefs", MODE_PRIVATE);
        if (!prefs.contains("pull_to_refresh_default_fixed")) {
            prefs.edit()
                    .putBoolean("enable_pull_to_refresh", false)
                    .putBoolean("pull_to_refresh_default_fixed", true)
                    .apply();
        }

        siteManager = new SiteManager(this);
        pwaManager = new PwaManifestManager(this);
        cacheManager = new OfflineCacheManager(this, pwaManager);
        faviconManager = FaviconManager.getInstance(this);
        safeAreaController = new SafeAreaController(this);

        initContainersAndOverlays();
        initManagers();
        applyKeepScreenOn();
        acquireLanMulticastLock();
        initNetworkMonitor();
        initBackHandler();

        restoreInitialDestination();
        handleIncomingIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        mainHandler.post(() -> handleIncomingIntent(intent));
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (safeAreaController != null) {
            safeAreaController.reapplyCurrentWindowState();
        }
        if (floatingBallController != null) {
            floatingBallController.onConfigurationChanged();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && safeAreaController != null) {
            safeAreaController.reapplyCurrentWindowState();
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (tabPoolManager != null) {
            tabPoolManager.persistActiveTabState();
        }
    }

    @Override
    public void onStop() {
        super.onStop();
        if (tabPoolManager != null) {
            tabPoolManager.persistActiveTabState();
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (tabPoolManager != null) {
            tabPoolManager.onTrimMemory(level);
        }
    }

    @Override
    public void onDestroy() {
        if (tabPoolManager != null) {
            tabPoolManager.destroySecondaryTabs();
        }
        super.onDestroy();
    }

    // =========================================================================
    // Initialization
    // =========================================================================
    private void initContainersAndOverlays() {
        WebView primaryWv = getBridge().getWebView();
        ViewGroup hostParent = (ViewGroup) primaryWv.getParent();
        int idx = hostParent != null ? hostParent.indexOfChild(primaryWv) : -1;
        ViewGroup.LayoutParams origLp = primaryWv.getLayoutParams();

        webStageContainer = new FrameLayout(this);
        webStageContainer.setBackgroundColor(LiteDashTheme.BG_OBSIDIAN);
        if (hostParent != null && idx >= 0) {
            hostParent.addView(webStageContainer, idx, origLp != null
                    ? origLp
                    : new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            addContentView(webStageContainer, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        overlayContainer = new FrameLayout(this);
        overlayContainer.setClipChildren(false);
        overlayContainer.setClipToPadding(false);
        addContentView(overlayContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Top progress bar aligned to SafeArea lower edge
        topProgressBar = new View(this);
        topProgressBar.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{ LiteDashTheme.ACCENT_EMERALD, LiteDashTheme.ACCENT_ICE, LiteDashTheme.ACCENT_VIOLET }
        ));
        topProgressBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams progLp = new FrameLayout.LayoutParams(0, LiteDashTheme.dp(this, 2.5f));
        progLp.gravity = Gravity.TOP | Gravity.START;
        overlayContainer.addView(topProgressBar, progLp);

        // Offline snapshot floating pill banner
        offlineBanner = new UiKit.OfflineBannerView(this, () -> {
            if (tabPoolManager != null) {
                tabPoolManager.reloadActive(false);
            }
        });
        FrameLayout.LayoutParams bannerLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bannerLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        bannerLp.topMargin = safeAreaController.getSafeTopPx() + LiteDashTheme.dp(this, 10);
        overlayContainer.addView(offlineBanner, bannerLp);

        // Fullscreen HTML5 video container
        customViewContainer = new FrameLayout(this);
        customViewContainer.setBackgroundColor(Color.BLACK);
        customViewContainer.setVisibility(View.GONE);
        addContentView(customViewContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View rootContent = findViewById(android.R.id.content);
        safeAreaController.attach(rootContent != null ? rootContent : overlayContainer, webStageContainer, topProgressBar);
        safeAreaController.addInsetsListener((safeTop, navBottom, imeBottom, imeVisible) -> {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) offlineBanner.getLayoutParams();
            if (lp != null) {
                lp.topMargin = safeTop + LiteDashTheme.dp(this, 10);
                offlineBanner.setLayoutParams(lp);
            }
            if (floatingBallController != null) {
                floatingBallController.onInsetsUpdated(safeTop, navBottom, imeBottom, imeVisible);
            }
        });
    }

    private void initManagers() {
        cacheManager.setCacheEventListener(new OfflineCacheManager.CacheEventListener() {
            @Override
            public void onOfflineFallbackServed(String url, long savedAtMs, boolean isMainFrame) {
                if (isMainFrame && tabPoolManager != null) {
                    tabPoolManager.markOfflineFallbackForUrl(url, savedAtMs);
                }
            }

            @Override
            public void onLiveResponseServed(String url, boolean isMainFrame) {
                if (isMainFrame && tabPoolManager != null) {
                    tabPoolManager.markLiveResponseForUrl(url);
                }
            }
        });

        tabPoolManager = new WebTabPoolManager(
                this,
                getBridge(),
                webStageContainer,
                prefs,
                siteManager,
                pwaManager,
                cacheManager,
                faviconManager,
                safeAreaController,
                createTabHostCallbacks()
        );

        panelDialogs = new PanelDialogs(this, createDialogHost());

        floatingBallController = new FloatingBallController(
                this,
                overlayContainer,
                prefs,
                faviconManager,
                createFloatingBallActions()
        );
    }

    private WebTabPoolManager.HostCallbacks createTabHostCallbacks() {
        return new WebTabPoolManager.HostCallbacks() {
            @Override
            public boolean onShouldOverrideUrlLoading(WebView view, String url) {
                return handleSpecialUrl(url);
            }

            @Override
            public void onProgressChanged(int progress) {
                updateProgressBar(progress);
            }

            @Override
            public void onShowCustomView(View view, WebChromeClient.CustomViewCallback callback) {
                showCustomVideoView(view, callback);
            }

            @Override
            public void onHideCustomView() {
                hideCustomVideoView();
            }

            @Override
            public boolean onShowFileChooser(ValueCallback<Uri[]> filePathCallback, WebChromeClient.FileChooserParams params) {
                return launchFileChooser(filePathCallback, params);
            }

            @Override
            public void onPermissionRequest(WebView view, PermissionRequest request) {
                handleWebPermissionRequest(view, request);
            }

            @Override
            public void onGeolocationPrompt(WebView view, String origin, GeolocationPermissions.Callback callback) {
                handleGeoPermissionPrompt(view, origin, callback);
            }

            @Override
            public boolean onJsAlert(String message, JsResult result) {
                return panelDialogs.showJsAlert(message, result);
            }

            @Override
            public boolean onJsConfirm(String message, JsResult result) {
                return panelDialogs.showJsConfirm(message, result);
            }

            @Override
            public boolean onJsPrompt(String message, String defaultValue, JsPromptResult result) {
                return panelDialogs.showJsPrompt(message, defaultValue, result);
            }

            @Override
            public void onSslErrorPrompt(String failingUrl, SslErrorHandler handler) {
                panelDialogs.showSslConfirmDialog(failingUrl, handler);
            }

            @Override
            public void onDownloadStart(WebView view, String url, String ua, String contentDisposition, String mimeType, long contentLength) {
                handleDownloadStart(view, url, ua, contentDisposition, mimeType);
            }

            @Override
            public void onImageLongClick(String imageUrl) {
                panelDialogs.showImageContextMenu(imageUrl);
            }

            @Override
            public void onLinkLongClick(String linkUrl) {
                panelDialogs.showLinkContextMenu(linkUrl);
            }

            @Override
            public void onApplyEffectiveProxy(@Nullable SiteItem site, @NonNull Runnable onApplied) {
                applyEffectiveProxy(site, onApplied);
            }

            @Override
            public void onActiveTabChanged(@NonNull WebTabPoolManager.WebTab tab) {
                if (floatingBallController != null) {
                    floatingBallController.refreshUaBadge();
                }
            }

            @Override
            public void onOfflineSnapshotStateChanged(boolean offlineSnapshot, long savedAtMs) {
                if (offlineBanner == null) return;
                if (offlineSnapshot) {
                    offlineBanner.showSnapshotNotice(savedAtMs);
                } else {
                    offlineBanner.hideAnimated();
                }
            }

            @Override
            public Object getJsBridgeObject() {
                return jsBridge;
            }
        };
    }

    private PanelDialogs.Host createDialogHost() {
        return new PanelDialogs.Host() {
            @Override public SiteManager getSiteManager() { return siteManager; }
            @Override public PwaManifestManager getPwaManager() { return pwaManager; }
            @Override public OfflineCacheManager getCacheManager() { return cacheManager; }
            @Override public FaviconManager getFaviconManager() { return faviconManager; }
            @Override public WebTabPoolManager getTabPool() { return tabPoolManager; }
            @Override public SafeAreaController getSafeAreaController() { return safeAreaController; }
            @Override public SharedPreferences getPrefs() { return prefs; }
            @Override public boolean isNetworkAvailable() { return isNetworkAvailable; }

            @Override
            public void onSwitchToSite(@NonNull SiteItem site, boolean forceRootUrl) {
                tabPoolManager.switchToSite(site, 0, forceRootUrl);
            }

            @Override
            public void onOpenRawUrl(@NonNull String url) {
                tabPoolManager.openUrl(url, "", null);
            }

            @Override
            public void onSiteSaved(@NonNull SiteItem site) {
                tabPoolManager.syncSiteConfigIfAlive(site);
            }

            @Override
            public void onSiteDeleted(@NonNull String siteId) {
                tabPoolManager.removeSiteTab(siteId);
            }

            @Override
            public void onApplyKeepScreenOn() {
                applyKeepScreenOn();
            }

            @Override
            public void onApplyGlobalSettings() {
                tabPoolManager.applyGlobalSettingsToAllTabs();
            }

            @Override
            public void onApplyGlobalProxy() {
                lastAppliedProxyKey = "";
                applyEffectiveProxy(tabPoolManager.getActiveSite(), () -> {});
            }

            @Override
            public void onClearAllCaches() {
                clearAllCaches();
            }

            @Override
            public void onRequestImportConfigFile() {
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.setType("*/*");
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(Intent.createChooser(intent, "选择 LiteDash 配置文件 (.json)"), REQUEST_CONFIG_IMPORT);
            }

            @Override
            public void onDownloadImage(@NonNull String imageUrl) {
                downloadImageDirectly(imageUrl);
            }

            @Override
            public void onToggleEruda(boolean enabled) {
                WebView wv = getActiveWebView();
                if (wv == null) return;
                if (enabled) {
                    wv.evaluateJavascript(
                            "(function(){if(window.__eruda_injected)return;window.__eruda_injected=true;"
                                    + "var s=document.createElement('script');s.src='https://cdn.jsdelivr.net/npm/eruda';"
                                    + "s.onload=function(){eruda.init();};document.head.appendChild(s);})();",
                            null
                    );
                } else {
                    wv.reload();
                }
            }
        };
    }

    private FloatingBallController.Actions createFloatingBallActions() {
        return new FloatingBallController.Actions() {
            @Override
            public List<SiteItem> getOrderedSwitchSites() {
                return computeOrderedSwitchSites();
            }

            @Nullable
            @Override
            public SiteItem getActiveSite() {
                return tabPoolManager.getActiveSiteOrSnapshot();
            }

            @Override
            public boolean isSiteKeepAlive(String siteId) {
                return tabPoolManager.isSiteAlive(siteId);
            }

            @Override
            public boolean isDesktopUaActive() {
                WebTabPoolManager.WebTab t = tabPoolManager.getActiveTab();
                return t != null && t.isDesktopUa;
            }

            @Override
            public void onQuickSwitchSite(@NonNull SiteItem targetSite, int direction) {
                tabPoolManager.switchToSite(targetSite, direction, false);
            }

            @Override
            public void onReload(boolean hard) {
                tabPoolManager.reloadActive(hard);
            }

            @Override
            public void onGoBack() {
                if (!tabPoolManager.goBackActive()) {
                    Toast.makeText(MainActivity.this, "已是第一页", Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onGoForward() {
                if (!tabPoolManager.goForwardActive()) {
                    Toast.makeText(MainActivity.this, "已是最新页", Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onToggleDesktopUa() {
                tabPoolManager.toggleDesktopUaActive();
            }

            @Override
            public void onGoHome() {
                SiteItem def = siteManager.getDefaultSite();
                if (def != null) {
                    tabPoolManager.switchToSite(def, 0, false);
                }
            }

            @Override
            public void onOpenControlCenter() {
                panelDialogs.showControlCenter();
            }

            @Override
            public void onOpenSettings() {
                panelDialogs.showSettingsSheet();
            }

            @Override
            public void onOpenMoreActions() {
                panelDialogs.showMoreActionsSheet();
            }
        };
    }

    private List<SiteItem> computeOrderedSwitchSites() {
        List<SiteItem> all = siteManager.getSites();
        int orderMode = prefs.getInt("switch_order_mode", SiteOrderHelper.SWITCH_ORDER_OPENED_ONLY);
        String activeKey = tabPoolManager.getActiveTabKey();
        List<String> mruKeys = tabPoolManager.getMruSiteIds();

        if (orderMode == SiteOrderHelper.SWITCH_ORDER_OPENED_ONLY) {
            return SiteOrderHelper.buildOpenedOnlyBilateralOrder(
                    all,
                    tabPoolManager.getEphemeralOpenSiteSnapshots(),
                    activeKey,
                    mruKeys
            );
        }
        if (orderMode == SiteOrderHelper.SWITCH_ORDER_LIST || all.size() <= 1) {
            return all;
        }
        return SiteOrderHelper.buildBilateralSwitchOrder(all, activeKey, mruKeys);
    }

    private void restoreInitialDestination() {
        String lastSiteId = prefs.getString("last_visited_site_id", null);
        if (lastSiteId != null && !lastSiteId.isEmpty()) {
            SiteItem saved = siteManager.findSiteById(lastSiteId);
            if (saved != null) {
                tabPoolManager.switchToSite(saved, 0, false);
                return;
            }
        }
        String lastUrl = prefs.getString("last_visited_url", null);
        String lastUa = prefs.getString("last_visited_ua", "");
        if (SiteUrlHelper.isHttpUrl(lastUrl) && !lastUrl.startsWith("http://localhost")) {
            tabPoolManager.openUrl(lastUrl, lastUa, null);
            return;
        }
        SiteItem defSite = siteManager.getDefaultSite();
        if (defSite != null) {
            tabPoolManager.switchToSite(defSite, 0, false);
        }
    }

    private void handleIncomingIntent(@Nullable Intent intent) {
        if (intent == null || intent.getData() == null) return;
        String dataUrl = intent.getData().toString();
        if (!handleSpecialUrl(dataUrl) && SiteUrlHelper.isHttpUrl(dataUrl)) {
            tabPoolManager.openUrl(dataUrl, "", null);
        }
    }

    private void initBackHandler() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (customView != null) {
                    hideCustomVideoView();
                    return;
                }
                if (panelDialogs != null && panelDialogs.dismissIfShowing()) {
                    return;
                }
                if (floatingBallController != null && floatingBallController.isMenuExpanded()) {
                    floatingBallController.collapseMenu();
                    return;
                }
                if (tabPoolManager != null && tabPoolManager.goBackActive()) {
                    return;
                }
                long now = System.currentTimeMillis();
                if (now - lastBackPressTime < 2000L) {
                    finish();
                } else {
                    lastBackPressTime = now;
                    Toast.makeText(MainActivity.this, "再按一次退出轻舟", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    // =========================================================================
    // Progress Bar, Video Fullscreen, Keep Screen On, Proxy, Network
    // =========================================================================
    private void updateProgressBar(int newProgress) {
        if (topProgressBar == null) return;
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        if (newProgress < 100) {
            topProgressBar.animate().cancel();
            topProgressBar.setVisibility(View.VISIBLE);
            topProgressBar.setAlpha(1f);
            ViewGroup.LayoutParams lp = topProgressBar.getLayoutParams();
            lp.width = Math.max(LiteDashTheme.dp(this, 12), Math.round(screenWidth * (newProgress / 100f)));
            topProgressBar.setLayoutParams(lp);
        } else {
            ViewGroup.LayoutParams lp = topProgressBar.getLayoutParams();
            lp.width = screenWidth;
            topProgressBar.setLayoutParams(lp);
            topProgressBar.animate().alpha(0f).setDuration(240)
                    .withEndAction(() -> topProgressBar.setVisibility(View.GONE)).start();
        }
    }

    private void showCustomVideoView(View view, WebChromeClient.CustomViewCallback callback) {
        if (customView != null) {
            hideCustomVideoView();
            return;
        }
        customView = view;
        customViewCallback = callback;
        customViewContainer.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        customViewContainer.setVisibility(View.VISIBLE);
        if (floatingBallController != null) floatingBallController.setVisible(false);
        if (topProgressBar != null) topProgressBar.setVisibility(View.GONE);
        webStageContainer.setVisibility(View.GONE);
        safeAreaController.setVideoFullscreenActive(true);
    }

    public void hideCustomVideoView() {
        if (customView == null) return;
        customViewContainer.removeView(customView);
        customViewContainer.setVisibility(View.GONE);
        customView = null;
        if (customViewCallback != null) {
            try { customViewCallback.onCustomViewHidden(); } catch (Exception ignored) {}
            customViewCallback = null;
        }
        webStageContainer.setVisibility(View.VISIBLE);
        if (floatingBallController != null) floatingBallController.setVisible(true);
        safeAreaController.setVideoFullscreenActive(false);
    }

    private void applyKeepScreenOn() {
        if (prefs.getBoolean("keep_screen_on", false)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void acquireLanMulticastLock() {
        try {
            WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                WifiManager.MulticastLock lock = wifi.createMulticastLock("LiteDashMulticast");
                lock.setReferenceCounted(true);
                lock.acquire();
            }
        } catch (Exception ignored) {}
    }

    private void applyEffectiveProxy(@Nullable SiteItem site, @NonNull Runnable onApplied) {
        String host = "";
        String port = "";
        if (site != null && site.hasCustomProxy()) {
            host = site.getProxyHost().trim();
            port = site.getProxyPort().trim();
        } else {
            host = prefs.getString("proxy_host", "").trim();
            port = prefs.getString("proxy_port", "").trim();
        }
        String proxyKey = host + ":" + port;
        if (proxyKey.equals(lastAppliedProxyKey)) {
            onApplied.run();
            return;
        }
        lastAppliedProxyKey = proxyKey;
        try {
            java.util.concurrent.Executor executor = ContextCompat.getMainExecutor(this);
            if (host.isEmpty() || port.isEmpty()) {
                ProxyController.getInstance().clearProxyOverride(executor, onApplied);
            } else {
                ProxyConfig config = new ProxyConfig.Builder()
                        .addProxyRule(host + ":" + port)
                        .addDirect()
                        .build();
                ProxyController.getInstance().setProxyOverride(config, executor, onApplied);
            }
        } catch (Exception e) {
            onApplied.run();
        }
    }

    private void initNetworkMonitor() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(@NonNull Network network) {
                    runOnUiThread(() -> {
                        boolean wasOffline = !isNetworkAvailable;
                        isNetworkAvailable = true;
                        if (wasOffline) {
                            Toast.makeText(MainActivity.this, "网络已恢复连接", Toast.LENGTH_SHORT).show();
                            if (tabPoolManager != null) {
                                tabPoolManager.onNetworkRestored();
                            }
                        }
                    });
                }

                @Override
                public void onLost(@NonNull Network network) {
                    runOnUiThread(() -> isNetworkAvailable = false);
                }
            };
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(cb);
            } else {
                cm.registerNetworkCallback(new NetworkRequest.Builder()
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), cb);
            }
        } catch (Exception ignored) {}
    }

    // =========================================================================
    // Special URLs, Permissions, Downloads, File Upload & JS Bridge
    // =========================================================================
    private boolean handleSpecialUrl(@Nullable String url) {
        if (url == null || url.isEmpty()) return false;
        if (url.startsWith("litedash://open-menu")) {
            runOnUiThread(this::showNativeMenu);
            return true;
        }
        if (url.startsWith("litedash://settings")) {
            runOnUiThread(this::showSettingsDialog);
            return true;
        }
        if (url.startsWith("litedash://quick-jump")) {
            runOnUiThread(this::showQuickJumpDialog);
            return true;
        }
        if (url.startsWith("litedash://add")) {
            runOnUiThread(() -> panelDialogs.showSiteEditor(-1, null, null));
            return true;
        }
        if (url.startsWith("litedash://edit")) {
            runOnUiThread(() -> panelDialogs.showSiteEditor(0, null, null));
            return true;
        }
        if (url.startsWith("http://") || url.startsWith("https://")
                || url.startsWith("file://") || url.startsWith("about:") || url.startsWith("data:")) {
            return false;
        }
        try {
            Intent intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
            if (intent != null) {
                intent.addCategory(Intent.CATEGORY_BROWSABLE);
                intent.setComponent(null);
                intent.setSelector(null);
                if (getPackageManager().resolveActivity(intent, 0) != null) {
                    startActivity(intent);
                    return true;
                }
                String fallback = intent.getStringExtra("browser_fallback_url");
                if (SiteUrlHelper.isHttpUrl(fallback)) {
                    tabPoolManager.openUrl(fallback, "", null);
                    return true;
                }
            }
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                return true;
            } catch (Exception ignored) {}
        }
        return true;
    }

    private void handleWebPermissionRequest(WebView wv, PermissionRequest request) {
        runOnUiThread(() -> {
            SiteItem site = siteManager.findSiteByUrl(wv.getUrl());
            String siteName = site != null ? site.getName() : "当前站点";
            boolean hasVideo = false;
            boolean hasAudio = false;
            for (String r : request.getResources()) {
                if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)) hasVideo = true;
                if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) hasAudio = true;
            }
            String permKey = hasVideo ? "perm_camera" : (hasAudio ? "perm_audio" : null);
            String permTitle = hasVideo ? "相机/扫码" : (hasAudio ? "麦克风/音频" : "硬件访问");
            String policy = "ask";
            if (site != null && permKey != null) {
                policy = "perm_camera".equals(permKey) ? site.getPermCamera() : site.getPermAudio();
            }
            if ("allow".equals(policy)) {
                grantWebViewPermission(request);
            } else if ("deny".equals(policy)) {
                request.deny();
            } else {
                panelDialogs.showPermissionDialog(siteName, permTitle, permKey, site,
                        () -> grantWebViewPermission(request), request::deny);
            }
        });
    }

    private void handleGeoPermissionPrompt(WebView wv, String origin, GeolocationPermissions.Callback callback) {
        runOnUiThread(() -> {
            SiteItem site = siteManager.findSiteByUrl(wv.getUrl());
            String siteName = site != null ? site.getName() : origin;
            String policy = site != null ? site.getPermGeo() : "ask";
            if ("allow".equals(policy)) {
                grantGeoPermission(origin, callback, true);
            } else if ("deny".equals(policy)) {
                callback.invoke(origin, false, false);
            } else {
                panelDialogs.showPermissionDialog(siteName, "地理位置", "perm_geo", site,
                        () -> grantGeoPermission(origin, callback, false),
                        () -> callback.invoke(origin, false, false));
            }
        });
    }

    private void grantWebViewPermission(PermissionRequest request) {
        List<String> osPerms = new ArrayList<>();
        for (String r : request.getResources()) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)
                    && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                osPerms.add(Manifest.permission.CAMERA);
            }
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)
                    && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                osPerms.add(Manifest.permission.RECORD_AUDIO);
            }
        }
        if (!osPerms.isEmpty()) {
            ActivityCompat.requestPermissions(this, osPerms.toArray(new String[0]), 101);
        }
        request.grant(request.getResources());
    }

    private void grantGeoPermission(String origin, GeolocationPermissions.Callback callback, boolean retain) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{ Manifest.permission.ACCESS_FINE_LOCATION }, 102);
        }
        callback.invoke(origin, true, retain);
    }

    private boolean launchFileChooser(ValueCallback<Uri[]> filePathCallback, WebChromeClient.FileChooserParams params) {
        if (fileUploadCallback != null) {
            fileUploadCallback.onReceiveValue(null);
            fileUploadCallback = null;
        }
        fileUploadCallback = filePathCallback;
        try {
            startActivityForResult(Intent.createChooser(params.createIntent(), "选择上传文件"), FILE_CHOOSER_REQUEST_CODE);
            return true;
        } catch (Exception e) {
            try {
                Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                fallback.addCategory(Intent.CATEGORY_OPENABLE);
                fallback.setType("*/*");
                startActivityForResult(Intent.createChooser(fallback, "选择上传文件"), FILE_CHOOSER_REQUEST_CODE);
                return true;
            } catch (Exception ex) {
                fileUploadCallback.onReceiveValue(null);
                fileUploadCallback = null;
                return false;
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_REQUEST_CODE && fileUploadCallback != null) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                if (data.getData() != null) {
                    results = new Uri[]{ data.getData() };
                } else if (data.getClipData() != null) {
                    ClipData clip = data.getClipData();
                    results = new Uri[clip.getItemCount()];
                    for (int i = 0; i < clip.getItemCount(); i++) {
                        results[i] = clip.getItemAt(i).getUri();
                    }
                }
            }
            fileUploadCallback.onReceiveValue(results);
            fileUploadCallback = null;
        } else if (requestCode == REQUEST_CONFIG_IMPORT && resultCode == RESULT_OK && data != null && data.getData() != null) {
            boolean success = siteManager.importConfigFile(this, data.getData());
            Toast.makeText(this, success ? "备份文件导入成功" : "无法解析该备份文件", Toast.LENGTH_SHORT).show();
            if (success) {
                panelDialogs.showControlCenter();
            }
        }
    }

    private void handleDownloadStart(WebView wv, String downloadUrl, String userAgent, String contentDisposition, String mimeType) {
        if (downloadUrl == null) return;
        String fileName = URLUtil.guessFileName(downloadUrl, contentDisposition, mimeType);
        if (downloadUrl.startsWith("data:")) {
            saveDataUriToDownloads(downloadUrl, fileName);
            return;
        }
        if (downloadUrl.startsWith("blob:")) {
            saveBlobUriToDownloads(wv, downloadUrl, fileName, mimeType);
            return;
        }
        try {
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(downloadUrl));
            if (mimeType != null && !mimeType.isEmpty()) req.setMimeType(mimeType);
            String cookie = CookieManager.getInstance().getCookie(downloadUrl);
            if (cookie != null) req.addRequestHeader("Cookie", cookie);
            if (userAgent != null) req.addRequestHeader("User-Agent", userAgent);
            req.setDescription("轻舟下载管理器");
            req.setTitle(fileName);
            req.allowScanningByMediaScanner();
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm != null) {
                dm.enqueue(req);
                Toast.makeText(this, "开始下载：" + fileName, Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)));
            } catch (Exception ex) {
                Toast.makeText(this, "下载唤起失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void downloadImageDirectly(String imageUrl) {
        try {
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) return;
            String fileName = "IMG_" + System.currentTimeMillis() + ".jpg";
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(imageUrl));
            req.setTitle(fileName);
            req.setDescription("轻舟图片保存");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
            dm.enqueue(req);
            Toast.makeText(this, "已加入下载队列：" + fileName, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "保存失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void saveBase64ToDownloads(String base64Data, String filename, String mimeType) {
        try {
            if (base64Data == null || base64Data.isEmpty()) return;
            String b64 = base64Data.contains(",") ? base64Data.substring(base64Data.indexOf(',') + 1) : base64Data;
            writeBytesToDownloads(Base64.decode(b64, Base64.DEFAULT), filename, mimeType);
        } catch (Exception e) {
            Toast.makeText(this, "文件导出失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void saveDataUriToDownloads(String dataUri, String suggestedName) {
        try {
            int comma = dataUri.indexOf(',');
            if (comma == -1) return;
            String meta = dataUri.substring(5, comma);
            String data = dataUri.substring(comma + 1);
            boolean isBase64 = meta.contains(";base64");
            String mimeType = meta.contains(";") ? meta.substring(0, meta.indexOf(';')) : (meta.isEmpty() ? "application/octet-stream" : meta);
            byte[] bytes = isBase64 ? Base64.decode(data, Base64.DEFAULT) : URLDecoder.decode(data, "UTF-8").getBytes(StandardCharsets.UTF_8);
            if (suggestedName == null || suggestedName.isEmpty() || "downloadfile".equals(suggestedName)) {
                suggestedName = "export_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
                if (mimeType.contains("json")) suggestedName += ".json";
                else if (mimeType.contains("yaml") || mimeType.contains("yml")) suggestedName += ".yaml";
                else if (mimeType.contains("tar")) suggestedName += ".tar.gz";
                else suggestedName += ".bin";
            }
            writeBytesToDownloads(bytes, suggestedName, mimeType);
        } catch (Exception e) {
            Toast.makeText(this, "Data URI 保存失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void saveBlobUriToDownloads(WebView wv, String blobUrl, String filename, String mimeType) {
        if (wv == null) return;
        String safeName = (filename != null && !filename.isEmpty()) ? filename : ("blob_export_" + System.currentTimeMillis() + ".bin");
        String safeMime = mimeType != null ? mimeType : "";
        Toast.makeText(this, "正在导出文件：" + safeName, Toast.LENGTH_SHORT).show();
        String js = "(function(){try{var x=new XMLHttpRequest();x.open('GET','" + blobUrl + "',true);x.responseType='blob';"
                + "x.onload=function(){if(this.status===200||this.status===0){var r=new FileReader();r.readAsDataURL(this.response);"
                + "r.onloadend=function(){if(window.LiteDashHost&&window.LiteDashHost.saveBlobData){"
                + "window.LiteDashHost.saveBlobData(r.result,'" + safeName + "','" + safeMime + "');}};}};x.send();}catch(e){}})();";
        wv.evaluateJavascript(js, null);
    }

    private void writeBytesToDownloads(byte[] bytes, String fileName, String mimeType) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                if (mimeType != null && !mimeType.isEmpty()) {
                    values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
                }
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri != null) {
                    try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                        if (os != null) {
                            os.write(bytes);
                            os.flush();
                        }
                    }
                    Toast.makeText(this, "已保存至下载目录：" + fileName, Toast.LENGTH_LONG).show();
                    return;
                }
            }
            File downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (!downloadsDir.exists()) downloadsDir.mkdirs();
            File dest = new File(downloadsDir, fileName);
            try (FileOutputStream fos = new FileOutputStream(dest)) {
                fos.write(bytes);
                fos.flush();
            }
            MediaScannerConnection.scanFile(this, new String[]{ dest.getAbsolutePath() }, null, null);
            Toast.makeText(this, "已保存至下载目录：" + fileName, Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "写入下载目录失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    public class LiteDashBridge {
        @JavascriptInterface
        public void saveBlobData(String base64Data, String filename, String mimeType) {
            runOnUiThread(() -> saveBase64ToDownloads(base64Data, filename, mimeType));
        }

        @JavascriptInterface
        public void openMenu() {
            runOnUiThread(MainActivity.this::showNativeMenu);
        }

        @JavascriptInterface
        public void reload() {
            runOnUiThread(() -> {
                if (tabPoolManager != null) tabPoolManager.reloadActive(false);
            });
        }

        @JavascriptInterface
        public void goBack() {
            runOnUiThread(() -> {
                if (tabPoolManager != null) tabPoolManager.goBackActive();
            });
        }

        @JavascriptInterface
        public void openUrl(String url) {
            runOnUiThread(() -> {
                if (tabPoolManager != null && SiteUrlHelper.isHttpUrl(url)) {
                    tabPoolManager.openUrl(url, "", null);
                }
            });
        }
    }
}
