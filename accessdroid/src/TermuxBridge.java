package com.accessdroid.termux;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Xml;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONObject;
import org.xmlpull.v1.XmlSerializer;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Authenticated loopback bridge for Termux.
 *
 * Requests use a one-byte opcode after the HMAC handshake:
 *   1 = UI tree (XML), 2 = install (uint32 length + APK, JSON reply), 3 = last install status.
 */
final class TermuxBridge {
    private static final String TAG = "AccessDroid";
    private static final int PORT = 48723;
    private static final int MAX_NODES = 1000;
    private static final int MAX_DEPTH = 32;
    private static final long MAX_APK_BYTES = 512L * 1024 * 1024;
    static final int OP_TREE = 1;
    static final int OP_INSTALL = 2;
    static final int OP_STATUS = 3;
    static final int OP_LIFECYCLE = 4;

    private static final SecureRandom RANDOM = new SecureRandom();
    private final ServerSocket server;
    private final AccessibilityServiceImpl service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean closed;

    static synchronized String pairingKey(Context context) {
        if (BuildPairing.KEY != null && !BuildPairing.KEY.isEmpty()) {
            return BuildPairing.KEY;
        }
        SharedPreferences prefs = context.getSharedPreferences("termux_pairing", Context.MODE_PRIVATE);
        String value = prefs.getString("key", null);
        if (value == null) {
            byte[] random = new byte[32];
            RANDOM.nextBytes(random);
            value = android.util.Base64.encodeToString(random, android.util.Base64.URL_SAFE
                    | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
            prefs.edit().putString("key", value).apply();
        }
        return value;
    }

    TermuxBridge(AccessibilityServiceImpl service) throws IOException {
        this.service = service;
        server = new ServerSocket();
        server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT));
        new Thread(this::serve, "AccessDroid Termux bridge").start();
    }

    private byte[] proof(byte[] key, String role, byte[] clientNonce, byte[] serverNonce)
            throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        mac.update(role.getBytes(StandardCharsets.US_ASCII));
        mac.update(clientNonce);
        return mac.doFinal(serverNonce);
    }

    private boolean authenticate(Socket client) throws IOException, GeneralSecurityException {
        byte[] key = pairingKey(service).getBytes(StandardCharsets.US_ASCII);
        client.setSoTimeout(2000);
        DataInputStream input = new DataInputStream(client.getInputStream());
        byte[] clientNonce = new byte[32];
        byte[] serverNonce = new byte[32];
        byte[] response = new byte[32];
        input.readFully(clientNonce);
        RANDOM.nextBytes(serverNonce);
        client.getOutputStream().write(serverNonce);
        client.getOutputStream().write(proof(key, "server", clientNonce, serverNonce));
        input.readFully(response);
        return MessageDigest.isEqual(response, proof(key, "client", clientNonce, serverNonce));
    }

    private void serve() {
        while (!closed) {
            try (Socket client = server.accept()) {
                if (!authenticate(client)) {
                    continue;
                }
                client.setSoTimeout(120000);
                OutputStream reply = client.getOutputStream();
                int opcode = client.getInputStream().read();
                if (opcode == OP_TREE) {
                    reply.write(activeWindowTree().getBytes(StandardCharsets.UTF_8));
                } else if (opcode == OP_INSTALL) {
                    reply.write(receiveApk(client.getInputStream()).getBytes(StandardCharsets.UTF_8));
                } else if (opcode == OP_STATUS) {
                    reply.write(InstallCoordinator.lastStatus(service).getBytes(StandardCharsets.UTF_8));
                } else if (opcode == OP_LIFECYCLE) {
                    client.setSoTimeout(2000);
                    reply.write(LifecycleState.handle(service, client.getInputStream())
                            .toString().getBytes(StandardCharsets.UTF_8));
                } else {
                    reply.write(errorJson("Unknown request").getBytes(StandardCharsets.UTF_8));
                }
            } catch (IOException | GeneralSecurityException error) {
                if (!closed) {
                    android.util.Log.w(TAG, "Termux bridge I/O failed", error);
                }
            }
        }
    }

    private String receiveApk(InputStream input) {
        File apk = new File(service.getCacheDir(), "termux-install.apk");
        try {
            DataInputStream data = new DataInputStream(input);
            long size = data.readInt() & 0xFFFFFFFFL;
            if (size <= 0 || size > MAX_APK_BYTES) {
                return errorJson("APK size must be between 1 byte and 512 MB");
            }
            try (FileOutputStream out = new FileOutputStream(apk)) {
                byte[] buffer = new byte[64 * 1024];
                long remaining = size;
                while (remaining > 0) {
                    int read = data.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                    if (read < 0) {
                        throw new IOException("APK ended early");
                    }
                    out.write(buffer, 0, read);
                    remaining -= read;
                }
            }
            return InstallCoordinator.install(service, apk);
        } catch (IOException error) {
            return errorJson("APK transfer failed: " + error.getMessage());
        } finally {
            if (apk.exists() && !apk.delete()) {
                apk.deleteOnExit();
            }
        }
    }

    private String activeWindowTree() {
        FutureTask<String> tree = new FutureTask<>(this::readTree);
        main.post(tree);
        try {
            return tree.get(5, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException error) {
            tree.cancel(false);
            return "<error>UI tree unavailable</error>";
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return "<error>UI tree interrupted</error>";
        }
    }

    private String readTree() throws IOException {
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) {
            return "<error>No active accessibility window</error>";
        }
        StringWriter output = new StringWriter();
        XmlSerializer xml = Xml.newSerializer();
        xml.setOutput(output);
        xml.startDocument("UTF-8", true);
        xml.startTag(null, "hierarchy");
        writeNode(xml, root, 0, MAX_NODES);
        xml.endTag(null, "hierarchy");
        xml.endDocument();
        return output.toString();
    }

    private int writeNode(XmlSerializer xml, AccessibilityNodeInfo node, int depth, int remaining)
            throws IOException {
        xml.startTag(null, "node");
        attribute(xml, "package", node.getPackageName());
        attribute(xml, "class", node.getClassName());
        attribute(xml, "resource-id", node.getViewIdResourceName());
        if (!node.isPassword()) {
            attribute(xml, "text", node.getText());
            attribute(xml, "content-desc", node.getContentDescription());
        }
        attribute(xml, "clickable", Boolean.toString(node.isClickable()));
        attribute(xml, "focused", Boolean.toString(node.isFocused()));
        android.graphics.Rect bounds = new android.graphics.Rect();
        node.getBoundsInScreen(bounds);
        attribute(xml, "bounds", bounds.toShortString());

        remaining--;
        if (depth < MAX_DEPTH) {
            for (int i = 0; remaining > 0 && i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    remaining = writeNode(xml, child, depth + 1, remaining);
                }
            }
        }
        xml.endTag(null, "node");
        return remaining;
    }

    private void attribute(XmlSerializer xml, String name, CharSequence value) throws IOException {
        if (value != null) {
            String text = value.subSequence(0, Math.min(512, value.length())).toString();
            xml.attribute(null, name, text.replaceAll("[^\\x{9}\\x{A}\\x{D}\\x{20}-\\x{D7FF}\\x{E000}-\\x{FFFD}\\x{10000}-\\x{10FFFF}]", ""));
        }
    }

    static String errorJson(String message) {
        try {
            return new JSONObject().put("state", "error").put("message", message).toString();
        } catch (org.json.JSONException impossible) {
            return "{\"state\":\"error\"}";
        }
    }

    void close() {
        closed = true;
        try {
            server.close();
        } catch (IOException ignored) {
            // The accept loop also exits when closed.
        }
    }
}
