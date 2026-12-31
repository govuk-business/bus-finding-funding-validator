package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.ProposedChangeReason;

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

            @Schema(description = "The scheme's page.", requiredMode = REQUIRED)
            String address,

            @Schema(
                    description = "Why there is something to decide. There is always at least one.",
                    requiredMode = REQUIRED)
            List<ProposedChangeReason> reasons,

            @Schema(
                    description = "The closing date that is published for the scheme, for `closing-date-passed`. "
                            + "Otherwise null.")
            @Nullable LocalDate closingDatePassed,

            @Schema(description = "When the first reason was found.", requiredMode = REQUIRED)
            Instant foundAt,

            @Schema(
                    description =
                            "When it was last updated, as there can be another reason, or the page can change again.",
                    requiredMode = REQUIRED)
            Instant updatedAt,

            @Schema(
                    description = "The names of the data items that differ. Empty if only other words of the page have "
                            + "changed, or without the reason `page-changed`.",
                    requiredMode = REQUIRED)
            List<String> items,

            @Schema(
                    description =
                            "Whether the scheme has been changed or removed in the funding data API since this was "
                                    + "found, so what it says is published may be wrong. Null if the API could not be read.")
            @Nullable Boolean outOfDate) {}
}
