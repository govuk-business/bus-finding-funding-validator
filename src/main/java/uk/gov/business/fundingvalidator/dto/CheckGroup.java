package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.DraftState;

@Schema(description = "A draft with every check for it, or one check that has no draft")
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CheckGroup(
        @Schema(description = "The draft. Left out for a check that has none, whose page has not been read.") @Nullable UUID draftId,

        @Schema(description = "Where the draft has got to. Given whenever `draftId` is.") @Nullable DraftState draftState,

        @Schema(
                description = "The name of the draft's scheme: what a person gave, or else what was read from its "
                        + "pages. Left out if there is no name yet.",
                example = "Growth Grant")
        @Nullable String schemeName,

        @Schema(
                description = "The checks for the draft in the order they were asked for, including any that have not "
                        + "ended and any whose page could not be read. One check if there is no draft.",
                requiredMode = REQUIRED)
        List<Check> checks) {}
