package com.example.zashcontainer;

import org.junit.Test;

import static org.junit.Assert.*;

public class SiteUrlHelperTest {

    @Test
    public void testSameOriginAndPortNormalization() {
        assertTrue(SiteUrlHelper.isSameOrigin("http://192.168.5.1/", "http://192.168.5.1:80/cgi-bin/luci/admin"));
        assertTrue(SiteUrlHelper.isSameOrigin("https://cpa.xrsec.org/login", "https://CPA.XRSEC.ORG:443/dashboard"));
        assertFalse(SiteUrlHelper.isSameOrigin("http://192.168.5.1/", "https://192.168.5.1/"));
        assertFalse(SiteUrlHelper.isSameOrigin("http://192.168.5.1:8080/", "http://192.168.5.1:9090/"));
    }

    @Test
    public void testResolveRestoreUrlForOpenWrtLuci() {
        SiteItem router = new SiteItem("OpenWrt", "http://192.168.5.1");
        router.setWanUrl("https://router.example.com");
        String luciAuthUrl = "http://192.168.5.1/cgi-bin/luci/;stok=8f9a2b3c/admin/status/overview";
        router.setLastUrl(luciAuthUrl);

        // Preferring lastUrl restores the authenticated LuCI subpath instead of bouncing back to root /
        assertEquals(luciAuthUrl, SiteUrlHelper.resolveRestoreUrl(router, true, false));

        // Explicitly forcing root returns root URL
        assertEquals("http://192.168.5.1", SiteUrlHelper.resolveRestoreUrl(router, false, false));

        // Switching to WAN when lastUrl was LAN falls back cleanly to WAN root
        assertEquals("https://router.example.com", SiteUrlHelper.resolveRestoreUrl(router, true, true));

        // Cross-origin tampered lastUrl is ignored
        router.setLastUrl("https://evil.example.net/phish");
        assertEquals("http://192.168.5.1", SiteUrlHelper.resolveRestoreUrl(router, true, false));
    }

    @Test
    public void testMatchesSiteAndLocalAddresses() {
        assertTrue(SiteUrlHelper.matchesSite("http://192.168.5.1/cgi-bin/luci/admin", "http://192.168.5.1"));
        assertTrue(SiteUrlHelper.matchesSite("http://192.168.1.10:3000/app/chat", "http://192.168.1.10:3000/app"));
        assertFalse(SiteUrlHelper.matchesSite("http://192.168.1.10:3000/other", "http://192.168.1.10:3000/app"));

        assertTrue(SiteUrlHelper.isLocalAddress("192.168.5.1"));
        assertTrue(SiteUrlHelper.isLocalAddress("10.0.0.1"));
        assertTrue(SiteUrlHelper.isLocalAddress("172.16.0.5"));
        assertTrue(SiteUrlHelper.isLocalAddress("172.31.255.1"));
        assertFalse(SiteUrlHelper.isLocalAddress("172.32.0.1"));
        assertTrue(SiteUrlHelper.isLocalAddress("nas.local"));
        assertFalse(SiteUrlHelper.isLocalAddress("cpa.xrsec.org"));
    }

    @Test
    public void testExtractDisplayHost() {
        assertEquals("192.168.5.1", SiteUrlHelper.extractDisplayHost("http://192.168.5.1/"));
        assertEquals("192.168.5.1:8080/ui", SiteUrlHelper.extractDisplayHost("http://192.168.5.1:8080/ui"));
        assertEquals("cpa.xrsec.org", SiteUrlHelper.extractDisplayHost("https://cpa.xrsec.org:443/"));
    }
}
