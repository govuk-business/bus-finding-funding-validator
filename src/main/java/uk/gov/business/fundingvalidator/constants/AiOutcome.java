package uk.gov.business.fundingvalidator.constants;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;

/** What came of asking the AI reader to read a page. */
public enum AiOutcome {
    READ("read"),
    /** There is no reply to use. The draft is built from what code read alone. */
    FAILED("failed");

    private final String code;

    AiOutcome(String code) {
        this.code = code;
    }

    /** The outcome as the database holds it, and as a draft gives it. */
    @JsonValue
    public String code() {
        return code;
    }

    public static AiOutcome of(String code) {
        return Arrays.stream(values())
                .filter(outcome -> outcome.code.equals(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("There is no outcome " + code));
    }
}
