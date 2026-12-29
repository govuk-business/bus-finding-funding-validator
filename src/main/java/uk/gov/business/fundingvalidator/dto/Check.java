package uk.gov.business.fundingvalidator.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.CheckProblem;
import uk.gov.business.fundingvalidator.constants.CheckState;
import uk.gov.business.fundingvalidator.constants.DraftState;

@Schema(description = "A page that a member of staff has asked to be checked, and how that is getting on")
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Check(
        @Schema(requiredMode = REQUIRED) UUID id,

        @Schema(
                description = "The address of the page. It can be written a little differently from the one that was "
                        + "sent: for example, without the part after `#`.",
                example = "https://www.example.org/growth-grant",
                requiredMode = REQUIRED)
        String address,

        @Schema(
                description = "`waiting` to be started, or to be tried again. `being-checked` now. `ready-for-review`: "
                        + "the page has been read. `could-not-be-checked`: see `reason`.",
                requiredMode = REQUIRED)
        CheckState state,

        @Schema(
                description = "Why the page could not be checked. Only given when `state` is `could-not-be-checked`. "
                        + "The README of the validator says what each means.")
        @Nullable CheckProblem reason,

        @Schema(
                description = "The short reference of the person who asked, as it was sent in `X-Requested-By`.",
                example = "team-1",
                requiredMode = REQUIRED)
        String requestedBy,

        @Schema(requiredMode = REQUIRED) Instant requestedAt,

        @Schema(description = "When the check ended, whether or not the page could be read.") @Nullable Instant finishedAt,

        @Schema(
                description = "The draft the page is for. Once the page has been read, the draft it is part of. Left "
                        + "out if it is to start a new draft and has not been read yet.")
        @Nullable UUID draftId,

        @Schema(
                description = "Where that draft has got to, so that a list of checks shows what a person still has to "
                        + "decide. Given whenever `draftId` is.")
        @Nullable DraftState draftState,

        @Schema(
                description = "The name of that draft's scheme: what a person gave, or else what was read from its "
                        + "pages. Left out if there is no name yet.",
                example = "Growth Grant")
        @Nullable String schemeName) {}
