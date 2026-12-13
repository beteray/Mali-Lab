// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;

import java.net.URI;
import java.net.URISyntaxException;

/** Opens official Apple pages in the user's browser, outside the iOS session. */
final class AppleServices {
    private static final String[] URLS = {
        "https://www.icloud.com/",
        "https://www.icloud.com/find/",
        "https://account.apple.com/",
        "https://music.apple.com/pl/",
        "https://support.apple.com/109364"
    };

    private AppleServices() { }

    static void show(Activity activity) {
        String[] labels = {
            "iCloud.com",
            activity.getString(R.string.lab_find_devices),
            activity.getString(R.string.lab_apple_account),
            "Apple Music",
            activity.getString(R.string.lab_facetime_link),
            activity.getString(R.string.lab_facetime_help)
        };
        new AlertDialog.Builder(activity)
                .setTitle(R.string.lab_apple_services)
                .setItems(labels, (d, index) -> {
                    if (index == 4) askForFaceTimeLink(activity);
                    else open(activity, URLS[index < 4 ? index : index - 1]);
                })
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private static void askForFaceTimeLink(Activity activity) {
        EditText link = new EditText(activity);
        link.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        link.setSingleLine(true);
        link.setHint("https://facetime.apple.com/join");
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.lab_facetime_link).setView(link)
                .setPositiveButton(R.string.lab_open_browser, null)
                .setNegativeButton(android.R.string.cancel, null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String url = faceTimeUrl(link.getText().toString());
            if (url == null) {
                link.setError(activity.getString(R.string.lab_bad_facetime_link));
                return;
            }
            dialog.dismiss();
            open(activity, url);
        });
    }

    static String faceTimeUrl(String input) {
        try {
            URI uri = new URI(input.trim());
            if ("https".equalsIgnoreCase(uri.getScheme())
                    && "facetime.apple.com".equalsIgnoreCase(uri.getHost())
                    && uri.getRawUserInfo() == null && (uri.getPort() == -1 || uri.getPort() == 443)
                    && ("/join".equals(uri.getRawPath()) || "/join/".equals(uri.getRawPath()))
                    && (notEmpty(uri.getRawFragment()) || notEmpty(uri.getRawQuery()))) {
                return uri.toASCIIString();
            }
        } catch (URISyntaxException ignored) {
        }
        return null;
    }

    private static boolean notEmpty(String part) {
        return part != null && !part.isEmpty();
    }

    private static void open(Activity activity, String url) {
        Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addCategory(Intent.CATEGORY_BROWSABLE);
        try {
            activity.startActivity(browser);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(activity, R.string.lab_no_browser, Toast.LENGTH_LONG).show();
        }
    }
}

