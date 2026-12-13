// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.app.ActivityManager;
import android.util.Log;
import android.view.KeyEvent;
import android.widget.Toast;

/** Pins this task by user request and releases keys before leaving it. */
final class SessionMode {
    private static final long EXIT_HOLD_MS = 850;
    private static final int UP = 1, DOWN = 2;

    private final Activity activity;
    private final PanelView panel;
    private final Runnable exit;
    private final Runnable hold = this::leaveIfHeld;
    private int held, guestHeld;
    private boolean leaving;

    SessionMode(Activity activity, PanelView panel, Runnable exit) {
        this.activity = activity;
        this.panel = panel;
        this.exit = exit;
    }

    boolean pinActive() {
        ActivityManager manager = activity.getSystemService(ActivityManager.class);
        return manager != null && manager.getLockTaskModeState() != ActivityManager.LOCK_TASK_MODE_NONE;
    }

    void requestPin() {
        if (pinActive()) return;
        try {
            activity.startLockTask();
        } catch (IllegalStateException | SecurityException e) {
            Log.w("MaliLab", "Android refused screen pinning", e);
            Toast.makeText(activity, R.string.lab_pin_error, Toast.LENGTH_LONG).show();
        }
    }

    boolean volume(KeyEvent key, PanelLink link) {
        int mask;
        switch (key.getKeyCode()) {
            case KeyEvent.KEYCODE_VOLUME_UP: mask = UP; break;
            case KeyEvent.KEYCODE_VOLUME_DOWN: mask = DOWN; break;
            default: return false;
        }
        if (key.getAction() == KeyEvent.ACTION_DOWN && key.getRepeatCount() == 0) {
            held |= mask;
            if (held == (UP | DOWN) && pinActive()) {
                releaseGuestKeys(link);
                panel.postDelayed(hold, EXIT_HOLD_MS);
            } else if (!leaving) {
                guestHeld |= mask;
                link.key(usage(mask), true);
            }
        } else if (key.getAction() == KeyEvent.ACTION_UP) {
            held &= ~mask;
            panel.removeCallbacks(hold);
            if ((guestHeld & mask) != 0) {
                guestHeld &= ~mask;
                link.key(usage(mask), false);
            }
            if (held == 0) leaving = false;
        }
        return true;
    }

    private static int usage(int key) {
        return key == UP ? PanelLink.USAGE_VOLUME_UP : PanelLink.USAGE_VOLUME_DOWN;
    }

    private void leaveIfHeld() {
        if (held != (UP | DOWN) || !pinActive()) return;
        try {
            activity.stopLockTask();
            leaving = true;
            exit.run();
        } catch (IllegalStateException | SecurityException e) {
            Log.w("MaliLab", "Android kept the task pinned", e);
            Toast.makeText(activity, R.string.lab_unpin_error, Toast.LENGTH_LONG).show();
        }
    }

    void reset(PanelLink link) {
        panel.removeCallbacks(hold);
        held = 0;
        leaving = false;
        releaseGuestKeys(link);
    }

    private void releaseGuestKeys(PanelLink link) {
        if ((guestHeld & UP) != 0) link.key(usage(UP), false);
        if ((guestHeld & DOWN) != 0) link.key(usage(DOWN), false);
        guestHeld = 0;
    }
}

