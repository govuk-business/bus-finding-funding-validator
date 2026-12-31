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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uk.gov.business.fundingvalidator.config.OpenApiConfiguration;
import uk.gov.business.fundingvalidator.constants.Roles;
import uk.gov.business.fundingvalidator.dto.Problem;
import uk.gov.business.fundingvalidator.dto.ProposedChange;
import uk.gov.business.fundingvalidator.dto.ProposedChangeApproval;
import uk.gov.business.fundingvalidator.dto.ProposedChangeList;
import uk.gov.business.fundingvalidator.dto.ProposedChangeRejection;
import uk.gov.business.fundingvalidator.service.ProposedChangeService;
import uk.gov.business.fundingvalidator.service.RequestedBy;

@RestController
@RequestMapping(path = ProposedChangeResource.PATH, produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasRole('" + Roles.READ + "')")
@SecurityRequirement(name = OpenApiConfiguration.TOKEN_SECURITY_SCHEME)
@Tag(name = "Proposed changes")
public class ProposedChangeResource {

    public static final String PATH = "/v1/proposed-changes";

    private static final String PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON_VALUE;
    private static final String NO_TOKEN = "The token is missing, has expired or is not recognised.";
    private static final String NO_ROLE = "The token does not have the role this needs. Requires role ";
    private static final String PERSON =
            "The short reference of the signed-in person who decided, from your own list of staff. Never their email address: the validator refuses one.";

    private final ProposedChangeService service;

    public ProposedChangeResource(ProposedChangeService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(
            operationId = "listProposedChanges",
            summary = "List the changes to published schemes that are waiting for review",
            description = "The validator proposes one when a scheme's page has changed or gone, or its closing date "
                    + "has passed. Nothing changes a published scheme until a person decides.\n\nRequires role "
                    + Roles.READ,
            responses = {
                @ApiResponse(responseCode = "200", description = "The proposed changes. Empty if there are none."),
                @ApiResponse(
                        responseCode = "401",
                        description = NO_TOKEN,
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "403",
                        description = NO_ROLE + Roles.READ,
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public ProposedChangeList listProposedChanges() {
        return service.waiting();
    }

    @GetMapping("/{id}")
    @Operation(
            operationId = "getProposedChange",
            summary = "See a proposed change, with why it was proposed and what the page says now",
            description = "Requires role " + Roles.READ,
            responses = {
                @ApiResponse(responseCode = "200", description = "The proposed change."),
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
                        description = "There is no proposed change with this ID.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public ProposedChange getProposedChange(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping(path = "/{id}/approve", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('" + Roles.WRITE + "')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "approveProposedChange",
            summary = "Record that a person has approved a proposed change",
            description = "Change the scheme in the funding data API first, against the version of it the person was "
                    + "shown, then send this. The validator does not change the scheme or check that it was changed. "
                    + "Sending it again changes nothing.\n\nRequires role " + Roles.WRITE,
            responses = {
                @ApiResponse(responseCode = "204", description = "It is approved."),
                @ApiResponse(
                        responseCode = "400",
                        description =
                                "No person was given, or the ID or the body cannot be read. Nothing was recorded.",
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
                        description = "There is no proposed change with this ID.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "409",
                        description =
                                "The proposed change has changed since the version given, or was rejected or withdrawn. Nothing was recorded.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "415",
                        description = "The request body is not sent as `application/json`.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public void approveProposedChange(
            @PathVariable UUID id,
            @Parameter(
                            description = PERSON,
                            required = true,
                            example = "team-1",
                            schema = @Schema(type = "string", pattern = "^" + RequestedBy.PERSON_PATTERN + "$"))
                    @RequestHeader(name = RequestedBy.HEADER, required = false)
                    @Nullable String person,
            @RequestBody ProposedChangeApproval approval,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt token) {
        service.approve(id, approval.version(), RequestedBy.of(token.getSubject(), token.getId(), person));
    }

    @PostMapping(path = "/{id}/reject", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('" + Roles.WRITE + "')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "rejectProposedChange",
            summary = "Record that a person has rejected a proposed change, and why",
            description = "It does not come back unless the page changes again, or is read and goes again, or another "
                    + "closing date passes. The published scheme stays as it is."
                    + "\n\nRequires role " + Roles.WRITE,
            responses = {
                @ApiResponse(responseCode = "204", description = "It is rejected."),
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
                        description = "There is no proposed change with this ID.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "409",
                        description =
                                "The proposed change has changed since the version given, or is not waiting for review. Nothing was recorded.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "415",
                        description = "The request body is not sent as `application/json`.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public void rejectProposedChange(
            @PathVariable UUID id,
            @Parameter(
                            description = PERSON,
                            required = true,
                            example = "team-1",
                            schema = @Schema(type = "string", pattern = "^" + RequestedBy.PERSON_PATTERN + "$"))
                    @RequestHeader(name = RequestedBy.HEADER, required = false)
                    @Nullable String person,
            @RequestBody ProposedChangeRejection rejection,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt token) {
        service.reject(
                id, rejection.version(), rejection.reason(), RequestedBy.of(token.getSubject(), token.getId(), person));
    }
}
