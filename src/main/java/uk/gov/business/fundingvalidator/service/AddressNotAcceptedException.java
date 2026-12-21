package uk.gov.business.fundingvalidator.service;

public final class AddressNotAcceptedException extends ApiException {

    /** @param reason why, for the person who entered it. The address is not repeated */
    public AddressNotAcceptedException(String reason) {
        super(reason);
    }
}
