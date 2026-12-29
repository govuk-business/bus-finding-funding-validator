package uk.gov.business.fundingvalidator.config;

import static java.util.Objects.requireNonNullElse;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import uk.gov.business.fundingvalidator.aireading.AnthropicAiReader;

/**
 * Whether an AI reader reads each page as well as code, which one, and its limits.
 *
 * @param kind {@code off}, which it is unless a setting says otherwise, {@code made-up} for the reader that calls
 *     nothing, or {@code anthropic} for the one that asks a model. The validator does not start with anything else, so a
 *     mistake is not taken for switched off
 * @param timeLimit the longest to wait for a model
 * @param longestPage the most characters of a page that are sent. A longer page is not sent at all
 * @param monthlyLimit the most to spend in a month, in US dollars. Once it is reached, no more pages are sent
 * @param anthropicKey the key for Anthropic. It is a secret, and is never logged. Without it that reader is off
 * @param anthropicModel the model to ask
 */
@ConfigurationProperties("funding-validator.ai-reader")
public record AiReaderProperties(
        @Nullable String kind,
        @Nullable Duration timeLimit,
        @Nullable Integer longestPage,
        @Nullable BigDecimal monthlyLimit,
        @Nullable String anthropicKey,
        @Nullable String anthropicModel) {

    public static final String OFF = "off";
    public static final String MADE_UP = "made-up";
    public static final String ANTHROPIC = "anthropic";

    private static final Duration USUAL_TIME_LIMIT = Duration.ofSeconds(40);
    // A check is held for four minutes, of which the page and the funding data API can take three. See CheckQueue.
    private static final Duration LONGEST_TIME_LIMIT = Duration.ofSeconds(45);
    private static final int USUAL_LONGEST_PAGE = 100_000;
    // Beyond this, some models charge more, which the cost of a call does not allow for. See AnthropicAiReader.
    private static final int LONGEST_LONGEST_PAGE = 150_000;
    private static final BigDecimal USUAL_MONTHLY_LIMIT = BigDecimal.TEN;
    private static final BigDecimal MOST_MONTHLY_LIMIT = BigDecimal.valueOf(1000);
    // A key is sent in a header, so it can hold no spaces or control characters.
    private static final Pattern KEY = Pattern.compile("[\\x21-\\x7E]*");

    public AiReaderProperties {
        kind = requireNonNullElse(kind, "").strip().toLowerCase(Locale.ROOT);
        if (kind.isEmpty()) {
            kind = OFF;
        }
        if (!kind.equals(OFF) && !kind.equals(MADE_UP) && !kind.equals(ANTHROPIC)) {
            throw new IllegalArgumentException("AI_READER must be off, made-up or anthropic");
        }
        timeLimit = requireNonNullElse(timeLimit, USUAL_TIME_LIMIT);
        if (timeLimit.compareTo(Duration.ofSeconds(1)) < 0 || timeLimit.compareTo(LONGEST_TIME_LIMIT) > 0) {
            throw new IllegalArgumentException("AI_READER_TIME_LIMIT must be from 1 to 45 seconds, such as 40s");
        }
        longestPage = requireNonNullElse(longestPage, USUAL_LONGEST_PAGE);
        if (longestPage < 1 || longestPage > LONGEST_LONGEST_PAGE) {
            throw new IllegalArgumentException("AI_READER_LONGEST_PAGE must be from 1 to 150000 characters");
        }
        monthlyLimit = requireNonNullElse(monthlyLimit, USUAL_MONTHLY_LIMIT);
        if (monthlyLimit.signum() < 0 || monthlyLimit.compareTo(MOST_MONTHLY_LIMIT) > 0) {
            throw new IllegalArgumentException("AI_READER_MONTHLY_LIMIT must be from 0 to 1000 US dollars");
        }
        anthropicKey = requireNonNullElse(anthropicKey, "").strip();
        if (!KEY.matcher(anthropicKey).matches()) {
            // Never says what the key is.
            throw new IllegalArgumentException(
                    "ANTHROPIC_API_KEY must be one key, with no spaces or line breaks in it");
        }
        anthropicModel = requireNonNullElse(anthropicModel, "").strip();
        if (anthropicModel.isEmpty()) {
            anthropicModel = AnthropicAiReader.USUAL_MODEL;
        }
        if (!AnthropicAiReader.models().contains(anthropicModel)) {
            throw new IllegalArgumentException(
                    "ANTHROPIC_MODEL must be one of " + String.join(", ", AnthropicAiReader.models()));
        }
    }

    // Each has a value once the settings are read.
    @Override
    public String kind() {
        return requireNonNullElse(kind, OFF);
    }

    @Override
    public Duration timeLimit() {
        return requireNonNullElse(timeLimit, USUAL_TIME_LIMIT);
    }

    @Override
    public Integer longestPage() {
        return requireNonNullElse(longestPage, USUAL_LONGEST_PAGE);
    }

    @Override
    public BigDecimal monthlyLimit() {
        return requireNonNullElse(monthlyLimit, USUAL_MONTHLY_LIMIT);
    }

    /** The monthly limit in millionths of a US dollar, as the cost of each call is kept. */
    public long monthlyLimitMicrodollars() {
        return monthlyLimit().movePointRight(6).longValue();
    }

    @Override
    public String anthropicKey() {
        return requireNonNullElse(anthropicKey, "");
    }

    @Override
    public String anthropicModel() {
        return requireNonNullElse(anthropicModel, AnthropicAiReader.USUAL_MODEL);
    }

    // The key is a secret.
    @Override
    public String toString() {
        return "AiReaderProperties[kind=%s, timeLimit=%s, longestPage=%d, monthlyLimit=%s, anthropicModel=%s]"
                .formatted(kind(), timeLimit(), longestPage(), monthlyLimit(), anthropicModel());
    }
}
