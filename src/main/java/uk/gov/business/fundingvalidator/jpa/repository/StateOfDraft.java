package uk.gov.business.fundingvalidator.jpa.repository;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Where one draft has got to, as the database has it.
 *
 * @param schemeName the name of its scheme. Null if it has none yet
 */
public record StateOfDraft(
        UUID draftId, String state, @Nullable String schemeName) {}
