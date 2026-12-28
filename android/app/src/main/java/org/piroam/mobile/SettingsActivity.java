package org.piroam.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.util.List;

/** The machine this phone is paired with, the SSH access for others, and what helps the app along. */
public final class SettingsActivity extends Activity {
    private interface Work { void run() throws Exception; }

    /** The pairing under way: the process's, so a screen made anew finds it where it is. Main thread only. */
    private static final PairFlow PAIRING = new PairFlow();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static SettingsActivity front;

    private Settings settings;
    private Ssh ssh;
    private LinearLayout page, paired, pairing, signIn;
    private EditText target, name, password, link, keys;
    private TextView state, access, trouble, pairWrong, linkWrong, keysWrong, battery, notices, diagnosis;
    private CheckBox keysBack;
    private Button pair, again, open;
    private AlertDialog comparing;
    private boolean shown;
    private final Runnable refresh = this::showState;

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(Settings.inLanguage(base)); }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setTitle(R.string.settings); // the manifest's label is in the phone's language
        settings = new Settings(this);
        ssh = new Ssh(this, new Runtime(this));
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int edge = (int) (20 * getResources().getDisplayMetrics().density);
        page.setPadding(edge, edge, edge, edge);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(page);
        setContentView(scroll);
        LinearLayout whole = page;

        trouble = code();
        heading(R.string.pair_title);
        state = code();
        paired = group(whole);
        again = button(R.string.again, () -> RoamService.retry(this));
        check(R.string.back, "back");
        check(R.string.keep_local, "local");
        button(R.string.sign_in_missing, () -> fold(signIn));
        signIn = group(paired);
        text(getString(R.string.link_note));
        link = field(R.id.field_link, R.string.link, "", InputType.TYPE_TEXT_VARIATION_URI);
        secret(link);
        linkWrong = wrong(link);
        button(R.string.open_link, this::openLink);
        page = paired;
        Button unpair = button(R.string.unpair, this::askUnpair);
        ((LinearLayout.LayoutParams) unpair.getLayoutParams()).topMargin = edge * 2;
        page = whole;

        open = button(R.string.pair_anew, () -> fold(pairing));
        pairing = group(whole);
        heading(R.string.pair_new);
        text(getString(R.string.pair_note));
        target = field(R.id.field_target, R.string.target, settings.store.getString("target", ""), InputType.TYPE_TEXT_VARIATION_URI);
        name = field(R.id.field_name, R.string.name, settings.name(), InputType.TYPE_TEXT_VARIATION_URI);
        password = field(R.id.field_password, R.string.password, "", InputType.TYPE_TEXT_VARIATION_PASSWORD);
        secret(password);
        pairWrong = wrong(target, name, password);
        pair = button(R.string.pair, this::pair);
        page = whole;

        heading(R.string.access);
        text(getString(R.string.access_note));
        Switch allow = new Switch(this);
        allow.setText(R.string.access_on);
        allow.setChecked(settings.store.getBoolean("access", false));
        page.addView(allow);
        keys = field(R.id.field_keys, R.string.keys, settings.keys(), InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        keys.setTypeface(Typeface.MONOSPACE);
        keys.setTextSize(12);
        keysWrong = wrong(keys);
        button(R.string.save, () -> saveAccess(allow));
        // at once, as switches do; on needs a key
        allow.setOnCheckedChangeListener((view, on) -> saveAccess(allow));
        keysBack = check(R.string.keys_back, "keysBack", false);
        access = code();

        heading(R.string.background);
        text(getString(R.string.background_note));
        battery = code();
        button(R.string.battery_open, () -> {
            boolean exempt = getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
            // Android silently closes the request when the app is already exempt.
            Intent request = exempt ? null : new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            openFirst(R.string.battery_way, request,
                    new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), details());
        });
        notices = code();
        button(R.string.notices_open, () -> openFirst(R.string.notices_way,
                new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName()), details()));
        if (Build.MANUFACTURER.equalsIgnoreCase("Xiaomi")) text(getString(R.string.autostart_note));

        heading(R.string.language);
        languages();
        text(getString(R.string.language_note));

        heading(R.string.diagnosis);
        text(getString(R.string.diagnosis_note));
        diagnosis = code();
        diagnosis.setVisibility(View.GONE);
        Button share = new Button(this);
        button(R.string.diagnosis_show, () -> work(() -> {
            String said = report();
            runOnUiThread(() -> { diagnosis.setText(said); diagnosis.setVisibility(View.VISIBLE); share.setVisibility(View.VISIBLE); });
        }));
        share.setText(R.string.diagnosis_share);
        share.setVisibility(View.GONE);
        // exactly what is shown, and only where the person sends it
        share.setOnClickListener(v -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, diagnosis.getText().toString()), getString(R.string.diagnosis_share))));
        page.addView(share, new LinearLayout.LayoutParams(-2, -2));

        heading(R.string.licenses);
        button(R.string.licenses_show, () -> work(() -> {
            String notices = new Runtime(this).asset("notices.txt");
            runOnUiThread(() -> { if (!isFinishing()) new AlertDialog.Builder(this).setTitle(R.string.licenses).setMessage(notices).setPositiveButton(android.R.string.ok, null).show(); });
        }));

        pairing.setVisibility(saved != null && saved.getBoolean("pairing", false) || !settings.paired() ? View.VISIBLE : View.GONE);
        signIn.setVisibility(saved != null && saved.getBoolean("signIn", false) ? View.VISIBLE : View.GONE);
        if (settings.store.getBoolean("pairing", false) && PAIRING.step() == PairFlow.Step.IDLE) {
            // the process ended in the middle of one: what the computer did meanwhile is not known
            settings.store.edit().remove("pairing").apply();
            pairing.setVisibility(View.VISIBLE);
            pairWrong.setText(R.string.pair_unclear);
            pairWrong.setVisibility(View.VISIBLE);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("pairing", pairing.getVisibility() == View.VISIBLE);
        out.putBoolean("signIn", signIn.getVisibility() == View.VISIBLE);
    }

    @Override
    protected void onStart() {
        super.onStart();
        shown = true;
        front = this;
        showState();
        showPairing();
    }

    @Override
    protected void onStop() {
        shown = false;
        if (front == this) front = null;
        page.removeCallbacks(refresh);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (comparing != null) comparing.dismiss(); // the next screen asks again; not an answer
        super.onDestroy();
    }

    // ---- how it stands

    private void showState() {
        page.removeCallbacks(refresh);
        if (!shown) return;
        page.postDelayed(refresh, 3000);
        boolean is = settings.paired();
        paired.setVisibility(is ? View.VISIBLE : View.GONE);
        keysBack.setVisibility(is ? View.VISIBLE : View.GONE);
        open.setVisibility(is ? View.VISIBLE : View.GONE);
        if (!is) pairing.setVisibility(View.VISIBLE);
        String update = RoamService.trouble();
        Trouble kind = Trouble.of(update);
        trouble.setText(update == null ? "" : getString(R.string.update_failed, getString(kind.text) + (kind == Trouble.OTHER ? " " + Trouble.details(update) : "")));
        trouble.setVisibility(update == null ? View.GONE : View.VISIBLE);
        boolean up = is && RoamService.tunnelUp();
        String who = settings.store.getString("target", "");
        Trouble why = is && !up && settings.central() ? Trouble.of(RoamService.detail()) : Trouble.NONE;
        state.setText(!is ? getString(R.string.paired_none) : getString(up ? R.string.paired_up : R.string.paired_down, who, settings.name())
                + (why == Trouble.NONE ? "" : "\n" + getString(why.text)) + (!up && RoamService.trying() ? "\n" + getString(R.string.trying) : ""));
        again.setVisibility(is && !up ? View.VISIBLE : View.GONE);
        boolean free = getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
        battery.setText(free ? R.string.battery_free : R.string.battery_bound);
        notices.setText(getSystemService(NotificationManager.class).areNotificationsEnabled() ? R.string.notices_on : R.string.notices_off);
        new Thread(() -> {
            String said;
            try {
                if (!new Runtime(this).usable()) return;
                String address = RoamService.accessAddress(), print = ssh.hostFingerprint();
                String where = address != null ? address : !settings.access() ? getString(R.string.off)
                        : ssh.vpnAddress() == null ? getString(R.string.no_vpn) : "…";
                said = getString(R.string.access_state, where, Ssh.PORT, Ssh.user(), print);
            } catch (Exception e) {
                return; // asked again in a moment
            }
            runOnUiThread(() -> access.setText(said));
        }, "settings-state").start();
    }

    private void set(String name, boolean on) {
        settings.store.edit().putBoolean(name, on).apply();
        RoamService.poke(this);
    }

    private void saveAccess(Switch allow) {
        String valid = Settings.parseKeys(keys.getText().toString());
        if (allow.isChecked() && (valid == null || valid.isEmpty())) {
            wrong(keysWrong, getString(valid == null ? R.string.bad_keys : R.string.no_keys));
            settings.store.edit().putBoolean("access", false).apply();
            allow.setChecked(false);
        } else {
            settings.store.edit().putString("keys", valid == null ? settings.keys() : valid).putBoolean("access", allow.isChecked()).apply();
            if (valid == null) wrong(keysWrong, getString(R.string.bad_keys)); else keysWrong.setVisibility(View.GONE);
        }
        RoamService.poke(this);
    }

    // ---- pairing

    private void pair() {
        String named = target.getText().toString().trim(), called = name.getText().toString().trim(), secret = password.getText().toString();
        Settings.Target wanted = Settings.parse(named);
        String wrong = wanted == null ? getString(R.string.bad_target) : !Settings.isName(called) ? getString(R.string.bad_name)
                : secret.isEmpty() ? getString(R.string.no_password) : null;
        if (wrong != null) { wrong(pairWrong, wrong); return; }
        int attempt = PAIRING.begin(new PairFlow.Wish(named, called, secret));
        if (attempt == 0) return;
        pairWrong.setVisibility(View.GONE);
        showPairing();
        Ssh ssh = new Ssh(getApplicationContext(), new Runtime(getApplicationContext()));
        background(getApplicationContext(), attempt, () -> {
            String key = ssh.scan(wanted), print = ssh.fingerprint(key);
            MAIN.post(() -> { if (PAIRING.found(attempt, key, print)) tellFront(); });
        });
    }

    /** The person says the key is the machine's: only now the password goes there. */
    private void trust() {
        PairFlow.Wish wish = PAIRING.wish();
        String key = PAIRING.hostKey();
        int attempt = PAIRING.trust();
        if (attempt == 0) return;
        showPairing();
        // not the screen's: it may be gone before the computer has answered
        Context app = getApplicationContext();
        Settings settings = new Settings(app);
        Ssh ssh = new Ssh(app, new Runtime(app));
        settings.store.edit().putBoolean("pairing", true).commit();
        background(app, attempt, () -> {
            boolean same = ssh.trusted(key) && settings.paired();
            Ssh.Pairing made = ssh.pair(Settings.parse(wish.target), key, wish.password, wish.name);
            settings.store.edit().putString("target", wish.target).putInt("port", made.port).putInt("backPort", made.back).putString("name", wish.name)
                    .putString("pairedKey", made.key).putInt("epoch", settings.epoch() + (same ? 0 : 1)).remove("pairing").commit();
            MAIN.post(() -> {
                if (!PAIRING.paired(attempt, made.link)) return;
                RoamService.show(app, true);
                tellFront();
            });
        });
    }

    private static void background(Context app, int attempt, Work work) {
        new Thread(() -> {
            String why;
            try {
                if (new Runtime(app).usable()) { work.run(); return; }
                why = "not ready";
            } catch (Exception e) {
                why = String.valueOf(e.getMessage());
            }
            String said = why;
            new Settings(app).store.edit().remove("pairing").commit();
            MAIN.post(() -> { if (PAIRING.failed(attempt, said)) tellFront(); });
        }, "pairing").start();
    }

    private static void tellFront() { if (front != null) front.showPairing(); }

    /** Brings the screen to where the pairing is, also one made while it ran. */
    private void showPairing() {
        PairFlow.Step step = PAIRING.step();
        pair.setEnabled(step == PairFlow.Step.IDLE);
        pair.setText(step == PairFlow.Step.IDLE ? R.string.pair : R.string.pairing);
        if (step != PairFlow.Step.IDLE || !PAIRING.trouble().isEmpty()) pairing.setVisibility(View.VISIBLE);
        if (step == PairFlow.Step.COMPARING && comparing == null) {
            comparing = new AlertDialog.Builder(this).setCancelable(false)
                    .setMessage(getString(R.string.compare, Settings.parse(PAIRING.wish().target).host, PAIRING.print()))
                    .setNegativeButton(android.R.string.cancel, (dialog, which) -> { comparing = null; PAIRING.refuse(); showPairing(); })
                    .setPositiveButton(R.string.trust, (dialog, which) -> { comparing = null; trust(); }).show();
        }
        if (!PAIRING.trouble().isEmpty()) {
            password.setText("");
            String said = PAIRING.trouble();
            Trouble kind = Trouble.of(said);
            wrong(pairWrong, said.equals("not ready") ? getString(R.string.not_ready) : kind == Trouble.DENIED ? getString(R.string.wrong_password)
                    : getString(kind == Trouble.NONE ? R.string.trouble_other : kind.text) + (kind == Trouble.OTHER ? "\n" + Trouble.details(said) : ""));
        }
        if (PAIRING.takeDone()) {
            password.setText("");
            android.widget.Toast.makeText(this, R.string.pair_done, android.widget.Toast.LENGTH_LONG).show();
            pairing.setVisibility(View.GONE);
            showState();
            String signIn = PAIRING.takeLink();
            if (signIn != null) open(Uri.parse(signIn));
        }
    }

    private void askUnpair() {
        new AlertDialog.Builder(this).setTitle(R.string.unpair).setMessage(getString(R.string.unpair_ask, settings.name()))
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.unpair, (dialog, which) -> {
                    // the epoch: the page's sign-in to that computer goes, too
                    settings.store.edit().remove("pairedKey").remove("name").remove("backPort").putBoolean("central", false)
                            .putInt("epoch", settings.epoch() + 1).commit();
                    RoamService.show(this, false);
                    work(ssh::forget);
                    showState();
                }).show();
    }

    /** The link names the other Roam by its own address; here the same page is at the tunnel's end. */
    private void openLink() {
        Uri uri = Uri.parse(link.getText().toString().trim());
        String path = String.valueOf(uri.getEncodedPath());
        if (!settings.paired() || uri.getEncodedFragment() == null || !path.startsWith("/_pi-roam/sign-in/")) {
            wrong(linkWrong, getString(R.string.bad_link));
            return;
        }
        link.setText("");
        RoamService.show(this, true);
        open(uri);
    }

    private void open(Uri uri) {
        startActivity(new Intent(this, MainActivity.class)
                .putExtra(MainActivity.LINK, settings.origin(true) + uri.getEncodedPath() + "#" + uri.getEncodedFragment()));
        finish();
    }

    // ---- diagnosis

    /** What is known of how the app runs, without a name, an address or a word of anybody's. */
    private String report() throws Exception {
        android.content.pm.PackageInfo web = android.webkit.WebView.getCurrentWebViewPackage();
        android.content.pm.PackageInfo app = getPackageManager().getPackageInfo(getPackageName(), 0);
        String unknown = getString(R.string.unknown);
        Trouble kind = Trouble.of(RoamService.state() == RoamService.State.CONNECTING || RoamService.state() == RoamService.State.FAILED ? RoamService.detail() : "");
        StringBuilder said = new StringBuilder();
        said.append("Pi Roam Mobile ").append(app.versionName).append(" (").append(app.versionCode).append(")\n")
                .append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
                .append("WebView ").append(web == null ? unknown : web.versionName).append('\n')
                .append(getString(R.string.diagnosis_storage, getFilesDir().getUsableSpace() >> 20)).append('\n')
                .append(getString(settings.central() ? R.string.computer_roam : R.string.phone_roam)).append(": ").append(RoamService.state())
                .append(kind == Trouble.NONE ? "" : " (" + kind + ")").append('\n')
                .append(getString(settings.paired() ? RoamService.tunnelUp() ? R.string.diagnosis_paired_up : R.string.diagnosis_paired_down : R.string.paired_none)).append("\n");
        File log = new File(getFilesDir(), "log/app.log"), before = new File(log.getPath() + ".1");
        String all = (before.isFile() ? Runtime.read(before) + "\n" : "") + (log.isFile() ? Runtime.read(log) : "");
        List<Diagnosis.Entry> entries = Diagnosis.of(all);
        section(said, R.string.diagnosis_starts, Diagnosis.last(entries, 15, Diagnosis.Event.STARTED, Diagnosis.Event.RESTARTED, Diagnosis.Event.STOPPED,
                Diagnosis.Event.SERVER, Diagnosis.Event.SERVER_FAILED, Diagnosis.Event.INSTALLED, Diagnosis.Event.UPDATE_FAILED));
        section(said, R.string.diagnosis_tunnel, Diagnosis.last(entries, 10, Diagnosis.Event.TUNNEL, Diagnosis.Event.TUNNEL_ENDED));
        section(said, R.string.diagnosis_gaps, Diagnosis.last(entries, 10, Diagnosis.Event.GAP));
        return said.toString().trim();
    }

    private void section(StringBuilder said, int title, List<Diagnosis.Entry> entries) {
        said.append('\n').append(getString(title)).append('\n');
        if (entries.isEmpty()) said.append(getString(R.string.unknown)).append('\n');
        for (Diagnosis.Entry entry : entries) {
            said.append(entry.time).append("  ").append(getString(entry.event.text));
            if (entry.number >= 0) said.append(entry.event == Diagnosis.Event.GAP ? " (" + entry.number + " s)" : " (" + entry.number + " ms)");
            if (entry.trouble != Trouble.NONE) said.append(" (").append(entry.trouble).append(')');
            said.append('\n');
        }
    }

    // ---- the page's parts

    /** Opens the first of Android's screens this phone has, else says the way in words. */
    private void openFirst(int way, Intent... screens) {
        for (Intent screen : screens) {
            if (screen == null) continue;
            try {
                startActivity(screen);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) { }
        }
        new AlertDialog.Builder(this).setMessage(way).setPositiveButton(android.R.string.ok, null).show();
    }

    private Intent details() {
        return new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
    }

    private void languages() {
        String[] tags = {"", "de", "en"}, names = {getString(R.string.language_phone), "Deutsch", "English"};
        RadioGroup languages = new RadioGroup(this);
        for (int i = 0; i < tags.length; i++) {
            String tag = tags[i];
            RadioButton choice = new RadioButton(this);
            choice.setId(View.generateViewId());
            choice.setSaveEnabled(false); // its id is another's in the next screen
            choice.setText(names[i]);
            languages.addView(choice);
            if (tag.equals(Settings.language(this))) languages.check(choice.getId());
            choice.setOnClickListener(v -> {
                if (tag.equals(Settings.language(this))) return;
                settings.store.edit().putString("language", tag).commit();
                RoamService.speak();
                recreate();
            });
        }
        page.addView(languages);
    }

    private void work(Work work) {
        new Thread(() -> {
            String why;
            try {
                work.run();
                return;
            } catch (Exception e) {
                why = Trouble.details(String.valueOf(e.getMessage()));
            }
            String words = why;
            runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) new AlertDialog.Builder(this).setMessage(getString(R.string.trouble_other) + "\n\n" + words).setPositiveButton(android.R.string.ok, null).show(); });
        }, "settings").start();
    }

    /** A part of its own that can be shown and hidden; what follows goes into it. */
    private LinearLayout group(LinearLayout in) {
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        in.addView(group);
        page = group;
        return group;
    }

    private static void fold(View part) { part.setVisibility(part.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE); }

    private void heading(int text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(20);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(0, 64, 0, 12);
        if (Build.VERSION.SDK_INT >= 28) view.setAccessibilityHeading(true);
        page.addView(view);
    }

    private void text(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setPadding(0, 16, 0, 8);
        page.addView(view);
    }

    private TextView code() {
        TextView view = new TextView(this);
        view.setTextSize(14);
        view.setTextIsSelectable(true);
        view.setPadding(0, 12, 0, 12);
        page.addView(view);
        return view;
    }

    private EditText field(int id, int label, String value, int type) {
        TextView above = new TextView(this);
        above.setText(label);
        above.setPadding(0, 16, 0, 8);
        above.setLabelFor(id);
        page.addView(above);
        EditText view = new EditText(this);
        view.setId(id);
        view.setInputType(InputType.TYPE_CLASS_TEXT | type);
        view.setText(value);
        page.addView(view);
        return view;
    }

    /** Neither the saved screen nor a password store keeps what is in it. */
    private static void secret(EditText field) {
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    }

    /** The place for what is wrong with these fields; it stays until one of them changes. */
    private TextView wrong(EditText... fields) {
        TextView view = new TextView(this);
        view.setTextColor(0xFFE05555);
        view.setPadding(0, 8, 0, 8);
        view.setVisibility(View.GONE);
        view.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        page.addView(view);
        for (EditText field : fields) field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) {
                if (!field.hasFocus()) return; // the app's own change
                view.setVisibility(View.GONE);
                if (view == pairWrong) PAIRING.forgive();
            }
        });
        return view;
    }

    private static void wrong(TextView place, String words) {
        place.setText(words);
        place.setVisibility(View.VISIBLE);
    }

    private CheckBox check(int label, String name) { return check(label, name, true); }

    private CheckBox check(int label, String name, boolean without) {
        CheckBox box = new CheckBox(this);
        box.setText(label);
        box.setChecked(settings.store.getBoolean(name, without));
        box.setOnCheckedChangeListener((view, on) -> set(name, on));
        page.addView(box);
        return box;
    }

    private Button button(int label, Runnable press) {
        Button view = new Button(this);
        view.setText(label);
        view.setOnClickListener(v -> press.run());
        page.addView(view, new LinearLayout.LayoutParams(-2, -2));
        return view;
    }
}
