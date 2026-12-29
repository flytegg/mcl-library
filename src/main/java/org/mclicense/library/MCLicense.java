package org.mclicense.library;

import org.bukkit.plugin.java.JavaPlugin;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;

public class MCLicense {
    /**
     * Internal function that handles the actual license validation with the MCLicense server.
     *
     * @param plugin The JavaPlugin instance requesting validation
     * @param pluginId The unique identifier assigned to your plugin by MCLicense
     * @param key The license key to validate
     * @return true if the license is valid and active, false otherwise
     */
    private static boolean validateLicenseWithServer(JavaPlugin plugin, String pluginId, String key, File licenseFile) {
        try {
            String sessionId = UUID.randomUUID().toString();
            String nonce = UUID.randomUUID().toString();

            // Properly encode all URL components
            String encodedPluginId = URLEncoder.encode(pluginId, StandardCharsets.UTF_8.toString()).replace("+", "%20");
            String encodedKey = URLEncoder.encode(key, StandardCharsets.UTF_8.toString()).replace("+", "%20");

            String baseUrl = String.format(Constants.API_URL, encodedPluginId, encodedKey) +
                    "?sessionId=" + sessionId +
                    "&nonce=" + nonce;

            String polymartUserId = MarketplaceProvider.getPolymartUserId();
            if (polymartUserId != null) {
                baseUrl += "&polymartUserId=" + URLEncoder.encode(polymartUserId, StandardCharsets.UTF_8.toString());
            }

            URL url = new URL(baseUrl);

            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(Constants.TIMEOUT_MS);
            connection.setReadTimeout(Constants.TIMEOUT_MS);

            // Read the response from the server
            String response;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getResponseCode() >= 400 ?
                    connection.getErrorStream() : connection.getInputStream()))) {
                StringBuilder responseBuilder = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    responseBuilder.append(line);
                }
                response = responseBuilder.toString();
            }

            // Reject if the response code is not 200
            if (connection.getResponseCode() != 200) {
                try {
                    Constants.LOGGER.info("License validation failed for " + plugin.getName() + " (" + new JSONObject(response).getString("message") + ")");
                } catch (Exception e) {
                    Constants.LOGGER.info("License validation failed for " + plugin.getName() + " (Server error)");
                }
                return false;
            }

            JSONObject responseJson = new JSONObject(response);

            // Verify nonce is what was sent
            if (!responseJson.getString("nonce").equals(nonce)) {
                Constants.LOGGER.info("License validation failed for " + plugin.getName() + " (Nonce mismatch)");
                return false;
            }

            // Verify key and pluginId are what was sent
            if (!responseJson.getString("key").equals(key) || !responseJson.getString("pluginId").equals(pluginId)) {
                Constants.LOGGER.info("License validation failed for " + plugin.getName() + " (Key or pluginId mismatch)");
                return false;
            }

            // Verify the response signature
            String signature = responseJson.getString("signature");

            JSONObject dataToVerify = new JSONObject();
            dataToVerify.put("key", responseJson.getString("key"));
            dataToVerify.put("pluginId", responseJson.getString("pluginId"));
            dataToVerify.put("status", responseJson.getString("status"));
            dataToVerify.put("message", responseJson.getString("message"));
            dataToVerify.put("nonce", responseJson.getString("nonce"));

            String data = dataToVerify.toString();

            boolean isValid = SecretClient.isSignedByUs(data, signature);
            if (!isValid) {
                Constants.LOGGER.info("License validation failed for " + plugin.getName() + " (Signature mismatch)");
                return false;
            }

            // A genuine signed reply can still be a refusal (not_found, expired...), so only "valid" passes
            if (!"valid".equals(responseJson.getString("status"))) {
                Constants.LOGGER.info("License validation failed for " + plugin.getName() + " (" + responseJson.getString("message") + ")");
                return false;
            }

            HeartbeatManager.startHeartbeat(plugin, pluginId, key, sessionId);

            Constants.LOGGER.info("License validation succeeded for " + plugin.getName() + "!");
            return true;
        } catch (Exception e) {
            Constants.LOGGER.info("License validation failed for " + plugin.getName() + " (System error)");
            e.printStackTrace();
            return false;
        }
    }

    /**
     * Validates a license key with the MCLicense validation server.
     * <p>
     * This function performs several checks:
     * <ul>
     *     <li>Verifies the existence and content of the license file</li>
     *     <li>Validates the license key with the remote server</li>
     *     <li>Verifies the response signature for security</li>
     *     <li>Ensures the response matches the requested plugin and key</li>
     *     <li>Checks if the license is valid and not expired, reached max IPs, etc</li>
     * </ul>
     *
     * The license key should be placed in a file named 'mclicense.txt' in the plugin's data folder by the user, or be hardcoded by a marketplace.
     *
     * @param plugin The JavaPlugin instance requesting validation
     * @param pluginId The unique identifier assigned to your plugin by MCLicense
     * @return true if the license is valid and active, false otherwise
     */
    public static boolean validateKey(JavaPlugin plugin, String pluginId) {
        try {
            File licenseFile = new File(plugin.getDataFolder(), "mclicense.txt");
            String key = readLicenseKey(plugin, licenseFile);
            return key != null && validateLicenseWithServer(plugin, pluginId, key, licenseFile);
        } catch (Exception e) {
            Constants.LOGGER.info("License validation failed for " + plugin.getName() + " (System error)");
            e.printStackTrace();
            return false;
        }
    }

    /**
     * Validates the license like {@link #validateKey(JavaPlugin, String)}, and returns the encryption key
     * you set up for this version on your plugin's Encryption page.
     * <p>
     * The key is only sent when the license is valid, so code you encrypted with it can't be decrypted without one.
     * Use this instead of validateKey, not as well as it: each counts as a server on the license.
     *
     * @param plugin The JavaPlugin instance requesting validation
     * @param pluginId The unique identifier assigned to your plugin by MCLicense
     * @param version The version the key belongs to, exactly as written on the Encryption page
     * @return the key's raw bytes, or null if the license is not valid or the version is turned off
     */
    public static byte[] validateAndGetSecret(JavaPlugin plugin, String pluginId, String version) {
        try {
            String key = readLicenseKey(plugin, new File(plugin.getDataFolder(), "mclicense.txt"));
            return key == null ? null : SecretClient.fetch(plugin, pluginId, key, version);
        } catch (Exception e) {
            Constants.LOGGER.info("License validation failed for " + plugin.getName() + " (System error)");
            e.printStackTrace();
            return null;
        }
    }

    /**
     * Reads the license key from the license file. On the first run the file is empty: the key a
     * marketplace put in the jar is used and saved, and if there is none the user is asked for one.
     */
    private static String readLicenseKey(JavaPlugin plugin, File licenseFile) throws IOException {
        if (licenseFile.exists()) {
            String key = new String(Files.readAllBytes(licenseFile.toPath()), StandardCharsets.UTF_8).trim();
            if (!key.isEmpty()) return key;
        } else {
            plugin.getDataFolder().mkdirs();
            licenseFile.createNewFile();
        }

        String hardcodedKey = MarketplaceProvider.getHardcodedLicense();
        if (hardcodedKey == null) {
            Constants.LOGGER.info("License key is empty for " + plugin.getName() + "! Place your key in the 'mclicense.txt' file in the plugin folder and restart the server.");
            return null;
        }
        Files.write(licenseFile.toPath(), hardcodedKey.getBytes(StandardCharsets.UTF_8));
        return hardcodedKey;
    }

    /**
     * Writes a license key to the license file and validates it immediately.
     *
     * @param plugin The JavaPlugin instance requesting validation
     * @param pluginId The unique identifier assigned to your plugin by MCLicense
     * @return true if the license is valid and active, false otherwise
     */
    public static boolean writeAndValidate(JavaPlugin plugin, String pluginId, String key) {
        try {
            // Check if license file exists or create it
            File licenseFile = new File(plugin.getDataFolder(), "mclicense.txt");
            if (!licenseFile.exists()) {
                plugin.getDataFolder().mkdirs();
                licenseFile.createNewFile();
            }

            // Write key
            Files.write(licenseFile.toPath(), key.getBytes(StandardCharsets.UTF_8));

            // Validate the license
            return validateLicenseWithServer(plugin, pluginId, key, licenseFile);
        } catch (Exception e) {
            Constants.LOGGER.info("License write and validation failed for " + plugin.getName() + " (System error)");
            e.printStackTrace();
            return false;
        }
    }
}