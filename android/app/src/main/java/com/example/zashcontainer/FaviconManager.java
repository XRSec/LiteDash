package com.example.zashcontainer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

public class FaviconManager {
    private static FaviconManager instance;
    private final File cacheDir;
    private final LruCache<String, Bitmap> memoryCache;
    private final ExecutorService executor = Executors.newFixedThreadPool(3);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private SSLSocketFactory trustAllSslFactory;

    public interface FaviconCallback {
        void onFaviconLoaded(Bitmap bitmap);
    }

    public static synchronized FaviconManager getInstance(Context context) {
        if (instance == null) {
            instance = new FaviconManager(context.getApplicationContext());
        }
        return instance;
    }

    private FaviconManager(Context context) {
        this.cacheDir = new File(context.getCacheDir(), "favicons");
        if (!this.cacheDir.exists()) {
            this.cacheDir.mkdirs();
        }

        int maxMemory = (int) (Runtime.getRuntime().maxMemory() / 1024);
        int cacheSize = maxMemory / 16; // 1/16th of available memory
        this.memoryCache = new LruCache<String, Bitmap>(Math.max(1024, cacheSize)) {
            @Override
            protected int sizeOf(String key, Bitmap bitmap) {
                return bitmap.getByteCount() / 1024;
            }
        };

        initTrustAllSsl();
    }

    private void initTrustAllSsl() {
        try {
            TrustManager[] trustAllCerts = new TrustManager[]{
                new X509TrustManager() {
                    public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                    public void checkClientTrusted(X509Certificate[] certs, String authType) {}
                    public void checkServerTrusted(X509Certificate[] certs, String authType) {}
                }
            };
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, trustAllCerts, new SecureRandom());
            trustAllSslFactory = sc.getSocketFactory();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private String getCacheKey(String urlStr) {
        if (urlStr == null || urlStr.isEmpty()) return "default";
        try {
            Uri uri = Uri.parse(urlStr);
            String host = uri.getHost();
            int port = uri.getPort();
            if (host != null) {
                return (port != -1 ? host + "_" + port : host).replaceAll("[^a-zA-Z0-9._-]", "_");
            }
        } catch (Exception ignored) {}
        return Integer.toHexString(urlStr.hashCode());
    }

    public Bitmap getCachedFavicon(String urlStr) {
        String key = getCacheKey(urlStr);
        // 1. Check memory cache
        Bitmap bm = memoryCache.get(key);
        if (bm != null && !bm.isRecycled()) return bm;

        // 2. Check disk cache
        File file = new File(cacheDir, key + ".png");
        if (file.exists() && file.length() > 0) {
            try {
                bm = BitmapFactory.decodeFile(file.getAbsolutePath());
                if (bm != null) {
                    memoryCache.put(key, bm);
                    return bm;
                }
            } catch (Throwable ignored) {}
        }
        return null;
    }

    public void saveFavicon(String urlStr, Bitmap bitmap) {
        if (urlStr == null || bitmap == null || bitmap.isRecycled()) return;
        String key = getCacheKey(urlStr);
        memoryCache.put(key, bitmap);

        executor.execute(() -> {
            try {
                File file = new File(cacheDir, key + ".png");
                FileOutputStream fos = new FileOutputStream(file);
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos);
                fos.flush();
                fos.close();
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
    }

    public void loadFavicon(String urlStr, FaviconCallback callback) {
        if (urlStr == null || urlStr.isEmpty() || callback == null) return;
        Bitmap cached = getCachedFavicon(urlStr);
        if (cached != null) {
            callback.onFaviconLoaded(cached);
            return;
        }

        // Asynchronously fetch <host>/favicon.ico
        executor.execute(() -> {
            Bitmap fetched = fetchFaviconFromNetwork(urlStr);
            if (fetched != null) {
                saveFavicon(urlStr, fetched);
                mainHandler.post(() -> callback.onFaviconLoaded(fetched));
            }
        });
    }

    private Bitmap fetchFaviconFromNetwork(String pageUrl) {
        try {
            Uri uri = Uri.parse(pageUrl);
            String scheme = uri.getScheme();
            if (scheme == null || (!scheme.equals("http") && !scheme.equals("https"))) {
                return null;
            }
            String host = uri.getHost();
            if (host == null || host.isEmpty()) return null;

            int port = uri.getPort();
            String faviconUrl = scheme + "://" + host + (port != -1 ? ":" + port : "") + "/favicon.ico";

            URL url = new URL(faviconUrl);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            if (conn instanceof HttpsURLConnection && trustAllSslFactory != null) {
                ((HttpsURLConnection) conn).setSSLSocketFactory(trustAllSslFactory);
                ((HttpsURLConnection) conn).setHostnameVerifier((h, s) -> true);
            }
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(3000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android; Mobile) LiteDash FaviconFetcher");

            int code = conn.getResponseCode();
            if (code >= 200 && code < 400) {
                InputStream is = conn.getInputStream();
                Bitmap bm = BitmapFactory.decodeStream(is);
                is.close();
                conn.disconnect();
                return bm;
            }
            conn.disconnect();
        } catch (Throwable ignored) {}
        return null;
    }
}
