// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.SystemClock;
import android.view.Display;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

/** Android controls for the running iOS window and its display/audio diagnostics. */
final class HostControls {
    private HostControls() { }

    static void show(MainActivity activity, PanelView panel, SessionMode session) {
        SharedPreferences preferences = DisplayPreferences.settings(activity);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        content.setPadding(padding, 0, padding, 0);

        TextView status = new TextView(activity);
        status.setPadding(0, 0, 0, padding / 2);
        content.addView(status);
        TextView title = new TextView(activity);
        title.setText(R.string.lab_brightness);
        content.addView(title);
        SeekBar brightness = new SeekBar(activity);
        brightness.setMax(100);
        int saved = preferences.getInt(DisplayPreferences.BRIGHTNESS, -1);
        int system = android.provider.Settings.System.getInt(activity.getContentResolver(),
                android.provider.Settings.System.SCREEN_BRIGHTNESS, 128);
        brightness.setProgress(saved < 0 ? Math.max(0, Math.min(100, Math.round(system * 100f / 255))) : saved);
        brightness.setContentDescription(activity.getText(R.string.lab_brightness));
        content.addView(brightness);

        Button reset = new Button(activity);
        reset.setText(R.string.lab_brightness_auto);
        content.addView(reset);
        Button rate = new Button(activity);
        rate.setText(activity.getString(R.string.lab_refresh_button, refreshLabel(activity)));
        content.addView(rate);
        Button output = new Button(activity);
        updateOutputLabel(activity, output);
        output.setOnClickListener(v -> chooseOutput(activity, output));
        if (Device.current(activity) == Device.PHONE) content.addView(output);

        Switch cpu = new Switch(activity);
        cpu.setText(R.string.lab_cpu);
        cpu.setChecked(preferences.getBoolean(DisplayPreferences.CPU, false));
        cpu.setOnCheckedChangeListener((view, checked) ->
                preferences.edit().putBoolean(DisplayPreferences.CPU, checked).apply());
        content.addView(cpu);
        Switch diagnostics = new Switch(activity);
        diagnostics.setText(R.string.lab_diagnostics_overlay);
        diagnostics.setChecked(preferences.getBoolean(DisplayPreferences.OVERLAY, false));
        diagnostics.setOnCheckedChangeListener((view, enabled) -> {
            preferences.edit().putBoolean(DisplayPreferences.OVERLAY, enabled).apply();
            activity.setDiagnostics(enabled);
        });
        content.addView(diagnostics);
        Switch mute = new Switch(activity);
        mute.setText(R.string.lab_mute);
        mute.setChecked(preferences.getBoolean(DisplayPreferences.MUTE, false));
        mute.setOnCheckedChangeListener((view, enabled) -> {
            preferences.edit().putBoolean(DisplayPreferences.MUTE, enabled).apply();
            activity.muteAudio(enabled);
        });
        content.addView(mute);
        Button services = new Button(activity);
        services.setText(R.string.lab_apple_services);
        content.addView(services);
        Button home = new Button(activity);
        home.setText(R.string.lab_ios_home);
        content.addView(home);
        LinearLayout files = new LinearLayout(activity);
        Button importFile = new Button(activity);
        importFile.setText(R.string.lab_import);
        files.addView(importFile, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button exportFile = new Button(activity);
        exportFile.setText(R.string.lab_export);
        files.addView(exportFile, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        content.addView(files);
        TextView restartNote = new TextView(activity);
        restartNote.setText(R.string.lab_restart_note);
        content.addView(restartNote);

        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        scroll.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.lab_controls)
                .setView(scroll)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.lab_restart, (d, w) -> activity.restartGuest())
                .setNegativeButton(R.string.lab_pin, (d, w) -> activity.explainPin(session))
                .create();
        dialog.show();
        home.setOnClickListener(v -> {
            dialog.dismiss();
            activity.showIosHome();
        });
        services.setOnClickListener(v -> {
            dialog.dismiss();
            activity.showAppleServices();
        });
        importFile.setOnClickListener(v -> {
            dialog.dismiss();
            activity.chooseImport(session);
        });
        exportFile.setOnClickListener(v -> {
            dialog.dismiss();
            activity.chooseExport(session);
        });
        DisplayPreferences.brightness(dialog.getWindow(), saved);
        brightness.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                DisplayPreferences.brightness(activity.getWindow(), progress);
                DisplayPreferences.brightness(dialog.getWindow(), progress);
                preferences.edit().putInt(DisplayPreferences.BRIGHTNESS, progress).apply();
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) { }

            @Override
            public void onStopTrackingTouch(SeekBar bar) { }
        });
        reset.setOnClickListener(v -> {
            DisplayPreferences.brightness(activity.getWindow(), -1);
            DisplayPreferences.brightness(dialog.getWindow(), -1);
            preferences.edit().remove(DisplayPreferences.BRIGHTNESS).apply();
        });
        rate.setOnClickListener(v -> chooseRefresh(activity, () ->
                rate.setText(activity.getString(R.string.lab_refresh_button, refreshLabel(activity)))));

        final class Meter implements Runnable {
            private long lastTime, lastNative, lastSocket;

            @Override
            public void run() {
                long now = SystemClock.uptimeMillis();
                long nativeFrames = DisplayLink.frames(), socketFrames = panel.socketFrames();
                Display display = panel.getDisplay();
                float hz = display == null ? 0 : display.getRefreshRate();
                BatteryManager battery = activity.getSystemService(BatteryManager.class);
                int percent = battery == null ? -1 : battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                String level = percent >= 0 && percent <= 100 ? percent + "%" : "—";
                String frames = activity.getString(R.string.lab_wait_frames);
                if (lastTime != 0 && now > lastTime) {
                    long gpu = Math.max(0, nativeFrames - lastNative), socket = Math.max(0, socketFrames - lastSocket);
                    frames = activity.getString(R.string.lab_frame_counts,
                            1000f * gpu / (now - lastTime), 1000f * socket / (now - lastTime));
                }
                status.setText(activity.getString(R.string.lab_status, hz, level, frames));
                lastTime = now;
                lastNative = nativeFrames;
                lastSocket = socketFrames;
                status.postDelayed(this, 1000);
            }
        }
        Meter meter = new Meter();
        meter.run();
        dialog.setOnDismissListener(d -> status.removeCallbacks(meter));
    }

    private static void updateOutputLabel(MainActivity activity, Button output) {
        int scale = DisplayPreferences.settings(activity).getInt(DisplayPreferences.OUTPUT_SCALE, 100);
        output.setText(activity.getString(R.string.lab_gpu_output_current, scale));
    }

    private static void chooseOutput(MainActivity activity, Button output) {
        SharedPreferences preferences = DisplayPreferences.settings(activity);
        int[] values = {100, 85, 75};
        String[] labels = {"100%", "85%", "75%"};
        int selected = preferences.getInt(DisplayPreferences.OUTPUT_SCALE, 100);
        new AlertDialog.Builder(activity).setTitle(R.string.lab_gpu_output)
                .setSingleChoiceItems(labels, selected == 85 ? 1 : selected == 75 ? 2 : 0, (dialog, index) -> {
                    preferences.edit().putInt(DisplayPreferences.OUTPUT_SCALE, values[index]).apply();
                    updateOutputLabel(activity, output);
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    static String refreshLabel(Context context) {
        switch (DisplayPreferences.settings(context).getInt(DisplayPreferences.HZ, 0)) {
            case 60: return "60 Hz";
            case 120: return "120 Hz";
            default: return context.getString(R.string.lab_refresh_auto);
        }
    }

    static void chooseRefresh(MainActivity activity, Runnable changed) {
        SharedPreferences preferences = DisplayPreferences.settings(activity);
        int[] rates = {0, 60, 120};
        String[] labels = {activity.getString(R.string.lab_refresh_auto), "60 Hz", "120 Hz"};
        int saved = preferences.getInt(DisplayPreferences.HZ, 0);
        new AlertDialog.Builder(activity).setTitle(R.string.lab_refresh)
                .setSingleChoiceItems(labels, saved == 60 ? 1 : saved == 120 ? 2 : 0, (dialog, selected) -> {
                    preferences.edit().putInt(DisplayPreferences.HZ, rates[selected]).apply();
                    activity.applyRefreshPreference();
                    changed.run();
                    dialog.dismiss();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }
}

