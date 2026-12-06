package tw.nekomimi.nekogram.translator;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.telegram.messenger.ApplicationLoader;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import okhttp3.HttpUrl;

public final class GeminiSettings {
    public static final String DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta";
    public static final String DEFAULT_MODEL = "gemini-3.5-flash-lite";
    private static final String KEY_ALIAS = "neko_gemini_api_key";
    private static Config current;

    private GeminiSettings() {}

    public record Config(HttpUrl baseUrl, String model, String apiKey, String revision) {
        public HttpUrl endpoint() {
            return baseUrl.newBuilder().addPathSegment("models")
                    .addPathSegment(model + ":generateContent").build();
        }
    }

    private static SharedPreferences preferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences("gemini_translation", Context.MODE_PRIVATE);
    }

    public static synchronized Config get() {
        if (current == null) {
            SharedPreferences preferences = preferences();
            String key = "";
            if (Build.VERSION.SDK_INT >= 23) {
                String encrypted = preferences.getString("key", "");
                if (!encrypted.isEmpty()) {
                    try {
                        key = decode(encrypted);
                    } catch (GeneralSecurityException | IllegalArgumentException ignored) {
                        // A restored preference may no longer have its device key.
                    }
                }
            }
            current = new Config(HttpUrl.get(preferences.getString("baseUrl", DEFAULT_BASE_URL)),
                    preferences.getString("model", DEFAULT_MODEL), key,
                    preferences.getString("revision", "default"));
        }
        return current;
    }

    public static HttpUrl parseBaseUrl(String value) {
        String url = value.trim();
        if (url.isEmpty()) {
            return HttpUrl.get(DEFAULT_BASE_URL);
        }
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null || !parsed.isHttps() || !parsed.username().isEmpty() || !parsed.password().isEmpty()
                || parsed.query() != null || parsed.fragment() != null) {
            throw new IllegalArgumentException();
        }
        if (parsed.encodedPath().length() > 1 && parsed.encodedPath().endsWith("/")) {
            parsed = parsed.newBuilder().removePathSegment(parsed.pathSize() - 1).build();
        }
        return parsed;
    }

    public static String parseModel(String value) {
        String model = value.trim();
        if (model.isEmpty()) {
            return DEFAULT_MODEL;
        }
        if (!model.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")) {
            throw new IllegalArgumentException();
        }
        return model;
    }

    public static synchronized void save(HttpUrl baseUrl, String model, String apiKey) throws GeneralSecurityException {
        Config previous = get();
        String key = apiKey.trim();
        if (previous.baseUrl().equals(baseUrl) && previous.model().equals(model) && previous.apiKey().equals(key)) {
            return;
        }
        String revision = UUID.randomUUID().toString();
        SharedPreferences.Editor editor = preferences().edit().putString("baseUrl", baseUrl.toString())
                .putString("model", model).putString("revision", revision);
        if (!key.isEmpty() && Build.VERSION.SDK_INT >= 23) {
            editor.putString("key", encode(key));
        } else {
            editor.remove("key");
        }
        editor.apply();
        current = new Config(baseUrl, model, key, revision);
    }

    private static SecretKey deviceKey() throws GeneralSecurityException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        try {
            store.load(null);
        } catch (java.io.IOException e) {
            throw new GeneralSecurityException(e);
        }
        SecretKey key = (SecretKey) store.getKey(KEY_ALIAS, null);
        if (key != null) {
            return key;
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return generator.generateKey();
    }

    private static String encode(String key) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, deviceKey());
        return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                + Base64.encodeToString(cipher.doFinal(key.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
    }

    private static String decode(String value) throws GeneralSecurityException {
        String[] parts = value.split(":", 2);
        if (parts.length != 2) {
            throw new IllegalArgumentException();
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, deviceKey(),
                new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }
}
