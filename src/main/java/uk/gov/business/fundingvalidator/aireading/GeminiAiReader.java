package uk.gov.business.fundingvalidator.aireading;

import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import javax.net.ssl.SSLHandshakeException;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.constants.AiOutcome;

/**
 * Asks a Gemini model from Google to read a page. Everything that is particular to that supplier is here. It is for a
 * developer's computer, to compare models from two suppliers on the same pages. So it calls Google's service directly:
 * Google's own library would add some 20 others to the validator that is deployed, which does not use this.
 *
 * <p>There is one call for each page. It has no tools and cannot look anything up. A call that fails is not made again,
 * so the time limit is the most a check can wait.
 */
public final class GeminiAiReader implements AiReader, AutoCloseable {

    /** The one that is used unless a setting says otherwise. */
    public static final String USUAL_MODEL = "gemini-4-carbon";

    private static final String GOOGLE = "https://generativelanguage.googleapis.com";

    // From Google's price list on 29 December 2026, for paid use. The price of gemini-3.8-flash is the one from 1
    // January 2027, which is twice what it was before. A model is only added with its price, as spending is counted by
    // it.
    private static final Map<String, ModelCall.Price> PRICES = Map.of(
            "gemini-4-carbon", new ModelCall.Price(4, 20),
            "gemini-4-neon", new ModelCall.Price(3, 15),
            "gemini-3.8-flash", new ModelCall.Price(1.50, 7.50),
            "gemini-3.5-flash-lite", new ModelCall.Price(0.30, 2.50));

    // Why a model stopped, where that is because of what the page or the reply says.
    private static final Set<String> DECLINED =
            Set.of("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "RECITATION");

    // The key or the model's name is wrong, the account has no money left, or it has reached a limit. What Google says
    // of
    // these does not depend on what was sent. A limit can be none at all, for a model that needs a paid account.
    private static final Set<Integer> ABOUT_THE_ACCOUNT = Set.of(401, 402, 403, 404, 429);
    private static final String KEY_IS_WRONG = "API key not valid";
    private static final Set<Integer> BUSY = Set.of(429, 503);

    // Far more than the longest reply. Anything longer is not an answer from a model.
    private static final long LONGEST_ANSWER_IN_BYTES = 1_000_000;

    private final HttpClient client;
    private final URI address;
    private final String key;
    private final String model;
    private final ModelCall.Price price;
    private final Duration timeLimit;
    private final JsonMapper jsonMapper;

    public GeminiAiReader(String key, String model, Duration timeLimit, JsonMapper jsonMapper) {
        this(key, model, timeLimit, jsonMapper, GOOGLE);
    }

    /** @param service where to send requests, for tests */
    GeminiAiReader(String key, String model, Duration timeLimit, JsonMapper jsonMapper, String service) {
        ModelCall.Price known = PRICES.get(model);
        if (known == null) {
            throw new IllegalArgumentException("There is no price for the model " + model);
        }
        this.key = key;
        this.model = model;
        this.price = known;
        this.timeLimit = timeLimit;
        this.jsonMapper = jsonMapper;
        this.address = URI.create(service + "/v1/models/" + model + ":generateContent");
        // It follows no redirects, so neither the key nor a page can be sent on to another address.
        this.client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /** The models that can be chosen, which are those whose prices are known. */
    public static List<String> models() {
        return PRICES.keySet().stream().sorted().toList();
    }

    @Override
    public String name() {
        return model;
    }

    @Override
    public AiAnswer read(AiRequest request) {
        String message = AiInstructions.message(request);
        long mostItCouldCost = ModelCall.mostItCouldCost(request, message, price, jsonMapper);
        HttpResponse<String> response = send(body(request, message), mostItCouldCost);
        JsonNode answer = json(response.body());
        if (response.statusCode() != 200) {
            throw refused(response.statusCode(), answer);
        }
        if (answer == null) {
            throw notUnderstood(mostItCouldCost);
        }
        return answer(answer, mostItCouldCost);
    }

    private HttpResponse<String> send(String body, long mostItCouldCost) {
        HttpRequest request = HttpRequest.newBuilder(address)
                // In a header, not in the address, which other systems can log.
                .header("x-goog-api-key", key)
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        CompletableFuture<HttpResponse<String>> call =
                client.sendAsync(request, BodyHandlers.limiting(BodyHandlers.ofString(), LONGEST_ANSWER_IN_BYTES));
        try {
            // The one limit, for the whole of the call. The client's own is only for the start of the answer.
            return call.get(timeLimit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            call.cancel(true);
            throw new AiNotReadException(AiOutcome.TOOK_TOO_LONG, "Google did not answer in time", mostItCouldCost);
        } catch (InterruptedException e) {
            call.cancel(true);
            Thread.currentThread().interrupt();
            throw new AiNotReadException(
                    AiOutcome.FAILED, "The validator stopped before Google answered", mostItCouldCost);
        } catch (ExecutionException e) {
            throw notAnswered(e, mostItCouldCost);
        }
    }

    private String body(AiRequest request, String message) {
        return jsonMapper.writeValueAsString(Map.of(
                "systemInstruction",
                Map.of("parts", List.of(Map.of("text", AiInstructions.TEXT))),
                "contents",
                List.of(Map.of("role", "user", "parts", List.of(Map.of("text", message)))),
                "generationConfig",
                Map.of(
                        "maxOutputTokens",
                        ModelCall.LONGEST_REPLY,
                        // The task is narrow, so the least thinking that every one of the models offers is asked for.
                        "thinkingConfig",
                        Map.of("thinkingLevel", "LOW"),
                        "responseMimeType",
                        "application/json",
                        "responseJsonSchema",
                        AiInstructions.format(request.sectors())),
                // Google can keep each request and reply for the owner of the account to look at. This asks it not to.
                // It keeps its own record, for a time, to look for misuse.
                "store",
                false));
    }

    private AiAnswer answer(JsonNode answer, long mostItCouldCost) {
        if (answer.at("/promptFeedback/blockReason").isString()) {
            // Google does not charge for a request that it stops before the model has it.
            throw new AiNotReadException(AiOutcome.DECLINED, "Google did not let the model read the page", 0);
        }
        JsonNode candidate = answer.at("/candidates/0");
        JsonNode usage = answer.path("usageMetadata");
        int requestSize = usage.path("promptTokenCount").asInt(0);
        int words = usage.path("candidatesTokenCount").asInt(0);
        // Thinking is counted apart from the reply, and is charged for as part of it.
        int replySize = words + usage.path("thoughtsTokenCount").asInt(0);
        String stopped = candidate.path("finishReason").asString("");
        // A size that is not given would be counted as if it were free. A reply that is cut short can be all thinking.
        if (requestSize <= 0
                || stopped.isBlank()
                || (stopped.equals("STOP") && words <= 0)
                || (stopped.equals("MAX_TOKENS") && replySize <= 0)) {
            throw notUnderstood(mostItCouldCost);
        }
        long cost = price.cost(requestSize, replySize);
        // Google does not charge for all of these. The cost that is counted is never less than the charge.
        if (DECLINED.contains(stopped)) {
            throw new AiNotReadException(AiOutcome.DECLINED, "The model declined to read the page: " + stopped, cost);
        }
        if (stopped.equals("MAX_TOKENS")) {
            throw new AiNotReadException(AiOutcome.CUT_SHORT, "The model's reply was cut short", cost);
        }
        if (!stopped.equals("STOP")) {
            throw new AiNotReadException(AiOutcome.FAILED, "The model stopped before the end: " + stopped, cost);
        }
        return new AiAnswer(
                ModelCall.reply(words(candidate), cost, jsonMapper),
                answer.path("modelVersion").asString(model),
                AiInstructions.VERSION,
                requestSize,
                replySize,
                cost);
    }

    private static String words(JsonNode candidate) {
        return candidate
                .at("/content/parts")
                .valueStream()
                .filter(part -> !part.path("thought").asBoolean(false))
                .map(part -> part.path("text").asString(""))
                .collect(Collectors.joining());
    }

    private @Nullable JsonNode json(String body) {
        try {
            return jsonMapper.readTree(body);
        } catch (JacksonException e) {
            // Why is not kept, as it could repeat words of the answer.
            return null;
        }
    }

    // Google answered with an error, which it does not charge for.
    private static AiNotReadException refused(int status, @Nullable JsonNode answer) {
        String reason = answer == null
                ? ""
                : answer.at("/error/message").asString("").strip().replaceAll("\\s+", " ");
        String said = "";
        if (ABOUT_THE_ACCOUNT.contains(status)) {
            said = ": " + (reason.isBlank() ? "no reason given" : reason);
        } else if (status == 400 && reason.startsWith(KEY_IS_WRONG)) {
            // Google answers 400 for much else, and what it says then could repeat what was sent.
            said = ": " + KEY_IS_WRONG;
        }
        return new AiNotReadException(
                BUSY.contains(status) ? AiOutcome.BUSY : AiOutcome.FAILED,
                "Google answered with status %d%s".formatted(status, said),
                0);
    }

    // There was no answer, or only part of one. Unless the call never reached Google it may still be charged for, and
    // nothing says how much.
    private static AiNotReadException notAnswered(ExecutionException e, long mostItCouldCost) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConnectException || cause instanceof SSLHandshakeException) {
                return new AiNotReadException(
                        AiOutcome.FAILED,
                        "Google could not be reached: " + cause.getClass().getSimpleName(),
                        0);
            }
        }
        return notUnderstood(mostItCouldCost);
    }

    private static AiNotReadException notUnderstood(long mostItCouldCost) {
        return new AiNotReadException(
                AiOutcome.FAILED, "What Google sent back was not complete or could not be read", mostItCouldCost);
    }

    // Does not wait for a call that is under way.
    @Override
    public void close() {
        client.shutdownNow();
    }
}
