package uk.gov.business.fundingvalidator.fundingdata;

/** The funding data API could not be read, or did not say what it should. It may work if it is tried again later. */
public class FundingDataNotAvailableException extends RuntimeException {

    public FundingDataNotAvailableException(String message) {
        super(message);
    }

    public FundingDataNotAvailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
