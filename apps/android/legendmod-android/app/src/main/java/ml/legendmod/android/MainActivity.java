package ml.legendmod.android;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final String URL_EXPANDING_LAND = "https://expanding.land/";
    private static final String URL_AGARIO = "https://agar.io/";
    private static final String URL_AGARIO_VANILLA = "https://agar.io/normal";

    private static final String PREFS_APP = "legendmod_app_prefs";
    private static final String PREFS_EXT = "lmx_ext_storage";
    private static final String KEY_LAST_URL = "last_url";
    private static final String KEY_DESKTOP_MODE = "desktop_mode";
    private static final String KEY_EXT_ENABLED = "ext_enabled";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService netExecutor = Executors.newCachedThreadPool();

    private SharedPreferences appPrefs;
    private SharedPreferences extPrefs;

    private FrameLayout rootLayout;
    private WebView webView;
    private AlertDialog popupDialog;
    private WebView popupWebView;

    private TextView togglePill;
    private View panelScrim;
    private LinearLayout controlPanel;
    private EditText urlInput;
    private Switch desktopSwitch;
    private Switch extSwitch;
    private TextView diagText;

    private String mobileUserAgent;
    private String desktopUserAgent;
    private boolean desktopMode;
    private boolean extensionEnabled;
    private String currentCommittedUrl = "";
    private String lastDiagStatus = "Ready";

    private String scriptShim;
    private String scriptWriter;
    private String scriptTexts;
    private String scriptContent;
    private String scriptVanillaControls;

    private long lastBackPressMs = 0L;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        appPrefs = getSharedPreferences(PREFS_APP, MODE_PRIVATE);
        extPrefs = getSharedPreferences(PREFS_EXT, MODE_PRIVATE);

        desktopMode = appPrefs.getBoolean(KEY_DESKTOP_MODE, true);
        extensionEnabled = appPrefs.getBoolean(KEY_EXT_ENABLED, true);
        syncExtEnabledToStorage(extensionEnabled);

        loadBundledScripts();
        buildUi();
        configureCookiesAndStorage();
        configureWebViewSettings();
        applyImmersiveFullscreen();

        String initialUrl = resolveInitialUrl(getIntent());
        urlInput.setText(initialUrl);
        navigateToUrl(initialUrl);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String target = resolveInitialUrl(intent);
        if (!TextUtils.isEmpty(target) && intent != null && Intent.ACTION_VIEW.equals(intent.getAction())) {
            navigateToUrl(target);
        }
    }

    private String resolveInitialUrl(Intent intent) {
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            Uri data = intent.getData();
            if ("https".equalsIgnoreCase(data.getScheme()) && isAllowedAppEntryHost(data.getHost())) {
                return data.toString();
            }
        }
        String saved = appPrefs.getString(KEY_LAST_URL, URL_EXPANDING_LAND);
        if (TextUtils.isEmpty(saved) || !saved.startsWith("https://")) {
            return URL_EXPANDING_LAND;
        }
        return saved;
    }

    private void loadBundledScripts() {
        scriptShim = readAsset("extension/chrome_shim.js");
        scriptWriter = readAsset("extension/writer.js");
        scriptTexts = readAsset("extension/texts.js");
        scriptContent = readAsset("extension/content.js");
        scriptVanillaControls = readAsset("extension/vanilla_controls.js");
    }

    private String readAsset(String path) {
        try (InputStream is = getAssets().open(path);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
            return sb.toString();
        } catch (Exception e) {
            lastDiagStatus = "Asset load failed (" + path + "): " + e.getMessage();
            return "";
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private GradientDrawable roundedBox(int bgColor, int strokeColor, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bgColor);
        gd.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) {
            gd.setStroke(dp(1), strokeColor);
        }
        return gd;
    }

    private void buildUi() {
        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.parseColor("#001424"));

        webView = new WebView(this);
        webView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        webView.setBackgroundColor(Color.parseColor("#001424"));
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        rootLayout.addView(webView);

        // Minimal floating top toggle pill (never obstructs corner HUDs or LMmobile buttons)
        togglePill = new TextView(this);
        togglePill.setText("LM ▾");
        togglePill.setTextColor(Color.WHITE);
        togglePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        togglePill.setAlpha(0.55f);
        togglePill.setPadding(dp(10), dp(4), dp(10), dp(4));
        togglePill.setBackground(roundedBox(Color.parseColor("#CC00243E"), Color.parseColor("#8801D9CC"), 14));
        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        pillLp.topMargin = dp(4);
        togglePill.setLayoutParams(pillLp);
        togglePill.setOnClickListener(v -> toggleControlPanel(controlPanel.getVisibility() != View.VISIBLE));
        rootLayout.addView(togglePill);

        // Modal scrim + compact control drawer
        panelScrim = new View(this);
        panelScrim.setBackgroundColor(Color.parseColor("#88000000"));
        panelScrim.setVisibility(View.GONE);
        panelScrim.setOnClickListener(v -> toggleControlPanel(false));
        rootLayout.addView(panelScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ScrollView scroll = new ScrollView(this);
        FrameLayout.LayoutParams scrollLp = new FrameLayout.LayoutParams(
                dp(460), ViewGroup.LayoutParams.WRAP_CONTENT);
        scrollLp.gravity = Gravity.CENTER;
        scroll.setLayoutParams(scrollLp);

        controlPanel = new LinearLayout(this);
        controlPanel.setOrientation(LinearLayout.VERTICAL);
        controlPanel.setPadding(dp(14), dp(12), dp(14), dp(12));
        controlPanel.setBackground(roundedBox(Color.parseColor("#F200243E"), Color.parseColor("#FF01D9CC"), 12));
        controlPanel.setVisibility(View.GONE);

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Legend Mod Browser");
        title.setTextColor(Color.parseColor("#01D9CC"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(title);

        Button closeBtn = mkActionBtn("✕", "#1B3B54");
        closeBtn.setOnClickListener(v -> toggleControlPanel(false));
        header.addView(closeBtn);
        controlPanel.addView(header);

        // Preset buttons row
        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams presetsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        presetsLp.topMargin = dp(8);
        presets.setLayoutParams(presetsLp);

        Button btnEl = mkActionBtn("Expanding Land", "#0176CE");
        btnEl.setOnClickListener(v -> {
            toggleControlPanel(false);
            navigateToUrl(URL_EXPANDING_LAND);
        });
        Button btnAgarMod = mkActionBtn("Agar.io (Mod)", "#0099C0");
        btnAgarMod.setOnClickListener(v -> {
            setExtensionEnabled(true, false);
            toggleControlPanel(false);
            navigateToUrl(URL_AGARIO);
        });
        Button btnAgarNormal = mkActionBtn("Agar.io Vanilla", "#4C5E6B");
        btnAgarNormal.setOnClickListener(v -> {
            toggleControlPanel(false);
            navigateToUrl(URL_AGARIO_VANILLA);
        });
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        bLp.rightMargin = dp(4);
        btnEl.setLayoutParams(bLp);
        btnAgarMod.setLayoutParams(bLp);
        LinearLayout.LayoutParams bLastLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        btnAgarNormal.setLayoutParams(bLastLp);
        presets.addView(btnEl);
        presets.addView(btnAgarMod);
        presets.addView(btnAgarNormal);
        controlPanel.addView(presets);

        // URL row
        LinearLayout urlRow = new LinearLayout(this);
        urlRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams urlRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        urlRowLp.topMargin = dp(8);
        urlRow.setLayoutParams(urlRowLp);

        urlInput = new EditText(this);
        urlInput.setSingleLine(true);
        urlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        urlInput.setHint("https://agar.io/");
        urlInput.setHintTextColor(Color.parseColor("#8096A7"));
        urlInput.setTextColor(Color.WHITE);
        urlInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        urlInput.setPadding(dp(8), dp(6), dp(8), dp(6));
        urlInput.setBackground(roundedBox(Color.parseColor("#FF001829"), Color.parseColor("#558096A7"), 6));
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        inLp.rightMargin = dp(6);
        urlInput.setLayoutParams(inLp);
        urlInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                navigateToUrl(urlInput.getText().toString());
                toggleControlPanel(false);
                return true;
            }
            return false;
        });

        Button btnGo = mkActionBtn("Go", "#018CF6");
        btnGo.setOnClickListener(v -> {
            navigateToUrl(urlInput.getText().toString());
            toggleControlPanel(false);
        });
        Button btnReload = mkActionBtn("↻", "#2A4A63");
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        goLp.rightMargin = dp(4);
        btnGo.setLayoutParams(goLp);
        btnReload.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        btnReload.setOnClickListener(v -> {
            toggleControlPanel(false);
            webView.reload();
        });
        urlRow.addView(urlInput);
        urlRow.addView(btnGo);
        urlRow.addView(btnReload);
        controlPanel.addView(urlRow);

        // Switches row
        desktopSwitch = mkSwitch("Desktop Mode (PC Browser & Viewport)", desktopMode);
        desktopSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (desktopMode == isChecked) return;
            desktopMode = isChecked;
            appPrefs.edit().putBoolean(KEY_DESKTOP_MODE, desktopMode).apply();
            applyDesktopUserAgentAndViewport();
            updateDiagnostics();
            webView.reload();
        });
        controlPanel.addView(desktopSwitch);

        extSwitch = mkSwitch("Legend Mod Extension (on agar.io)", extensionEnabled);
        extSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (extensionEnabled == isChecked) return;
            setExtensionEnabled(isChecked, true);
        });
        controlPanel.addView(extSwitch);

        diagText = new TextView(this);
        diagText.setTextColor(Color.parseColor("#A7C0D1"));
        diagText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(8);
        diagText.setLayoutParams(dLp);
        controlPanel.addView(diagText);

        scroll.addView(controlPanel);
        rootLayout.addView(scroll);
        setContentView(rootLayout);
    }

    private Button mkActionBtn(String text, String colorHex) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        b.setPadding(dp(8), dp(2), dp(8), dp(2));
        b.setMinimumWidth(0);
        b.setMinimumHeight(0);
        b.setBackground(roundedBox(Color.parseColor(colorHex), 0, 6));
        return b;
    }

    private Switch mkSwitch(String label, boolean checked) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setChecked(checked);
        sw.setTextColor(Color.WHITE);
        sw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        sw.setLayoutParams(lp);
        sw.setThumbTintList(ColorStateList.valueOf(Color.parseColor("#01D9CC")));
        return sw;
    }

    private void toggleControlPanel(boolean show) {
        controlPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        panelScrim.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            urlInput.setText(webView.getUrl() != null ? webView.getUrl() : "");
            updateDiagnostics();
        } else {
            applyImmersiveFullscreen();
        }
    }

    private void setExtensionEnabled(boolean enabled, boolean reloadIfAgario) {
        extensionEnabled = enabled;
        appPrefs.edit().putBoolean(KEY_EXT_ENABLED, enabled).apply();
        syncExtEnabledToStorage(enabled);
        if (extSwitch.isChecked() != enabled) {
            extSwitch.setChecked(enabled);
        }
        if (isAgarioHost(webView.getUrl())) {
            String js = "try{localStorage.setItem('lmExpressEnabled','" + (enabled ? "1" : "0") + "');}catch(e){}";
            webView.evaluateJavascript(js, null);
            if (reloadIfAgario) {
                webView.loadUrl(enabled ? URL_AGARIO : webView.getUrl());
            }
        }
        updateDiagnostics();
    }

    private void syncExtEnabledToStorage(boolean enabled) {
        extPrefs.edit().putString("enabled", enabled ? "true" : "false").apply();
    }

    private void configureCookiesAndStorage() {
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebViewSettings() {
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);

        mobileUserAgent = WebSettings.getDefaultUserAgent(this);
        desktopUserAgent = buildDesktopUserAgent(mobileUserAgent);
        applyDesktopUserAgentAndViewport();

        // Only registered for origin-verified bridge; every method rejects non-agar.io hosts.
        webView.addJavascriptInterface(new LmxBridge(), "__lmxAndroid");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                return handleNavigationUri(view, uri, request.isForMainFrame());
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                currentCommittedUrl = url != null ? url : "";
                if (url != null && url.startsWith("https://")) {
                    appPrefs.edit().putString(KEY_LAST_URL, url).apply();
                }
                lastDiagStatus = "Loading " + currentCommittedUrl;
                updateDiagnostics();

                if (isAgarioHost(url) && !isAuthOrChallengePath(url)) {
                    injectExtensionBootstrap(view);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                currentCommittedUrl = url != null ? url : "";
                if (url != null) {
                    appPrefs.edit().putString(KEY_LAST_URL, url).apply();
                    if (desktopMode && isAgarioHost(url) && !isLegendPageActiveInDomHint(url)) {
                        injectDesktopViewportForVanilla(view);
                    }
                    if (isAgarioHost(url) && !isAuthOrChallengePath(url)) {
                        injectExtensionBootstrap(view);
                        // Safe fallback touch controls ONLY if LMmobile did not load (vanilla agar.io /normal or extension off)
                        view.evaluateJavascript(scriptVanillaControls, null);
                    }
                }
                CookieManager.getInstance().flush();
                lastDiagStatus = "Loaded " + currentCommittedUrl;
                updateDiagnostics();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame()) {
                    CharSequence desc = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && error != null
                            ? error.getDescription() : "Load error";
                    int code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && error != null
                            ? error.getErrorCode() : -1;
                    lastDiagStatus = "Main frame error [" + code + "]: " + desc;
                    updateDiagnostics();
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
                if (request != null && request.isForMainFrame() && errorResponse != null) {
                    lastDiagStatus = "HTTP " + errorResponse.getStatusCode() + " at " + request.getUrl();
                    updateDiagnostics();
                }
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                handler.cancel();
                lastDiagStatus = "SSL error blocked (" + (error != null ? error.getPrimaryError() : -1) + ")";
                updateDiagnostics();
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                return handlePopupWindow(view, resultMsg);
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage cm) {
                if (cm != null && cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    lastDiagStatus = "JS Error: " + cm.message();
                }
                return super.onConsoleMessage(cm);
            }
        });
    }

    private boolean isLegendPageActiveInDomHint(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.US);
        return lower.contains("/normal") ? false : extensionEnabled;
    }

    private void injectDesktopViewportForVanilla(WebView view) {
        String js = "(function(){if(window.LM_IS_MOBILE||window.application)return;"
                + "var m=document.querySelector('meta[name=viewport]');"
                + "if(!m){m=document.createElement('meta');m.name='viewport';document.head&&document.head.appendChild(m);}"
                + "if(m)m.content='width=1280, user-scalable=yes';})();";
        view.evaluateJavascript(js, null);
    }

    private void applyDesktopUserAgentAndViewport() {
        WebSettings s = webView.getSettings();
        if (desktopMode) {
            s.setUserAgentString(desktopUserAgent);
            s.setUseWideViewPort(true);
            s.setLoadWithOverviewMode(true);
        } else {
            s.setUserAgentString(mobileUserAgent);
            s.setUseWideViewPort(true);
            s.setLoadWithOverviewMode(false);
        }
    }

    /**
     * Builds a Desktop Linux Chromium User-Agent dynamically from the live device WebView UA
     * so Chromium engine version always matches the system WebView without hardcoding an obsolete version.
     */
    static String buildDesktopUserAgent(String baseUa) {
        if (baseUa == null || baseUa.isEmpty()) {
            return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
        }
        String chromeVer = "131.0.0.0";
        Matcher m = Pattern.compile("Chrome/([0-9.]+)").matcher(baseUa);
        if (m.find() && m.group(1) != null) {
            chromeVer = m.group(1);
        }
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
                + chromeVer + " Safari/537.36";
    }

    private void injectExtensionBootstrap(WebView view) {
        if (TextUtils.isEmpty(scriptShim) || TextUtils.isEmpty(scriptContent)) return;
        syncExtEnabledToStorage(extensionEnabled);
        // Never overwrite an active Cloudflare challenge interstitial before the user completes it.
        String guardHead = "(function(){if(window.__lmxPageBootstrapped)return;"
                + "if(location.hostname!=='agar.io'&&location.hostname!=='www.agar.io')return;"
                + "if(document.getElementById('challenge-form')||document.getElementById('cf-please-wait')||document.getElementById('challenge-running')||/Just a moment/i.test(document.title||''))return;"
                + "window.__lmxPageBootstrapped=true;"
                + "try{localStorage.setItem('lmExpressEnabled','" + (extensionEnabled ? "1" : "0") + "');}catch(e){}\n";
        String combined = guardHead + scriptShim + "\n" + scriptWriter + "\n" + scriptTexts + "\n" + scriptContent + "\n})();";
        view.evaluateJavascript(combined, null);
    }

    private boolean handleNavigationUri(WebView view, Uri uri, boolean isMainFrame) {
        if (uri == null) return false;
        String scheme = uri.getScheme();
        if (!"https".equalsIgnoreCase(scheme)) {
            if ("http".equalsIgnoreCase(scheme) || "intent".equalsIgnoreCase(scheme) || "mailto".equalsIgnoreCase(scheme)) {
                openExternal(uri);
                return true;
            }
            return false;
        }
        String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.US) : "";
        if (isAllowedInAppHost(host)) {
            return false;
        }
        if (isMainFrame) {
            openExternal(uri);
            return true;
        }
        return false;
    }

    @SuppressLint("SetJavaScriptEnabled")
    private boolean handlePopupWindow(WebView parentView, Message resultMsg) {
        if (resultMsg == null || !(resultMsg.obj instanceof WebView.WebViewTransport)) {
            return false;
        }
        if (popupDialog != null && popupDialog.isShowing()) {
            popupDialog.dismiss();
        }
        popupWebView = new WebView(this);
        WebSettings ps = popupWebView.getSettings();
        ps.setJavaScriptEnabled(true);
        ps.setDomStorageEnabled(true);
        ps.setDatabaseEnabled(true);
        ps.setUserAgentString(desktopMode ? desktopUserAgent : mobileUserAgent);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(popupWebView, true);

        popupWebView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (u != null && "accounts.google.com".equalsIgnoreCase(u.getHost())) {
                    lastDiagStatus = "Opening Google sign-in in system browser (WebView policy)";
                    openExternal(u);
                    closePopupWindow();
                    return true;
                }
                return false;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                CookieManager.getInstance().flush();
            }
        });
        popupWebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onCloseWindow(WebView window) {
                closePopupWindow();
            }
        });

        popupDialog = new AlertDialog.Builder(this)
                .setView(popupWebView)
                .setNegativeButton("Close", (d, w) -> closePopupWindow())
                .setOnDismissListener(d -> closePopupWindow())
                .create();
        popupDialog.show();

        WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
        transport.setWebView(popupWebView);
        resultMsg.sendToTarget();
        return true;
    }

    private void closePopupWindow() {
        if (popupWebView != null) {
            try {
                popupWebView.destroy();
            } catch (Exception ignored) { }
            popupWebView = null;
        }
        if (popupDialog != null) {
            try {
                if (popupDialog.isShowing()) popupDialog.dismiss();
            } catch (Exception ignored) { }
            popupDialog = null;
        }
        CookieManager.getInstance().flush();
    }

    private void openExternal(Uri uri) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Cannot open external link: " + uri, Toast.LENGTH_SHORT).show();
        }
    }

    private void navigateToUrl(String raw) {
        String url = raw == null ? "" : raw.trim();
        if (url.isEmpty()) url = URL_EXPANDING_LAND;
        if (!url.startsWith("https://")) {
            if (url.startsWith("http://")) {
                url = "https://" + url.substring("http://".length());
            } else {
                url = "https://" + url;
            }
        }
        Uri parsed = Uri.parse(url);
        if (!"https".equalsIgnoreCase(parsed.getScheme()) || TextUtils.isEmpty(parsed.getHost())) {
            Toast.makeText(this, "Enter a valid HTTPS URL", Toast.LENGTH_SHORT).show();
            return;
        }
        urlInput.setText(url);
        webView.loadUrl(url);
    }

    private static boolean isAllowedAppEntryHost(String host) {
        if (host == null) return false;
        String h = host.toLowerCase(Locale.US);
        return h.equals("expanding.land") || h.endsWith(".expanding.land")
                || h.equals("agar.io") || h.equals("www.agar.io")
                || h.equals("www.legendmod.ml") || h.equals("jimboy3100.github.io");
    }

    private static boolean isAgarioHost(String url) {
        if (url == null) return false;
        try {
            Uri u = Uri.parse(url);
            if (!"https".equalsIgnoreCase(u.getScheme())) return false;
            String h = u.getHost();
            return h != null && ("agar.io".equalsIgnoreCase(h) || "www.agar.io".equalsIgnoreCase(h));
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isAuthOrChallengePath(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.US);
        return lower.contains("/auth") || lower.contains("cdn-cgi/challenge");
    }

    private static boolean isAllowedInAppHost(String host) {
        return host.equals("expanding.land") || host.endsWith(".expanding.land")
                || host.equals("agar.io") || host.endsWith(".agar.io")
                || host.equals("legendmod.ml") || host.endsWith(".legendmod.ml")
                || host.equals("jimboy3100.github.io")
                || host.equals("hslo.io") || host.endsWith(".hslo.io")
                || host.equals("agartool.io") || host.endsWith(".agartool.io")
                || host.equals("facebook.com") || host.endsWith(".facebook.com")
                || host.equals("discord.com") || host.endsWith(".discord.com")
                || host.equals("cloudflare.com") || host.endsWith(".cloudflare.com")
                || host.equals("google.com") || host.endsWith(".google.com")
                || host.equals("gstatic.com") || host.endsWith(".gstatic.com")
                || host.equals("googleapis.com") || host.endsWith(".googleapis.com");
    }

    private static boolean isAllowedExtensionFetchUrl(String rawUrl) {
        if (rawUrl == null) return false;
        try {
            Uri u = Uri.parse(rawUrl);
            if (!"https".equalsIgnoreCase(u.getScheme())) return false;
            if (u.getUserInfo() != null || !TextUtils.isEmpty(u.getFragment())) return false;
            String host = u.getHost() != null ? u.getHost().toLowerCase(Locale.US) : "";
            if (!"www.legendmod.ml".equals(host) && !"jimboy3100.github.io".equals(host)) {
                return false;
            }
            String path = u.getPath() != null ? u.getPath() : "";
            String query = u.getQuery();
            if ("/play.html".equals(path)) {
                return query == null || query.matches("\\d+");
            }
            if ("/LMexpress/engine/captcha.html".equals(path)) {
                return TextUtils.isEmpty(query);
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isTrustedBridgeOrigin() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return isAgarioHost(webView.getUrl());
        }
        final AtomicBoolean allowed = new AtomicBoolean(false);
        final CountDownLatch latch = new CountDownLatch(1);
        mainHandler.post(() -> {
            try {
                allowed.set(webView != null && isAgarioHost(webView.getUrl()));
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(1500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) { }
        return allowed.get();
    }

    private void updateDiagnostics() {
        if (diagText == null) return;
        mainHandler.post(() -> {
            String host = currentCommittedUrl;
            String uaKind = desktopMode ? "Desktop PC" : "Android Mobile";
            String extState = extensionEnabled ? "ON" : "OFF";
            diagText.setText("URL: " + host + "\nMode: " + uaKind + " | Extension: " + extState + "\nStatus: " + lastDiagStatus);
        });
    }

    private void applyImmersiveFullscreen() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                getWindow().setDecorFitsSystemWindows(false);
                WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                    c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            } else {
                getWindow().getDecorView().setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_FULLSCREEN);
            }
        } catch (Exception ignored) { }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyImmersiveFullscreen();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
        }
        applyImmersiveFullscreen();
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
        if (webView != null) {
            webView.evaluateJavascript(
                    "try{window.dispatchEvent(new Event('blur'));"
                            + "if(window._lmMobileFeedStop)window._lmMobileFeedStop();"
                            + "if(window.__lmVanillaReleaseHeld)window.__lmVanillaReleaseHeld();"
                            + "if(window.application&&window.application.macroFeed)window.application.macroFeed(false);}catch(e){}",
                    null);
            webView.onPause();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        CookieManager.getInstance().flush();
    }

    @Override
    public void onBackPressed() {
        if (popupDialog != null && popupDialog.isShowing()) {
            closePopupWindow();
            return;
        }
        if (controlPanel != null && controlPanel.getVisibility() == View.VISIBLE) {
            toggleControlPanel(false);
            return;
        }
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastBackPressMs < 1800L) {
            super.onBackPressed();
        } else {
            lastBackPressMs = now;
            Toast.makeText(this, "Press back again to exit", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onDestroy() {
        closePopupWindow();
        if (webView != null) {
            rootLayout.removeView(webView);
            webView.destroy();
            webView = null;
        }
        netExecutor.shutdownNow();
        super.onDestroy();
    }

    private final class LmxBridge {

        @JavascriptInterface
        public boolean isExtensionEnabled() {
            if (!isTrustedBridgeOrigin()) return false;
            return extensionEnabled;
        }

        @JavascriptInterface
        public String storageGet(String keysJson) {
            if (!isTrustedBridgeOrigin()) return "{}";
            JSONObject out = new JSONObject();
            try {
                if (keysJson == null || keysJson.trim().isEmpty()) return "{}";
                String trimmed = keysJson.trim();
                if (trimmed.startsWith("[")) {
                    JSONArray arr = new JSONArray(trimmed);
                    for (int i = 0; i < arr.length(); i++) {
                        String k = arr.optString(i, null);
                        if (k != null && extPrefs.contains(k)) {
                            putStoredJsonValue(out, k, extPrefs.getString(k, null));
                        }
                    }
                } else if (trimmed.startsWith("{")) {
                    JSONObject req = new JSONObject(trimmed);
                    if (req.length() == 0) {
                        for (java.util.Map.Entry<String, ?> entry : extPrefs.getAll().entrySet()) {
                            Object raw = entry.getValue();
                            if (raw instanceof String) {
                                putStoredJsonValue(out, entry.getKey(), (String) raw);
                            }
                        }
                    } else {
                        Iterator<String> keys = req.keys();
                        while (keys.hasNext()) {
                            String k = keys.next();
                            if (extPrefs.contains(k)) {
                                putStoredJsonValue(out, k, extPrefs.getString(k, null));
                            } else if (!req.isNull(k)) {
                                out.put(k, req.get(k));
                            } else {
                                out.put(k, JSONObject.NULL);
                            }
                        }
                    }
                }
            } catch (Exception ignored) { }
            return out.toString();
        }

        @JavascriptInterface
        public void storageSet(String itemsJson) {
            if (!isTrustedBridgeOrigin() || itemsJson == null) return;
            try {
                JSONObject obj = new JSONObject(itemsJson);
                SharedPreferences.Editor ed = extPrefs.edit();
                Iterator<String> keys = obj.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    Object val = obj.get(k);
                    if (val == JSONObject.NULL) {
                        ed.remove(k);
                    } else if (val instanceof JSONObject || val instanceof JSONArray || val instanceof Boolean || val instanceof Number) {
                        ed.putString(k, val.toString());
                    } else {
                        ed.putString(k, JSONObject.quote(String.valueOf(val)));
                    }
                }
                ed.apply();
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void storageRemove(String keysJson) {
            if (!isTrustedBridgeOrigin() || keysJson == null) return;
            try {
                JSONArray arr = new JSONArray(keysJson);
                SharedPreferences.Editor ed = extPrefs.edit();
                for (int i = 0; i < arr.length(); i++) {
                    String k = arr.optString(i, null);
                    if (k != null) ed.remove(k);
                }
                ed.apply();
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void fetchApprovedPage(final String url, final String reqId) {
            if (!isTrustedBridgeOrigin()) {
                deliverFetch(reqId, false, 403, "", "Origin rejected");
                return;
            }
            if (!isAllowedExtensionFetchUrl(url)) {
                deliverFetch(reqId, false, 403, "", "URL not on approved list");
                return;
            }
            netExecutor.execute(() -> {
                HttpURLConnection conn = null;
                try {
                    conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(25000);
                    conn.setInstanceFollowRedirects(false);
                    conn.setRequestMethod("GET");
                    conn.setRequestProperty("User-Agent", desktopMode ? desktopUserAgent : mobileUserAgent);
                    int status = conn.getResponseCode();
                    InputStream is = status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream();
                    StringBuilder sb = new StringBuilder();
                    if (is != null) {
                        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                            String line;
                            while ((line = br.readLine()) != null) {
                                sb.append(line).append('\n');
                            }
                        }
                    }
                    if (status >= 200 && status < 300) {
                        deliverFetch(reqId, true, status, sb.toString(), "");
                    } else {
                        deliverFetch(reqId, false, status, "", "HTTP " + status);
                    }
                } catch (Exception e) {
                    deliverFetch(reqId, false, 0, "", e.getMessage() != null ? e.getMessage() : "Fetch error");
                } finally {
                    if (conn != null) conn.disconnect();
                }
            });
        }

        private void putStoredJsonValue(JSONObject out, String key, String rawJson) {
            if (rawJson == null) return;
            try {
                if (rawJson.startsWith("{")) {
                    out.put(key, new JSONObject(rawJson));
                } else if (rawJson.startsWith("[")) {
                    out.put(key, new JSONArray(rawJson));
                } else if ("true".equals(rawJson)) {
                    out.put(key, true);
                } else if ("false".equals(rawJson)) {
                    out.put(key, false);
                } else if (rawJson.startsWith("\"") && rawJson.endsWith("\"")) {
                    out.put(key, new JSONArray("[" + rawJson + "]").getString(0));
                } else {
                    try {
                        out.put(key, Long.parseLong(rawJson));
                    } catch (NumberFormatException n1) {
                        try {
                            out.put(key, Double.parseDouble(rawJson));
                        } catch (NumberFormatException n2) {
                            out.put(key, rawJson);
                        }
                    }
                }
            } catch (Exception ignored) { }
        }

        private void deliverFetch(final String reqId, final boolean ok, final int status, final String text, final String errMsg) {
            mainHandler.post(() -> {
                if (webView == null || !isAgarioHost(webView.getUrl())) return;
                String call = "window.__lmxResolveFetch&&window.__lmxResolveFetch("
                        + JSONObject.quote(reqId) + ","
                        + (ok ? "true" : "false") + ","
                        + status + ","
                        + JSONObject.quote(text != null ? text : "") + ","
                        + JSONObject.quote(errMsg != null ? errMsg : "") + ");";
                webView.evaluateJavascript(call, null);
            });
        }
    }
}
