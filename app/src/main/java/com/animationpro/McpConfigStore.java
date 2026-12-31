// SPDX-License-Identifier: GPL-2.0-or-later
package com.animationpro;

import android.content.Context;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;

/**
 * Pure-Android helper that owns {@code <filesDir>/animation_pro_mcp_config.json},
 * matching the exact schema consumed by {@code blender_addon/animation_pro_mcp/config.py}.
 */
public final class McpConfigStore {

    private static final String TAG = "AnimationProMcp";
    public static final String CONFIG_FILENAME = "animation_pro_mcp_config.json";
    public static final String STATUS_FILENAME = "animation_pro_mcp_status.json";
    public static final String OUTPUT_DIR_NAME = "animation_pro_output";
    public static final int DEFAULT_PORT = 9876;

    @Nullable
    public static String readAddonStatusError(@NonNull Context context) {
        File file = new File(context.getFilesDir(), STATUS_FILENAME);
        if (!file.isFile()) {
            return null;
        }
        try (FileInputStream fis = new FileInputStream(file);
             BufferedReader br = new BufferedReader(new InputStreamReader(fis, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
            JSONObject obj = new JSONObject(sb.toString());
            if ("error".equalsIgnoreCase(obj.optString("status"))) {
                String err = obj.optString("error", "").trim();
                return err.isEmpty() ? "Python addon failed to start." : err;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public static final class Config {
        public String host = "127.0.0.1";
        public int port = DEFAULT_PORT;
        public boolean lanEnabled = false;
        public String bearerToken = "";
        public String pythonExecMode = "enabled_with_audit";
        public String outputDir = "";

        public String bindHost() {
            return lanEnabled ? "0.0.0.0" : "127.0.0.1";
        }

        public String endpointUrl(@Nullable String lanIp) {
            String displayHost = lanEnabled && lanIp != null && !lanIp.isEmpty()
                    ? lanIp
                    : (lanEnabled ? "0.0.0.0" : "127.0.0.1");
            return "http://" + displayHost + ":" + port + "/mcp";
        }

        public String healthUrl() {
            return "http://127.0.0.1:" + port + "/health";
        }
    }

    public static final class HealthResult {
        public final boolean ok;
        public final String summary;
        public final int queueDepth;

        public HealthResult(boolean ok, @NonNull String summary, int queueDepth) {
            this.ok = ok;
            this.summary = summary;
            this.queueDepth = queueDepth;
        }
    }

    private McpConfigStore() {}

    @NonNull
    public static File getConfigFile(@NonNull Context context) {
        return new File(context.getFilesDir(), CONFIG_FILENAME);
    }

    @NonNull
    public static File ensureOutputDir(@NonNull Context context) {
        File dir = new File(context.getFilesDir(), OUTPUT_DIR_NAME);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    @NonNull
    public static String generateToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.encodeToString(bytes, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    @NonNull
    public static Config loadOrCreate(@NonNull Context context) {
        File file = getConfigFile(context);
        Config cfg = new Config();
        cfg.outputDir = ensureOutputDir(context).getAbsolutePath();
        boolean needsSave = !file.isFile();

        if (file.isFile()) {
            try (FileInputStream fis = new FileInputStream(file);
                 BufferedReader br = new BufferedReader(new InputStreamReader(fis, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
                JSONObject obj = new JSONObject(sb.toString());
                cfg.host = obj.optString("host", "127.0.0.1");
                int p = obj.optInt("port", DEFAULT_PORT);
                cfg.port = (p >= 1024 && p <= 65535) ? p : DEFAULT_PORT;
                cfg.lanEnabled = obj.optBoolean("lan_enabled", false);
                cfg.bearerToken = obj.optString("bearer_token", "");
                cfg.pythonExecMode = obj.optString("python_exec_mode", "enabled_with_audit");
                String out = obj.optString("output_dir", "");
                if (!out.isEmpty()) {
                    cfg.outputDir = out;
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed to parse existing MCP config; regenerating", e);
                needsSave = true;
            }
        }

        if (cfg.bearerToken == null || cfg.bearerToken.trim().isEmpty()) {
            cfg.bearerToken = generateToken();
            needsSave = true;
        }
        if (needsSave) {
            saveAtomic(context, cfg);
        }
        return cfg;
    }

    public static boolean saveAtomic(@NonNull Context context, @NonNull Config cfg) {
        if (cfg.port < 1024 || cfg.port > 65535) {
            cfg.port = DEFAULT_PORT;
        }
        if (cfg.bearerToken == null || cfg.bearerToken.trim().isEmpty()) {
            cfg.bearerToken = generateToken();
        }
        if (cfg.outputDir == null || cfg.outputDir.trim().isEmpty()) {
            cfg.outputDir = ensureOutputDir(context).getAbsolutePath();
        }
        try {
            JSONObject obj = new JSONObject();
            obj.put("host", cfg.bindHost());
            obj.put("port", cfg.port);
            obj.put("lan_enabled", cfg.lanEnabled);
            obj.put("trust_loopback", false);
            obj.put("bearer_token", cfg.bearerToken);
            obj.put("python_exec_mode", cfg.pythonExecMode);
            obj.put("output_dir", cfg.outputDir);
            byte[] data = (obj.toString(2) + "\n").getBytes(StandardCharsets.UTF_8);

            File target = getConfigFile(context);
            File parent = target.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            File tmp = new File(parent, "." + CONFIG_FILENAME + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(data);
                fos.flush();
                fos.getFD().sync();
            }
            if (!tmp.renameTo(target)) {
                try (FileOutputStream fos = new FileOutputStream(target)) {
                    fos.write(data);
                    fos.flush();
                }
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
            return true;
        } catch (JSONException | java.io.IOException e) {
            Log.e(TAG, "Failed to save MCP config", e);
            return false;
        }
    }

    @NonNull
    public static HealthResult probeHealth(int port) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://127.0.0.1:" + port + "/health");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(1200);
            conn.setReadTimeout(1200);
            int code = conn.getResponseCode();
            if (code == 200) {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                    JSONObject json = new JSONObject(sb.toString());
                    String blender = json.optString("blender", "5.3.1");
                    int queueDepth = json.optInt("queue_depth", 0);
                    return new HealthResult(true, "Online · Blender " + blender, queueDepth);
                }
            }
            return new HealthResult(false, "HTTP " + code + " on :" + port, 0);
        } catch (Exception e) {
            return new HealthResult(false, "Offline (not listening on :" + port + ")", 0);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    @Nullable
    public static String getDeviceLanIp() {
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) {
                    continue;
                }
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
            // Best-effort LAN IP lookup.
        }
        return null;
    }
}
