package uk.gov.business.fundingvalidator.service;

import java.util.UUID;

public final class DraftNotFoundException extends ApiException {

    public DraftNotFoundException(UUID id) {
        super("There is no draft with the ID " + id);
    }
}
