package uk.gov.business.fundingvalidator.constants;

import java.util.Arrays;

/** What came of an attempt to fetch a page. All but the first are results to record, not errors of the validator. */
public enum FetchOutcome {
    READ("read"),
    /** Not a secure web address on the public internet, or a redirect led to one that is not. */
    ADDRESS_NOT_ALLOWED("address-not-allowed"),
    /** The site's rules for automated reading say not to read the page. */
    FORBIDDEN_BY_SITE("forbidden-by-site"),
    /** The site has no such page, or there is no such site. */
    NOT_FOUND("not-found"),
    /** The site would not give us the page, for example because it needs a person to sign in. */
    REFUSED("refused"),
    TIMED_OUT("timed-out"),
    /** The site could not be reached, or answered with an error of its own. */
    SITE_FAILED("site-failed"),
    TOO_LARGE("too-large"),
    /** Not a page we can read yet, such as a PDF, or a page that has no text until its scripts run. */
    NOT_READABLE("not-readable"),
    TOO_MANY_REDIRECTS("too-many-redirects");

    private final String code;

    FetchOutcome(String code) {
        this.code = code;
    }

    /** The outcome as the database holds it. */
    public String code() {
        return code;
    }

    public static FetchOutcome of(String code) {
        return Arrays.stream(values())
                .filter(outcome -> outcome.code.equals(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("There is no outcome " + code));
    }
}
