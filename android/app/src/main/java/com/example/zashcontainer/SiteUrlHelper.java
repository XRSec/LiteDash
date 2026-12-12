package com.example.zashcontainer;

import java.net.URI;
import java.util.Locale;

/**
 * Pure Java URL matching, origin comparison, and last-URL restoration helper.
 * Kept free of Android framework dependencies so it can be thoroughly unit-tested on JVM.
 */
public final class SiteUrlHelper {

    private SiteUrlHelper() {}

    public static String normalizeUrl(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return "http://" + trimmed;
        }
        return trimmed;
    }

    public static boolean isHttpUrl(String url) {
        if (url == null) return false;
        String lower = url.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    public static String getOrigin(String url) {
        if (!isHttpUrl(url)) return null;
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || host.isEmpty()) {
                return null;
            }
            scheme = scheme.toLowerCase(Locale.ROOT);
            host = host.toLowerCase(Locale.ROOT);
            int port = normalizePort(scheme, uri.getPort());
            boolean defaultPort = ("http".equals(scheme) && port == 80)
                    || ("https".equals(scheme) && port == 443);
            return defaultPort ? (scheme + "://" + host) : (scheme + "://" + host + ":" + port);
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean isSameOrigin(String urlA, String urlB) {
        String originA = getOrigin(urlA);
        String originB = getOrigin(urlB);
        return originA != null && originA.equals(originB);
    }

    public static boolean matchesSite(String targetUrl, String siteUrl) {
        if (targetUrl == null || siteUrl == null || targetUrl.isEmpty() || siteUrl.isEmpty()) {
            return false;
        }
        String t = stripTrailingSlash(targetUrl.trim());
        String s = stripTrailingSlash(siteUrl.trim());
        if (t.equalsIgnoreCase(s)) {
            return true;
        }
        try {
            URI tu = URI.create(targetUrl.trim());
            URI su = URI.create(siteUrl.trim());
            String th = tu.getHost();
            String sh = su.getHost();
            if (th == null || sh == null || !th.equalsIgnoreCase(sh)) {
                return false;
            }
            int tp = normalizePort(tu.getScheme(), tu.getPort());
            int sp = normalizePort(su.getScheme(), su.getPort());
            if (tp != sp) {
                return false;
            }
            String tpth = tu.getPath() != null ? tu.getPath() : "";
            String spth = su.getPath() != null ? su.getPath() : "";
            if (!spth.isEmpty() && !"/".equals(spth)) {
                String normalizedBase = spth.endsWith("/") ? spth : (spth + "/");
                return tpth.equalsIgnoreCase(spth)
                        || tpth.toLowerCase(Locale.ROOT).startsWith(normalizedBase.toLowerCase(Locale.ROOT));
            }
            return true;
        } catch (Exception e) {
            return t.toLowerCase(Locale.ROOT).startsWith(s.toLowerCase(Locale.ROOT));
        }
    }

    public static boolean isValidRestorableLastUrl(String candidateUrl, SiteItem site) {
        if (site == null || !isHttpUrl(candidateUrl)) return false;
        String trimmed = candidateUrl.trim();
        if (trimmed.equalsIgnoreCase("about:blank") || trimmed.startsWith("data:")) {
            return false;
        }
        if (trimmed.startsWith("http://localhost") && !isSameOrigin(trimmed, site.getUrl())
                && !isSameOrigin(trimmed, site.getWanUrl())) {
            return false;
        }
        boolean matchesLan = isHttpUrl(site.getUrl()) && isSameOrigin(trimmed, site.getUrl());
        boolean matchesWan = isHttpUrl(site.getWanUrl()) && isSameOrigin(trimmed, site.getWanUrl());
        return matchesLan || matchesWan;
    }

    /**
     * Resolves the URL to load when activating a site tab.
     * Prefers the persisted same-origin lastUrl (for example OpenWrt LuCI authenticated subpath
     * /cgi-bin/luci/;stok=.../admin/...) unless forceRootUrl is requested or lastUrl belongs
     * to a different origin than the selected LAN/WAN channel.
     */
    public static String resolveRestoreUrl(SiteItem site, boolean preferLastUrl, boolean useWan) {
        if (site == null) return "";
        String fallback = (useWan && isHttpUrl(site.getWanUrl()))
                ? site.getWanUrl().trim()
                : (site.getUrl() != null ? site.getUrl().trim() : "");
        if (!preferLastUrl) {
            return fallback;
        }
        String lastUrl = site.getLastUrl();
        if (isValidRestorableLastUrl(lastUrl, site) && isSameOrigin(lastUrl, fallback)) {
            return lastUrl.trim();
        }
        return fallback;
    }

    public static boolean isLocalAddress(String host) {
        if (host == null || host.isEmpty()) return false;
        String lower = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(lower) || lower.endsWith(".local") || lower.endsWith(".lan")) {
            return true;
        }
        if ("127.0.0.1".equals(lower) || "::1".equals(lower)) {
            return true;
        }
        if (lower.startsWith("192.168.") || lower.startsWith("10.")) {
            return true;
        }
        if (lower.startsWith("172.")) {
            String[] parts = lower.split("\\.");
            if (parts.length >= 2) {
                try {
                    int second = Integer.parseInt(parts[1]);
                    if (second >= 16 && second <= 31) return true;
                } catch (NumberFormatException ignored) {}
            }
        }
        return false;
    }

    public static String extractDisplayHost(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            URI uri = URI.create(url.trim());
            String host = uri.getHost();
            if (host == null || host.isEmpty()) return url;
            int port = uri.getPort();
            String path = uri.getPath();
            StringBuilder sb = new StringBuilder(host);
            if (port != -1 && !("http".equalsIgnoreCase(uri.getScheme()) && port == 80)
                    && !("https".equalsIgnoreCase(uri.getScheme()) && port == 443)) {
                sb.append(':').append(port);
            }
            if (path != null && !path.isEmpty() && !"/".equals(path)) {
                sb.append(path);
            }
            return sb.toString();
        } catch (Exception e) {
            return url;
        }
    }

    private static int normalizePort(String scheme, int port) {
        if (port != -1) return port;
        return "https".equalsIgnoreCase(scheme) ? 443 : 80;
    }

    private static String stripTrailingSlash(String s) {
        return s.endsWith("/") && s.length() > 1 ? s.substring(0, s.length() - 1) : s;
    }
}
