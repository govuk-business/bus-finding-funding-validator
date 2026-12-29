package uk.gov.business.fundingvalidator.constants;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;

/** What came of asking the AI reader to read a page. */
public enum AiOutcome {
    READ("read"),
    // For each of the rest there is no reply to use, and the draft is built from what code read alone.
    /** The model did not answer in time. */
    TOOK_TOO_LONG("took-too-long"),
    /** The model's supplier would not take the request just then. */
    BUSY("busy"),
    /** The model would not read the page. */
    DECLINED("declined"),
    /** The reply was too long to finish. */
    CUT_SHORT("cut-short"),
    /** The page is longer than the longest that is sent. It was not sent. */
    PAGE_TOO_LONG("page-too-long"),
    /** The most that can be spent in a month had been spent. The page was not sent. */
    MONTHLY_LIMIT_REACHED("monthly-limit-reached"),
    /** Anything else. The log says what. */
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
