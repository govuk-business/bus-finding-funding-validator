package uk.gov.business.fundingvalidator.jpa.repository;

import java.util.UUID;

/** The address of one of a draft's pages. */
public record DraftPageAddress(UUID draftId, String address) {}
