package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Objects;

@Schema(description = "A person's rejection of a draft")
public record Rejection(
        @Schema(
                description = "The `version` of the draft that the person rejected. If the draft has changed since, "
                        + "nothing is recorded.",
                requiredMode = REQUIRED)
        Integer version,

        @Schema(
                description = "Why, in the person's own words. At most 500 characters. It is shown with any later "
                        + "draft from the same page, so it should not have personal information in it.",
                example = "The page is about a loan guarantee for lenders, not funding for businesses",
                requiredMode = REQUIRED)
        String reason) {

    // Without both, the body cannot be read.
    public Rejection {
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(reason, "reason");
    }
}
