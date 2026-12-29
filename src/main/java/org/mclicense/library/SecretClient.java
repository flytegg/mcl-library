package org.mclicense.library;

import org.bukkit.plugin.java.JavaPlugin;
import org.json.JSONObject;

import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.UUID;

/** Asks for the encryption key of one plugin version. It arrives wrapped for a key pair made for this one request. */
class SecretClient {
    static byte[] fetch(JavaPlugin plugin, String pluginId, String key, String version) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        String sessionId = UUID.randomUUID().toString();
        String nonce = UUID.randomUUID().toString();

        JSONObject request = new JSONObject();
        request.put("nonce", nonce);
        request.put("sessionId", sessionId);
        request.put("version", version);
        request.put("publicKey", Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()));
        String polymartUserId = MarketplaceProvider.getPolymartUserId();
        if (polymartUserId != null) request.put("polymartUserId", polymartUserId);

        JSONObject reply;
        try {
            reply = new JSONObject(post(String.format(Constants.UNLOCK_URL, encode(pluginId), encode(key)), request.toString()));
        } catch (IOException | org.json.JSONException e) {
            return fail(plugin, "Could not reach MC License: " + e.getMessage());
        }
        if (!reply.has("payload")) return fail(plugin, reply.optString("message", "Server error"));

        // The signature covers the payload exactly as it was sent
        String payload = reply.getString("payload");
        if (!isSignedByUs(payload, reply.getString("signature"))) return fail(plugin, "Signature mismatch");

        JSONObject data = new JSONObject(payload);
        if (!nonce.equals(data.getString("nonce"))) return fail(plugin, "Nonce mismatch");
        if (!key.equals(data.getString("key")) || !pluginId.equals(data.getString("pluginId")) || !version.equals(data.getString("version"))) {
            return fail(plugin, "Key, pluginId or version mismatch");
        }
        if (!"valid".equals(data.getString("status"))) return fail(plugin, data.getString("message"));

        Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
        cipher.init(Cipher.DECRYPT_MODE, pair.getPrivate(),
                new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
        byte[] secret = cipher.doFinal(Base64.getDecoder().decode(data.getString("secret")));

        HeartbeatManager.startHeartbeat(plugin, pluginId, key, sessionId);
        Constants.LOGGER.info("License validation succeeded for " + plugin.getName() + "!");
        return secret;
    }

    static boolean isSignedByUs(String data, String signature) throws Exception {
        String pem = Constants.PUBLIC_KEY
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s", "");
        PublicKey publicKey = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pem)));
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(publicKey);
        verifier.update(data.getBytes(StandardCharsets.UTF_8));
        return verifier.verify(Base64.getDecoder().decode(signature));
    }

    private static byte[] fail(JavaPlugin plugin, String reason) {
        Constants.LOGGER.info("License validation failed for " + plugin.getName() + " (" + reason + ")");
        return null;
    }

    private static String encode(String value) throws IOException {
        return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
    }

    private static String post(String url, String body) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setConnectTimeout(Constants.TIMEOUT_MS);
        connection.setReadTimeout(Constants.TIMEOUT_MS);
        connection.setDoOutput(true);
        try (OutputStream out = connection.getOutputStream()) {
            out.write(body.getBytes(StandardCharsets.UTF_8));
        }
        try (InputStream in = connection.getResponseCode() >= 400 ? connection.getErrorStream() : connection.getInputStream()) {
            if (in == null) throw new IOException("empty reply (HTTP " + connection.getResponseCode() + ")");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int read; (read = in.read(buffer)) != -1; ) bytes.write(buffer, 0, read);
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
