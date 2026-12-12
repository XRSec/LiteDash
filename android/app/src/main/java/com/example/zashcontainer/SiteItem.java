package com.example.zashcontainer;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

public class SiteItem {
    public static final int TOP_MODE_FULLSCREEN = 0;
    public static final int TOP_MODE_IMMERSIVE_PASSTHROUGH = 1;
    public static final int TOP_MODE_SMART_BAR = 2;

    public static final int CACHE_MODE_SMART = 0;
    public static final int CACHE_MODE_DIRECT = 1;
    public static final int CACHE_MODE_OFFLINE_FIRST = 2;

    private String id;
    private String name;
    private String url;
    private String ua;
    private boolean fitStatusBar;
    private String permCamera;
    private String permAudio;
    private String permGeo;
    private boolean forceDark;
    private boolean isDefault;
    private String wanUrl;
    private boolean autoRoute;
    private String proxyHost;
    private String proxyPort;
    private int textZoom;
    private int topPaddingMode;
    private String lastUrl;
    private int cacheMode;

    public SiteItem() {
        this.id = UUID.randomUUID().toString();
        this.name = "";
        this.url = "";
        this.ua = "";
        this.fitStatusBar = true;
        this.topPaddingMode = TOP_MODE_SMART_BAR;
        this.permCamera = "ask";
        this.permAudio = "ask";
        this.permGeo = "ask";
        this.forceDark = false;
        this.isDefault = false;
        this.wanUrl = "";
        this.autoRoute = true;
        this.proxyHost = "";
        this.proxyPort = "";
        this.textZoom = 100;
        this.lastUrl = "";
        this.cacheMode = CACHE_MODE_SMART;
    }

    public SiteItem(String name, String url, String ua, boolean fitStatusBar) {
        this();
        this.name = name;
        this.url = url;
        this.ua = ua != null ? ua : "";
        this.fitStatusBar = fitStatusBar;
        this.topPaddingMode = fitStatusBar ? TOP_MODE_SMART_BAR : TOP_MODE_FULLSCREEN;
    }

    public SiteItem(String name, String url) {
        this(name, url, "", true);
    }

    public static SiteItem fromJson(JSONObject obj) {
        SiteItem item = new SiteItem();
        if (obj == null) return item;
        String storedId = obj.optString("id", "");
        item.name = obj.optString("name", "未命名终端");
        item.url = obj.optString("url", "");
        if (storedId != null && !storedId.trim().isEmpty()) {
            item.id = storedId.trim();
        } else {
            item.id = deriveStableLegacyId(item.url, item.name);
        }
        item.ua = obj.optString("ua", "");
        item.fitStatusBar = obj.optBoolean("fit_status_bar", true);
        if (obj.has("top_padding_mode")) {
            int mode = obj.optInt("top_padding_mode", TOP_MODE_SMART_BAR);
            item.topPaddingMode = clampTopMode(mode);
        } else {
            item.topPaddingMode = item.fitStatusBar ? TOP_MODE_SMART_BAR : TOP_MODE_FULLSCREEN;
        }
        item.permCamera = obj.optString("perm_camera", "ask");
        item.permAudio = obj.optString("perm_audio", "ask");
        item.permGeo = obj.optString("perm_geo", "ask");
        item.forceDark = obj.optBoolean("force_dark", false);
        item.isDefault = obj.optBoolean("is_default", false);
        item.wanUrl = obj.optString("wan_url", "");
        item.autoRoute = obj.optBoolean("auto_route", true);
        item.proxyHost = obj.optString("proxy_host", "");
        item.proxyPort = obj.optString("proxy_port", "");
        item.textZoom = obj.optInt("text_zoom", 100);
        item.lastUrl = obj.optString("last_url", "");
        item.cacheMode = clampCacheMode(obj.optInt("cache_mode", CACHE_MODE_SMART));
        return item;
    }

    private static String deriveStableLegacyId(String url, String name) {
        String seed = (url != null ? url : "") + "|" + (name != null ? name : "");
        return "site_" + Integer.toHexString(seed.hashCode());
    }

    private static int clampTopMode(int mode) {
        if (mode < TOP_MODE_FULLSCREEN || mode > TOP_MODE_SMART_BAR) {
            return TOP_MODE_SMART_BAR;
        }
        return mode;
    }

    private static int clampCacheMode(int mode) {
        if (mode < CACHE_MODE_SMART || mode > CACHE_MODE_OFFLINE_FIRST) {
            return CACHE_MODE_SMART;
        }
        return mode;
    }

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("id", id);
            obj.put("name", name);
            obj.put("url", url);
            obj.put("ua", ua);
            obj.put("fit_status_bar", fitStatusBar);
            obj.put("top_padding_mode", topPaddingMode);
            obj.put("perm_camera", permCamera);
            obj.put("perm_audio", permAudio);
            obj.put("perm_geo", permGeo);
            obj.put("force_dark", forceDark);
            obj.put("is_default", isDefault);
            obj.put("wan_url", wanUrl);
            obj.put("auto_route", autoRoute);
            obj.put("proxy_host", proxyHost);
            obj.put("proxy_port", proxyPort);
            obj.put("text_zoom", textZoom);
            obj.put("last_url", lastUrl != null ? lastUrl : "");
            obj.put("cache_mode", cacheMode);
        } catch (JSONException e) {
            e.printStackTrace();
        }
        return obj;
    }

    public SiteItem copy() {
        SiteItem c = new SiteItem();
        c.id = this.id;
        c.name = this.name;
        c.url = this.url;
        c.ua = this.ua;
        c.fitStatusBar = this.fitStatusBar;
        c.topPaddingMode = this.topPaddingMode;
        c.permCamera = this.permCamera;
        c.permAudio = this.permAudio;
        c.permGeo = this.permGeo;
        c.forceDark = this.forceDark;
        c.isDefault = this.isDefault;
        c.wanUrl = this.wanUrl;
        c.autoRoute = this.autoRoute;
        c.proxyHost = this.proxyHost;
        c.proxyPort = this.proxyPort;
        c.textZoom = this.textZoom;
        c.lastUrl = this.lastUrl;
        c.cacheMode = this.cacheMode;
        return c;
    }

    public String getId() {
        if (id == null || id.isEmpty()) {
            id = deriveStableLegacyId(url, name);
        }
        return id;
    }

    public void setId(String id) {
        if (id != null && !id.trim().isEmpty()) {
            this.id = id.trim();
        }
    }

    public int getTopPaddingMode() {
        return clampTopMode(topPaddingMode);
    }

    public void setTopPaddingMode(int topPaddingMode) {
        this.topPaddingMode = clampTopMode(topPaddingMode);
        this.fitStatusBar = (this.topPaddingMode > TOP_MODE_FULLSCREEN);
    }

    public String getLastUrl() {
        return lastUrl != null ? lastUrl : "";
    }

    public void setLastUrl(String lastUrl) {
        this.lastUrl = lastUrl != null ? lastUrl : "";
    }

    public int getCacheMode() {
        return clampCacheMode(cacheMode);
    }

    public void setCacheMode(int cacheMode) {
        this.cacheMode = clampCacheMode(cacheMode);
    }

    public int getTextZoom() {
        return textZoom > 0 ? textZoom : 100;
    }

    public void setTextZoom(int textZoom) {
        this.textZoom = (textZoom >= 50 && textZoom <= 200) ? textZoom : 100;
    }

    public boolean hasCustomProxy() {
        return proxyHost != null && !proxyHost.trim().isEmpty()
                && proxyPort != null && !proxyPort.trim().isEmpty();
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }

    public String getUa() { return ua != null ? ua : ""; }
    public void setUa(String ua) { this.ua = ua != null ? ua : ""; }

    public boolean isFitStatusBar() { return fitStatusBar || topPaddingMode > TOP_MODE_FULLSCREEN; }
    public void setFitStatusBar(boolean fitStatusBar) {
        this.fitStatusBar = fitStatusBar;
        if (!fitStatusBar) {
            this.topPaddingMode = TOP_MODE_FULLSCREEN;
        } else if (this.topPaddingMode == TOP_MODE_FULLSCREEN) {
            this.topPaddingMode = TOP_MODE_SMART_BAR;
        }
    }

    public String getPermCamera() { return permCamera; }
    public void setPermCamera(String permCamera) { this.permCamera = permCamera; }

    public String getPermAudio() { return permAudio; }
    public void setPermAudio(String permAudio) { this.permAudio = permAudio; }

    public String getPermGeo() { return permGeo; }
    public void setPermGeo(String permGeo) { this.permGeo = permGeo; }

    public boolean isForceDark() { return forceDark; }
    public void setForceDark(boolean forceDark) { this.forceDark = forceDark; }

    public boolean isDefault() { return isDefault; }
    public void setDefault(boolean isDefault) { this.isDefault = isDefault; }

    public String getWanUrl() { return wanUrl != null ? wanUrl : ""; }
    public void setWanUrl(String wanUrl) { this.wanUrl = wanUrl != null ? wanUrl : ""; }

    public boolean isAutoRoute() { return autoRoute; }
    public void setAutoRoute(boolean autoRoute) { this.autoRoute = autoRoute; }

    public String getProxyHost() { return proxyHost != null ? proxyHost : ""; }
    public void setProxyHost(String proxyHost) { this.proxyHost = proxyHost != null ? proxyHost : ""; }

    public String getProxyPort() { return proxyPort != null ? proxyPort : ""; }
    public void setProxyPort(String proxyPort) { this.proxyPort = proxyPort != null ? proxyPort : ""; }
}
