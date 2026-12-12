package com.example.zashcontainer;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Pure Java HTTP caching policy, header parser, and safety rules.
 *
 * Guarantees:
 * 1. Follows site HTTP cache headers (Cache-Control / ETag / Last-Modified / Expires / 304).
 * 2. Never intercepts 3xx redirects, 401/403 auth responses, Set-Cookie responses, or dynamic admin/API routes
 *    (such as OpenWrt LuCI /cgi-bin/luci, /ubus, /api/, SSE, WebSocket).
 * 3. Supports automatic offline/gateway-error (502/503/504) fallback to cached snapshots.
 */
public final class HttpCachePolicy {

    public enum CacheAction {
        SERVE_FRESH,
        CONDITIONAL_VALIDATE,
        NETWORK_FETCH
    }

    public static final long MAX_CACHEABLE_ENTRY_BYTES = 20L * 1024L * 1024L;

    public static final class CacheControlDirectives {
        public boolean noStore;
        public boolean noCache;
        public boolean mustRevalidate;
        public boolean isPrivate;
        public boolean immutable;
        public long maxAgeSeconds = -1;
    }

    public static final class CacheMeta {
        public String url;
        public String mimeType;
        public String encoding;
        public String etag;
        public String lastModified;
        public String cacheControl;
        public long maxAgeSeconds = -1;
        public long expiresAtMs = 0;
        public long savedAtMs = 0;
        public int statusCode = 200;
        public boolean noCache;
        public boolean mustRevalidate;
        public boolean immutable;

        public boolean isFresh(long nowMs) {
            if (immutable) return true;
            if (noCache) return false;
            return expiresAtMs > nowMs;
        }

        public boolean requiresRevalidation() {
            return noCache || mustRevalidate;
        }

        public boolean hasValidators() {
            return (etag != null && !etag.isEmpty()) || (lastModified != null && !lastModified.isEmpty());
        }
    }

    private static final String[] EXCLUDED_PATH_FRAGMENTS = new String[]{
            "/api/", "/cgi-bin/", "/ubus", "/rpc", "/ws/", "/websocket",
            "/socket.io", "/sse", "/events", "/stream", "/auth/", "/login",
            "/logout", "/oauth", "/token", "/graphql", "/__vite_ping"
    };

    private static final String[] STATIC_EXTENSIONS = new String[]{
            ".js", ".mjs", ".css", ".woff", ".woff2", ".ttf", ".otf",
            ".png", ".jpg", ".jpeg", ".gif", ".svg", ".ico", ".webp",
            ".avif", ".wasm", ".map"
    };

    private HttpCachePolicy() {}

    public static CacheControlDirectives parseCacheControl(String headerValue) {
        CacheControlDirectives d = new CacheControlDirectives();
        if (headerValue == null || headerValue.trim().isEmpty()) {
            return d;
        }
        String[] parts = headerValue.split(",");
        for (String raw : parts) {
            String token = raw.trim().toLowerCase(Locale.ROOT);
            if (token.isEmpty()) continue;
            if ("no-store".equals(token)) {
                d.noStore = true;
            } else if ("no-cache".equals(token) || token.startsWith("no-cache=")) {
                d.noCache = true;
            } else if ("must-revalidate".equals(token)) {
                d.mustRevalidate = true;
            } else if ("private".equals(token) || token.startsWith("private=")) {
                d.isPrivate = true;
            } else if ("immutable".equals(token)) {
                d.immutable = true;
            } else if (token.startsWith("max-age=")) {
                long parsed = parseNonNegativeLong(token.substring("max-age=".length()));
                if (parsed >= 0) {
                    d.maxAgeSeconds = parsed;
                }
            } else if (token.startsWith("s-maxage=") && d.maxAgeSeconds < 0) {
                long parsed = parseNonNegativeLong(token.substring("s-maxage=".length()));
                if (parsed >= 0) {
                    d.maxAgeSeconds = parsed;
                }
            }
        }
        return d;
    }

    public static long computeExpiresAtMs(CacheControlDirectives directives, String expiresHeader, long nowMs) {
        if (directives != null) {
            if (directives.noStore || directives.noCache) {
                return 0L;
            }
            if (directives.maxAgeSeconds > 0) {
                return nowMs + directives.maxAgeSeconds * 1000L;
            }
            if (directives.maxAgeSeconds == 0) {
                return 0L;
            }
            if (directives.immutable) {
                return nowMs + 365L * 24L * 3600L * 1000L;
            }
        }
        if (expiresHeader != null && !expiresHeader.trim().isEmpty()) {
            long parsed = parseHttpDate(expiresHeader.trim());
            if (parsed > 0) {
                return parsed;
            }
        }
        return 0L;
    }

    public static boolean isStaticAssetPath(String path) {
        if (path == null || path.isEmpty()) return false;
        String lower = path.toLowerCase(Locale.ROOT);
        for (String ext : STATIC_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isHtmlDocument(String path, boolean isMainFrame) {
        if (isMainFrame) return true;
        if (path == null) return false;
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith(".html") || lower.endsWith(".htm");
    }

    public static boolean isExcludedDynamicPath(String path) {
        if (path == null || path.isEmpty()) return false;
        String lower = path.toLowerCase(Locale.ROOT);
        for (String frag : EXCLUDED_PATH_FRAGMENTS) {
            if (lower.contains(frag)) {
                return true;
            }
        }
        return false;
    }

    public static boolean shouldInterceptRequest(
            String method,
            String scheme,
            String path,
            String query,
            Map<String, String> reqHeaders,
            boolean isMainFrame,
            int siteCacheMode
    ) {
        if (siteCacheMode == SiteItem.CACHE_MODE_DIRECT) {
            return false;
        }
        if (!"GET".equalsIgnoreCase(method)) {
            return false;
        }
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            return false;
        }
        if (isExcludedDynamicPath(path)) {
            return false;
        }

        if (reqHeaders != null) {
            for (Map.Entry<String, String> entry : reqHeaders.entrySet()) {
                String k = entry.getKey();
                String v = entry.getValue();
                if (k == null) continue;
                String kl = k.toLowerCase(Locale.ROOT);
                String vl = v != null ? v.toLowerCase(Locale.ROOT) : "";
                if ("authorization".equals(kl)) {
                    return false;
                }
                if ("upgrade".equals(kl) && vl.contains("websocket")) {
                    return false;
                }
                if ("range".equals(kl)) {
                    return false;
                }
                if ("accept".equals(kl)) {
                    if (vl.contains("text/event-stream")
                            || vl.contains("application/json")
                            || vl.contains("application/ndjson")
                            || vl.contains("video/")
                            || vl.contains("audio/")) {
                        return false;
                    }
                }
            }
        }

        boolean isStatic = isStaticAssetPath(path);
        boolean isHtml = isHtmlDocument(path, isMainFrame);
        if (!isStatic && !isHtml) {
            return false;
        }
        // For HTML documents with query parameters (like dynamic filters/tokens), avoid aggressive caching unless main static path
        if (isHtml && !isStatic && query != null && !query.isEmpty()) {
            return false;
        }
        return true;
    }

    public static boolean isPassthroughStatus(int statusCode) {
        return (statusCode >= 300 && statusCode < 400) || statusCode == 401 || statusCode == 403;
    }

    public static boolean isFallbackGatewayError(int statusCode) {
        return statusCode == 502 || statusCode == 503 || statusCode == 504;
    }

    public static boolean shouldStoreResponse(
            int statusCode,
            String mimeType,
            Map<String, List<String>> responseHeaders,
            long bodyLength
    ) {
        if (statusCode != 200 || bodyLength <= 0 || bodyLength > MAX_CACHEABLE_ENTRY_BYTES) {
            return false;
        }
        if (mimeType != null) {
            String lowerMime = mimeType.toLowerCase(Locale.ROOT);
            if (lowerMime.contains("text/event-stream")
                    || lowerMime.startsWith("video/")
                    || lowerMime.startsWith("audio/")) {
                return false;
            }
        }
        if (responseHeaders != null) {
            for (Map.Entry<String, List<String>> entry : responseHeaders.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || entry.getValue().isEmpty()) {
                    continue;
                }
                String key = entry.getKey().toLowerCase(Locale.ROOT);
                if ("set-cookie".equals(key)) {
                    return false;
                }
                if ("cache-control".equals(key)) {
                    for (String val : entry.getValue()) {
                        CacheControlDirectives d = parseCacheControl(val);
                        if (d.noStore || d.isPrivate) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    public static CacheAction decideCacheAction(
            CacheMeta meta,
            long nowMs,
            boolean isHtmlDoc,
            boolean forceReload,
            int siteCacheMode
    ) {
        if (forceReload) {
            return CacheAction.NETWORK_FETCH;
        }
        if (meta == null) {
            return CacheAction.NETWORK_FETCH;
        }
        if (siteCacheMode == SiteItem.CACHE_MODE_OFFLINE_FIRST) {
            return CacheAction.SERVE_FRESH;
        }
        // Smart mode: follow server headers; HTML main docs always revalidate so updates appear immediately
        if (isHtmlDoc) {
            return meta.hasValidators() ? CacheAction.CONDITIONAL_VALIDATE : CacheAction.NETWORK_FETCH;
        }
        if (meta.immutable || (meta.isFresh(nowMs) && !meta.requiresRevalidation())) {
            return CacheAction.SERVE_FRESH;
        }
        return meta.hasValidators() ? CacheAction.CONDITIONAL_VALIDATE : CacheAction.NETWORK_FETCH;
    }

    public static String getFirstHeaderIgnoreCase(Map<String, List<String>> headers, String name) {
        if (headers == null || name == null) return null;
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)
                    && entry.getValue() != null && !entry.getValue().isEmpty()) {
                return entry.getValue().get(0);
            }
        }
        return null;
    }

    private static long parseNonNegativeLong(String raw) {
        try {
            String cleaned = raw.replace("\"", "").trim();
            long v = Long.parseLong(cleaned);
            return v >= 0 ? v : -1L;
        } catch (Exception e) {
            return -1L;
        }
    }

    private static long parseHttpDate(String dateStr) {
        String[] patterns = new String[]{
                "EEE, dd MMM yyyy HH:mm:ss zzz",
                "EEEE, dd-MMM-yy HH:mm:ss zzz",
                "EEE MMM d HH:mm:ss yyyy"
        };
        for (String p : patterns) {
            try {
                SimpleDateFormat sdf = new SimpleDateFormat(p, Locale.US);
                sdf.setTimeZone(TimeZone.getTimeZone("GMT"));
                Date d = sdf.parse(dateStr);
                if (d != null) return d.getTime();
            } catch (Exception ignored) {}
        }
        return 0L;
    }
}
