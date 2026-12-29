package uk.gov.business.fundingvalidator.resource;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.business.fundingvalidator.config.OpenApiConfiguration;
import uk.gov.business.fundingvalidator.constants.Roles;
import uk.gov.business.fundingvalidator.dto.Check;
import uk.gov.business.fundingvalidator.dto.CheckGroupList;
import uk.gov.business.fundingvalidator.dto.CheckList;
import uk.gov.business.fundingvalidator.dto.NewCheck;
import uk.gov.business.fundingvalidator.dto.Problem;
import uk.gov.business.fundingvalidator.service.CheckService;
import uk.gov.business.fundingvalidator.service.DeletionService;
import uk.gov.business.fundingvalidator.service.RequestedBy;

@RestController
@RequestMapping(path = CheckResource.PATH, produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasRole('" + Roles.READ + "')")
@SecurityRequirement(name = OpenApiConfiguration.TOKEN_SECURITY_SCHEME)
@Tag(name = "Checks")
public class CheckResource {

    public static final String PATH = "/v1/checks";

    private static final String PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON_VALUE;
    private static final String NO_TOKEN = "The token is missing, has expired or is not recognised.";
    private static final String NO_ROLE = "The token does not have the role this needs. Requires role ";

    private final CheckService checkService;
    private final DeletionService deletionService;

    public CheckResource(CheckService checkService, DeletionService deletionService) {
        this.checkService = checkService;
        this.deletionService = deletionService;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('" + Roles.WRITE + "')")
    @Operation(
            operationId = "requestCheck",
            summary = "Ask for a page to be checked",
            description =
                    "Answers at once. The page is fetched in the background, which can take some minutes. Ask for "
                            + "the check to see how it is getting on.\n\nIf the address is already waiting or being checked, "
                            + "the answer is that check, and no other is started. It says who asked first.\n\nOnce the page "
                            + "is read, it starts a draft, or is added to the draft given in `draftId`. If the page is already "
                            + "one of that draft's, the answer is the check that read it.\n\nOne person can "
                            + "ask for " + CheckService.MOST_IN_AN_HOUR + " checks in an hour.\n\nRequires role "
                            + Roles.WRITE,
            responses = {
                @ApiResponse(
                        responseCode = "202",
                        description = "The check will be made.",
                        headers =
                                @Header(
                                        name = HttpHeaders.LOCATION,
                                        description = "Where to ask how the check is getting on.",
                                        schema = @Schema(type = "string"))),
                @ApiResponse(
                        responseCode = "200",
                        description = "The address is already waiting or being checked.",
                        headers =
                                @Header(
                                        name = HttpHeaders.LOCATION,
                                        description = "Where to ask how the check is getting on.",
                                        schema = @Schema(type = "string"))),
                @ApiResponse(
                        responseCode = "400",
                        description = "The address is not a secure web address, the person was not given, or the "
                                + "request could not be read.",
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
                        description = "There is no draft with the ID given in `draftId`.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "409",
                        description = "The page cannot be added to the draft given in `draftId`: it is no longer "
                                + "waiting for review, it has as many pages as a draft can have, or the page is already being "
                                + "checked for another draft.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "415",
                        description = "The request body is not sent as `application/json`.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "429",
                        description = "The person has asked for too many checks in the last hour.",
                        headers =
                                @Header(
                                        name = HttpHeaders.RETRY_AFTER,
                                        description = "How many seconds until they can ask for another.",
                                        schema = @Schema(type = "integer")),
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public ResponseEntity<Check> requestCheck(
            @Parameter(
                            description = "The short reference of the signed-in person who asked, from your own list "
                                    + "of staff. Never their email address: the validator refuses one.",
                            required = true,
                            example = "team-1",
                            schema = @Schema(type = "string", pattern = "^" + RequestedBy.PERSON_PATTERN + "$"))
                    @RequestHeader(name = RequestedBy.HEADER, required = false)
                    @Nullable String person,
            @RequestBody NewCheck newCheck,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt token) {
        var requestedBy = RequestedBy.of(token.getSubject(), token.getId(), person);
        CheckService.Requested requested = checkService.request(newCheck.address(), requestedBy, newCheck.draftId());
        return ResponseEntity.status(requested.isNew() ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .location(URI.create(PATH + "/" + requested.check().id()))
                .body(requested.check());
    }

    @GetMapping
    @Operation(
            operationId = "listChecks",
            summary = "List and search the checks",
            description = "Returns the checks, whoever asked for them, newest first, " + CheckService.PAGE_SIZE
                    + " to a page. Requires role " + Roles.READ,
            responses = {
                @ApiResponse(responseCode = "200", description = "The checks."),
                @ApiResponse(
                        responseCode = "400",
                        description =
                                "The page is not a number from 1, or the search has a character that no text can have.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "401",
                        description = NO_TOKEN,
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "403",
                        description = NO_ROLE + Roles.READ,
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public CheckList listChecks(
            @Parameter(
                            description =
                                    "Part of the address of a page, or of the name of a draft's scheme. Capital and "
                                            + "small letters are the same. Leave it out for every check.",
                            example = "growth")
                    @RequestParam(defaultValue = "")
                    String search,
            @Parameter(description = "Which page of the list, from 1.") @RequestParam(defaultValue = "1") int page) {
        refuseNonsense(search, page);
        return checkService.list(search, page);
    }

    @GetMapping("/by-draft")
    @Operation(
            operationId = "listChecksByDraft",
            summary = "List and search the checks, grouped by draft",
            description =
                    "Returns one group for each draft, with every check for it, and one for each check that has no "
                            + "draft. The group last asked for a check is first. " + CheckService.PAGE_SIZE
                            + " groups to a page, and none is split. Requires role " + Roles.READ,
            responses = {
                @ApiResponse(responseCode = "200", description = "The groups."),
                @ApiResponse(
                        responseCode = "400",
                        description =
                                "The page is not a number from 1, or the search has a character that no text can have.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "401",
                        description = NO_TOKEN,
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "403",
                        description = NO_ROLE + Roles.READ,
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public CheckGroupList listChecksByDraft(
            @Parameter(
                            description =
                                    "Part of the address of any of a group's pages, or of the name of its scheme. Capital and "
                                            + "small letters are the same. Leave it out for every group.",
                            example = "growth")
                    @RequestParam(defaultValue = "")
                    String search,
            @Parameter(description = "Which page of the list, from 1.") @RequestParam(defaultValue = "1") int page) {
        refuseNonsense(search, page);
        return checkService.listGroups(search, page);
    }

    private static void refuseNonsense(String search, int page) {
        // The database cannot take the character with code 0.
        if (page < 1 || page > CheckService.LAST_PAGE || search.indexOf('\0') >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    @GetMapping("/{id}")
    @Operation(
            operationId = "getCheck",
            summary = "See how a check is getting on",
            description = "Requires role " + Roles.READ,
            responses = {
                @ApiResponse(responseCode = "200", description = "The check."),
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
                        description = "There is no check with this ID.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public Check getCheck(@PathVariable UUID id) {
        return checkService.get(id);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('" + Roles.WRITE + "')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "deleteCheck",
            summary = "Delete a check whose page could not be read",
            description = "It cannot be undone. A page that was read is deleted with its draft.\n\nRequires role "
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
                        description = "There is no check with this ID.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class))),
                @ApiResponse(
                        responseCode = "409",
                        description = "The check has not ended, or its page was read. Nothing was deleted.",
                        content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = Problem.class)))
            })
    public void deleteCheck(@PathVariable UUID id) {
        deletionService.deleteCheck(id);
    }
}
