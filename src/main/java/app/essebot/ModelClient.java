package app.essebot;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Locale;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;

/** Shared model transport for chat, memory and background digests. Keys remain encrypted with Android Keystore. */
final class ModelClient {
    static final String DEFAULT_URL = "https://opencode.ai/inference/go/openai/v1/chat/completions";
    static final String DEFAULT_BASE = "https://opencode.ai/inference/go/openai/v1";
    static final String DEFAULT_MODEL = "deepseek-v4.1-flash";
    static final String OPENAI = "openai";
    static final String ANTHROPIC = "anthropic";
    private static final String PREFS = "talk_v1";
    private static final String ALIAS = "app.essebot.model.v1";

    private ModelClient() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String protocol(Context c) {
        return prefs(c).getString("protocol", OPENAI);
    }

    static String modelName(Context c) {
        return prefs(c).getString("model", DEFAULT_MODEL);
    }

    static boolean configured(Context c) {
        return prefs(c).contains("secret");
    }

    static String label(String protocol) {
        return ANTHROPIC.equals(protocol) ? "Anthropic Messages" : "OpenAI 兼容";
    }

    static String endpoint(String raw, String protocol) throws Exception {
        URI uri = new URI(raw);
        int port = uri.getPort();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null || port == 0 || port > 65535
                || uri.getRawAuthority().endsWith(":")) {
            throw new IllegalArgumentException();
        }
        String base = uri.toASCIIString().replaceAll("/+$", "");
        if (ANTHROPIC.equals(protocol)) {
            if (base.endsWith("/messages")) return base;
            if (base.endsWith("/v1")) return base + "/messages";
            return base + "/v1/messages";
        }
        return base.endsWith("/chat/completions") ? base : base + "/chat/completions";
    }

    /** Builds a request body for the selected protocol. Pure function for unit tests. */
    static String buildBody(String protocol, String model, String system, JSONArray messages, int maxTokens) throws Exception {
        JSONObject body = new JSONObject().put("model", model).put("max_tokens", maxTokens);
        if (ANTHROPIC.equals(protocol)) {
            JSONArray out = new JSONArray();
            for (int i = 0; i < messages.length(); i++) {
                JSONObject message = messages.optJSONObject(i);
                if (message == null) continue;
                String role = message.optString("role", "");
                if (!"user".equals(role) && !"assistant".equals(role)) continue;
                out.put(new JSONObject().put("role", role).put("content", message.optString("content", "")));
            }
            if (system != null && !system.isEmpty()) body.put("system", system);
            body.put("messages", out);
            return body.toString();
        }
        JSONArray out = new JSONArray();
        if (system != null && !system.isEmpty()) {
            out.put(new JSONObject().put("role", "system").put("content", system));
        }
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message == null) continue;
            String role = message.optString("role", "");
            if (!"user".equals(role) && !"assistant".equals(role) && !"system".equals(role)) continue;
            out.put(new JSONObject().put("role", role).put("content", message.optString("content", "")));
        }
        body.put("messages", out).put("stream", false);
        return body.toString();
    }

    /** Extracts answer text from OpenAI-compatible or Anthropic response JSON. */
    static String parseResponse(String protocol, String json) throws Exception {
        JSONObject root = new JSONObject(json);
        if (ANTHROPIC.equals(protocol)) {
            JSONArray blocks = root.optJSONArray("content");
            StringBuilder text = new StringBuilder();
            if (blocks != null) {
                for (int i = 0; i < blocks.length(); i++) {
                    JSONObject block = blocks.optJSONObject(i);
                    if (block != null && "text".equals(block.optString("type", "text"))) {
                        text.append(block.optString("text", ""));
                    }
                }
            }
            String result = text.toString().trim();
            if (result.isEmpty()) throw new ModelError("模型返回了空内容，请重试或缩短输入。");
            return result;
        }
        Object raw = root.getJSONArray("choices").getJSONObject(0).getJSONObject("message").get("content");
        StringBuilder text = new StringBuilder();
        if (raw instanceof String) {
            text.append((String) raw);
        } else if (raw instanceof JSONArray) {
            JSONArray parts = (JSONArray) raw;
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.optJSONObject(i);
                if (part != null) text.append(part.optString("text", ""));
            }
        } else {
            throw new IOException();
        }
        String result = text.toString().trim();
        if (result.isEmpty()) throw new ModelError("模型输出可能被推理过程占满，请重试或缩短输入。");
        return result;
    }

    static boolean isOpenCodeHost(String url) {
        try {
            String host = new URI(url).getHost();
            if (host == null) return false;
            host = host.toLowerCase(Locale.ROOT);
            return host.equals("opencode.ai") || host.endsWith(".opencode.ai");
        } catch (Exception e) {
            return false;
        }
    }

    private static synchronized String sessionId(Context c) {
        SharedPreferences p = prefs(c);
        String id = p.getString("session", "");
        if (id == null || id.isEmpty()) {
            id = "ses_" + UUID.randomUUID().toString().replace("-", "");
            p.edit().putString("session", id).apply();
        }
        return id;
    }

    private static SecretKey localKey(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(ALIAS, null);
        if (existing != null) return existing;
        if (!create) throw new IllegalStateException();
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return gen.generateKey();
    }

    static String encrypt(String url, String value) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, localKey(true));
        c.updateAAD(url.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(c.getIV(), Base64.NO_WRAP) + ":"
                + Base64.encodeToString(c.doFinal(value.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
    }

    static String decrypt(String url, String value) throws Exception {
        String[] parts = value.split(":", 2);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, localKey(false), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        c.updateAAD(url.getBytes(StandardCharsets.UTF_8));
        return new String(c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }

    /** Performs one blocking completion request. Callers must already be on a worker thread. */
    static String request(Context context, String url, String secret, String protocol, byte[] data) throws Exception {
        String token;
        try {
            token = decrypt(url, secret);
        } catch (Exception e) {
            throw new ModelError("无法读取密钥，请重新填写并保存。");
        }
        HttpsURLConnection c = (HttpsURLConnection) new URI(url).toURL().openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(90000);
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("Accept", "application/json");
            if (isOpenCodeHost(url)) {
                c.setRequestProperty("User-Agent", "opencode/1.0.0");
                c.setRequestProperty("x-opencode-session", sessionId(context));
            } else {
                c.setRequestProperty("User-Agent", "essebot/0.3.0 Android");
            }
            if (ANTHROPIC.equals(protocol)) {
                c.setRequestProperty("x-api-key", token);
                c.setRequestProperty("anthropic-version", "2023-06-01");
            } else {
                c.setRequestProperty("Authorization", "Bearer " + token);
            }
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(data.length);
            try (OutputStream out = c.getOutputStream()) {
                out.write(data);
            }
            int status = c.getResponseCode();
            if (status == 401 || status == 403) throw new ModelError("验证失败，请检查密钥和模型权限。");
            if (status == 402) throw new ModelError("服务商提示余额不足。");
            if (status == 429) throw new ModelError("服务商限制了请求频率或额度，请稍后重试。");
            if (status >= 300 && status < 400) throw new ModelError("已阻止跳转，请填写最终 HTTPS 接口地址。");
            if (status != 200) throw new ModelError("接口返回 HTTP " + status + "，请检查地址与模型名称。");
            try (InputStream in = c.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) != -1; ) {
                    if (bytes.size() + n > 1024 * 1024) throw new IOException();
                    bytes.write(buffer, 0, n);
                }
                String text = parseResponse(protocol, bytes.toString("UTF-8")).replace(token, "[密钥已隐藏]");
                return text.length() > 16000 ? text.substring(0, 16000) + "\n（回复过长，已截断）" : text;
            }
        } finally {
            c.disconnect();
        }
    }

    static String complete(Context context, String system, JSONArray messages, int maxTokens) throws Exception {
        SharedPreferences p = prefs(context);
        if (!p.contains("secret")) throw new ModelError("尚未配置模型。");
        String protocol = p.getString("protocol", OPENAI);
        String url = p.getString("url", DEFAULT_URL);
        String model = p.getString("model", DEFAULT_MODEL);
        if (isOpenCodeHost(url) && !DEFAULT_MODEL.equals(model)) {
            throw new ModelError("OpenCode Go 仅允许使用 " + DEFAULT_MODEL + "。");
        }
        byte[] body = buildBody(protocol, model, system, messages, maxTokens).getBytes(StandardCharsets.UTF_8);
        return request(context.getApplicationContext(), url, p.getString("secret", ""), protocol, body);
    }

    static class ModelError extends Exception {
        ModelError(String message) {
            super(message);
        }
    }
}
