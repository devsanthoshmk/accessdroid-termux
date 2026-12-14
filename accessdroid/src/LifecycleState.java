package com.accessdroid.termux;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Durable recovery intent, separate from a process's current health. */
final class LifecycleState {
    static final String PREFS = "termux_lifecycle";
    private LifecycleState() { }

    static JSONObject handle(Context context, InputStream stream) throws IOException {
        DataInputStream input = new DataInputStream(stream);
        int size = input.readInt();
        if (size <= 0 || size > 1024) {
            return error("Invalid lifecycle message size");
        }
        byte[] payload = new byte[size];
        input.readFully(payload);
        synchronized (LifecycleState.class) {
            return apply(context, payload);
        }
    }

    private static JSONObject apply(Context context, byte[] payload) {
        try {
            JSONObject request = new JSONObject(new String(payload, StandardCharsets.UTF_8));
            String action = request.getString("action");
            SharedPreferences state = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if ("termux-exit".equals(action)) {
                if (!state.edit().clear().commit()) {
                    return error("Could not record Termux Exit");
                }
                LifecycleAlarm.schedule(context);
                return new JSONObject().put("ok", true);
            }

            String service = request.getString("service");
            if (!service.matches("[a-z][a-z0-9.-]{0,63}")) {
                return error("Invalid service identifier");
            }
            switch (action) {
                case "register":
                    int port = request.getInt("port");
                    String path = request.getString("healthPath");
                    if (port < 1024 || port > 65535 || !path.matches("/[a-zA-Z0-9/_-]{0,127}")) {
                        return error("Invalid loopback health endpoint");
                    }
                    if (!state.contains(service) && state.getAll().size() >= 8) {
                        return error("At most eight services can be armed");
                    }
                    String endpoint = "http://127.0.0.1:" + port + path;
                    if (!state.edit().putString(service, endpoint).commit()) {
                        return error("Could not persist registration");
                    }
                    break;
                case "arm":
                    if (state.contains(service)) {
                        break;
                    }
                    if (!state.edit().putBoolean(service, true).commit()) {
                        return error("Could not arm recovery");
                    }
                    break;
                case "disarm":
                    if (!state.edit().remove(service).commit()) {
                        return error("Could not disarm recovery");
                    }
                    break;
                case "status":
                    break;
                default:
                    return error("Unknown lifecycle action");
            }
            if (!"status".equals(action)) {
                LifecycleAlarm.schedule(context);
            }
            SharedPreferences checks = context.getSharedPreferences("termux_lifecycle_checks", Context.MODE_PRIVATE);
            return new JSONObject().put("ok", true).put("armed", state.contains(service))
                    .put("permissionGranted", context.checkSelfPermission("com.termux.permission.RUN_COMMAND")
                            == android.content.pm.PackageManager.PERMISSION_GRANTED)
                    .put("lastCheck", checks.getString(service, "not_checked"))
                    .put("lastCheckAt", checks.getLong(service + ":time", 0));
        } catch (JSONException error) {
            return error("Invalid lifecycle request");
        }
    }

    private static JSONObject error(String message) {
        try {
            return new JSONObject().put("ok", false).put("error", message);
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
