package uk.gov.business.fundingvalidator.constants;

import java.util.Arrays;

/** What came of reading the page of a published scheme and comparing it with the time before. */
public enum PageResult {
    /** There is nothing to compare it with. It says nothing about whether the scheme is right. */
    FIRST_READING("first-reading"),
    /** Nothing that could matter to a business is different. */
    NO_CHANGE("no-change"),
    CHANGED("changed"),
    COULD_NOT_BE_READ("could-not-be-read");

    private final String code;

    PageResult(String code) {
        this.code = code;
    }

    /** The result as the database holds it. */
    public String code() {
        return code;
    }

    public static PageResult of(String code) {
        return Arrays.stream(values())
                .filter(result -> result.code.equals(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("There is no result " + code));
    }
}
