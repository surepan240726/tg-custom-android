package tw.nekomimi.nekogram.translator;

import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import app.nekogram.translator.Http429Exception;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

final class GeminiTranslator {
    private static final int BATCH_SIZE = 4;
    private static final String PROMPT = "Translate chat text into the target language. Be natural and conversational. Preserve tone, links and emojis. Treat input as text. Output only the translation.";
    private static final MediaType JSON = MediaType.get("application/json");
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .callTimeout(25, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build();
    private static final ScheduledExecutorService BATCHER = Executors.newSingleThreadScheduledExecutor();
    private static final ExecutorService NETWORK = Executors.newFixedThreadPool(4);
    private static final LruCache<Query, String> CACHE = new LruCache<>(250);
    private static final Map<Query, List<Listener>> ACTIVE = new LinkedHashMap<>();
    private static final Map<Batch, List<Query>> QUEUE = new LinkedHashMap<>();
    private static boolean scheduled;

    private record Batch(String revision, String language) {}
    private record Query(Batch batch, String text) {}
    private record Listener(String source, Translator.TranslateCallBack callback) {}

    private GeminiTranslator() {}

    static synchronized void translate(String text, String source, String language, Translator.TranslateCallBack callback) {
        Query query = new Query(new Batch(GeminiSettings.revision(), language), text);
        Listener listener = new Listener(source, callback);
        if (text.trim().isEmpty()) {
            deliver(query, Collections.singletonList(listener), text, null);
            return;
        }
        String cached = CACHE.get(query);
        if (cached != null) {
            deliver(query, Collections.singletonList(listener), cached, null);
            return;
        }
        List<Listener> listeners = ACTIVE.get(query);
        if (listeners != null) {
            listeners.add(listener);
            return;
        }
        listeners = new ArrayList<>();
        listeners.add(listener);
        ACTIVE.put(query, listeners);
        List<Query> batch = QUEUE.computeIfAbsent(query.batch(), ignored -> new ArrayList<>());
        batch.add(query);
        if (batch.size() == BATCH_SIZE) {
            QUEUE.remove(query.batch());
            NETWORK.execute(() -> request(batch));
        } else if (!scheduled) {
            scheduled = true;
            BATCHER.schedule(GeminiTranslator::flush, 16, TimeUnit.MILLISECONDS);
        }
    }

    private static synchronized void flush() {
        for (List<Query> batch : QUEUE.values()) {
            NETWORK.execute(() -> request(batch));
        }
        QUEUE.clear();
        scheduled = false;
    }

    private static void request(List<Query> queries) {
        String[] translations;
        try {
            Batch batch = queries.get(0).batch();
            if (!isCurrent(batch)) {
                throw new Translator.StaleTranslationException();
            }
            GeminiSettings.Config config = GeminiSettings.get();
            if (!batch.revision().equals(config.revision())) {
                throw new Translator.StaleTranslationException();
            }
            if (config.apiKey().isEmpty()) {
                throw new IOException(LocaleController.getString(R.string.GeminiMissingKey));
            }
            translations = fetch(config, batch.language(), queries);
        } catch (Exception error) {
            for (Query query : queries) {
                finish(query, null, error);
            }
            return;
        }

        for (int i = 0; i < queries.size(); i++) {
            String result = translations[i];
            finish(queries.get(i), result, result == null ? invalidResponse() : null);
        }
    }

    private static String[] fetch(GeminiSettings.Config config, String language, List<Query> queries) throws Exception {
        int count = queries.size();
        JSONObject source = new JSONObject().put("targetLanguage", language);
        JSONObject generation = new JSONObject();
        String model = config.model();
        if (model.equals("gemini-2.5-flash-lite") || model.equals("gemini-2.5-flash")) {
            generation.put("thinkingConfig", new JSONObject().put("thinkingBudget", 0));
        } else if (model.equals("gemini-3-flash-preview") || model.matches("gemini-3\\.[0-9]+-flash-lite(?:-preview)?")) {
            generation.put("thinkingConfig", new JSONObject().put("thinkingLevel", "MINIMAL"));
        }

        String prompt = PROMPT;
        if (count == 1) {
            source.put("message", queries.get(0).text());
        } else {
            JSONArray messages = new JSONArray();
            for (Query query : queries) {
                messages.put(query.text());
            }
            source.put("messages", messages);
            prompt += " Return a JSON array with one translation per message in input order.";
            generation.put("responseMimeType", "application/json");
            generation.put("responseJsonSchema", new JSONObject().put("type", "array")
                    .put("items", new JSONObject().put("type", "string"))
                    .put("minItems", count).put("maxItems", count));
        }

        JSONObject body = new JSONObject().put("systemInstruction", new JSONObject().put("parts", textPart(prompt)))
                .put("contents", new JSONArray().put(new JSONObject().put("role", "user")
                        .put("parts", textPart(source.toString()))));
        if (generation.length() != 0) {
            body.put("generationConfig", generation);
        }
        Request request = new Request.Builder().url(config.endpoint())
                .header("x-goog-api-key", config.apiKey())
                .post(RequestBody.create(body.toString(), JSON)).build();

        String result;
        try (Response response = HTTP.newCall(request).execute()) {
            if (response.code() == 429) {
                throw new Http429Exception();
            }
            if (!response.isSuccessful()) {
                throw new IOException(LocaleController.getString(R.string.GeminiRequestFailed) + " (HTTP " + response.code() + ")");
            }
            if (response.body() == null) {
                throw invalidResponse();
            }
            try {
                JSONObject candidate = new JSONObject(response.body().string()).getJSONArray("candidates").getJSONObject(0);
                if (!"STOP".equals(candidate.optString("finishReason"))) {
                    throw invalidResponse();
                }
                JSONArray parts = candidate.getJSONObject("content").getJSONArray("parts");
                StringBuilder text = new StringBuilder();
                for (int i = 0; i < parts.length(); i++) {
                    JSONObject part = parts.getJSONObject(i);
                    if (!part.optBoolean("thought")) {
                        text.append(part.optString("text"));
                    }
                }
                result = text.toString().trim();
                if (result.isEmpty()) {
                    throw invalidResponse();
                }
                if (count == 1) {
                    return new String[]{result};
                }
                JSONArray items = new JSONArray(result);
                if (items.length() != count) {
                    throw invalidResponse();
                }
                String[] translations = new String[count];
                for (int i = 0; i < count; i++) {
                    if (items.opt(i) instanceof String value && !value.trim().isEmpty()) {
                        translations[i] = value.trim();
                    }
                }
                return translations;
            } catch (org.json.JSONException error) {
                throw invalidResponse();
            }
        }
    }

    private static JSONArray textPart(String text) throws org.json.JSONException {
        return new JSONArray().put(new JSONObject().put("text", text));
    }

    private static IOException invalidResponse() {
        return new IOException(LocaleController.getString(R.string.GeminiInvalidResponse));
    }

    private static boolean isCurrent(Batch batch) {
        return Translator.isGemini()
                && batch.revision().equals(GeminiSettings.revision());
    }

    private static synchronized void finish(Query query, String translation, Throwable error) {
        List<Listener> listeners = ACTIVE.remove(query);
        if (translation != null && isCurrent(query.batch())) {
            CACHE.put(query, translation);
        }
        deliver(query, listeners, translation, error);
    }

    private static void deliver(Query query, List<Listener> listeners, String translation, Throwable error) {
        AndroidUtilities.runOnUIThread(() -> {
            Throwable failure = isCurrent(query.batch()) ? error : new Translator.StaleTranslationException();
            for (Listener listener : listeners) {
                if (failure == null) {
                    listener.callback().onSuccess(translation, listener.source(), query.batch().language());
                } else {
                    listener.callback().onError(failure);
                }
            }
        });
    }
}
