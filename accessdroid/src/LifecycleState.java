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
    private LifecycleState() { }

    static JSONObject handle(Context context, InputStream stream) throws IOException {
        DataInputStream input = new DataInputStream(stream);
        int size = input.readInt();
        if (size <= 0 || size > 1024) {
            return error("Invalid lifecycle message size");
        }
        byte[] payload = new byte[size];
        input.readFully(payload);
        try {
            JSONObject request = new JSONObject(new String(payload, StandardCharsets.UTF_8));
            String action = request.getString("action");
            SharedPreferences state = context.getSharedPreferences("termux_lifecycle", Context.MODE_PRIVATE);
            if ("termux-exit".equals(action)) {
                if (!state.edit().clear().commit()) {
                    return error("Could not record Termux Exit");
                }
                return new JSONObject().put("ok", true);
            }

            String service = request.getString("service");
            if (!service.matches("[a-z][a-z0-9.-]{0,63}")) {
                return error("Invalid service identifier");
            }
            switch (action) {
                case "arm":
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
            return new JSONObject().put("ok", true).put("armed", state.getBoolean(service, false));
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
