package uk.gov.business.fundingvalidator.constants;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;

/** Why a page could not be checked. Most are what came of fetching it: see {@link FetchOutcome}. */
public enum CheckProblem {
    ADDRESS_NOT_ALLOWED(FetchOutcome.ADDRESS_NOT_ALLOWED, false),
    FORBIDDEN_BY_SITE(FetchOutcome.FORBIDDEN_BY_SITE, false),
    NOT_FOUND(FetchOutcome.NOT_FOUND, false),
    REFUSED(FetchOutcome.REFUSED, false),
    TIMED_OUT(FetchOutcome.TIMED_OUT, true),
    SITE_FAILED(FetchOutcome.SITE_FAILED, true),
    TOO_LARGE(FetchOutcome.TOO_LARGE, false),
    NOT_READABLE(FetchOutcome.NOT_READABLE, false),
    TOO_MANY_REDIRECTS(FetchOutcome.TOO_MANY_REDIRECTS, false),
    /** There is no contact address to give to sites, so no page is fetched. */
    FETCHING_NOT_SET_UP("fetching-not-set-up", false),
    /** It was started five times, and each time the validator stopped before it ended. */
    INTERRUPTED("interrupted", false),
    /** The validator has not been told where the funding data API is, so no draft can be built. */
    FUNDING_DATA_NOT_SET_UP("funding-data-not-set-up", false),
    /** The funding data API could not be read, so no draft could be built. */
    FUNDING_DATA_NOT_AVAILABLE("funding-data-not-available", true),
    /** An error in the validator itself. Its log has the details. */
    VALIDATOR_FAILED("validator-failed", true);

    private final String code;
    private final boolean canPass;

    CheckProblem(FetchOutcome outcome, boolean canPass) {
        this(outcome.code(), canPass);
    }

    CheckProblem(String code, boolean canPass) {
        this.code = code;
        this.canPass = canPass;
    }

    /** The problem as the database and the specification have it. */
    @JsonValue
    public String code() {
        return code;
    }

    /** Whether the page might be read if it is tried again later. A site is not asked again for one it refused. */
    public boolean canPass() {
        return canPass;
    }

    public static CheckProblem of(String code) {
        return Arrays.stream(values())
                .filter(problem -> problem.code.equals(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("There is no problem " + code));
    }
}
