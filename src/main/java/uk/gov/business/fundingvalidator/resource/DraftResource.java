package uk.gov.business.fundingvalidator.resource;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import uk.gov.business.fundingvalidator.config.OpenApiConfiguration;
import uk.gov.business.fundingvalidator.constants.Roles;
import uk.gov.business.fundingvalidator.dto.Draft;
import uk.gov.business.fundingvalidator.dto.DraftsReadAgain;
import uk.gov.business.fundingvalidator.dto.Problem;
import uk.gov.business.fundingvalidator.service.DraftService;

@RestController
@RequestMapping(path = DraftResource.PATH, produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasRole('" + Roles.READ + "')")
@SecurityRequirement(name = OpenApiConfiguration.TOKEN_SECURITY_SCHEME)
@Tag(name = "Drafts")
public class DraftResource {

    public static final String PATH = "/v1/drafts";

    private static final String PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON_VALUE;
    private static final String NO_TOKEN = "The token is missing, has expired or is not recognised.";
    private static final String NO_ROLE = "The token does not have the role this needs. Requires role ";

    private final DraftService draftService;

    public DraftResource(DraftService draftService) {
        this.draftService = draftService;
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

    @PostMapping("/read-again")
    @PreAuthorize("hasRole('" + Roles.WRITE + "')")
    @Operation(
            operationId = "readDraftsAgain",
            summary = "Build every draft waiting for review again from its pages",
            description = "For a developer, after a data item or a reading rule is added. The copies of the pages are "
                    + "read again, and nothing is fetched. What a person has corrected is kept. A draft whose copies, or the "
                    + "text from them, have been removed is left as it is, as what its pages said would be lost. Answers once every draft has "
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
