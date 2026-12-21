package uk.gov.business.fundingvalidator.config;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.util.HexFormat;

/**
 * The short name a public key is known by: the first 16 characters of the SHA-256 of the key. It is the
 * fingerprint that {@code scripts/key-fingerprint.sh} prints, so a key can be named in a setting, a log line or a document without the key itself.
 */
final class KeyFingerprint {

    static final int LENGTH = 16;

    private KeyFingerprint() {}

    static String of(PublicKey key) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.getEncoded());
            return HexFormat.of().formatHex(hash).substring(0, LENGTH);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("This version of Java cannot work out a SHA-256", e);
        }
    }
}
