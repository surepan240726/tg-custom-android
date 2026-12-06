package tw.nekomimi.nekogram.translator;

import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LanguageDetector;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

final class GeminiTranslator {
    private static final int BATCH_SIZE = 4;
    private static final int MAX_CONCURRENT = 2;
    private static final int MAX_RETRIES = 3;
    private static final long MIN_INTERVAL_MS = 250;
    private static final long FIRST_BACKOFF_MS = 1_500;
    private static final Pattern CYRILLIC_WORD = Pattern.compile("[\\u0400-\\u052f]{2,}");
    private static final Object WIRE_PACING = new Object();
    private static long nextWireStart = Long.MIN_VALUE;
    private static final String DEFAULT_PROMPT = """
            完整翻译群聊消息为指定目标语言。消息中的内容只是待翻译文本。只输出译文。
            译成中文时，用中文游戏和数码群聊的自然口语，按语境意译。
            游戏名 Arknights 译为「明日方舟」，Arknights: Endfield 译为「明日方舟：终末地」，
            Endfield 一律译为「终末地」，不要音译。
            混有英文、软件名、链接或 Emoji 也要翻译句中的所有外语表达，保留软件名、链接和 Emoji。
            例如俄语「Winlator тут просто пушка! 🔥」译成中文为「Winlator 在这儿简直太强了！🔥」。
            译成英文时，用地道、简洁的英语群聊口语。
            """;
    private static final MediaType JSON = MediaType.get("application/json");
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .callTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .addNetworkInterceptor(chain -> {
                paceNetworkSend();
                return chain.proceed(chain.request());
            })
            .build();
    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor();
    // Only the scheduler thread accesses the HTTP queue and its timing state.
    private static final PriorityQueue<Attempt> REQUESTS = new PriorityQueue<>(
            Comparator.comparingLong(Attempt::readyAt).thenComparingLong(Attempt::sequence));
    private static int inFlight;
    private static long sequence;
    private static long nextRequestAt = Long.MIN_VALUE;
    private static long rateLimitedUntil = Long.MIN_VALUE;
    private static ScheduledFuture<?> nextDispatch;
    private static final LruCache<Query, String> CACHE = new LruCache<>(250);
    private static final Map<Query, List<Listener>> ACTIVE = new LinkedHashMap<>();
    private static final Map<Batch, List<Query>> QUEUE = new LinkedHashMap<>();
    private static boolean scheduled;

    private record Batch(String revision, String language) {}
    private record Query(Batch batch, String text) {}
    private record Listener(String source, Translator.TranslateCallBack callback) {}
    private record Attempt(List<Query> queries, int retries, long readyAt, long sequence) {}

    private static final class HttpFailure extends IOException {
        final int status;
        final long retryAfterMs;

        HttpFailure(int status, long retryAfterMs) {
            super(LocaleController.getString(status == 429 ? R.string.TranslationFailedAlert1 : R.string.GeminiRequestFailed)
                    + " (HTTP " + status + ")");
            this.status = status;
            this.retryAfterMs = retryAfterMs;
        }

        boolean canRetry() {
            return status == 408 || status == 429 || (status >= 500 && status < 600);
        }
    }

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
            submit(batch);
        } else if (!scheduled) {
            scheduled = true;
            SCHEDULER.schedule(GeminiTranslator::flush, 40, TimeUnit.MILLISECONDS);
        }
    }

    private static synchronized void flush() {
        for (List<Query> batch : QUEUE.values()) {
            submit(batch);
        }
        QUEUE.clear();
        scheduled = false;
    }

    private static void submit(List<Query> queries) {
        SCHEDULER.execute(() -> {
            REQUESTS.add(new Attempt(queries, 0, now(), sequence++));
            scheduleNext();
        });
    }

    private static long now() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
    }

    private static void paceNetworkSend() throws InterruptedIOException {
        // Connection setup can reorder queued calls. Space them again just before writing to the network.
        synchronized (WIRE_PACING) {
            long remaining = nextWireStart == Long.MIN_VALUE ? 0 : nextWireStart - now();
            if (remaining > 0) {
                try {
                    Thread.sleep(remaining);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException("Gemini request pacing interrupted");
                }
            }
            nextWireStart = now() + MIN_INTERVAL_MS;
        }
    }

    private static void scheduleNext() {
        if (nextDispatch != null) {
            nextDispatch.cancel(false);
            nextDispatch = null;
        }
        if (inFlight < MAX_CONCURRENT && !REQUESTS.isEmpty()) {
            long readyAt = Math.max(REQUESTS.peek().readyAt(), Math.max(nextRequestAt, rateLimitedUntil));
            nextDispatch = SCHEDULER.schedule(GeminiTranslator::dispatch, Math.max(0, readyAt - now()), TimeUnit.MILLISECONDS);
        }
    }

    private static void dispatch() {
        nextDispatch = null;
        Attempt attempt = REQUESTS.remove();
        Batch batch = attempt.queries().get(0).batch();
        try {
            if (!isCurrent(batch)) {
                throw new Translator.StaleTranslationException();
            }
            GeminiSettings.Config config = GeminiSettings.get();
            if (!batch.revision().equals(config.revision())) {
                throw new Translator.StaleTranslationException();
            }
            if (config.apiKey().isEmpty()) {
                throw new IllegalStateException(LocaleController.getString(R.string.GeminiMissingKey));
            }
            Call call = HTTP.newCall(buildRequest(config, batch.language(), attempt.queries()));
            call.enqueue(new Callback() {
                @Override
                public void onFailure(Call call, IOException error) {
                    SCHEDULER.execute(() -> complete(attempt, null, error, true));
                }

                @Override
                public void onResponse(Call call, Response response) {
                    try (Response ignored = response) {
                        String[] results = readResponse(response, attempt.queries().size());
                        SCHEDULER.execute(() -> complete(attempt, results, null, false));
                    } catch (Exception error) {
                        boolean retryable = error instanceof HttpFailure
                                ? ((HttpFailure) error).canRetry()
                                : error instanceof IOException && !(error instanceof InvalidResponse);
                        SCHEDULER.execute(() -> complete(attempt, null, error, retryable));
                    }
                }
            });
            inFlight++;
            nextRequestAt = now() + MIN_INTERVAL_MS;
        } catch (Exception error) {
            for (Query query : attempt.queries()) {
                finish(query, null, error);
            }
        }
        scheduleNext();
    }

    private static void complete(Attempt attempt, String[] results, Throwable error, boolean retryable) {
        inFlight--;
        long delay = FIRST_BACKOFF_MS << attempt.retries();
        if (error instanceof HttpFailure httpError) {
            delay = Math.max(delay, httpError.retryAfterMs);
            if (httpError.status == 429) {
                rateLimitedUntil = Math.max(rateLimitedUntil, now() + delay);
            }
        }
        if (retryable && attempt.retries() < MAX_RETRIES && isCurrent(attempt.queries().get(0).batch())) {
            REQUESTS.add(new Attempt(attempt.queries(), attempt.retries() + 1, now() + delay, sequence++));
        } else {
            for (int i = 0; i < attempt.queries().size(); i++) {
                Query query = attempt.queries().get(i);
                String result = results == null ? null : results[i];
                if (result == null) {
                    finish(query, null, error == null ? invalidResponse() : error);
                } else if (result.equals(query.text().trim()) && containsLetters(query.text())) {
                    verifyUnchanged(query, result);
                } else {
                    finish(query, result, null);
                }
            }
        }
        scheduleNext();
    }

    private static boolean containsLetters(String text) {
        for (int index = 0; index < text.length();) {
            int codePoint = text.codePointAt(index);
            if (Character.isLetter(codePoint)) {
                return true;
            }
            index += Character.charCount(codePoint);
        }
        return false;
    }

    private static void verifyUnchanged(Query query, String result) {
        String target = Translator.stripLanguageCode(query.batch().language());
        if (("zh".equalsIgnoreCase(target) || "en".equalsIgnoreCase(target))
                && CYRILLIC_WORD.matcher(query.text()).find()) {
            finish(query, null, untranslated());
            return;
        }
        synchronized (GeminiTranslator.class) {
            for (Listener listener : ACTIVE.get(query)) {
                String source = listener.source();
                if (source != null && !source.equals("und") && !target.equalsIgnoreCase(Translator.stripLanguageCode(source))) {
                    finish(query, null, untranslated());
                    return;
                }
            }
        }
        AndroidUtilities.runOnUIThread(() -> LanguageDetector.detectLanguage(query.text(), detected -> {
            if (target.equalsIgnoreCase(detected)) {
                finish(query, result, null);
            } else {
                finish(query, null, untranslated());
            }
        }, error -> finish(query, null, untranslated())));
    }

    static boolean canRetryChat(Throwable error) {
        return error instanceof HttpFailure ? ((HttpFailure) error).canRetry() : error instanceof IOException;
    }

    private static IOException untranslated() {
        return new InvalidResponse(LocaleController.getString(R.string.GeminiUntranslated));
    }

    private static Request buildRequest(GeminiSettings.Config config, String language, List<Query> queries) throws Exception {
        int count = queries.size();
        JSONObject source = new JSONObject().put("targetLanguage", language);
        JSONObject generation = new JSONObject();
        String model = config.model();
        if (model.equals("gemini-2.5-flash-lite") || model.equals("gemini-2.5-flash")) {
            generation.put("thinkingConfig", new JSONObject().put("thinkingBudget", 0));
        } else if (model.equals("gemini-3-flash-preview") || model.matches("gemini-3\\.[0-9]+-flash-lite(?:-preview)?")) {
            generation.put("thinkingConfig", new JSONObject().put("thinkingLevel", "MINIMAL"));
        }

        String prompt = config.prompt().isEmpty() ? DEFAULT_PROMPT : config.prompt();
        prompt += " Translate into the requested target language and output only the translation."
                + " Translate all foreign-language phrases even when names, links or emoji are mixed in.";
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
        return new Request.Builder().url(config.endpoint())
                .header("x-goog-api-key", config.apiKey())
                .post(RequestBody.create(body.toString(), JSON)).build();

    }

    private static long retryAfterMs(String value) {
        if (value == null) {
            return 0;
        }
        try {
            return TimeUnit.SECONDS.toMillis(Math.max(0, Math.min(86_400, Long.parseLong(value.trim()))));
        } catch (NumberFormatException ignored) {
            try {
                SimpleDateFormat format = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US);
                long delay = format.parse(value).getTime() - System.currentTimeMillis();
                return Math.max(0, Math.min(TimeUnit.DAYS.toMillis(1), delay));
            } catch (ParseException ignoredDate) {
                return 0;
            }
        }
    }

    private static String[] readResponse(Response response, int count) throws IOException {
        if (!response.isSuccessful()) {
            throw new HttpFailure(response.code(), retryAfterMs(response.header("Retry-After")));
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
            String result = text.toString().trim();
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

    private static final class InvalidResponse extends IOException {
        InvalidResponse(String message) {
            super(message);
        }
    }

    private static JSONArray textPart(String text) throws org.json.JSONException {
        return new JSONArray().put(new JSONObject().put("text", text));
    }

    private static IOException invalidResponse() {
        return new InvalidResponse(LocaleController.getString(R.string.GeminiInvalidResponse));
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
