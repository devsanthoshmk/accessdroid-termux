package com.accessdroid.termux;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * APK installs through PackageInstaller sessions, the same mechanism Obtainium
 * uses without root, ADB or Shizuku.
 *
 * Android only skips the confirmation dialog for an update when the installer is
 * the app's installer of record (or is updating itself), the app being installed
 * targets a recent enough API, and this app declares
 * UPDATE_PACKAGES_WITHOUT_USER_ACTION. Otherwise the session reports
 * STATUS_PENDING_USER_ACTION and the user must confirm.
 */
final class InstallCoordinator {
    private static final String TAG = "AccessDroid";
    private static final String PREFS = "install_status";
    private static final String KEY = "last";
    static final String ACTION_RESULT = "com.accessdroid.termux.INSTALL_RESULT";

    private InstallCoordinator() { }

    static String lastStatus(Context context) {
        return prefs(context).getString(KEY, "{\"state\":\"none\"}");
    }

    static void record(Context context, JSONObject result) {
        prefs(context).edit().putString(KEY, result.toString()).apply();
        Log.i(TAG, "install status: " + result);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String install(Context context, File apk) {
        JSONObject result = new JSONObject();
        PackageManager manager = context.getPackageManager();
        PackageInfo archive = manager.getPackageArchiveInfo(apk.getAbsolutePath(), 0);
        if (archive == null) {
            return reply(result, "error", "The file is not a readable APK");
        }

        int sessionId = -1;
        boolean committed = false;
        try {
            PackageInstaller installer = manager.getPackageInstaller();
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setSize(apk.length());
            if (Build.VERSION.SDK_INT >= 29) {
                params.setAppPackageName(archive.packageName);
            }
            if (Build.VERSION.SDK_INT >= 31) {
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            }
            if (Build.VERSION.SDK_INT >= 33) {
                params.setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE);
            }

            sessionId = installer.createSession(params);
            try (PackageInstaller.Session session = installer.openSession(sessionId)) {
                try (InputStream input = new FileInputStream(apk);
                     OutputStream output = session.openWrite("base.apk", 0, apk.length())) {
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        output.write(buffer, 0, read);
                    }
                    output.flush();
                    session.fsync(output);
                }
                session.commit(resultIntent(context).getIntentSender());
                committed = true;
            }

            put(result, "package", archive.packageName);
            put(result, "versionCode", Build.VERSION.SDK_INT >= 28
                    ? archive.getLongVersionCode() : archive.versionCode);
            put(result, "session", sessionId);
            put(result, "detail", "Install session committed; waiting for Android's result");
            return reply(result, "committed", null);
        } catch (SecurityException error) {
            return reply(result, "blocked",
                    "Allow AccessDroid to install unknown apps in Android settings");
        } catch (IOException | RuntimeException error) {
            Log.w(TAG, "install failed", error);
            return reply(result, "error", error.getMessage() == null
                    ? error.toString() : error.getMessage());
        } finally {
            if (sessionId != -1 && !committed) {
                try {
                    manager.getPackageInstaller().abandonSession(sessionId);
                } catch (RuntimeException ignored) {
                    // Session already gone.
                }
            }
        }
    }

    private static PendingIntent resultIntent(Context context) {
        Intent intent = new Intent(context, InstallResultReceiver.class).setAction(ACTION_RESULT);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 31) {
            flags |= PendingIntent.FLAG_MUTABLE;
        }
        return PendingIntent.getBroadcast(context, 0, intent, flags);
    }

    private static String reply(JSONObject result, String state, String message) {
        put(result, "state", state);
        if (message != null) {
            put(result, "message", message);
        }
        return result.toString();
    }

    private static void put(JSONObject target, String name, Object value) {
        try {
            target.put(name, value);
        } catch (JSONException ignored) {
            // Names are literals and values are JSON-safe.
        }
    }
}
