package uk.gov.business.fundingvalidator.fundingdata;

/** The validator has not been told where the funding data API is, or has no token for it. */
public class FundingDataNotSetUpException extends RuntimeException {

    public FundingDataNotSetUpException() {
        super("Set FUNDING_DATA_API_ADDRESS and FUNDING_DATA_API_TOKEN to read the funding data API");
    }
}
