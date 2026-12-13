// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.view.Gravity;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedDispatcher;

/**
 * The iPhone (or the Apple Watch: Device) that runs on this device: boots it (Kernel) and shows its screen, on the whole
 * of this one's, with its sound. The Android volume keys are the phone's volume keys; there
 * is no side button (iOS is set not to lock: tools/fwprep/data.go).
 */
public final class MainActivity extends Activity {
    /** Wait before re-hiding unexpectedly visible bars so transient swipe peeks are not fought. */
    private static final long IMMERSIVE_REHIDE_DELAY_MS = 2000;

    private PanelLink link;
    private AudioLink sound;
    private CameraLink camera;
    private VolumeLink volume;          // iOS's volume, for the phone's media volume
    private android.media.AudioManager audio;
    private int maxVolume;
    private float guestVolume = -1;  // iOS's, the last said
    private float sentVolume = -1;   // what the phone last told iOS
    private volatile long guestAt;   // when iOS's last came
    private PanelView panel;
    private HomeReady homeReady;
    private boolean watch;
    private SessionMode session;
    private Button controls;
    private boolean restarting;
    private int visibleBoot;
    private TextView meterLabel;
    private SessionMeter meter;
    private static final int IMPORT_FILE = 35, EXPORT_FILE = 36;
    private String exportFile;

    /** The watch's case around its panel, with the Digital Crown and the side button (WatchCase). */
    private android.view.View withWatchCase(PanelView panel) {
        android.widget.FrameLayout all = new android.widget.FrameLayout(this);
        all.addView(panel);
        all.addView(new WatchCase(this, panel, () -> link));
        return all;
    }

    private final Runnable reapplyImmersive = () -> {
        if (!hasWindowFocus() || isFinishing() || isInMultiWindowMode()) return;
        if (Build.VERSION.SDK_INT >= 30 && !shouldRehideSystemBarsApi30()) return;
        applyImmersiveMode();
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) exportFile = savedInstanceState.getString("export-file");
        if (Setup.needed(this)) {  // a device not set up yet: the guide first
            startActivity(new android.content.Intent(this, SetupActivity.class));
            finish();
            return;
        }
        BatteryLink.start(this);  // the phone's battery, for the iOS running here
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // The whole screen, under the system bars and around a camera cutout, as the
        // phone's own panel goes around its.
        if (Build.VERSION.SDK_INT >= 28) configureDisplayCutout();
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);

        audio = getSystemService(android.media.AudioManager.class);
        maxVolume = Math.max(1, audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC));
        panel = new PanelView(this);
        link = new PanelLink(panel);
        panel.setLink(link);
        watch = Device.current(this) == Device.WATCH;
        // The watch's system has no daemon of ours to say its face is up (PanelView waits instead).
        if (!watch) homeReady = new HomeReady(this, panel);
        session = new SessionMode(this, panel, this::moveBehind);
        FrameLayout screen = new FrameLayout(this);
        screen.addView(watch ? withWatchCase(panel) : panel, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        controls = new Button(this);
        controls.setText(R.string.lab_open_controls);
        controls.setTextSize(12);
        controls.setContentDescription(getText(R.string.lab_controls));
        controls.setAlpha(0.82f);
        controls.setOnClickListener(v -> showControls());
        FrameLayout.LayoutParams button = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.RIGHT);
        int margin = Math.round(12 * getResources().getDisplayMetrics().density);
        button.setMargins(margin, margin / 2, margin, 0);
        screen.addView(controls, button);
        if (Build.VERSION.SDK_INT >= 28) screen.setOnApplyWindowInsetsListener((view, insets) -> {
            android.view.DisplayCutout cutout = insets.getDisplayCutout();
            int safeTop = cutout == null ? 0 : cutout.getSafeInsetTop();
            FrameLayout.LayoutParams overlay = (FrameLayout.LayoutParams) meterLabel.getLayoutParams();
            int top = safeTop + margin / 2;
            if (button.topMargin != top) {
                button.topMargin = top;
                controls.setLayoutParams(button);
            }
            if (overlay.topMargin != top) {
                overlay.topMargin = top;
                meterLabel.setLayoutParams(overlay);
            }
            return insets;
        });
        meterLabel = new TextView(this);
        meterLabel.setTextColor(android.graphics.Color.WHITE);
        meterLabel.setTextSize(12);
        meterLabel.setPadding(margin / 2, margin / 3, margin / 2, margin / 3);
        meterLabel.setBackgroundColor(0xB0000000);
        meterLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        meterLabel.setVisibility(View.GONE);
        FrameLayout.LayoutParams overlay = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        overlay.topMargin = margin;
        screen.addView(meterLabel, overlay);
        meter = new SessionMeter(panel, meterLabel);
        setContentView(screen);
        if (Build.VERSION.SDK_INT >= 30) installImmersiveInsetsListener();
        applyImmersiveMode();
        if (Build.VERSION.SDK_INT >= 34) followBackGestures();
        else if (Build.VERSION.SDK_INT >= 33) takeBack();
        if (savedInstanceState == null) Installer.handle(this, getIntent());  // IPA files (InstallActivity)
        if (savedInstanceState == null) openRequestedControls(getIntent());
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        Installer.handle(this, intent);
        openRequestedControls(intent);
    }

    static final String ACTION_CONTROLS = "dev.malilab.panel.CONTROLS";

    private void openRequestedControls(Intent intent) {
        if (panel != null && intent != null && ACTION_CONTROLS.equals(intent.getAction()))
            panel.post(this::showControls);
    }

    private void showControls() {
        if (!restarting && !isFinishing() && !isDestroyed()) HostControls.show(this, panel, session);
    }

    private void moveBehind() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) c.show(WindowInsets.Type.systemBars());
        }
        moveTaskToBack(true);
    }

    void explainPin(SessionMode mode) {
        new AlertDialog.Builder(this).setTitle(R.string.lab_pin)
                .setMessage(R.string.lab_pin_message)
                .setPositiveButton(R.string.lab_pin, (d, w) -> panel.post(mode::requestPin))
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("export-file", exportFile);
    }

    void showAppleServices() {
        if (session.pinActive()) {
            Toast.makeText(this, R.string.lab_unpin_for_services, Toast.LENGTH_LONG).show();
            return;
        }
        AppleServices.show(this);
    }

    void showIosHome() {
        if (watch) {
            link.key(PanelLink.USAGE_HOME, true);
            link.key(PanelLink.USAGE_HOME, false);
            return;
        }
        if (!panel.goHome())
            Toast.makeText(this, R.string.lab_guest_not_ready, Toast.LENGTH_SHORT).show();
    }

    void setDiagnostics(boolean enabled) {
        meterLabel.setVisibility(enabled ? View.VISIBLE : View.GONE);
        if (enabled) meter.start(); else meter.stop();
    }

    void muteAudio(boolean mute) {
        if (sound != null) sound.mute(mute);
    }

    void chooseImport(SessionMode mode) {
        if (!canOpenFiles(mode)) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        openPicker(picker, IMPORT_FILE);
    }

    void chooseExport(SessionMode mode) {
        if (!canOpenFiles(mode)) return;
        String[] files = GuestDownloads.files(this).toArray(new String[0]);
        if (files.length == 0) {
            Toast.makeText(this, R.string.lab_files_empty, Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle(R.string.lab_export)
                .setItems(files, (d, which) -> {
                    exportFile = files[which];
                    Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .setType(GuestDownloads.mimeType(exportFile)).addCategory(Intent.CATEGORY_OPENABLE)
                            .putExtra(Intent.EXTRA_TITLE, exportFile);
                    openPicker(picker, EXPORT_FILE);
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private boolean canOpenFiles(SessionMode mode) {
        if (!mode.pinActive()) return true;
        Toast.makeText(this, R.string.lab_unpin_for_files, Toast.LENGTH_LONG).show();
        return false;
    }

    private void openPicker(Intent picker, int request) {
        try {
            startActivityForResult(picker, request);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, R.string.lab_no_picker, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        if (request == IMPORT_FILE) {
            android.content.ClipData items = data.getClipData();
            if (items == null) {
                if (data.getData() != null) GuestDownloads.receive(this, data.getData());
            } else {
                for (int i = 0; i < items.getItemCount(); i++) {
                    android.net.Uri uri = items.getItemAt(i).getUri();
                    if (uri != null) GuestDownloads.receive(this, uri);
                }
            }
        } else if (request == EXPORT_FILE && data.getData() != null) {
            GuestDownloads.send(this, exportFile, data.getData());
        }
    }

    void applyRefreshPreference() {
        panel.applyRefreshPreference();
    }

    void restartGuest() {
        if (restarting) return;
        new AlertDialog.Builder(this).setTitle(R.string.lab_restart)
                .setMessage(R.string.lab_restart_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.lab_restart, (dialog, button) -> {
                    restarting = true;
                    Toast.makeText(this, R.string.lab_restarting, Toast.LENGTH_SHORT).show();
                    new Thread(() -> {
                        Kernel.shutdown();
                        runOnUiThread(() -> {
                            if (!isFinishing() && !isDestroyed()) recreate();
                        });
                    }, "restart-ios").start();
                }).show();
    }

    /** A back with no gesture to follow: nothing on iOS; with no iOS on the panel, out of the app. */
    private void backWithoutGesture() {
        if (panel != null && !panel.showsIos()) moveTaskToBack(true);
    }

    /**
     * Android's back gesture from the left edge is iOS's, as it happens: the system tells how
     * the finger moves from the moment it takes the gesture, and the panel's finger moves with
     * it (PanelView.backStart). One from the right edge (iOS has none there) and a back with
     * no gesture (the button, which gets onBackInvoked alone) are backWithoutGesture: nothing,
     * or with no iOS on the panel, out of the app.
     */
    @android.annotation.TargetApi(34)
    private void followBackGestures() {
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                new OnBackAnimationCallback() {
                    private boolean following;  // a gesture under way, which iOS takes

                    @Override
                    public void onBackStarted(BackEvent e) {
                        // iOS has no back from the right edge: that one ends in backWithoutGesture.
                        following = e.getSwipeEdge() != BackEvent.EDGE_RIGHT && panel.backStart(e.getTouchX(), e.getTouchY());
                    }

                    @Override
                    public void onBackProgressed(BackEvent e) {
                        if (following) panel.backMove(e.getTouchX(), e.getTouchY());
                    }

                    @Override
                    public void onBackCancelled() {
                        if (following) panel.backEnd(false);
                        following = false;
                    }

                    @Override
                    public void onBackInvoked() {
                        boolean wasFollowing = following;
                        following = false;
                        if (wasFollowing) panel.backEnd(true);
                        else backWithoutGesture();
                    }
                });
    }

    /** Android 13: back is a callback, with nothing of the gesture before its end. */
    @android.annotation.TargetApi(33)
    private void takeBack() {
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                this::backWithoutGesture);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        // Before Android 13 back is a key (from 13 on, onCreate's callback has it), with nothing
        // of the gesture before its end.
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) backWithoutGesture();
            return true;
        }
        if (link == null) return super.dispatchKeyEvent(e);
        if (!watch && session != null && session.volume(e, link)) return true;
        int usage;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_VOLUME_UP: usage = watch ? PanelLink.USAGE_HOME : PanelLink.USAGE_VOLUME_UP; break;
            case KeyEvent.KEYCODE_VOLUME_DOWN: usage = watch ? PanelLink.USAGE_POWER : PanelLink.USAGE_VOLUME_DOWN; break;
            default: return super.dispatchKeyEvent(e);
        }
        if (e.getRepeatCount() == 0 && (e.getAction() == KeyEvent.ACTION_DOWN || e.getAction() == KeyEvent.ACTION_UP))
            link.key(usage, e.getAction() == KeyEvent.ACTION_DOWN);
        return true;
    }

    /** Draws into the display cutout so the iOS status bar renders edge-to-edge. */
    @android.annotation.TargetApi(28)
    private void configureDisplayCutout() {
        WindowManager.LayoutParams attrs = getWindow().getAttributes();
        attrs.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setAttributes(attrs);
    }

    /** Re-hides system bars if they stay visible unexpectedly, without fighting transient peeks or IME. */
    @android.annotation.TargetApi(30)
    private void installImmersiveInsetsListener() {
        View decor = getWindow().getDecorView();
        decor.setOnApplyWindowInsetsListener((v, insets) -> {
            if (hasWindowFocus() && !isInMultiWindowMode()
                    && (insets.isVisible(WindowInsets.Type.statusBars())
                        || insets.isVisible(WindowInsets.Type.navigationBars()))
                    && !insets.isVisible(WindowInsets.Type.ime())) {
                v.removeCallbacks(reapplyImmersive);
                v.postDelayed(reapplyImmersive, IMMERSIVE_REHIDE_DELAY_MS);
            } else {
                v.removeCallbacks(reapplyImmersive);
            }
            return v.onApplyWindowInsets(insets);
        });
    }

    @android.annotation.TargetApi(30)
    private boolean shouldRehideSystemBarsApi30() {
        View decor = getWindow().peekDecorView();
        WindowInsets insets = decor != null ? decor.getRootWindowInsets() : null;
        if (insets == null) return true;
        if (insets.isVisible(WindowInsets.Type.ime())) return false;
        return insets.isVisible(WindowInsets.Type.statusBars())
                || insets.isVisible(WindowInsets.Type.navigationBars());
    }

    /** Sticky immersive fullscreen: edge swipes reveal transient bars instead of exiting immediately. */
    private void applyImmersiveMode() {
        if (isFinishing()) return;
        View decor = getWindow().peekDecorView();
        if (decor != null) decor.removeCallbacks(reapplyImmersive);
        if (Build.VERSION.SDK_INT >= 30) applyImmersiveApi30();
        else applyImmersiveLegacy();
    }

    @android.annotation.TargetApi(30)
    private void applyImmersiveApi30() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        c.hide(WindowInsets.Type.systemBars());
    }

    @SuppressWarnings("deprecation")
    private void applyImmersiveLegacy() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersiveMode();
    }

    @Override
    protected void onPause() {
        View decor = getWindow().peekDecorView();
        if (decor != null) decor.removeCallbacks(reapplyImmersive);
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyImmersiveMode();
            if (panel != null) applyRefreshPreference();
        } else {
            if (session != null) session.reset(link);
            View decor = getWindow().peekDecorView();
            if (decor != null) decor.removeCallbacks(reapplyImmersive);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (panel == null) return;
        android.content.SharedPreferences prefs = DisplayPreferences.settings(this);
        controls.setVisibility(prefs.getBoolean(DisplayPreferences.CONTROLS, true) ? View.VISIBLE : View.GONE);
        DisplayPreferences.brightness(getWindow(), prefs.getInt(DisplayPreferences.BRIGHTNESS, -1));
        final android.content.Context app = getApplicationContext();
        int request = ++visibleBoot;
        new Thread(() -> {
            boolean first = Setup.firstBoot(app);
            Kernel.State state = Kernel.boot(app);
            runOnUiThread(() -> {
                if (request != visibleBoot || isFinishing() || isDestroyed()) return;
                if (homeReady != null) homeReady.start();
                if (state == Kernel.State.FAILED)
                    panel.setStatus(Device.current(this).words(getString(R.string.status_failed)).toString(),
                            getString(R.string.status_failed_detail));
                else if (first)
                    panel.setStatus(getString(R.string.status_first_boot), getString(R.string.status_first_boot_detail));
            });
        }, "boot").start();
        link.start();
        sound = new AudioLink();
        sound.mute(prefs.getBoolean(DisplayPreferences.MUTE, false));
        sound.start();
        setDiagnostics(prefs.getBoolean(DisplayPreferences.OVERLAY, false));
        try { camera = new CameraLink(this); }
        catch (java.io.IOException e) { android.util.Log.w("iDroidCamera", "Cannot serve camera", e); }
        volume = new VolumeLink(new java.io.File(getFilesDir(), "volume.sock").getPath(), this::onGuestVolume);
        volume.start();
        audio.registerAudioDeviceCallback(deviceCallback, volumeHandler);
        volumeHandler.postDelayed(volumePoll, 1000);
    }

    private final android.os.Handler volumeHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    /** The phone's own volume, to iOS: only a change, and not while iOS's is landing. */
    private final Runnable volumePoll = new Runnable() {
        @Override
        public void run() {
            float v = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) / (float) maxVolume;
            boolean landing = android.os.SystemClock.uptimeMillis() - guestAt < 1500;
            if (!landing && (sentVolume < 0 || Math.abs(v - sentVolume) > 0.5f / maxVolume)) {
                sentVolume = v;
                VolumeLink l = volume;
                if (l != null) l.set(v);
            }
            volumeHandler.postDelayed(this, 1000);
        }
    };

    /** An output came or went: its step can be Android's own, so iOS's is applied again. */
    private final android.media.AudioDeviceCallback deviceCallback = new android.media.AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(android.media.AudioDeviceInfo[] added) { applyGuestVolume(); }
        @Override public void onAudioDevicesRemoved(android.media.AudioDeviceInfo[] removed) { applyGuestVolume(); }
    };

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == CameraLink.REQUEST && camera != null)
            camera.permissionResult(results.length != 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED);
    }

    /**
     * iOS's volume: the phone's media volume follows it, so the sound heard is the volume the
     * iOS HUD shows (the keys are iOS's, and its HUD is the one that appears).
     */
    private void onGuestVolume(float v) {
        guestVolume = v;
        guestAt = android.os.SystemClock.uptimeMillis();
        sentVolume = v;  // what the phone has now came from iOS
        applyGuestVolume();
    }

    /** iOS's volume on the media stream; applied again as the output changes (a route, a
     *  device of its own volume), which Android does without telling this app. */
    private void applyGuestVolume() {
        float v = guestVolume;
        if (v < 0) return;
        int step = Math.round(v * maxVolume);
        if (step < 0) step = 0;
        if (step > maxVolume) step = maxVolume;
        if (audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) != step)
            audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, step, 0);
    }

    @Override
    protected void onStop() {
        if (panel == null) {
            super.onStop();
            return;
        }
        ++visibleBoot;
        meter.stop();
        session.reset(link);
        if (camera != null) { camera.close(); camera = null; }
        volumeHandler.removeCallbacks(volumePoll);
        audio.unregisterAudioDeviceCallback(deviceCallback);
        if (volume != null) volume.stop();
        sound.stop();
        link.stop();
        if (homeReady != null) homeReady.stop();
        link = new PanelLink(panel);
        panel.setLink(link);
        super.onStop();
    }
}
