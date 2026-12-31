package uk.gov.business.fundingvalidator.constants;

import java.util.Arrays;

/** What came of reading the page of a published scheme and comparing it with the time before. */
public enum PageResult {
    /** There is nothing to compare it with. It says nothing about whether the scheme is right. */
    FIRST_READING("first-reading"),
    /** Nothing that could matter to a business is different. */
    NO_CHANGE("no-change"),
    CHANGED("changed"),
    /** The site says there is no such page, or sends the reader to its home page, and still did on another day. */
    GONE("gone"),
    /** It says nothing about whether the page is still there, as the site may have refused us or not been working. */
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
