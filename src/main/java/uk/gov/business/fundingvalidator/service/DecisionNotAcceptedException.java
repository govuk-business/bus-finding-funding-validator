package uk.gov.business.fundingvalidator.service;

/** A decision about a draft cannot be recorded as it was sent, for the reason given. */
public final class DecisionNotAcceptedException extends ApiException {

    public DecisionNotAcceptedException(String message) {
        super(message);
    }
}
