package uk.gov.business.fundingvalidator.service;

/** A draft cannot take the answers or the decision sent, as it has changed or been decided since the person read it. */
public final class DraftNotChangedException extends ApiException {

    public DraftNotChangedException(String message) {
        super(message);
    }

    /** The answers or the decision were for the draft as it was. */
    static DraftNotChangedException changedSince() {
        return new DraftNotChangedException("The draft has changed since it was read");
    }

    /** A person has already decided about the draft. */
    static DraftNotChangedException notWaiting() {
        return new DraftNotChangedException("The draft is no longer waiting for review");
    }
}
