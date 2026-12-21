package uk.gov.business.fundingvalidator.integration;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import uk.gov.business.fundingvalidator.constants.Roles;

/**
 * An endpoint that exists only while the tests run, so that what every endpoint relies on can be checked over
 * HTTP: tokens and roles, response headers, errors and the request log. It keeps those tests apart from what any
 * real endpoint does.
 */
@RestController
@RequestMapping(path = TestOnlyResource.PATH, produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasRole('" + Roles.READ + "')")
@Hidden
class TestOnlyResource {

    static final String PATH = "/test-only";
    static final String FAILS = PATH + "/fails";

    /** What the failure says inside the validator. It must never reach the client. */
    static final String REASON_FOR_FAILURE = "a detail that only the log should have";

    record Message(String text) {}

    @GetMapping
    Message read() {
        return new Message("read");
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('" + Roles.WRITE + "')")
    Message write(@RequestBody Message message) {
        return message;
    }

    @GetMapping("/fails")
    Message fail() {
        throw new IllegalStateException(REASON_FOR_FAILURE);
    }
}
