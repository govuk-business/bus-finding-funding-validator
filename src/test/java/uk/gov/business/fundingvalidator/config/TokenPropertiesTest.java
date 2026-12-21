package uk.gov.business.fundingvalidator.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import uk.gov.business.fundingvalidator.helper.JwtAuthorisationHelper;

class TokenPropertiesTest {

    private static final String PEM = JwtAuthorisationHelper.publicKeyPem();
    private static final String TWO_PEMS = JwtAuthorisationHelper.publicKeysPem();
    private static final String USUAL_FINGERPRINT = JwtAuthorisationHelper.writeKeyFingerprint();
    private static final String SECOND_FINGERPRINT = JwtAuthorisationHelper.secondKeyFingerprint();

    // A public key made with openssl for this test alone, and the fingerprint that scripts/key-fingerprint.sh
    // prints for it. Its private key was never kept.
    private static final String OPENSSL_PEM = """
            -----BEGIN PUBLIC KEY-----
            MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAwZpdBmd1dCeIMVAVcIMr
            JmnlBkA8MM2AalUGQVqeM/YhMKl/iXosGdt2fCVEp3jUMGrx2KPqtPKkVUAc66f7
            Mct803eRxr9gS69WlZ2d7pv60ichD6+Gm3yLea2itVjOJMPESWnxTdn/yCNjAsp4
            l8qnHYNCtqhSlz+yMza+72IXGxMFNYGakCtugNpn56/2R7mw+tdjFY+U3RXE7Ye7
            zAyY9qvHA+9HhtlfbUaPwk/+RNFaFhdpQcRbIswiJHhmuqjJj3TeP2T0Y5+mJeO5
            fesmTxjr2/NTroqKGWkWZxmnSYcuQL8VMTeeX4uyVHKo+jeEXX1auHKcItHmJdex
            cQIDAQAB
            -----END PUBLIC KEY-----
            """;
    private static final String OPENSSL_FINGERPRINT = "d97ed03ea549ef94";

    @Test
    void publicKeyIsReadFromPemFilesContents() {
        var keys = properties(PEM).rsaPublicKeys();

        assertThat(keys).hasSize(1);
        assertThat(keys.getFirst().getAlgorithm()).isEqualTo("RSA");
    }

    @Test
    void publicKeyIsReadWithoutItsFirstAndLastLinesOrWithItsLineBreaksWrittenOut() {
        var expected = properties(PEM).rsaPublicKeys();
        var withoutFirstAndLastLines =
                PEM.lines().filter(line -> !line.startsWith("-----")).collect(Collectors.joining());
        var onOneLine = PEM.strip().replace("\n", "\\n");

        assertThat(properties(withoutFirstAndLastLines).rsaPublicKeys()).isEqualTo(expected);
        assertThat(properties(onOneLine).rsaPublicKeys()).isEqualTo(expected);
    }

    @Test
    void severalPublicKeysAreReadOneAfterAnother() {
        var keys = properties(TWO_PEMS).rsaPublicKeys();

        assertThat(keys).hasSize(2);
        assertThat(keys.getFirst()).isEqualTo(properties(PEM).rsaPublicKeys().getFirst());
        assertThat(keys.get(1)).isNotEqualTo(keys.getFirst());
    }

    @Test
    void severalPublicKeysAreReadWithBlankLinesBetweenThemOrWithTheirLineBreaksWrittenOut() {
        var expected = properties(TWO_PEMS).rsaPublicKeys();
        var withBlankLines = TWO_PEMS.replace("-----\n-----", "-----\n\n  \n-----");
        var onOneLine = TWO_PEMS.strip().replace("\n", "\\n");

        assertThat(properties(withBlankLines).rsaPublicKeys()).isEqualTo(expected);
        assertThat(properties(onOneLine).rsaPublicKeys()).isEqualTo(expected);
    }

    @Test
    void textOutsideThePublicKeysIsReportedRatherThanIgnored() {
        var cutShort = TWO_PEMS.substring(0, TWO_PEMS.length() - "-----END PUBLIC KEY-----\n".length());
        for (var wrong : List.of("a note\n" + TWO_PEMS, PEM + "a note\n" + PEM, TWO_PEMS + "a note", cutShort)) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> properties(wrong).rsaPublicKeys())
                    .withMessage("TOKEN_PUBLIC_KEY has text that is not part of a public key. Each key must start "
                            + "with -----BEGIN PUBLIC KEY----- and end with -----END PUBLIC KEY-----");
        }
    }

    @Test
    void missingPublicKeyIsReportedByTheNameOfItsSetting() {
        for (var missing : Arrays.asList(null, "", "  ", "\n")) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> properties(missing).rsaPublicKeys())
                    .withMessage("TOKEN_PUBLIC_KEY is not set");
        }
    }

    @Test
    void valueThatIsNotPublicKeyIsReportedByTheNameOfItsSetting() {
        var emptyKey = "-----BEGIN PUBLIC KEY-----\n-----END PUBLIC KEY-----\n";
        var notAKeyAmongKeys = PEM + "-----BEGIN PUBLIC KEY-----\nbm90IGEga2V5\n-----END PUBLIC KEY-----\n";
        for (var wrong : List.of("${TOKEN_PUBLIC_KEY}", "not a key", "bm90IGEga2V5", emptyKey, notAKeyAmongKeys)) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> properties(wrong).rsaPublicKeys())
                    .withMessage("TOKEN_PUBLIC_KEY is not an RSA public key in PEM format");
        }
    }

    @Test
    void fingerprintIsTheOneThatTheScriptShows() {
        assertThat(properties(OPENSSL_PEM).rsaPublicKeysByFingerprint()).containsOnlyKeys(OPENSSL_FINGERPRINT);
    }

    @Test
    void publicKeysAreGivenByFingerprintInTheOrderOfTheSetting() {
        var keys = properties(TWO_PEMS).rsaPublicKeysByFingerprint();

        assertThat(keys.keySet()).containsExactly(USUAL_FINGERPRINT, SECOND_FINGERPRINT);
        assertThat(keys.values()).containsExactlyElementsOf(properties(TWO_PEMS).rsaPublicKeys());
    }

    @Test
    void sameKeyGivenTwiceIsOneKey() {
        assertThat(properties(PEM + PEM).rsaPublicKeysByFingerprint()).containsOnlyKeys(USUAL_FINGERPRINT);
    }

    // A fingerprint is short enough that someone could make a key to match another's. The list of write keys
    // names keys by fingerprint, so two keys must never share one.
    @Test
    void twoDifferentKeysWithTheSameFingerprintAreReported() {
        var keys = properties(TWO_PEMS).rsaPublicKeys();

        assertThatIllegalArgumentException()
                .isThrownBy(() -> TokenProperties.byFingerprint(keys, _ -> "0123456789abcdef"))
                .withMessage("TOKEN_PUBLIC_KEY has two different keys with the fingerprint 0123456789abcdef. "
                        + "Remove both, and find out where they came from");
    }

    @Test
    void noKeyCanCarryTheWriteRoleUnlessTheSettingNamesOne() {
        for (var none : Arrays.asList(null, "", "  ", "\n", " \t\r\n\u000b\f")) {
            assertThat(properties(TWO_PEMS, none).writeKeyFingerprints()).isEmpty();
        }
    }

    @Test
    void writeKeysAreReadWithCommasSpacesOrLineBreaksBetweenThemAndInEitherCase() {
        assertThat(properties(TWO_PEMS, USUAL_FINGERPRINT).writeKeyFingerprints())
                .containsExactly(USUAL_FINGERPRINT);

        for (var both : List.of(
                USUAL_FINGERPRINT + "," + SECOND_FINGERPRINT,
                USUAL_FINGERPRINT + ", " + SECOND_FINGERPRINT + ",",
                " " + USUAL_FINGERPRINT + "  " + SECOND_FINGERPRINT + " ",
                USUAL_FINGERPRINT + "\n" + SECOND_FINGERPRINT + "\n",
                USUAL_FINGERPRINT + "\r\n" + SECOND_FINGERPRINT + "\r\n",
                "\u000b" + USUAL_FINGERPRINT + "\t\f" + SECOND_FINGERPRINT + "\u000b",
                USUAL_FINGERPRINT.toUpperCase(Locale.ROOT) + "," + SECOND_FINGERPRINT,
                USUAL_FINGERPRINT + "," + SECOND_FINGERPRINT + "," + USUAL_FINGERPRINT)) {
            assertThat(properties(TWO_PEMS, both).writeKeyFingerprints())
                    .containsExactly(USUAL_FINGERPRINT, SECOND_FINGERPRINT);
        }
    }

    // Otherwise a fingerprint typed wrongly would leave the Funding admin unable to write, with nothing to
    // say why, or a key that has been removed would still be named.
    @Test
    void writeKeyThatIsNoneOfTheValidatorsKeysIsReported() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties(PEM, SECOND_FINGERPRINT).writeKeyFingerprints())
                .withMessage("TOKEN_WRITE_KEYS has the fingerprint " + SECOND_FINGERPRINT
                        + ", which is not the fingerprint of any key in TOKEN_PUBLIC_KEY");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties(TWO_PEMS, USUAL_FINGERPRINT + ",0123456789abcdef")
                        .writeKeyFingerprints())
                .withMessage("TOKEN_WRITE_KEYS has the fingerprint 0123456789abcdef, which is not the fingerprint "
                        + "of any key in TOKEN_PUBLIC_KEY");
    }

    @Test
    void writeKeyThatIsNotFingerprintIsReportedWithoutRepeatingIt() {
        var tooShort = USUAL_FINGERPRINT.substring(1);
        var tooLong = USUAL_FINGERPRINT + "0";
        for (var wrong : List.of(
                "${TOKEN_WRITE_KEYS}",
                "all",
                "true",
                tooShort,
                tooLong,
                USUAL_FINGERPRINT + ";",
                PEM,
                "a-secret",
                // Kinds of space that are not allowed between fingerprints
                "\u2003" + USUAL_FINGERPRINT,
                USUAL_FINGERPRINT + "\u2003",
                USUAL_FINGERPRINT + "\u00a0" + SECOND_FINGERPRINT,
                USUAL_FINGERPRINT + ",\u001c",
                "\u2003",
                // Nothing but the marks that go between fingerprints: a mistake, not a way to say "none"
                ",",
                " , ,")) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> properties(TWO_PEMS, wrong).writeKeyFingerprints())
                    .withMessage("TOKEN_WRITE_KEYS has a value that is not the fingerprint of a key. A fingerprint "
                            + "is 16 characters, each a number or a letter from a to f")
                    .withMessageNotContaining("a-secret");
        }
    }

    @Test
    void writeKeysAreNotReadWhenThePublicKeyIsWrong() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties(null, USUAL_FINGERPRINT).writeKeyFingerprints())
                .withMessage("TOKEN_PUBLIC_KEY is not set");
    }

    private static TokenProperties properties(@Nullable String publicKey) {
        return properties(publicKey, null);
    }

    private static TokenProperties properties(@Nullable String publicKey, @Nullable String writeKeys) {
        return new TokenProperties(publicKey, writeKeys, "govuk-business", "funding-validator");
    }
}
