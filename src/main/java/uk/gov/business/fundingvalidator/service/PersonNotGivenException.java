package uk.gov.business.fundingvalidator.service;

public final class PersonNotGivenException extends ApiException {

    // The value sent is not repeated, because it may be about a person.
    public PersonNotGivenException() {
        super("Send the signed-in person's short reference in the " + RequestedBy.HEADER
                + " header: up to 30 lower-case letters, numbers and hyphens. Never send an email address");
    }
}
