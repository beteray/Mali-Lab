// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.os.SystemClock;
import android.view.Display;
import android.widget.TextView;

/** Rates measured over the same interval on Android's surface and the two frame paths. */
final class SessionMeter implements Runnable {
    private final PanelView panel;
    private final TextView label;
    private long time, hardware, socket, latched;
    private final long[] pacing = new long[2];
    private boolean running;

    SessionMeter(PanelView panel, TextView label) {
        this.panel = panel;
        this.label = label;
    }

    void start() {
        if (running) return;
        running = true;
        time = 0;
        run();
    }

    void stop() {
        running = false;
        label.removeCallbacks(this);
    }

    @Override
    public void run() {
        if (!running) return;
        long now = SystemClock.uptimeMillis();
        long nativeFrames = DisplayLink.frames(), socketFrames = panel.socketFrames();
        Display display = panel.getDisplay();
        float hz = display == null ? 0 : display.getRefreshRate();
        DisplayLink.pacing(pacing);
        float gpu = 0, cpu = 0, compositor = 0;
        if (time != 0 && now > time) {
            gpu = 1000f * Math.max(0, nativeFrames - hardware) / (now - time);
            cpu = 1000f * Math.max(0, socketFrames - socket) / (now - time);
            compositor = 1000f * Math.max(0, pacing[0] - latched) / (now - time);
        }
        String status = label.getResources().getString(R.string.lab_overlay_format, hz, gpu, compositor, cpu);
        if (pacing[1] > 0) {
            status += label.getResources().getString(R.string.lab_pacing_p95, pacing[1] / 1000f);
        }
        label.setText(status);
        latched = pacing[0];
        time = now;
        hardware = nativeFrames;
        socket = socketFrames;
        label.postDelayed(this, 1000);
    }
}

