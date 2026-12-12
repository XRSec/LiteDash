package com.example.zashcontainer;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;

@CapacitorPlugin(name = "AppBridge")
public class AppBridgePlugin extends Plugin {

    @PluginMethod
    public void clearWebCache(PluginCall call) {
        getActivity().runOnUiThread(() -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).clearAllCaches();
            } else if (getBridge() != null && getBridge().getWebView() != null) {
                getBridge().getWebView().clearCache(true);
            }
            call.resolve();
        });
    }

    @PluginMethod
    public void setProxy(PluginCall call) {
        String host = call.getString("host", "");
        String port = call.getString("port", "");
        getActivity().runOnUiThread(() -> {
            if (host.isEmpty()) {
                ProxyController.getInstance().clearProxyOverride(null, () -> {
                    call.resolve();
                });
            } else {
                ProxyConfig proxyConfig = new ProxyConfig.Builder()
                        .addProxyRule(host + ":" + port)
                        .addDirect().build();
                ProxyController.getInstance().setProxyOverride(proxyConfig, null, () -> {
                    call.resolve();
                });
            }
        });
    }

    @PluginMethod
    public void loadWithUA(PluginCall call) {
        String url = call.getString("url", "");
        String ua = call.getString("ua", "");
        getActivity().runOnUiThread(() -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).loadWebSite(url, ua != null ? ua : "", true);
            } else {
                android.webkit.WebSettings settings = getBridge().getWebView().getSettings();
                if (ua != null && !ua.isEmpty()) {
                    settings.setUserAgentString(ua);
                } else {
                    settings.setUserAgentString(null);
                }
                getBridge().getWebView().loadUrl(url);
            }
            call.resolve();
        });
    }

    @PluginMethod
    public void openMenu(PluginCall call) {
        if (getActivity() != null) {
            getActivity().runOnUiThread(() -> {
                if (getActivity() instanceof MainActivity) {
                    ((MainActivity) getActivity()).showNativeMenu();
                }
                call.resolve();
            });
        } else {
            call.reject("Activity unavailable");
        }
    }

    @PluginMethod
    public void openSettings(PluginCall call) {
        if (getActivity() != null) {
            getActivity().runOnUiThread(() -> {
                if (getActivity() instanceof MainActivity) {
                    ((MainActivity) getActivity()).showSettingsDialog();
                }
                call.resolve();
            });
        } else {
            call.reject("Activity unavailable");
        }
    }

    @PluginMethod
    public void loadUrl(PluginCall call) {
        String url = call.getString("url", "");
        if (url == null || url.isEmpty()) {
            call.reject("URL cannot be empty");
            return;
        }
        if (getActivity() != null) {
            getActivity().runOnUiThread(() -> {
                if (getActivity() instanceof MainActivity) {
                    ((MainActivity) getActivity()).loadWebSite(url, "", false);
                } else if (getBridge() != null && getBridge().getWebView() != null) {
                    getBridge().getWebView().loadUrl(url);
                }
                call.resolve();
            });
        } else {
            call.reject("Activity unavailable");
        }
    }

    @PluginMethod
    public void getSites(PluginCall call) {
        if (getActivity() instanceof MainActivity) {
            MainActivity ma = (MainActivity) getActivity();
            java.util.List<SiteItem> sites = ma.getSiteManager().getSites();
            com.getcapacitor.JSArray array = new com.getcapacitor.JSArray();
            for (SiteItem site : sites) {
                try {
                    array.put(new JSObject(site.toJson().toString()));
                } catch (Exception ignored) {}
            }
            JSObject ret = new JSObject();
            ret.put("sites", array);
            call.resolve(ret);
        } else {
            call.reject("Activity unavailable");
        }
    }

    @PluginMethod
    public void addSite(PluginCall call) {
        String name = call.getString("name", "新终端");
        String url = call.getString("url", "");
        if (url == null || url.isEmpty()) {
            call.reject("URL cannot be empty");
            return;
        }
        if (getActivity() instanceof MainActivity) {
            MainActivity ma = (MainActivity) getActivity();
            ma.runOnUiThread(() -> {
                SiteItem site = new SiteItem(name, url);
                ma.getSiteManager().addOrUpdateSite(-1, site);
                call.resolve();
            });
        } else {
            call.reject("Activity unavailable");
        }
    }

    @PluginMethod
    public void hardReload(PluginCall call) {
        if (getActivity() instanceof MainActivity) {
            MainActivity ma = (MainActivity) getActivity();
            ma.runOnUiThread(() -> {
                ma.hardReloadWebSite();
                call.resolve();
            });
        } else {
            call.reject("Activity unavailable");
        }
    }
}
