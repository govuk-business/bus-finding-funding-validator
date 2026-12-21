package uk.gov.business.fundingvalidator.config;

import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How tokens are checked. The validator holds only public keys, so it can check a token but cannot issue one.
 *
 * <p>It accepts a token signed with the private key that matches any of its public keys. Whoever issues tokens has
 * a key pair of their own, such as each developer who calls the validator from the command line. Taking a public
 * key out stops every token signed with its private key, and no others.
 *
 * <p>A token that carries the write role is accepted only from a key that is also named in {@code writeKeys}.
 * See {@link WriteKeyValidator}.
 *
 * @param publicKey one or more public keys: the contents of PEM files, one after another. A single key can also
 *     be given without its first and last lines. Line breaks can be written out as {@code \n}
 * @param writeKeys the fingerprints of the public keys that may carry the write role, with commas or spaces
 *     between them. Each must be the fingerprint of a key in {@code publicKey}. With none, no token can write
 * @param issuer who issues the tokens. A token from anyone else is refused
 * @param audience who the tokens are for. A token issued for another service is refused
 */
@ConfigurationProperties("funding-validator.token")
public record TokenProperties(
        @Nullable String publicKey, @Nullable String writeKeys, String issuer, String audience) {

    private static final String BEGIN = "-----BEGIN PUBLIC KEY-----";
    private static final String END = "-----END PUBLIC KEY-----";
    private static final Pattern PEM_KEY =
            Pattern.compile(Pattern.quote(BEGIN) + "(.*?)" + Pattern.quote(END), Pattern.DOTALL);

    private static final String NOT_A_KEY = "TOKEN_PUBLIC_KEY is not an RSA public key in PEM format";
    private static final String TEXT_OUTSIDE_KEYS = "TOKEN_PUBLIC_KEY has text that is not part of a public key. "
            + "Each key must start with " + BEGIN + " and end with " + END;

    private static final Pattern FINGERPRINT = Pattern.compile("[0-9a-f]{" + KeyFingerprint.LENGTH + "}");
    private static final Pattern BETWEEN_FINGERPRINTS = Pattern.compile("[\\s,]+");
    private static final Pattern ONLY_SPACES = Pattern.compile("\\s*");

    // The value is not repeated, in case something secret was put in the wrong setting.
    private static final String NOT_A_FINGERPRINT = "TOKEN_WRITE_KEYS has a value that is not the fingerprint of a "
            + "key. A fingerprint is " + KeyFingerprint.LENGTH + " characters, each a number or a letter from a to f";

    /**
     * The public keys, each by its fingerprint, in the order they are in the setting.
     *
     * <p>Two different keys with the same fingerprint stop the validator starting. A fingerprint is short, so
     * someone could make a key to match another's. The list of keys that can carry the write role names keys
     * by fingerprint, and must never mean more than one key.
     */
    public Map<String, RSAPublicKey> rsaPublicKeysByFingerprint() {
        return byFingerprint(rsaPublicKeys(), KeyFingerprint::of);
    }

    // How a fingerprint is worked out is passed in, so that a test can give two keys the same one. Making two
    // real keys that share a fingerprint would take far too long for a test.
    static Map<String, RSAPublicKey> byFingerprint(
            List<RSAPublicKey> publicKeys, Function<RSAPublicKey, String> fingerprintOf) {
        var keys = new LinkedHashMap<String, RSAPublicKey>();
        for (RSAPublicKey key : publicKeys) {
            String fingerprint = fingerprintOf.apply(key);
            RSAPublicKey sameFingerprint = keys.putIfAbsent(fingerprint, key);
            if (sameFingerprint != null && !sameFingerprint.equals(key)) {
                throw new IllegalArgumentException("TOKEN_PUBLIC_KEY has two different keys with the fingerprint "
                        + fingerprint + ". Remove both, and find out where they came from");
            }
        }
        return Collections.unmodifiableMap(keys);
    }

    /**
     * The fingerprints of the keys that may carry the write role. A value that is not a fingerprint, or is the
     * fingerprint of no key the validator has, stops the validator starting, so a mistake is never taken to mean "none".
     */
    public Set<String> writeKeyFingerprints() {
        // Only the spaces that BETWEEN_FINGERPRINTS allows are passed over, here and below. Any other kind of space
        // is a value that is not a fingerprint.
        if (writeKeys == null || ONLY_SPACES.matcher(writeKeys).matches()) {
            return Set.of();
        }

        Set<String> known = rsaPublicKeysByFingerprint().keySet();
        var fingerprints = new LinkedHashSet<String>();
        for (String entry : BETWEEN_FINGERPRINTS.split(writeKeys)) {
            if (entry.isEmpty()) {
                continue;
            }
            String fingerprint = entry.toLowerCase(Locale.ROOT);
            if (!FINGERPRINT.matcher(fingerprint).matches()) {
                throw new IllegalArgumentException(NOT_A_FINGERPRINT);
            }
            if (!known.contains(fingerprint)) {
                throw new IllegalArgumentException("TOKEN_WRITE_KEYS has the fingerprint " + fingerprint
                        + ", which is not the fingerprint of any key in TOKEN_PUBLIC_KEY");
            }
            fingerprints.add(fingerprint);
        }
        // Only commas, for example. Not taken to mean "none": the setting is left empty for that.
        if (fingerprints.isEmpty()) {
            throw new IllegalArgumentException(NOT_A_FINGERPRINT);
        }
        return Collections.unmodifiableSet(fingerprints);
    }

    public List<RSAPublicKey> rsaPublicKeys() {
        String value = (publicKey == null ? "" : publicKey).replace("\\n", "\n");
        if (value.isBlank()) {
            throw new IllegalArgumentException("TOKEN_PUBLIC_KEY is not set");
        }
        if (!value.contains(BEGIN)) {
            return List.of(rsaPublicKey(value));
        }

        // Nothing but space is allowed between the keys, so a key that has been cut short or pasted wrongly
        // stops the validator starting, rather than being left out without anyone knowing.
        var keys = new ArrayList<RSAPublicKey>();
        var matcher = PEM_KEY.matcher(value);
        int previousEnd = 0;
        while (matcher.find()) {
            requireBlank(value.substring(previousEnd, matcher.start()));
            keys.add(rsaPublicKey(matcher.group(1)));
            previousEnd = matcher.end();
        }
        requireBlank(value.substring(previousEnd));
        return List.copyOf(keys);
    }

    private static void requireBlank(String text) {
        if (!text.isBlank()) {
            throw new IllegalArgumentException(TEXT_OUTSIDE_KEYS);
        }
    }

    private static RSAPublicKey rsaPublicKey(String base64) {
        String encoded = base64.replaceAll("\\s", "");
        try {
            var keySpec = new X509EncodedKeySpec(Base64.getDecoder().decode(encoded));
            return (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(keySpec);
        } catch (IllegalArgumentException | InvalidKeySpecException e) {
            throw new IllegalArgumentException(NOT_A_KEY, e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("This version of Java cannot read RSA keys", e);
        }
    }
}
