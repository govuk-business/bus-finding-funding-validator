package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Objects;

@Schema(description = "A person's rejection of a proposed change")
public record ProposedChangeRejection(
        @Schema(
                description = "The `version` of the proposed change that the person rejected. If it has changed since, "
                        + "nothing is recorded.",
                requiredMode = REQUIRED)
        Integer version,

        @Schema(
                description = "Why, in the person's own words. At most 500 characters. It should not have personal "
                        + "information in it.",
                example = "The page has only been reworded",
                requiredMode = REQUIRED)
        String reason) {

    // Without both, the body cannot be read.
    public ProposedChangeRejection {
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(reason, "reason");
    }
}
