package com.example.zashcontainer;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SiteManager {

    private static final String PREF_NAME = "LiteDashPrefs";
    private static final String KEY_SITES = "sites";
    private static final String DEFAULT_SITES_JSON = 
            "[{\"name\":\"CPA 认证面板\",\"url\":\"https://cpa.xrsec.org\",\"ua\":\"\",\"fit_status_bar\":false,\"perm_camera\":\"ask\",\"perm_audio\":\"ask\",\"perm_geo\":\"ask\",\"is_default\":true}]";

    private final SharedPreferences prefs;
    private final ExecutorService probeExecutor = Executors.newFixedThreadPool(4);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public interface LatencyCallback {
        void onResult(long latencyMs); // -1 for unreachable/offline
    }

    public SiteManager(Context context) {
        this.prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        if (!prefs.contains(KEY_SITES)) {
            prefs.edit().putString(KEY_SITES, DEFAULT_SITES_JSON).apply();
        }
    }

    public List<SiteItem> getSites() {
        List<SiteItem> list = new ArrayList<>();
        String jsonStr = prefs.getString(KEY_SITES, "[]");
        try {
            JSONArray array = new JSONArray(jsonStr);
            for (int i = 0; i < array.length(); i++) {
                list.add(SiteItem.fromJson(array.getJSONObject(i)));
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return list;
    }

    public void saveSites(List<SiteItem> sites) {
        JSONArray array = new JSONArray();
        for (SiteItem item : sites) {
            array.put(item.toJson());
        }
        prefs.edit().putString(KEY_SITES, array.toString()).apply();
    }

    public SiteItem getDefaultSite() {
        List<SiteItem> list = getSites();
        for (SiteItem s : list) {
            if (s.isDefault()) return s;
        }
        return list.isEmpty() ? null : list.get(0);
    }

    public static boolean urlMatchesSite(String targetUrl, String siteUrl) {
        return SiteUrlHelper.matchesSite(targetUrl, siteUrl);
    }

    public SiteItem findSiteById(String siteId) {
        if (siteId == null || siteId.isEmpty()) return null;
        for (SiteItem s : getSites()) {
            if (siteId.equals(s.getId())) {
                return s;
            }
        }
        return null;
    }

    public void updateSiteLastUrl(String siteId, String lastUrl) {
        if (siteId == null || siteId.isEmpty() || lastUrl == null || lastUrl.isEmpty()) return;
        List<SiteItem> list = getSites();
        boolean changed = false;
        for (SiteItem s : list) {
            if (siteId.equals(s.getId())) {
                if (SiteUrlHelper.isValidRestorableLastUrl(lastUrl, s)
                        && !lastUrl.equals(s.getLastUrl())) {
                    s.setLastUrl(lastUrl);
                    changed = true;
                }
                break;
            }
        }
        if (changed) {
            saveSites(list);
        }
    }

    public void clearAllLastUrls() {
        List<SiteItem> list = getSites();
        boolean changed = false;
        for (SiteItem s : list) {
            if (!s.getLastUrl().isEmpty()) {
                s.setLastUrl("");
                changed = true;
            }
        }
        if (changed) {
            saveSites(list);
        }
    }

    public SiteItem findSiteByUrl(String url) {
        if (url == null || url.isEmpty()) return null;
        List<SiteItem> list = getSites();
        SiteItem bestMatch = null;
        int maxLen = -1;

        for (SiteItem s : list) {
            String siteUrl = s.getUrl();
            if (siteUrl != null && !siteUrl.isEmpty() && urlMatchesSite(url, siteUrl)) {
                if (siteUrl.length() > maxLen) {
                    maxLen = siteUrl.length();
                    bestMatch = s;
                }
            }
            String wanUrl = s.getWanUrl();
            if (wanUrl != null && !wanUrl.isEmpty() && urlMatchesSite(url, wanUrl)) {
                if (wanUrl.length() > maxLen) {
                    maxLen = wanUrl.length();
                    bestMatch = s;
                }
            }
        }
        return bestMatch;
    }

    public void addOrUpdateSite(int index, SiteItem site) {
        List<SiteItem> list = getSites();
        if (index >= 0 && index < list.size()) {
            SiteItem existing = list.get(index);
            site.setId(existing.getId());
            if (site.getLastUrl().isEmpty() && SiteUrlHelper.isValidRestorableLastUrl(existing.getLastUrl(), site)) {
                site.setLastUrl(existing.getLastUrl());
            }
            boolean wasDefault = existing.isDefault();
            if (wasDefault && !site.isDefault()) {
                site.setDefault(true);
            }
            list.set(index, site);
        } else {
            if (list.isEmpty()) {
                site.setDefault(true);
            }
            list.add(site);
        }
        saveSites(list);
    }

    public void moveSite(int fromIndex, int toIndex) {
        List<SiteItem> list = getSites();
        if (fromIndex >= 0 && fromIndex < list.size() && toIndex >= 0 && toIndex < list.size()) {
            SiteItem item = list.remove(fromIndex);
            list.add(toIndex, item);
            saveSites(list);
        }
    }

    public void deleteSite(int index) {
        List<SiteItem> list = getSites();
        if (index >= 0 && index < list.size()) {
            boolean wasDefault = list.get(index).isDefault();
            list.remove(index);
            if (wasDefault && !list.isEmpty()) {
                list.get(0).setDefault(true);
            }
            saveSites(list);
        }
    }

    public void setDefaultSite(int index) {
        List<SiteItem> list = getSites();
        for (int i = 0; i < list.size(); i++) {
            list.get(i).setDefault(i == index);
        }
        saveSites(list);
    }

    public String exportConfigJson() {
        try {
            JSONObject config = new JSONObject();
            config.put("version", 2);
            config.put("exported_at", System.currentTimeMillis());

            JSONArray sitesArray = new JSONArray();
            for (SiteItem item : getSites()) {
                sitesArray.put(item.toJson());
            }
            config.put("sites", sitesArray);
            config.put("proxy_host", prefs.getString("proxy_host", ""));
            config.put("proxy_port", prefs.getString("proxy_port", ""));
            config.put("keep_screen_on", prefs.getBoolean("keep_screen_on", false));
            config.put("force_dark_mode", prefs.getBoolean("force_dark_mode", false));
            config.put("trust_all_ssl", prefs.getBoolean("trust_all_ssl", true));
            config.put("keep_alive_limit", prefs.getInt("keep_alive_limit", 5));
            config.put("switch_order_mode", prefs.getInt("switch_order_mode", 0));
            return config.toString(2);
        } catch (Exception e) {
            return prefs.getString(KEY_SITES, "[]");
        }
    }

    public boolean importConfigJson(String jsonStr) {
        try {
            if (jsonStr == null || jsonStr.trim().isEmpty()) return false;
            String trimmed = jsonStr.trim();
            if (trimmed.startsWith("{")) {
                JSONObject root = new JSONObject(trimmed);
                if (root.has("sites")) {
                    JSONArray sitesArray = root.getJSONArray("sites");
                    List<SiteItem> list = new ArrayList<>();
                    for (int i = 0; i < sitesArray.length(); i++) {
                        list.add(SiteItem.fromJson(sitesArray.getJSONObject(i)));
                    }
                    if (!list.isEmpty()) {
                        saveSites(list);
                        if (root.has("proxy_host")) prefs.edit().putString("proxy_host", root.optString("proxy_host")).apply();
                        if (root.has("proxy_port")) prefs.edit().putString("proxy_port", root.optString("proxy_port")).apply();
                        if (root.has("keep_screen_on")) prefs.edit().putBoolean("keep_screen_on", root.optBoolean("keep_screen_on")).apply();
                        if (root.has("force_dark_mode")) prefs.edit().putBoolean("force_dark_mode", root.optBoolean("force_dark_mode")).apply();
                        if (root.has("trust_all_ssl")) prefs.edit().putBoolean("trust_all_ssl", root.optBoolean("trust_all_ssl", true)).apply();
                        if (root.has("keep_alive_limit")) prefs.edit().putInt("keep_alive_limit", root.optInt("keep_alive_limit", 5)).apply();
                        if (root.has("switch_order_mode")) prefs.edit().putInt("switch_order_mode", root.optInt("switch_order_mode", 0)).apply();
                        return true;
                    }
                }
            } else if (trimmed.startsWith("[")) {
                JSONArray sitesArray = new JSONArray(trimmed);
                List<SiteItem> list = new ArrayList<>();
                for (int i = 0; i < sitesArray.length(); i++) {
                    list.add(SiteItem.fromJson(sitesArray.getJSONObject(i)));
                }
                if (!list.isEmpty()) {
                    saveSites(list);
                    return true;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return false;
    }

    private static javax.net.ssl.SSLSocketFactory trustAllSslSocketFactory;
    private static synchronized javax.net.ssl.SSLSocketFactory getTrustAllSSLSocketFactory() {
        if (trustAllSslSocketFactory == null) {
            try {
                javax.net.ssl.TrustManager[] trustAll = new javax.net.ssl.TrustManager[]{
                    new javax.net.ssl.X509TrustManager() {
                        public java.security.cert.X509Certificate[] getAcceptedIssuers() { return new java.security.cert.X509Certificate[0]; }
                        public void checkClientTrusted(java.security.cert.X509Certificate[] certs, String authType) {}
                        public void checkServerTrusted(java.security.cert.X509Certificate[] certs, String authType) {}
                    }
                };
                javax.net.ssl.SSLContext sc = javax.net.ssl.SSLContext.getInstance("TLS");
                sc.init(null, trustAll, new java.security.SecureRandom());
                trustAllSslSocketFactory = sc.getSocketFactory();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        return trustAllSslSocketFactory;
    }

    public void probeSiteLatency(String targetUrl, LatencyCallback callback) {
        if (targetUrl == null || !targetUrl.startsWith("http")) {
            mainHandler.post(() -> callback.onResult(-1));
            return;
        }

        probeExecutor.execute(() -> {
            HttpURLConnection conn = null;
            long start = System.currentTimeMillis();
            try {
                URL url = new URL(targetUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(1200);
                conn.setReadTimeout(1200);
                conn.setRequestMethod("HEAD");
                conn.setInstanceFollowRedirects(true);
                if (conn instanceof javax.net.ssl.HttpsURLConnection) {
                    javax.net.ssl.HttpsURLConnection https = (javax.net.ssl.HttpsURLConnection) conn;
                    javax.net.ssl.SSLSocketFactory ssf = getTrustAllSSLSocketFactory();
                    if (ssf != null) https.setSSLSocketFactory(ssf);
                    https.setHostnameVerifier((h, s) -> true);
                }
                conn.connect();
                int code = conn.getResponseCode();
                long elapsed = System.currentTimeMillis() - start;
                mainHandler.post(() -> callback.onResult(code > 0 ? elapsed : -1));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onResult(-1));
            } finally {
                if (conn != null) {
                    try { conn.disconnect(); } catch (Exception ignored) {}
                }
            }
        });
    }

    public interface DualLatencyCallback {
        void onResult(long lanLatencyMs, long wanLatencyMs);
    }

    public void probeSiteDual(SiteItem site, DualLatencyCallback callback) {
        if (site == null) {
            mainHandler.post(() -> callback.onResult(-1, -1));
            return;
        }
        String lanUrl = site.getUrl();
        String wanUrl = site.getWanUrl();
        if (wanUrl == null || wanUrl.isEmpty()) {
            probeSiteLatency(lanUrl, lanLat -> callback.onResult(lanLat, -1));
            return;
        }
        probeSiteLatency(lanUrl, lanLat -> {
            probeSiteLatency(wanUrl, wanLat -> {
                callback.onResult(lanLat, wanLat);
            });
        });
    }

    public File exportConfigFile(Context context) {
        try {
            String json = exportConfigJson();
            File downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (!downloadDir.exists()) {
                downloadDir.mkdirs();
            }
            String timeStamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
            File backupFile = new File(downloadDir, "LiteDash_Backup_" + timeStamp + ".json");
            FileOutputStream fos = new FileOutputStream(backupFile);
            fos.write(json.getBytes("UTF-8"));
            fos.flush();
            fos.close();
            return backupFile;
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    public boolean importConfigFile(Context context, Uri uri) {
        try {
            InputStream is = context.getContentResolver().openInputStream(uri);
            if (is == null) return false;
            BufferedReader reader = new BufferedReader(new InputStreamReader(is, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append("\n");
            }
            reader.close();
            is.close();
            return importConfigJson(sb.toString().trim());
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }
}
