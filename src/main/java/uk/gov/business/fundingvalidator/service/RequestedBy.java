package uk.gov.business.fundingvalidator.service;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Who asked for a check.
 *
 * @param service the client the token was issued to
 * @param tokenId the token's own identifier
 * @param person the short reference that the signed-in person has in the client's own list of staff. It is not their
 *     email address, which is not to be held outside our AWS account. The client says who it was, and the validator
 *     cannot check it. That is why the write role is limited to named keys
 */
public record RequestedBy(String service, String tokenId, String person) {

    /** The header a client names the person in. */
    public static final String HEADER = "X-Requested-By";

    /** The same rule as the Funding admin has for the references in its list. It keeps out an email address. */
    public static final String PERSON_PATTERN = "[a-z0-9][a-z0-9-]{0,29}";

    private static final Pattern PERSON = Pattern.compile(PERSON_PATTERN);

    /**
     * @param person the value of the header, or null if it was not sent
     * @throws PersonNotGivenException if it is not a short reference
     */
    public static RequestedBy of(String service, String tokenId, @Nullable String person) {
        if (person == null || !PERSON.matcher(person).matches()) {
            throw new PersonNotGivenException();
        }
        return new RequestedBy(service, tokenId, person);
    }
}
