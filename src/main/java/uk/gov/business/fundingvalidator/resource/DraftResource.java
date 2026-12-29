package uk.gov.business.fundingvalidator.resource;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uk.gov.business.fundingvalidator.config.OpenApiConfiguration;
import uk.gov.business.fundingvalidator.constants.Roles;
import uk.gov.business.fundingvalidator.dto.Approval;
import uk.gov.business.fundingvalidator.dto.Draft;
import uk.gov.business.fundingvalidator.dto.DraftAnswers;
import uk.gov.business.fundingvalidator.dto.DraftsReadAgain;
import uk.gov.business.fundingvalidator.dto.Problem;
import uk.gov.business.fundingvalidator.dto.Publishing;
import uk.gov.business.fundingvalidator.dto.Rejection;
import uk.gov.business.fundingvalidator.service.DeletionService;
import uk.gov.business.fundingvalidator.service.DraftDecisionService;
import uk.gov.business.fundingvalidator.service.DraftService;
import uk.gov.business.fundingvalidator.service.RequestedBy;

@RestController
@RequestMapping(path = DraftResource.PATH, produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasRole('" + Roles.READ + "')")
@SecurityRequirement(name = OpenApiConfiguration.TOKEN_SECURITY_SCHEME)
@Tag(name = "Drafts")
public class DraftResource {

    public static final String PATH = "/v1/drafts";

    private static final String PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON_VALUE;
    private static final String NO_TOKEN = "The token is missing, has expired or is not recognised.";
    private static final String PERSON =
            "The short reference of the signed-in person who decided, from your own list of staff. Never their email address: the validator refuses one.";
    private static final String NO_ROLE = "The token does not have the role this needs. Requires role ";

    private final DraftService draftService;
    private final DraftDecisionService decisionService;
    private final DeletionService deletionService;

    public DraftResource(
            DraftService draftService, DraftDecisionService decisionService, DeletionService deletionService) {
        this.draftService = draftService;
        this.decisionService = decisionService;
        this.deletionService = deletionService;
    }

    @GetMapping("/{id}")
    @Operation(
            operationId = "getDraft",
            summary = "See a draft scheme, with each value's mark and evidence",
            description = "Requires role " + Roles.READ,
            responses = {
                @ApiResponse(responseCode = "200", description = "The draft."),
                @ApiResponse(
                        responseCode = "400",
                        description = "The ID is not written as an ID is.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "401",
                        description = NO_TOKEN,
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "403",
                        description = NO_ROLE + Roles.READ,
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "404",
                        description = "There is no draft with this ID.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public Draft getDraft(@PathVariable UUID id) {
        return draftService.get(id);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('" + Roles.WRITE + "')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "deleteDraft",
            summary = "Delete a draft and everything it was built from",
            description =
                    "Its checks, the copies of its pages and what the AI reader replied about them go with it. It cannot be undone.\n\nRequires role "
                            + Roles.WRITE,
            responses = {
                @ApiResponse(responseCode = "204", description = "It is deleted."),
                @ApiResponse(
                        responseCode = "400",
                        description = "The ID is not written as an ID is.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "401",
                        description = NO_TOKEN + " A token with the write role signed by a key that cannot carry it "
                                + "is also refused this way.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "403",
                        description = NO_ROLE + Roles.WRITE,
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "404",
                        description = "There is no draft with this ID.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "409",
                        description =
                                "The draft has been approved, a page is still being checked for it, or it changed at the same moment. Nothing was deleted.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public void deleteDraft(@PathVariable UUID id) {
        deletionService.deleteDraft(id);
    }

    @PutMapping(path = "/{id}/answers", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('" + Roles.WRITE + "')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "answerDraft",
            summary = "Keep what a person has answered about a draft so far",
            description = "The answers take the place of any earlier ones, and are kept whenever the draft is built "
                    + "again. Read the draft again afterwards for its new `version`.\n\nRequires role " + Roles.WRITE,
            responses = {
                @ApiResponse(responseCode = "204", description = "The answers are kept."),
                @ApiResponse(
                        responseCode = "400",
                        description =
                                "An answer is not for a data item the funding data API has, or is not the kind of "
                                        + "value it takes, or the ID or the body cannot be read. Nothing was saved.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "401",
                        description = NO_TOKEN + " A token with the write role signed by a key that cannot carry it "
                                + "is also refused this way.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "403",
                        description = NO_ROLE + Roles.WRITE,
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "404",
                        description = "There is no draft with this ID.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "409",
                        description = "The draft has changed since the version given, or is not waiting for review. "
                                + "Nothing was saved.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "415",
                        description = "The request body is not sent as `application/json`.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "503",
                        description = "The funding data API could not be read, or the validator has not been told "
                                + "where it is. Nothing was saved.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public void answerDraft(@PathVariable UUID id, @RequestBody DraftAnswers answers) {
        draftService.answer(id, answers.version(), answers.answers());
    }

    @PostMapping(path = "/{id}/approve", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('" + Roles.WRITE + "')")
    @Operation(
            operationId = "approveDraft",
            summary = "Record that a person has approved a draft, before it is published",
            description =
                    "Send this first, then add the scheme to the funding data API, then say what came of it with `published` or `not-published`. Send the `version` this answers with. Until then the draft is `being-published` and nothing about it can change, so a scheme that is sent again has the same ID and cannot be published twice. Check that everything has an answer before you send this: the validator does not."
                            + "\n\nRequires role " + Roles.WRITE,
            responses = {
                @ApiResponse(
                        responseCode = "200",
                        description = "The approval is recorded. The draft's `version` now says which approval it is."),
                @ApiResponse(
                        responseCode = "400",
                        description =
                                "There is no scheme ID or another draft was approved with it, no person was given, or the ID in the path or the body cannot be read. Nothing was recorded.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "401",
                        description =
                                NO_TOKEN
                                        + " A token with the write role signed by a key that cannot carry it is also refused this way.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "403",
                        description = NO_ROLE + Roles.WRITE,
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "404",
                        description = "There is no draft with this ID.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "409",
                        description =
                                "The draft has changed since the version given, or is not waiting for review. Nothing was recorded.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "415",
                        description = "The request body is not sent as `application/json`.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public Publishing approveDraft(
            @PathVariable UUID id,
            @Parameter(
                            description = PERSON,
                            required = true,
                            example = "team-1",
                            schema = @Schema(type = "string", pattern = "^" + RequestedBy.PERSON_PATTERN + "$"))
                    @RequestHeader(name = RequestedBy.HEADER, required = false)
                    @Nullable String person,
            @RequestBody Approval approval,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt token) {
        return new Publishing(decisionService.approve(
                id,
                approval.version(),
                approval.schemeId(),
                RequestedBy.of(token.getSubject(), token.getId(), person)));
    }

    @PostMapping(path = "/{id}/published", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('" + Roles.WRITE + "')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "draftPublished",
            summary = "Record that the funding data API has the scheme",
            description = "The draft is then `approved`. Sending it again changes nothing." + "\n\nRequires role "
                    + Roles.WRITE,
            responses = {
                @ApiResponse(responseCode = "204", description = "It is recorded."),
                @ApiResponse(
                        responseCode = "400",
                        description = "The ID or the body cannot be read.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "401",
                        description =
                                NO_TOKEN
                                        + " A token with the write role signed by a key that cannot carry it is also refused this way.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "403",
                        description = NO_ROLE + Roles.WRITE,
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "404",
                        description = "There is no draft with this ID.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "409",
                        description =
                                "The draft is not being published, or has been approved again since the version given.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "415",
                        description = "The request body is not sent as `application/json`.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public void draftPublished(@PathVariable UUID id, @RequestBody Publishing publishing) {
        decisionService.published(id, publishing.version());
    }

    @PostMapping(path = "/{id}/not-published", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('" + Roles.WRITE + "')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "draftNotPublished",
            summary = "Record that the funding data API refused the scheme",
            description =
                    "The approval is forgotten and the draft is waiting for review again. Send it only when the API is known not to have the scheme. If its answer never came, add the scheme again instead."
                            + "\n\nRequires role " + Roles.WRITE,
            responses = {
                @ApiResponse(responseCode = "204", description = "It is recorded."),
                @ApiResponse(
                        responseCode = "400",
                        description = "The ID or the body cannot be read.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "401",
                        description =
                                NO_TOKEN
                                        + " A token with the write role signed by a key that cannot carry it is also refused this way.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "403",
                        description = NO_ROLE + Roles.WRITE,
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "404",
                        description = "There is no draft with this ID.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "409",
                        description =
                                "The draft is not being published, or has been approved again since the version given.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "415",
                        description = "The request body is not sent as `application/json`.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public void draftNotPublished(@PathVariable UUID id, @RequestBody Publishing publishing) {
        decisionService.notPublished(id, publishing.version());
    }

    @PostMapping(path = "/{id}/reject", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('" + Roles.WRITE + "')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "rejectDraft",
            summary = "Record that a person has rejected a draft, and why",
            description = "A later draft from any of the same pages has this in `rejectedBefore`."
                    + "\n\nRequires role " + Roles.WRITE,
            responses = {
                @ApiResponse(responseCode = "204", description = "The rejection is recorded."),
                @ApiResponse(
                        responseCode = "400",
                        description =
                                "There is no reason or it is too long, no person was given, or the ID or the body cannot be read. Nothing was recorded.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "401",
                        description =
                                NO_TOKEN
                                        + " A token with the write role signed by a key that cannot carry it is also refused this way.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "403",
                        description = NO_ROLE + Roles.WRITE,
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "404",
                        description = "There is no draft with this ID.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "409",
                        description =
                                "The draft has changed since the version given, or is not waiting for review. Nothing was recorded.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "415",
                        description = "The request body is not sent as `application/json`.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public void rejectDraft(
            @PathVariable UUID id,
            @Parameter(
                            description = PERSON,
                            required = true,
                            example = "team-1",
                            schema = @Schema(type = "string", pattern = "^" + RequestedBy.PERSON_PATTERN + "$"))
                    @RequestHeader(name = RequestedBy.HEADER, required = false)
                    @Nullable String person,
            @RequestBody Rejection rejection,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt token) {
        decisionService.reject(
                id, rejection.version(), rejection.reason(), RequestedBy.of(token.getSubject(), token.getId(), person));
    }

    @PostMapping("/read-again")
    @PreAuthorize("hasRole('" + Roles.WRITE + "')")
    @Operation(
            operationId = "readDraftsAgain",
            summary = "Build every draft waiting for review again from its pages",
            description = "For a developer, after a data item or a reading rule is added. The copies of the pages are "
                    + "read again, and nothing is fetched. What a person has corrected is kept. Answers once every draft has "
                    + "been built.\n\nRequires role " + Roles.WRITE,
            responses = {
                @ApiResponse(responseCode = "200", description = "How many drafts were built again."),
                @ApiResponse(
                        responseCode = "401",
                        description = NO_TOKEN + " A token with the write role signed by a key that cannot carry it "
                                + "is also refused this way.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "403",
                        description = NO_ROLE + Roles.WRITE,
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "503",
                        description = "The funding data API could not be read, or the validator has not been told "
                                + "where it is. No draft was built again.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public DraftsReadAgain readDraftsAgain() {
        return draftService.readAgain();
    }
}
