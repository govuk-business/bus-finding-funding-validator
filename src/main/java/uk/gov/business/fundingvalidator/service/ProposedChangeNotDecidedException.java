package uk.gov.business.fundingvalidator.service;

/** A proposed change cannot take the decision sent, as it has changed or ended since the person read it. */
public final class ProposedChangeNotDecidedException extends ApiException {

    private ProposedChangeNotDecidedException(String message) {
        super(message);
    }

    /** The decision was for the proposal as it was. */
    static ProposedChangeNotDecidedException changedSince() {
        return new ProposedChangeNotDecidedException("The proposed change has changed since it was read");
    }

    static ProposedChangeNotDecidedException notWaiting() {
        return new ProposedChangeNotDecidedException("The proposed change is no longer waiting for review");
    }
}
