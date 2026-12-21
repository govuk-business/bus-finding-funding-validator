package uk.gov.business.fundingvalidator.page;

/** There is no contact address to give to the owners of sites, so no page can be fetched. */
public final class NoSiteContactException extends IllegalStateException {

    NoSiteContactException() {
        super("SITE_CONTACT is not set, so no page can be fetched");
    }
}
