package uk.gov.business.fundingvalidator.resource;

import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import uk.gov.business.fundingvalidator.dto.Problem;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotAvailableException;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotSetUpException;
import uk.gov.business.fundingvalidator.service.AddressNotAcceptedException;
import uk.gov.business.fundingvalidator.service.AnswersNotAcceptedException;
import uk.gov.business.fundingvalidator.service.ApiException;
import uk.gov.business.fundingvalidator.service.CheckNotFoundException;
import uk.gov.business.fundingvalidator.service.DecisionNotAcceptedException;
import uk.gov.business.fundingvalidator.service.DraftNotChangedException;
import uk.gov.business.fundingvalidator.service.DraftNotFoundException;
import uk.gov.business.fundingvalidator.service.NotDeletedException;
import uk.gov.business.fundingvalidator.service.PageNotAddedException;
import uk.gov.business.fundingvalidator.service.PersonNotGivenException;
import uk.gov.business.fundingvalidator.service.ProposedChangeNotDecidedException;
import uk.gov.business.fundingvalidator.service.ProposedChangeNotFoundException;
import uk.gov.business.fundingvalidator.service.TooManyChecksException;

/**
 * Turns errors into responses in the RFC 9457 problem format.
 *
 * <p>Spring raises some errors itself before a request reaches an endpoint: a path or a method the validator does
 * not have, a response format it cannot send, a request body it cannot read.
 * {@link ResponseEntityExceptionHandler} gives each its proper status, and this class puts them into our
 * format. Without it they would all be reported as status 500, as if the validator had failed.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final String UNEXPECTED_TITLE = "Sorry, there is a problem with the funding validator";
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /**
     * An error in the request. {@link ApiException} is a closed list, so the compiler checks that every
     * error on it is given a response here.
     */
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Problem> handleApiException(ApiException e) {
        return switch (e) {
            case AddressNotAcceptedException _ ->
                problem(HttpStatus.BAD_REQUEST, "Address not accepted", e.getMessage());
            case AnswersNotAcceptedException _ ->
                problem(HttpStatus.BAD_REQUEST, "Answers not accepted", e.getMessage());
            case CheckNotFoundException _ -> problem(HttpStatus.NOT_FOUND, "Check not found", e.getMessage());
            case DecisionNotAcceptedException _ ->
                problem(HttpStatus.BAD_REQUEST, "Decision not accepted", e.getMessage());
            case DraftNotChangedException _ -> problem(HttpStatus.CONFLICT, "Draft not changed", e.getMessage());
            case DraftNotFoundException _ -> problem(HttpStatus.NOT_FOUND, "Draft not found", e.getMessage());
            case NotDeletedException _ -> problem(HttpStatus.CONFLICT, "Not deleted", e.getMessage());
            case PageNotAddedException _ -> problem(HttpStatus.CONFLICT, "Page not added", e.getMessage());
            case PersonNotGivenException _ -> problem(HttpStatus.BAD_REQUEST, "Person not given", e.getMessage());
            case ProposedChangeNotDecidedException _ ->
                problem(HttpStatus.CONFLICT, "Proposed change not decided", e.getMessage());
            case ProposedChangeNotFoundException _ ->
                problem(HttpStatus.NOT_FOUND, "Proposed change not found", e.getMessage());
            case TooManyChecksException tooMany ->
                ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                        // In whole seconds, and never too few.
                        .header(
                                HttpHeaders.RETRY_AFTER,
                                String.valueOf(tooMany.getWait().toSeconds() + 1))
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body(new Problem(HttpStatus.TOO_MANY_REQUESTS, "Too many checks", e.getMessage()));
        };
    }

    /** The funding data API is needed to build a draft, and could not be read. */
    @ExceptionHandler({FundingDataNotAvailableException.class, FundingDataNotSetUpException.class})
    public ResponseEntity<Problem> handleNoFundingData(RuntimeException e) {
        log.error("The funding data API could not be read", e);
        return problem(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Funding data not available",
                "The funding data API could not be read, so nothing was changed. Try again later");
    }

    /**
     * A caller who is not allowed is not answered here. The exception is passed on to Spring Security, which
     * answers in {@code ResourceServerConfiguration}: status 403 for a token without the role, and 401 for no
     * token. So every refusal is written in one place. Without this method, the catch-all below would report
     * it as a failure of the validator.
     */
    @ExceptionHandler(AccessDeniedException.class)
    public void leaveToSpringSecurity(AccessDeniedException e) {
        throw e;
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Problem> handleUnexpected(Exception e) {
        log.error("Unexpected error", e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, UNEXPECTED_TITLE, null);
    }

    // An error Spring raised itself. Only a failure of the validator is logged as an error.
    @Override
    protected @Nullable ResponseEntity<Object> handleExceptionInternal(
            Exception e, @Nullable Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        if (statusCode.is5xxServerError()) {
            log.error("Unexpected error", e);
        }
        return super.handleExceptionInternal(e, body, headers, statusCode, request);
    }

    // Replaces Spring's own problem response with ours. The headers are kept: they say which methods or
    // formats the validator does have.
    @Override
    protected ResponseEntity<Object> createResponseEntity(
            @Nullable Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        var status = HttpStatus.valueOf(statusCode.value());
        return ResponseEntity.status(status)
                .headers(headers)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new Problem(status, title(status)));
    }

    // The status's own name, as a sentence: "Not found", "Method not allowed", "Not acceptable".
    private static String title(HttpStatus status) {
        if (status.is5xxServerError()) {
            return UNEXPECTED_TITLE;
        }
        String name = status.getReasonPhrase().toLowerCase(Locale.ROOT);
        return name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }

    private static ResponseEntity<Problem> problem(HttpStatus status, String title, @Nullable String detail) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new Problem(status, title, detail));
    }
}
