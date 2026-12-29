package uk.gov.business.fundingvalidator.service;

/** A check or a draft cannot be deleted as it is now, for the reason given. */
public final class NotDeletedException extends ApiException {

    public NotDeletedException(String message) {
        super(message);
    }
}
