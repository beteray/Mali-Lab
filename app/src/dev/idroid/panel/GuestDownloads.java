// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** User-selected files in Android's document picker, exchanged with iOS's local Downloads. */
final class GuestDownloads {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    private GuestDownloads() { }

    private static File directory(Context context) throws IOException {
        File root = new File(Kernel.home(context), "root").getCanonicalFile();
        File dir = new File(root, "private/var/mobile/Media/Downloads").getCanonicalFile();
        if (!dir.getPath().startsWith(root.getPath() + File.separator))
            throw new IOException("Downloads resolves outside iOS");
        return dir;
    }

    static List<String> files(Context context) {
        List<String> result = new ArrayList<>();
        File[] children;
        try {
            children = directory(context).listFiles();
        } catch (IOException e) {
            return result;
        }
        if (children != null) {
            for (File file : children) {
                if (file.isFile() && !Files.isSymbolicLink(file.toPath()) && !file.isHidden())
                    result.add(file.getName());
            }
        }
        result.sort(Comparator.naturalOrder());
        return result;
    }

    static String mimeType(String name) {
        int dot = name.lastIndexOf('.');
        if (dot >= 0) {
            String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
            String type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (type != null) return type;
        }
        return "application/octet-stream";
    }

    static void receive(Context context, Uri uri) {
        Context app = context.getApplicationContext();
        WORK.execute(() -> {
            String name = Installer.displayName(app, uri);
            if (name == null || name.trim().isEmpty()) name = "Import";
            name = name.replaceAll("[/\\\\\\p{Cntrl}]", "_").trim();
            if (name.isEmpty() || name.startsWith(".")) name = "Import" + name;
            if (name.toLowerCase(Locale.ROOT).endsWith(".ipa")) {
                Intent install = new Intent(Installer.ACTION);
                install.setClipData(ClipData.newRawUri("IPA", uri));
                Installer.handle(app, install);
                return;
            }
            File temporary = null;
            try {
                File dir = directory(app);
                if (!Kernel.hasFirmware(app) || (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()))
                    throw new IOException("Downloads directory unavailable");
                temporary = File.createTempFile(".malilab-", ".partial", dir);
                try (InputStream input = app.getContentResolver().openInputStream(uri);
                     OutputStream output = Files.newOutputStream(temporary.toPath())) {
                    if (input == null) throw new IOException("No input stream");
                    copy(input, output);
                }
                File destination = new File(dir, name);
                for (int n = 1; destination.exists() || Files.isSymbolicLink(destination.toPath()); n++) {
                    int extension = name.lastIndexOf('.');
                    String unique = extension < 1 ? name + " (" + n + ")"
                            : name.substring(0, extension) + " (" + n + ")" + name.substring(extension);
                    destination = new File(dir, unique);
                }
                Files.move(temporary.toPath(), destination.toPath());
                message(app, R.string.lab_file_imported, destination.getName());
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("MaliLab", "Import failed", e);
                message(app, R.string.lab_file_failed, name);
            } finally {
                if (temporary != null) temporary.delete();
            }
        });
    }

    static void send(Context context, String name, Uri uri) {
        if (name == null || name.isEmpty() || name.charAt(0) == '.' || name.contains("/") || name.contains("\\")) return;
        Context app = context.getApplicationContext();
        WORK.execute(() -> {
            try {
                File file = new File(directory(app), name);
                if (!file.isFile() || Files.isSymbolicLink(file.toPath()))
                    throw new IOException("File unavailable");
                try (InputStream input = Files.newInputStream(file.toPath());
                     OutputStream output = app.getContentResolver().openOutputStream(uri, "wt")) {
                    if (output == null) throw new IOException("No output stream");
                    copy(input, output);
                }
                message(app, R.string.lab_file_exported, name);
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("MaliLab", "Export failed", e);
                message(app, R.string.lab_file_failed, name);
            }
        });
    }

    private static void copy(InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[65536];
        for (int count; (count = input.read(buffer)) != -1; ) output.write(buffer, 0, count);
    }

    private static void message(Context context, int id, String name) {
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(context, context.getString(id, name), Toast.LENGTH_LONG).show());
    }
}

