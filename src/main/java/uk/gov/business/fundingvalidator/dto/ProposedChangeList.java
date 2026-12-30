package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@Schema(description = "The proposed changes that are waiting for review, the one found first at the top")
public record ProposedChangeList(
        @Schema(description = "At most one for each scheme.", requiredMode = REQUIRED)
        List<Summary> changes) {

    @Schema(name = "ProposedChangeSummary", description = "A proposed change, without its details")
    public record Summary(
            @Schema(requiredMode = REQUIRED) UUID id,

            @Schema(description = "The scheme's ID in the funding data API.", requiredMode = REQUIRED)
            String schemeId,

            @Schema(description = "The scheme's name when the change was found.", requiredMode = REQUIRED)
            String schemeName,

            @Schema(description = "The page that changed.", requiredMode = REQUIRED)
            String address,

            @Schema(description = "When the page was first found to have changed.", requiredMode = REQUIRED)
            Instant foundAt,

            @Schema(description = "When it was last updated, as the page can change again.", requiredMode = REQUIRED)
            Instant updatedAt,

            @Schema(
                    description = "The names of the data items that differ. Empty if only other words of the page have "
                            + "changed.",
                    requiredMode = REQUIRED)
            List<String> items,

            @Schema(
                    description =
                            "Whether the scheme has been changed or removed in the funding data API since this was "
                                    + "found, so what it says is published may be wrong. Null if the API could not be read.")
            @Nullable Boolean outOfDate) {}
}
