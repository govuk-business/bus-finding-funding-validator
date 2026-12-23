package uk.gov.business.fundingvalidator.jpa.repository;

import java.util.UUID;

/** Where one draft has got to, as the database has it. */
public record StateOfDraft(UUID draftId, String state) {}
