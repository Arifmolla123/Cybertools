package com.arif.cybertools;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ActivityNotFoundException;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Base64;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import com.getcapacitor.BridgeActivity;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.content.FileProvider;
import com.getcapacitor.BridgeWebViewClient;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Cyber Tools app shell.
 *
 * The bundled www/index.html IS the app (full screen, no website iframe).
 * Tool pages open in this same WebView, so the native bridges below
 * (camera permission, clipboard, downloads, file upload) apply to them.
 * Android Back returns to the app home screen.
 */
public class MainActivity extends BridgeActivity {

    private static final int REQ_PERMISSIONS = 1001;
    private static final int REQ_FILE_CHOOSER = 1002;

    private WebView webView;
    private PermissionRequest pendingPermissionRequest;
    private ValueCallback<Uri[]> filePathCallback;
    private long lastBackPress = 0;
    private long updateDownloadId = -1;
    private BroadcastReceiver updateReceiver;
    private String pendingOpenPage = null;
    private final Handler injectHandler = new Handler(Looper.getMainLooper());
    private final Runnable injectLoop = new Runnable() {
        @Override public void run() {
            try {
                if (webView != null) injectWebScripts(webView);
            } catch (Exception ignored) {}
            injectHandler.postDelayed(this, 1500);
        }
    };

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    public void onCreate(Bundle savedInstanceState) {
        // Light theme BEFORE super: the app UI is the web page (unchanged),
        // but Android's floating text-selection / paste toolbar takes its
        // colours from the activity theme. With the dark theme it rendered
        // as a black box with black, unreadable Paste/Copy text. A light
        // AppCompat theme makes that toolbar white with dark text/icons.
        try {
            // Force LIGHT mode: Capacitor's splash theme is DayNight, so on
            // phones in dark mode the paste/copy floating toolbar rendered
            // black (and dark-tinted icons were black-on-black). Night mode
            // OFF + light theme makes that toolbar white, text/icons dark,
            // in every page and every bundled tool.
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
            // Use OUR theme (styles.xml), not the stock AppCompat one:
            // the stock theme discards our light alert-dialog / popup /
            // paste-toolbar styles, which is why native dialogs and the
            // paste menu still rendered black-on-black.
            setTheme(R.style.AppTheme_NoActionBar);
        } catch (Exception ignored) {
        }
        super.onCreate(savedInstanceState);
        handleNotificationIntent(getIntent());

        // Black background so there is never a white flash.
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        if (this.getBridge() != null && this.getBridge().getWebView() != null) {
            this.getBridge().getWebView().setBackgroundColor(Color.BLACK);
        }
        hideSystemUI();
        requestRuntimePermissions();
        // Background notification check (app closed/background): about
        // every 15 minutes the phone checks Firebase for new tools,
        // announcements and app updates and posts a system notification.
        NotificationCheckReceiver.schedule(this);

        this.bridge.getWebView().post(new Runnable() {
            @Override
            public void run() {
                setupWebView();
            }
        });
    }

    /* ---------------- Full screen ---------------- */

    private void hideSystemUI() {
        try {
            Window window = getWindow();
            // True full screen: draw behind status/navigation bars, no
            // reserved black strip or divider line at the top.
            window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            window.clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
            window.setStatusBarColor(Color.BLACK);
            window.setNavigationBarColor(Color.BLACK);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                WindowManager.LayoutParams lp = window.getAttributes();
                lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                window.setAttributes(lp);
            }
            View decorView = window.getDecorView();
            decorView.setPadding(0, 0, 0, 0);
            decorView.setFitsSystemWindows(false);
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false);
                WindowInsetsController c = window.getInsetsController();
                if (c != null) {
                    c.hide(WindowInsets.Type.statusBars()
                        | WindowInsets.Type.navigationBars());
                    c.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            }
            decorView.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN);
            decorView.setOnSystemUiVisibilityChangeListener(
                new View.OnSystemUiVisibilityChangeListener() {
                    @Override public void onSystemUiVisibilityChange(int v) {
                        if ((v & View.SYSTEM_UI_FLAG_FULLSCREEN) == 0) {
                            decorView.postDelayed(new Runnable() {
                                @Override public void run() { hideSystemUI(); }
                            }, 300);
                        }
                    }
                });
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        hideSystemUI();
        injectHandler.removeCallbacks(injectLoop);
        injectHandler.postDelayed(injectLoop, 400);
    }

    @Override
    public void onPause() {
        injectHandler.removeCallbacks(injectLoop);
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUI();
    }

    /* Chat system notifications carry ct_open_page=chat.html so tapping
       one opens the chat, not just the app home. */
    @Override
    public void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleNotificationIntent(intent);
    }

    private void handleNotificationIntent(Intent intent) {
        try {
            if (intent == null) return;
            String page = intent.getStringExtra("ct_open_page");
            if ("chat.html".equals(page)) {
                pendingOpenPage = page;
                intent.removeExtra("ct_open_page");
                navigatePendingPage();
            }
        } catch (Exception ignored) {
        }
    }

    private void navigatePendingPage() {
        try {
            if (pendingOpenPage == null) return;
            WebView view = webView;
            if (view == null && this.bridge != null) view = this.bridge.getWebView();
            if (view == null) return;
            String current = view.getUrl();
            if (current != null && current.endsWith("/" + pendingOpenPage)) {
                pendingOpenPage = null;
                return;
            }
            if (current == null || current.isEmpty()) return; /* wait for first load */
            Uri uri = Uri.parse(current);
            if (uri.getScheme() == null || uri.getAuthority() == null) return;
            String target = uri.getScheme() + "://" + uri.getAuthority()
                + "/" + pendingOpenPage;
            pendingOpenPage = null;
            view.loadUrl(target);
        } catch (Exception ignored) {
        }
    }

    /* ------------- Text selection / paste toolbar ------------- */

    // Long-press in an input shows Android's floating toolbar
    // (Paste / Copy / Select all). Keep it fully enabled and readable:
    // light toolbar from the theme above, plus dark-tinted icons here
    // so nothing renders black-on-black.
    @Override
    public ActionMode onWindowStartingActionMode(ActionMode.Callback callback, int type) {
        // Suppress native selection toolbar; injected white bar replaces it.
        // Some WebViews bypass this, so onActionModeStarted also recolors
        // any native toolbar that still appears (fallback, never black).
        return null;
    }

    @Override
    public ActionMode startActionMode(ActionMode.Callback callback) {
        return null;
    }

    @Override
    public ActionMode startActionMode(ActionMode.Callback callback, int type) {
        return null;
    }

    @Override
    public void onActionModeStarted(ActionMode mode) {
        super.onActionModeStarted(mode);
        try {
            Menu menu = mode.getMenu();
            if (menu != null) {
                for (int i = 0; i < menu.size(); i++) {
                    MenuItem item = menu.getItem(i);
                    Drawable icon = item.getIcon();
                    if (icon != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        Drawable tinted = icon.mutate();
                        tinted.setTint(Color.parseColor("#111111"));
                        item.setIcon(tinted);
                    }
                }
            }
        } catch (Exception ignored) {}
        // Fallback recolor: find toolbar/action-mode views in decor and
        // force white background + dark text/icons, repeated because the
        // floating toolbar is added after this callback on some phones.
        final View decor = getWindow().getDecorView();
        for (int delay : new int[]{0, 50, 150, 350}) {
            decor.postDelayed(new Runnable() {
                @Override public void run() { recolorActionModeViews(decor); }
            }, delay);
        }
    }

    private void recolorActionModeViews(View view) {
        try {
            if (view == null) return;
            String cls = view.getClass().getName().toLowerCase(Locale.US);
            if (cls.contains("toolbar") || cls.contains("actionmode")
                    || cls.contains("actionbar") || cls.contains("floating")) {
                view.setBackgroundColor(Color.WHITE);
            }
            if (view instanceof TextView) {
                ((TextView) view).setTextColor(Color.parseColor("#111111"));
            }
            if (view instanceof ImageView && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                ((ImageView) view).setColorFilter(Color.parseColor("#111111"));
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    recolorActionModeViews(group.getChildAt(i));
                }
            }
        } catch (Exception ignored) {}
    }

    /* ---------------- Runtime permissions (camera / mic) ---------------- */

    private void requestRuntimePermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        List<String> needed = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA);
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!needed.isEmpty()) {
            requestPermissions(needed.toArray(new String[0]), REQ_PERMISSIONS);
        }
    }

    private boolean hasCameraPermission() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M
            || checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMISSIONS && pendingPermissionRequest != null) {
            // Grant the web page whatever it asked for; Android itself
            // still enforces the runtime permission the user just chose.
            try {
                pendingPermissionRequest.grant(pendingPermissionRequest.getResources());
            } catch (Exception ignored) {
            }
            pendingPermissionRequest = null;
        }
    }

    /* ---------------- WebView setup ---------------- */

    private void setupWebView() {
        webView = this.bridge.getWebView();
        if (webView == null) return;

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        settings.setSupportMultipleWindows(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);

        navigatePendingPage();

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        // Native bridges available to every page in this WebView.
        webView.addJavascriptInterface(new NativeDownloadBridge(this, webView), "AndroidDownload");
        webView.addJavascriptInterface(new ClipboardBridge(this), "AndroidClipboard");
        webView.addJavascriptInterface(new NotifyBridge(this), "AndroidNotify");
        webView.addJavascriptInterface(new ExternalLinkBridge(this), "AndroidExternal");
        webView.addJavascriptInterface(new ShareBridge(), "AndroidShare");
        createNotificationChannel();

        webView.setWebChromeClient(new WebChromeClient() {

            // Camera / microphone for getUserMedia() tool pages.
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (hasCameraPermission()) {
                            request.grant(request.getResources());
                        } else {
                            // Ask Android first, then grant the page request.
                            pendingPermissionRequest = request;
                            requestRuntimePermissions();
                        }
                    }
                });
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
                if (pendingPermissionRequest == request) pendingPermissionRequest = null;
            }

            // target="_blank" / window.open(): social & payment links go
            // to the real WhatsApp/YouTube/payment app; internal pages
            // stay in this WebView.
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog,
                    boolean isUserGesture, android.os.Message resultMsg) {
                WebView popup = new WebView(MainActivity.this);
                popup.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                        Uri uri = req.getUrl();
                        if (isExternalUri(uri)) {
                            openExternalUri(uri);
                        } else if (webView != null) {
                            webView.loadUrl(uri.toString());
                        }
                        return true;
                    }
                });
                WebView.WebViewTransport transport =
                    (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(popup);
                resultMsg.sendToTarget();
                return true;
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String origin,
                    GeolocationPermissions.Callback callback) {
                callback.invoke(origin, true, false);
            }

            // File upload (<input type="file">) inside tool pages.
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                    FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                Intent intent;
                try {
                    intent = params.createIntent();
                } catch (Exception e) {
                    intent = new Intent(Intent.ACTION_GET_CONTENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                }
                try {
                    startActivityForResult(intent, REQ_FILE_CHOOSER);
                } catch (Exception e) {
                    filePathCallback = null;
                    Toast.makeText(MainActivity.this, "No file app found", Toast.LENGTH_LONG).show();
                    return false;
                }
                return true;
            }
        });

        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition,
                    String mimetype, long contentLength) {
                try {
                    if (url.startsWith("data:")) {
                        handleDataUrl(url, null);
                    } else if (url.startsWith("blob:")) {
                        convertBlobAndDownload(url, null);
                    } else {
                        handleHttpDownload(url, userAgent, contentDisposition, mimetype, null);
                    }
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Download failed: " + e.getMessage(),
                        Toast.LENGTH_LONG).show();
                }
            }
        });

        webView.setHapticFeedbackEnabled(false);

        webView.setWebViewClient(new BridgeWebViewClient(bridge) {
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                view.postDelayed(new Runnable() {
                    @Override public void run() { injectWebScripts(view); }
                }, 600);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                injectWebScripts(view);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                injectWebScripts(view);
                if (pendingOpenPage != null) {
                    if (url != null && url.endsWith("/" + pendingOpenPage)) {
                        pendingOpenPage = null;
                    } else {
                        navigatePendingPage();
                    }
                }
            }

            // Internal pages/tools/Firebase stay inside the app.
            // WhatsApp, YouTube, social and payment links open in
            // their real app (or the browser as fallback).
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (isExternalUri(uri)) {
                    openExternalUri(uri);
                    return true;
                }
                return super.shouldOverrideUrlLoading(view, request);
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE_CHOOSER) {
            Uri[] results = null;
            if (resultCode == Activity.RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int count = data.getClipData().getItemCount();
                    results = new Uri[count];
                    for (int i = 0; i < count; i++) {
                        results[i] = data.getClipData().getItemAt(i).getUri();
                    }
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            if (filePathCallback != null) {
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            }
        }
    }

    /* ---------------- JS helpers injected into every page ---------------- */

    private void injectWebScripts(WebView view) {
        String js = "(function() {"
            + "  var __ctBase = !!window.__cyberToolsInjected;"
            + "  window.__cyberToolsInjected = true;"
            + "  if (!__ctBase) {"
            // Selection: inputs must stay long-press selectable/pasteable,
            // with a visible selection highlight. Native context menu is
            // suppressed below; our own white paste bar replaces it.
            + "  try { var st = document.createElement('style');"
            + "    st.textContent = 'input,textarea,[contenteditable]{-webkit-user-select:text !important;user-select:text !important;}'"
            + "      + '*::selection{background:#00c853 !important;color:#000 !important;}'"
            + "      + 'input::selection,textarea::selection,[contenteditable]::selection{background:#00c853 !important;color:#000 !important;}'"
            + "      + 'input,textarea{caret-color:#00c853 !important;}'"
            // Native <select> dialog rendered black with invisible options:
            // force light colour scheme + white options in every page/tool.
            + "      + 'select{color-scheme:light !important;}'"
            + "      + 'select option{background:#ffffff !important;color:#000000 !important;}'"
            + "      + 'html{-webkit-tap-highlight-color:transparent;}';"
            + "    (document.head || document.documentElement).appendChild(st); } catch(e) {}"
            // Clipboard: route navigator.clipboard to the native bridge.
            + "  if (typeof window.AndroidClipboard !== 'undefined') {"
            + "    var clip = {"
            + "      readText: function() { return Promise.resolve(window.AndroidClipboard.paste()); },"
            + "      writeText: function(text) { window.AndroidClipboard.copy(String(text)); return Promise.resolve(); }"
            + "    };"
            + "    try { Object.defineProperty(navigator, 'clipboard',"
            + "      { value: clip, configurable: true, writable: true }); }"
            + "    catch(e) { try { navigator.clipboard = clip; } catch(e2) {} }"
            + "  }"
            // Downloads: data:/blob: links go to the native bridge.
            + "  if (typeof window.AndroidDownload !== 'undefined' || typeof window.AndroidExternal !== 'undefined') {"
            + "    document.addEventListener('click', function(e) {"
            + "      var a = e.target.closest ? e.target.closest('a') : null;"
            + "      if (!a || !a.href) return;"
            + "      var extHosts=['wa.me','whatsapp.com','youtube.com','youtu.be','t.me','telegram.me','facebook.com','fb.com','instagram.com','paypal.com','paypal.me','razorpay.com','stripe.com','pay.google.com','phonepe.com','paytm.com'];"
            + "      var isExt=a.hasAttribute('data-external')||/^(upi|whatsapp|tg|tel|mailto|sms|intent|market):/i.test(a.href);"
            + "      if(!isExt){try{var h=new URL(a.href).hostname.toLowerCase();for(var i=0;i<extHosts.length;i++){if(h===extHosts[i]||h.endsWith('.'+extHosts[i])){isExt=true;break;}}}catch(err){}}"
            + "      if (isExt && typeof window.AndroidExternal !== 'undefined') {"
            + "        e.preventDefault(); window.AndroidExternal.open(a.href); return;"
            + "      }"
            + "      if (a.target === '_blank') a.target = '_self';"
            + "      if (a.href.startsWith('data:') || a.href.startsWith('blob:')) {"
            + "        e.preventDefault();"
            + "        if (typeof window.AndroidDownload !== 'undefined') window.AndroidDownload.download(a.href, a.download || 'cybertools-download');"
            + "      }"
            + "    }, true);"
            + "  }"
            + "  }"
            // Custom dialog safety net: window.alert in any page/tool
            // shows a readable dark card (white text, green OK), never
            // the black native alert box. confirm/prompt are not
            // overridden (they must block); app code uses ctConfirm/ctPrompt.
            + "(function () {"
            + "  if (window.__ctDialog) return;"
            + "  window.__ctDialog = true;"
            + "  var queue = [], open = false;"
            + ""
            + "  function ensureStyle() {"
            + "    if (document.getElementById(\"ct-dlg-style\")) return;"
            + "    var st = document.createElement(\"style\");"
            + "    st.id = \"ct-dlg-style\";"
            + "    st.textContent ="
            + "      \".ct-dlg-ov{position:fixed;inset:0;background:rgba(0,0,0,.78);z-index:2147483647;display:flex;align-items:center;justify-content:center;padding:20px;box-sizing:border-box;font-family:system-ui,-apple-system,'Segoe UI',Roboto,sans-serif}\" +"
            + "      \".ct-dlg-card{background:#141414;border:1px solid #00ff41;border-radius:18px;box-shadow:0 0 28px rgba(0,255,65,.35);width:100%;max-width:360px;padding:22px 20px;box-sizing:border-box;color:#fff}\" +"
            + "      \".ct-dlg-msg{color:#fff;font-size:1rem;line-height:1.55;white-space:pre-wrap;word-break:break-word;margin:0 0 18px}\" +"
            + "      \".ct-dlg-in{width:100%;box-sizing:border-box;background:#000;border:1px solid #00ff41;border-radius:10px;color:#fff;font-size:1rem;padding:11px 12px;outline:none;margin:0 0 18px;caret-color:#00ff41}\" +"
            + "      \".ct-dlg-btns{display:flex;gap:10px;justify-content:flex-end}\" +"
            + "      \".ct-dlg-btn{border:none;border-radius:12px;padding:12px 26px;font-size:.95rem;font-weight:700;cursor:pointer}\" +"
            + "      \".ct-dlg-ok{background:#00ff41;color:#000}\" +"
            + "      \".ct-dlg-cancel{background:#2a2a2a;color:#fff;border:1px solid #444}\";"
            + "    (document.head || document.documentElement).appendChild(st);"
            + "  }"
            + ""
            + "  function show(job) {"
            + "    open = true;"
            + "    ensureStyle();"
            + "    var ov = document.createElement(\"div\");"
            + "    ov.className = \"ct-dlg-ov\";"
            + "    var card = document.createElement(\"div\");"
            + "    card.className = \"ct-dlg-card\";"
            + "    var msg = document.createElement(\"p\");"
            + "    msg.className = \"ct-dlg-msg\";"
            + "    msg.textContent = job.message == null ? \"\" : String(job.message);"
            + "    card.appendChild(msg);"
            + "    var input = null;"
            + "    if (job.type === \"prompt\") {"
            + "      input = document.createElement(\"input\");"
            + "      input.className = \"ct-dlg-in\";"
            + "      input.type = \"text\";"
            + "      input.value = job.def == null ? \"\" : String(job.def);"
            + "      card.appendChild(input);"
            + "    }"
            + "    var btns = document.createElement(\"div\");"
            + "    btns.className = \"ct-dlg-btns\";"
            + "    function finish(val) {"
            + "      ov.remove();"
            + "      open = false;"
            + "      job.resolve(val);"
            + "      if (queue.length) show(queue.shift());"
            + "    }"
            + "    if (job.type !== \"alert\") {"
            + "      var cancel = document.createElement(\"button\");"
            + "      cancel.className = \"ct-dlg-btn ct-dlg-cancel\";"
            + "      cancel.textContent = \"Cancel\";"
            + "      cancel.onclick = function () { finish(job.type === \"prompt\" ? null : false); };"
            + "      btns.appendChild(cancel);"
            + "    }"
            + "    var ok = document.createElement(\"button\");"
            + "    ok.className = \"ct-dlg-btn ct-dlg-ok\";"
            + "    ok.textContent = \"OK\";"
            + "    ok.onclick = function () {"
            + "      finish(job.type === \"prompt\" ? input.value : true);"
            + "    };"
            + "    btns.appendChild(ok);"
            + "    card.appendChild(btns);"
            + "    ov.appendChild(card);"
            + "    document.body.appendChild(ov);"
            + "    ov.addEventListener(\"keydown\", function (e) {"
            + "      if (e.key === \"Enter\") ok.click();"
            + "      if (e.key === \"Escape\" && job.type !== \"alert\") finish(job.type === \"prompt\" ? null : false);"
            + "    });"
            + "    setTimeout(function () { (input || ok).focus(); if (input) input.select(); }, 30);"
            + "  }"
            + ""
            + "  function enqueue(type, message, def) {"
            + "    return new Promise(function (resolve) {"
            + "      var job = { type: type, message: message, def: def, resolve: resolve };"
            + "      function start() { if (open) queue.push(job); else show(job); }"
            + "      if (document.body) start();"
            + "      else document.addEventListener(\"DOMContentLoaded\", start);"
            + "    });"
            + "  }"
            + ""
            + "  window.ctAlert = function (message) { return enqueue(\"alert\", message); };"
            + "  window.ctConfirm = function (message) { return enqueue(\"confirm\", message); };"
            + "  window.ctPrompt = function (message, def) { return enqueue(\"prompt\", message, def); };"
            + "  /* Safety net: any leftover/native alert in any tool page shows the"
            + "     readable custom dialog instead of the black native box. */"
            + "  window.alert = function (message) { return window.ctAlert(message); };"
            + "})();"
            + ""
            + "(function () {"
            + "  if (window.__ctPasteBar) return;"
            + "  window.__ctPasteBar = true;"
            + "  var bar = null, target = null, hideTimer = null;"
            + "  var pressTimer = null, pressX = 0, pressY = 0, pressTarget = null, pressFired = false;"
            + ""
            + "  function isEditable(el) {"
            + "    if (!el) return false;"
            + "    if (el.isContentEditable) return true;"
            + "    var t = (el.tagName || '').toLowerCase();"
            + "    if (t === 'textarea') return !el.readOnly && !el.disabled;"
            + "    if (t === 'input') {"
            + "      var type = (el.type || 'text').toLowerCase();"
            + "      return ['text','search','url','tel','email','password','number',''].indexOf(type) !== -1 && !el.readOnly && !el.disabled;"
            + "    }"
            + "    return false;"
            + "  }"
            + "  function fieldSelection(el) {"
            + "    try {"
            + "      if (el && typeof el.selectionStart === 'number' && typeof el.selectionEnd === 'number')"
            + "        return el.value.substring(el.selectionStart, el.selectionEnd);"
            + "    } catch (e) {}"
            + "    return '';"
            + "  }"
            + "  function selectedText() {"
            + "    var s = fieldSelection(target);"
            + "    if (s) return s;"
            + "    try { return String(window.getSelection() || ''); } catch (e) { return ''; }"
            + "  }"
            + "  function ensureBar() {"
            + "    if (bar) return bar;"
            + "    var st = document.createElement('style');"
            + "    st.textContent ="
            + "      '*{-webkit-touch-callout:none !important;}' +"
            + "      '#ct-pastebar{position:fixed;z-index:2147483647;display:none;background:#ffffff;color:#111111;' +"
            + "      'border:2px solid #00c853;border-radius:14px;box-shadow:0 8px 28px rgba(0,0,0,.45);' +"
            + "      'padding:6px;gap:4px;font-family:system-ui,-apple-system,Roboto,sans-serif;}' +"
            + "      '#ct-pastebar button{background:#ffffff;color:#111111;border:none;border-radius:9px;' +"
            + "      'padding:10px 13px;font-size:15px;font-weight:700;cursor:pointer;}' +"
            + "      '#ct-pastebar button:active{background:#c8f7d4;}' +"
            + "      '#ct-pastebar button:disabled{color:#aaaaaa;}';"
            + "    (document.head || document.documentElement).appendChild(st);"
            + "    bar = document.createElement('div');"
            + "    bar.id = 'ct-pastebar';"
            + "    ['Paste','Copy','Cut','Select All'].forEach(function (label) {"
            + "      var b = document.createElement('button');"
            + "      b.type = 'button';"
            + "      b.textContent = label;"
            + "      b.setAttribute('data-act', label);"
            + "      var lastTap = 0;"
            + "      function fire(e) {"
            + "        e.preventDefault(); e.stopPropagation();"
            + "        var now = Date.now(); if (now - lastTap < 500) return; lastTap = now;"
            + "        if (b.disabled) return;"
            + "        doAction(label);"
            + "      }"
            + "      b.addEventListener('touchstart', function (e) { e.stopPropagation(); }, { passive: true });"
            + "      b.addEventListener('touchend', fire, { passive: false });"
            + "      b.addEventListener('mousedown', function (e) { e.preventDefault(); });"
            + "      b.addEventListener('click', fire);"
            + "      bar.appendChild(b);"
            + "    });"
            + "    document.body.appendChild(bar);"
            + "    return bar;"
            + "  }"
            + "  function refreshButtons() {"
            + "    var sel = selectedText();"
            + "    var ed = isEditable(target);"
            + "    bar.querySelectorAll('button').forEach(function (b) {"
            + "      var a = b.getAttribute('data-act');"
            + "      b.disabled = (a === 'Paste' && !ed) || (a === 'Copy' && !sel) || (a === 'Cut' && !(ed && sel));"
            + "    });"
            + "  }"
            + "  function show(x, y, el) {"
            + "    if (!document.body) return;"
            + "    target = el || document.activeElement;"
            + "    ensureBar();"
            + "    refreshButtons();"
            + "    bar.style.display = 'flex';"
            + "    var w = bar.offsetWidth || 320, h = bar.offsetHeight || 52;"
            + "    var left = Math.max(8, Math.min(x - w / 2, window.innerWidth - w - 8));"
            + "    var top = y - h - 18;"
            + "    if (top < 8) top = Math.min(y + 24, window.innerHeight - h - 8);"
            + "    bar.style.left = left + 'px';"
            + "    bar.style.top = top + 'px';"
            + "    clearTimeout(hideTimer);"
            + "    hideTimer = setTimeout(hide, 6000);"
            + "  }"
            + "  function hide() { if (bar) bar.style.display = 'none'; }"
            + "  function toastBar(msg) {"
            + "    var t = document.getElementById('ct-paste-toast');"
            + "    if (!t) { t = document.createElement('div'); t.id = 'ct-paste-toast';"
            + "      t.style.cssText = 'position:fixed;left:50%;bottom:90px;transform:translateX(-50%);z-index:2147483647;background:#ffffff;color:#111;border:2px solid #00c853;border-radius:12px;padding:10px 18px;font:700 14px system-ui,sans-serif;box-shadow:0 8px 24px rgba(0,0,0,.4);display:none;';"
            + "      document.body.appendChild(t); }"
            + "    t.textContent = msg; t.style.display = 'block';"
            + "    clearTimeout(t._h); t._h = setTimeout(function(){ t.style.display='none'; }, 1600);"
            + "  }"
            + "  function insertText(text) {"
            + "    var el = target;"
            + "    if (!isEditable(el)) return;"
            + "    el.focus();"
            + "    if (el.isContentEditable) {"
            + "      document.execCommand('insertText', false, text);"
            + "    } else {"
            + "      var s = el.selectionStart, e = el.selectionEnd;"
            + "      if (typeof s !== 'number') { s = e = el.value.length; }"
            + "      el.value = el.value.substring(0, s) + text + el.value.substring(e);"
            + "      try { el.setSelectionRange(s + text.length, s + text.length); } catch (err) {}"
            + "      el.dispatchEvent(new Event('input', { bubbles: true }));"
            + "      el.dispatchEvent(new Event('change', { bubbles: true }));"
            + "    }"
            + "  }"
            + "  function deleteSelection() {"
            + "    var el = target;"
            + "    if (!isEditable(el)) return;"
            + "    el.focus();"
            + "    if (el.isContentEditable) { document.execCommand('delete'); return; }"
            + "    var s = el.selectionStart, e = el.selectionEnd;"
            + "    if (typeof s === 'number' && e > s) {"
            + "      el.value = el.value.substring(0, s) + el.value.substring(e);"
            + "      try { el.setSelectionRange(s, s); } catch (err) {}"
            + "      el.dispatchEvent(new Event('input', { bubbles: true }));"
            + "      el.dispatchEvent(new Event('change', { bubbles: true }));"
            + "    }"
            + "  }"
            + "  function doAction(act) {"
            + "    if (act === 'Paste') {"
            + "      var done = function (text) { if (text) { insertText(String(text)); toastBar('Pasted'); } else toastBar('Nothing copied yet'); hide(); };"
            + "      if (navigator.clipboard && navigator.clipboard.readText) {"
            + "        navigator.clipboard.readText().then(done).catch(function () {"
            + "          if (target) target.focus();"
            + "          try { document.execCommand('paste'); } catch (e) {}"
            + "          hide();"
            + "        });"
            + "      } else {"
            + "        if (target) target.focus();"
            + "        try { document.execCommand('paste'); } catch (e) {}"
            + "        hide();"
            + "      }"
            + "    } else if (act === 'Copy') {"
            + "      var text = selectedText();"
            + "      if (text && navigator.clipboard && navigator.clipboard.writeText) { navigator.clipboard.writeText(text); toastBar('Copied'); }"
            + "      else { try { document.execCommand('copy'); } catch (e) {} }"
            + "      hide();"
            + "    } else if (act === 'Cut') {"
            + "      var t2 = selectedText();"
            + "      if (t2 && navigator.clipboard && navigator.clipboard.writeText) { navigator.clipboard.writeText(t2); toastBar('Cut'); }"
            + "      deleteSelection();"
            + "      hide();"
            + "    } else if (act === 'Select All') {"
            + "      var el = target;"
            + "      if (el && typeof el.select === 'function') { el.focus(); el.select(); }"
            + "      else if (el && el.isContentEditable) {"
            + "        var r = document.createRange(); r.selectNodeContents(el);"
            + "        var sel = window.getSelection(); sel.removeAllRanges(); sel.addRange(r);"
            + "      }"
            + "      refreshButtons();"
            + "      clearTimeout(hideTimer);"
            + "      hideTimer = setTimeout(hide, 6000);"
            + "    }"
            + "  }"
            + "  /* native menu suppressed */"
            + "  document.addEventListener('contextmenu', function (e) {"
            + "    var el = e.target.closest ? e.target.closest('input,textarea,[contenteditable]') : null;"
            + "    var sel = '';"
            + "    try { sel = String(window.getSelection() || ''); } catch (err) {}"
            + "    if (el || sel) {"
            + "      e.preventDefault();"
            + "      show(e.clientX || window.innerWidth / 2, e.clientY || 120, el || document.activeElement);"
            + "    }"
            + "  }, true);"
            + "  /* long-press */"
            + "  document.addEventListener('touchstart', function (e) {"
            + "    if (bar && bar.contains(e.target)) return;"
            + "    var t = e.touches && e.touches[0];"
            + "    if (!t) return;"
            + "    pressX = t.clientX; pressY = t.clientY; pressFired = false;"
            + "    pressTarget = e.target.closest ? e.target.closest('input,textarea,[contenteditable]') : null;"
            + "    clearTimeout(pressTimer);"
            + "    if (pressTarget) {"
            + "      pressTimer = setTimeout(function () {"
            + "        pressFired = true;"
            + "        show(pressX, pressY, pressTarget);"
            + "      }, 350);"
            + "    }"
            + "  }, { passive: true, capture: true });"
            + "  document.addEventListener('touchmove', function () { clearTimeout(pressTimer); }, { passive: true, capture: true });"
            + "  document.addEventListener('touchend', function (e) {"
            + "    clearTimeout(pressTimer);"
            + "    if (pressFired) { e.preventDefault(); pressFired = false; }"
            + "  }, { passive: false, capture: true });"
            + "  document.addEventListener('touchstart', function (e) {"
            + "    if (bar && bar.style.display !== 'none' && !bar.contains(e.target)) hide();"
            + "  }, { passive: true });"
            + "  window.addEventListener('scroll', hide, { passive: true, capture: true });"
            + "  window.addEventListener('resize', hide);"
            + "  document.addEventListener('keydown', function (e) { if (e.key === 'Escape') hide(); });"
            + "})();"
            + "})();";
        view.evaluateJavascript(js, null);
    }

    /* ---------------- Downloads ---------------- */

    private String safeFileName(String name, String fallback) {
        if (name == null || name.trim().isEmpty()) return fallback;
        String clean = name.trim().replaceAll("[\\\\/:*?\"<>|]", "_");
        return clean.isEmpty() ? fallback : clean;
    }

    private void handleHttpDownload(String url, String userAgent, String contentDisposition,
            String mimetype, String preferredName) {
        try {
            String fileName = safeFileName(preferredName,
                URLUtil.guessFileName(url, contentDisposition, mimetype));
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            if (mimetype != null && !mimetype.isEmpty()) request.setMimeType(mimetype);
            if (userAgent != null && !userAgent.isEmpty()) {
                request.addRequestHeader("User-Agent", userAgent);
            }
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) request.addRequestHeader("Cookie", cookie);
            request.setDescription("Downloading...");
            request.setTitle(fileName);
            request.setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);

            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm != null) {
                dm.enqueue(request);
                Toast.makeText(this, "Downloading: " + fileName, Toast.LENGTH_SHORT).show();
                notifyJS("onNativeDownloadComplete", fileName);
            }
        } catch (Exception e) {
            Toast.makeText(this, "Download failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            notifyJS("onNativeDownloadError", String.valueOf(e.getMessage()));
        }
    }

    private void handleDataUrl(String dataUrl, String preferredName) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    int comma = dataUrl.indexOf(',');
                    if (comma < 0) throw new IllegalArgumentException("Bad data URL");
                    String meta = dataUrl.substring(0, comma);
                    String payload = dataUrl.substring(comma + 1);

                    String mime = "application/octet-stream";
                    if (meta.startsWith("data:") && meta.length() > 5) {
                        String type = meta.substring(5).split(";")[0].trim();
                        if (!type.isEmpty()) mime = type;
                    }
                    String ext = mime.contains("/") ? mime.split("/")[1] : "bin";
                    ext = ext.replaceAll("[^a-zA-Z0-9]", "");
                    if (ext.isEmpty()) ext = "bin";
                    String fileName = safeFileName(preferredName,
                        "cybertools-" + System.currentTimeMillis() + "." + ext);
                    if (!fileName.contains(".")) fileName = fileName + "." + ext;

                    byte[] bytes = meta.contains(";base64")
                        ? Base64.decode(payload, Base64.DEFAULT)
                        : Uri.decode(payload).getBytes("UTF-8");

                    saveToDownloads(fileName, mime, bytes);
                    final String savedName = fileName;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(MainActivity.this,
                                "Saved to Downloads: " + savedName, Toast.LENGTH_LONG).show();
                            notifyJS("onNativeDownloadComplete", savedName);
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(MainActivity.this,
                                "Save failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                            notifyJS("onNativeDownloadError", String.valueOf(e.getMessage()));
                        }
                    });
                }
            }
        }).start();
    }

    private void saveToDownloads(String fileName, String mime, byte[] bytes) throws Exception {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android 10+: write through MediaStore (no storage permission needed).
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
            values.put(MediaStore.Downloads.MIME_TYPE, mime);
            values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            Uri uri = getContentResolver().insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IllegalStateException("Could not create file");
            OutputStream out = getContentResolver().openOutputStream(uri);
            if (out == null) throw new IllegalStateException("Could not open file");
            out.write(bytes);
            out.close();
        } else {
            File dir = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS);
            if (!dir.exists()) dir.mkdirs();
            File outFile = new File(dir, fileName);
            FileOutputStream fos = new FileOutputStream(outFile);
            fos.write(bytes);
            fos.close();
            android.media.MediaScannerConnection.scanFile(this,
                new String[]{outFile.getAbsolutePath()}, new String[]{mime}, null);
        }
    }

    private void convertBlobAndDownload(final String blobUrl, final String preferredName) {
        final String safeName = safeFileName(preferredName, "cybertools-download.png")
            .replace("'", "\\'");
        final String js = "(function(){"
            + "fetch('" + blobUrl + "').then(function(r){return r.blob();}).then(function(b){"
            + "  var reader = new FileReader();"
            + "  reader.onloadend = function(){"
            + "    window.AndroidDownload.download(reader.result, '" + safeName + "');"
            + "  };"
            + "  reader.readAsDataURL(b);"
            + "}).catch(function(e){"
            + "  if (window.onNativeDownloadError) window.onNativeDownloadError(String(e));"
            + "});})();";
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (webView != null) webView.evaluateJavascript(js, null);
            }
        });
    }

    private void notifyJS(String method, String arg) {
        if (webView == null) return;
        final String safeArg = String.valueOf(arg).replace("\\", "\\\\").replace("'", "\\'");
        final String js = "if(typeof window." + method + " === 'function'){ window."
            + method + "('" + safeArg + "'); }";
        webView.post(new Runnable() {
            @Override
            public void run() {
                webView.evaluateJavascript(js, null);
            }
        });
    }

    /* ---------------- JS bridges ---------------- */


    /* ---------------- System notifications ---------------- */

    private static final String NOTIF_CHANNEL_ID = "cyber_tools";

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel channel = new NotificationChannel(
                NOTIF_CHANNEL_ID, "Cyber Tools", NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("New tools, VIP and app updates");
            channel.enableVibration(true);
            channel.setShowBadge(true);
            nm.createNotificationChannel(channel);
        } catch (Exception ignored) {
        }
    }

    public class NotifyBridge {
        private final Context context;
        NotifyBridge(Context context) { this.context = context; }

        private void putPref(String key, boolean value) {
            try {
                context.getSharedPreferences(NotificationCheckReceiver.PREFS,
                    Context.MODE_PRIVATE).edit().putBoolean(key, value).apply();
            } catch (Exception ignored) {}
        }

        /** General notifications switch, synced from the web UI so the
            background checker obeys it outside the app too. */
        @JavascriptInterface
        public void setGeneralEnabled(boolean on) {
            putPref("general_enabled", on);
            if (on) NotificationCheckReceiver.schedule(context);
        }

        @JavascriptInterface
        public void setChatEnabled(boolean on) {
            putPref("chat_enabled", on);
            if (on) NotificationCheckReceiver.schedule(context);
        }

        @JavascriptInterface
        public void setVipActive(boolean on) { putPref("vip_active", on); }

        @JavascriptInterface
        public void setVersionCode(int code) {
            try {
                context.getSharedPreferences(NotificationCheckReceiver.PREFS,
                    Context.MODE_PRIVATE).edit()
                    .putInt("app_version_code", code).apply();
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public void show(final String title, final String message, final String type) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        NotificationManager nm = (NotificationManager)
                            context.getSystemService(Context.NOTIFICATION_SERVICE);
                        if (nm == null) return;
                        Intent intent = new Intent(context, MainActivity.class);
                        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        boolean isChat = "chat".equals(type);
                        if (isChat) {
                            intent.putExtra("ct_open_page", "chat.html");
                            intent.setData(Uri.parse("cybertools://chat"));
                        }
                        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            piFlags |= PendingIntent.FLAG_IMMUTABLE;
                        }
                        PendingIntent pending = PendingIntent.getActivity(
                            context, isChat ? 7102 : 0, intent, piFlags);
                        boolean gold = "vip".equals(type) || "offer".equals(type);
                        int icon = context.getApplicationInfo().icon;
                        if (icon == 0) icon = android.R.drawable.ic_dialog_info;
                        Notification.Builder builder;
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            builder = new Notification.Builder(context, NOTIF_CHANNEL_ID);
                        } else {
                            builder = new Notification.Builder(context);
                        }
                        builder.setSmallIcon(icon)
                            .setContentTitle(title == null || title.isEmpty() ? "Cyber Tools" : title)
                            .setContentText(message == null ? "" : message)
                            .setStyle(new Notification.BigTextStyle()
                                .bigText(message == null ? "" : message))
                            .setContentIntent(pending)
                            .setAutoCancel(true)
                            .setColor(Color.parseColor(gold ? "#FFD700" : "#00FF41"));
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                            builder.setPriority(Notification.PRIORITY_HIGH)
                                .setDefaults(Notification.DEFAULT_ALL);
                        }
                        int id = (int) (System.currentTimeMillis() % Integer.MAX_VALUE);
                        nm.notify(id, builder.build());
                    } catch (Exception ignored) {
                    }
                }
            });
        }
    }

    public class NativeDownloadBridge {
        Context context;
        WebView webView;

        NativeDownloadBridge(Context c, WebView w) {
            this.context = c;
            this.webView = w;
        }

        /* App update: download the APK inside the app (never opens a
           GitHub page), show system progress, then open the installer. */
        @JavascriptInterface
        public void downloadApk(final String url) {
            if (url == null || url.isEmpty()) return;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    startUpdateDownload(url);
                }
            });
        }

        @JavascriptInterface
        public void download(final String url, final String filename) {
            if (url == null) return;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (url.startsWith("data:")) {
                        handleDataUrl(url, filename);
                    } else if (url.startsWith("blob:")) {
                        convertBlobAndDownload(url, filename);
                    } else {
                        handleHttpDownload(url, "", "", "application/octet-stream", filename);
                    }
                }
            });
        }
    }

    /* ---------------- App update download + install ---------------- */

    private void startUpdateDownload(String url) {
        try {
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            request.setMimeType("application/vnd.android.package-archive");
            request.setTitle("Cyber Tools Update");
            request.setDescription("Downloading the new Cyber Tools version...");
            request.setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalPublicDir(
                Environment.DIRECTORY_DOWNLOADS, "CyberTools.apk");
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) throw new IllegalStateException("Download service unavailable");
            updateDownloadId = dm.enqueue(request);
            Toast.makeText(this, "Downloading update...", Toast.LENGTH_SHORT).show();
            notifyJS("__ctUpdateState", "downloading");
            registerUpdateReceiver();
            watchUpdateProgress();
        } catch (Exception e) {
            Toast.makeText(this, "Update download failed: " + e.getMessage(),
                Toast.LENGTH_LONG).show();
            notifyJS("__ctUpdateState", "error");
        }
    }

    private void registerUpdateReceiver() {
        if (updateReceiver != null) return;
        updateReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
                if (id != updateDownloadId) return;
                openUpdateInstaller();
            }
        };
        IntentFilter filter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(updateReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(updateReceiver, filter);
            }
        } catch (Exception ignored) {
        }
    }

    /* Poll DownloadManager and report % to the update popup. */
    private void watchUpdateProgress() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                DownloadManager dm =
                    (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm == null) return;
                boolean done = false;
                while (!done) {
                    Cursor c = null;
                    try {
                        c = dm.query(new DownloadManager.Query()
                            .setFilterById(updateDownloadId));
                        if (c != null && c.moveToFirst()) {
                            int status = c.getInt(c.getColumnIndexOrThrow(
                                DownloadManager.COLUMN_STATUS));
                            long soFar = c.getLong(c.getColumnIndexOrThrow(
                                DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                            long total = c.getLong(c.getColumnIndexOrThrow(
                                DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
                            if (total > 0) {
                                notifyJS("__ctUpdateProgress",
                                    String.valueOf((int) (soFar * 100 / total)));
                            }
                            if (status == DownloadManager.STATUS_SUCCESSFUL) {
                                notifyJS("__ctUpdateProgress", "100");
                                done = true;
                            } else if (status == DownloadManager.STATUS_FAILED) {
                                notifyJS("__ctUpdateState", "error");
                                done = true;
                            }
                        } else {
                            done = true;
                        }
                    } catch (Exception e) {
                        done = true;
                    } finally {
                        if (c != null) c.close();
                    }
                    if (!done) {
                        try { Thread.sleep(700); } catch (InterruptedException e) { return; }
                    }
                }
            }
        }).start();
    }

    private void openUpdateInstaller() {
        try {
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            Uri apkUri = dm != null ? dm.getUriForDownloadedFile(updateDownloadId) : null;
            if (apkUri == null) throw new IllegalStateException("Downloaded file not found");
            notifyJS("__ctUpdateState", "complete");
            if (Build.VERSION.SDK_INT >= 26
                    && !getPackageManager().canRequestPackageInstalls()) {
                Toast.makeText(this,
                    "Download complete. Allow installing apps from Cyber Tools, "
                        + "then tap the download notification to install.",
                    Toast.LENGTH_LONG).show();
                Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
                settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(settings);
                return;
            }
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(apkUri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(install);
        } catch (Exception e) {
            Toast.makeText(this,
                "Download complete. Tap the download notification to install.",
                Toast.LENGTH_LONG).show();
            notifyJS("__ctUpdateState", "complete");
        }
    }

    public class ClipboardBridge {
        Context context;

        ClipboardBridge(Context c) {
            this.context = c;
        }

        @JavascriptInterface
        public void copy(final String text) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    ClipboardManager clipboard = (ClipboardManager)
                        context.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(
                            ClipData.newPlainText("Copied Text", text == null ? "" : text));
                        Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public String paste() {
            ClipboardManager clipboard = (ClipboardManager)
                context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null && clipboard.hasPrimaryClip()
                    && clipboard.getPrimaryClip() != null
                    && clipboard.getPrimaryClip().getItemCount() > 0) {
                ClipData.Item item = clipboard.getPrimaryClip().getItemAt(0);
                if (item != null && item.getText() != null) {
                    return item.getText().toString();
                }
            }
            return "";
        }
    }

    /* ---------------- External links ---------------- */

    // Hosts that must leave the WebView and open in their own app.
    private static final String[] EXTERNAL_HOSTS = {
        "wa.me", "whatsapp.com", "chat.whatsapp.com", "api.whatsapp.com",
        "youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be",
        "music.youtube.com", "t.me", "telegram.me", "telegram.org",
        "facebook.com", "www.facebook.com", "m.facebook.com", "fb.com",
        "instagram.com", "www.instagram.com",
        "paypal.com", "www.paypal.com", "paypal.me",
        "razorpay.com", "checkout.razorpay.com", "stripe.com",
        "checkout.stripe.com", "pay.google.com", "phonepe.com",
        "paytm.com", "secure.paytm.in"
    };

    static boolean isExternalUri(Uri uri) {
        if (uri == null) return false;
        String scheme = uri.getScheme() == null ? ""
            : uri.getScheme().toLowerCase(Locale.US);
        // App schemes always belong to another app.
        if (scheme.equals("upi") || scheme.equals("whatsapp")
                || scheme.equals("tg") || scheme.equals("tel")
                || scheme.equals("mailto") || scheme.equals("sms")
                || scheme.equals("smsto") || scheme.equals("intent")
                || scheme.equals("market")) {
            return true;
        }
        if (!scheme.equals("http") && !scheme.equals("https")) return false;
        String host = uri.getHost() == null ? ""
            : uri.getHost().toLowerCase(Locale.US);
        // GitHub release APK download stays with the in-app updater.
        if (host.equals("github.com") || host.endsWith(".github.com")
                || host.endsWith("githubusercontent.com")) {
            return false;
        }
        for (String h : EXTERNAL_HOSTS) {
            if (host.equals(h) || host.endsWith("." + h)) return true;
        }
        return false;
    }

    void openExternalUri(Uri uri) {
        if (uri == null) return;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            // No app can handle it (e.g. no UPI app): say so plainly
            // instead of loading a broken page inside the WebView.
            Toast.makeText(this, "No app found to open this link",
                Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Could not open link", Toast.LENGTH_LONG).show();
        }
    }

    public class ExternalLinkBridge {
        Context context;
        ExternalLinkBridge(Context c) { this.context = c; }

        @JavascriptInterface
        public void open(final String url) {
            if (url == null || url.trim().isEmpty()) return;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        openExternalUri(Uri.parse(url.trim()));
                    } catch (Exception ignored) {
                    }
                }
            });
        }
    }


    /* ---------------- Share the app file itself ---------------- */

    public class ShareBridge {
        @JavascriptInterface
        public void shareApp() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    shareAppFile();
                }
            });
        }
    }

    /* Share the installed CyberTools.apk file directly (no web link,
       no download wait). Falls back to the direct download link text
       only if copying the file somehow fails. */
    private void shareAppFile() {
        Toast.makeText(this, "Preparing app file to share...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String sourcePath = getApplicationInfo().sourceDir;
                    File source = new File(sourcePath);
                    if (!source.exists() || source.length() == 0) {
                        throw new IllegalStateException("App file not found");
                    }
                    File dir = new File(getCacheDir(), "shared");
                    if (!dir.exists()) dir.mkdirs();
                    final File apk = new File(dir, "CyberTools.apk");
                    if (!apk.exists() || apk.length() != source.length()) {
                        FileInputStream in = new FileInputStream(source);
                        FileOutputStream out = new FileOutputStream(apk);
                        byte[] buffer = new byte[65536];
                        int read;
                        while ((read = in.read(buffer)) > 0) {
                            out.write(buffer, 0, read);
                        }
                        out.flush();
                        out.close();
                        in.close();
                    }
                    if (!apk.exists() || apk.length() == 0) {
                        throw new IllegalStateException("App file copy failed");
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                Uri uri = FileProvider.getUriForFile(
                                    MainActivity.this,
                                    getPackageName() + ".sharefileprovider", apk);
                                Intent send = new Intent(Intent.ACTION_SEND);
                                send.setType("application/vnd.android.package-archive");
                                send.putExtra(Intent.EXTRA_STREAM, uri);
                                send.putExtra(Intent.EXTRA_SUBJECT, "Cyber Tools App");
                                send.putExtra(Intent.EXTRA_TEXT,
                                    "Cyber Tools app - install this file to use all tools.");
                                send.setClipData(ClipData.newRawUri("CyberTools.apk", uri));
                                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                startActivity(Intent.createChooser(send, "Share Cyber Tools app"));
                            } catch (Exception e) {
                                shareAppLinkFallback();
                            }
                        }
                    });
                } catch (Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            shareAppLinkFallback();
                        }
                    });
                }
            }
        }).start();
    }

    private void shareAppLinkFallback() {
        try {
            String link = "https://github.com/Arifmolla123/Cybertools/releases/latest/download/CyberTools.apk";
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, "Cyber Tools App");
            send.putExtra(Intent.EXTRA_TEXT,
                "Download Cyber Tools app: " + link);
            startActivity(Intent.createChooser(send, "Share Cyber Tools app"));
        } catch (Exception ignored) {
        }
    }

    /* ---------------- Back button ---------------- */

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            // From a tool page, Back returns to the app home screen.
            webView.goBack();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastBackPress < 2000) {
            super.onBackPressed();
        } else {
            lastBackPress = now;
            Toast.makeText(this, "Press back again to exit", Toast.LENGTH_SHORT).show();
        }
    }
}
