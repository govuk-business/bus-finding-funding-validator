package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Objects;

@Schema(description = "A person's approval of a proposed change, once the scheme is changed")
public record ProposedChangeApproval(
        @Schema(
                description = "The `version` of the proposed change that the person approved. If it has changed since, "
                        + "nothing is recorded.",
                requiredMode = REQUIRED)
        Integer version) {

    // Without it, the body cannot be read.
    public ProposedChangeApproval {
        Objects.requireNonNull(version, "version");
    }
}
