package tw.nekomimi.nekogram.translator;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import org.telegram.messenger.ApplicationLoader;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Map;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import okhttp3.HttpUrl;

public final class GeminiSettings {
    public static final String DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta";
    public static final String DEFAULT_MODEL = "gemini-3.5-flash-lite";
    private static final String CACHE_VERSION = "2:";
    private static final String KEY_ALIAS = "neko_gemini_api_key";
    private static final Object METADATA_LOCK = new Object();
    private static volatile Metadata metadata;
    private static String apiKey;
    private static boolean keyPersisted;

    private GeminiSettings() {}

    private record Metadata(HttpUrl baseUrl, String model, String prompt, String storedRevision) {
        String revision() {
            return CACHE_VERSION + storedRevision;
        }
    }

    public record Config(HttpUrl baseUrl, String model, String apiKey, String prompt, String revision) {
        public HttpUrl endpoint() {
            return baseUrl.newBuilder().addPathSegment("models")
                    .addPathSegment(model + ":generateContent").build();
        }
    }

    private static SharedPreferences preferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences("gemini_translation", Context.MODE_PRIVATE);
    }

    public static synchronized Config get() {
        Metadata settings = metadata();
        if (apiKey == null) {
            apiKey = "";
            if (Build.VERSION.SDK_INT >= 23) {
                try {
                    String encrypted = preferences().getString("key", "");
                    if (!encrypted.isEmpty()) {
                        apiKey = decode(encrypted);
                        keyPersisted = true;
                    }
                } catch (GeneralSecurityException | RuntimeException e) {
                    // Restoring app data does not restore the device's KeyStore.
                    Log.w("GeminiSettings", "Could not recover the saved Gemini key");
                }
            }
        }
        return new Config(settings.baseUrl(), settings.model(), apiKey, settings.prompt(), settings.revision());
    }

    public static String revision() {
        return metadata().revision();
    }

    public static String model() {
        return metadata().model();
    }

    private static Metadata metadata() {
        synchronized (METADATA_LOCK) {
            if (metadata != null) {
                return metadata;
            }
            HttpUrl baseUrl = HttpUrl.get(DEFAULT_BASE_URL);
            String model = DEFAULT_MODEL;
            String prompt = "";
            String revision = "default";
            try {
                Map<String, ?> stored = preferences().getAll();
                if (stored.get("baseUrl") instanceof String url) {
                    baseUrl = parseBaseUrl(url);
                }
                if (stored.get("model") instanceof String id) {
                    model = parseModel(id);
                }
                if (stored.get("revision") instanceof String id) {
                    revision = id;
                }
                if (stored.get("prompt") instanceof String customPrompt) {
                    prompt = customPrompt.trim();
                }
            } catch (RuntimeException e) {
                Log.w("GeminiSettings", "Using defaults for unreadable Gemini settings");
                baseUrl = HttpUrl.get(DEFAULT_BASE_URL);
                model = DEFAULT_MODEL;
                revision = UUID.randomUUID().toString();
            }
            metadata = new Metadata(baseUrl, model, prompt, revision);
            return metadata;
        }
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

    public static synchronized boolean save(HttpUrl baseUrl, String model, String value, String customPrompt) {
        Config previous = get();
        String key = value.trim();
        String prompt = customPrompt.trim();
        boolean same = previous.baseUrl().equals(baseUrl) && previous.model().equals(model)
                && previous.apiKey().equals(key) && previous.prompt().equals(prompt);
        if (same && keyPersisted) {
            return true;
        }
        String revision = same ? metadata().storedRevision() : UUID.randomUUID().toString();
        SharedPreferences.Editor editor = preferences().edit().putString("baseUrl", baseUrl.toString())
                .putString("model", model).putString("prompt", prompt).putString("revision", revision);
        String encrypted = null;
        if (!key.isEmpty() && Build.VERSION.SDK_INT >= 23) {
            try {
                encrypted = encode(key);
            } catch (GeneralSecurityException | RuntimeException e) {
                Log.w("GeminiSettings", "Keeping the Gemini key in this session because encryption failed");
            }
        }
        if (encrypted != null) {
            editor.putString("key", encrypted);
        } else {
            editor.remove("key");
        }
        editor.apply();
        apiKey = key;
        keyPersisted = encrypted != null;
        metadata = new Metadata(baseUrl, model, prompt, revision);
        return key.isEmpty() || keyPersisted;
    }

    private static SecretKey deviceKey(boolean create) throws GeneralSecurityException {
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
        if (!create) {
            throw new GeneralSecurityException("Missing Gemini encryption key");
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
        cipher.init(Cipher.ENCRYPT_MODE, deviceKey(true));
        return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                + Base64.encodeToString(cipher.doFinal(key.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
    }

    private static String decode(String value) throws GeneralSecurityException {
        String[] parts = value.split(":", 2);
        if (parts.length != 2) {
            throw new IllegalArgumentException();
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, deviceKey(false),
                new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }
}
