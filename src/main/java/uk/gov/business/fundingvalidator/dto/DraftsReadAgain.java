package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "What came of building the drafts waiting for review again")
public record DraftsReadAgain(
        @Schema(description = "How many drafts were built again.", requiredMode = REQUIRED)
        int drafts,

        @Schema(
                description = "How many were left as they were: the copies of their pages or the text from them "
                        + "have been removed, or they kept changing while they were being built.",
                requiredMode = REQUIRED)
        int leftAsTheyWere) {}
