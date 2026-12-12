package com.example.zashcontainer;

import android.content.Context;
import android.net.Uri;
import android.webkit.CookieManager;
import android.webkit.MimeTypeMap;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Smart HTTP Cache & Offline Fallback Engine.
 *
 * Key upgrades:
 * - Works for ALL visited sites (not limited to PWA-manifest sites), respecting per-site cacheMode.
 * - Strictly disables HttpURLConnection automatic redirect following so 3xx redirects and 401/403
 *   are returned directly (null) to WebView's native network stack with intact path-scoped cookies
 *   (resolving OpenWrt LuCI 192.168.5.1 repeated login prompts).
 * - Honors Cache-Control, ETag, Last-Modified, and 304 Not Modified conditional revalidation.
 * - Falls back seamlessly to local snapshots on network failure or 502/503/504 gateway errors,
 *   notifying UI to display an unobtrusive offline snapshot pill.
 */
public class OfflineCacheManager {

    public interface CacheEventListener {
        void onOfflineFallbackServed(String url, long savedAtMs, boolean isMainFrame);
        void onLiveResponseServed(String url, boolean isMainFrame);
    }

    private static final long MAX_CACHE_SIZE = 180L * 1024L * 1024L;
    private static final long TARGET_CACHE_SIZE = 120L * 1024L * 1024L;

    private final Context context;
    private final File cacheDir;
    private final PwaManifestManager pwaManager;
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    private volatile boolean forceReload = false;
    private volatile CacheEventListener eventListener;

    private final AtomicInteger freshHitCount = new AtomicInteger(0);
    private final AtomicInteger revalidatedCount = new AtomicInteger(0);
    private final AtomicInteger offlineFallbackCount = new AtomicInteger(0);
    private final AtomicInteger networkFetchCount = new AtomicInteger(0);

    public OfflineCacheManager(Context context, PwaManifestManager pwaManager) {
        this.context = context.getApplicationContext();
        this.pwaManager = pwaManager;
        this.cacheDir = new File(this.context.getFilesDir(), "litedash_web_cache");
        if (!cacheDir.exists()) {
            cacheDir.mkdirs();
        }
    }

    public PwaManifestManager getPwaManager() {
        return pwaManager;
    }

    public void setCacheEventListener(CacheEventListener listener) {
        this.eventListener = listener;
    }

    public void setForceReload(boolean force) {
        this.forceReload = force;
    }

    public boolean isForceReload() {
        return forceReload;
    }

    public int getFreshHitCount() {
        return freshHitCount.get();
    }

    public int getRevalidatedCount() {
        return revalidatedCount.get();
    }

    public int getOfflineFallbackCount() {
        return offlineFallbackCount.get();
    }

    public int getNetworkFetchCount() {
        return networkFetchCount.get();
    }

    public WebResourceResponse shouldInterceptRequest(
            WebView view,
            WebResourceRequest request,
            String currentUa,
            int siteCacheMode
    ) {
        if (request == null || request.getUrl() == null) return null;

        Uri uri = request.getUrl();
        String scheme = uri.getScheme();
        String path = uri.getPath() != null ? uri.getPath() : "/";
        String lowerPath = path.toLowerCase(Locale.ROOT);

        if (("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                && (lowerPath.endsWith("manifest.json") || lowerPath.endsWith(".webmanifest"))) {
            pwaManager.inspectAndRegisterManifest(uri.toString(), uri.toString(), currentUa);
        }

        Map<String, String> reqHeaders = request.getRequestHeaders();
        boolean isMainFrame = request.isForMainFrame();

        if (!HttpCachePolicy.shouldInterceptRequest(
                request.getMethod(),
                scheme,
                path,
                uri.getQuery(),
                reqHeaders,
                isMainFrame,
                siteCacheMode
        )) {
            return null;
        }

        String url = uri.toString();
        boolean isHtmlDoc = HttpCachePolicy.isHtmlDocument(path, isMainFrame);
        String key = getCacheKey(url);
        File dataFile = new File(cacheDir, key + ".data");
        File metaFile = new File(cacheDir, key + ".meta");

        HttpCachePolicy.CacheMeta cachedMeta = loadMeta(metaFile);
        boolean hasLocalCopy = cachedMeta != null && dataFile.exists() && dataFile.length() > 0;
        long nowMs = System.currentTimeMillis();

        HttpCachePolicy.CacheAction action = HttpCachePolicy.decideCacheAction(
                hasLocalCopy ? cachedMeta : null,
                nowMs,
                isHtmlDoc,
                forceReload,
                siteCacheMode
        );

        if (action == HttpCachePolicy.CacheAction.SERVE_FRESH && hasLocalCopy) {
            WebResourceResponse fresh = buildResponseFromDisk(dataFile, cachedMeta, null, "HIT-FRESH");
            if (fresh != null) {
                freshHitCount.incrementAndGet();
                notifyLive(url, isMainFrame);
                return fresh;
            }
        }

        HttpURLConnection conn = null;
        try {
            URL targetUrl = new URL(url);
            conn = (HttpURLConnection) targetUrl.openConnection();
            conn.setRequestMethod("GET");
            // Critical: NEVER follow redirects inside HttpURLConnection!
            // Returning null on 3xx hands control back to WebView so path-scoped cookies (e.g. LuCI /cgi-bin/luci) are sent cleanly.
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(isMainFrame ? 3000 : 2500);
            conn.setReadTimeout(isMainFrame ? 5000 : 4500);

            if (conn instanceof javax.net.ssl.HttpsURLConnection) {
                boolean trustAll = context.getSharedPreferences("LiteDashPrefs", Context.MODE_PRIVATE)
                        .getBoolean("trust_all_ssl", true);
                if (trustAll || SiteUrlHelper.isLocalAddress(targetUrl.getHost())) {
                    javax.net.ssl.HttpsURLConnection https = (javax.net.ssl.HttpsURLConnection) conn;
                    javax.net.ssl.SSLSocketFactory ssf = getTrustAllSSLSocketFactory();
                    if (ssf != null) https.setSSLSocketFactory(ssf);
                    https.setHostnameVerifier((hostname, session) -> true);
                }
            }

            if (reqHeaders != null) {
                for (Map.Entry<String, String> entry : reqHeaders.entrySet()) {
                    String hKey = entry.getKey();
                    if (hKey == null) continue;
                    if ("if-none-match".equalsIgnoreCase(hKey)
                            || "if-modified-since".equalsIgnoreCase(hKey)
                            || "accept-encoding".equalsIgnoreCase(hKey)
                            || "host".equalsIgnoreCase(hKey)
                            || "connection".equalsIgnoreCase(hKey)
                            || "cookie".equalsIgnoreCase(hKey)) {
                        continue;
                    }
                    conn.setRequestProperty(hKey, entry.getValue());
                }
            }

            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null && !cookie.isEmpty()) {
                conn.setRequestProperty("Cookie", cookie);
            }

            String effectiveUa = (currentUa != null && !currentUa.isEmpty())
                    ? currentUa
                    : WebSettings.getDefaultUserAgent(context);
            conn.setRequestProperty("User-Agent", effectiveUa);

            if (forceReload) {
                conn.setRequestProperty("Cache-Control", "no-cache");
                conn.setRequestProperty("Pragma", "no-cache");
            } else if (action == HttpCachePolicy.CacheAction.CONDITIONAL_VALIDATE && hasLocalCopy) {
                if (cachedMeta.etag != null && !cachedMeta.etag.isEmpty()) {
                    conn.setRequestProperty("If-None-Match", cachedMeta.etag);
                }
                if (cachedMeta.lastModified != null && !cachedMeta.lastModified.isEmpty()) {
                    conn.setRequestProperty("If-Modified-Since", cachedMeta.lastModified);
                }
            }

            conn.connect();
            int statusCode = conn.getResponseCode();
            Map<String, List<String>> rawRespHeaders = conn.getHeaderFields();

            syncSetCookies(url, rawRespHeaders);

            if (HttpCachePolicy.isPassthroughStatus(statusCode)) {
                return null;
            }

            if (statusCode == HttpURLConnection.HTTP_NOT_MODIFIED && hasLocalCopy) {
                updateMetaAfter304(metaFile, cachedMeta, rawRespHeaders, nowMs);
                revalidatedCount.incrementAndGet();
                notifyLive(url, isMainFrame);
                WebResourceResponse revalidated = buildResponseFromDisk(dataFile, cachedMeta, rawRespHeaders, "REVALIDATED-304");
                if (revalidated != null) {
                    return revalidated;
                }
            }

            if (statusCode == HttpURLConnection.HTTP_OK) {
                String networkContentType = conn.getContentType();
                String mimeType = getMimeType(url, networkContentType);
                String encoding = parseCharset(networkContentType, conn.getContentEncoding());

                byte[] bytes;
                try (InputStream is = conn.getInputStream()) {
                    bytes = readAllBytes(is);
                }

                if (HttpCachePolicy.shouldStoreResponse(statusCode, mimeType, rawRespHeaders, bytes.length)) {
                    saveToDiskAtomic(key, url, mimeType, encoding, statusCode, rawRespHeaders, bytes, nowMs);
                }

                networkFetchCount.incrementAndGet();
                notifyLive(url, isMainFrame);

                Map<String, String> flatHeaders = flattenResponseHeaders(rawRespHeaders);
                flatHeaders.put("X-LiteDash-Cache", "NETWORK-FRESH");
                return new WebResourceResponse(
                        mimeType,
                        encoding,
                        statusCode,
                        "OK",
                        flatHeaders,
                        new ByteArrayInputStream(bytes)
                );
            }

            if (HttpCachePolicy.isFallbackGatewayError(statusCode) && hasLocalCopy) {
                WebResourceResponse fallback = buildResponseFromDisk(dataFile, cachedMeta, null, "OFFLINE-FALLBACK");
                if (fallback != null) {
                    offlineFallbackCount.incrementAndGet();
                    notifyOfflineFallback(url, cachedMeta.savedAtMs, isMainFrame);
                    return fallback;
                }
            }
        } catch (Exception e) {
            if (hasLocalCopy) {
                WebResourceResponse fallback = buildResponseFromDisk(dataFile, cachedMeta, null, "OFFLINE-FALLBACK");
                if (fallback != null) {
                    offlineFallbackCount.incrementAndGet();
                    notifyOfflineFallback(url, cachedMeta.savedAtMs, isMainFrame);
                    return fallback;
                }
            }
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Exception ignored) {}
            }
        }

        return null;
    }

    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request, String currentUa) {
        return shouldInterceptRequest(view, request, currentUa, SiteItem.CACHE_MODE_SMART);
    }

    private void syncSetCookies(String url, Map<String, List<String>> headers) {
        if (headers == null) return;
        boolean updated = false;
        CookieManager cm = CookieManager.getInstance();
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey() != null && "set-cookie".equalsIgnoreCase(entry.getKey()) && entry.getValue() != null) {
                for (String sc : entry.getValue()) {
                    cm.setCookie(url, sc);
                    updated = true;
                }
            }
        }
        if (updated) {
            ioExecutor.execute(() -> {
                try {
                    CookieManager.getInstance().flush();
                } catch (Exception ignored) {}
            });
        }
    }

    private void notifyOfflineFallback(String url, long savedAtMs, boolean isMainFrame) {
        CacheEventListener listener = this.eventListener;
        if (listener != null) {
            listener.onOfflineFallbackServed(url, savedAtMs, isMainFrame);
        }
    }

    private void notifyLive(String url, boolean isMainFrame) {
        CacheEventListener listener = this.eventListener;
        if (listener != null) {
            listener.onLiveResponseServed(url, isMainFrame);
        }
    }

    private WebResourceResponse buildResponseFromDisk(
            File dataFile,
            HttpCachePolicy.CacheMeta meta,
            Map<String, List<String>> updatedHeaders,
            String cacheTag
    ) {
        try {
            if (!dataFile.exists() || meta == null) return null;
            FileInputStream dataIs = new FileInputStream(dataFile);
            Map<String, String> headers = new HashMap<>();
            if (updatedHeaders != null) {
                headers.putAll(flattenResponseHeaders(updatedHeaders));
            }
            headers.put("X-LiteDash-Cache", cacheTag);
            String mime = (meta.mimeType != null && !meta.mimeType.isEmpty()) ? meta.mimeType : "text/html";
            String enc = (meta.encoding != null && !meta.encoding.isEmpty()) ? meta.encoding : "utf-8";
            return new WebResourceResponse(mime, enc, 200, "OK", headers, dataIs);
        } catch (Exception e) {
            return null;
        }
    }

    private HttpCachePolicy.CacheMeta loadMeta(File metaFile) {
        if (metaFile == null || !metaFile.exists()) return null;
        try (FileInputStream is = new FileInputStream(metaFile)) {
            byte[] bytes = readAllBytes(is);
            JSONObject json = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            HttpCachePolicy.CacheMeta meta = new HttpCachePolicy.CacheMeta();
            meta.url = json.optString("url", "");
            meta.mimeType = json.optString("mimeType", "text/html");
            meta.encoding = json.optString("encoding", "utf-8");
            meta.etag = json.optString("etag", "");
            meta.lastModified = json.optString("lastModified", "");
            meta.cacheControl = json.optString("cacheControl", "");
            meta.maxAgeSeconds = json.optLong("maxAge", -1L);
            meta.expiresAtMs = json.optLong("expiresAt", 0L);
            meta.savedAtMs = json.optLong("savedAt", json.optLong("timestamp", 0L));
            meta.statusCode = json.optInt("statusCode", 200);
            HttpCachePolicy.CacheControlDirectives d = HttpCachePolicy.parseCacheControl(meta.cacheControl);
            meta.noCache = d.noCache;
            meta.mustRevalidate = d.mustRevalidate;
            meta.immutable = d.immutable;
            return meta;
        } catch (Exception e) {
            return null;
        }
    }

    private void updateMetaAfter304(
            File metaFile,
            HttpCachePolicy.CacheMeta meta,
            Map<String, List<String>> respHeaders,
            long nowMs
    ) {
        try {
            String newEtag = HttpCachePolicy.getFirstHeaderIgnoreCase(respHeaders, "ETag");
            String newLastMod = HttpCachePolicy.getFirstHeaderIgnoreCase(respHeaders, "Last-Modified");
            String newCc = HttpCachePolicy.getFirstHeaderIgnoreCase(respHeaders, "Cache-Control");
            String newExpires = HttpCachePolicy.getFirstHeaderIgnoreCase(respHeaders, "Expires");

            if (newEtag != null && !newEtag.isEmpty()) meta.etag = newEtag;
            if (newLastMod != null && !newLastMod.isEmpty()) meta.lastModified = newLastMod;
            if (newCc != null && !newCc.isEmpty()) meta.cacheControl = newCc;

            HttpCachePolicy.CacheControlDirectives d = HttpCachePolicy.parseCacheControl(meta.cacheControl);
            meta.maxAgeSeconds = d.maxAgeSeconds;
            meta.noCache = d.noCache;
            meta.mustRevalidate = d.mustRevalidate;
            meta.immutable = d.immutable;
            meta.expiresAtMs = HttpCachePolicy.computeExpiresAtMs(d, newExpires, nowMs);
            meta.savedAtMs = nowMs;

            writeMetaAtomic(metaFile, meta, flattenResponseHeaders(respHeaders));
        } catch (Exception ignored) {}
    }

    private void saveToDiskAtomic(
            String key,
            String url,
            String mimeType,
            String encoding,
            int statusCode,
            Map<String, List<String>> respHeaders,
            byte[] data,
            long nowMs
    ) {
        try {
            File dataTmp = new File(cacheDir, key + ".data.tmp");
            File dataFile = new File(cacheDir, key + ".data");
            try (FileOutputStream fos = new FileOutputStream(dataTmp)) {
                fos.write(data);
                fos.flush();
            }
            if (!dataTmp.renameTo(dataFile)) {
                try (FileOutputStream fos = new FileOutputStream(dataFile)) {
                    fos.write(data);
                    fos.flush();
                }
                dataTmp.delete();
            }

            String etag = HttpCachePolicy.getFirstHeaderIgnoreCase(respHeaders, "ETag");
            String lastMod = HttpCachePolicy.getFirstHeaderIgnoreCase(respHeaders, "Last-Modified");
            String cc = HttpCachePolicy.getFirstHeaderIgnoreCase(respHeaders, "Cache-Control");
            String expires = HttpCachePolicy.getFirstHeaderIgnoreCase(respHeaders, "Expires");
            HttpCachePolicy.CacheControlDirectives d = HttpCachePolicy.parseCacheControl(cc);

            HttpCachePolicy.CacheMeta meta = new HttpCachePolicy.CacheMeta();
            meta.url = url;
            meta.mimeType = mimeType;
            meta.encoding = encoding;
            meta.etag = etag != null ? etag : "";
            meta.lastModified = lastMod != null ? lastMod : "";
            meta.cacheControl = cc != null ? cc : "";
            meta.maxAgeSeconds = d.maxAgeSeconds;
            meta.expiresAtMs = HttpCachePolicy.computeExpiresAtMs(d, expires, nowMs);
            meta.savedAtMs = nowMs;
            meta.statusCode = statusCode;
            meta.noCache = d.noCache;
            meta.mustRevalidate = d.mustRevalidate;
            meta.immutable = d.immutable;

            File metaFile = new File(cacheDir, key + ".meta");
            writeMetaAtomic(metaFile, meta, flattenResponseHeaders(respHeaders));

            if (Math.random() < 0.05) {
                pruneCacheIfNeeded();
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void writeMetaAtomic(File metaFile, HttpCachePolicy.CacheMeta meta, Map<String, String> flatHeaders) throws Exception {
        JSONObject json = new JSONObject();
        json.put("url", meta.url);
        json.put("mimeType", meta.mimeType);
        json.put("encoding", meta.encoding);
        json.put("etag", meta.etag != null ? meta.etag : "");
        json.put("lastModified", meta.lastModified != null ? meta.lastModified : "");
        json.put("cacheControl", meta.cacheControl != null ? meta.cacheControl : "");
        json.put("maxAge", meta.maxAgeSeconds);
        json.put("expiresAt", meta.expiresAtMs);
        json.put("statusCode", meta.statusCode);
        json.put("savedAt", meta.savedAtMs);

        JSONObject headersObj = new JSONObject();
        if (flatHeaders != null) {
            for (Map.Entry<String, String> e : flatHeaders.entrySet()) {
                if (e.getKey() != null && !"set-cookie".equalsIgnoreCase(e.getKey())) {
                    headersObj.put(e.getKey(), e.getValue());
                }
            }
        }
        json.put("headers", headersObj);

        File tmp = new File(metaFile.getParentFile(), metaFile.getName() + ".tmp");
        byte[] out = json.toString().getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(out);
            fos.flush();
        }
        if (!tmp.renameTo(metaFile)) {
            try (FileOutputStream fos = new FileOutputStream(metaFile)) {
                fos.write(out);
                fos.flush();
            }
            tmp.delete();
        }
    }

    private Map<String, String> flattenResponseHeaders(Map<String, List<String>> raw) {
        Map<String, String> flat = new HashMap<>();
        if (raw == null) return flat;
        for (Map.Entry<String, List<String>> entry : raw.entrySet()) {
            String key = entry.getKey();
            List<String> values = entry.getValue();
            if (key == null || values == null || values.isEmpty()) continue;
            if ("set-cookie".equalsIgnoreCase(key)) continue;
            if ("content-encoding".equalsIgnoreCase(key) || "transfer-encoding".equalsIgnoreCase(key)) continue;
            flat.put(key, values.get(0));
        }
        return flat;
    }

    public void pruneCacheIfNeeded() {
        ioExecutor.execute(() -> {
            try {
                File[] files = cacheDir.listFiles();
                if (files == null) return;
                long total = 0;
                for (File f : files) total += f.length();
                if (total > MAX_CACHE_SIZE || files.length > 1600) {
                    java.util.Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
                    for (File f : files) {
                        if (total <= TARGET_CACHE_SIZE) break;
                        long len = f.length();
                        if (f.delete()) {
                            total -= len;
                        }
                    }
                }
            } catch (Exception ignored) {}
        });
    }

    public void clearCache() {
        freshHitCount.set(0);
        revalidatedCount.set(0);
        offlineFallbackCount.set(0);
        networkFetchCount.set(0);
        try {
            File[] files = cacheDir.listFiles();
            if (files != null) {
                for (File f : files) {
                    f.delete();
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public long getCacheSizeBytes() {
        long size = 0;
        try {
            File[] files = cacheDir.listFiles();
            if (files != null) {
                for (File f : files) size += f.length();
            }
        } catch (Exception ignored) {}
        return size;
    }

    public int getCachedFilesCount() {
        try {
            File[] files = cacheDir.listFiles((dir, name) -> name.endsWith(".data"));
            return files != null ? files.length : 0;
        } catch (Exception ignored) {
            return 0;
        }
    }

    private String getCacheKey(String url) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 16 && i < d.length; i++) {
                sb.append(String.format(Locale.US, "%02x", d[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(url.hashCode());
        }
    }

    private String parseCharset(String contentType, String contentEncoding) {
        if (contentType != null) {
            String lower = contentType.toLowerCase(Locale.ROOT);
            int idx = lower.indexOf("charset=");
            if (idx != -1) {
                String cs = contentType.substring(idx + 8).trim();
                int semi = cs.indexOf(';');
                if (semi != -1) cs = cs.substring(0, semi).trim();
                cs = cs.replace("\"", "").trim();
                if (!cs.isEmpty()) return cs;
            }
        }
        if (contentEncoding != null && !contentEncoding.isEmpty() && !"gzip".equalsIgnoreCase(contentEncoding)) {
            return contentEncoding;
        }
        return "utf-8";
    }

    private String getMimeType(String url, String networkContentType) {
        if (networkContentType != null && !networkContentType.isEmpty()) {
            String mime = networkContentType.split(";")[0].trim();
            if (!mime.isEmpty() && !"application/octet-stream".equalsIgnoreCase(mime)) {
                return mime;
            }
        }
        String cleanUrl = url.contains("?") ? url.substring(0, url.indexOf('?')) : url;
        String ext = MimeTypeMap.getFileExtensionFromUrl(cleanUrl);
        if (ext != null && !ext.isEmpty()) {
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase(Locale.ROOT));
            if (mime != null) return mime;
        }
        String lowerUrl = cleanUrl.toLowerCase(Locale.ROOT);
        if (lowerUrl.endsWith(".js") || lowerUrl.endsWith(".mjs")) return "application/javascript";
        if (lowerUrl.endsWith(".css")) return "text/css";
        if (lowerUrl.endsWith(".wasm")) return "application/wasm";
        if (lowerUrl.endsWith(".json")) return "application/json";
        if (lowerUrl.endsWith(".svg")) return "image/svg+xml";
        if (lowerUrl.endsWith(".html") || lowerUrl.endsWith(".htm")) return "text/html";
        if (lowerUrl.endsWith(".woff2")) return "font/woff2";
        if (lowerUrl.endsWith(".woff")) return "font/woff";
        if (lowerUrl.endsWith(".ttf")) return "font/ttf";
        if (lowerUrl.endsWith(".ico")) return "image/x-icon";
        return "text/html";
    }

    private byte[] readAllBytes(InputStream is) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int len;
        while ((len = is.read(buffer)) != -1) {
            baos.write(buffer, 0, len);
        }
        return baos.toByteArray();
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
