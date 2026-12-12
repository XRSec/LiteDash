package com.example.zashcontainer;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.WebView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.DisplayCutoutCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import java.util.ArrayList;
import java.util.List;

/**
 * Unified Safe Area, Display Cutout, Status Bar, Navigation Bar, and IME controller
 * for Android 15/16 (targetSdk 36) Edge-to-Edge rendering.
 *
 * Replaces all deprecated setSystemUiVisibility calls and removes the legacy
 * global CSS !important padding override on header/nav elements.
 */
public class SafeAreaController {

    public interface InsetsListener {
        void onInsetsUpdated(int safeTopPx, int navBottomPx, int imeBottomPx, boolean imeVisible);
    }

    private final Activity activity;
    private final List<InsetsListener> listeners = new ArrayList<>();

    private View rootContainer;
    private View webStageContainer;
    private View topProgressBar;

    private int currentMode = SiteItem.TOP_MODE_SMART_BAR;
    private int safeTopPx = 0;
    private int navBottomPx = 0;
    private int imeBottomPx = 0;
    private boolean imeVisible = false;
    private boolean videoFullscreenActive = false;
    private int currentHeaderBgColor = Color.parseColor("#0B0F1A");

    public SafeAreaController(@NonNull Activity activity) {
        this.activity = activity;
        this.safeTopPx = getFallbackStatusBarHeight();
    }

    public void attach(@NonNull View rootContainer, @NonNull View webStageContainer, @Nullable View topProgressBar) {
        this.rootContainer = rootContainer;
        this.webStageContainer = webStageContainer;
        this.topProgressBar = topProgressBar;

        configureEdgeToEdgeWindow();

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer, (v, insets) -> {
            Insets statusBars = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars());
            Insets navBars = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            DisplayCutoutCompat cutout = insets.getDisplayCutout();

            int cutoutTop = cutout != null ? cutout.getSafeInsetTop() : 0;
            int computedTop = Math.max(statusBars.top, cutoutTop);
            if (computedTop > 0) {
                safeTopPx = computedTop;
            }
            navBottomPx = navBars.bottom;
            imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime());
            imeBottomPx = imeVisible ? ime.bottom : 0;

            applyContainerInsets();
            notifyListeners();
            return buildDispatchedChildInsets(insets);
        });

        ViewCompat.requestApplyInsets(rootContainer);
    }

    public void addInsetsListener(@NonNull InsetsListener listener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public int getCurrentMode() {
        return currentMode;
    }

    public int getSafeTopPx() {
        return safeTopPx > 0 ? safeTopPx : getFallbackStatusBarHeight();
    }

    public int getSafeTopDp() {
        float density = activity.getResources().getDisplayMetrics().density;
        int dp = Math.round(getSafeTopPx() / Math.max(1f, density));
        return Math.max(0, Math.min(64, dp));
    }

    public int getNavBottomPx() {
        return navBottomPx;
    }

    public int getNavBottomDp() {
        float density = activity.getResources().getDisplayMetrics().density;
        int dp = Math.round(navBottomPx / Math.max(1f, density));
        return Math.max(0, Math.min(48, dp));
    }

    public int getImeBottomPx() {
        return imeBottomPx;
    }

    public boolean isImeVisible() {
        return imeVisible;
    }

    public void setVideoFullscreenActive(boolean active) {
        this.videoFullscreenActive = active;
        applySystemBarsForMode();
        requestInsetsSync();
    }

    public void applyMode(int mode, @Nullable WebView webView) {
        if (mode < SiteItem.TOP_MODE_FULLSCREEN || mode > SiteItem.TOP_MODE_SMART_BAR) {
            mode = SiteItem.TOP_MODE_SMART_BAR;
        }
        this.currentMode = mode;
        applySystemBarsForMode();
        applyContainerInsets();
        requestInsetsSync();
        if (webView != null) {
            injectSafeAreaCssVariables(webView, mode);
            if (mode != SiteItem.TOP_MODE_FULLSCREEN) {
                samplePageTopColor(webView);
            }
        }
    }

    public void reapplyCurrentWindowState() {
        applySystemBarsForMode();
        applyContainerInsets();
        requestInsetsSync();
    }

    private void requestInsetsSync() {
        if (rootContainer != null) {
            ViewCompat.requestApplyInsets(rootContainer);
        }
    }

    /**
     * Controls which WindowInsets reach child WebViews per display mode:
     * - TOP_MODE_FULLSCREEN / videoFullscreenActive: clear systemBars, displayCutout, and ime
     *   so viewport-fit=cover pages read env(safe-area-inset-top) == 0px (true edge-to-edge).
     * - TOP_MODE_SMART_BAR: native container already pads safeTop and nav/ime bottom, so clear
     *   child insets to eliminate native + CSS double padding.
     * - TOP_MODE_IMMERSIVE_PASSTHROUGH: pass through systemBars and displayCutout intact for the
     *   webpage to handle via env(safe-area-inset-*), clearing only IME since native stage pads IME.
     *
     * Returning an unconsumed zeroed WindowInsetsCompat (instead of CONSUMED) ensures Android
     * actively dispatches the updated 0-insets to WebView even when switching modes at runtime,
     * forcing Chromium to clear any previously cached DisplayCutout safe area.
     */
    @NonNull
    private WindowInsetsCompat buildDispatchedChildInsets(@NonNull WindowInsetsCompat sourceInsets) {
        if (videoFullscreenActive
                || currentMode == SiteItem.TOP_MODE_FULLSCREEN
                || currentMode == SiteItem.TOP_MODE_SMART_BAR) {
            return new WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.NONE)
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.NONE)
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                    .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars(), Insets.NONE)
                    .setDisplayCutout(null)
                    .build();
        }
        return new WindowInsetsCompat.Builder(sourceInsets)
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                .build();
    }

    /**
     * Injects CSS variables ONLY on :root (converted accurately from physical px to CSS dp).
     * Never overrides header/nav/element padding with !important.
     */
    public void injectSafeAreaCssVariables(@Nullable WebView view, int mode) {
        if (view == null) return;
        int topDp = (mode == SiteItem.TOP_MODE_IMMERSIVE_PASSTHROUGH) ? getSafeTopDp() : 0;
        int bottomDp = (mode == SiteItem.TOP_MODE_IMMERSIVE_PASSTHROUGH) ? getNavBottomDp() : 0;

        if (mode == SiteItem.TOP_MODE_IMMERSIVE_PASSTHROUGH) {
            String js = "(function(){"
                    + "try{"
                    + "var id='__litedash_safe_area';"
                    + "var s=document.getElementById(id);"
                    + "if(!s){s=document.createElement('style');s.id=id;(document.head||document.documentElement).appendChild(s);}"
                    + "s.textContent=':root{--litedash-safe-top:" + topDp + "px;--safe-area-inset-top:" + topDp + "px;--sat:" + topDp + "px;--litedash-safe-bottom:" + bottomDp + "px;}';"
                    + "}catch(e){}"
                    + "})();";
            view.evaluateJavascript(js, null);
        } else {
            String js = "(function(){"
                    + "try{"
                    + "var s=document.getElementById('__litedash_safe_area');"
                    + "if(s){s.remove();}"
                    + "if(document.documentElement){"
                    + "document.documentElement.style.setProperty('--litedash-safe-top','0px');"
                    + "document.documentElement.style.setProperty('--litedash-safe-bottom','0px');"
                    + "}"
                    + "}catch(e){}"
                    + "})();";
            view.evaluateJavascript(js, null);
        }
    }

    /**
     * Samples the true rendered top-edge color via Porter-Duff source-over alpha compositing.
     * Skips fixed full-viewport modal/drawer dimming scrims (e.g. rgba(0,0,0,0.5)) so opening
     * a sidebar never turns the status bar solid black, and properly composites translucent
     * banners (e.g. rgba(217,31,55,0.12) over #f2f2ed -> soft pink) instead of dropping alpha.
     */
    public void samplePageTopColor(@Nullable WebView view) {
        if (view == null || videoFullscreenActive) return;
        String js = "(function(){"
                + "try{"
                + "function parseRgba(c){"
                + "  if(!c || c==='transparent') return null;"
                + "  var m=c.match(/^rgba?\\(\\s*([\\d.]+)\\s*[,\\s]\\s*([\\d.]+)\\s*[,\\s]\\s*([\\d.]+)(?:\\s*[,\\/]\\s*([\\d.]+))?\\s*\\)$/i);"
                + "  if(!m) return null;"
                + "  var a=m[4]!==undefined?parseFloat(m[4]):1;"
                + "  if(isNaN(a)||a<=0.005) return null;"
                + "  return {r:parseFloat(m[1]),g:parseFloat(m[2]),b:parseFloat(m[3]),a:Math.min(1,Math.max(0,a))};"
                + "}"
                + "function blend(fg,bg){"
                + "  var a=fg.a;"
                + "  return {r:Math.round(fg.r*a+bg.r*(1-a)),g:Math.round(fg.g*a+bg.g*(1-a)),b:Math.round(fg.b*a+bg.b*(1-a)),a:1};"
                + "}"
                + "var vw=window.innerWidth||360, vh=window.innerHeight||640;"
                + "function isScrim(el,col){"
                + "  if(!el||!col||col.a>=0.9) return false;"
                + "  var st=window.getComputedStyle(el);"
                + "  if(st.position==='fixed'||st.position==='absolute'){"
                + "    var r=el.getBoundingClientRect();"
                + "    if(r.width>=vw*0.88 && r.height>=vh*0.88) return true;"
                + "  }"
                + "  var cls=typeof el.className==='string'?el.className.toLowerCase():'';"
                + "  if(cls.indexOf('scrim')!==-1||cls.indexOf('backdrop')!==-1) return true;"
                + "  return false;"
                + "}"
                + "var base={r:255,g:255,b:255,a:1};"
                + "var htmlCol=parseRgba(window.getComputedStyle(document.documentElement).backgroundColor);"
                + "if(htmlCol) base=blend(htmlCol,base);"
                + "var bodyCol=document.body?parseRgba(window.getComputedStyle(document.body).backgroundColor):null;"
                + "if(bodyCol) base=blend(bodyCol,base);"
                + "var stack=document.elementsFromPoint?document.elementsFromPoint(Math.floor(vw/2),6):[];"
                + "if(!stack||stack.length===0){"
                + "  var cur=document.elementFromPoint(Math.floor(vw/2),6);"
                + "  while(cur){stack.push(cur);cur=cur.parentElement;}"
                + "}"
                + "var out={r:base.r,g:base.g,b:base.b,a:1};"
                + "for(var i=stack.length-1;i>=0;i--){"
                + "  var el=stack[i];"
                + "  if(!el||el===document.documentElement||el===document.body) continue;"
                + "  var col=parseRgba(window.getComputedStyle(el).backgroundColor);"
                + "  if(!col||isScrim(el,col)) continue;"
                + "  out=blend(col,out);"
                + "}"
                + "return 'rgb('+out.r+','+out.g+','+out.b+')';"
                + "}catch(e){"
                + "  try{var m=document.querySelector('meta[name=\"theme-color\"]');if(m&&m.content)return m.content;}catch(e2){}"
                + "}"
                + "return '';"
                + "})();";
        view.evaluateJavascript(js, rawVal -> {
            Integer parsed = parseCssColor(rawVal, currentHeaderBgColor);
            if (parsed != null) {
                currentHeaderBgColor = parsed;
                applyHeaderBackgroundAndBarIcons(parsed);
            }
        });
    }

    public int getSuggestedTopEdgeThresholdPx() {
        float density = activity.getResources().getDisplayMetrics().density;
        int minPx = Math.round(32 * density);
        return Math.max(minPx, currentMode == SiteItem.TOP_MODE_SMART_BAR ? minPx : getSafeTopPx());
    }

    private void configureEdgeToEdgeWindow() {
        Window window = activity.getWindow();
        if (window == null) return;
        WindowCompat.setDecorFitsSystemWindows(window, false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            window.setAttributes(lp);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(lp);
        }
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setNavigationBarContrastEnforced(false);
        }
    }

    private void applySystemBarsForMode() {
        Window window = activity.getWindow();
        if (window == null) return;
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, window.getDecorView());
        if (controller == null) return;

        if (videoFullscreenActive || currentMode == SiteItem.TOP_MODE_FULLSCREEN) {
            controller.hide(WindowInsetsCompat.Type.systemBars());
            controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars());
            controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_DEFAULT);
            applyHeaderBackgroundAndBarIcons(currentHeaderBgColor);
        }
    }

    private void applyContainerInsets() {
        if (webStageContainer == null) return;
        int topPad = (currentMode == SiteItem.TOP_MODE_SMART_BAR) ? getSafeTopPx() : 0;
        int bottomPad;
        if (currentMode == SiteItem.TOP_MODE_SMART_BAR) {
            bottomPad = Math.max(navBottomPx, imeBottomPx);
        } else {
            bottomPad = imeBottomPx;
        }
        if (webStageContainer.getPaddingTop() != topPad || webStageContainer.getPaddingBottom() != bottomPad) {
            webStageContainer.setPadding(0, topPad, 0, bottomPad);
        }
        if (currentMode == SiteItem.TOP_MODE_SMART_BAR) {
            webStageContainer.setBackgroundColor(currentHeaderBgColor);
        } else {
            webStageContainer.setBackgroundColor(LiteDashTheme.BG_OBSIDIAN);
        }
        if (topProgressBar != null) {
            topProgressBar.setTranslationY(topPad);
        }
    }

    private void applyHeaderBackgroundAndBarIcons(int color) {
        if (webStageContainer != null && currentMode == SiteItem.TOP_MODE_SMART_BAR) {
            webStageContainer.setBackgroundColor(color);
        }
        Window window = activity.getWindow();
        if (window == null) return;
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, window.getDecorView());
        if (controller == null) return;

        boolean lightBackground = isLightColor(color);
        controller.setAppearanceLightStatusBars(lightBackground);
        controller.setAppearanceLightNavigationBars(lightBackground);
    }

    private void notifyListeners() {
        int top = getSafeTopPx();
        for (InsetsListener listener : listeners) {
            listener.onInsetsUpdated(top, navBottomPx, imeBottomPx, imeVisible);
        }
    }

    private int getFallbackStatusBarHeight() {
        int resourceId = activity.getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (resourceId > 0) {
            int px = activity.getResources().getDimensionPixelSize(resourceId);
            if (px > 0) return px;
        }
        return Math.round(28 * activity.getResources().getDisplayMetrics().density);
    }

    public static boolean isLightColor(int color) {
        return isLightRgb(Color.red(color), Color.green(color), Color.blue(color));
    }

    public static boolean isLightRgb(int r, int g, int b) {
        double luminance = 0.299 * r + 0.587 * g + 0.114 * b;
        return luminance > 155.0;
    }

    @Nullable
    public static Integer parseCssColor(@Nullable String rawVal) {
        return parseCssColor(rawVal, Color.WHITE);
    }

    @Nullable
    public static Integer parseCssColor(@Nullable String rawVal, int baseColor) {
        int[] rgb = parseCssColorRgb(rawVal, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor));
        if (rgb == null) return null;
        return Color.rgb(rgb[0], rgb[1], rgb[2]);
    }

    /**
     * Pure-Java CSS color parser with Porter-Duff source-over alpha compositing (JVM unit-testable).
     * Never turns semi-transparent rgba(...) colors into opaque solid RGB by discarding alpha.
     */
    @Nullable
    public static int[] parseCssColorRgb(@Nullable String rawVal, int baseR, int baseG, int baseB) {
        if (rawVal == null) return null;
        String cleaned = rawVal.replace("\"", "").trim();
        if (cleaned.isEmpty() || "null".equalsIgnoreCase(cleaned) || "transparent".equalsIgnoreCase(cleaned)) {
            return null;
        }
        try {
            if (cleaned.startsWith("#")) {
                String hex = cleaned.substring(1);
                if (hex.length() == 3) {
                    int r = Integer.parseInt("" + hex.charAt(0) + hex.charAt(0), 16);
                    int g = Integer.parseInt("" + hex.charAt(1) + hex.charAt(1), 16);
                    int b = Integer.parseInt("" + hex.charAt(2) + hex.charAt(2), 16);
                    return new int[]{ r, g, b };
                } else if (hex.length() == 6) {
                    int r = Integer.parseInt(hex.substring(0, 2), 16);
                    int g = Integer.parseInt(hex.substring(2, 4), 16);
                    int b = Integer.parseInt(hex.substring(4, 6), 16);
                    return new int[]{ r, g, b };
                } else if (hex.length() == 8) {
                    int r = Integer.parseInt(hex.substring(0, 2), 16);
                    int g = Integer.parseInt(hex.substring(2, 4), 16);
                    int b = Integer.parseInt(hex.substring(4, 6), 16);
                    float a = Integer.parseInt(hex.substring(6, 8), 16) / 255f;
                    if (a <= 0.01f) return null;
                    return compositeOver(r, g, b, a, baseR, baseG, baseB);
                }
                return null;
            }
            if (cleaned.regionMatches(true, 0, "rgb", 0, 3)) {
                int open = cleaned.indexOf('(');
                int close = cleaned.indexOf(')');
                if (open != -1 && close > open) {
                    String inner = cleaned.substring(open + 1, close).replace("/", ",").trim();
                    String[] parts = inner.contains(",") ? inner.split(",") : inner.split("\\s+");
                    if (parts.length >= 3) {
                        int r = clampByte(Math.round(Float.parseFloat(parts[0].trim())));
                        int g = clampByte(Math.round(Float.parseFloat(parts[1].trim())));
                        int b = clampByte(Math.round(Float.parseFloat(parts[2].trim())));
                        float a = 1f;
                        if (parts.length >= 4 && !parts[3].trim().isEmpty()) {
                            a = Float.parseFloat(parts[3].trim());
                            if (a <= 0.01f) return null;
                            a = Math.max(0f, Math.min(1f, a));
                        }
                        return a >= 0.995f ? new int[]{ r, g, b } : compositeOver(r, g, b, a, baseR, baseG, baseB);
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    public static int[] compositeOver(int fgR, int fgG, int fgB, float alpha, int bgR, int bgG, int bgB) {
        float a = Math.max(0f, Math.min(1f, alpha));
        int r = clampByte(Math.round(fgR * a + bgR * (1f - a)));
        int g = clampByte(Math.round(fgG * a + bgG * (1f - a)));
        int b = clampByte(Math.round(fgB * a + bgB * (1f - a)));
        return new int[]{ r, g, b };
    }

    private static int clampByte(int v) {
        return Math.max(0, Math.min(255, v));
    }
}
