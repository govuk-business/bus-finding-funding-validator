package uk.gov.business.fundingvalidator.config;

import static java.util.Objects.requireNonNullElse;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where the funding data API is, and the token the validator reads it with.
 *
 * @param address the API's address, such as {@code https://funding-data.example}. A secure address, except on the
 *     developer's own computer. Without it the validator starts, but builds no draft
 * @param token a token for the API that can read, and record that a page has not changed. It is never logged
 */
@ConfigurationProperties("funding-validator.funding-data")
public record FundingDataProperties(
        @Nullable String address, @Nullable String token) {

    // A token is sent in a header, so it can hold no spaces or control characters.
    private static final Pattern TOKEN = Pattern.compile("[\\x21-\\x7E]*");

    private static final Pattern ADDRESS =
            Pattern.compile("(https://[\\w.-]+|http://(localhost|127\\.0\\.0\\.1))(:\\d{1,5})?");

    public FundingDataProperties {
        address = requireNonNullElse(address, "").strip().replaceFirst("/+$", "");
        token = requireNonNullElse(token, "").strip();
        if (!TOKEN.matcher(token).matches()) {
            // Never says what the token is.
            throw new IllegalArgumentException(
                    "FUNDING_DATA_API_TOKEN must be one token, with no spaces or line breaks in it");
        }
        if (!address.isEmpty() && !ADDRESS.matcher(address).matches()) {
            throw new IllegalArgumentException(
                    "FUNDING_DATA_API_ADDRESS must be a secure web address with no path, such as https://funding-data.example");
        }
    }

    @Override
    public String address() {
        return requireNonNullElse(address, "");
    }

    @Override
    public String token() {
        return requireNonNullElse(token, "");
    }

    // The token is a secret.
    @Override
    public String toString() {
        return "FundingDataProperties[address=" + address + "]";
    }
}
