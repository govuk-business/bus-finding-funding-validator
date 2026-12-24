package uk.gov.business.fundingvalidator.constants;

import com.fasterxml.jackson.annotation.JsonValue;

/** What a page is about, as the AI reader sees it. Only a page about one scheme gives values. */
public enum AiPageKind {
    ONE_SCHEME("one-scheme"),
    /** A list of schemes. Each has a page of its own to check instead. */
    SEVERAL_SCHEMES("several-schemes"),
    NOT_FUNDING("not-funding");

    private final String code;

    AiPageKind(String code) {
        this.code = code;
    }

    @JsonValue
    public String code() {
        return code;
    }
}
