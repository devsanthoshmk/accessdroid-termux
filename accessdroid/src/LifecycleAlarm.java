package com.accessdroid.termux;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.util.Map;

public final class LifecycleAlarm extends BroadcastReceiver {
    private static final String CHECK = "com.accessdroid.termux.CHECK_LIFECYCLE";
    private static final long INTERVAL_MS = 60_000L;
    private static final String HOME = "/data/data/com.termux/files/home";

    static void schedule(Context context) {
        Intent check = new Intent(context, LifecycleAlarm.class).setAction(CHECK);
        PendingIntent pending = PendingIntent.getBroadcast(context, 0, check,
                PendingIntent.FLAG_IMMUTABLE);
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        alarms.cancel(pending);
        for (Object entry : state(context).getAll().values()) {
            if (entry instanceof String) {
                alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        SystemClock.elapsedRealtime() + INTERVAL_MS, pending);
                return;
            }
        }
    }

    @Override public void onReceive(Context context, Intent intent) {
        synchronized (LifecycleState.class) {
            schedule(context);
        }
        if (!CHECK.equals(intent.getAction())) {
            return;
        }
        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                checkOne(context);
            } finally {
                pending.finish();
            }
        }, "Termux lifecycle check").start();
    }

    private static void checkOne(Context context) {
        for (Map.Entry<String, ?> entry : state(context).getAll().entrySet()) {
            if (!(entry.getValue() instanceof String)) {
                continue;
            }
            if (healthy((String) entry.getValue())) {
                record(context, entry.getKey(), "healthy");
                continue;
            }
            synchronized (LifecycleState.class) {
                if (!entry.getValue().equals(state(context).getAll().get(entry.getKey()))) {
                    continue;
                }
                Intent command = new Intent("com.termux.RUN_COMMAND");
                command.setComponent(new ComponentName("com.termux", "com.termux.app.RunCommandService"));
                command.putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/sh");
                command.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", new String[] {
                    HOME + "/.config/accessdroid/lifecycle/" + entry.getKey() + ".sh"
                });
                command.putExtra("com.termux.RUN_COMMAND_WORKDIR", HOME);
                command.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
                try {
                    context.startForegroundService(command);
                    record(context, entry.getKey(), "start_requested");
                } catch (RuntimeException error) {
                    record(context, entry.getKey(), error.getClass().getSimpleName());
                    Log.w("AccessDroid", "Termux lifecycle launch rejected", error);
                }
            }
        }
    }

    private static void record(Context context, String service, String result) {
        context.getSharedPreferences("termux_lifecycle_checks", Context.MODE_PRIVATE).edit()
                .putString(service, result)
                .putLong(service + ":time", System.currentTimeMillis()).apply();
    }

    private static SharedPreferences state(Context context) {
        return context.getSharedPreferences(LifecycleState.PREFS, Context.MODE_PRIVATE);
    }

    private static boolean healthy(String endpoint) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(endpoint).openConnection(Proxy.NO_PROXY);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(350);
            connection.setReadTimeout(350);
            int status = connection.getResponseCode();
            return status >= 200 && status < 300;
        } catch (IOException error) {
            return false;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }
}
