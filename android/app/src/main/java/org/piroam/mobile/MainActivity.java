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
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shows Pi Roam's own page, and how its server stands while there is none. */
public final class MainActivity extends Activity implements RoamService.Listener {
    /** Where Roam's page keeps its sign-in (SIGN_IN_STORAGE in Pi Roam's src/app.ts). */
    private static final String SIGNED_IN = "localStorage.getItem('pi.sign-in') !== null";
    private static final int FILES = 1, SAVE = 2;

    private WebView web;
    private LinearLayout tabs; // this phone, then the paired computers
    private HorizontalScrollView tabsScroll;
    private String tabsShown = "";
    private TextView dot;
    private String pending; // a sign-in link, until the tunnel is up
    private LinearLayout status;
    private TextView words;
    private Button start;
    private LinearLayout panel; // over the page: how the Roam chosen stands, and what to do
    private TextView banner, told;
    private Button again, change;
    private boolean signingIn;
    private String language;
    private String loaded; // the origin shown, or null
    private boolean resuming; // the page loading is the one kept: where it fails, home is next, once
    private boolean forget; // the pages before the one loading now were another Roam's
    private ValueCallback<Uri[]> files;
    private Downloads downloads;
    private LinearLayout saving; // above the page while a download runs or waits to be saved
    private TextView savingWords;
    private Button save, drop;

    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Settings.inLanguage(base)); }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        language = Settings.language(this);
        downloads = Downloads.of(this);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setSupportMultipleWindows(true);
        web.setWebViewClient(new Pages());
        web.setWebChromeClient(new Chrome());
        web.setDownloadListener((url, agent, disposition, type, length) -> downloads.missed());

        words = new TextView(this);
        words.setTextSize(17);
        words.setGravity(Gravity.CENTER);
        words.setTextIsSelectable(true);
        words.setPadding(48, 48, 48, 48);
        start = new Button(this);
        start.setText(R.string.start);
        start.setOnClickListener(v -> RoamService.retry(this));
        status = new LinearLayout(this);
        status.setOrientation(LinearLayout.VERTICAL);
        status.setGravity(Gravity.CENTER);
        status.addView(words);
        status.addView(start, new LinearLayout.LayoutParams(-2, -2));
        Button settings = new Button(this);
        settings.setText(R.string.settings);
        settings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        status.addView(settings, new LinearLayout.LayoutParams(-2, -2));
        status.setBackgroundColor(Color.BLACK);
        words.setTextColor(Color.WHITE);

        FrameLayout both = new FrameLayout(this);
        both.addView(web);
        both.addView(status);
        both.addView(panel(), new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        LinearLayout whole = new LinearLayout(this);
        whole.setOrientation(LinearLayout.VERTICAL);
        whole.setFitsSystemWindows(true);
        whole.addView(bar());
        banner = new TextView(this);
        banner.setTextColor(Color.BLACK);
        banner.setBackgroundColor(0xFFE0A030);
        banner.setGravity(Gravity.CENTER);
        banner.setMinHeight(dp(48));
        banner.setPadding(dp(14), dp(6), dp(14), dp(6));
        banner.setVisibility(View.GONE);
        banner.setOnClickListener(v -> panel.setVisibility(View.VISIBLE));
        whole.addView(banner, new LinearLayout.LayoutParams(-1, -2));
        // above the page: below it, it would come up under the finger, Cancel where Download was
        whole.addView(saving());
        whole.addView(both, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(whole);
        take(getIntent());

        RoamService.start(this);
        askOnce();
    }

    /** The app's own row above Roam's page: which Roam shows, how it stands, the app's settings. */
    private View bar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFF1B1B1F);
        tabs = new LinearLayout(this);
        tabsScroll = new HorizontalScrollView(this);
        tabsScroll.setHorizontalScrollBarEnabled(false);
        tabsScroll.addView(tabs);
        dot = item("●");
        dot.setOnClickListener(v -> panel.setVisibility(panel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        TextView gear = item("⚙");
        gear.setTextSize(20);
        gear.setContentDescription(getString(R.string.settings));
        gear.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        bar.addView(tabsScroll, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(dot);
        bar.addView(gear);
        return bar;
    }

    /** A tab for this phone and one for each paired computer, made anew only when they changed. */
    private void showTabs(Settings settings) {
        java.util.List<Settings.Machine> machines = settings.machines();
        Settings.Machine shown = settings.shown();
        StringBuilder now = new StringBuilder();
        for (Settings.Machine machine : machines) now.append(machine.id).append(' ').append(machine.title).append('\n');
        if (tabs.getChildCount() == 0 || !now.toString().equals(tabsShown)) {
            tabsShown = now.toString();
            tabs.removeAllViews();
            tab(0, getString(R.string.phone), getString(R.string.show_phone));
            for (Settings.Machine machine : machines) tab(machine.id, machine.title, getString(R.string.show_computer, machine.title));
            TextView more = item("+");
            more.setTextSize(20);
            more.setContentDescription(getString(R.string.pair_new));
            more.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class).putExtra(SettingsActivity.PAIR, true)));
            tabs.addView(more);
            shortcuts(machines);
        }
        for (int i = 0; i < tabs.getChildCount() - 1; i++) {
            TextView tab = (TextView) tabs.getChildAt(i);
            boolean chosen = (int) tab.getTag() == (shown == null ? 0 : shown.id);
            tab.setTextColor(chosen ? Color.WHITE : 0xFF8A8A94);
            tab.setTypeface(null, chosen ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            if (chosen && !tab.isSelected()) tab.post(() -> tabsScroll.requestChildFocus(tab, tab));
            tab.setSelected(chosen);
        }
    }

    private void tab(int id, String title, String description) {
        TextView tab = item(title);
        tab.setTag(id);
        tab.setMaxLines(1);
        tab.setContentDescription(description);
        tab.setOnClickListener(v -> show(id));
        tabs.addView(tab);
    }

    /** The launcher's shortcuts to the computers; this phone's and the settings' are fixed (res/xml/shortcuts.xml). */
    private void shortcuts(java.util.List<Settings.Machine> machines) {
        android.content.pm.ShortcutManager manager = getSystemService(android.content.pm.ShortcutManager.class);
        if (manager == null) return;
        java.util.List<android.content.pm.ShortcutInfo> shortcuts = new java.util.ArrayList<>();
        java.util.Set<String> gone = new java.util.HashSet<>();
        int most = Math.min(3, manager.getMaxShortcutCountPerActivity() - 2);
        for (Settings.Machine machine : machines) {
            if (shortcuts.size() >= most) break;
            shortcuts.add(new android.content.pm.ShortcutInfo.Builder(this, "machine-" + machine.id).setShortLabel(machine.title)
                    .setLongLabel(getString(R.string.show_computer, machine.title)).setRank(shortcuts.size())
                    .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_foreground))
                    .setIntent(new Intent(Intent.ACTION_VIEW, null, this, MainActivity.class).putExtra(SHOW, String.valueOf(machine.id))).build());
        }
        for (android.content.pm.ShortcutInfo pinned : manager.getPinnedShortcuts()) {
            boolean kept = !pinned.getId().startsWith("machine-");
            for (Settings.Machine machine : machines) kept |= pinned.getId().equals("machine-" + machine.id);
            if (!kept) gone.add(pinned.getId());
        }
        manager.setDynamicShortcuts(shortcuts);
        if (!gone.isEmpty()) manager.disableShortcuts(new java.util.ArrayList<>(gone));
    }

    private TextView item(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(15);
        view.setTextColor(0xFFB8B8C0);
        view.setGravity(Gravity.CENTER);
        view.setMinWidth(dp(48));
        view.setPadding(dp(14), 0, dp(14), 0);
        view.setMinHeight(dp(48)); // grows with large letters
        view.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        return view;
    }

    private int dp(int units) { return Math.round(units * getResources().getDisplayMetrics().density); }

    private View panel() {
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xFF26262C);
        panel.setPadding(dp(16), dp(12), dp(16), dp(12));
        panel.setClickable(true); // not through to the page
        panel.setVisibility(View.GONE);
        told = new TextView(this);
        told.setTextColor(Color.WHITE);
        told.setTextSize(15);
        told.setPadding(0, 0, 0, dp(8));
        told.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        panel.addView(told);
        again = choice(R.string.again, () -> RoamService.retry(this));
        change = choice(R.string.to_phone, () -> { panel.setVisibility(View.GONE); show(0); });
        choice(R.string.settings, () -> { panel.setVisibility(View.GONE); startActivity(new Intent(this, SettingsActivity.class)); });
        choice(R.string.close, () -> panel.setVisibility(View.GONE));
        return panel;
    }

    private Button choice(int label, Runnable press) {
        Button button = new Button(this);
        button.setText(label);
        button.setMinHeight(dp(48));
        button.setOnClickListener(v -> press.run());
        panel.addView(button, new LinearLayout.LayoutParams(-1, -2));
        return button;
    }

    private View saving() {
        saving = new LinearLayout(this);
        saving.setGravity(Gravity.CENTER_VERTICAL);
        saving.setBackgroundColor(0xFF26262C);
        saving.setPadding(dp(14), dp(4), dp(8), dp(4));
        savingWords = new TextView(this);
        savingWords.setTextColor(Color.WHITE);
        savingWords.setMaxLines(4);
        saving.addView(savingWords, new LinearLayout.LayoutParams(0, -2, 1));
        save = new Button(this);
        save.setText(R.string.save);
        save.setOnClickListener(v -> askWhere());
        drop = new Button(this);
        drop.setOnClickListener(v -> downloads.drop());
        saving.addView(save);
        saving.addView(drop);
        saving.setVisibility(View.GONE);
        return saving;
    }

    /** Downloads tells how it stands, on the main thread. */
    private void showDownload(boolean ready) {
        String said = downloads.words();
        saving.setVisibility(said == null ? View.GONE : View.VISIBLE);
        if (said == null) return;
        savingWords.setText(said);
        save.setVisibility(downloads.waits() ? View.VISIBLE : View.GONE);
        drop.setText(downloads.over() ? R.string.close : android.R.string.cancel);
        if (ready) askWhere();
    }

    private void askWhere() {
        if (!downloads.picking()) return;
        try {
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(downloads.type()).putExtra(Intent.EXTRA_TITLE, downloads.name()), SAVE);
        } catch (ActivityNotFoundException e) {
            downloads.nowhere();
        }
    }

    /** The panel, the banner and the full-page status say the same. */
    private void tell(RoamService.State state, String detail, boolean trying, Settings settings, boolean page) {
        Settings.Machine shown = settings.shown();
        boolean central = shown != null, running = state == RoamService.State.RUNNING, setup = state == RoamService.State.INSTALLING;
        Trouble trouble = running || setup || state == RoamService.State.STOPPED ? Trouble.NONE : Trouble.of(detail);
        String why = setup ? detail : trouble == Trouble.NONE ? "" : getString(trouble.text);
        String extra = trouble == Trouble.OTHER ? Trouble.details(detail) : "";
        String how = RoamService.words(this, state);
        String all = how + (why.isEmpty() ? "" : "\n\n" + why) + (extra.isEmpty() ? "" : "\n\n" + extra);
        words.setText(all);
        // trying again ends the way back, too, and with it what the computer runs here
        boolean mayTry = !running && !setup, cuts = central && mayTry && trouble == Trouble.NO_ANSWER && shown.back;
        told.setText((central ? getString(R.string.computer_roam, shown.title) : getString(R.string.phone_roam)) + "\n" + all
                + (trying && !running ? "\n\n" + getString(R.string.trying) : "") + (cuts ? "\n\n" + getString(R.string.again_cuts) : ""));
        again.setVisibility(mayTry ? View.VISIBLE : View.GONE);
        again.setText(state == RoamService.State.STOPPED ? R.string.start : R.string.again);
        change.setVisibility(central ? View.VISIBLE : View.GONE);
        banner.setVisibility(page && !running ? View.VISIBLE : View.GONE);
        banner.setText(getString(trying ? R.string.cut_trying : R.string.cut));
    }

    /** Shows the computer with this id, or this phone for 0. */
    private void show(int id) {
        Settings settings = new Settings(this);
        Settings.Machine shown = settings.shown();
        if (id != 0 && settings.machine(id) == null) return; // unpaired since
        if (id != (shown == null ? 0 : shown.id)) RoamService.show(this, id);
    }

    /** Android stops background work of apps it optimizes: ask for the exception, and for notifications, once. */
    private void askOnce() {
        if (getPreferences(MODE_PRIVATE).getBoolean("asked", false)) return;
        getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply();
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 0);
        if (getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName())) return;
        open(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (outdated()) return;
        RoamService.listen(this);
        clean();
        downloads.listen(this::showDownload);
    }

    /**
     * Takes away the sign-ins to computers no longer paired: a page of their origin, made here without a request, empties
     * its storage. No other computer ever gets their port (Settings.hereFor), so nothing could reach one meanwhile.
     */
    private void clean() {
        for (String origin : new Settings(this).left()) {
            if (origin.equals(loaded)) continue; // its page still shows: the next time
            android.webkit.WebStorage.getInstance().deleteOrigin(origin);
            WebView broom = new WebView(this);
            broom.getSettings().setJavaScriptEnabled(true);
            broom.getSettings().setDomStorageEnabled(true);
            broom.getSettings().setBlockNetworkLoads(true);
            broom.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageFinished(WebView view, String url) {
                    view.evaluateJavascript("(()=>{try{localStorage.clear();return location.origin+' '+localStorage.length}catch(e){return ''}})()", answer -> {
                        if (("\"" + origin + " 0\"").equals(answer)) new Settings(MainActivity.this).cleaned(origin);
                        view.destroy();
                    });
                }
            });
            broom.loadDataWithBaseURL(origin + "/", "<!doctype html>", "text/html", "utf-8", null);
        }
    }

    /** The language changed: starts over. */
    private boolean outdated() {
        if (language.equals(Settings.language(this))) return false;
        RoamService.listen(null);
        recreate();
        return true;
    }

    @Override
    protected void onStop() {
        RoamService.listen(null);
        downloads.listen(null);
        super.onStop();
    }

    @Override
    public void changed(RoamService.State state, String detail, boolean trying) {
        Settings settings = new Settings(this);
        String origin = settings.origin();
        showTabs(settings);
        boolean broken = state == RoamService.State.FAILED || state == RoamService.State.STOPPED;
        dot.setTextColor(state == RoamService.State.RUNNING ? 0xFF4CAF6E : broken ? 0xFFE05555 : 0xFFE0A030);
        dot.setContentDescription(RoamService.words(this, state));
        boolean running = state == RoamService.State.RUNNING;
        if (running && pending != null && pending.startsWith(origin + "/")) {
            forget = loaded != null && !origin.equals(loaded);
            loaded = origin;
            web.loadUrl(pending);
            pending = null;
            getIntent().removeExtra(LINK);
        } else if (running && !origin.equals(loaded)) {
            forget = true;
            loaded = origin;
            resuming = true;
            web.loadUrl(origin + LastPage.kept(getPreferences(MODE_PRIVATE).getString(page(settings.shown()), null), origin));
        }
        // The computer's page stays while its tunnel comes back and connects again by itself: its port is this app's
        // (Door). This phone's Roam has its port itself, so without it another app could: its page goes at once.
        boolean page = running || origin.equals(loaded) && state == RoamService.State.CONNECTING;
        if (!page && loaded != null) { loaded = null; web.loadUrl("about:blank"); }
        status.setVisibility(page ? View.GONE : View.VISIBLE);
        start.setVisibility(running || state == RoamService.State.INSTALLING || state == RoamService.State.STARTING ? View.GONE : View.VISIBLE);
        start.setText(trying ? R.string.trying : state == RoamService.State.STOPPED ? R.string.start : R.string.again);
        tell(state, detail, trying, settings, page);
    }

    /** Where the page shown last of a Roam is kept. */
    private static String page(Settings.Machine machine) { return machine == null ? "page.phone" : "page." + machine.id; }

    private void keep(String url) {
        Settings settings = new Settings(this);
        java.util.List<Settings.Machine> all = new java.util.ArrayList<>(settings.machines());
        all.add(null); // this phone
        for (Settings.Machine machine : all) {
            String page = LastPage.of(url, Settings.origin(machine));
            if (page != null) getPreferences(MODE_PRIVATE).edit().putString(page(machine), page).apply();
        }
    }

    /** This phone's person owns this Pi: a page without a sign-in gets a fresh one-time link. */
    private void signIn() {
        if (signingIn || new Settings(this).shown() != null) return;
        signingIn = true;
        new Thread(() -> {
            try {
                String link = new Runtime(this).start();
                runOnUiThread(() -> {
                    // the person may have switched meanwhile: this link is this phone's
                    if (!isDestroyed() && new Settings(this).shown() == null) web.loadUrl(link);
                });
            } catch (Exception e) {
                new Runtime(this).log("sign-in failed: " + e.getMessage());
            } finally {
                runOnUiThread(() -> signingIn = false);
            }
        }, "sign-in").start();
    }

    /** Another Roam's one-time link, from pairing or pasted in the settings: opened through the tunnel. */
    static final String LINK = "link";

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (!outdated()) take(intent); // else onCreate takes it
    }

    /** What the app's shortcuts open: the word phone or a paired computer's id, nothing else counts. */
    private static final String SHOW = "show";

    private void take(Intent intent) {
        String which = intent.getStringExtra(SHOW);
        intent.removeExtra(SHOW);
        if ("phone".equals(which)) show(0);
        else if (which != null && which.matches("[1-9][0-9]{0,8}")) show(Integer.parseInt(which));
        String link = intent.getStringExtra(LINK);
        if (link == null || !isPi(Uri.parse(link))) return;
        pending = link;
        RoamService.listen(this); // how it stands now, too: the tunnel may be up already
    }

    private boolean isPi(Uri uri) {
        return (uri.getScheme() + "://" + uri.getEncodedAuthority()).equals(new Settings(this).origin());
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
        /**
         * A file's Download button follows a link that works once, so it must be seen before the page's own request spends
         * it. What the browser asks for to save comes here without any header; a preview of the same file names what it accepts.
         */
        @Override
        public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (request.isForMainFrame() || !request.getMethod().equals("GET") || !request.getRequestHeaders().isEmpty()
                    || !isPi(uri) || !String.valueOf(uri.getPath()).startsWith("/x/pi.files/download/")) return null;
            downloads.take(uri.toString());
            return new android.webkit.WebResourceResponse("text/plain", "utf-8", 204, "No Content", java.util.Collections.emptyMap(),
                    new java.io.ByteArrayInputStream(new byte[0]));
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            if (isPi(request.getUrl())) return false;
            openOutside(request.getUrl());
            return true;
        }

        @Override
        public void doUpdateVisitedHistory(WebView view, String url, boolean again) { keep(url); }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (isPi(Uri.parse(url))) resuming = false;
            if (forget && isPi(Uri.parse(url))) { view.clearHistory(); forget = false; }
            Uri uri = Uri.parse(url);
            if (!isPi(uri) || String.valueOf(uri.getPath()).startsWith("/_pi-roam/")) return;
            view.evaluateJavascript(SIGNED_IN, answer -> { if ("false".equals(answer)) signIn(); });
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (!request.isForMainFrame() || !isPi(request.getUrl())) return;
            if (resuming) {
                resuming = false;
                getPreferences(MODE_PRIVATE).edit().remove(page(new Settings(MainActivity.this).shown())).apply();
            }
            // not again by itself: the service first finds out whether what listens there is Roam's
            loaded = null;
            RoamService.poke(MainActivity.this);
            view.postDelayed(() -> { if (!isDestroyed() && loaded == null) RoamService.listen(MainActivity.this); }, 4000);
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
        if (request == SAVE) {
            if (result == RESULT_OK && data != null && data.getData() != null) downloads.save(data.getData());
            else downloads.pickerClosed();
            return;
        }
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
        if (panel.getVisibility() == View.VISIBLE) { panel.setVisibility(View.GONE); return; }
        if (status.getVisibility() == View.GONE && web.canGoBack()) web.goBack(); else moveTaskToBack(true);
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }
}
