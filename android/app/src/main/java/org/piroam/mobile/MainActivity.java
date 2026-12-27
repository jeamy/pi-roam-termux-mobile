package org.piroam.mobile;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shows Pi Roam's own page, and how its server stands while there is none. */
public final class MainActivity extends Activity implements RoamService.Listener {
    /** Where Roam's page keeps its sign-in (SIGN_IN_STORAGE in Pi Roam's src/app.ts). */
    private static final String SIGNED_IN = "localStorage.getItem('pi.sign-in') !== null";
    private static final int FILES = 1;

    private WebView web;
    private LinearLayout status;
    private TextView words;
    private Button start;
    private boolean loaded, signingIn;
    private ValueCallback<Uri[]> files;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setSupportMultipleWindows(true);
        web.setWebViewClient(new Pages());
        web.setWebChromeClient(new Chrome());

        words = new TextView(this);
        words.setTextSize(17);
        words.setGravity(Gravity.CENTER);
        words.setTextIsSelectable(true);
        words.setPadding(48, 48, 48, 48);
        start = new Button(this);
        start.setText(R.string.start);
        start.setOnClickListener(v -> RoamService.start(this));
        status = new LinearLayout(this);
        status.setOrientation(LinearLayout.VERTICAL);
        status.setGravity(Gravity.CENTER);
        status.addView(words);
        status.addView(start, new LinearLayout.LayoutParams(-2, -2));
        status.setBackgroundColor(Color.BLACK);
        words.setTextColor(Color.WHITE);

        FrameLayout both = new FrameLayout(this);
        both.setFitsSystemWindows(true);
        both.addView(web);
        both.addView(status);
        setContentView(both);

        RoamService.start(this);
        askOnce();
    }

    /** Android stops background work of apps it optimizes: ask for the exception, and for notifications, once. */
    private void askOnce() {
        if (getPreferences(MODE_PRIVATE).getBoolean("asked", false)) return;
        getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply();
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 0);
        if (getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName())) return;
        open(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
    }

    @Override protected void onStart() { super.onStart(); RoamService.listen(this); }

    @Override protected void onStop() { RoamService.listen(null); super.onStop(); }

    @Override
    public void changed(RoamService.State state, String detail) {
        boolean running = state == RoamService.State.RUNNING;
        if (running && !loaded) { loaded = true; web.loadUrl(Runtime.ORIGIN + "/"); }
        // a page once shown stays through a short restart: Roam's page connects again by itself
        boolean page = running || (loaded && state == RoamService.State.STARTING);
        status.setVisibility(page ? View.GONE : View.VISIBLE);
        if (state == RoamService.State.STOPPED || state == RoamService.State.FAILED) loaded = false;
        start.setVisibility(state == RoamService.State.STOPPED || state == RoamService.State.FAILED ? View.VISIBLE : View.GONE);
        int text = state == RoamService.State.INSTALLING ? R.string.installing : state == RoamService.State.STOPPED ? R.string.stopped
                : state == RoamService.State.FAILED ? R.string.failed : R.string.starting;
        words.setText(detail.isEmpty() ? getString(text) : getString(text) + "\n\n" + detail);
    }

    /** This phone's person owns this Pi: a page without a sign-in gets a fresh one-time link. */
    private void signIn() {
        if (signingIn) return;
        signingIn = true;
        new Thread(() -> {
            try {
                String link = new Runtime(this).start();
                runOnUiThread(() -> web.loadUrl(link));
            } catch (Exception e) {
                new Runtime(this).log("sign-in failed: " + e.getMessage());
            } finally {
                runOnUiThread(() -> signingIn = false);
            }
        }, "sign-in").start();
    }

    private static boolean isPi(Uri uri) {
        return "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost()) && uri.getPort() == Runtime.PORT;
    }

    private void open(Intent intent) {
        try { startActivity(intent); } catch (ActivityNotFoundException | SecurityException ignored) { }
    }

    /** Only Pi's own page shows in the app; web and mail links open in their apps, anything else nowhere. */
    private void openOutside(Uri uri) {
        String scheme = String.valueOf(uri.getScheme());
        if (scheme.equals("https") || scheme.equals("http") || scheme.equals("mailto"))
            open(new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE));
    }

    private final class Pages extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            if (isPi(request.getUrl())) return false;
            openOutside(request.getUrl());
            return true;
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            Uri uri = Uri.parse(url);
            if (!isPi(uri) || String.valueOf(uri.getPath()).startsWith("/_pi-roam/")) return;
            view.evaluateJavascript(SIGNED_IN, answer -> { if ("false".equals(answer)) signIn(); });
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request.isForMainFrame()) view.postDelayed(() -> view.loadUrl(Runtime.ORIGIN + "/"), 3000);
        }

        @Override
        public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
            recreate(); // Android took the page's memory: the server runs on, show it anew
            return true;
        }
    }

    private final class Chrome extends WebChromeClient {
        @Override
        public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture, Message result) {
            // a link to a new window: its address is known only once a view loads it
            WebView window = new WebView(MainActivity.this);
            window.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView popup, WebResourceRequest request) {
                    if (isPi(request.getUrl())) web.loadUrl(request.getUrl().toString()); else openOutside(request.getUrl());
                    popup.post(popup::destroy);
                    return true;
                }
            });
            ((WebView.WebViewTransport) result.obj).setWebView(window);
            result.sendToTarget();
            return true;
        }

        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (files != null) files.onReceiveValue(null);
            files = callback;
            try {
                Intent choose = params.createIntent();
                if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) choose.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                startActivityForResult(choose, FILES);
            } catch (ActivityNotFoundException e) {
                files = null;
                return false;
            }
            return true;
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request != FILES || files == null) return;
        Uri[] chosen = null;
        if (result == RESULT_OK && data != null && data.getClipData() != null) {
            chosen = new Uri[data.getClipData().getItemCount()];
            for (int i = 0; i < chosen.length; i++) chosen[i] = data.getClipData().getItemAt(i).getUri();
        } else {
            chosen = WebChromeClient.FileChooserParams.parseResult(result, data);
        }
        files.onReceiveValue(chosen);
        files = null;
    }

    @Override
    public void onBackPressed() {
        if (status.getVisibility() == View.GONE && web.canGoBack()) web.goBack(); else moveTaskToBack(true);
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }
}
