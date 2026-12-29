package uk.gov.business.fundingvalidator.aireading;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.LogLevel;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.JsonOutputFormat;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.net.ssl.SSLHandshakeException;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.constants.AiOutcome;

/**
 * Asks a model from Anthropic to read a page, through Anthropic's own library. Everything that is particular to that
 * supplier is here, so moving to AWS Bedrock changes this class and some settings.
 *
 * <p>There is one call for each page. It has no tools and cannot look anything up. A call that fails is not made again,
 * so the time limit is the most a check can wait.
 */
public final class AnthropicAiReader implements AiReader, AutoCloseable {

    /** The one that is used unless a setting says otherwise. */
    public static final String USUAL_MODEL = "claude-opus-5-5";

    /** US dollars for a million tokens, which is the same as millionths of a dollar for one token. */
    private record Price(double request, double reply) {}

    // From Anthropic's price list on 29 December 2026. Haiku costs more for a request of over 100,000 tokens, which the
    // longest page that can be sent is well within. A model is only added with its price, as spending is counted by it.
    private static final Map<String, Price> PRICES = Map.of(
            "claude-opus-5-5", new Price(4, 20),
            "claude-opus-5-6", new Price(4, 20),
            "claude-sonnet-5-5", new Price(2, 10),
            "claude-sonnet-5-6", new Price(2, 10),
            "claude-haiku-5-5", new Price(0.10, 0.50));

    // Room for a page that names many places, each with its sentence, and for the model's thinking, which counts as
    // well.
    private static final long LONGEST_REPLY = 8000;

    // Fewer characters to a token than English has, so that a cost that has to be guessed is not guessed too low.
    private static final int CHARACTERS_IN_TOKEN = 2;

    // The key or the model's name is wrong. What the supplier says of these does not depend on what was sent.
    private static final Set<Integer> SETTING_IS_WRONG = Set.of(401, 403, 404);
    private static final Set<Integer> BUSY = Set.of(429, 503, 529);

    private final AnthropicClient client;
    private final String model;
    private final Price price;
    private final JsonMapper jsonMapper;

    public AnthropicAiReader(String key, String model, Duration timeLimit, JsonMapper jsonMapper) {
        this(key, model, timeLimit, jsonMapper, null);
    }

    /** @param address where to send requests in place of Anthropic, for tests */
    AnthropicAiReader(String key, String model, Duration timeLimit, JsonMapper jsonMapper, @Nullable String address) {
        Price known = PRICES.get(model);
        if (known == null) {
            throw new IllegalArgumentException("There is no price for the model " + model);
        }
        this.model = model;
        this.price = known;
        this.jsonMapper = jsonMapper;
        // The library can log whole requests if an environment variable asks it to. The level set here comes first.
        var builder = AnthropicOkHttpClient.builder()
                .apiKey(key)
                .timeout(timeLimit)
                .maxRetries(0)
                .logLevel(LogLevel.OFF);
        if (address != null) {
            builder.baseUrl(address);
        }
        this.client = builder.build();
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
        String page = AiInstructions.message(request);
        try {
            return answer(client.messages().create(params(request, page)));
        } catch (AnthropicServiceException e) {
            throw refused(e);
        } catch (AnthropicIoException e) {
            throw notAnswered(e, mostItCouldCost(request, page));
        } catch (AnthropicException e) {
            // The library could not make sense of what came back, which it only finds out as each part is used. The
            // call may have been charged for.
            throw new AiNotReadException(
                    AiOutcome.FAILED, "What Anthropic sent back could not be read", mostItCouldCost(request, page));
        }
    }

    private AiAnswer answer(Message message) {
        long cost = cost(message.usage().inputTokens(), message.usage().outputTokens());
        StopReason stopped = message.stopReason().orElse(null);
        if (StopReason.REFUSAL.equals(stopped)) {
            throw new AiNotReadException(AiOutcome.DECLINED, "The model declined to read the page", cost);
        }
        if (StopReason.MAX_TOKENS.equals(stopped)) {
            throw new AiNotReadException(AiOutcome.CUT_SHORT, "The model's reply was cut short", cost);
        }
        if (!StopReason.END_TURN.equals(stopped)) {
            throw new AiNotReadException(AiOutcome.FAILED, "The model stopped before the end: " + stopped, cost);
        }
        return new AiAnswer(
                reply(message, cost),
                message.model().asString(),
                AiInstructions.VERSION,
                Math.toIntExact(message.usage().inputTokens()),
                Math.toIntExact(message.usage().outputTokens()),
                cost);
    }

    private MessageCreateParams params(AiRequest request, String page) {
        var schema = JsonOutputFormat.Schema.builder();
        AiInstructions.format(request.sectors())
                .forEach((name, value) -> schema.putAdditionalProperty(name, JsonValue.from(value)));
        return MessageCreateParams.builder()
                .model(model)
                .maxTokens(LONGEST_REPLY)
                .system(AiInstructions.TEXT)
                .addUserMessage(page)
                .outputConfig(OutputConfig.builder()
                        // The task is narrow, so the least thinking is asked for.
                        .effort(OutputConfig.Effort.LOW)
                        .format(JsonOutputFormat.builder()
                                .schema(schema.build())
                                .build())
                        .build())
                .build();
    }

    private AiReply reply(Message message, long cost) {
        String json = message.content().stream()
                .flatMap(block -> block.text().stream())
                .map(text -> text.text())
                .collect(Collectors.joining());
        try {
            // The database cannot keep this character, and no page has it. See PageCopy.
            if (json.contains("\\u0000")) {
                throw notInFormat(cost);
            }
            AiReply reply = jsonMapper.readValue(json, AiReply.class);
            if (reply != null) {
                return reply;
            }
        } catch (JacksonException e) {
            // Why is not kept, as it could repeat words of the reply.
        }
        throw notInFormat(cost);
    }

    private static AiNotReadException notInFormat(long cost) {
        return new AiNotReadException(AiOutcome.FAILED, "The model's reply is not in the set format", cost);
    }

    // Anthropic answered with an error, which it does not charge for.
    private static AiNotReadException refused(AnthropicServiceException e) {
        int status = e.statusCode();
        String said = SETTING_IS_WRONG.contains(status) ? ": " + e.apiMessage().orElse("no reason given") : "";
        return new AiNotReadException(
                BUSY.contains(status) ? AiOutcome.BUSY : AiOutcome.FAILED,
                "Anthropic answered with status %d (request %s)%s"
                        .formatted(status, e.requestId().orElse("unknown"), said),
                0);
    }

    // There was no answer, or only part of one. Unless the call never reached Anthropic it may still be charged for,
    // and
    // nothing says how much.
    private static AiNotReadException notAnswered(AnthropicIoException e, long mostItCouldCost) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof InterruptedIOException) {
                return new AiNotReadException(
                        AiOutcome.TOOK_TOO_LONG, "Anthropic did not answer in time", mostItCouldCost);
            }
            if (cause instanceof ConnectException
                    || cause instanceof UnknownHostException
                    || cause instanceof SSLHandshakeException) {
                return new AiNotReadException(
                        AiOutcome.FAILED,
                        "Anthropic could not be reached: " + cause.getClass().getSimpleName(),
                        0);
            }
        }
        return new AiNotReadException(AiOutcome.FAILED, "The connection to Anthropic was lost", mostItCouldCost);
    }

    private long mostItCouldCost(AiRequest request, String page) {
        int format = jsonMapper
                .writeValueAsString(AiInstructions.format(request.sectors()))
                .length();
        return cost((AiInstructions.TEXT.length() + page.length() + format) / CHARACTERS_IN_TOKEN, LONGEST_REPLY);
    }

    // In millionths of a dollar, rounded up.
    private long cost(long requestTokens, long replyTokens) {
        return (long) Math.ceil(requestTokens * price.request() + replyTokens * price.reply());
    }

    @Override
    public void close() {
        client.close();
    }
}
