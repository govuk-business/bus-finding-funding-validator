package uk.gov.business.fundingvalidator.service;

/** A draft cannot take the answers sent, as it has changed or been decided since the person read it. */
public final class DraftNotChangedException extends ApiException {

    public DraftNotChangedException(String message) {
        super(message);
    }
}
