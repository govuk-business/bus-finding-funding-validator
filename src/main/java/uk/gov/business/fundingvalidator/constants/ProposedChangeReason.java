package uk.gov.business.fundingvalidator.constants;

import com.fasterxml.jackson.annotation.JsonValue;

/** Why there is something to decide about a published scheme. There can be more than one. */
public enum ProposedChangeReason {
    PAGE_CHANGED("page-changed"),
    /** The scheme may have closed. */
    PAGE_GONE("page-gone"),
    /** The scheme may have closed. */
    CLOSING_DATE_PASSED("closing-date-passed");

    private final String code;

    ProposedChangeReason(String code) {
        this.code = code;
    }

    /** The reason as the specification has it. */
    @JsonValue
    public String code() {
        return code;
    }
}
