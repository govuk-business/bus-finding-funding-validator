package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Objects;

@Schema(description = "A person's approval of a draft")
public record Approval(
        @Schema(
                description = "The `version` of the draft that the person approved. If the draft has changed since, "
                        + "nothing is recorded.",
                requiredMode = REQUIRED)
        Integer version,

        @Schema(
                description = "The ID the scheme is to be published with in the funding data API, which checks it.",
                example = "example-council-growth-grant",
                requiredMode = REQUIRED)
        String schemeId) {

    // Without both, the body cannot be read.
    public Approval {
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(schemeId, "schemeId");
    }
}
