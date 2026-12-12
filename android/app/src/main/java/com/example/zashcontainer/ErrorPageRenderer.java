package com.example.zashcontainer;

import androidx.annotation.Nullable;

/**
 * Generates Obsidian Glass styled native offline/connection error pages.
 */
public final class ErrorPageRenderer {

    private ErrorPageRenderer() {}

    public static String render(String failingUrl, @Nullable SiteItem site) {
        String safeUrl = escapeHtml(failingUrl != null ? failingUrl : "");
        String wanButtonHtml = "";
        if (site != null && SiteUrlHelper.isHttpUrl(site.getWanUrl())
                && !SiteUrlHelper.isSameOrigin(failingUrl, site.getWanUrl())) {
            String safeWan = escapeJs(site.getWanUrl());
            wanButtonHtml = "<button class='btn-wan' onclick='if(window.LiteDashHost&&window.LiteDashHost.openUrl){window.LiteDashHost.openUrl(\""
                    + safeWan + "\");}else{location.href=\"" + safeWan + "\";}'>切换备用公网地址</button>";
        }

        return "<!DOCTYPE html><html lang='zh-CN'><head><meta charset='UTF-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1.0,viewport-fit=cover,user-scalable=no'>"
                + "<style>"
                + ":root{color-scheme:dark;}"
                + "*{box-sizing:border-box;margin:0;padding:0;}"
                + "body{background:radial-gradient(circle at 20% 15%,rgba(16,185,129,0.09),transparent 42%),"
                + "radial-gradient(circle at 80% 85%,rgba(56,189,248,0.08),transparent 45%),#0a0d14;"
                + "color:#f1f5f9;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;"
                + "display:flex;align-items:center;justify-content:center;min-height:100vh;padding:24px;}"
                + ".card{background:rgba(19,25,38,0.92);border:1px solid rgba(56,74,104,0.65);border-radius:22px;"
                + "padding:30px 22px;max-width:390px;width:100%;box-shadow:0 24px 60px rgba(0,0,0,0.55);text-align:center;}"
                + ".badge{width:54px;height:54px;margin:0 auto 16px;border-radius:16px;background:rgba(248,113,113,0.12);"
                + "border:1px solid rgba(248,113,113,0.35);display:flex;align-items:center;justify-content:center;}"
                + "h2{font-size:19px;font-weight:700;color:#f8fafc;margin-bottom:8px;letter-spacing:0.2px;}"
                + ".desc{font-size:13px;color:#94a3b8;line-height:1.6;margin-bottom:16px;}"
                + ".url{font-family:ui-monospace,SFMono-Regular,Menlo,monospace;font-size:11.5px;color:#38bdf8;"
                + "background:#0f1522;border:1px solid #223047;padding:9px 12px;border-radius:11px;margin-bottom:20px;word-break:break-all;}"
                + ".row{display:flex;gap:10px;margin-bottom:10px;}"
                + "button{flex:1;padding:12px 14px;border-radius:12px;font-size:13.5px;font-weight:600;cursor:pointer;border:none;}"
                + ".btn-primary{background:#10b981;color:#fff;}"
                + ".btn-sec{background:#1a2334;color:#cbd5e1;border:1px solid #2a3852;}"
                + ".btn-wan{width:100%;margin-bottom:10px;background:#13283d;color:#38bdf8;border:1px solid rgba(56,189,248,0.4);}"
                + ".btn-switch{width:100%;background:rgba(255,255,255,0.03);color:#94a3b8;border:1px solid #263248;}"
                + "</style></head><body>"
                + "<div class='card'>"
                + "<div class='badge'>"
                + "<svg width='26' height='26' viewBox='0 0 24 24' fill='none' stroke='#f87171' stroke-width='2' stroke-linecap='round' stroke-linejoin='round'>"
                + "<line x1='1' y1='1' x2='23' y2='23'></line>"
                + "<path d='M16.72 11.06A10.94 10.94 0 0 1 19 12.55'></path>"
                + "<path d='M5 12.55a10.94 10.94 0 0 1 5.17-2.39'></path>"
                + "<path d='M10.71 5.05A16 16 0 0 1 22.58 9'></path>"
                + "<path d='M1.42 9a15.91 15.91 0 0 1 4.7-2.88'></path>"
                + "<path d='M8.53 16.11a6 6 0 0 1 6.95 0'></path>"
                + "<line x1='12' y1='20' x2='12.01' y2='20'></line>"
                + "</svg></div>"
                + "<h2>无法连接目标站点</h2>"
                + "<div class='desc'>当前网络不可达且暂无该页面的离线缓存快照，请确认局域网或代理通道正常后重试。</div>"
                + "<div class='url'>" + safeUrl + "</div>"
                + "<div class='row'>"
                + "<button class='btn-sec' onclick='if(window.LiteDashHost&&window.LiteDashHost.goBack){window.LiteDashHost.goBack();}else{history.back();}'>返回</button>"
                + "<button class='btn-primary' onclick='if(window.LiteDashHost&&window.LiteDashHost.reload){window.LiteDashHost.reload();}else{location.reload();}'>重新连接</button>"
                + "</div>"
                + wanButtonHtml
                + "<button class='btn-switch' onclick='if(window.LiteDashHost&&window.LiteDashHost.openMenu){window.LiteDashHost.openMenu();}else{location.href=\"litedash://open-menu\";}'>切换其他站点</button>"
                + "</div></body></html>";
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String escapeJs(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("'", "\\'");
    }
}
