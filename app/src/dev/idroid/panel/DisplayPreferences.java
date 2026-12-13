// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;

/** Matches a refresh-rate request to a display mode at the active resolution. */
final class DisplayPreferences {
    static final String HZ = "refresh-hz";
    static final String BRIGHTNESS = "window-brightness";
    static final String CPU = "cpu-only";
    static final String CONTROLS = "show-controls";
    static final String OVERLAY = "show-diagnostics";
    static final String MUTE = "mute-session";
    static final String OUTPUT_SCALE = "gpu-output-scale";

    private DisplayPreferences() { }

    static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("mali-lab-display", Context.MODE_PRIVATE);
    }

    static Display.Mode mode(Display display, int target) {
        if (display == null) return null;
        Display.Mode current = display.getMode(), best = current;
        for (Display.Mode candidate : display.getSupportedModes()) {
            if (candidate.getPhysicalWidth() != current.getPhysicalWidth()
                    || candidate.getPhysicalHeight() != current.getPhysicalHeight()) continue;
            float candidateRate = candidate.getRefreshRate(), bestRate = best.getRefreshRate();
            boolean candidateFits = candidateRate <= target + 0.5f;
            boolean bestFits = bestRate <= target + 0.5f;
            if (candidateFits && (!bestFits || candidateRate > bestRate)
                    || !candidateFits && !bestFits && candidateRate < bestRate) best = candidate;
        }
        return best;
    }

    static int bootHz(Context context, Display display) {
        int preference = settings(context).getInt(HZ, 0);
        Display.Mode mode = mode(display, preference == 60 ? 60 : 120);
        return mode == null ? 60 : Math.round(mode.getRefreshRate());
    }

    static void brightness(Window window, int percent) {
        if (window == null) return;
        WindowManager.LayoutParams attributes = window.getAttributes();
        float value = percent < 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                : Math.max(0.01f, Math.min(1f, percent / 100f));
        if (attributes.screenBrightness != value) {
            attributes.screenBrightness = value;
            window.setAttributes(attributes);
        }
    }
}

