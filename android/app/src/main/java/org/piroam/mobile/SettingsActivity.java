package org.piroam.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** The machine this phone is paired with, and the SSH access for others. */
public final class SettingsActivity extends Activity {
    private interface Work { void run() throws Exception; }

    private Settings settings;
    private Ssh ssh;
    private LinearLayout page;
    private EditText target, name, password, link, keys;
    private TextView access, state, trouble;
    private CheckBox keysBack;
    private Button pair;
    private boolean shown;
    private LinearLayout paired;
    private final Runnable refresh = this::showState;

    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Settings.inLanguage(base)); }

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

        trouble = code();
        heading(R.string.pair_title);
        text(getString(R.string.pair_note));
        target = field(R.string.target, settings.store.getString("target", ""), InputType.TYPE_TEXT_VARIATION_URI);
        name = field(R.string.name, settings.name(), InputType.TYPE_TEXT_VARIATION_URI);
        password = field(R.string.password, "", InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pair = button(R.string.pair, this::check);
        LinearLayout whole = page;
        paired = new LinearLayout(this);
        paired.setOrientation(LinearLayout.VERTICAL);
        whole.addView(paired);
        page = paired;
        state = code();
        CheckBox back = new CheckBox(this);
        back.setText(R.string.back);
        back.setChecked(settings.store.getBoolean("back", true));
        back.setOnCheckedChangeListener((view, on) -> set("back", on));
        page.addView(back);
        CheckBox keep = new CheckBox(this);
        keep.setText(R.string.keep_local);
        keep.setChecked(settings.store.getBoolean("local", true));
        keep.setOnCheckedChangeListener((view, on) -> set("local", on));
        page.addView(keep);
        link = field(R.string.link, "", InputType.TYPE_TEXT_VARIATION_URI);
        button(R.string.open_link, this::openLink);
        button(R.string.unpair, () -> {
            // the epoch: the page's sign-in to that computer goes, too
            settings.store.edit().remove("pairedKey").remove("name").remove("backPort").putBoolean("central", false)
                    .putInt("epoch", settings.epoch() + 1).commit();
            RoamService.show(this, false);
            work(ssh::forget);
            showState();
        });
        page = whole;

        heading(R.string.access);
        text(getString(R.string.access_note));
        Switch allow = new Switch(this);
        allow.setText(R.string.access_on);
        allow.setChecked(settings.store.getBoolean("access", false));
        page.addView(allow);
        keys = field(R.string.keys, settings.keys(), InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        keys.setTypeface(Typeface.MONOSPACE);
        keys.setTextSize(12);
        button(R.string.save, () -> saveAccess(allow));
        // at once, as switches do; on needs a key
        allow.setOnCheckedChangeListener((view, on) -> saveAccess(allow));
        keysBack = new CheckBox(this);
        keysBack.setText(R.string.keys_back);
        keysBack.setChecked(settings.store.getBoolean("keysBack", false));
        keysBack.setOnCheckedChangeListener((view, on) -> set("keysBack", on));
        page.addView(keysBack);
        access = code();

        heading(R.string.language);
        String[] tags = {"", "de", "en"}, names = {getString(R.string.language_phone), "Deutsch", "English"};
        android.widget.RadioGroup languages = new android.widget.RadioGroup(this);
        for (int i = 0; i < tags.length; i++) {
            String tag = tags[i];
            android.widget.RadioButton choice = new android.widget.RadioButton(this);
            choice.setId(View.generateViewId());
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
        text(getString(R.string.language_note));

        button(R.string.licenses, () -> work(() -> {
            String notices = new Runtime(this).asset("notices.txt");
            runOnUiThread(() -> { if (!isFinishing()) new AlertDialog.Builder(this).setTitle(R.string.licenses).setMessage(notices).setPositiveButton(android.R.string.ok, null).show(); });
        }));
    }

    @Override
    protected void onStart() {
        super.onStart();
        shown = true;
        showState();
    }

    @Override
    protected void onStop() {
        shown = false;
        page.removeCallbacks(refresh);
        super.onStop();
    }

    private void set(String name, boolean on) {
        settings.store.edit().putBoolean(name, on).apply();
        RoamService.poke(this);
    }

    private void saveAccess(Switch allow) {
        String valid = Settings.parseKeys(keys.getText().toString());
        if (allow.isChecked() && (valid == null || valid.isEmpty())) {
            say(getString(valid == null ? R.string.bad_keys : R.string.no_keys));
            settings.store.edit().putBoolean("access", false).apply();
            allow.setChecked(false);
        } else {
            settings.store.edit().putString("keys", valid == null ? settings.keys() : valid).putBoolean("access", allow.isChecked()).apply();
            if (valid == null) say(getString(R.string.bad_keys));
        }
        RoamService.poke(this);
        page.postDelayed(refresh, 2500);
    }

    private void showState() {
        page.removeCallbacks(refresh);
        if (shown) page.postDelayed(refresh, 3000);
        paired.setVisibility(settings.paired() ? View.VISIBLE : View.GONE);
        keysBack.setVisibility(settings.paired() ? View.VISIBLE : View.GONE);
        trouble.setText(RoamService.trouble() == null ? "" : getString(R.string.update_failed, RoamService.trouble()));
        trouble.setVisibility(RoamService.trouble() == null ? View.GONE : View.VISIBLE);
        work(() -> {
            String address = RoamService.accessAddress(), print = ssh.hostFingerprint();
            String where = address != null ? address : !settings.access() ? getString(R.string.off)
                    : ssh.vpnAddress() == null ? getString(R.string.no_vpn) : "…";
            boolean up = settings.paired() && RoamService.tunnelUp();
            runOnUiThread(() -> {
                state.setText(getString(up ? R.string.paired_up : R.string.paired_down, settings.store.getString("target", ""), settings.name()));
                access.setText(getString(R.string.access_state, where, Ssh.PORT, Ssh.user(), print));
            });
        });
    }

    /** Has a person compare the machine's host key before the password goes there. */
    private void check() {
        String named = target.getText().toString().trim(), secret = password.getText().toString();
        Settings.Target wanted = Settings.parse(named);
        if (wanted == null) { say(getString(R.string.bad_target)); return; }
        String called = name.getText().toString().trim();
        if (!Settings.isName(called)) { say(getString(R.string.bad_name)); return; }
        if (secret.isEmpty()) { say(getString(R.string.no_password)); return; }
        busy(true);
        work(() -> {
            String scanned;
            try {
                scanned = ssh.scan(wanted);
            } catch (java.io.IOException e) {
                throw new java.io.IOException(getString(R.string.unreachable, wanted.host));
            }
            String found = scanned, print = ssh.fingerprint(found);
            runOnUiThread(() -> {
                busy(false);
                if (isFinishing()) return;
                new AlertDialog.Builder(this).setMessage(getString(R.string.compare, wanted.host, print))
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.trust, (dialog, button) -> pair(wanted, named, found, secret, called)).show();
            });
        }, () -> busy(false));
    }

    private void pair(Settings.Target wanted, String named, String hostKey, String secret, String called) {
        busy(true);
        work(() -> {
            Ssh.Pairing made;
            boolean same;
            try {
                same = ssh.trusted(hostKey) && settings.paired();
                made = ssh.pair(wanted, hostKey, secret, called);
            } catch (java.io.IOException e) {
                String why = String.valueOf(e.getMessage());
                runOnUiThread(() -> {
                    busy(false);
                    password.setText("");
                    say(why.contains("NAME_TAKEN") ? getString(R.string.name_taken, called) : why.contains("Permission denied") ? getString(R.string.wrong_password) : getString(R.string.pair_failed, why));
                });
                return;
            }
            settings.store.edit().putString("target", named).putInt("port", made.port).putInt("backPort", made.back).putString("name", called).putString("pairedKey", made.key)
                    .putInt("epoch", settings.epoch() + (same ? 0 : 1)).commit();
            runOnUiThread(() -> {
                busy(false);
                password.setText("");
                say(getString(R.string.pair_done));
                RoamService.show(this, true);
                showState();
                if (made.link != null) open(Uri.parse(made.link));
            });
        }, () -> busy(false));
    }

    private void busy(boolean on) {
        pair.setEnabled(!on);
        pair.setText(on ? R.string.pairing : R.string.pair);
    }

    /** The link names the other Roam by its own address; here the same page is at the tunnel's end. */
    private void openLink() {
        Uri uri = Uri.parse(link.getText().toString().trim());
        String path = String.valueOf(uri.getEncodedPath());
        if (!settings.paired() || uri.getEncodedFragment() == null || !path.startsWith("/_pi-roam/sign-in/")) {
            say(getString(R.string.bad_link));
            return;
        }
        link.setText("");
        RoamService.show(this, true);
        open(uri);
    }

    private void open(Uri uri) {
        startActivity(new Intent(this, MainActivity.class)
                .putExtra(MainActivity.LINK, settings.origin() + uri.getEncodedPath() + "#" + uri.getEncodedFragment()));
        finish();
    }

    private void work(Work work) { work(work, () -> { }); }

    /** Off the main thread; a failure is shown, after `failed`. */
    private void work(Work work, Runnable failed) {
        new Thread(() -> {
            String why;
            try {
                if (new Runtime(this).usable()) { work.run(); return; }
                why = getString(R.string.not_ready);
            } catch (Exception e) {
                why = String.valueOf(e.getMessage());
            }
            String words = why;
            runOnUiThread(() -> { failed.run(); say(words); });
        }, "settings").start();
    }

    private void say(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    private void heading(int text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(20);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(0, page.getChildCount() == 0 ? 0 : 64, 0, 12);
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
        view.setTypeface(Typeface.MONOSPACE);
        view.setTextSize(12);
        view.setTextIsSelectable(true);
        view.setPadding(0, 12, 0, 12);
        page.addView(view);
        return view;
    }

    private EditText field(int label, String value, int type) {
        text(getString(label));
        EditText view = new EditText(this);
        view.setInputType(type == InputType.TYPE_CLASS_NUMBER ? type : InputType.TYPE_CLASS_TEXT | type);
        view.setText(value);
        view.setContentDescription(getString(label));
        page.addView(view);
        return view;
    }

    private Button button(int label, Runnable press) {
        Button view = new Button(this);
        view.setText(label);
        view.setOnClickListener(v -> press.run());
        page.addView(view, new LinearLayout.LayoutParams(-2, -2));
        return view;
    }
}
