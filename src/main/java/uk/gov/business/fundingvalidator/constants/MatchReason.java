package uk.gov.business.fundingvalidator.constants;

import com.fasterxml.jackson.annotation.JsonValue;

/** Why another scheme may be the same as a draft's, strongest first. */
public enum MatchReason {
    /** A page of one is the other's page, or the page one gives as its own. */
    SAME_ADDRESS("same-address"),
    /** Names that are nearly the same, from the same provider. */
    SAME_PROVIDER_AND_SIMILAR_NAME("same-provider-and-similar-name"),
    /** Names that are nearly the same. The providers differ, or one is not known. */
    SIMILAR_NAME("similar-name");

    private final String code;

    MatchReason(String code) {
        this.code = code;
    }

    @JsonValue
    public String code() {
        return code;
    }
}
