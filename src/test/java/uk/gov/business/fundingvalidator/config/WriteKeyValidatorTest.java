package uk.gov.business.fundingvalidator.config;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.business.fundingvalidator.helper.JwtAuthorisationHelper.secondKey;
import static uk.gov.business.fundingvalidator.helper.JwtAuthorisationHelper.token;
import static uk.gov.business.fundingvalidator.helper.JwtAuthorisationHelper.unknownKey;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nimbusds.jwt.SignedJWT;
import java.text.ParseException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.event.KeyValuePair;
import org.springframework.security.oauth2.jwt.Jwt;
import uk.gov.business.fundingvalidator.constants.Roles;
import uk.gov.business.fundingvalidator.helper.JwtAuthorisationHelper;

/**
 * The rule on which keys can carry the write role, without starting the validator. WriteRoleTest checks it with the
 * whole validator.
 *
 * <p>The validator has two keys here. The usual one is on the list of write keys, as the key that signs the staff
 * website's token is. The second is not, as a developer's is not.
 */
@DisplayName("The check on which keys can carry the write role")
class WriteKeyValidatorTest {

    private static final TokenProperties TWO_KEYS = new TokenProperties(
            JwtAuthorisationHelper.publicKeysPem(),
            JwtAuthorisationHelper.writeKeyFingerprint(),
            JwtAuthorisationHelper.ISSUER,
            JwtAuthorisationHelper.AUDIENCE);

    // Every way a token can say it has the write role
    private static final List<String[]> WAYS_TO_CARRY_THE_WRITE_ROLE = List.of(
            new String[] {Roles.WRITE},
            new String[] {"ROLE_" + Roles.WRITE},
            new String[] {Roles.READ, Roles.WRITE},
            new String[] {Roles.WRITE, Roles.READ},
            new String[] {"SOMETHING_ELSE", "ROLE_" + Roles.WRITE});

    private final WriteKeyValidator validator =
            new WriteKeyValidator(TWO_KEYS.rsaPublicKeysByFingerprint(), TWO_KEYS.writeKeyFingerprints());

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(WriteKeyValidator.class);

    @BeforeEach
    void captureTheLog() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void stopCapturing() {
        logger.detachAppender(appender);
    }

    @Test
    void writeRoleIsAcceptedFromKeyOnTheList() throws Exception {
        for (var roles : WAYS_TO_CARRY_THE_WRITE_ROLE) {
            assertThat(validator.validate(jwt(token().roles(roles).sign())).hasErrors())
                    .isFalse();
        }
        assertThat(appender.list).isEmpty();
    }

    @Test
    void writeRoleIsRefusedFromKeyThatIsNotOnTheList() throws Exception {
        for (var roles : WAYS_TO_CARRY_THE_WRITE_ROLE) {
            var result = validator.validate(
                    jwt(token().roles(roles).signedWith(secondKey()).sign()));

            assertThat(result.hasErrors()).as("roles %s", List.of(roles)).isTrue();
            assertThat(result.getErrors())
                    .singleElement()
                    .satisfies(error -> assertThat(error.getErrorCode()).isEqualTo("invalid_token"));
        }
    }

    @Test
    void tokenWithoutTheWriteRoleIsAcceptedFromAnyKey() throws Exception {
        var withoutTheWriteRole = List.of(
                token().signedWith(secondKey()).sign(),
                token().roles("ROLE_" + Roles.READ).signedWith(secondKey()).sign(),
                token().roles().signedWith(secondKey()).sign(),
                token().withoutRolesClaim().signedWith(secondKey()).sign(),
                // Not the write role: a role is matched exactly
                token().roles(Roles.WRITE.toLowerCase(), Roles.WRITE + " ", "WRITE")
                        .signedWith(secondKey())
                        .sign());
        for (var token : withoutTheWriteRole) {
            assertThat(validator.validate(jwt(token)).hasErrors()).isFalse();
        }
        assertThat(appender.list).isEmpty();
    }

    @Test
    void withNoKeyOnTheListNoTokenCanCarryTheWriteRole() throws Exception {
        var noWriteKeys = new WriteKeyValidator(TWO_KEYS.rsaPublicKeysByFingerprint(), Set.of());

        assertThat(noWriteKeys.validate(jwt(token().roles(Roles.WRITE).sign())).hasErrors())
                .isTrue();
        assertThat(noWriteKeys
                        .validate(jwt(token().roles(Roles.WRITE)
                                .signedWith(secondKey())
                                .sign()))
                        .hasErrors())
                .isTrue();
        assertThat(noWriteKeys.validate(jwt(token().sign())).hasErrors()).isFalse();
    }

    // The signature is checked before this runs, so this should not happen. If it ever does, the answer is no.
    @Test
    void writeRoleIsRefusedWhenTheSignatureMatchesNoneOfTheKeys() throws Exception {
        var signedBySomeoneElse =
                jwt(token().roles(Roles.WRITE).signedWith(unknownKey()).sign());
        var notSignedAtAll = Jwt.withTokenValue("not-a-token")
                .header("alg", "RS256")
                .claim("roles", List.of(Roles.WRITE))
                .build();

        assertThat(validator.validate(signedBySomeoneElse).hasErrors()).isTrue();
        assertThat(validator.validate(notSignedAtAll).hasErrors()).isTrue();
        assertThat(appender.list)
                .allSatisfy(line -> assertThat(line.getKeyValuePairs())
                        .contains(new KeyValuePair("labels.key_fingerprint", "unknown")));
    }

    @Test
    void refusalIsLoggedWithTheKeyTheClientAndTheTokensIdentifierButNeverTheToken() throws Exception {
        String token = token().roles(Roles.WRITE).signedWith(secondKey()).sign();
        Jwt jwt = jwt(token);

        validator.validate(jwt);

        assertThat(appender.list).hasSize(1);
        var line = appender.list.getFirst();
        assertThat(line.getLevel()).isEqualTo(Level.WARN);
        assertThat(line.getFormattedMessage())
                .isEqualTo("Refused a token that carries the write role, because its key is not on the list in "
                        + "TOKEN_WRITE_KEYS");
        assertThat(line.getKeyValuePairs())
                .containsExactly(
                        new KeyValuePair("labels.key_fingerprint", JwtAuthorisationHelper.secondKeyFingerprint()),
                        new KeyValuePair("user.name", "funding-admin"),
                        new KeyValuePair("token.id", jwt.getId()));
        assertThat(line.toString() + line.getKeyValuePairs()).doesNotContain(token);
    }

    // The token as Spring Security hands it to the check, once its signature has been accepted.
    private static Jwt jwt(String token) throws ParseException {
        var claims = SignedJWT.parse(token).getJWTClaimsSet();
        var jwt = Jwt.withTokenValue(token)
                .header("alg", "RS256")
                .subject(claims.getSubject())
                .jti(claims.getJWTID());
        if (claims.getClaim("roles") != null) {
            jwt.claim("roles", claims.getClaim("roles"));
        }
        return jwt.build();
    }
}
