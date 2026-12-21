package uk.gov.business.fundingvalidator.page;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/** Makes the copy of a page as the validator does, for tests that read one. */
public final class Copies {

    private Copies() {}

    public static String of(String html, String address) {
        try {
            return PageCopy.of(
                            html.getBytes(StandardCharsets.UTF_8),
                            StandardCharsets.UTF_8,
                            URI.create(address),
                            2 * PageLimits.USUAL.bytes())
                    .markup();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
