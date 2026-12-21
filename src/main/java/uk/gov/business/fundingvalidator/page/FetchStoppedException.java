package uk.gov.business.fundingvalidator.page;

/** The validator is stopping, part way through fetching a page. It says nothing about the page, so it is not a result. */
public final class FetchStoppedException extends IllegalStateException {

    FetchStoppedException(Exception cause) {
        super("The validator is stopping, so the page was not fetched", cause);
    }
}
