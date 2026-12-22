package uk.gov.business.fundingvalidator.service;

/** A page cannot be added to the draft that was named, for the reason given. */
public final class PageNotAddedException extends ApiException {

    public PageNotAddedException(String message) {
        super(message);
    }
}
