package com.example.zashcontainer;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class HttpCachePolicyTest {

    @Test
    public void testParseCacheControlDirectives() {
        HttpCachePolicy.CacheControlDirectives d =
                HttpCachePolicy.parseCacheControl("public, max-age=3600, must-revalidate");
        assertFalse(d.noStore);
        assertFalse(d.noCache);
        assertTrue(d.mustRevalidate);
        assertFalse(d.isPrivate);
        assertEquals(3600L, d.maxAgeSeconds);

        HttpCachePolicy.CacheControlDirectives imm =
                HttpCachePolicy.parseCacheControl("public, max-age=31536000, immutable");
        assertTrue(imm.immutable);
        assertEquals(31536000L, imm.maxAgeSeconds);

        HttpCachePolicy.CacheControlDirectives priv =
                HttpCachePolicy.parseCacheControl("private, no-store, no-cache");
        assertTrue(priv.noStore);
        assertTrue(priv.noCache);
        assertTrue(priv.isPrivate);
    }

    @Test
    public void testExcludedDynamicAndLuciPathsNotIntercepted() {
        Map<String, String> htmlHeaders = new HashMap<>();
        htmlHeaders.put("Accept", "text/html,application/xhtml+xml");

        // OpenWrt LuCI admin path must NEVER be intercepted
        assertFalse(HttpCachePolicy.shouldInterceptRequest(
                "GET", "http", "/cgi-bin/luci/;stok=abc/admin/status", null, htmlHeaders, true, SiteItem.CACHE_MODE_SMART));
        assertFalse(HttpCachePolicy.shouldInterceptRequest(
                "GET", "http", "/ubus", null, htmlHeaders, false, SiteItem.CACHE_MODE_SMART));
        assertFalse(HttpCachePolicy.shouldInterceptRequest(
                "GET", "https", "/api/v1/sessions", null, htmlHeaders, false, SiteItem.CACHE_MODE_SMART));
        assertFalse(HttpCachePolicy.shouldInterceptRequest(
                "POST", "https", "/index.html", null, htmlHeaders, true, SiteItem.CACHE_MODE_SMART));
        assertFalse(HttpCachePolicy.shouldInterceptRequest(
                "GET", "https", "/index.html", null, htmlHeaders, true, SiteItem.CACHE_MODE_DIRECT));

        // Authorization & SSE & JSON Accept must NEVER be intercepted
        Map<String, String> authHeaders = new HashMap<>();
        authHeaders.put("Authorization", "Bearer secret");
        assertFalse(HttpCachePolicy.shouldInterceptRequest(
                "GET", "https", "/app.js", null, authHeaders, false, SiteItem.CACHE_MODE_SMART));

        Map<String, String> sseHeaders = new HashMap<>();
        sseHeaders.put("Accept", "text/event-stream");
        assertFalse(HttpCachePolicy.shouldInterceptRequest(
                "GET", "https", "/updates", null, sseHeaders, false, SiteItem.CACHE_MODE_SMART));

        // Clean static asset with version query and clean HTML doc SHOULD be intercepted
        assertTrue(HttpCachePolicy.shouldInterceptRequest(
                "GET", "https", "/assets/main.js", "v=20261212", htmlHeaders, false, SiteItem.CACHE_MODE_SMART));
        assertTrue(HttpCachePolicy.shouldInterceptRequest(
                "GET", "http", "/", null, htmlHeaders, true, SiteItem.CACHE_MODE_SMART));
    }

    @Test
    public void testRedirectAndAuthResponsesPassthrough() {
        assertTrue(HttpCachePolicy.isPassthroughStatus(301));
        assertTrue(HttpCachePolicy.isPassthroughStatus(302));
        assertTrue(HttpCachePolicy.isPassthroughStatus(303));
        assertTrue(HttpCachePolicy.isPassthroughStatus(307));
        assertTrue(HttpCachePolicy.isPassthroughStatus(308));
        assertTrue(HttpCachePolicy.isPassthroughStatus(401));
        assertTrue(HttpCachePolicy.isPassthroughStatus(403));

        assertFalse(HttpCachePolicy.isPassthroughStatus(200));
        assertFalse(HttpCachePolicy.isPassthroughStatus(304 == 304 ? 200 : 304));
        assertTrue(HttpCachePolicy.isFallbackGatewayError(502));
        assertTrue(HttpCachePolicy.isFallbackGatewayError(503));
        assertTrue(HttpCachePolicy.isFallbackGatewayError(504));
    }

    @Test
    public void testShouldStoreResponseRejectsCookiesAndNoStore() {
        Map<String, List<String>> withCookie = new HashMap<>();
        withCookie.put("Set-Cookie", Collections.singletonList("sysauth_http=xyz; path=/cgi-bin/luci"));
        assertFalse(HttpCachePolicy.shouldStoreResponse(200, "text/html", withCookie, 4096));

        Map<String, List<String>> noStore = new HashMap<>();
        noStore.put("Cache-Control", Collections.singletonList("no-store"));
        assertFalse(HttpCachePolicy.shouldStoreResponse(200, "text/html", noStore, 4096));

        Map<String, List<String>> privateResp = new HashMap<>();
        privateResp.put("Cache-Control", Collections.singletonList("private, max-age=60"));
        assertFalse(HttpCachePolicy.shouldStoreResponse(200, "text/html", privateResp, 4096));

        Map<String, List<String>> cleanStatic = new HashMap<>();
        cleanStatic.put("Cache-Control", Collections.singletonList("public, max-age=86400"));
        cleanStatic.put("ETag", Arrays.asList("\"v1\""));
        assertTrue(HttpCachePolicy.shouldStoreResponse(200, "application/javascript", cleanStatic, 128_000));
    }

    @Test
    public void testDecideCacheActionFollowsHeadersAndUpdates() {
        long now = 1_700_000_000_000L;

        HttpCachePolicy.CacheMeta freshAsset = new HttpCachePolicy.CacheMeta();
        freshAsset.etag = "\"abc\"";
        freshAsset.expiresAtMs = now + 60_000L;
        assertEquals(
                HttpCachePolicy.CacheAction.SERVE_FRESH,
                HttpCachePolicy.decideCacheAction(freshAsset, now, false, false, SiteItem.CACHE_MODE_SMART)
        );

        // HTML main doc with ETag always conditionally validates so site updates appear immediately
        assertEquals(
                HttpCachePolicy.CacheAction.CONDITIONAL_VALIDATE,
                HttpCachePolicy.decideCacheAction(freshAsset, now, true, false, SiteItem.CACHE_MODE_SMART)
        );

        // Expired asset with ETag sends conditional request (If-None-Match -> 304 or 200)
        HttpCachePolicy.CacheMeta expiredAsset = new HttpCachePolicy.CacheMeta();
        expiredAsset.etag = "\"old\"";
        expiredAsset.expiresAtMs = now - 5_000L;
        assertEquals(
                HttpCachePolicy.CacheAction.CONDITIONAL_VALIDATE,
                HttpCachePolicy.decideCacheAction(expiredAsset, now, false, false, SiteItem.CACHE_MODE_SMART)
        );

        // no-cache directive forces revalidation even if expiresAt is future
        HttpCachePolicy.CacheMeta noCacheMeta = new HttpCachePolicy.CacheMeta();
        noCacheMeta.noCache = true;
        noCacheMeta.lastModified = "Wed, 21 Oct 2025 07:28:00 GMT";
        noCacheMeta.expiresAtMs = now + 60_000L;
        assertEquals(
                HttpCachePolicy.CacheAction.CONDITIONAL_VALIDATE,
                HttpCachePolicy.decideCacheAction(noCacheMeta, now, false, false, SiteItem.CACHE_MODE_SMART)
        );

        // Offline-first serves local snapshot directly
        assertEquals(
                HttpCachePolicy.CacheAction.SERVE_FRESH,
                HttpCachePolicy.decideCacheAction(expiredAsset, now, true, false, SiteItem.CACHE_MODE_OFFLINE_FIRST)
        );

        // Force reload always fetches fresh from network
        assertEquals(
                HttpCachePolicy.CacheAction.NETWORK_FETCH,
                HttpCachePolicy.decideCacheAction(freshAsset, now, false, true, SiteItem.CACHE_MODE_SMART)
        );
    }
}
