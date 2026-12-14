package com.gana.flash;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** The one screen of the app: permissions, start/stop, and a box to test commands by typing. */
public class MainActivity extends Activity {

    private TextView statusView;

    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            statusView.setText(i.getStringExtra(FlashService.EXTRA_TEXT));
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        int pad = dp(20);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("⚡ Flash");
        title.setTextSize(32);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(title);

        statusView = new TextView(this);
        statusView.setTextSize(18);
        statusView.setPadding(0, dp(8), 0, dp(16));
        col.addView(statusView);

        col.addView(button("1. Grant permissions", v -> askPermissions()));
        col.addView(button("2. Keep Flash running in background", v -> askBatteryExemption()));
        col.addView(button("Start Flash", v -> startFlash()));
        col.addView(button("Stop Flash", v -> {
            if (FlashService.running) {
                startService(new Intent(this, FlashService.class).setAction(FlashService.ACTION_STOP));
            }
        }));

        SharedPreferences prefs = getSharedPreferences(FlashService.PREFS, MODE_PRIVATE);
        CheckBox quiet = new CheckBox(this);
        quiet.setText("Silence the listening beep (mutes media while Flash listens)");
        quiet.setChecked(prefs.getBoolean(FlashService.PREF_QUIET, true));
        quiet.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean(FlashService.PREF_QUIET, on).apply());
        col.addView(quiet);

        TextView testLabel = new TextView(this);
        testLabel.setText("\nTest a command by typing (no need to say Flash):");
        col.addView(testLabel);

        EditText test = new EditText(this);
        test.setHint("e.g. call Amma");
        col.addView(test);
        col.addView(button("Run typed command", v -> {
            Intent i = new Intent(this, FlashService.class)
                    .setAction(FlashService.ACTION_TEXT)
                    .putExtra(FlashService.EXTRA_TEXT, test.getText().toString());
            if (FlashService.running) startService(i); else startForegroundService(i);
        }));

        TextView help = new TextView(this);
        help.setText("\nSay things like:\n"
                + "• Flash, call Amma\n"
                + "• Flash, message Ravi saying I'll be late\n"
                + "• Flash, send a message to Ravi  (it asks what to say)\n"
                + "• Flash, delete call history of Ravi  (it asks yes or no)\n"
                + "• Flash, stop\n\n"
                + "You can also say just \"Flash\", wait for \"Yes?\", then give the command.");
        col.addView(help);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(col);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        statusView.setText(FlashService.lastStatus);
        IntentFilter f = new IntentFilter(FlashService.ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statusReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(statusReceiver, f);
        }
    }

    @Override
    protected void onPause() {
        unregisterReceiver(statusReceiver);
        super.onPause();
    }

    private void startFlash() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Tap Grant permissions first", Toast.LENGTH_LONG).show();
            askPermissions();
            return;
        }
        startForegroundService(new Intent(this, FlashService.class));
    }

    private void askPermissions() {
        List<String> perms = new ArrayList<>();
        perms.add(Manifest.permission.RECORD_AUDIO);
        perms.add(Manifest.permission.CALL_PHONE);
        perms.add(Manifest.permission.SEND_SMS);
        perms.add(Manifest.permission.READ_CONTACTS);
        perms.add(Manifest.permission.READ_CALL_LOG);
        perms.add(Manifest.permission.WRITE_CALL_LOG);
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS);

        List<String> missing = new ArrayList<>();
        for (String p : perms) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        }
        if (missing.isEmpty()) {
            Toast.makeText(this, "All permissions granted", Toast.LENGTH_SHORT).show();
        } else {
            requestPermissions(missing.toArray(new String[0]), 1);
        }
    }

    private void askBatteryExemption() {
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm.isIgnoringBatteryOptimizations(getPackageName())) {
            Toast.makeText(this, "Already allowed", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    private Button button(String text, android.view.View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
