package uk.gov.business.fundingvalidator.config;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import java.security.interfaces.RSAPublicKey;
import java.text.ParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import uk.gov.business.fundingvalidator.constants.Roles;

/**
 * Refuses a token that carries the write role, unless it was signed with a key that is allowed to carry it.
 *
 * <p>The validator accepts a token signed with any of its keys, and the roles are written into a token by whoever
 * signs it. Without this check, every holder of a key could sign themselves a token that changes drafts,
 * including each developer who calls the validator from the command line. The keys that may carry the write role are
 * listed by fingerprint in the {@code TOKEN_WRITE_KEYS} setting. With none listed, no token can write. This is
 * decision 10 of application ADR-008.
 *
 * <p>It runs after the signature has been checked, so one of the validator's keys is known to match. Our tokens do
 * not say which key signed them, so each key is tried again here to find out which. That is done only for a
 * token that carries the write role.
 *
 * <p>There is no setting that turns this off. On a laptop and in the tests, the local key is put on the list.
 */
final class WriteKeyValidator implements OAuth2TokenValidator<Jwt> {

    private static final Logger log = LoggerFactory.getLogger(WriteKeyValidator.class);

    // The caller is told only that the token is not recognised, as for any other token that is refused.
    private static final OAuth2Error REFUSED =
            new OAuth2Error("invalid_token", "The token's key is not allowed to carry the write role", null);

    private final Map<String, JWSVerifier> verifiersByFingerprint = new LinkedHashMap<>();
    private final Set<String> writeKeys;

    /**
     * @param keys the validator's public keys, each by its fingerprint
     * @param writeKeys the fingerprints of the keys that may carry the write role
     */
    WriteKeyValidator(Map<String, RSAPublicKey> keys, Set<String> writeKeys) {
        keys.forEach((fingerprint, key) -> verifiersByFingerprint.put(fingerprint, new RSASSAVerifier(key)));
        this.writeKeys = Set.copyOf(writeKeys);
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        if (!TokenRolesConverter.roles(jwt).contains(Roles.WRITE)) {
            return OAuth2TokenValidatorResult.success();
        }

        String fingerprint = signingKey(jwt.getTokenValue());
        if (fingerprint != null && writeKeys.contains(fingerprint)) {
            return OAuth2TokenValidatorResult.success();
        }

        // Enough to see whose key it was. The token itself is never logged.
        var line = log.atWarn().addKeyValue("labels.key_fingerprint", fingerprint == null ? "unknown" : fingerprint);
        if (hasText(jwt.getSubject())) {
            line = line.addKeyValue("user.name", jwt.getSubject());
        }
        if (hasText(jwt.getId())) {
            line = line.addKeyValue("token.id", jwt.getId());
        }
        line.log("Refused a token that carries the write role, because its key is not on the list in TOKEN_WRITE_KEYS");
        return OAuth2TokenValidatorResult.failure(REFUSED);
    }

    /** The fingerprint of the key that the token's signature matches, or null if it matches none of them. */
    private @Nullable String signingKey(String token) {
        try {
            var signed = SignedJWT.parse(token);
            if (!ResourceServerConfiguration.TOKEN_ALGORITHM.equals(
                    signed.getHeader().getAlgorithm())) {
                return null;
            }
            for (var entry : verifiersByFingerprint.entrySet()) {
                if (signed.verify(entry.getValue())) {
                    return entry.getKey();
                }
            }
            return null;
        } catch (ParseException | JOSEException _) {
            return null;
        }
    }

    private static boolean hasText(@Nullable String value) {
        return value != null && !value.isBlank();
    }
}
