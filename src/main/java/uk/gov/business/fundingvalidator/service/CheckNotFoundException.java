package uk.gov.business.fundingvalidator.service;

import java.util.UUID;

public final class CheckNotFoundException extends ApiException {

    public CheckNotFoundException(UUID id) {
        super("There is no check with the ID " + id);
    }
}
