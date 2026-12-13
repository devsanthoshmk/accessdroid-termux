package com.accessdroid.termux;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.util.Log;

import org.json.JSONObject;

/**
 * Receives PackageInstaller session results. When Android requires confirmation,
 * the session reports STATUS_PENDING_USER_ACTION with the installer's intent; it
 * is started from here, allowed because Android grants background activity starts
 * to an app with a bound accessibility service.
 */
public class InstallResultReceiver extends BroadcastReceiver {
    private static final String TAG = "AccessDroid";

    @Override
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                PackageInstaller.STATUS_FAILURE);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        String packageName = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME);

        JSONObject result = new JSONObject();
        try {
            result.put("status", status);
            if (packageName != null) {
                result.put("package", packageName);
            }
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                result.put("state", "awaiting_confirmation");
                result.put("message", "Confirm the install on your phone");
                InstallCoordinator.record(context, result);

                Intent confirm = parcelableExtra(intent, Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        context.startActivity(confirm);
                        result.put("state", "confirmation_opened");
                        result.put("message", "Android's install screen is open; confirm it");
                    } catch (RuntimeException error) {
                        result.put("state", "confirmation_blocked");
                        result.put("message", error.toString());
                        Log.w(TAG, "could not open install confirmation", error);
                    }
                    InstallCoordinator.record(context, result);
                }
                return;
            }

            result.put("state", status == PackageInstaller.STATUS_SUCCESS ? "installed" : "failed");
            if (message != null) {
                result.put("message", message);
            }
            InstallCoordinator.record(context, result);
        } catch (Exception error) {
            Log.e(TAG, "install result handling failed", error);
        }
    }

    @SuppressWarnings("deprecation")
    private static Intent parcelableExtra(Intent intent, String name) {
        return Build.VERSION.SDK_INT >= 33
                ? intent.getParcelableExtra(name, Intent.class)
                : intent.getParcelableExtra(name);
    }
}
