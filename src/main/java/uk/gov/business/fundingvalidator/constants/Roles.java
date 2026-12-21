package uk.gov.business.fundingvalidator.constants;

/**
 * The roles a token can carry. Each endpoint states the role it needs.
 */
public final class Roles {

    /** Allows checks and drafts to be read. */
    public static final String READ = "FUNDING_VALIDATOR__RO";

    /**
     * Allows a check to be asked for and a draft to be changed, and both to be read as well. It counts only in a
     * token signed with a key that is allowed to carry it: see {@code WriteKeyValidator} in the {@code config}
     * package.
     */
    public static final String WRITE = "FUNDING_VALIDATOR__RW";

    private Roles() {}
}
