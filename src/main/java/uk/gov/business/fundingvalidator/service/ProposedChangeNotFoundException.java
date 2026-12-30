package uk.gov.business.fundingvalidator.service;

import java.util.UUID;

public final class ProposedChangeNotFoundException extends ApiException {

    public ProposedChangeNotFoundException(UUID id) {
        super("There is no proposed change with the ID " + id);
    }
}
