package com.example.zashcontainer;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * PWA 规范驱动的智能应用管理器：
 * 1. 自动探测站点是否声明了 W3C Web App Manifest
 * 2. 解析 Manifest 中的 start_url, scope 等配置
 * 3. 仅对已确认是 PWA 的站点开启静态资源离线加速，其他网站 100% 直通原生网络栈
 */
public class PwaManifestManager {

    private final Context context;
    private final SharedPreferences pwaPrefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    // 内存中缓存已验证的 PWA 站点 Origin (如 "https://pi.ai", "https://cpa.xrsec.org")
    private final ConcurrentHashMap<String, PwaAppInfo> verifiedPwaMap = new ConcurrentHashMap<>();

    public static class PwaAppInfo {
        public String origin;
        public String manifestUrl;
        public String name;
        public String scope;
        public String startUrl;
        public long detectedTime;

        public boolean isInScope(Uri uri) {
            if (uri == null) return false;
            String path = uri.getPath();
            if (path == null) path = "/";
            if (scope == null || scope.isEmpty()) return true;
            return path.startsWith(scope);
        }
    }

    public PwaManifestManager(Context context) {
        this.context = context.getApplicationContext();
        this.pwaPrefs = this.context.getSharedPreferences("LiteDashPwaRegistry", Context.MODE_PRIVATE);
        loadPersistedPwas();
    }

    private void loadPersistedPwas() {
        try {
            String jsonStr = pwaPrefs.getString("pwa_apps", "[]");
            JSONArray array = new JSONArray(jsonStr);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                PwaAppInfo info = new PwaAppInfo();
                info.origin = obj.optString("origin");
                info.manifestUrl = obj.optString("manifestUrl");
                info.name = obj.optString("name");
                info.scope = obj.optString("scope", "/");
                info.startUrl = obj.optString("startUrl", "/");
                info.detectedTime = obj.optLong("detectedTime");
                if (info.origin != null && !info.origin.isEmpty()) {
                    verifiedPwaMap.put(info.origin, info);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private synchronized void savePersistedPwas() {
        try {
            JSONArray array = new JSONArray();
            for (PwaAppInfo info : verifiedPwaMap.values()) {
                JSONObject obj = new JSONObject();
                obj.put("origin", info.origin);
                obj.put("manifestUrl", info.manifestUrl);
                obj.put("name", info.name);
                obj.put("scope", info.scope);
                obj.put("startUrl", info.startUrl);
                obj.put("detectedTime", info.detectedTime);
                array.put(obj);
            }
            pwaPrefs.edit().putString("pwa_apps", array.toString()).apply();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * 判断某个 URL 所在站点是否为已认证的合法 PWA 应用
     */
    public boolean isPwa(Uri uri) {
        if (uri == null) return false;
        String origin = getOrigin(uri);
        if (origin == null) return false;
        PwaAppInfo info = verifiedPwaMap.get(origin);
        return info != null && info.isInScope(uri);
    }

    /**
     * 提取 Origin (scheme + host + optional port)
     */
    public String getOrigin(Uri uri) {
        if (uri == null || uri.getScheme() == null || uri.getHost() == null) return null;
        int port = uri.getPort();
        if (port == -1 || (port == 80 && "http".equalsIgnoreCase(uri.getScheme())) 
                || (port == 443 && "https".equalsIgnoreCase(uri.getScheme()))) {
            return uri.getScheme().toLowerCase() + "://" + uri.getHost().toLowerCase();
        }
        return uri.getScheme().toLowerCase() + "://" + uri.getHost().toLowerCase() + ":" + port;
    }

    /**
     * 异步探测与解析 PWA Manifest 配置文件
     */
    public void inspectAndRegisterManifest(final String pageUrl, final String manifestHref, final String userAgent) {
        if (pageUrl == null || manifestHref == null || manifestHref.isEmpty()) return;

        executor.execute(() -> {
            try {
                Uri pageUri = Uri.parse(pageUrl);
                String origin = getOrigin(pageUri);
                if (origin == null) return;

                // 解析 manifest 的绝对路径
                String absoluteManifestUrl;
                if (manifestHref.startsWith("http://") || manifestHref.startsWith("https://")) {
                    absoluteManifestUrl = manifestHref;
                } else if (manifestHref.startsWith("/")) {
                    absoluteManifestUrl = origin + manifestHref;
                } else {
                    String basePath = pageUri.getPath();
                    if (basePath == null || basePath.isEmpty()) basePath = "/";
                    int lastSlash = basePath.lastIndexOf('/');
                    String parentPath = (lastSlash >= 0) ? basePath.substring(0, lastSlash + 1) : "/";
                    absoluteManifestUrl = origin + parentPath + manifestHref;
                }

                // 请求并解析 Manifest 配置文件
                URL url = new URL(absoluteManifestUrl);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(3000);
                conn.setReadTimeout(3000);
                if (conn instanceof javax.net.ssl.HttpsURLConnection) {
                    boolean trustAll = context.getSharedPreferences("LiteDashPrefs", Context.MODE_PRIVATE).getBoolean("trust_all_ssl", true);
                    if (trustAll || isLocalAddress(url.getHost())) {
                        javax.net.ssl.HttpsURLConnection https = (javax.net.ssl.HttpsURLConnection) conn;
                        javax.net.ssl.SSLSocketFactory ssf = getTrustAllSSLSocketFactory();
                        if (ssf != null) https.setSSLSocketFactory(ssf);
                        https.setHostnameVerifier((hostname, session) -> true);
                    }
                }
                if (userAgent != null && !userAgent.isEmpty()) {
                    conn.setRequestProperty("User-Agent", userAgent);
                }
                conn.connect();

                if (conn.getResponseCode() == 200) {
                    InputStream is = conn.getInputStream();
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int len;
                    while ((len = is.read(buf)) != -1) {
                        baos.write(buf, 0, len);
                    }
                    is.close();

                    String content = baos.toString("UTF-8");
                    JSONObject manifestJson = new JSONObject(content);

                    // 校验是否符合 PWA Manifest 规范 (必须包含 name/short_name 或 icons 或 start_url)
                    boolean hasIdentity = manifestJson.has("name") || manifestJson.has("short_name");
                    boolean hasIcons = manifestJson.has("icons");
                    boolean hasStartUrl = manifestJson.has("start_url");

                    if (hasIdentity || hasIcons || hasStartUrl) {
                        PwaAppInfo info = new PwaAppInfo();
                        info.origin = origin;
                        info.manifestUrl = absoluteManifestUrl;
                        info.name = manifestJson.optString("name", manifestJson.optString("short_name", "PWA App"));
                        info.scope = manifestJson.optString("scope", "/");
                        info.startUrl = manifestJson.optString("start_url", "/");
                        info.detectedTime = System.currentTimeMillis();

                        verifiedPwaMap.put(origin, info);
                        savePersistedPwas();
                    }
                }
                conn.disconnect();
            } catch (Exception ignored) {
                // 无法连接或非标准 manifest 时静默忽略，不产生任何副作用
            }
        });
    }

    public PwaAppInfo getPwaInfo(Uri uri) {
        String origin = getOrigin(uri);
        return origin != null ? verifiedPwaMap.get(origin) : null;
    }

    public void unregisterPwa(String origin) {
        if (origin != null && verifiedPwaMap.remove(origin) != null) {
            savePersistedPwas();
        }
    }

    private static boolean isLocalAddress(String host) {
        if (host == null) return false;
        if (host.equalsIgnoreCase("localhost") || host.endsWith(".local") || host.endsWith(".lan")) return true;
        if (host.equals("127.0.0.1") || host.equals("::1")) return true;
        if (host.startsWith("192.168.") || host.startsWith("10.")) return true;
        if (host.startsWith("172.")) {
            String[] parts = host.split("\\.");
            if (parts.length >= 2) {
                try {
                    int second = Integer.parseInt(parts[1]);
                    if (second >= 16 && second <= 31) return true;
                } catch (NumberFormatException ignored) {}
            }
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
}
