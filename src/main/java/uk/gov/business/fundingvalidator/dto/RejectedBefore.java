package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** @param address the page of the rejected draft that is also a page of this one */
@Schema(description = "An earlier draft that was rejected, and was read from one of the same pages")
public record RejectedBefore(
        @Schema(requiredMode = REQUIRED) UUID draftId,
        @Schema(requiredMode = REQUIRED) String address,

        @Schema(description = "The short reference of the person who rejected it.", requiredMode = REQUIRED)
        String rejectedBy,

        @Schema(requiredMode = REQUIRED) Instant rejectedAt,
        @Schema(requiredMode = REQUIRED) String reason) {

    /** The most that are given with a draft. */
    public static final int MOST = 10;
}
