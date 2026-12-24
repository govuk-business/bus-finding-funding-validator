package uk.gov.business.fundingvalidator.constants;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Which of three things the AI reader says is true of a data item on a page. The last two are never the same: a scheme
 * with no value for its sectors is open to every sector.
 */
public enum AiSaid {
    /** The page gives it. */
    GIVEN("given"),
    /** The page says there is no limit, such as "open to businesses in any sector" or "anywhere in the UK". */
    NO_LIMIT("no-limit"),
    /** The page does not say. */
    NOT_SAID("not-said");

    private final String code;

    AiSaid(String code) {
        this.code = code;
    }

    @JsonValue
    public String code() {
        return code;
    }
}
