package uk.gov.business.fundingvalidator.service;

/** The answers sent for a draft cannot be kept, for the reason given. */
public final class AnswersNotAcceptedException extends ApiException {

    public AnswersNotAcceptedException(String message) {
        super(message);
    }
}
