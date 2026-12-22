package uk.gov.business.fundingvalidator.constants;

import com.fasterxml.jackson.annotation.JsonValue;

/** What a person reviewing a scheme needs to know first about one of its data items. */
public enum Mark {
    /** The page gives one value. */
    CLEAR("clear"),
    /** The page says something, but it cannot be read with certainty, or it says two different things. */
    UNCLEAR("unclear"),
    /** Nothing was found by code. It is never the same as "does not apply". */
    PAGE_DOES_NOT_SAY("page-does-not-say"),
    /**
     * It needs judgement, so code does not decide it. What a site says about it in its own words can be kept, for the
     * person to see.
     */
    FOR_PERSON_TO_DECIDE("for-person-to-decide");

    private final String code;

    Mark(String code) {
        this.code = code;
    }

    @JsonValue
    public String code() {
        return code;
    }
}
