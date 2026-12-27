package org.piroam.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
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
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Which Roam the app shows, the tunnel to another machine's, and the SSH access to this phone. */
public final class SettingsActivity extends Activity {
    private interface Work { void run() throws Exception; }

    private Settings settings;
    private Ssh ssh;
    private LinearLayout page;
    private EditText target, port, link, keys;
    private TextView keyLine, access;
    private RadioButton local, central;
    private final Runnable refresh = this::showAccess;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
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

        heading(R.string.show);
        RadioGroup which = new RadioGroup(this);
        local = new RadioButton(this);
        local.setId(View.generateViewId());
        local.setText(R.string.show_local);
        central = new RadioButton(this);
        central.setId(View.generateViewId());
        central.setText(R.string.show_central);
        which.addView(local);
        which.addView(central);
        page.addView(which);
        which.check(settings.central() ? central.getId() : local.getId());
        LinearLayout whole = page, there = new LinearLayout(this);
        there.setOrientation(LinearLayout.VERTICAL);
        whole.addView(there);
        page = there;
        target = field(R.string.target, settings.store.getString("target", ""), InputType.TYPE_TEXT_VARIATION_URI);
        port = field(R.string.port, String.valueOf(settings.port()), InputType.TYPE_CLASS_NUMBER);
        text(getString(R.string.key_line));
        keyLine = code();
        button(R.string.copy, () -> copy(keyLine.getText()));
        button(R.string.check, this::check);
        link = field(R.string.link, "", InputType.TYPE_TEXT_VARIATION_URI);
        button(R.string.open_link, this::openLink);
        CheckBox keep = new CheckBox(this);
        keep.setText(R.string.keep_local);
        keep.setChecked(settings.store.getBoolean("local", true));
        keep.setOnCheckedChangeListener((view, on) -> { settings.store.edit().putBoolean("local", on).apply(); RoamService.poke(this); });
        page.addView(keep);
        page = whole;
        there.setVisibility(settings.central() ? View.VISIBLE : View.GONE);
        which.setOnCheckedChangeListener((group, id) -> {
            there.setVisibility(id == central.getId() ? View.VISIBLE : View.GONE);
            // the other machine counts once its key was checked; one checked before is shown again at once
            boolean on = id == central.getId() && settings.store.getBoolean("trusted", false);
            settings.store.edit().putBoolean("central", on).apply();
            RoamService.poke(this);
        });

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
        access = code();
    }

    @Override
    protected void onStart() {
        super.onStart();
        showAccess();
        work(() -> {
            String line = ssh.tunnelKeyLine(settings.port());
            runOnUiThread(() -> keyLine.setText(line));
        });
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

    private void showAccess() {
        work(() -> {
            String address = RoamService.accessAddress(), print = ssh.hostFingerprint();
            String where = address != null ? address : !settings.access() ? getString(R.string.off)
                    : ssh.vpnAddress() == null ? getString(R.string.no_vpn) : "…";
            runOnUiThread(() -> access.setText(getString(R.string.access_state, where, Ssh.PORT, Ssh.user(), print)));
        });
    }

    private void check() {
        Settings.Target wanted = Settings.parse(target.getText().toString());
        if (wanted == null) { say(getString(R.string.bad_target)); return; }
        int there;
        try { there = Integer.parseInt(port.getText().toString()); } catch (NumberFormatException e) { there = 0; }
        if (there < 1024 || there > 65535 || there == Runtime.PORT || there == Ssh.PORT) { say(getString(R.string.bad_port)); return; }
        int number = there;
        work(() -> {
            String line = ssh.tunnelKeyLine(number), found;
            try {
                found = ssh.scan(wanted);
            } catch (java.io.IOException e) {
                runOnUiThread(() -> say(getString(R.string.unreachable, wanted.host)));
                return;
            }
            String print = ssh.fingerprint(found);
            runOnUiThread(() -> {
                keyLine.setText(line);
                if (isFinishing()) return;
                new AlertDialog.Builder(this).setMessage(getString(R.string.compare, wanted.host, print))
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.trust, (dialog, button) -> work(() -> {
                            ssh.trust(found);
                            settings.store.edit().putString("target", target.getText().toString().trim()).putInt("port", number)
                                    .putBoolean("trusted", true).putBoolean("central", true).commit();
                            RoamService.poke(this);
                        })).show();
            });
        });
    }

    /** The link names the other Roam by its own address; here the same page is at the tunnel's end. */
    private void openLink() {
        Uri uri = Uri.parse(link.getText().toString().trim());
        String path = String.valueOf(uri.getEncodedPath());
        if (!settings.central() || uri.getEncodedFragment() == null || !path.startsWith("/_pi-roam/sign-in/")) {
            say(getString(R.string.bad_link));
            return;
        }
        link.setText("");
        startActivity(new Intent(this, MainActivity.class)
                .putExtra(MainActivity.LINK, settings.origin() + path + "#" + uri.getEncodedFragment()));
        finish();
    }

    /** Off the main thread; a failure is shown. */
    private void work(Work work) {
        new Thread(() -> {
            try {
                if (!new Runtime(this).installed()) runOnUiThread(() -> say(getString(R.string.not_ready))); else work.run();
            } catch (Exception e) {
                runOnUiThread(() -> say(String.valueOf(e.getMessage())));
            }
        }, "settings").start();
    }

    private void copy(CharSequence text) {
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Pi Roam", text));
        say(getString(R.string.copied));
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

    private void button(int label, Runnable press) {
        Button view = new Button(this);
        view.setText(label);
        view.setOnClickListener(v -> press.run());
        page.addView(view, new LinearLayout.LayoutParams(-2, -2));
    }
}
