package uk.gov.business.fundingvalidator.fundingdata;

/** What the funding data API says a scheme can be, read at one time. */
public record FundingData(SchemeFormat format, AreaList areas) {}
