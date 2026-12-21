package uk.gov.business.fundingvalidator.page;

import java.net.UnknownHostException;

/**
 * An address the validator will not connect to. It is a kind of {@code UnknownHostException} because that is the only
 * one the HTTP client lets an address lookup throw.
 */
public final class AddressNotAllowedException extends UnknownHostException {

    AddressNotAllowedException(String message) {
        super(message);
    }
}
