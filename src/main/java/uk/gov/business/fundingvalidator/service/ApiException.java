package uk.gov.business.fundingvalidator.service;

/**
 * An error in a request, which the validator reports to the client that made it.
 *
 * <p>The list of these is closed. Add a new one here, and the compiler then asks {@code ApiExceptionHandler}
 * for the response it gets, so none can be left to be reported as a failure of the validator.
 */
public abstract sealed class ApiException extends RuntimeException
        permits AddressNotAcceptedException,
                AnswersNotAcceptedException,
                CheckNotFoundException,
                DecisionNotAcceptedException,
                DraftNotChangedException,
                DraftNotFoundException,
                NotDeletedException,
                PageNotAddedException,
                PersonNotGivenException,
                ProposedChangeNotDecidedException,
                ProposedChangeNotFoundException,
                TooManyChecksException {

    protected ApiException(String message) {
        super(message);
    }
}
